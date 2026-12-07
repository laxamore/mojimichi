"""Draft extra accepted answers for every course item with an LLM (DeepSeek or Claude).

Learners type meanings from memory, and the listed meanings are a few dictionary glosses: a
right answer in other words ("sebelum" for 先, "prior" for "previous") would be marked wrong.
This asks for the other answers that should count, per item and language, and writes them to
content/answers/<lang>.json. The app accepts them but doesn't show them.
"""

from __future__ import annotations

import json
import logging
import os
import re
import sqlite3
import threading
import time
import urllib.error
import urllib.request
from concurrent.futures import ThreadPoolExecutor, as_completed
from pathlib import Path

from .generate import PRICES, Usage, _parse_json_text

log = logging.getLogger(__name__)

JAPANESE = re.compile("[぀-ヿ一-鿿]")
LANGUAGES = {"en": "English", "id": "Indonesian"}

SCHEMA = {
    "type": "object",
    "properties": {
        "items": {
            "type": "array",
            "items": {
                "type": "object",
                "properties": {"key": {"type": "string"}, "answers": {"type": "array", "items": {"type": "string"}}},
                "required": ["key", "answers"],
                "additionalProperties": False,
            },
        }
    },
    "required": ["items"],
    "additionalProperties": False,
}

INSTRUCTIONS = """\
Mojimichi is a kanji course. In reviews the learner sees a Japanese item (a kanji component, a
kanji or a word) and types its meaning in {language} from memory. The answer is checked against
the item's listed meanings, ignoring case, punctuation, notes in parentheses, a leading
"to"/"a"/"an"/"the" (English) or "yang" (Indonesian), a trailing "-nya" (Indonesian), and small
typos. A learner who knows the item but words it differently is marked wrong, which is unfair.

For each item, list the other {language} answers that should be marked correct.

Include, when they fit the item's meaning:
- Synonyms and close equivalents in common use.
- Other forms of a listed meaning with the same sense. English: singular/plural, verb/noun/
  adjective forms that a learner would naturally type, with or without "be" ("to be born" ->
  "born"), American and British spelling. Indonesian: verbs with and without affixes ("tulis",
  "menulis"), other common affixed forms with the same meaning, standard and common informal or
  variant spellings ("dahulu", "dulu"; "tidak", "tak"), and the plain word when a listed meaning
  adds a suffix or preposition ("sebelumnya" -> "sebelum").
- The core word of a long listed meaning, if that is what a learner would type.
- Kanji: meanings the kanji clearly carries in its common words, even if not listed.
- Components: the listed name is a label the course gives the shape; only add spelling variants
  and very close synonyms of that label.

Do not include:
- Meanings the item doesn't have, or words so broad or narrow that they really name something else.
- Anything already listed, or differing from a listed meaning only in the ignored ways above.
- Explanations, notes, Japanese, or romanized readings.

Lowercase, at most 12 per item, most likely first. An empty list is fine when nothing fits.
"""


def _component_items(db: sqlite3.Connection, lang: str) -> list[dict]:
    rows = db.execute(
        "SELECT c.id, c.glyph, c.name, c.name_id FROM component c JOIN path_item p ON p.item_key = 'c:' || c.id ORDER BY p.seq"
    ).fetchall()
    out = []
    for cid, glyph, name, name_id in rows:
        listed = [name_id] if lang == "id" and name_id else [name]
        brief = f"component {glyph}; listed: {', '.join(listed)}" + (f" (English name: {name})" if lang != "en" else "")
        out.append({"key": f"c:{cid}", "brief": brief, "listed": listed})
    return out


def _kanji_items(db: sqlite3.Connection, lang: str) -> list[dict]:
    rows = db.execute(
        "SELECT k.literal, k.meanings, k.meanings_id, k.primary_reading FROM kanji k JOIN path_item p ON p.item_key = 'k:' || k.literal ORDER BY p.seq"
    ).fetchall()
    out = []
    for lit, ms, ms_id, reading in rows:
        english = json.loads(ms)
        listed = json.loads(ms_id) if lang == "id" and ms_id else english
        brief = f"kanji {lit} (taught reading {reading}); listed: {'; '.join(listed)}"
        if lang != "en":
            brief += f" (English: {'; '.join(english[:8])})"
        out.append({"key": f"k:{lit}", "brief": brief, "listed": listed})
    return out


