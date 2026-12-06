from __future__ import annotations

import argparse
import hashlib
import json
import sqlite3
import sys
import time
import urllib.error
import urllib.request
from datetime import datetime, timezone
from pathlib import Path

SRC_CATALOG_DB = Path(r"c:\_CODE\Android\jabook\catalog\jabook_catalog.db")
CACHE_DB = Path(r"c:\_CODE\Android\RuBooks\test_data\llm_descriptions_cache.db")
DEFAULT_URL = "http://127.0.0.1:1234/v1/chat/completions"
DEFAULT_MODEL = "qwen/qwen3-4b-2507"

SYSTEM_PROMPT = (
    "Ты редактор карточки аудиокниги. Приведи сырое описание с торрент-трекера в аккуратный, читаемый вид на русском языке.\n"
    "Строгие правила:\n"
    "1. Ничего не выдумывай и не добавляй от себя, сохраняй все факты, имена и названия.\n"
    "2. Удали дублирующие технические строки в начале (Год выпуска, Фамилия автора, Имя автора, Автор, Исполнитель, Цикл/серия, Номер книги, Жанр, Аудиокодек, Битрейт, Вид битрейта, Частота дискретизации, Количество каналов, Время звучания, Тип аудиокниги).\n"
    "3. Полезные издательские данные (например, Издательство, Переводчик, Режиссёр, В ролях) выводи ТОЛЬКО если они реально указаны в исходнике, по одной строке вида **Издательство:** Союз. Если какого-то поля нет в тексте — НЕ упоминай его и НЕ пиши «не указано» или слово «Метка».\n"
    "4. Удали мусор трекера в конце («Набор в группу «Хранители»...», «Помогите сохранить редкие раздачи», «Альтернативные начитки», «Помощь | Донаты | Donations»).\n"
    "5. Не пиши слово «Описание :» перед аннотацией. Основной текст разбей на 1–3 аккуратных абзаца.\n"
    "6. Если в тексте есть «Содержание», «Треклист» или список рассказов/глав — вынеси блок **Содержание:** и каждый пункт с новой строки с маркером `• `."
)


def init_cache_db(conn: sqlite3.Connection) -> None:
    conn.executescript(
        """
        PRAGMA journal_mode = WAL;
        PRAGMA synchronous = NORMAL;
        CREATE TABLE IF NOT EXISTS llm_descriptions (
            topic_id TEXT PRIMARY KEY NOT NULL,
            source_sha1 TEXT NOT NULL,
            formatted_description TEXT NOT NULL,
            model_id TEXT NOT NULL,
            duration_ms INTEGER NOT NULL DEFAULT 0,
            updated_at TEXT NOT NULL
        );
        CREATE TABLE IF NOT EXISTS llm_progress_state (
            key TEXT PRIMARY KEY NOT NULL,
            value TEXT NOT NULL
        );
        """
    )
    conn.commit()


def format_one(
    url: str,
    model: str,
    raw_desc: str,
    timeout: int = 120,
    disable_thinking: bool = True,
) -> str:
    body: dict[str, object] = {
        "model": model,
        "temperature": 0.0,
        "max_tokens": 1536,
        "messages": [
            {"role": "system", "content": SYSTEM_PROMPT},
            {"role": "user", "content": raw_desc[:6000]},
        ],
    }
    if disable_thinking:
        body["reasoning_effort"] = "none"
    payload = json.dumps(body, ensure_ascii=False).encode("utf-8")

    req = urllib.request.Request(
        url,
        data=payload,
        headers={"Content-Type": "application/json"},
        method="POST",
    )
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        data = json.loads(resp.read().decode("utf-8"))
    content = data["choices"][0]["message"]["content"].strip()
    if not content:
        raise ValueError("Empty response from LM Studio")
    # Clean accidental leading "Описание :" if model kept it
    if content.lower().startswith("описание :"):
        content = content[len("описание :"):].strip()
    elif content.lower().startswith("описание:"):
        content = content[len("описание:"):].strip()
    return content


def load_source_rows(db_path: Path, filter_text: str | None) -> list[tuple[str, str, str, str]]:
    import zlib
    # Open read-only so concurrent parser writes never block or fail
    src = sqlite3.connect(f"file:{db_path}?mode=ro", uri=True, timeout=30.0)
    try:
        tables = {r[0] for r in src.execute("SELECT name FROM sqlite_master WHERE type='table'").fetchall()}
        if "topic_descriptions" in tables:
            raw_rows = src.execute(
                """
                SELECT c.topic_id, c.title, c.author, z.desc_z
                FROM cached_topics c
                JOIN topic_details d ON d.topic_id = c.topic_id
                JOIN topic_descriptions z ON z.topic_id = c.topic_id
                ORDER BY CAST(c.topic_id AS INTEGER) DESC
                """
            ).fetchall()
            rows = []
            for tid, title, author, zb in raw_rows:
                try:
                    desc = zlib.decompress(zb).decode("utf-8", errors="replace").strip()
                except Exception:
                    desc = ""
                if desc:
                    rows.append((tid, title, author, desc))
        else:
            rows = src.execute(
                """
                SELECT c.topic_id, c.title, c.author, d.description
                FROM cached_topics c
                JOIN topic_details d ON d.topic_id = c.topic_id
                WHERE d.details_status = 'ok' AND d.description IS NOT NULL AND trim(d.description) != ''
                ORDER BY CAST(c.topic_id AS INTEGER) DESC
                """
            ).fetchall()
    finally:
        src.close()

    if not filter_text:
        return rows
    needle = filter_text.strip().lower()
    return [
        r for r in rows
        if needle in (r[1] or "").lower() or needle in (r[2] or "").lower()
    ]


