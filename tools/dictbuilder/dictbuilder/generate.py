"""Draft mnemonics with the Claude API, one level per request.

The model never supplies facts: meanings, the taught reading, its sound keyword and the
component names all come from dict.db and are given to it. Every story it writes is checked
before it is saved (see `validate_item`); failures are sent back for a rewrite. Results are
written as drafts (`"draft": true`) to content/mnemonics/<lang>/levelNN.json.

Requires the `anthropic` package (`pip install -e ".[generate]"`) and credentials in the
environment (ANTHROPIC_API_KEY, or an `ant auth login` profile).
"""

from __future__ import annotations

import json
import logging
import re
import sqlite3
import threading
import time
import tomllib
from concurrent.futures import ThreadPoolExecutor
from dataclasses import dataclass, field
from datetime import datetime, timezone
from pathlib import Path

log = logging.getLogger(__name__)

TAUGHT = re.compile("[(（]([぀-ヿ]+)[)）]")

# USD per million tokens. Cache writes are billed at 1.25x input (5-minute TTL), reads at the
# model's cache-read rate. The Batch API halves everything.
PRICES = {
    "claude-opus-5-5": {"input": 4.00, "output": 20.00, "cache_write": 5.00, "cache_read": 0.20},
    "claude-sonnet-5-5": {"input": 2.00, "output": 10.00, "cache_write": 2.50, "cache_read": 0.20},
    # DeepSeek-V4.1-Flash, peak-hour list price (approximate; off-peak is about half).
    "deepseek-flash": {"input": 0.30, "output": 1.20, "cache_write": 0.30, "cache_read": 0.03},
}

OUTPUT_SCHEMA = {
    "type": "object",
    "properties": {
        "items": {
            "type": "array",
            "items": {
                "type": "object",
                "properties": {
                    "key": {"type": "string"},
                    "en_meaning": {"type": "string"},
                    "en_reading": {"type": "string"},
                    "id_meaning": {"type": "string"},
                    "id_reading": {"type": "string"},
                },
                "required": ["key", "en_meaning", "en_reading", "id_meaning", "id_reading"],
                "additionalProperties": False,
            },
        }
    },
    "required": ["items"],
    "additionalProperties": False,
}

INSTRUCTIONS = """\
You write mnemonics for Mojimichi, a kanji course for English and Indonesian learners. For each
item you write a meaning mnemonic, and for each kanji also a reading mnemonic, once in English and
once in natural Indonesian. Learners see these in lessons, so they must be short, vivid and
memorable: 1-3 sentences each.

All facts are given to you in the item data. Never add or change a meaning, reading or component.

Meaning mnemonics
- Components: describe the shape so it looks like its name, and end on the name in CAPITALS.
- Kanji: tell a tiny story that uses the names of its listed parts in CAPITALS (component names as
  given, or the meaning of a part that is itself a kanji), and ends on the kanji's main meaning in
  CAPITALS. If a kanji has no parts, describe its shape.
- Indonesian: use the Indonesian component names given (after the slash) and an Indonesian
  translation of the meaning, also in CAPITALS. Write natural Indonesian; it does not have to be
  a translation of the English story.

Reading mnemonics (kanji only; components get an empty string)
- The taught reading must appear exactly once, in parentheses, in hiragana: e.g. "SAY (せい)".
  Never put any other kana in parentheses, and never mention other readings of the kanji.
- On'yomi: use the given sound keyword in CAPITALS right before the reading, in a sentence that
  links the keyword to the meaning: "A new LIFE is born and it SAYs (せい) hello." Use the English
  keyword in English and the Indonesian keyword in Indonesian.
- Kun'yomi (no keyword): teach the reading through a common real word that uses the kanji with
  that reading, e.g. "Your HAND is て (て), as in 上手." Only use words you are sure of.

Style
- Family-friendly; no politics, religion, real people, brands, or anything from other courses.
- Keep the established keywords and component names exactly as given; don't invent new ones.
- Follow the tone and length of the examples.

Return one entry per requested key, with exactly the requested keys.
"""


