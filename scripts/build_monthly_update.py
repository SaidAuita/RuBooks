from __future__ import annotations

import argparse
import json
import shutil
import sqlite3
import subprocess
import sys
import time
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timezone
from functools import partial
from io import BytesIO
from pathlib import Path
from PIL import Image

IMAGE_EXTS = (".jpg", ".jpeg", ".png", ".webp", ".gif")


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


def compress_to_webp_bytes(src_path: Path, max_px: int, quality: int) -> tuple[str, bytes] | None:
    topic_id = src_path.stem
    try:
        with Image.open(src_path) as img:
            if img.mode not in ("RGB", "RGBA"):
                img = img.convert("RGB")
            img.thumbnail((max_px, max_px), Image.Resampling.LANCZOS)
            buf = BytesIO()
            img.save(buf, "WEBP", quality=quality, method=6)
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

    page_size = 16384 if max_px >= 360 else 8192
    conn = sqlite3.connect(str(tmp_db))
    ok = 0
    try:
        conn.executescript(
            f"""
            PRAGMA page_size = {page_size};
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
        if cover_files:
            worker = partial(compress_to_webp_bytes, max_px=max_px, quality=quality)
            batch: list[tuple[str, bytes]] = []
            with ThreadPoolExecutor(max_workers=8) as pool:
                for item in pool.map(worker, sorted(cover_files, key=lambda p: p.name), chunksize=32):
                    if item is None:
                        continue
                    batch.append(item)
                    ok += 1
                    if len(batch) >= 500:
                        conn.executemany("INSERT OR REPLACE INTO covers(topic_id, webp) VALUES (?, ?)", batch)
                        conn.commit()
                        batch.clear()
            if batch:
                conn.executemany("INSERT OR REPLACE INTO covers(topic_id, webp) VALUES (?, ?)", batch)
                conn.commit()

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
                    torrent_url TEXT,
                    cover_url TEXT,
                    timestamp INTEGER NOT NULL,
                    last_updated INTEGER NOT NULL DEFAULT 0,
                    index_version INTEGER NOT NULL DEFAULT 1
                );
                CREATE TABLE topic_details (
                    topic_id TEXT PRIMARY KEY NOT NULL,
                    forum_id INTEGER NOT NULL DEFAULT 0,
                    forum_name TEXT NOT NULL DEFAULT '',
                    raw_title TEXT NOT NULL DEFAULT '',
                    topic_url TEXT NOT NULL DEFAULT '',
                    uploader TEXT NOT NULL DEFAULT '',
                    performer TEXT NOT NULL DEFAULT '',
                    series TEXT NOT NULL DEFAULT '',
                    genres TEXT NOT NULL DEFAULT '',
                    duration TEXT NOT NULL DEFAULT '',
                    bitrate TEXT NOT NULL DEFAULT '',
                    audio_codec TEXT NOT NULL DEFAULT '',
                    size_bytes INTEGER,
                    downloads INTEGER,
                    registered TEXT NOT NULL DEFAULT '',
                    description TEXT NOT NULL DEFAULT '',
                    cover_url TEXT,
                    cover_file TEXT,
                    cover_status TEXT NOT NULL DEFAULT 'pending',
                    details_status TEXT NOT NULL DEFAULT 'pending',
                    details_error TEXT,
                    details_updated_at INTEGER NOT NULL DEFAULT 0
                );
                CREATE TABLE catalog_meta (
                    key TEXT PRIMARY KEY NOT NULL,
                    value TEXT NOT NULL
                );
                """
            )
            for p in source_paths:
                dst.execute("ATTACH DATABASE ? AS part", (str(p),))
                dst.execute("INSERT OR REPLACE INTO main.cached_topics SELECT * FROM part.cached_topics")
                dst.execute("INSERT OR REPLACE INTO main.topic_details SELECT * FROM part.topic_details")
                dst.commit()
                dst.execute("DETACH DATABASE part")
            count = dst.execute("SELECT COUNT(*) FROM cached_topics").fetchone()[0]
            enriched = dst.execute("SELECT COUNT(*) FROM topic_details").fetchone()[0]
            dst.executemany(
                "INSERT OR REPLACE INTO catalog_meta(key, value) VALUES (?, ?)",
                [("built_at", built_at), ("total_books", str(count)), ("enriched_books", str(enriched))],
            )
            dst.commit()
        else:
            dst.executescript(
                """
                PRAGMA page_size = 16384;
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
            meta_copy: dict[str, str] = {}
            for p in source_paths:
                dst.execute("ATTACH DATABASE ? AS part", (str(p),))
                dst.execute("INSERT OR REPLACE INTO main.covers SELECT topic_id, webp FROM part.covers")
                for k, v in dst.execute("SELECT key, value FROM part.covers_meta").fetchall():
                    meta_copy[k] = v
                dst.commit()
                dst.execute("DETACH DATABASE part")
            count = dst.execute("SELECT COUNT(*) FROM covers").fetchone()[0]
            meta_copy["count"] = str(count)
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

        # Export matching rows into monthly catalog delta DB
        tmp_cat = cat_out.with_suffix(".tmp.db")
        for p in (tmp_cat, cat_out):
            if p.exists():
                p.unlink()
        dst = sqlite3.connect(str(tmp_cat))
        try:
            dst.executescript(
                """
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
                    torrent_url TEXT,
                    cover_url TEXT,
                    timestamp INTEGER NOT NULL,
                    last_updated INTEGER NOT NULL DEFAULT 0,
                    index_version INTEGER NOT NULL DEFAULT 1
                );
                CREATE TABLE topic_details (
                    topic_id TEXT PRIMARY KEY NOT NULL,
                    forum_id INTEGER NOT NULL DEFAULT 0,
                    forum_name TEXT NOT NULL DEFAULT '',
                    raw_title TEXT NOT NULL DEFAULT '',
                    topic_url TEXT NOT NULL DEFAULT '',
                    uploader TEXT NOT NULL DEFAULT '',
                    performer TEXT NOT NULL DEFAULT '',
                    series TEXT NOT NULL DEFAULT '',
                    genres TEXT NOT NULL DEFAULT '',
                    duration TEXT NOT NULL DEFAULT '',
                    bitrate TEXT NOT NULL DEFAULT '',
                    audio_codec TEXT NOT NULL DEFAULT '',
                    size_bytes INTEGER,
                    downloads INTEGER,
                    registered TEXT NOT NULL DEFAULT '',
                    description TEXT NOT NULL DEFAULT '',
                    cover_url TEXT,
                    cover_file TEXT,
                    cover_status TEXT NOT NULL DEFAULT 'pending',
                    details_status TEXT NOT NULL DEFAULT 'pending',
                    details_error TEXT,
                    details_updated_at INTEGER NOT NULL DEFAULT 0
                );
                CREATE TABLE catalog_meta (
                    key TEXT PRIMARY KEY NOT NULL,
                    value TEXT NOT NULL
                );
                """
            )
            dst.execute("ATTACH DATABASE ? AS src_full", (str(src_db),))
            for i in range(0, len(changed_ids), 500):
                chunk = changed_ids[i : i + 500]
                placeholders = ",".join("?" for _ in chunk)
                dst.execute(
                    f"INSERT OR REPLACE INTO main.cached_topics SELECT * FROM src_full.cached_topics WHERE topic_id IN ({placeholders})",
                    chunk,
                )
                dst.execute(
                    f"INSERT OR REPLACE INTO main.topic_details SELECT * FROM src_full.topic_details WHERE details_status = 'ok' AND topic_id IN ({placeholders})",
                    chunk,
                )
            dst.commit()
            dst.execute("DETACH DATABASE src_full")
            topics_cnt = dst.execute("SELECT COUNT(*) FROM cached_topics").fetchone()[0]
            details_cnt = dst.execute("SELECT COUNT(*) FROM topic_details").fetchone()[0]
            dst.executemany(
                "INSERT OR REPLACE INTO catalog_meta(key, value) VALUES (?, ?)",
                [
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
