from __future__ import annotations

import shutil
import sqlite3
import time
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from PIL import Image

SRC_DB = Path(r"c:\_CODE\Android\jabook\catalog\jabook_catalog.db")
SRC_COVERS = Path(r"c:\_CODE\Android\jabook\catalog\covers")
OUT_DIR = Path(r"c:\_CODE\Android\RuBooks\test_data")
OUT_DB = OUT_DIR / "rubooks_catalog.db"
OUT_COVERS = OUT_DIR / "covers"


def snapshot_db() -> dict[str, int]:
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    tmp_db = OUT_DIR / "rubooks_catalog.tmp.db"
    for p in (tmp_db, OUT_DB):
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
            CREATE INDEX IF NOT EXISTS idx_rubooks_title ON cached_topics(title);
            CREATE INDEX IF NOT EXISTS idx_rubooks_author ON cached_topics(author);
            CREATE INDEX IF NOT EXISTS idx_rubooks_seeders ON cached_topics(seeders DESC);
            CREATE INDEX IF NOT EXISTS idx_rubooks_magnet ON cached_topics(magnet_url);
            CREATE INDEX IF NOT EXISTS idx_rubooks_performer ON topic_details(performer);
            PRAGMA journal_mode = DELETE;
            VACUUM;
            """
        )
        total = conn.execute("SELECT COUNT(*) FROM cached_topics").fetchone()[0]
        enriched = conn.execute("SELECT COUNT(*) FROM topic_details").fetchone()[0]
        with_magnet = conn.execute(
            "SELECT COUNT(*) FROM cached_topics WHERE magnet_url IS NOT NULL AND magnet_url != ''"
        ).fetchone()[0]
        conn.commit()
    finally:
        conn.close()

    shutil.move(str(tmp_db), str(OUT_DB))
    return {"total": total, "enriched": enriched, "with_magnet": with_magnet}


def compress_one(src_path: Path) -> bool:
    topic_id = src_path.stem
    dst_path = OUT_COVERS / f"{topic_id}.webp"
    if dst_path.exists() and dst_path.stat().st_size > 0:
        return True
    try:
        with Image.open(src_path) as img:
            if img.mode not in ("RGB", "RGBA"):
                img = img.convert("RGB")
            img.thumbnail((240, 240), Image.Resampling.LANCZOS)
            img.save(dst_path, "WEBP", quality=78, method=4)
        return True
    except Exception:
        return False


def compress_covers() -> tuple[int, int, float]:
    OUT_COVERS.mkdir(parents=True, exist_ok=True)
    src_files = [p for p in SRC_COVERS.iterdir() if p.is_file() and not p.name.startswith(".")]
    ok = 0
    err = 0
    with ThreadPoolExecutor(max_workers=8) as pool:
        for res in pool.map(compress_one, src_files):
            if res:
                ok += 1
            else:
                err += 1
    total_bytes = sum(p.stat().st_size for p in OUT_COVERS.iterdir() if p.is_file())
    return ok, err, total_bytes / (1024 * 1024)


def main() -> None:
    t0 = time.monotonic()
    print("Creating safe SQLite backup...")
    stats = snapshot_db()
    db_mb = OUT_DB.stat().st_size / (1024 * 1024)
    print(f"DB snapshot: {OUT_DB} ({db_mb:.2f} MB) -> {stats}")

    print("Compressing downloaded covers to WebP 240px...")
    ok, err, covers_mb = compress_covers()
    dt = time.monotonic() - t0
    print(f"Covers compressed: ok={ok}, err={err}, total={covers_mb:.2f} MB in {dt:.1f}s")


if __name__ == "__main__":
    main()
