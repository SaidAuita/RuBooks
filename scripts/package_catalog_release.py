from __future__ import annotations

import argparse
import shutil
import sqlite3
import time
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timezone
from functools import partial
from io import BytesIO
from pathlib import Path
from PIL import Image

SRC_DIR_DEFAULT = Path(r"w:\_CODE_BIG\Audiobook_base\catalog")
if not ((SRC_DIR_DEFAULT / "rubooks_catalog.db").is_file() or (SRC_DIR_DEFAULT / "jabook_catalog.db").is_file()):
    SRC_DIR_DEFAULT = Path(__file__).resolve().parent.parent / "catalog"
if not ((SRC_DIR_DEFAULT / "rubooks_catalog.db").is_file() or (SRC_DIR_DEFAULT / "jabook_catalog.db").is_file()):
    SRC_DIR_DEFAULT = Path(r"c:\_CODE\Android\jabook\catalog")
LLM_CACHE_DB = Path(r"c:\_CODE\Android\RuBooks\test_data\llm_descriptions_cache.db")
OUT_DIR = Path(r"c:\_CODE\Android\RuBooks\releases")
SRC_DB = (SRC_DIR_DEFAULT / "rubooks_catalog.db") if (SRC_DIR_DEFAULT / "rubooks_catalog.db").is_file() else (SRC_DIR_DEFAULT / "jabook_catalog.db")
SRC_COVERS = SRC_DIR_DEFAULT / "covers"
OUT_CATALOG_DB = OUT_DIR / "rubooks_catalog.db"
OUT_COVERS_DB = OUT_DIR / "covers.db"
OUT_COVERS_400Q25_DB = OUT_DIR / "covers_400q25.db"


def compress_to_webp_bytes(src_path: Path, max_px: int = 240, quality: int = 10) -> tuple[str, bytes] | None:
    topic_id = src_path.stem
    try:
        with Image.open(src_path) as img:
            if img.mode not in ("RGB", "RGBA"):
                img = img.convert("RGB")
            img.thumbnail((max_px, max_px), Image.Resampling.LANCZOS)
            buf = BytesIO()
            img.save(buf, "WEBP", quality=quality, method=6)
            data = buf.getvalue()
            if not data:
                return None
            return topic_id, data
    except Exception:
        return None


def build_covers_db(
    max_px: int = 240,
    quality: int = 10,
    out_path: Path = OUT_COVERS_DB,
    page_size: int | None = None,
) -> tuple[int, int, float]:
    tmp_db = out_path.with_suffix(".tmp.db")
    for p in (tmp_db, out_path):
        if p.exists():
            p.unlink()

    effective_page_size = page_size or (16384 if max_px >= 360 else 8192)
    src_files = [
        p for p in SRC_COVERS.iterdir()
        if p.is_file() and not p.name.startswith(".") and p.suffix.lower() in (".jpg", ".jpeg", ".png", ".webp", ".gif")
    ]
    src_files.sort(key=lambda p: p.name)

    conn = sqlite3.connect(str(tmp_db))
    ok = 0
    err = 0
    worker = partial(compress_to_webp_bytes, max_px=max_px, quality=quality)
    try:
        conn.executescript(
            f"""
            PRAGMA page_size = {effective_page_size};
            PRAGMA journal_mode = OFF;
            PRAGMA synchronous = OFF;
            CREATE TABLE covers (
                topic_id TEXT PRIMARY KEY NOT NULL,
                webp BLOB NOT NULL
            );
            CREATE TABLE covers_meta (
                key TEXT PRIMARY KEY NOT NULL,
                value TEXT NOT NULL
            );
            """
        )

        batch: list[tuple[str, bytes]] = []
        with ThreadPoolExecutor(max_workers=8) as pool:
            for item in pool.map(worker, src_files, chunksize=32):
                if item is None:
                    err += 1
                    continue
                batch.append(item)
                ok += 1
                if len(batch) >= 1000:
                    conn.executemany("INSERT OR REPLACE INTO covers(topic_id, webp) VALUES (?, ?)", batch)
                    conn.commit()
                    batch.clear()
        if batch:
            conn.executemany("INSERT OR REPLACE INTO covers(topic_id, webp) VALUES (?, ?)", batch)
            conn.commit()

        built_at = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
        conn.executemany(
            "INSERT OR REPLACE INTO covers_meta(key, value) VALUES (?, ?)",
            [
                ("count", str(ok)),
                ("quality", str(quality)),
                ("max_px", str(max_px)),
                ("format", "webp"),
                ("built_at", built_at),
            ],
        )
        conn.commit()
        conn.execute("PRAGMA journal_mode = DELETE;")
        conn.execute("VACUUM;")
        conn.commit()
    finally:
        conn.close()

    shutil.move(str(tmp_db), str(out_path))
    mb = out_path.stat().st_size / (1024 * 1024)
    return ok, err, mb


