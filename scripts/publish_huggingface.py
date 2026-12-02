from __future__ import annotations

import argparse
import json
import sqlite3
import sys
import time
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

from huggingface_hub import CommitOperationAdd, CommitOperationDelete, HfApi


DEFAULT_DATASET_NAME = "RuBooks-Catalog"


def read_sqlite_meta(db_path: Path, table: str) -> dict[str, str]:
    if not db_path.is_file():
        return {}
    conn = sqlite3.connect(f"file:{db_path}?mode=ro", uri=True, timeout=15.0)
    try:
        exists = conn.execute(
            "SELECT 1 FROM sqlite_master WHERE type='table' AND name=?",
            (table,),
        ).fetchone()
        if not exists:
            return {}
        return dict(conn.execute(f"SELECT key, value FROM {table}").fetchall())
    finally:
        conn.close()


def build_base_manifest(releases_dir: Path) -> dict[str, Any]:
    files: dict[str, dict[str, Any]] = {}
    for fname, meta_table in (
        ("rubooks_catalog.db", "catalog_meta"),
        ("covers.db", "covers_meta"),
        ("covers_400q25.db", "covers_meta"),
    ):
        fpath = releases_dir / fname
        if fpath.is_file():
            files[fname] = {
                "size_bytes": fpath.stat().st_size,
                "meta": read_sqlite_meta(fpath, meta_table),
            }
    cat_meta = files.get("rubooks_catalog.db", {}).get("meta", {})
    return {
        "schema": 1,
        "tag_name": "BASE",
        "base_epoch": cat_meta.get("base_epoch", ""),
        "built_at": cat_meta.get("built_at", ""),
        "updated_at": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "files": files,
    }


def resolve_repo_id(api: HfApi, explicit_repo: str, dataset_name: str) -> str:
    if explicit_repo.strip():
        return explicit_repo.strip()
    user_info = api.whoami()
    username = user_info.get("name") or ""
    if not username:
        raise RuntimeError("Не удалось определить имя пользователя Hugging Face. Укажите --repo-id.")
    return f"{username}/{dataset_name}"


def _commit_with_retry(
    api: HfApi,
    *,
    repo_id: str,
    operations: list[Any],
    commit_message: str,
    token: str | None,
) -> None:
    if not operations:
        return
    last_err: Exception | None = None
    for attempt in range(1, 4):
        try:
            api.create_commit(
                repo_id=repo_id,
                repo_type="dataset",
                operations=operations,
                commit_message=commit_message,
                token=token,
            )
            return
        except Exception as exc:
            last_err = exc
            if attempt < 3:
                wait = attempt * 3
                print(f"[HF Retry {attempt}/3] Временная ошибка ({exc}), повтор через {wait}с...")
                time.sleep(wait)
    if last_err is not None:
        raise last_err


def upload_base(api: HfApi, repo_id: str, releases_dir: Path, token: str | None) -> None:
    required = ["rubooks_catalog.db", "covers.db"]
    optional = ["covers_400q25.db"]

    for fname in required:
        if not (releases_dir / fname).is_file():
            raise FileNotFoundError(f"Не найден файл базы: {releases_dir / fname}")

    manifest = build_base_manifest(releases_dir)
    manifest_path = releases_dir / "base_manifest.json"
    manifest_path.write_text(json.dumps(manifest, ensure_ascii=False, indent=2), encoding="utf-8")

    to_upload = required + [f for f in optional if (releases_dir / f).is_file()] + ["base_manifest.json"]
    operations = []
    for fname in to_upload:
        src = releases_dir / fname
        mb = src.stat().st_size / (1024 * 1024)
        print(f"[HF BASE] Подготовка {fname} ({mb:.1f} MB) -> {repo_id}/base/{fname}")
        operations.append(CommitOperationAdd(path_in_repo=f"base/{fname}", path_or_fileobj=str(src)))

    _commit_with_retry(
        api,
        repo_id=repo_id,
        operations=operations,
        commit_message="Update RuBooks BASE databases",
        token=token,
    )
    print(f"[HF BASE] Готово! Зеркало: https://huggingface.co/datasets/{repo_id}/tree/main/base")