def _word_items(db: sqlite3.Connection, lang: str) -> list[dict]:
    out, seen = [], set()
    for (key,) in db.execute("SELECT item_key FROM path_item WHERE item_type = 'word' ORDER BY seq").fetchall():
        ent_seq = int(key.split(":")[1])
        if ent_seq in seen:
            continue
        seen.add(ent_seq)
        form = key.split(":", 2)[2]
        reading = db.execute("SELECT primary_reading FROM word WHERE ent_seq = ?", (ent_seq,)).fetchone()[0]
        tr = {i: json.loads(g) for i, g in db.execute("SELECT sense_idx, glosses FROM sense_tr WHERE ent_seq = ? AND lang = ?", (ent_seq, lang))}
        senses, listed = [], []
        for idx, pos, glosses in db.execute("SELECT idx, pos, glosses FROM sense WHERE ent_seq = ? ORDER BY idx", (ent_seq,)):
            english = json.loads(glosses)
            shown = tr.get(idx, english) if lang != "en" else english
            listed += shown
            line = f"{idx + 1}. [{', '.join(json.loads(pos))}] {'; '.join(shown)}"
            if lang != "en":
                line += f" (English: {'; '.join(english)})"
            senses.append(line)
        out.append({"key": f"w:{ent_seq}", "brief": f"word {form} ({reading}); listed senses: " + " | ".join(senses), "listed": listed})
    return out


def _norm(text: str) -> str:
    """Roughly what the app ignores when comparing answers."""
    s = re.sub(r"\([^)]*\)", " ", text.lower())
    s = re.sub(r"[^\w ]", " ", s.replace("-", " "))
    s = re.sub(r"\s+", " ", s).strip()
    s = re.sub(r"^(to|a|an|the|yang) ", "", s)
    return s[:-3] if s.endswith("nya") and len(s) >= 7 else s


def clean(item: dict, answers: list[str]) -> list[str]:
    listed = {_norm(m) for m in item["listed"]}
    out, seen = [], set()
    for a in answers:
        a = a.strip().lower()
        n = _norm(a)
        if not n or n in listed or n in seen or JAPANESE.search(a) or len(a) > 40:
            continue
        seen.add(n)
        out.append(a)
    return out[:12]


def _params(model: str, effort: str, lang: str, message: str) -> dict:
    return {
        "model": model,
        "max_tokens": 64000,
        "system": [{"type": "text", "text": INSTRUCTIONS.format(language=LANGUAGES[lang]), "cache_control": {"type": "ephemeral"}}],
        "output_config": {"effort": effort, "format": {"type": "json_schema", "schema": SCHEMA}},
        "messages": [{"role": "user", "content": message}],
    }


# OpenAI-style chat APIs: model -> (endpoint, environment variable holding the key).
OPENAI_STYLE = {
    "deepseek-flash": ("https://api.deepseek.com/chat/completions", "DEEPSEEK_API_KEY"),
    # The same model through the Experiential Labs gateway.
    "deepseek-v4.1-flash-1017": ("https://api.experientiallabs.ai/v1/chat/completions", "EXPLABS_API_KEY"),
}
JSON_REPLY = (
    '\nReply with only a JSON object: {"items": [{"key": "<the item key>", "answers": ["..."]}]}, '
    "one entry per item, in the order given.\n"
)


class OutOfCredit(RuntimeError):
    """The account has no balance left: no point sending the remaining requests."""


def _openai_style(model: str, effort: str, lang: str, message: str, usage: Usage) -> list[dict]:
    """One request to an OpenAI-style chat API, in JSON mode."""
    url, key_var = OPENAI_STYLE[model]
    body = json.dumps({
        "model": model,
        "messages": [
            {"role": "system", "content": INSTRUCTIONS.format(language=LANGUAGES[lang]) + JSON_REPLY},
            {"role": "user", "content": message},
        ],
        "response_format": {"type": "json_object"},
        "reasoning_effort": effort,
        "max_tokens": 32000,
    }).encode()
    headers = {"Authorization": f"Bearer {os.environ[key_var]}", "Content-Type": "application/json"}
    for attempt in range(4):
        try:
            with urllib.request.urlopen(urllib.request.Request(url, body, headers), timeout=900) as r:
                data = json.load(r)
            break
        except (urllib.error.URLError, TimeoutError) as e:
            detail = e.read().decode(errors="replace")[:300] if isinstance(e, urllib.error.HTTPError) else ""
            # DeepSeek says 402; the Experiential Labs gateway says 429 "insufficient_credits".
            if isinstance(e, urllib.error.HTTPError) and (e.code == 402 or "insufficient_credits" in detail):
                raise OutOfCredit(f"{model}: {detail}") from e
            if isinstance(e, urllib.error.HTTPError) and e.code in (400, 401, 403) or attempt == 3:
                raise RuntimeError(f"{model}: {e} {detail}") from e
            time.sleep(10 * (attempt + 1))
    u = data.get("usage", {})
    usage.input += u.get("prompt_cache_miss_tokens", u.get("prompt_tokens", 0))
    usage.cache_read += u.get("prompt_cache_hit_tokens", 0)
    usage.output += u.get("completion_tokens", 0)
    choice = data["choices"][0]
    if choice.get("finish_reason") == "length":
        raise RuntimeError("response hit max_tokens")
    return json.loads(choice["message"]["content"])["items"]