def build_catalog_db(covers_count: int, base_epoch: str = "") -> dict[str, int | float]:
    tmp_db = OUT_DIR / "rubooks_catalog.tmp.db"
    for p in (tmp_db, OUT_CATALOG_DB):
        if p.exists():
            p.unlink()

    src = sqlite3.connect(f"file:{SRC_DB}?mode=ro", uri=True, timeout=30.0)
    dst = sqlite3.connect(str(tmp_db))
    try:
        src.backup(dst)
    finally:
        src.close()
        dst.close()

    conn = sqlite3.connect(str(tmp_db))
    try:
        conn.executescript(
            """
            DROP TABLE IF EXISTS crawl_forums;
            DELETE FROM topic_details WHERE details_status != 'ok';
            CREATE TABLE IF NOT EXISTS catalog_meta (
                key TEXT PRIMARY KEY NOT NULL,
                value TEXT NOT NULL
            );
            CREATE INDEX IF NOT EXISTS idx_rubooks_title ON cached_topics(title);
            CREATE INDEX IF NOT EXISTS idx_rubooks_author ON cached_topics(author);
            CREATE INDEX IF NOT EXISTS idx_rubooks_seeders ON cached_topics(seeders DESC);
            CREATE INDEX IF NOT EXISTS idx_rubooks_magnet ON cached_topics(magnet_url);
            CREATE INDEX IF NOT EXISTS idx_rubooks_performer ON topic_details(performer);
            """
        )
        total = conn.execute("SELECT COUNT(*) FROM cached_topics").fetchone()[0]
        enriched = conn.execute("SELECT COUNT(*) FROM topic_details").fetchone()[0]
        with_magnet = conn.execute(
            "SELECT COUNT(*) FROM cached_topics WHERE magnet_url IS NOT NULL AND magnet_url != ''"
        ).fetchone()[0]

        llm_applied = 0
        if LLM_CACHE_DB.exists():
            llm_conn = sqlite3.connect(f"file:{LLM_CACHE_DB}?mode=ro", uri=True)
            try:
                cached_rows = llm_conn.execute(
                    "SELECT topic_id, formatted_description FROM llm_descriptions"
                ).fetchall()
            finally:
                llm_conn.close()
            if cached_rows:
                conn.executemany(
                    "UPDATE topic_details SET description = ? WHERE topic_id = ?",
                    [(desc, tid) for tid, desc in cached_rows],
                )
                llm_applied = len(cached_rows)

        built_at = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
        effective_epoch = base_epoch.strip() or datetime.now(timezone.utc).strftime("%Y-%m")
        conn.executemany(
            "INSERT OR REPLACE INTO catalog_meta(key, value) VALUES (?, ?)",
            [
                ("built_at", built_at),
                ("base_epoch", effective_epoch),
                ("applied_patches", ""),
                ("total_books", str(total)),
                ("enriched_books", str(enriched)),
                ("with_magnet", str(with_magnet)),
                ("covers_count", str(covers_count)),
                ("llm_formatted_count", str(llm_applied)),
            ],
        )
        conn.commit()
        conn.execute("PRAGMA journal_mode = DELETE;")
        conn.execute("VACUUM;")
        conn.commit()
    finally:
        conn.close()

    shutil.move(str(tmp_db), str(OUT_CATALOG_DB))
    db_mb = OUT_CATALOG_DB.stat().st_size / (1024 * 1024)
    return {
        "total": total,
        "enriched": enriched,
        "with_magnet": with_magnet,
        "llm_formatted": llm_applied,
        "db_mb": db_mb,
    }


