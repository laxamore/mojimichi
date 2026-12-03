"""Translate learning-path meanings into Indonesian with the Claude API.

Kanji meanings and word senses are translated one sense at a time, with the Japanese word,
its reading and part of speech as context, so Indonesian senses stay aligned with JMdict.
Results go to content/translations/id/{kanji,words}.json, marked unverified: the app shows a
"Translated" tag and (by default) still accepts English answers for them.
"""

from __future__ import annotations

import json
import logging
import re
import sqlite3
import time
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

from .generate import PRICES, Usage, _parse_json_text

log = logging.getLogger(__name__)

JAPANESE = re.compile("[぀-ヿ一-鿿]")

SCHEMA = {
    "type": "object",
    "properties": {
        "items": {
            "type": "array",
            "items": {
                "type": "object",
                "properties": {
                    "key": {"type": "string"},
                    "senses": {"type": "array", "items": {"type": "array", "items": {"type": "string"}}},
                },
                "required": ["key", "senses"],
                "additionalProperties": False,
            },
        }
    },
    "required": ["items"],
    "additionalProperties": False,
}

INSTRUCTIONS = """\
You translate a Japanese-English dictionary into Indonesian for Mojimichi, a kanji course.
Learners type these Indonesian meanings as answers in reviews, so they must be short dictionary
glosses, not explanations.

For each item you get the Japanese headword, its reading, part of speech, and its English senses
(numbered, each a list of English glosses). Return one list of Indonesian glosses per English
sense, in the same order and with the same number of senses.

Rules
- Translate each sense on its own, using the Japanese word to pick the right meaning: English
  glosses are often ambiguous ("bank", "spring").
- 1-4 glosses per sense, most common first; lowercase; no articles or explanations. Short notes
  in parentheses are fine when needed: "pergi (ke suatu tempat)".
- Verbs: give the common active form first and add the root if it is also commonly used:
  "menulis", "tulis". Adjectives: plain form ("besar").
- Use standard Indonesian (KBBI spelling). Keep loanwords Indonesians use ("internet").
- Never copy the English unchanged unless Indonesian really uses that word.
- Kanji items: the senses are the kanji's core meanings; translate them as single concepts.
"""


def kanji_items(db: sqlite3.Connection) -> list[dict]:
    rows = db.execute(
        "SELECT k.literal, k.meanings, k.primary_reading FROM kanji k JOIN path_item p ON p.item_key = 'k:' || k.literal ORDER BY p.seq"
    ).fetchall()
    return [
        {"key": lit, "kind": "kanji", "brief": f"kanji {lit} (reading {pr}); senses: " + "; ".join(f"{i + 1}. {m}" for i, m in enumerate(json.loads(ms)[:6])),
         "senses": len(json.loads(ms)[:6]), "english": json.loads(ms)[:6]}
        for lit, ms, pr in rows
    ]


def word_items(db: sqlite3.Connection) -> list[dict]:
    """Words in the learning path, in path order."""
    rows = db.execute("SELECT item_key FROM path_item WHERE item_type = 'word' ORDER BY seq").fetchall()
    out, seen = [], set()
    for (key,) in rows:
        ent_seq = int(key.split(":")[1])
        if ent_seq in seen:
            continue
        seen.add(ent_seq)
        reading = db.execute("SELECT primary_reading FROM word WHERE ent_seq = ?", (ent_seq,)).fetchone()[0]
        out.append(_word_item(db, ent_seq, key.split(":", 2)[2], reading))
    return out


def common_word_items(db: sqlite3.Connection) -> list[dict]:
    """Every word JMdict marks as common, most frequent first: what learners look up most."""
    rows = db.execute("SELECT ent_seq, primary_form, primary_reading FROM word WHERE common = 1 ORDER BY priority, ent_seq").fetchall()
    return [_word_item(db, ent_seq, form or reading, reading) for ent_seq, form, reading in rows]


def _word_item(db: sqlite3.Connection, ent_seq: int, form: str, reading: str) -> dict:
    senses = db.execute("SELECT pos, glosses FROM sense WHERE ent_seq = ? ORDER BY idx", (ent_seq,)).fetchall()
    lines = [f"{i + 1}. [{', '.join(json.loads(pos))}] {'; '.join(json.loads(g))}" for i, (pos, g) in enumerate(senses)]
    return {
        "key": str(ent_seq), "kind": "word", "brief": f"word {form} ({reading}); senses: " + " | ".join(lines),
        "senses": len(senses), "english": [json.loads(g) for _, g in senses],
    }


def validate(item: dict, senses: list[list[str]]) -> list[str]:
    problems = []
    # Kanji senses are flattened into one meaning list, so only word senses must line up.
    if item["kind"] == "word" and len(senses) != item["senses"]:
        problems.append(f"expected {item['senses']} senses, got {len(senses)}")
        return problems
    for i, glosses in enumerate(senses):
        clean = [g.strip() for g in glosses if g.strip()]
        if not clean:
            problems.append(f"sense {i + 1} is empty")
        if any(JAPANESE.search(g) for g in clean):
            problems.append(f"sense {i + 1} contains Japanese")
        if any(len(g) > 60 for g in clean):
            problems.append(f"sense {i + 1} has a gloss that is too long; keep glosses short")
    return problems