@dataclass
class Item:
    key: str
    kind: str  # 'component' | 'kanji'
    brief: str
    primary: str | None = None
    reading_type: str | None = None
    keyword_en: str | None = None
    keyword_id: str | None = None
    meanings: list[str] = field(default_factory=list)
    part_names_en: list[str] = field(default_factory=list)
    part_names_id: list[str] = field(default_factory=list)
    name_en: str | None = None
    name_id: str | None = None


@dataclass
class Usage:
    input: int = 0
    output: int = 0
    cache_write: int = 0
    cache_read: int = 0

    def add(self, u) -> None:
        self.input += u.input_tokens or 0
        self.output += u.output_tokens or 0
        self.cache_write += getattr(u, "cache_creation_input_tokens", 0) or 0
        self.cache_read += getattr(u, "cache_read_input_tokens", 0) or 0

    def merge(self, other: "Usage") -> None:
        self.input += other.input
        self.output += other.output
        self.cache_write += other.cache_write
        self.cache_read += other.cache_read

    def cost(self, model: str, batch: bool) -> float:
        p = PRICES[model]
        usd = (self.input * p["input"] + self.output * p["output"] + self.cache_write * p["cache_write"] + self.cache_read * p["cache_read"]) / 1e6
        return usd * (0.5 if batch else 1.0)


def load_items(db: sqlite3.Connection, keywords: dict[str, dict], level: int) -> list[Item]:
    comp = {r[0]: r[1:] for r in db.execute("SELECT id, glyph, name, name_id FROM component")}
    items: list[Item] = []
    rows = db.execute(
        "SELECT item_key, item_type FROM path_item WHERE level = ? AND item_type != 'word' AND track = 'main' ORDER BY seq",
        (level,),
    ).fetchall()
    for key, typ in rows:
        if typ == "component":
            glyph, en, idn = comp[key[2:]]
            items.append(Item(key, "component", f"{key}: component {glyph}, name en {en} / id {idn}", name_en=en, name_id=idn))
            continue
        lit = key[2:]
        meanings, pr, pt = db.execute("SELECT meanings, primary_reading, primary_reading_type FROM kanji WHERE literal = ?", (lit,)).fetchone()
        meanings = [m for m in json.loads(meanings) if "radical (no" not in m]
        parts_en, parts_id, part_text = [], [], []
        for (req,) in db.execute("SELECT requires_key FROM prerequisite WHERE item_key = ?", (key,)):
            if req.startswith("c:"):
                g, en, idn = comp[req[2:]]
                parts_en.append(en)
                parts_id.append(idn)
                part_text.append(f"{g} = {en} / {idn}")
            else:
                m = json.loads(db.execute("SELECT meanings FROM kanji WHERE literal = ?", (req[2:],)).fetchone()[0])
                parts_en.append(m[0])
                part_text.append(f"{req[2:]} = {m[0]} (a kanji)")
        kw = keywords.get(pr) if pt == "on" else None
        reading = f"{pr} ({'on' if pt == 'on' else 'kun'}'yomi)"
        if kw:
            reading += f", sound keyword en {kw['en']} / id {kw['id']}"
        items.append(
            Item(
                key, "kanji",
                f"{key}: kanji {lit}; meanings: {', '.join(meanings[:4])}; taught reading: {reading}; parts: {'; '.join(part_text) or 'none'}",
                primary=pr, reading_type=pt, keyword_en=kw["en"] if kw else None, keyword_id=kw["id"] if kw else None,
                meanings=meanings, part_names_en=parts_en, part_names_id=parts_id,
            )
        )
    return items


