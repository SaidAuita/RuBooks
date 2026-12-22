#!/usr/bin/env python3
"""
RuBooks Open Torrent Publisher (demonii.com + public UDP trackers + P2P seeding).

Prepares a protected `Install` folder (`Z:\\0\\RuBooks\\Install\\RuBooks_Base\\`) with the latest
catalog databases (`rubooks_catalog.db`, `covers.db`, optional `covers_400q25.db`), latest
`RuBooks-v*.apk`, generates a BitTorrent v1 `.torrent` file + `magnet.txt`, updates `base_manifest.json`
with the `torrent` metadata block, and optionally uploads `base_manifest.json` + `.torrent` + APK to Hugging Face.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import shutil
import sqlite3
import sys
import time
from datetime import datetime, timezone
from pathlib import Path
from typing import Any
from urllib.parse import quote

DEFAULT_RELEASES_DIR = Path(r"C:\_CODE\Android\RuBooks\releases")
DEFAULT_INSTALL_DIR = Path(r"Z:\0\RuBooks\Install")
DEFAULT_TORRENT_NAME = "RuBooks_Base"
DEFAULT_HF_REPO = "SaidAuitaKlg/RuBooks-Catalog"

OPEN_TRACKERS: list[str] = [
    "udp://open.demonii.com:1337/announce",
    "udp://tracker.opentrackr.org:1337/announce",
    "udp://open.stealth.si:80/announce",
    "udp://tracker.torrent.eu.org:451/announce",
    "udp://exodus.desync.com:6969/announce",
    "udp://opentor.net:6969",
]


def bencode(value: Any) -> bytes:
    if isinstance(value, bool):
        return b"i1e" if value else b"i0e"
    if isinstance(value, int):
        return f"i{value}e".encode("ascii")
    if isinstance(value, bytes):
        return f"{len(value)}:".encode("ascii") + value
    if isinstance(value, str):
        raw = value.encode("utf-8")
        return f"{len(raw)}:".encode("ascii") + raw
    if isinstance(value, (list, tuple)):
        return b"l" + b"".join(bencode(x) for x in value) + b"e"
    if isinstance(value, dict):
        items: list[tuple[bytes, Any]] = []
        for k, v in value.items():
            kb = k if isinstance(k, bytes) else str(k).encode("utf-8")
            items.append((kb, v))
        items.sort(key=lambda kv: kv[0])
        out = [b"d"]
        for kb, v in items:
            out.append(bencode(kb))
            out.append(bencode(v))
        out.append(b"e")
        return b"".join(out)
    raise TypeError(f"Unsupported bencode type: {type(value)}")


def parse_version_tuple(name: str) -> tuple[int, ...]:
    m = re.search(r"v(\d+(?:\.\d+)*)", name, flags=re.IGNORECASE)
    if not m:
        return (0,)
    return tuple(int(p) for p in m.group(1).split("."))


def find_latest_apk(*dirs: Path) -> Path | None:
    candidates: list[Path] = []
    for d in dirs:
        if d.is_dir():
            candidates.extend(d.glob("RuBooks-v*.apk"))
    if not candidates:
        return None
    candidates.sort(key=lambda p: (parse_version_tuple(p.name), p.stat().st_mtime), reverse=True)
    return candidates[0]


def copy_if_changed(src: Path, dst: Path) -> None:
    dst.parent.mkdir(parents=True, exist_ok=True)
    if dst.is_file():
        s_st = src.stat()
        d_st = dst.stat()
        if s_st.st_size == d_st.st_size and abs(s_st.st_mtime - d_st.st_mtime) < 2.0:
            print(f"  [skip] {dst.name} (unchanged, {s_st.st_size / (1024*1024):.1f} MB)")
            return
    print(f"  [copy] {src.name} -> {dst} ({src.stat().st_size / (1024*1024):.1f} MB)")
    shutil.copy2(src, dst)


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


def stage_payload(
    releases_dir: Path,
    payload_dir: Path,
    include_hires: bool,
) -> tuple[list[Path], Path | None]:
    payload_dir.mkdir(parents=True, exist_ok=True)

    for old_apk in payload_dir.glob("RuBooks-v*.apk"):
        old_apk.unlink(missing_ok=True)

    staged: list[Path] = []
    db_names = ["rubooks_catalog.db", "covers.db"]
    if include_hires:
        db_names.append("covers_400q25.db")

    for fname in db_names:
        src = releases_dir / fname
        if src.is_file():
            dst = payload_dir / fname
            copy_if_changed(src, dst)
            staged.append(dst)

    latest_apk = find_latest_apk(releases_dir)
    if latest_apk is not None:
        dst_apk = payload_dir / latest_apk.name
        copy_if_changed(latest_apk, dst_apk)
        staged.append(dst_apk)

    if not staged:
        raise RuntimeError(f"No release files found in {releases_dir}")
    return staged, latest_apk


def create_torrent(
    payload_dir: Path,
    files: list[Path],
    torrent_name: str,
    piece_length: int,
    out_torrent_path: Path,
) -> tuple[str, str, int]:
    sorted_files = sorted(files, key=lambda p: p.relative_to(payload_dir).as_posix())
    file_entries: list[dict[str, Any]] = []
    total_bytes = 0

    for fp in sorted_files:
        rel_parts = list(fp.relative_to(payload_dir).parts)
        sz = fp.stat().st_size
        total_bytes += sz
        file_entries.append({"length": sz, "path": rel_parts})

    print(
        f"[torrent] Hashing {len(sorted_files)} files "
        f"({total_bytes / (1024 * 1024):.1f} MB, piece={piece_length // 1024} KB)..."
    )
    pieces_chunks: list[bytes] = []
    buf = bytearray()
    hashed_bytes = 0
    last_pct = -1

    for fp in sorted_files:
        with fp.open("rb") as f:
            while True:
                need = piece_length - len(buf)
                chunk = f.read(need)
                if not chunk:
                    break
                buf.extend(chunk)
                hashed_bytes += len(chunk)
                if len(buf) == piece_length:
                    pieces_chunks.append(hashlib.sha1(buf).digest())
                    buf.clear()
                    pct = int((hashed_bytes * 100) / max(1, total_bytes))
                    if pct >= last_pct + 10:
                        last_pct = pct
                        print(f"  hashing... {pct}%")

    if buf:
        pieces_chunks.append(hashlib.sha1(buf).digest())
        buf.clear()

    info_dict: dict[str, Any] = {
        "files": file_entries,
        "name": torrent_name,
        "piece length": piece_length,
        "pieces": b"".join(pieces_chunks),
    }
    info_bytes = bencode(info_dict)
    info_hash_hex = hashlib.sha1(info_bytes).hexdigest().lower()

    metainfo: dict[str, Any] = {
        "announce": OPEN_TRACKERS[0],
        "announce-list": [[tr] for tr in OPEN_TRACKERS],
        "comment": "RuBooks Catalog Databases & APK (open P2P distribution via demonii.com)",
        "created by": "RuBooks publish_torrent.py",
        "creation date": int(time.time()),
        "encoding": "UTF-8",
        "info": info_dict,
    }

    out_torrent_path.parent.mkdir(parents=True, exist_ok=True)
    out_torrent_path.write_bytes(bencode(metainfo))

    tr_params = "".join(f"&tr={quote(tr, safe='')}" for tr in OPEN_TRACKERS)
    magnet_uri = f"magnet:?xt=urn:btih:{info_hash_hex}&dn={quote(torrent_name)}{tr_params}"
    return info_hash_hex, magnet_uri, total_bytes


def update_base_manifest_with_torrent(
    releases_dir: Path,
    payload_dir: Path,
    info_hash: str,
    magnet_uri: str,
    total_bytes: int,
    torrent_filename: str,
) -> Path:
    manifest_path = releases_dir / "base_manifest.json"
    if manifest_path.is_file():
        manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    else:
        cat_meta = read_sqlite_meta(payload_dir / "rubooks_catalog.db", "catalog_meta")
        manifest = {
            "schema": 1,
            "tag_name": "BASE",
            "base_epoch": cat_meta.get("base_epoch", ""),
            "built_at": cat_meta.get("built_at", ""),
            "files": {},
        }

    files_obj = manifest.setdefault("files", {})
    for fname, meta_tbl in (
        ("rubooks_catalog.db", "catalog_meta"),
        ("covers.db", "covers_meta"),
        ("covers_400q25.db", "covers_meta"),
    ):
        fp = payload_dir / fname
        if fp.is_file():
            files_obj[fname] = {
                "size_bytes": fp.stat().st_size,
                "meta": read_sqlite_meta(fp, meta_tbl),
            }

    manifest["updated_at"] = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    manifest["torrent"] = {
        "name": DEFAULT_TORRENT_NAME,
        "info_hash": info_hash,
        "magnet": magnet_uri,
        "size_bytes": total_bytes,
        "torrent_file": f"base/{torrent_filename}",
        "trackers": OPEN_TRACKERS,
    }

    raw_json = json.dumps(manifest, ensure_ascii=False, indent=2) + "\n"
    manifest_path.write_text(raw_json, encoding="utf-8")
    (payload_dir.parent / "base_manifest.json").write_text(raw_json, encoding="utf-8")
    return manifest_path


def upload_to_hf(
    repo_id: str,
    manifest_path: Path,
    torrent_path: Path,
    latest_apk: Path | None,
    upload_apk: bool,
    token: str | None,
) -> None:
    os.environ["HF_HUB_DISABLE_XET"] = "1"
    from huggingface_hub import CommitOperationAdd, HfApi

    api = HfApi(token=token)
    ops = [
        CommitOperationAdd(path_in_repo="base/base_manifest.json", path_or_fileobj=str(manifest_path)),
        CommitOperationAdd(path_in_repo=f"base/{torrent_path.name}", path_or_fileobj=str(torrent_path)),
    ]
    if upload_apk and latest_apk is not None and latest_apk.is_file():
        ops.append(CommitOperationAdd(path_in_repo=f"app/{latest_apk.name}", path_or_fileobj=str(latest_apk)))
        ops.append(CommitOperationAdd(path_in_repo="app/RuBooks-latest.apk", path_or_fileobj=str(latest_apk)))

    api.create_commit(
        repo_id=repo_id,
        repo_type="dataset",
        operations=ops,
        commit_message="Update RuBooks P2P torrent manifest & latest APK",
        token=token,
    )
    print(f"[HF] Uploaded {len(ops)} files to https://huggingface.co/datasets/{repo_id}")


def main() -> None:
    parser = argparse.ArgumentParser(description="Build & publish RuBooks_Base.torrent (demonii.com + DHT)")
    parser.add_argument("--releases-dir", default=str(DEFAULT_RELEASES_DIR))
    parser.add_argument("--install-dir", default=str(DEFAULT_INSTALL_DIR))
    parser.add_argument("--piece-kb", type=int, default=2048, help="Piece size in KB (default: 2048 = 2 MB)")
    parser.add_argument("--no-hires", action="store_true", help="Exclude covers_400q25.db from torrent")
    parser.add_argument("--upload-hf", action="store_true", help="Upload base_manifest.json + .torrent to HF")
    parser.add_argument("--upload-apk-hf", action="store_true", help="Also upload latest APK (+ RuBooks-latest.apk) to HF")
    parser.add_argument("--hf-repo", default=DEFAULT_HF_REPO)
    parser.add_argument("--hf-token", default="")
    args = parser.parse_args()

    releases_dir = Path(args.releases_dir).resolve()
    install_dir = Path(args.install_dir).resolve()
    payload_dir = install_dir / DEFAULT_TORRENT_NAME
    torrent_path = install_dir / f"{DEFAULT_TORRENT_NAME}.torrent"
    magnet_path = install_dir / "magnet.txt"

    print(f"[stage] Preparing payload in {payload_dir} ...")
    staged_files, latest_apk = stage_payload(
        releases_dir=releases_dir,
        payload_dir=payload_dir,
        include_hires=not args.no_hires,
    )

    info_hash, magnet_uri, total_bytes = create_torrent(
        payload_dir=payload_dir,
        files=staged_files,
        torrent_name=DEFAULT_TORRENT_NAME,
        piece_length=args.piece_kb * 1024,
        out_torrent_path=torrent_path,
    )
    magnet_path.write_text(magnet_uri + "\n", encoding="utf-8")
    shutil.copy2(torrent_path, releases_dir / torrent_path.name)

    manifest_path = update_base_manifest_with_torrent(
        releases_dir=releases_dir,
        payload_dir=payload_dir,
        info_hash=info_hash,
        magnet_uri=magnet_uri,
        total_bytes=total_bytes,
        torrent_filename=torrent_path.name,
    )

    print("\n=== RuBooks_Base Torrent Ready ===")
    print(f"  Payload dir : {payload_dir}")
    print(f"  Torrent file: {torrent_path}")
    print(f"  Total size  : {total_bytes / (1024 * 1024 * 1024):.2f} GB ({total_bytes} bytes)")
    print(f"  InfoHash    : {info_hash}")
    print(f"  Magnet      : {magnet_uri}")
    print(f"  Manifest    : {manifest_path}")

    if args.upload_hf or args.upload_apk_hf:
        upload_to_hf(
            repo_id=args.hf_repo,
            manifest_path=manifest_path,
            torrent_path=torrent_path,
            latest_apk=latest_apk,
            upload_apk=args.upload_apk_hf,
            token=args.hf_token.strip() or None,
        )


if __name__ == "__main__":
    main()