def _params(model: str, effort: str, message: str) -> dict:
    return {
        "model": model,
        "max_tokens": 64000,
        "system": [{"type": "text", "text": INSTRUCTIONS, "cache_control": {"type": "ephemeral"}}],
        "output_config": {"effort": effort, "format": {"type": "json_schema", "schema": SCHEMA}},
        "messages": [{"role": "user", "content": message}],
    }


def _message(chunk: list[dict], feedback: dict[str, list[str]]) -> str:
    lines = [f"Translate these {len(chunk)} items:", ""]
    for it in chunk:
        lines.append(f"- key {it['id']}: {it['brief']}")
        if it["key"] in feedback:
            lines.append(f"  Previous attempt had problems, fix them: {'; '.join(feedback[it['key']])}")
    return "\n".join(lines)


def translate(
    db_path: Path, content_dir: Path, log_path: Path, what: str, model: str, effort: str, chunk_size: int, limit: int | None,
    use_batch: bool = True,
) -> float:
    import anthropic

    client = anthropic.Anthropic(max_retries=4)
    db = sqlite3.connect(db_path)
    # "common-words" adds to words.json: same format, wider selection.
    out_path = content_dir / "translations" / "id" / ("kanji.json" if what == "kanji" else "words.json")
    existing = json.loads(out_path.read_text(encoding="utf-8")) if out_path.exists() else {}
    source = {"kanji": kanji_items, "words": word_items, "common-words": common_word_items}[what]
    items = [it for it in source(db) if it["key"] not in existing]
    if limit:
        items = items[:limit]
    # Requests use numeric ids: the model can echo a kanji as its CJK compatibility twin.
    for i, it in enumerate(items):
        it["id"] = str(i)
    by_id = {it["id"]: it["key"] for it in items}
    log.info("%s: %d item(s) to translate", what, len(items))

    usage = Usage()
    feedback: dict[str, list[str]] = {}
    accepted: dict[str, list[list[str]]] = {}
    for round_no in range(1, 4):
        pending = [it for it in items if it["key"] not in accepted]
        if not pending:
            break
        chunks = [pending[i : i + chunk_size] for i in range(0, len(pending), chunk_size)]
        log.info("round %d: %d request(s)", round_no, len(chunks))
        messages = _run_batch(client, model, effort, chunks, feedback) if use_batch else _run_direct(client, model, effort, chunks, feedback)
        rows: dict[str, list[list[str]]] = {}
        for name, message in messages:
            usage.add(message.usage)
            try:
                rows.update({by_id.get(row["key"].strip(), row["key"]): row["senses"] for row in _parse_json_text(message)["items"]})
            except (RuntimeError, json.JSONDecodeError, KeyError, StopIteration) as e:
                log.warning("%s: %s", name, e)
        for it in pending:
            senses = rows.get(it["key"])
            problems = ["missing from the response"] if senses is None else validate(it, senses)
            if problems:
                feedback[it["key"]] = problems
            else:
                accepted[it["key"]] = [[g.strip() for g in s if g.strip()] for s in senses]
                feedback.pop(it["key"], None)

    for key, senses in accepted.items():
        if what == "kanji":
            existing[key] = {"meanings": list(dict.fromkeys(g for s in senses for g in s))[:8], "source_en": next(i["english"] for i in items if i["key"] == key), "verified": False}
        else:
            existing[key] = {"senses": {str(i): {"glosses": s, "source": "translated", "verified": False} for i, s in enumerate(senses)}}
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(json.dumps(existing, ensure_ascii=False, indent=1, sort_keys=True) + "\n", encoding="utf-8")
    for key, problems in feedback.items():
        log.warning("%s not translated: %s", key, "; ".join(problems))
    cost = usage.cost(model, batch=use_batch)
    with log_path.open("a", encoding="utf-8") as f:
        f.write(json.dumps({"translate": what, "items": len(accepted), "model": model, "batch": use_batch, "usage": usage.__dict__, "usd": round(cost, 4)}) + "\n")
    log.info("%s: %d translated; tokens in %d / out %d -> about $%.2f", what, len(accepted), usage.input, usage.output, cost)
    return cost


def _run_batch(client, model: str, effort: str, chunks: list[list[dict]], feedback: dict[str, list[str]]) -> list[tuple[str, object]]:
    from anthropic.types.message_create_params import MessageCreateParamsNonStreaming
    from anthropic.types.messages.batch_create_params import Request

    batch = client.messages.batches.create(requests=[
        Request(custom_id=f"chunk-{i}", params=MessageCreateParamsNonStreaming(**_params(model, effort, _message(c, feedback))))
        for i, c in enumerate(chunks)
    ])
    log.info("batch %s submitted", batch.id)
    while client.messages.batches.retrieve(batch.id).processing_status != "ended":
        time.sleep(60)
    out = []
    for r in client.messages.batches.results(batch.id):
        if r.result.type != "succeeded":
            log.warning("%s: %s", r.custom_id, r.result.type)
            continue
        out.append((r.custom_id, r.result.message))
    return out


def _run_direct(client, model: str, effort: str, chunks: list[list[dict]], feedback: dict[str, list[str]]) -> list[tuple[str, object]]:
    def one(i: int, chunk: list[dict]):
        with client.messages.stream(**_params(model, effort, _message(chunk, feedback))) as stream:
            return f"chunk-{i}", stream.get_final_message()

    with ThreadPoolExecutor(max_workers=6) as pool:
        return list(pool.map(lambda p: one(*p), enumerate(chunks)))


__all__ = ["translate", "PRICES"]
