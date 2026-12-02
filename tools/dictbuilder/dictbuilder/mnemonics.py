"""Helpers for writing mnemonics in batches: a per-level brief, and a check of content files
against the built dict.db (no rebuild needed)."""

from __future__ import annotations

import json
import re
import sqlite3
import tomllib
from pathlib import Path

TAUGHT = re.compile("[(（]([぀-ヿ]+)[)）]")


def _keywords(content_dir: Path) -> dict[str, dict]:
    return {k["reading"]: k for k in tomllib.loads((content_dir / "sound_keywords.toml").read_text(encoding="utf-8"))["keyword"]}


def brief(db_path: Path, content_dir: Path, first: int, last: int) -> str:
    """Everything needed to write mnemonics for levels first..last, as Markdown."""
    db = sqlite3.connect(db_path)
    keywords = _keywords(content_dir)
    comp = {r[0]: r[1:] for r in db.execute("SELECT id, glyph, name, name_id FROM component")}
    lines = [f"# Mnemonic brief: levels {first}-{last}", ""]
    for level in range(first, last + 1):
        lines += [f"## Level {level}", ""]
        rows = db.execute(
            "SELECT item_key, item_type FROM path_item WHERE level = ? AND item_type != 'word' AND track = 'main' ORDER BY seq",
            (level,),
        ).fetchall()
        for key, typ in rows:
            if typ == "component":
                glyph, en, idn = comp[key[2:]]
                lines.append(f"- `{key}` component {glyph}: en **{en}** / id **{idn}** (meaning only)")
                continue
            lit = key[2:]
            meanings, pr, pt, on, kun = db.execute(
                "SELECT meanings, primary_reading, primary_reading_type, on_readings, kun_readings FROM kanji WHERE literal = ?",
                (lit,),
            ).fetchone()
            meanings_id = db.execute("SELECT meanings_id FROM kanji WHERE literal = ?", (lit,)).fetchone()[0]
            parts = []
            for (req,) in db.execute("SELECT requires_key FROM prerequisite WHERE item_key = ?", (key,)):
                if req.startswith("c:"):
                    g, en, idn = comp[req[2:]]
                    parts.append(f"{g}={en}/{idn}")
                else:
                    m = json.loads(db.execute("SELECT meanings FROM kanji WHERE literal = ?", (req[2:],)).fetchone()[0])
                    parts.append(f"{req[2:]}={m[0] if m else '?'}")
            kw = keywords.get(pr) if pt == "on" else None
            reading = f"{pr} ({pt})" + (f", keyword en **{kw['en']}** / id **{kw['id']}**" if kw else ", kun'yomi: teach with a real word")
            lines.append(
                f"- `{key}` kanji {lit}: meanings {', '.join(json.loads(meanings)[:4])}"
                + (f" (id: {', '.join(json.loads(meanings_id)[:4])})" if meanings_id else "")
                + f"; taught reading {reading}; other on {', '.join(json.loads(on)[:4]) or '-'}; kun {', '.join(json.loads(kun)[:4]) or '-'}"
                + f"; parts: {'; '.join(parts) or 'none'}"
            )
        lines.append("")
    return "\n".join(lines)


def check(db_path: Path, content_dir: Path, first: int | None, last: int | None) -> list[str]:
    """Problems in content/mnemonics/<lang>/*.json; with a level range, also missing coverage."""
    db = sqlite3.connect(db_path)
    primary = dict(db.execute("SELECT literal, primary_reading FROM kanji"))
    path = {k: (lv, t) for k, lv, t in db.execute("SELECT item_key, level, item_type FROM path_item")}
    problems: list[str] = []
    seen: dict[str, dict[str, dict]] = {}
    for lang_dir in sorted(p for p in (content_dir / "mnemonics").iterdir() if p.is_dir()):
        for f in sorted(lang_dir.glob("*.json")):
            try:
                data = json.loads(f.read_text(encoding="utf-8"))
            except json.JSONDecodeError as e:
                problems.append(f"{f}: invalid JSON ({e})")
                continue
            for key, entry in data.items():
                where = f"{lang_dir.name}/{f.name} {key}"
                if key in seen.setdefault(lang_dir.name, {}):
                    problems.append(f"{where}: duplicate key (also in another file)")
                seen[lang_dir.name][key] = entry
                if key not in path:
                    problems.append(f"{where}: not a learning-path item")
                    continue
                if not entry.get("meaning"):
                    problems.append(f"{where}: missing meaning mnemonic")
                if key.startswith("k:"):
                    text = entry.get("reading", "")
                    taught = set(TAUGHT.findall(text))
                    if not text:
                        problems.append(f"{where}: missing reading mnemonic")
                    elif taught != {primary.get(key[2:])}:
                        problems.append(f"{where}: reading mnemonic teaches {taught or 'nothing in (parentheses)'}, expected ({primary.get(key[2:])})")
    if first is not None and last is not None:
        for key, (lv, typ) in path.items():
            if first <= lv <= last and typ != "word":
                for lang in ("en", "id"):
                    if key not in seen.get(lang, {}):
                        problems.append(f"{lang}: no mnemonic for {key} (level {lv})")
    return problems
