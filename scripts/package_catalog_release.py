from __future__ import annotations

import argparse
import datetime as dt_mod
import hashlib
import json
import re
import shutil
import sqlite3
import time
import zlib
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
MIRROR_RELEASES_DIR = Path(r"Z:\0\RuBooks\releases")

DURATION_TIME_RE = re.compile(r"\b\d{1,4}:\d{2}(?::\d{2})?\b")
MAGNET_DN_RE = re.compile(r"&dn=[^&]*", re.IGNORECASE)
EXPLICIT_REG_DATE_RE = re.compile(r"^\d{1,2}-[А-Яа-яA-Za-z]+-\d{2,4}")
AGE_UNIT_PAIR_RE = re.compile(r"(\d+)\s*([А-Яа-яA-Za-z]+\.?)")
DESC_YEAR_4_RE = re.compile(r"Год(?:\s+выпуска|\s+издания)?\s*[:\-]\s*((?:19|20)\d{2})\b", re.IGNORECASE)
DESC_YEAR_2_RE = re.compile(r"Год(?:\s+выпуска|\s+издания)?\s*[:\-]\s*'?(\d{2})\b", re.IGNORECASE)
BRACKETS_CAPTURE_RE = re.compile(r"\[(.*?)\]")
FOUR_DIGIT_YEAR_RE = re.compile(r"\b((?:19|20)\d{2})\b")
REG_DATE_YEAR_RE = re.compile(r"\d{1,2}-[А-Яа-яA-Za-z]+-(\d{2,4})")
AGE_YEARS_RE = re.compile(r"(\d{1,2})\s+(?:год|года|лет)", re.IGNORECASE)


def _clean_duration(raw: str | None) -> str:
    if not raw:
        return ""
    trimmed = raw.strip()
    if not trimmed:
        return ""
    cut = trimmed.split("Описание")[0].split("Содержание")[0].split("Доп.")[0].strip()
    m = DURATION_TIME_RE.search(cut)
    return m.group(0) if m else cut[:24].strip()


def _strip_magnet_dn(magnet_url: str | None) -> str | None:
    if not magnet_url:
        return None
    cleaned = MAGNET_DN_RE.sub("", magnet_url.strip())
    return cleaned or None


def _expand_two_digit_year(two_digits: int) -> str:
    return str(2000 + two_digits if two_digits <= 35 else 1900 + two_digits)


def _parse_registered_age_minutes(raw: str | None) -> int | None:
    text = (raw or "").strip()
    if not text or EXPLICIT_REG_DATE_RE.search(text):
        return None
    matches = AGE_UNIT_PAIR_RE.findall(text)
    if not matches:
        return None
    total = 0
    matched_any = False
    for val_str, unit_raw in matches:
        try:
            val = int(val_str)
        except ValueError:
            continue
        u = unit_raw.lower()
        if u.startswith(("год", "лет")):
            mult = 525_600
        elif u.startswith("месяц"):
            mult = 43_200
        elif u.startswith("недел"):
            mult = 10_080
        elif u.startswith(("ден", "дня", "дне")):
            mult = 1_440
        elif u.startswith("час"):
            mult = 60
        elif u.startswith("мин"):
            mult = 1
        elif u.startswith("сек"):
            mult = 0
        else:
            continue
        total += val * mult
        matched_any = True
    return total if matched_any else None