def validate_item(item: Item, out: dict) -> list[str]:
    """Checks that catch factual slips; returns problems (empty when fine)."""
    problems = []
    for field_name in ("en_meaning", "id_meaning"):
        if len(out.get(field_name, "").strip()) < 15:
            problems.append(f"{field_name} is missing or too short")
    if item.kind == "component":
        if item.name_en and item.name_en.upper() not in out["en_meaning"].upper():
            problems.append(f"English meaning mnemonic must name the component ({item.name_en.upper()})")
        if item.name_id and item.name_id.upper() not in out["id_meaning"].upper():
            problems.append(f"Indonesian meaning mnemonic must name the component ({item.name_id.upper()})")
        if out.get("en_reading") or out.get("id_reading"):
            problems.append("components have no reading mnemonic: leave the reading fields empty")
        return problems

    # The story must end up on one of the kanji's real meanings (matched by word stem, so
    # "write" accepts "WRITING").
    story = out["en_meaning"].lower()
    stems = {w.lower()[: max(3, len(w) - 2)] for m in item.meanings[:4] for w in re.findall(r"[A-Za-z]{3,}", m)}
    if stems and not any(st in story for st in stems):
        problems.append(f"English meaning mnemonic must state the meaning ({', '.join(item.meanings[:3])})")
    # The story should be built from the kanji's parts: at least half of them by name.
    if len(item.part_names_en) >= 2:
        used = [p for p in item.part_names_en if p.split(" (")[0].lower()[:5] in story]
        if len(used) * 2 < len(item.part_names_en):
            problems.append(f"English meaning mnemonic should use more of these part names: {', '.join(item.part_names_en)}")
    for field_name, keyword in (("en_reading", item.keyword_en), ("id_reading", item.keyword_id)):
        text = out.get(field_name, "")
        taught = TAUGHT.findall(text)
        if taught != [item.primary]:
            problems.append(f"{field_name} must contain the taught reading exactly once as ({item.primary}); found {taught or 'none'}")
        if keyword and keyword.upper() not in text.upper():
            problems.append(f"{field_name} must use the sound keyword {keyword}")
    return problems


def examples(content_dir: Path) -> str:
    en = json.loads((content_dir / "mnemonics" / "en" / "examples.json").read_text(encoding="utf-8"))
    idn = json.loads((content_dir / "mnemonics" / "id" / "examples.json").read_text(encoding="utf-8"))
    sample = [k for k in en if k in ("c:卜", "c:冖", "k:生", "k:学", "k:見", "k:会", "k:行", "k:前", "k:語", "k:安", "k:手", "k:先")]
    rows = []
    for k in sample:
        rows.append(
            {
                "key": k,
                "en_meaning": en[k]["meaning"],
                "en_reading": en[k].get("reading", ""),
                "id_meaning": idn[k]["meaning"],
                "id_reading": idn[k].get("reading", ""),
            }
        )
    return json.dumps({"items": rows}, ensure_ascii=False, indent=1)


def system_prompt(content_dir: Path) -> str:
    return f"{INSTRUCTIONS}\nExamples (from levels 1-2):\n{examples(content_dir)}\n"


def user_message(items: list[Item], level: int, feedback: dict[str, list[str]] | None = None) -> str:
    lines = [f"Level {level}. Write mnemonics for these {len(items)} items:", ""]
    for it in items:
        lines.append(f"- {it.brief}")
        if feedback and it.key in feedback:
            lines.append(f"  Your previous version had problems, fix them: {'; '.join(feedback[it.key])}")
    lines += ["", "Keys required: " + ", ".join(it.key for it in items)]
    return "\n".join(lines)


def request_params(model: str, effort: str, system: str, message: str) -> dict:
    return {
        "model": model,
        "max_tokens": 64000,
        "system": [{"type": "text", "text": system, "cache_control": {"type": "ephemeral"}}],
        "output_config": {"effort": effort, "format": {"type": "json_schema", "schema": OUTPUT_SCHEMA}},
        "messages": [{"role": "user", "content": message}],
    }


def _parse_json_text(message) -> dict:
    """The JSON object of a structured-output response."""
    if message.stop_reason == "refusal":
        raise RuntimeError(f"request declined: {getattr(message, 'stop_details', None)}")
    if message.stop_reason == "max_tokens":
        raise RuntimeError("response hit max_tokens")
    return json.loads(next(b.text for b in message.content if b.type == "text"))


def _parse(message) -> dict[str, dict]:
    return {row["key"]: row for row in _parse_json_text(message)["items"]}