def draft_answers(
    db_path: Path, content_dir: Path, log_path: Path, lang: str, what: str, model: str, effort: str, chunk_size: int, limit: int | None,
) -> float:
    openai_style = model in OPENAI_STYLE
    if not openai_style:
        import anthropic
    client = None if openai_style else anthropic.Anthropic(max_retries=4)
    db = sqlite3.connect(db_path)
    out_path = content_dir / "answers" / f"{lang}.json"
    existing = json.loads(out_path.read_text(encoding="utf-8")) if out_path.exists() else {}
    sources = {"components": _component_items, "kanji": _kanji_items, "words": _word_items}
    items = [it for name in (sources if what == "all" else [what]) for it in sources[name](db, lang) if it["key"] not in existing]
    if limit:
        items = items[:limit]
    # Requests use numeric ids: the model can echo a kanji as its CJK compatibility twin.
    for i, it in enumerate(items):
        it["id"] = str(i)
    by_id = {it["id"]: it for it in items}
    log.info("%s/%s: %d item(s)", lang, what, len(items))

    usage = Usage()
    stop = threading.Event()

    def one(chunk: list[dict]) -> list[dict]:
        if stop.is_set():
            return []
        message = "\n".join([f"Items ({len(chunk)}):", ""] + [f"- key {it['id']}: {it['brief']}" for it in chunk])
        try:
            if openai_style:
                return _openai_style(model, effort, lang, message, usage)
            with client.messages.stream(**_params(model, effort, lang, message)) as stream:
                reply = stream.get_final_message()
            usage.add(reply.usage)
            return _parse_json_text(reply)["items"]
        except OutOfCredit as e:
            if not stop.is_set():
                stop.set()
                log.error("%s; stopping, rerun to continue where this left off", e)
            return []
        except (RuntimeError, json.JSONDecodeError, KeyError, StopIteration) as e:
            log.warning("%s", e)
            return []

    done: dict[str, list[str]] = {}
    for round_no in range(1, 3):
        pending = [it for it in items if it["key"] not in done]
        if not pending:
            break
        chunks = [pending[i : i + chunk_size] for i in range(0, len(pending), chunk_size)]
        log.info("round %d: %d request(s)", round_no, len(chunks))
        with ThreadPoolExecutor(max_workers=8) as pool:
            for n, future in enumerate(as_completed([pool.submit(one, c) for c in chunks]), start=1):
                for row in future.result():
                    it = by_id.get(str(row.get("key", "")).strip())
                    if it and isinstance(row.get("answers"), list):
                        done[it["key"]] = clean(it, row["answers"])
                # Save every few requests so an interrupted run keeps what it paid for.
                if n % 10 == 0 or n == len(chunks):
                    existing.update(done)
                    out_path.parent.mkdir(parents=True, exist_ok=True)
                    out_path.write_text(json.dumps(existing, ensure_ascii=False, indent=1, sort_keys=True) + "\n", encoding="utf-8")
                    log.info("%d/%d request(s) done, %d item(s) saved", n, len(chunks), len(done))
        if stop.is_set():
            break

    missing = [it["key"] for it in items if it["key"] not in done]
    if missing:
        log.warning("%d item(s) without a response: %s", len(missing), ", ".join(missing[:20]))
    # Gateway prices aren't known here: estimate with DeepSeek's own.
    cost = usage.cost(model if model in PRICES else "deepseek-flash", batch=False)
    with log_path.open("a", encoding="utf-8") as f:
        f.write(json.dumps({"answers": f"{lang}/{what}", "items": len(done), "model": model, "batch": False, "usage": usage.__dict__, "usd": round(cost, 4)}) + "\n")
    log.info("%s/%s: %d item(s); tokens in %d / out %d -> about $%.2f", lang, what, len(done), usage.input, usage.output, cost)
    return cost
