from __future__ import annotations

import shutil
import sqlite3
import time
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timezone
from io import BytesIO
from pathlib import Path
from PIL import Image

SRC_DB = Path(r"c:\_CODE\Android\jabook\catalog\jabook_catalog.db")
SRC_COVERS = Path(r"c:\_CODE\Android\jabook\catalog\covers")
LLM_CACHE_DB = Path(r"c:\_CODE\Android\RuBooks\test_data\llm_descriptions_cache.db")
OUT_DIR = Path(r"c:\_CODE\Android\RuBooks\test_data\release_assets")
OUT_CATALOG_DB = OUT_DIR / "rubooks_catalog.db"
OUT_COVERS_DB = OUT_DIR / "covers.db"


def compress_to_webp_bytes(src_path: Path) -> tuple[str, bytes] | None:
    topic_id = src_path.stem
    try:
        with Image.open(src_path) as img:
            if img.mode not in ("RGB", "RGBA"):
                img = img.convert("RGB")
            img.thumbnail((240, 240), Image.Resampling.LANCZOS)
            buf = BytesIO()
            img.save(buf, "WEBP", quality=10, method=6)
            data = buf.getvalue()
            if not data:
                return None
            return topic_id, data
    except Exception:
        return None


def build_covers_db() -> tuple[int, int, float]:
    tmp_db = OUT_DIR / "covers.tmp.db"
    for p in (tmp_db, OUT_COVERS_DB):
        if p.exists():
            p.unlink()

    src_files = [
        p for p in SRC_COVERS.iterdir()
        if p.is_file() and not p.name.startswith(".") and p.suffix.lower() in (".jpg", ".jpeg", ".png", ".webp", ".gif")
    ]
    src_files.sort(key=lambda p: p.name)

    conn = sqlite3.connect(str(tmp_db))
    ok = 0
    err = 0
    try:
        conn.executescript(
            """
            PRAGMA page_size = 8192;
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
            for item in pool.map(compress_to_webp_bytes, src_files, chunksize=32):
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
                ("quality", "10"),
                ("max_px", "240"),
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

    shutil.move(str(tmp_db), str(OUT_COVERS_DB))
    mb = OUT_COVERS_DB.stat().st_size / (1024 * 1024)
    return ok, err, mb


def build_catalog_db(covers_count: int) -> dict[str, int | float]:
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
        conn.executemany(
            "INSERT OR REPLACE INTO catalog_meta(key, value) VALUES (?, ?)",
            [
                ("built_at", built_at),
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
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    t0 = time.monotonic()
    print("Packaging covers.db (WebP 240px q=10)...")
    ok, err, covers_mb = build_covers_db()
    print(f"covers.db ready: count={ok}, errors={err}, size={covers_mb:.2f} MB")

    print("Packaging rubooks_catalog.db...")
    stats = build_catalog_db(ok)
    dt = time.monotonic() - t0
    print(f"rubooks_catalog.db ready: {stats} (total time {dt:.1f}s)")


if __name__ == "__main__":
    main()