def main() -> None:
    parser = argparse.ArgumentParser(description="Resumable batch LLM description formatter via LM Studio.")
    parser.add_argument("--source-db", type=Path, default=SRC_CATALOG_DB)
    parser.add_argument("--cache-db", type=Path, default=CACHE_DB)
    parser.add_argument("--url", default=DEFAULT_URL)
    parser.add_argument("--model", default=DEFAULT_MODEL)
    parser.add_argument("--filter", default=None, help="Case-insensitive Cyrillic filter on author or title")
    parser.add_argument("--limit", type=int, default=0, help="Max pending items to process (0 = all)")
    parser.add_argument("--force", action="store_true", help="Re-format even if already present in cache")
    parser.add_argument("--keep-thinking", action="store_true", help="Do not pass reasoning_effort=none")
    args = parser.parse_args()

    args.cache_db.parent.mkdir(parents=True, exist_ok=True)
    cache = sqlite3.connect(str(args.cache_db))
    init_cache_db(cache)

    rows = load_source_rows(args.source_db, args.filter)
    existing = {
        r[0]: r[1]
        for r in cache.execute("SELECT topic_id, source_sha1 FROM llm_descriptions").fetchall()
    }

    pending: list[tuple[str, str, str, str]] = []
    for topic_id, title, author, raw_desc in rows:
        sha1 = hashlib.sha1(raw_desc.encode("utf-8")).hexdigest()
        if args.force or existing.get(topic_id) != sha1:
            pending.append((topic_id, title, raw_desc, sha1))

    if args.limit > 0:
        pending = pending[:args.limit]

    print(
        f"Matched books: {len(rows)} | Already cached (resumed): {len(rows) - len(pending)} | To process: {len(pending)}"
    )
    if not pending:
        cache.close()
        return

    t_start = time.monotonic()
    ok = 0
    err = 0
    for idx, (topic_id, title, raw_desc, sha1) in enumerate(pending, start=1):
        t0 = time.monotonic()
        try:
            formatted = format_one(
                args.url,
                args.model,
                raw_desc,
                disable_thinking=not args.keep_thinking,
            )
            dur_ms = int((time.monotonic() - t0) * 1000)
            now = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
            cache.execute(
                """
                INSERT INTO llm_descriptions(topic_id, source_sha1, formatted_description, model_id, duration_ms, updated_at)
                VALUES (?, ?, ?, ?, ?, ?)
                ON CONFLICT(topic_id) DO UPDATE SET
                    source_sha1 = excluded.source_sha1,
                    formatted_description = excluded.formatted_description,
                    model_id = excluded.model_id,
                    duration_ms = excluded.duration_ms,
                    updated_at = excluded.updated_at
                """,
                (topic_id, sha1, formatted, args.model, dur_ms, now),
            )
            cache.executemany(
                "INSERT OR REPLACE INTO llm_progress_state(key, value) VALUES (?, ?)",
                [
                    ("last_topic_id", topic_id),
                    ("last_updated_at", now),
                    ("model", args.model),
                    ("total_cached", str(len(existing) + ok + 1)),
                ],
            )
            cache.commit()
            ok += 1
            if idx <= 3 or idx % 10 == 0 or idx == len(pending):
                elapsed = time.monotonic() - t_start
                rate = ok / elapsed if elapsed > 0 else 0.0
                eta_min = ((len(pending) - idx) / rate / 60.0) if rate > 0 else 0.0
                print(
                    f"[{idx}/{len(pending)}] {topic_id} {title[:45]!r} -> {dur_ms}ms "
                    f"(rate={rate:.2f}/s, ETA={eta_min:.1f}m)"
                )
        except Exception as exc:
            err += 1
            print(f"[{idx}/{len(pending)}] ERROR {topic_id}: {exc}", file=sys.stderr)
            time.sleep(2.0)

    total_dt = time.monotonic() - t_start
    cache.close()
    print(f"Done: ok={ok}, err={err}, elapsed={total_dt:.1f}s")


if __name__ == "__main__":
    main()