def upload_updates(
    api: HfApi,
    repo_id: str,
    patches_dir: Path,
    manifest: dict[str, Any],
    obsolete_assets: list[str],
    token: str | None,
) -> None:
    manifest_path = patches_dir / "updates_manifest.json"
    if not manifest_path.is_file():
        raise FileNotFoundError(f"Не найден манифест: {manifest_path}")

    files_to_upload: list[Path] = [manifest_path]
    for p in manifest.get("patches", []):
        for key in ("catalog_asset", "covers_asset", "covers_hires_asset"):
            fname = p.get(key)
            if fname and (patches_dir / fname).is_file():
                files_to_upload.append(patches_dir / fname)

    operations: list[Any] = [
        CommitOperationAdd(path_in_repo=f"updates/{src.name}", path_or_fileobj=str(src))
        for src in files_to_upload
    ]
    if obsolete_assets:
        try:
            existing_files = set(api.list_repo_files(repo_id=repo_id, repo_type="dataset", token=token))
        except Exception:
            existing_files = set()
        for old_name in obsolete_assets:
            target = f"updates/{old_name}"
            if target in existing_files:
                operations.append(CommitOperationDelete(path_in_repo=target))

    print(f"[HF UPDATES] Коммит {len(files_to_upload)} файлов в {repo_id}/updates/ ...")
    _commit_with_retry(
        api,
        repo_id=repo_id,
        operations=operations,
        commit_message="Update RuBooks catalog patches (UPDATES)",
        token=token,
    )
    print(f"[HF UPDATES] Готово! Зеркало: https://huggingface.co/datasets/{repo_id}/tree/main/updates")


def main() -> None:
    parser = argparse.ArgumentParser(description="Upload RuBooks BASE / UPDATES databases to Hugging Face Dataset")
    parser.add_argument("--repo-id", default="", help="Hugging Face dataset repo_id (по умолчанию <user>/RuBooks-Catalog)")
    parser.add_argument("--dataset-name", default=DEFAULT_DATASET_NAME, help="Имя датасета, если --repo-id не задан")
    parser.add_argument("--token", default="", help="HF write token (опционально, если уже выполнен hf auth login)")
    parser.add_argument("--releases-dir", default=r"c:\_CODE\Android\RuBooks\releases", help="Папка с rubooks_catalog.db, covers.db, covers_400q25.db")
    parser.add_argument("--updates-dir", default="", help="Папка updates/ с updates_manifest.json и патчами (опционально)")
    parser.add_argument("--skip-base", action="store_true", help="Не загружать файлы BASE")
    parser.add_argument("--private", action="store_true", help="Создать приватный датасет (по умолчанию публичный для APK)")
    args = parser.parse_args()

    token = args.token.strip() or None
    api = HfApi(token=token)
    try:
        repo_id = resolve_repo_id(api, args.repo_id, args.dataset_name)
    except Exception as exc:
        print(
            "Ошибка авторизации Hugging Face. Выполните в терминале:\n"
            "  hf auth login\n"
            "(потребуется Access Token с правом Write: https://huggingface.co/settings/tokens)\n"
            f"Детали: {exc}",
            file=sys.stderr,
        )
        raise SystemExit(1)

    api.create_repo(repo_id=repo_id, repo_type="dataset", private=args.private, exist_ok=True, token=token)
    print(f"[HF] Репозиторий датасета готов: https://huggingface.co/datasets/{repo_id}")

    if not args.skip_base:
        upload_base(api, repo_id, Path(args.releases_dir).resolve(), token)

    if args.updates_dir:
        up_dir = Path(args.updates_dir).resolve()
        m_file = up_dir / "updates_manifest.json"
        if m_file.is_file():
            manifest = json.loads(m_file.read_text(encoding="utf-8"))
            upload_updates(api, repo_id, up_dir, manifest, [], token)


if __name__ == "__main__":
    main()