def _compute_origin_minutes(registered: str | None, details_updated_at: int | None) -> int:
    if not details_updated_at or details_updated_at <= 0:
        return 0
    parsed_ms = details_updated_at * 1000 if details_updated_at < 100_000_000_000 else int(details_updated_at)
    age_min = _parse_registered_age_minutes(registered)
    if age_min is None:
        return 0
    return max(1, (parsed_ms // 60_000) - age_min)


def _extract_four_digit_year(raw_title: str, description: str, registered: str, cur_year: int) -> str:
    m4 = DESC_YEAR_4_RE.search(description)
    if m4:
        return m4.group(1)
    m2 = DESC_YEAR_2_RE.search(description)
    if m2:
        try:
            return _expand_two_digit_year(int(m2.group(1)))
        except ValueError:
            pass
    bm = BRACKETS_CAPTURE_RE.search(raw_title)
    brackets = bm.group(1) if bm else ""
    tm = FOUR_DIGIT_YEAR_RE.search(brackets) or FOUR_DIGIT_YEAR_RE.search(raw_title)
    if tm:
        return tm.group(1)
    rm = REG_DATE_YEAR_RE.search(registered)
    if rm:
        ry = rm.group(1)
        if len(ry) == 4:
            return ry
        try:
            return _expand_two_digit_year(int(ry))
        except ValueError:
            pass
    am = AGE_YEARS_RE.search(registered)
    if am:
        try:
            yr = cur_year - int(am.group(1))
            if 1995 <= yr <= 2035:
                return str(yr)
        except ValueError:
            pass
    return ""


def _flatten_to_rgb(img: Image.Image) -> Image.Image:
    if img.mode == "RGB":
        return img
    if img.mode in ("RGBA", "LA") or (img.mode == "P" and "transparency" in img.info):
        rgba = img.convert("RGBA")
        bg = Image.new("RGB", rgba.size, (255, 255, 255))
        bg.paste(rgba, mask=rgba.split()[3])
        return bg
    return img.convert("RGB")


def _is_webp_with_alpha(blob: bytes) -> bool:
    return len(blob) >= 21 and blob[12:16] == b"VP8X" and (blob[20] & 0x10) != 0


def _load_reusable_rgb_webp_blobs(existing_db: Path, max_px: int, quality: int) -> dict[str, bytes]:
    if not existing_db.is_file():
        return {}
    out: dict[str, bytes] = {}
    try:
        con = sqlite3.connect(f"file:{existing_db}?mode=ro", uri=True)
        try:
            tables = {r[0] for r in con.execute("SELECT name FROM sqlite_master WHERE type='table'").fetchall()}
            if "covers_meta" in tables:
                meta = dict(con.execute("SELECT key, value FROM covers_meta").fetchall())
                if int(meta.get("max_px") or 0) != max_px or int(meta.get("quality") or 0) != quality:
                    return {}
            if "cover_map" in tables and "cover_blobs" in tables:
                sql = "SELECT m.topic_id, b.webp FROM cover_map m JOIN cover_blobs b ON b.blob_id = m.blob_id"
            elif "covers" in tables:
                sql = "SELECT topic_id, webp FROM covers"
            else:
                return {}
            for tid, blob in con.execute(sql).fetchall():
                if tid and blob:
                    b = bytes(blob)
                    if not _is_webp_with_alpha(b):
                        out[str(tid)] = b
        finally:
            con.close()
    except Exception:
        return {}
    return out


def compress_to_webp_bytes(src_path: Path, max_px: int = 240, quality: int = 10) -> tuple[str, bytes] | None:
    topic_id = src_path.stem
    try:
        with Image.open(src_path) as img:
            rgb = _flatten_to_rgb(img)
            rgb.thumbnail((max_px, max_px), Image.Resampling.LANCZOS)
            buf = BytesIO()
            rgb.save(buf, "WEBP", quality=quality, method=6)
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
    reusable = _load_reusable_rgb_webp_blobs(out_path, max_px=max_px, quality=quality)
    tmp_db = out_path.with_suffix(".tmp.db")
    if tmp_db.exists():
        tmp_db.unlink()

    effective_page_size = page_size or 1024
    src_files = [
        p for p in SRC_COVERS.iterdir()
        if p.is_file() and not p.name.startswith(".") and p.suffix.lower() in (".jpg", ".jpeg", ".png", ".webp", ".gif")
    ]
    src_files.sort(key=lambda p: p.name)

    to_encode: list[Path] = []
    final_items: list[tuple[str, bytes]] = []
    for p in src_files:
        cached = reusable.get(p.stem)
        if cached is not None:
            final_items.append((p.stem, cached))
        else:
            to_encode.append(p)

    err = 0
    if to_encode:
        worker = partial(compress_to_webp_bytes, max_px=max_px, quality=quality)
        with ThreadPoolExecutor(max_workers=8) as pool:
            for item in pool.map(worker, to_encode, chunksize=32):
                if item is None:
                    err += 1
                else:
                    final_items.append(item)

    final_items.sort(key=lambda x: x[0])
    ok = len(final_items)

    unique_blobs: list[tuple[int, bytes]] = []
    hash_to_bid: dict[bytes, int] = {}
    map_rows: list[tuple[str, int]] = []
    for tid, blob in final_items:
        h = hashlib.sha256(blob).digest()
        bid = hash_to_bid.get(h)
        if bid is None:
            bid = len(unique_blobs)
            hash_to_bid[h] = bid
            unique_blobs.append((bid, blob))
        map_rows.append((tid, bid))

    conn = sqlite3.connect(str(tmp_db))
    try:
        conn.executescript(
            f"""
            PRAGMA page_size = {effective_page_size};
            PRAGMA journal_mode = OFF;
            PRAGMA synchronous = OFF;
            CREATE TABLE cover_blobs (
                blob_id INTEGER PRIMARY KEY,
                webp BLOB NOT NULL
            );
            CREATE TABLE cover_map (
                topic_id TEXT PRIMARY KEY NOT NULL,
                blob_id INTEGER NOT NULL
            ) WITHOUT ROWID;
            CREATE TABLE covers_meta (
                key TEXT PRIMARY KEY NOT NULL,
                value TEXT NOT NULL
            );
            """
        )
        conn.executemany("INSERT INTO cover_blobs(blob_id, webp) VALUES (?, ?)", unique_blobs)
        conn.executemany("INSERT INTO cover_map(topic_id, blob_id) VALUES (?, ?)", map_rows)

        built_at = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
        conn.executemany(
            "INSERT OR REPLACE INTO covers_meta(key, value) VALUES (?, ?)",
            [
                ("schema_version", "2"),
                ("count", str(ok)),
                ("unique_blobs", str(len(unique_blobs))),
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

    if out_path.exists():
        out_path.unlink()
    shutil.move(str(tmp_db), str(out_path))
    mb = out_path.stat().st_size / (1024 * 1024)
    return ok, err, mb


def _read_existing_covers_count(covers_db: Path) -> int:
    if not covers_db.is_file():
        return 0
    try:
        c = sqlite3.connect(f"file:{covers_db}?mode=ro", uri=True)
        try:
            tables = {r[0] for r in c.execute("SELECT name FROM sqlite_master WHERE type='table'").fetchall()}
            tbl = "cover_map" if "cover_map" in tables else "covers"
            return int(c.execute(f"SELECT COUNT(*) FROM {tbl}").fetchone()[0])
        finally:
            c.close()
    except Exception:
        return 0


def build_catalog_db(covers_count: int, base_epoch: str = "") -> dict[str, int | float]:
    tmp_db = OUT_DIR / "rubooks_catalog.tmp.db"
    for p in (tmp_db, OUT_CATALOG_DB):
        if p.exists():
            p.unlink()

    llm_map: dict[str, str] = {}
    if LLM_CACHE_DB.exists():
        llm_conn = sqlite3.connect(f"file:{LLM_CACHE_DB}?mode=ro", uri=True)
        try:
            for tid, fdesc in llm_conn.execute(
                "SELECT topic_id, formatted_description FROM llm_descriptions"
            ).fetchall():
                if tid and fdesc:
                    llm_map[str(tid)] = str(fdesc)
        finally:
            llm_conn.close()

    cur_year = dt_mod.datetime.now(dt_mod.timezone.utc).year
    src = sqlite3.connect(f"file:{SRC_DB}?mode=ro", uri=True, timeout=30.0)
    try:
        src_tables = {
            str(r[0])
            for r in src.execute("SELECT name FROM sqlite_master WHERE type='table'").fetchall()
        }
        has_src_desc_table = "topic_descriptions" in src_tables
        td_cols = {
            str(r[1]).lower()
            for r in src.execute("PRAGMA table_info(topic_details)").fetchall()
        } if "topic_details" in src_tables else set()
        has_details_status = "details_status" in td_cols
        has_inline_desc = "description" in td_cols

        z_desc_by_id: dict[str, bytes] = {}
        if has_src_desc_table:
            for tid, zb in src.execute("SELECT topic_id, desc_z FROM topic_descriptions").fetchall():
                if tid and zb:
                    z_desc_by_id[str(tid)] = bytes(zb)

        where_details = "WHERE details_status = 'ok'" if has_details_status else ""
        desc_expr = "COALESCE(description, '')" if has_inline_desc else "''"
        raw_details = src.execute(
            f"""
            SELECT topic_id,
                   COALESCE(raw_title, ''),
                   COALESCE(performer, ''),
                   COALESCE(series, ''),
                   COALESCE(genres, ''),
                   COALESCE(duration, ''),
                   COALESCE(bitrate, ''),
                   COALESCE(audio_codec, ''),
                   size_bytes,
                   downloads,
                   COALESCE(registered, ''),
                   {desc_expr},
                   COALESCE(details_updated_at, 0)
            FROM topic_details
            {where_details}
            """
        ).fetchall()

        raw_topics = src.execute(
            """
            SELECT topic_id, title, author, category, size, seeders, leechers, magnet_url, cover_url
            FROM cached_topics
            """
        ).fetchall()
    finally:
        src.close()

    origin_by_tid: dict[str, int] = {}
    details_batch: list[tuple] = []
    desc_z_batch: list[tuple[str, bytes]] = []
    llm_applied = 0

    for (
        tid_raw,
        raw_title,
        performer,
        series,
        genres,
        duration,
        bitrate,
        audio_codec,
        size_bytes,
        downloads,
        registered,
        inline_desc,
        details_updated_at,
    ) in raw_details:
        tid = str(tid_raw)
        clean_dur = _clean_duration(duration)
        du_int = int(details_updated_at or 0)
        orig = _compute_origin_minutes(registered, du_int)
        if orig > 0:
            origin_by_tid[tid] = orig

        existing_z = z_desc_by_id.get(tid)
        if tid in llm_map:
            final_desc = llm_map[tid].strip()
            final_z = zlib.compress(final_desc.encode("utf-8"), level=9) if final_desc else None
            llm_applied += 1
        elif existing_z is not None:
            try:
                final_desc = zlib.decompress(existing_z).decode("utf-8", errors="replace").strip()
            except Exception:
                final_desc = (inline_desc or "").strip()
            final_z = existing_z if final_desc else None
        else:
            final_desc = (inline_desc or "").strip()
            final_z = zlib.compress(final_desc.encode("utf-8"), level=9) if final_desc else None

        rel_year = _extract_four_digit_year(raw_title, final_desc, registered, cur_year)
        details_batch.append(
            (
                tid,
                raw_title,
                performer,
                series,
                genres,
                clean_dur,
                bitrate,
                audio_codec,
                size_bytes,
                downloads,
                registered,
                rel_year,
                du_int,
            )
        )
        if final_z:
            desc_z_batch.append((tid, final_z))

    topics_batch: list[tuple] = []
    with_magnet = 0
    for tid_raw, title, author, category, size, seeders, leechers, magnet_url, cover_url in raw_topics:
        tid = str(tid_raw)
        clean_mag = _strip_magnet_dn(magnet_url)
        if clean_mag:
            with_magnet += 1
        topics_batch.append(
            (
                tid,
                title,
                author,
                category,
                size,
                int(seeders or 0),
                int(leechers or 0),
                clean_mag,
                cover_url or None,
                origin_by_tid.get(tid, 0),
            )
        )

    conn = sqlite3.connect(str(tmp_db))
    try:
        conn.executescript(
            """
            PRAGMA page_size = 8192;
            PRAGMA journal_mode = OFF;
            PRAGMA synchronous = OFF;
            CREATE TABLE cached_topics (
                topic_id TEXT PRIMARY KEY NOT NULL,
                title TEXT NOT NULL,
                author TEXT NOT NULL,
                category TEXT NOT NULL,
                size TEXT NOT NULL,
                seeders INTEGER NOT NULL,
                leechers INTEGER NOT NULL,
                magnet_url TEXT,
                cover_url TEXT,
                origin_minutes INTEGER NOT NULL DEFAULT 0
            );
            CREATE TABLE topic_details (
                topic_id TEXT PRIMARY KEY NOT NULL,
                raw_title TEXT NOT NULL DEFAULT '',
                performer TEXT NOT NULL DEFAULT '',
                series TEXT NOT NULL DEFAULT '',
                genres TEXT NOT NULL DEFAULT '',
                duration TEXT NOT NULL DEFAULT '',
                bitrate TEXT NOT NULL DEFAULT '',
                audio_codec TEXT NOT NULL DEFAULT '',
                size_bytes INTEGER,
                downloads INTEGER,
                registered TEXT NOT NULL DEFAULT '',
                release_year TEXT NOT NULL DEFAULT '',
                details_updated_at INTEGER NOT NULL DEFAULT 0
            );
            CREATE TABLE topic_descriptions (
                topic_id TEXT PRIMARY KEY NOT NULL,
                desc_z BLOB NOT NULL
            ) WITHOUT ROWID;
            CREATE TABLE catalog_meta (
                key TEXT PRIMARY KEY NOT NULL,
                value TEXT NOT NULL
            );
            """
        )
        conn.executemany(
            """
            INSERT INTO cached_topics(
                topic_id, title, author, category, size, seeders, leechers,
                magnet_url, cover_url, origin_minutes
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """,
            topics_batch,
        )
        conn.executemany(
            """
            INSERT INTO topic_details(
                topic_id, raw_title, performer, series, genres, duration,
                bitrate, audio_codec, size_bytes, downloads, registered,
                release_year, details_updated_at
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """,
            details_batch,
        )
        conn.executemany(
            "INSERT INTO topic_descriptions(topic_id, desc_z) VALUES (?, ?)",
            desc_z_batch,
        )
        conn.executescript(
            """
            CREATE INDEX idx_rubooks_title ON cached_topics(title COLLATE NOCASE);
            CREATE INDEX idx_rubooks_author ON cached_topics(author);
            CREATE INDEX idx_rubooks_seeders ON cached_topics(seeders DESC);
            CREATE INDEX idx_rubooks_has_magnet_seeders ON cached_topics((CASE WHEN magnet_url IS NOT NULL AND magnet_url != '' THEN 0 ELSE 1 END), seeders DESC, CAST(topic_id AS INTEGER) DESC);
            CREATE INDEX idx_rubooks_origin ON cached_topics(origin_minutes DESC);
            CREATE INDEX idx_rubooks_cat_origin ON cached_topics(category, origin_minutes DESC);
            CREATE INDEX idx_rubooks_performer ON topic_details(performer COLLATE NOCASE);
            """
        )

        total = len(topics_batch)
        enriched = len(details_batch)
        built_at = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
        effective_epoch = base_epoch.strip() or datetime.now(timezone.utc).strftime("%Y-%m")
        conn.executemany(
            "INSERT OR REPLACE INTO catalog_meta(key, value) VALUES (?, ?)",
            [
                ("schema_version", "2"),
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
        "schema_version": 2,
        "total": total,
        "enriched": enriched,
        "descriptions_z": len(desc_z_batch),
        "with_magnet": with_magnet,
        "llm_formatted": llm_applied,
        "db_mb": round(db_mb, 2),
    }


def _write_base_manifest_and_mirror(out_dir: Path, changed_files: list[Path]) -> None:
    files_meta: dict[str, dict] = {}
    for fname, mtable in (
        ("rubooks_catalog.db", "catalog_meta"),
        ("covers.db", "covers_meta"),
        ("covers_400q25.db", "covers_meta"),
    ):
        fpath = out_dir / fname
        if fpath.is_file():
            meta: dict[str, str] = {}
            try:
                c = sqlite3.connect(f"file:{fpath}?mode=ro", uri=True)
                try:
                    if c.execute("SELECT 1 FROM sqlite_master WHERE type='table' AND name=?", (mtable,)).fetchone():
                        meta = dict(c.execute(f"SELECT key, value FROM {mtable}").fetchall())
                finally:
                    c.close()
            except Exception:
                pass
            files_meta[fname] = {"size_bytes": fpath.stat().st_size, "meta": meta}

    cat_meta = files_meta.get("rubooks_catalog.db", {}).get("meta", {})
    manifest = {
        "schema": 1,
        "tag_name": "BASE",
        "base_epoch": cat_meta.get("base_epoch", ""),
        "built_at": cat_meta.get("built_at", ""),
        "updated_at": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "files": files_meta,
    }
    manifest_path = out_dir / "base_manifest.json"
    manifest_path.write_text(json.dumps(manifest, ensure_ascii=False, indent=2), encoding="utf-8")

    if MIRROR_RELEASES_DIR.drive and Path(f"{MIRROR_RELEASES_DIR.drive}\\").exists():
        MIRROR_RELEASES_DIR.mkdir(parents=True, exist_ok=True)
        for f in [*changed_files, manifest_path]:
            if f.is_file() and f.resolve().parent != MIRROR_RELEASES_DIR.resolve():
                shutil.copy2(f, MIRROR_RELEASES_DIR / f.name)
                print(f"Mirrored to SMB share: {MIRROR_RELEASES_DIR / f.name}")


def main() -> None:
    parser = argparse.ArgumentParser(description="Package RuBooks catalog (Schema v2) and covers databases")
    parser.add_argument(
        "--only-catalog",
        action="store_true",
        help="Build only rubooks_catalog.db (Schema v2), leaving existing covers.db and covers_400q25.db intact",
    )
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
        help="Override catalog dir (containing rubooks_catalog.db and covers/)",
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
        _write_base_manifest_and_mirror(OUT_DIR, [OUT_COVERS_400Q25_DB])
        dt = time.monotonic() - t0
        print(f"covers_400q25.db ready: count={ok}, errors={err}, size={covers_mb:.2f} MB (time {dt:.1f}s)")
        return

    rebuilt_files: list[Path] = []
    if args.only_catalog:
        ok = _read_existing_covers_count(OUT_COVERS_DB)
        print(f"Skipping covers rebuild (--only-catalog, existing covers.db count={ok}).")
    else:
        print("Packaging covers.db (WebP 240px q=10)...")
        ok, err, covers_mb = build_covers_db(max_px=240, quality=10, out_path=OUT_COVERS_DB)
        rebuilt_files.append(OUT_COVERS_DB)
        print(f"covers.db ready: count={ok}, errors={err}, size={covers_mb:.2f} MB")

        if args.with_400q25:
            print("Packaging covers_400q25.db (WebP 400px q=25)...")
            ok2, err2, covers2_mb = build_covers_db(max_px=400, quality=25, out_path=OUT_COVERS_400Q25_DB)
            rebuilt_files.append(OUT_COVERS_400Q25_DB)
            print(f"covers_400q25.db ready: count={ok2}, errors={err2}, size={covers2_mb:.2f} MB")

    print("Packaging rubooks_catalog.db (Schema v2: vertical split + zlib descriptions)...")
    stats = build_catalog_db(ok, base_epoch=args.epoch)
    rebuilt_files.append(OUT_CATALOG_DB)
    _write_base_manifest_and_mirror(OUT_DIR, rebuilt_files)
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