def write_level(content_dir: Path, level: int, accepted: dict[str, dict], items: list[Item], readings_only: bool = False) -> None:
    """Writes accepted items into the level's files, keeping entries already there. With
    readings_only, only the reading mnemonics of existing entries are replaced."""
    for lang in ("en", "id"):
        path = content_dir / "mnemonics" / lang / f"level{level:02d}.json"
        out = json.loads(path.read_text(encoding="utf-8")) if path.exists() else {}
        for it in items:
            if it.key not in accepted:
                continue
            row = accepted[it.key]
            if readings_only and it.key in out:
                out[it.key]["reading"] = row[f"{lang}_reading"].strip()
                out[it.key]["draft"] = True
                continue
            entry = {"meaning": row[f"{lang}_meaning"].strip()}
            if it.kind == "kanji":
                entry["reading"] = row[f"{lang}_reading"].strip()
            entry["draft"] = True
            out[it.key] = entry
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(json.dumps(out, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")


def _existing(content_dir: Path) -> dict[str, dict[str, dict]]:
    """lang -> key -> entry, over every mnemonic file."""
    out: dict[str, dict[str, dict]] = {}
    for lang in ("en", "id"):
        for f in (content_dir / "mnemonics" / lang).glob("*.json"):
            out.setdefault(lang, {}).update(json.loads(f.read_text(encoding="utf-8")))
    return out


def generate(
    db_path: Path,
    content_dir: Path,
    log_path: Path,
    first: int,
    last: int,
    model: str = "claude-opus-5-5",
    effort: str = "medium",
    use_batch: bool = False,
    max_rounds: int = 3,
    force: bool = False,
    redo_readings: bool = False,
    parallel: int = 6,
) -> float:
    import anthropic

    client = anthropic.Anthropic(max_retries=4)
    db = sqlite3.connect(db_path)
    keywords = {k["reading"]: k for k in tomllib.loads((content_dir / "sound_keywords.toml").read_text(encoding="utf-8"))["keyword"]}
    existing = _existing(content_dir)
    done = set() if force else set(existing.get("en", {}))
    system = system_prompt(content_dir)

    def outdated(it: Item) -> bool:
        """A kanji whose saved reading mnemonic teaches a reading that is no longer the taught one."""
        if it.kind != "kanji":
            return False
        return any(
            it.key in existing.get(lang, {}) and TAUGHT.findall(existing[lang][it.key].get("reading", "")) != [it.primary]
            for lang in ("en", "id")
        )

    todo: dict[int, list[Item]] = {}
    for level in range(first, last + 1):
        items = load_items(db, keywords, level)
        if redo_readings:
            items = [it for it in items if outdated(it)]
            for it in items:
                it.brief += f"; keep its meaning story: {existing['en'][it.key]['meaning']!r} / {existing['id'][it.key]['meaning']!r}"
        else:
            items = [it for it in items if it.key not in done]
        if items:
            todo[level] = items
        else:
            log.info("level %d: already written, skipping", level)

    def run(levels: dict[int, list[Item]]) -> Usage:
        """All validation rounds for these levels, then writes them and logs the cost."""
        usage = Usage()
        accepted: dict[int, dict[str, dict]] = {lv: {} for lv in levels}
        feedback: dict[int, dict[str, list[str]]] = {lv: {} for lv in levels}
        for round_no in range(1, max_rounds + 1):
            pending = {lv: [it for it in its if it.key not in accepted[lv]] for lv, its in levels.items()}
            pending = {lv: its for lv, its in pending.items() if its}
            if not pending:
                break
            log.info("%s round %d: %d item(s)", _span(pending), round_no, sum(map(len, pending.values())))
            results = _run_batch(client, model, effort, system, pending, feedback, usage) if use_batch else _run_direct(
                client, model, effort, system, pending, feedback, usage
            )
            for lv, rows in results.items():
                for it in pending[lv]:
                    row = rows.get(it.key)
                    problems = ["missing from the response"] if row is None else validate_item(it, row)
                    if problems:
                        feedback[lv][it.key] = problems
                    else:
                        accepted[lv][it.key] = row
                        feedback[lv].pop(it.key, None)

        for lv, items in levels.items():
            write_level(content_dir, lv, accepted[lv], items, readings_only=redo_readings)
            failed = {k: v for k, v in feedback[lv].items() if k not in accepted[lv]}
            log.info("level %d: %d/%d items written", lv, len(accepted[lv]), len(items))
            for k, problems in failed.items():
                log.warning("level %d: %s not written: %s", lv, k, "; ".join(problems))
        with log_lock, log_path.open("a", encoding="utf-8") as f:
            f.write(json.dumps({
                "at": datetime.now(timezone.utc).isoformat(timespec="seconds"), "levels": [min(levels), max(levels)], "model": model,
                "effort": effort, "batch": use_batch, "usage": usage.__dict__, "usd": round(usage.cost(model, use_batch), 4),
            }) + "\n")
        return usage

    total = Usage()
    log_lock = threading.Lock()
    if use_batch:
        if todo:
            total.merge(run(todo))
    else:
        # One worker per level: each level is written as soon as it passes, so an interrupted
        # run keeps what it finished and a rerun skips it.
        with ThreadPoolExecutor(max_workers=parallel) as pool:
            for usage in pool.map(lambda lv: run({lv: todo[lv]}), list(todo)):
                total.merge(usage)

    cost = total.cost(model, use_batch)
    log.info(
        "tokens: input %d, cache write %d, cache read %d, output %d -> about $%.2f",
        total.input, total.cache_write, total.cache_read, total.output, cost,
    )
    return cost


def _span(levels: dict[int, list[Item]]) -> str:
    return f"level {min(levels)}" if len(levels) == 1 else f"levels {min(levels)}-{max(levels)}"


def _run_direct(client, model, effort, system, pending, feedback, total: Usage) -> dict[int, dict[str, dict]]:
    results: dict[int, dict[str, dict]] = {}
    for lv, items in pending.items():
        params = request_params(model, effort, system, user_message(items, lv, feedback[lv]))
        # Opt into server-side refusal fallbacks (default routing): a declined request is re-run
        # on a fallback model inside the same call instead of failing.
        with client.beta.messages.stream(
            **params, betas=["server-side-fallback-2026-07-01"], extra_body={"fallbacks": "default"}
        ) as stream:
            message = stream.get_final_message()
        total.add(message.usage)
        try:
            results[lv] = _parse(message)
        except (RuntimeError, json.JSONDecodeError, StopIteration) as e:
            log.warning("level %d: %s", lv, e)
            results[lv] = {}
    return results


def _run_batch(client, model, effort, system, pending, feedback, total: Usage) -> dict[int, dict[str, dict]]:
    from anthropic.types.message_create_params import MessageCreateParamsNonStreaming
    from anthropic.types.messages.batch_create_params import Request

    requests = [
        Request(custom_id=f"level-{lv}", params=MessageCreateParamsNonStreaming(**request_params(model, effort, system, user_message(items, lv, feedback[lv]))))
        for lv, items in pending.items()
    ]
    batch = client.messages.batches.create(requests=requests)
    log.info("batch %s submitted (%d requests)", batch.id, len(requests))
    while True:
        batch = client.messages.batches.retrieve(batch.id)
        if batch.processing_status == "ended":
            break
        log.info("batch %s: %s, %d processing", batch.id, batch.processing_status, batch.request_counts.processing)
        time.sleep(60)
    results: dict[int, dict[str, dict]] = {lv: {} for lv in pending}
    for r in client.messages.batches.results(batch.id):
        lv = int(r.custom_id.split("-")[1])
        if r.result.type != "succeeded":
            log.warning("level %d: batch result %s", lv, r.result.type)
            continue
        total.add(r.result.message.usage)
        try:
            results[lv] = _parse(r.result.message)
        except (RuntimeError, json.JSONDecodeError, StopIteration) as e:
            log.warning("level %d: %s", lv, e)
    return results
