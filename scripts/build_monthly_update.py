from __future__ import annotations

import argparse
import hashlib
import json
import re
import shutil
import sqlite3
import subprocess
import sys
import time
import zlib
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timezone
from functools import partial
from io import BytesIO
from pathlib import Path
from PIL import Image

IMAGE_EXTS = (".jpg", ".jpeg", ".png", ".webp", ".gif")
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


def _compute_origin_minutes(registered: str | None, details_updated_at: int | None) -> int:
    if not details_updated_at or details_updated_at <= 0:
        return 0
    text = (registered or "").strip()
    if not text or EXPLICIT_REG_DATE_RE.search(text):
        return 0
    matches = AGE_UNIT_PAIR_RE.findall(text)
    if not matches:
        return 0
    age_min = 0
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
        age_min += val * mult
        matched_any = True
    if not matched_any:
        return 0
    parsed_ms = details_updated_at * 1000 if details_updated_at < 100_000_000_000 else int(details_updated_at)
    return max(1, (parsed_ms // 60_000) - age_min)


def _extract_four_digit_year(raw_title: str, description: str, registered: str) -> str:
    def _exp2(two: int) -> str:
        return str(2000 + two if two <= 35 else 1900 + two)

    m4 = DESC_YEAR_4_RE.search(description)
    if m4:
        return m4.group(1)
    m2 = DESC_YEAR_2_RE.search(description)
    if m2:
        try:
            return _exp2(int(m2.group(1)))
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
            return _exp2(int(ry))
        except ValueError:
            pass
    am = AGE_YEARS_RE.search(registered)
    if am:
        try:
            yr = datetime.now(timezone.utc).year - int(am.group(1))
            if 1995 <= yr <= 2035:
                return str(yr)
        except ValueError:
            pass
    return ""


def resolve_source_catalog_db(catalog_dir: Path) -> Path:
    primary = catalog_dir / "rubooks_catalog.db"
    if primary.is_file():
        return primary
    legacy = catalog_dir / "jabook_catalog.db"
    if legacy.is_file():
        return legacy
    return primary


def detect_default_catalog_dir() -> Path:
    here = Path(__file__).resolve()
    candidates = [
        here.parent.parent / "catalog",
        here.parent / "catalog",
        Path(r"w:\_CODE_BIG\Audiobook_base\catalog"),
        Path(r"c:\_CODE\Android\jabook\catalog"),
    ]
    for p in candidates:
        if (p / "rubooks_catalog.db").is_file() or (p / "jabook_catalog.db").is_file():
            return p
    return Path(r"w:\_CODE_BIG\Audiobook_base\catalog")


def _flatten_to_rgb(img: Image.Image) -> Image.Image:
    if img.mode == "RGB":
        return img
    if img.mode in ("RGBA", "LA") or (img.mode == "P" and "transparency" in img.info):
        rgba = img.convert("RGBA")
        bg = Image.new("RGB", rgba.size, (255, 255, 255))
        bg.paste(rgba, mask=rgba.split()[3])
        return bg
    return img.convert("RGB")


def compress_to_webp_bytes(src_path: Path, max_px: int, quality: int) -> tuple[str, bytes] | None:
    topic_id = src_path.stem
    try:
        with Image.open(src_path) as img:
            rgb = _flatten_to_rgb(img)
            rgb.thumbnail((max_px, max_px), Image.Resampling.LANCZOS)
            buf = BytesIO()
            rgb.save(buf, "WEBP", quality=quality, method=6)
            data = buf.getvalue()
            return (topic_id, data) if data else None
    except Exception:
        return None


def build_covers_delta_db(
    cover_files: list[Path],
    out_path: Path,
    *,
    max_px: int,
    quality: int,
    built_at: str,
) -> int:
    tmp_db = out_path.with_suffix(".tmp.db")
    for p in (tmp_db, out_path):
        if p.exists():
            p.unlink()

    encoded_items: list[tuple[str, bytes]] = []
    if cover_files:
        worker = partial(compress_to_webp_bytes, max_px=max_px, quality=quality)
        with ThreadPoolExecutor(max_workers=8) as pool:
            for item in pool.map(worker, sorted(cover_files, key=lambda p: p.name), chunksize=32):
                if item is not None:
                    encoded_items.append(item)

    unique_blobs: list[tuple[int, bytes]] = []
    hash_to_bid: dict[bytes, int] = {}
    map_rows: list[tuple[str, int]] = []
    for tid, blob in encoded_items:
        h = hashlib.sha256(blob).digest()
        bid = hash_to_bid.get(h)
        if bid is None:
            bid = len(unique_blobs)
            hash_to_bid[h] = bid
            unique_blobs.append((bid, blob))
        map_rows.append((tid, bid))

    ok = len(map_rows)
    conn = sqlite3.connect(str(tmp_db))
    try:
        conn.executescript(
            """
            PRAGMA page_size = 1024;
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
        if unique_blobs:
            conn.executemany("INSERT INTO cover_blobs(blob_id, webp) VALUES (?, ?)", unique_blobs)
            conn.executemany("INSERT INTO cover_map(topic_id, blob_id) VALUES (?, ?)", map_rows)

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

    shutil.move(str(tmp_db), str(out_path))
    return ok


def init_watermark_from_catalog(catalog_dir: Path, watermark_path: Path) -> int:
    """Snapshot current topics and covers timestamps into export_watermark.db."""
    src_db = resolve_source_catalog_db(catalog_dir)
    covers_dir = catalog_dir / "covers"
    cover_mtimes: dict[str, int] = {}
    if covers_dir.is_dir():
        for f in covers_dir.iterdir():
            if f.is_file() and not f.name.startswith(".") and f.suffix.lower() in IMAGE_EXTS:
                cover_mtimes[f.stem] = int(f.stat().st_mtime)

    src = sqlite3.connect(f"file:{src_db}?mode=ro", uri=True, timeout=30.0)
    try:
        rows = src.execute(
            """
            SELECT ct.topic_id,
                   COALESCE(ct.last_updated, 0),
                   COALESCE(td.details_updated_at, 0)
            FROM cached_topics ct
            LEFT JOIN topic_details td ON td.topic_id = ct.topic_id
            """
        ).fetchall()
    finally:
        src.close()

    tmp_wm = watermark_path.with_suffix(".tmp.db")
    if tmp_wm.exists():
        tmp_wm.unlink()
    wm = sqlite3.connect(str(tmp_wm))
    try:
        wm.executescript(
            """
            CREATE TABLE exported_topics (
                topic_id TEXT PRIMARY KEY NOT NULL,
                last_updated INTEGER NOT NULL,
                details_updated_at INTEGER NOT NULL,
                cover_mtime INTEGER NOT NULL
            );
            CREATE TABLE wm_meta (
                key TEXT PRIMARY KEY NOT NULL,
                value TEXT NOT NULL
            );
            """
        )
        wm.executemany(
            "INSERT OR REPLACE INTO exported_topics(topic_id, last_updated, details_updated_at, cover_mtime) VALUES (?, ?, ?, ?)",
            [(tid, int(lu), int(du), cover_mtimes.get(tid, 0)) for tid, lu, du in rows],
        )
        wm.execute(
            "INSERT OR REPLACE INTO wm_meta(key, value) VALUES ('updated_at', ?)",
            (datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),),
        )
        wm.commit()
    finally:
        wm.close()
    if watermark_path.exists():
        watermark_path.unlink()
    shutil.move(str(tmp_wm), str(watermark_path))
    return len(rows)


def merge_sqlite_dbs(
    source_paths: list[Path],
    out_path: Path,
    table_mode: str,  # "catalog" | "covers"
    built_at: str,
) -> int:
    tmp_db = out_path.with_suffix(".tmp.db")
    for p in (tmp_db, out_path):
        if p.exists():
            p.unlink()

    dst = sqlite3.connect(str(tmp_db))
    count = 0
    try:
        if table_mode == "catalog":
            dst.executescript(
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
            for p in source_paths:
                pconn = sqlite3.connect(f"file:{p}?mode=ro", uri=True)
                try:
                    ptables = {r[0] for r in pconn.execute("SELECT name FROM sqlite_master WHERE type='table'").fetchall()}
                    ct_cols = {r[1].lower() for r in pconn.execute("PRAGMA table_info(cached_topics)").fetchall()}
                    td_cols = {r[1].lower() for r in pconn.execute("PRAGMA table_info(topic_details)").fetchall()} if "topic_details" in ptables else set()

                    z_map: dict[str, bytes] = {}
                    if "topic_descriptions" in ptables:
                        for tid, zb in pconn.execute("SELECT topic_id, desc_z FROM topic_descriptions").fetchall():
                            if tid and zb:
                                z_map[str(tid)] = bytes(zb)

                    origin_by_tid: dict[str, int] = {}
                    if "topic_details" in ptables:
                        desc_col = "COALESCE(description, '')" if "description" in td_cols else "''"
                        yr_col = "COALESCE(release_year, '')" if "release_year" in td_cols else "''"
                        det_rows = pconn.execute(
                            f"""
                            SELECT topic_id, COALESCE(raw_title, ''), COALESCE(performer, ''),
                                   COALESCE(series, ''), COALESCE(genres, ''), COALESCE(duration, ''),
                                   COALESCE(bitrate, ''), COALESCE(audio_codec, ''), size_bytes,
                                   downloads, COALESCE(registered, ''), {yr_col}, {desc_col},
                                   COALESCE(details_updated_at, 0)
                            FROM topic_details
                            """
                        ).fetchall()
                        td_batch = []
                        dz_batch = []
                        for (tid_r, rt, perf, ser, gen, dur, br, ac, sb, dl, reg, yr, desc_txt, du) in det_rows:
                            tid = str(tid_r)
                            du_i = int(du or 0)
                            orig = _compute_origin_minutes(reg, du_i)
                            if orig > 0:
                                origin_by_tid[tid] = orig
                            zb = z_map.get(tid)
                            if zb is not None:
                                try:
                                    full_desc = zlib.decompress(zb).decode("utf-8", errors="replace")
                                except Exception:
                                    full_desc = desc_txt or ""
                            else:
                                full_desc = (desc_txt or "").strip()
                                zb = zlib.compress(full_desc.encode("utf-8"), level=9) if full_desc else None
                            final_yr = yr or _extract_four_digit_year(rt, full_desc, reg)
                            td_batch.append((tid, rt, perf, ser, gen, _clean_duration(dur), br, ac, sb, dl, reg, final_yr, du_i))
                            if zb:
                                dz_batch.append((tid, zb))
                        dst.executemany(
                            """
                            INSERT OR REPLACE INTO topic_details(
                                topic_id, raw_title, performer, series, genres, duration,
                                bitrate, audio_codec, size_bytes, downloads, registered,
                                release_year, details_updated_at
                            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                            """,
                            td_batch,
                        )
                        if dz_batch:
                            dst.executemany("INSERT OR REPLACE INTO topic_descriptions(topic_id, desc_z) VALUES (?, ?)", dz_batch)

                    orig_expr = "COALESCE(origin_minutes, 0)" if "origin_minutes" in ct_cols else "0"
                    ct_rows = pconn.execute(
                        f"SELECT topic_id, title, author, category, size, seeders, leechers, magnet_url, cover_url, {orig_expr} FROM cached_topics"
                    ).fetchall()
                    ct_batch = [
                        (
                            str(tid_r),
                            title,
                            author,
                            cat,
                            sz,
                            int(sd or 0),
                            int(lc or 0),
                            _strip_magnet_dn(mag),
                            cov or None,
                            int(orig_v) if int(orig_v or 0) > 0 else origin_by_tid.get(str(tid_r), 0),
                        )
                        for (tid_r, title, author, cat, sz, sd, lc, mag, cov, orig_v) in ct_rows
                    ]
                    dst.executemany(
                        """
                        INSERT OR REPLACE INTO cached_topics(
                            topic_id, title, author, category, size, seeders, leechers,
                            magnet_url, cover_url, origin_minutes
                        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                        ct_batch,
                    )
                    dst.commit()
                finally:
                    pconn.close()
            count = dst.execute("SELECT COUNT(*) FROM cached_topics").fetchone()[0]
            enriched = dst.execute("SELECT COUNT(*) FROM topic_details").fetchone()[0]
            dst.executemany(
                "INSERT OR REPLACE INTO catalog_meta(key, value) VALUES (?, ?)",
                [
                    ("schema_version", "2"),
                    ("built_at", built_at),
                    ("total_books", str(count)),
                    ("enriched_books", str(enriched)),
                ],
            )
            dst.commit()
        else:
            dst.executescript(
                """
                PRAGMA page_size = 1024;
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
            meta_copy: dict[str, str] = {}
            merged_by_tid: dict[str, bytes] = {}
            for p in source_paths:
                pconn = sqlite3.connect(f"file:{p}?mode=ro", uri=True)
                try:
                    ptables = {r[0] for r in pconn.execute("SELECT name FROM sqlite_master WHERE type='table'").fetchall()}
                    if "cover_map" in ptables and "cover_blobs" in ptables:
                        rows_cov = pconn.execute("SELECT m.topic_id, b.webp FROM cover_map m JOIN cover_blobs b ON b.blob_id = m.blob_id").fetchall()
                    elif "covers" in ptables:
                        rows_cov = pconn.execute("SELECT topic_id, webp FROM covers").fetchall()
                    else:
                        rows_cov = []
                    for tid_c, wb in rows_cov:
                        if tid_c and wb:
                            merged_by_tid[str(tid_c)] = bytes(wb)
                    if "covers_meta" in ptables:
                        for k, v in pconn.execute("SELECT key, value FROM covers_meta").fetchall():
                            meta_copy[str(k)] = str(v)
                finally:
                    pconn.close()

            unique_blobs: list[tuple[int, bytes]] = []
            hash_to_bid: dict[bytes, int] = {}
            map_rows: list[tuple[str, int]] = []
            for tid_c in sorted(merged_by_tid):
                blob = merged_by_tid[tid_c]
                h = hashlib.sha256(blob).digest()
                bid = hash_to_bid.get(h)
                if bid is None:
                    bid = len(unique_blobs)
                    hash_to_bid[h] = bid
                    unique_blobs.append((bid, blob))
                map_rows.append((tid_c, bid))

            if unique_blobs:
                dst.executemany("INSERT INTO cover_blobs(blob_id, webp) VALUES (?, ?)", unique_blobs)
                dst.executemany("INSERT INTO cover_map(topic_id, blob_id) VALUES (?, ?)", map_rows)
            count = len(map_rows)
            meta_copy["schema_version"] = "2"
            meta_copy["count"] = str(count)
            meta_copy["unique_blobs"] = str(len(unique_blobs))
            meta_copy["built_at"] = built_at
            dst.executemany(
                "INSERT OR REPLACE INTO covers_meta(key, value) VALUES (?, ?)",
                list(meta_copy.items()),
            )
            dst.commit()

        dst.execute("PRAGMA journal_mode = DELETE;")
        dst.execute("VACUUM;")
        dst.commit()
    finally:
        dst.close()

    shutil.move(str(tmp_db), str(out_path))
    return count


def build_monthly_patch(
    *,
    catalog_dir: Path,
    patches_dir: Path,
    patch_id: str,
    base_epoch: str,
    cumulative_every: int,
    force_cumulative: bool,
    publish: bool,
    repo: str,
    hf_repo: str,
    dry_run: bool,
) -> dict:
    src_db = resolve_source_catalog_db(catalog_dir)
    covers_dir = catalog_dir / "covers"
    watermark_path = catalog_dir / "export_watermark.db"
    patches_dir.mkdir(parents=True, exist_ok=True)
    manifest_path = patches_dir / "updates_manifest.json"

    if not src_db.is_file():
        raise FileNotFoundError(f"База не найдена: {src_db}")

    if not watermark_path.is_file():
        raise FileNotFoundError(
            f"Не найден файл состояния {watermark_path}. Сначала запустите --init-watermark или package_catalog_release.py"
        )

    wm = sqlite3.connect(f"file:{watermark_path}?mode=ro", uri=True)
    try:
        prev_state = {
            r[0]: (r[1], r[2], r[3])
            for r in wm.execute("SELECT topic_id, last_updated, details_updated_at, cover_mtime FROM exported_topics")
        }
    finally:
        wm.close()

    cover_files_by_id: dict[str, tuple[Path, int]] = {}
    if covers_dir.is_dir():
        for f in covers_dir.iterdir():
            if f.is_file() and not f.name.startswith(".") and f.suffix.lower() in IMAGE_EXTS:
                cover_files_by_id[f.stem] = (f, int(f.stat().st_mtime))

    src = sqlite3.connect(f"file:{src_db}?mode=ro", uri=True, timeout=30.0)
    try:
        current_rows = src.execute(
            """
            SELECT ct.topic_id, COALESCE(ct.last_updated, 0), COALESCE(td.details_updated_at, 0)
            FROM cached_topics ct
            LEFT JOIN topic_details td ON td.topic_id = ct.topic_id
            """
        ).fetchall()

        changed_ids: list[str] = []
        changed_cover_files: list[Path] = []
        new_watermark_rows: list[tuple[str, int, int, int]] = []

        for tid, lu, du in current_rows:
            prev = prev_state.get(tid)
            cov_info = cover_files_by_id.get(tid)
            cov_mtime = cov_info[1] if cov_info else 0
            if prev is None or int(lu) > prev[0] or int(du) > prev[1]:
                changed_ids.append(tid)
            if cov_info and (prev is None or cov_mtime > prev[2]):
                changed_cover_files.append(cov_info[0])
            new_watermark_rows.append((tid, int(lu), int(du), cov_mtime))

        print(f"[Delta {patch_id}] Изменённых/новых книг: {len(changed_ids)}, новых/обновлённых обложек: {len(changed_cover_files)}")

        if not changed_ids and not changed_cover_files:
            print("[Delta] Изменений с момента последнего экспорта не найдено. Новый патч не требуется.")
            if manifest_path.is_file():
                return json.loads(manifest_path.read_text(encoding="utf-8"))
            return {
                "schema": 1,
                "base_epoch": base_epoch,
                "base_built_at": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
                "updated_at": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
                "patches": [],
            }

        built_at = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
        cat_asset_name = f"catalog_delta_{patch_id}.db"
        cov_asset_name = f"covers_delta_{patch_id}.db"
        hires_asset_name = f"covers_400q25_delta_{patch_id}.db"

        cat_out = patches_dir / cat_asset_name
        cov_out = patches_dir / cov_asset_name
        hires_out = patches_dir / hires_asset_name

        # Preserve entries already published in this month's delta so re-publishing in the same month
        # stays cumulative instead of overwriting earlier updates of the same patch_id.
        if cat_out.is_file():
            try:
                prev_cat = sqlite3.connect(f"file:{cat_out}?mode=ro", uri=True)
                try:
                    existing_tids = [r[0] for r in prev_cat.execute("SELECT topic_id FROM cached_topics").fetchall()]
                finally:
                    prev_cat.close()
                seen_ids = set(changed_ids)
                for tid in existing_tids:
                    if tid not in seen_ids:
                        changed_ids.append(tid)
                        seen_ids.add(tid)
            except sqlite3.Error:
                pass

        for existing_cov_db in (hires_out, cov_out):
            if existing_cov_db.is_file():
                try:
                    prev_cov = sqlite3.connect(f"file:{existing_cov_db}?mode=ro", uri=True)
                    try:
                        ptables = {r[0] for r in prev_cov.execute("SELECT name FROM sqlite_master WHERE type='table'").fetchall()}
                        cov_tbl = "cover_map" if "cover_map" in ptables else "covers"
                        existing_cov_tids = [r[0] for r in prev_cov.execute(f"SELECT topic_id FROM {cov_tbl}").fetchall()]
                    finally:
                        prev_cov.close()
                    seen_cover_paths = {p.resolve() for p in changed_cover_files}
                    for tid in existing_cov_tids:
                        cov_info = cover_files_by_id.get(tid)
                        if cov_info and cov_info[0].resolve() not in seen_cover_paths:
                            changed_cover_files.append(cov_info[0])
                            seen_cover_paths.add(cov_info[0].resolve())
                except sqlite3.Error:
                    pass

        # Export matching rows into monthly catalog delta DB (Schema v2)
        tmp_cat = cat_out.with_suffix(".tmp.db")
        for p in (tmp_cat, cat_out):
            if p.exists():
                p.unlink()

        src_tables = {r[0] for r in src.execute("SELECT name FROM sqlite_master WHERE type='table'").fetchall()}
        has_src_desc_table = "topic_descriptions" in src_tables
        src_td_cols = {r[1].lower() for r in src.execute("PRAGMA table_info(topic_details)").fetchall()} if "topic_details" in src_tables else set()
        src_ct_cols = {r[1].lower() for r in src.execute("PRAGMA table_info(cached_topics)").fetchall()}
        has_inline_desc = "description" in src_td_cols
        has_rel_year = "release_year" in src_td_cols
        has_details_status = "details_status" in src_td_cols
        has_origin_col = "origin_minutes" in src_ct_cols

        dst = sqlite3.connect(str(tmp_cat))
        try:
            dst.executescript(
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
            for i in range(0, len(changed_ids), 500):
                chunk = changed_ids[i : i + 500]
                placeholders = ",".join("?" for _ in chunk)
                z_chunk_map: dict[str, bytes] = {}
                if has_src_desc_table:
                    for tid_z, zb in src.execute(
                        f"SELECT topic_id, desc_z FROM topic_descriptions WHERE topic_id IN ({placeholders})",
                        chunk,
                    ).fetchall():
                        if tid_z and zb:
                            z_chunk_map[str(tid_z)] = bytes(zb)

                origin_chunk_map: dict[str, int] = {}
                if "topic_details" in src_tables:
                    status_cond = "details_status = 'ok' AND " if has_details_status else ""
                    desc_expr = "COALESCE(description, '')" if has_inline_desc else "''"
                    yr_expr = "COALESCE(release_year, '')" if has_rel_year else "''"
                    det_rows = src.execute(
                        f"""
                        SELECT topic_id, COALESCE(raw_title, ''), COALESCE(performer, ''),
                               COALESCE(series, ''), COALESCE(genres, ''), COALESCE(duration, ''),
                               COALESCE(bitrate, ''), COALESCE(audio_codec, ''), size_bytes,
                               downloads, COALESCE(registered, ''), {yr_expr}, {desc_expr},
                               COALESCE(details_updated_at, 0)
                        FROM topic_details
                        WHERE {status_cond}topic_id IN ({placeholders})
                        """,
                        chunk,
                    ).fetchall()
                    td_batch = []
                    dz_batch = []
                    for (tid_r, rt, perf, ser, gen, dur, br, ac, sb, dl, reg, yr, desc_txt, du) in det_rows:
                        tid = str(tid_r)
                        du_i = int(du or 0)
                        orig = _compute_origin_minutes(reg, du_i)
                        if orig > 0:
                            origin_chunk_map[tid] = orig
                        zb = z_chunk_map.get(tid)
                        if zb is not None:
                            try:
                                full_desc = zlib.decompress(zb).decode("utf-8", errors="replace")
                            except Exception:
                                full_desc = desc_txt or ""
                        else:
                            full_desc = (desc_txt or "").strip()
                            zb = zlib.compress(full_desc.encode("utf-8"), level=9) if full_desc else None
                        final_yr = yr or _extract_four_digit_year(rt, full_desc, reg)
                        td_batch.append((tid, rt, perf, ser, gen, _clean_duration(dur), br, ac, sb, dl, reg, final_yr, du_i))
                        if zb:
                            dz_batch.append((tid, zb))
                    dst.executemany(
                        """
                        INSERT OR REPLACE INTO topic_details(
                            topic_id, raw_title, performer, series, genres, duration,
                            bitrate, audio_codec, size_bytes, downloads, registered,
                            release_year, details_updated_at
                        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                        td_batch,
                    )
                    if dz_batch:
                        dst.executemany("INSERT OR REPLACE INTO topic_descriptions(topic_id, desc_z) VALUES (?, ?)", dz_batch)

                orig_expr = "COALESCE(origin_minutes, 0)" if has_origin_col else "0"
                ct_rows = src.execute(
                    f"SELECT topic_id, title, author, category, size, seeders, leechers, magnet_url, cover_url, {orig_expr} FROM cached_topics WHERE topic_id IN ({placeholders})",
                    chunk,
                ).fetchall()
                ct_batch = [
                    (
                        str(tid_r),
                        title,
                        author,
                        cat,
                        sz,
                        int(sd or 0),
                        int(lc or 0),
                        _strip_magnet_dn(mag),
                        cov or None,
                        int(orig_v) if int(orig_v or 0) > 0 else origin_chunk_map.get(str(tid_r), 0),
                    )
                    for (tid_r, title, author, cat, sz, sd, lc, mag, cov, orig_v) in ct_rows
                ]
                dst.executemany(
                    """
                    INSERT OR REPLACE INTO cached_topics(
                        topic_id, title, author, category, size, seeders, leechers,
                        magnet_url, cover_url, origin_minutes
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                    ct_batch,
                )
            dst.commit()
            topics_cnt = dst.execute("SELECT COUNT(*) FROM cached_topics").fetchone()[0]
            details_cnt = dst.execute("SELECT COUNT(*) FROM topic_details").fetchone()[0]
            dst.executemany(
                "INSERT OR REPLACE INTO catalog_meta(key, value) VALUES (?, ?)",
                [
                    ("schema_version", "2"),
                    ("patch_id", patch_id),
                    ("base_epoch", base_epoch),
                    ("built_at", built_at),
                    ("total_books", str(topics_cnt)),
                    ("enriched_books", str(details_cnt)),
                ],
            )
            dst.commit()
            dst.execute("PRAGMA journal_mode = DELETE;")
            dst.execute("VACUUM;")
            dst.commit()
        finally:
            dst.close()
        shutil.move(str(tmp_cat), str(cat_out))
    finally:
        src.close()

    cov_cnt = build_covers_delta_db(changed_cover_files, cov_out, max_px=240, quality=10, built_at=built_at)
    hires_cnt = build_covers_delta_db(changed_cover_files, hires_out, max_px=400, quality=25, built_at=built_at)

    if manifest_path.is_file():
        manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    else:
        manifest = {
            "schema": 1,
            "base_epoch": base_epoch,
            "base_built_at": built_at,
            "updated_at": built_at,
            "patches": [],
        }

    manifest["base_epoch"] = manifest.get("base_epoch") or base_epoch
    manifest["updated_at"] = built_at

    patches_list: list[dict] = [p for p in manifest.get("patches", []) if p.get("id") != patch_id]
    patches_list.append(
        {
            "id": patch_id,
            "kind": "monthly",
            "title": patch_id,
            "base_epoch": manifest["base_epoch"],
            "created_at": built_at,
            "supersedes": [],
            "topics_count": topics_cnt,
            "details_count": details_cnt,
            "covers_count": cov_cnt,
            "hires_covers_count": hires_cnt,
            "catalog_asset": cat_asset_name,
            "covers_asset": cov_asset_name,
            "covers_hires_asset": hires_asset_name,
        }
    )

    # Auto-consolidate monthly patches into a cumulative patch every N months (default: 6)
    obsolete_assets: list[str] = []
    monthly_pending = [p for p in patches_list if p.get("kind") == "monthly"]
    if cumulative_every > 0 and (force_cumulative or len(monthly_pending) >= cumulative_every):
        cum_id = f"{monthly_pending[0]['id']}_to_{monthly_pending[-1]['id']}"
        cum_cat_name = f"catalog_cumul_{cum_id}.db"
        cum_cov_name = f"covers_cumul_{cum_id}.db"
        cum_hires_name = f"covers_400q25_cumul_{cum_id}.db"

        cat_parts = [patches_dir / p["catalog_asset"] for p in monthly_pending if (patches_dir / p["catalog_asset"]).is_file()]
        cov_parts = [patches_dir / p["covers_asset"] for p in monthly_pending if (patches_dir / p["covers_asset"]).is_file()]
        hi_parts = [patches_dir / p["covers_hires_asset"] for p in monthly_pending if (patches_dir / p["covers_hires_asset"]).is_file()]

        cum_topics = merge_sqlite_dbs(cat_parts, patches_dir / cum_cat_name, "catalog", built_at) if cat_parts else 0
        cum_cov = merge_sqlite_dbs(cov_parts, patches_dir / cum_cov_name, "covers", built_at) if cov_parts else 0
        cum_hi = merge_sqlite_dbs(hi_parts, patches_dir / cum_hires_name, "covers", built_at) if hi_parts else 0

        superseded_ids = [p["id"] for p in monthly_pending]
        for p in monthly_pending:
            for key in ("catalog_asset", "covers_asset", "covers_hires_asset"):
                fname = p.get(key)
                if fname:
                    obsolete_assets.append(fname)
                    local_f = patches_dir / fname
                    if local_f.is_file():
                        local_f.unlink()

        patches_list = [p for p in patches_list if p.get("kind") != "monthly"]
        patches_list.append(
            {
                "id": cum_id,
                "kind": "cumulative",
                "title": f"{monthly_pending[0]['id']} – {monthly_pending[-1]['id']}",
                "base_epoch": manifest["base_epoch"],
                "created_at": built_at,
                "supersedes": superseded_ids,
                "topics_count": cum_topics,
                "details_count": cum_topics,
                "covers_count": cum_cov,
                "hires_covers_count": cum_hi,
                "catalog_asset": cum_cat_name,
                "covers_asset": cum_cov_name,
                "covers_hires_asset": cum_hires_name,
            }
        )
        print(f"[Cumulative {cum_id}] Объединено {len(monthly_pending)} мес. патчей -> {cum_topics} книг, {cum_cov} обложек.")

    manifest["patches"] = patches_list
    manifest_path.write_text(json.dumps(manifest, ensure_ascii=False, indent=2), encoding="utf-8")

    if not dry_run:
        wm_rw = sqlite3.connect(str(watermark_path))
        try:
            wm_rw.executemany(
                "INSERT OR REPLACE INTO exported_topics(topic_id, last_updated, details_updated_at, cover_mtime) VALUES (?, ?, ?, ?)",
                new_watermark_rows,
            )
            wm_rw.execute("INSERT OR REPLACE INTO wm_meta(key, value) VALUES ('updated_at', ?)", (built_at,))
            wm_rw.commit()
        finally:
            wm_rw.close()

        mirror_updates_dir = Path(r"Z:\0\RuBooks\releases\updates")
        if mirror_updates_dir.drive and Path(f"{mirror_updates_dir.drive}\\").exists():
            mirror_updates_dir.mkdir(parents=True, exist_ok=True)
            shutil.copy2(manifest_path, mirror_updates_dir / "updates_manifest.json")
            for p in manifest.get("patches", []):
                for key in ("catalog_asset", "covers_asset", "covers_hires_asset"):
                    fname = p.get(key)
                    if fname and (patches_dir / fname).is_file():
                        shutil.copy2(patches_dir / fname, mirror_updates_dir / fname)
            for old_name in obsolete_assets:
                old_mirror = mirror_updates_dir / old_name
                if old_mirror.is_file():
                    old_mirror.unlink()
            print(f"[SMB Mirror] Синхронизированы патчи UPDATES -> {mirror_updates_dir}")

    if publish:
        publish_updates_release(repo=repo, patches_dir=patches_dir, manifest=manifest, obsolete_assets=obsolete_assets)

    if hf_repo:
        from huggingface_hub import HfApi
        from publish_huggingface import resolve_repo_id, upload_updates

        api = HfApi()
        resolved_hf = resolve_repo_id(api, "" if hf_repo == "auto" else hf_repo, "RuBooks-Catalog")
        api.create_repo(repo_id=resolved_hf, repo_type="dataset", private=False, exist_ok=True)
        upload_updates(api, resolved_hf, patches_dir, manifest, obsolete_assets, token=None)

    return manifest


def publish_updates_release(*, repo: str, patches_dir: Path, manifest: dict, obsolete_assets: list[str]) -> None:
    gh_exe = shutil.which("gh") or (r"C:\Program Files\GitHub CLI\gh.exe" if Path(r"C:\Program Files\GitHub CLI\gh.exe").is_file() else "")
    if not gh_exe:
        raise RuntimeError("GitHub CLI (gh) не найден в системе")

    upload_files: list[str] = [str(patches_dir / "updates_manifest.json")]
    for p in manifest.get("patches", []):
        for key in ("catalog_asset", "covers_asset", "covers_hires_asset"):
            fname = p.get(key)
            if fname and (patches_dir / fname).is_file():
                upload_files.append(str(patches_dir / fname))

    view = subprocess.run([gh_exe, "release", "view", "UPDATES", "--repo", repo], capture_output=True, text=True)
    if view.returncode != 0:
        notes = f"Автоматические ежемесячные и 6-месячные кумулятивные обновления каталога RuBooks (база {manifest.get('base_epoch', '')})."
        subprocess.run(
            [gh_exe, "release", "create", "UPDATES", *upload_files, "--repo", repo, "--title", "RuBooks Каталог: Обновления (UPDATES)", "--notes", notes],
            check=True,
        )
    else:
        subprocess.run(
            [gh_exe, "release", "upload", "UPDATES", *upload_files, "--repo", repo, "--clobber"],
            check=True,
        )
        for old_asset in obsolete_assets:
            subprocess.run(
                [gh_exe, "release", "delete-asset", "UPDATES", old_asset, "--repo", repo, "--yes"],
                check=False,
            )
    print(f"[GitHub] Релиз UPDATES ({repo}) обновлён ({len(upload_files)} файлов).")


def main() -> None:
    default_cat = detect_default_catalog_dir()
    parser = argparse.ArgumentParser(description="Build monthly & 6-month cumulative updates for RuBooks catalog")
    parser.add_argument("--catalog-dir", default=str(default_cat), help="Папка с jabook_catalog.db и covers/")
    parser.add_argument("--patches-dir", default="", help="Куда сохранять дельты и updates_manifest.json (по умолчанию <catalog_dir>/updates)")
    parser.add_argument("--patch-id", default=datetime.now().strftime("%Y-%m"), help="ID патча (по умолчанию текущий месяц YYYY-MM)")
    parser.add_argument("--base-epoch", default=datetime.now().strftime("%Y-%m"), help="Базовая эпоха полной БД (например 2026-12)")
    parser.add_argument("--cumulative-every", type=int, default=6, help="Через сколько месяцев объединять патчи в кумулятивный (по умолчанию 6)")
    parser.add_argument("--cumulative", action="store_true", help="Принудительно собрать кумулятивный патч прямо сейчас")
    parser.add_argument("--init-watermark", action="store_true", help="Зафиксировать текущее состояние как базовую точку без создания патча")
    parser.add_argument("--publish", action="store_true", help="Опубликовать в GitHub release UPDATES")
    parser.add_argument("--repo", default="SaidAuita/RuBooks", help="GitHub репозиторий")
    parser.add_argument("--hf-repo", default="", help="Зеркало Hugging Face Dataset (например user/RuBooks-Catalog или 'auto')")
    parser.add_argument("--dry-run", action="store_true", help="Не обновлять export_watermark.db")
    args = parser.parse_args()

    cat_dir = Path(args.catalog_dir).resolve()
    patches_dir = Path(args.patches_dir).resolve() if args.patches_dir else (cat_dir / "updates")

    if args.init_watermark:
        cnt = init_watermark_from_catalog(cat_dir, cat_dir / "export_watermark.db")
        print(f"Watermark создан: зафиксировано {cnt} книг в {cat_dir / 'export_watermark.db'}")
        return

    t0 = time.monotonic()
    manifest = build_monthly_patch(
        catalog_dir=cat_dir,
        patches_dir=patches_dir,
        patch_id=args.patch_id,
        base_epoch=args.base_epoch,
        cumulative_every=args.cumulative_every,
        force_cumulative=args.cumulative,
        publish=args.publish,
        repo=args.repo,
        hf_repo=args.hf_repo.strip(),
        dry_run=args.dry_run,
    )
    print(f"Готово за {time.monotonic() - t0:.1f}s. Активных патчей в манифесте: {len(manifest.get('patches', []))}")


if __name__ == "__main__":
    main()