def main() -> None:
    parser = argparse.ArgumentParser(description="Package RuBooks catalog and covers databases")
    parser.add_argument(
        "--only-covers-400q25",
        action="store_true",
        help="Build only covers_400q25.db (400px, WebP q=25) leaving covers.db and rubooks_catalog.db intact",
    )
    parser.add_argument(
        "--with-400q25",
        action="store_true",
        help="Also build covers_400q25.db in addition to standard covers.db + rubooks_catalog.db",
    )
    parser.add_argument(
        "--catalog-dir",
        default="",
        help="Override catalog dir (containing jabook_catalog.db and covers/)",
    )
    parser.add_argument(
        "--out-dir",
        default="",
        help="Override output directory for packaged .db files",
    )
    parser.add_argument(
        "--epoch",
        default=datetime.now(timezone.utc).strftime("%Y-%m"),
        help="Base epoch identifier written to catalog_meta['base_epoch'] (default: YYYY-MM)",
    )
    args = parser.parse_args()

    global SRC_DB, SRC_COVERS, OUT_DIR, OUT_CATALOG_DB, OUT_COVERS_DB, OUT_COVERS_400Q25_DB
    if args.catalog_dir:
        cdir = Path(args.catalog_dir).resolve()
        SRC_DB = (cdir / "rubooks_catalog.db") if (cdir / "rubooks_catalog.db").is_file() else (cdir / "jabook_catalog.db")
        SRC_COVERS = cdir / "covers"
    if args.out_dir:
        OUT_DIR = Path(args.out_dir).resolve()
        OUT_CATALOG_DB = OUT_DIR / "rubooks_catalog.db"
        OUT_COVERS_DB = OUT_DIR / "covers.db"
        OUT_COVERS_400Q25_DB = OUT_DIR / "covers_400q25.db"

    OUT_DIR.mkdir(parents=True, exist_ok=True)
    t0 = time.monotonic()

    if args.only_covers_400q25:
        print("Packaging covers_400q25.db (WebP 400px q=25)...")
        ok, err, covers_mb = build_covers_db(max_px=400, quality=25, out_path=OUT_COVERS_400Q25_DB)
        dt = time.monotonic() - t0
        print(f"covers_400q25.db ready: count={ok}, errors={err}, size={covers_mb:.2f} MB (time {dt:.1f}s)")
        return

    print("Packaging covers.db (WebP 240px q=10)...")
    ok, err, covers_mb = build_covers_db(max_px=240, quality=10, out_path=OUT_COVERS_DB)
    print(f"covers.db ready: count={ok}, errors={err}, size={covers_mb:.2f} MB")

    if args.with_400q25:
        print("Packaging covers_400q25.db (WebP 400px q=25)...")
        ok2, err2, covers2_mb = build_covers_db(max_px=400, quality=25, out_path=OUT_COVERS_400Q25_DB)
        print(f"covers_400q25.db ready: count={ok2}, errors={err2}, size={covers2_mb:.2f} MB")

    print("Packaging rubooks_catalog.db...")
    stats = build_catalog_db(ok, base_epoch=args.epoch)
    try:
        from build_monthly_update import init_watermark_from_catalog
        wm_cnt = init_watermark_from_catalog(SRC_DB.parent, SRC_DB.parent / "export_watermark.db")
        print(f"Updated export_watermark.db ({wm_cnt} topics).")
    except Exception as wm_err:
        print(f"Warning: could not refresh export_watermark.db: {wm_err}")
    dt = time.monotonic() - t0
    print(f"rubooks_catalog.db ready: {stats} (total time {dt:.1f}s)")


if __name__ == "__main__":
    main()
