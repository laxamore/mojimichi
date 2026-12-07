"""Build dict.db from the cached sources."""

from __future__ import annotations

import json
import logging
import re
import sqlite3
from collections import Counter, defaultdict
from dataclasses import dataclass
from datetime import datetime, timezone
from pathlib import Path

from . import coverage, loaders, strokes
from .fetch import source_file
from .kana import has_kanji, is_kana, kanji_in, kata_to_hira, kun_stem, reading_variants
from .learning_path import WordCandidate, build_path
from .sources import ALL_SOURCES

log = logging.getLogger(__name__)

SCHEMA_VERSION = 1
BAD_FORM_TAGS = {"rK", "sK", "iK", "oK", "ik", "io", "ateji", "ok"}
BAD_READING_TAGS = {"ok", "ik", "rk", "sk"}
FTS_SQL = Path(__file__).with_name("fts.sql")
KANJI_WORDS_LIMIT = 60


@dataclass
class BuildConfig:
    cache_dir: Path
    lock: dict
    out: Path
    sq_dir: Path
    content_dir: Path
    repo_root: Path
    kanji_per_level: int
    words_per_kanji: int


def _j(value) -> str:
    return json.dumps(value, ensure_ascii=False, separators=(",", ":"))


def schema_statements(sq_dir: Path) -> list[str]:
    """CREATE statements from the app's .sq files (everything before the first labelled query)."""
    statements: list[str] = []
    for sq in sorted(sq_dir.glob("*.sq")):
        text = re.sub(r"--[^\n]*", "", sq.read_text(encoding="utf-8"))
        head = re.split(r"^\w+:\s*$", text, maxsplit=1, flags=re.M)[0]
        statements += [s.strip() for s in head.split(";") if s.strip()]
    return statements


# --------------------------------------------------------------------------- readings


def _kanji_candidates(k: loaders.KanjiEntry) -> dict[str, str]:
    """Base readings (hiragana) a kanji may be taught with -> 'on' | 'kun'."""
    cands: dict[str, str] = {}
    on = k.reg_on or [kata_to_hira(r) for r in k.on]
    kun = k.reg_kun or k.kun
    for r in on:
        cands.setdefault(r.replace("-", ""), "on")
    for r in kun:
        cands.setdefault(kun_stem(r), "kun")
    cands.pop("", None)
    return cands


def _match_reading(rt: str, cands: dict[str, str]) -> str | None:
    for base in sorted(cands, key=len, reverse=True):
        if rt in reading_variants(base):
            return base
    return None


# A kanji card teaches its on'yomi whenever common words use it at least this often relative to
# the most-used reading; the kun'yomi is then learned through the kanji's vocabulary (手 the
# word is て). Kanji whose on'yomi is barely used (込, 箱, 何) keep their kun'yomi.
ON_READING_SHARE = 0.1


def _taught_reading(scores: Counter, cands: dict[str, str]) -> str:
    top = scores.most_common(1)[0][0]
    if cands[top] == "kun":
        ons = [(base, v) for base, v in scores.items() if cands[base] == "on"]
        if ons:
            base, v = max(ons, key=lambda x: x[1])
            if v >= ON_READING_SHARE * scores[top]:
                return base
    return top


def _word_weight(priority: int) -> float:
    return max(1.0, 101 - priority) if priority <= 60 else 0.2


# --------------------------------------------------------------------------- build


def build(cfg: BuildConfig) -> bool:
    lock = cfg.lock
    f = lambda key, suffix="": source_file(cfg.cache_dir, lock, key, suffix)  # noqa: E731

    log.info("loading kanji")
    kanji = loaders.load_kanjidic(f("kanjidic"))
    loaders.apply_kanjium_kanjidict(f("kanjium", "kanjidict.txt"), kanji)
    loaders.apply_lookalikes(f("kanjium", "lookalikes.txt"), kanji)
    krad = loaders.load_kradfile(f("kradfile"))
    components = loaders.load_components(f("radkfile"), cfg.content_dir / "components.toml")

    log.info("loading words")
    words = loaders.load_jmdict(f("jmdict"))
    for seq, pri in loaders.load_jmdict_priority(f("jmdict_priority")).items():
        if seq in words:
            words[seq].priority = pri
    word_jlpt = loaders.load_word_jlpt(f("kanjium", "edict.txt"))
    furigana = loaders.load_furigana(f("furigana"))
    accents = loaders.load_accents(f("kanjium", "accents.txt"))

    log.info("loading strokes")
    vg = strokes.load_kanjivg(f("kanjivg"))

    translations_kanji = loaders.load_json_if_exists(cfg.content_dir / "translations" / "id" / "kanji.json")
    translations_words = loaders.load_json_if_exists(cfg.content_dir / "translations" / "id" / "words.json")

    # Word forms and readings that apply to each other.
    def readings_for(w: loaders.WordEntry, form: str | None) -> list[dict]:
        out = []
        for r in w.readings:
            applies = r.get("appliesToKanji") or ["*"]
            if form is None or "*" in applies or form in applies:
                out.append(r)
        return out

    def primary_form(w: loaders.WordEntry) -> str | None:
        good = [fm for fm in w.forms if not (set(fm["tags"]) & BAD_FORM_TAGS)]
        if not good:
            return None
        common = [fm for fm in good if fm["common"]]
        return (common or good)[0]["text"]

    def primary_reading(w: loaders.WordEntry, form: str | None) -> str:
        rs = [r for r in readings_for(w, form) if not (set(r["tags"]) & BAD_READING_TAGS)] or readings_for(w, form) or w.readings
        return rs[0]["text"]

    # ---- readings: which reading of each kanji is used in which word
    log.info("analysing kanji readings")
    cand_cache = {lit: _kanji_candidates(k) for lit, k in kanji.items()}
    reading_score: dict[str, Counter] = defaultdict(Counter)
    kanji_word_rows: dict[tuple[str, int, str], tuple[str, int]] = {}
    furigana_rows: list[tuple] = []
    for w in words.values():
        for fm in w.forms:
            form = fm["text"]
            for r in readings_for(w, form):
                segs = furigana.get((form, r["text"]))
                if segs is None:
                    continue
                furigana_rows.append(
                    (w.ent_seq, form, r["text"], "|".join(f"{s['t']}:{s['r']}" if s["r"] else s["t"] for s in segs))
                )
                for seg in segs:
                    t, rt = seg["t"], kata_to_hira(seg["r"])
                    if len(t) != 1 or t not in kanji or not rt:
                        continue
                    base = _match_reading(rt, cand_cache[t])
                    if base is not None and not (set(fm["tags"]) & BAD_FORM_TAGS):
                        reading_score[t][base] += _word_weight(w.priority)
                    key = (t, w.ent_seq, form)
                    if key not in kanji_word_rows:
                        kanji_word_rows[key] = (base or rt, w.priority)

    primary: dict[str, tuple[str | None, str | None]] = {}
    for lit, k in kanji.items():
        cands = cand_cache[lit]
        if reading_score[lit]:
            primary[lit] = (_taught_reading(reading_score[lit], cands), None)
            primary[lit] = (primary[lit][0], cands[primary[lit][0]])
        elif k.reg_on or k.on:
            primary[lit] = (kata_to_hira((k.reg_on or k.on)[0]).replace("-", ""), "on")
        elif k.reg_kun or k.kun:
            primary[lit] = (kun_stem((k.reg_kun or k.kun)[0]), "kun")
        else:
            primary[lit] = (None, None)

    # ---- learning path
    log.info("building learning path")
    candidates: list[WordCandidate] = []
    for w in words.values():
        form = primary_form(w)
        if form is None or not has_kanji(form) or w.priority > 60:
            continue
        if w.senses and "uk" in w.senses[0]["misc"]:
            continue  # usually written in kana
        if any(not (is_kana(c) or c in kanji) for c in form):
            continue
        jlpt = word_jlpt.get((form, kata_to_hira(primary_reading(w, form))))
        candidates.append(WordCandidate(w.ent_seq, form, w.priority, jlpt))
    items, prerequisites = build_path(kanji, krad, candidates, cfg.kanji_per_level, cfg.words_per_kanji)

    # ---- write the database
    out = cfg.out
    out.parent.mkdir(parents=True, exist_ok=True)
    tmp = out.with_suffix(".tmp")
    tmp.unlink(missing_ok=True)
    db = sqlite3.connect(tmp)
    db.execute("PRAGMA journal_mode = OFF")
    db.execute("PRAGMA synchronous = OFF")
    for stmt in schema_statements(cfg.sq_dir):
        db.execute(stmt)
    db.executescript(FTS_SQL.read_text(encoding="utf-8"))

    log.info("writing kanji")
    for lit, k in kanji.items():
        tr = translations_kanji.get(lit)
        pr, pt = primary[lit]
        db.execute(
            "INSERT INTO kanji VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
            (
                lit, k.strokes, k.grade, k.kanji_set, k.jlpt, k.freq_rank,
                _j(k.meanings), _j(tr["meanings"]) if tr else None, int(bool(tr and tr.get("verified"))),
                _j(k.on), _j(k.kun), _j(k.nanori), pr, pt,
                _j([x for x in k.lookalikes if x in kanji]), len(vg.get(lit, [])),
            ),
        )
        db.execute("INSERT INTO kanji_meaning_fts (text, literal) VALUES (?, ?)", ("; ".join(k.meanings), lit))
        if tr:
            db.execute("INSERT INTO kanji_meaning_fts_id (text, literal) VALUES (?, ?)", ("; ".join(tr["meanings"]), lit))
        for idx, s in enumerate(vg.get(lit, [])):
            db.execute("INSERT INTO stroke VALUES (?,?,?,?)", (lit, idx, s.type, strokes.format_path(s.cubics)))

    log.info("writing components")
    for c in components.values():
        db.execute("INSERT INTO component VALUES (?,?,?,?,?)", (c.key, c.glyph, c.name_en, c.name_id, c.strokes))
    for lit, els in krad.items():
        if lit in kanji:
            for el in dict.fromkeys(els):
                if el in components and el != lit:
                    db.execute("INSERT INTO kanji_component VALUES (?,?)", (lit, el))

    log.info("writing words")
    sentence_ids: set[int] = set()
    for w in words.values():
        pform = primary_form(w)
        preading = primary_reading(w, pform)
        jlpt = word_jlpt.get((pform or preading, kata_to_hira(preading)))
        db.execute(
            "INSERT INTO word VALUES (?,?,?,?,?,?)",
            (w.ent_seq, w.priority, int(any(x["common"] for x in w.forms + w.readings)), jlpt, pform, preading),
        )
        for i, fm in enumerate(w.forms):
            db.execute("INSERT INTO word_form VALUES (?,?,?,?,?)", (w.ent_seq, i, fm["text"], _j(fm["tags"]), int(fm["common"])))
        for i, r in enumerate(w.readings):
            applies = r.get("appliesToKanji") or ["*"]
            pitch = None
            for fm in [pform] + [x["text"] for x in w.forms] + [r["text"]]:
                if fm and (fm, r["text"]) in accents:
                    pitch = accents[(fm, r["text"])]
                    break
            db.execute(
                "INSERT INTO word_reading VALUES (?,?,?,?,?,?,?,?)",
                (w.ent_seq, i, r["text"], kata_to_hira(r["text"]), _j(applies), _j(r["tags"]), int(r["common"]), pitch),
            )
        tr = translations_words.get(str(w.ent_seq), {})
        for i, s in enumerate(w.senses):
            glosses = [g["text"] for g in s["gloss"] if g["lang"] == "eng"]
            db.execute(
                "INSERT INTO sense VALUES (?,?,?,?,?,?,?,?,?,?)",
                (
                    w.ent_seq, i, _j(s["partOfSpeech"]), _j(s["misc"]), _j(s["field"]), _j(s["dialect"]),
                    _j(s["info"]), _j(s["appliesToKanji"]), _j(s["appliesToKana"]), _j(glosses),
                ),
            )
            if glosses:
                db.execute("INSERT INTO gloss_fts (text, ent_seq, sense_idx) VALUES (?,?,?)", ("; ".join(glosses), w.ent_seq, i))
            t = (tr.get("senses") or {}).get(str(i))
            if t and t.get("glosses"):
                db.execute(
                    "INSERT INTO sense_tr VALUES (?,?,?,?,?,?)",
                    (w.ent_seq, i, "id", _j(t["glosses"]), t.get("source", "translated"), int(bool(t.get("verified")))),
                )
                db.execute("INSERT INTO gloss_fts_id (text, ent_seq, sense_idx) VALUES (?,?,?)", ("; ".join(t["glosses"]), w.ent_seq, i))
            for ex in s.get("examples", []):
                if ex["source"]["type"] != "tatoeba":
                    continue
                sid = int(ex["source"]["value"])
                jp = next((x["text"] for x in ex["sentences"] if x["lang"] == "jpn"), None)
                en = next((x["text"] for x in ex["sentences"] if x["lang"] == "eng"), None)
                if not jp or not en:
                    continue
                if sid not in sentence_ids:
                    sentence_ids.add(sid)
                    db.execute("INSERT INTO sentence VALUES (?,?,?,NULL)", (sid, jp, en))
                db.execute("INSERT OR IGNORE INTO sentence_word VALUES (?,?,?,?)", (w.ent_seq, i, sid, ex["text"]))

    db.executemany("INSERT OR IGNORE INTO furigana VALUES (?,?,?,?)", furigana_rows)
    per_kanji: dict[str, list[tuple]] = defaultdict(list)
    for (k, seq, form), (reading, pri) in kanji_word_rows.items():
        per_kanji[k].append((pri, len(form), seq, form, reading))
    for k, rows in per_kanji.items():
        rows.sort()
        db.executemany(
            "INSERT INTO kanji_word VALUES (?,?,?,?,?)",
            [(k, reading, seq, form, pri) for pri, _, seq, form, reading in rows[:KANJI_WORDS_LIMIT]],
        )

    log.info("writing learning path (%d items)", len(items))
    for seq, it in enumerate(items, start=1):
        db.execute("INSERT INTO path_item VALUES (?,?,?,?,?)", (seq, it.level, it.item_type, it.item_key, it.track))
    for key, reqs in prerequisites.items():
        for req in dict.fromkeys(reqs):
            db.execute("INSERT INTO prerequisite VALUES (?,?)", (key, req))

    mnemonic_count = _write_mnemonics(db, cfg.content_dir, kanji, {lit: pr for lit, (pr, _) in primary.items()})
    extra_count = _write_extra_answers(db, cfg.content_dir, {it.item_key for it in items})

    # ---- metadata and attribution
    meta = {
        "schema_version": str(SCHEMA_VERSION),
        "build_date": datetime.now(timezone.utc).isoformat(timespec="seconds"),
        "sources": _j({k: {"version": v["version"], "license": v["license"]} for k, v in lock["sources"].items()}),
        "attribution": _j(
            [{"name": s.name, "license": s.license, "url": s.homepage, "text": s.attribution} for s in ALL_SOURCES]
        ),
        "levels": str(max(it.level for it in items)),
    }
    meta["coverage"] = _j(coverage.compute(db, cfg.content_dir))
    data_version = lock["sources"]["jmdict"]["version"].split("+")[-1][:8] + "-" + meta["build_date"][:10]
    meta["data_version"] = data_version
    db.executemany("INSERT INTO meta VALUES (?,?)", meta.items())

    ok = validate(db, items, prerequisites)
    log.info("mnemonics loaded: %d", mnemonic_count)
    log.info("extra answers loaded: %d item(s)", extra_count)
    db.commit()
    db.execute("ANALYZE")
    db.execute(f"PRAGMA user_version = {SCHEMA_VERSION}")
    db.commit()
    db.execute("VACUUM")
    db.close()
    if not ok:
        log.error("validation failed; %s was not replaced", out)
        return False
    tmp.replace(out)
    out.with_name(out.name + ".json").write_text(
        json.dumps({"size": out.stat().st_size, "data_version": data_version}) + "\n", encoding="utf-8"
    )
    write_attribution(cfg.repo_root / "ATTRIBUTION.md", lock)
    log.info("wrote %s (%.1f MB), data version %s", out, out.stat().st_size / 1e6, data_version)
    return True


def _write_mnemonics(db: sqlite3.Connection, content_dir: Path, kanji: dict, primary: dict[str, str | None]) -> int:
    """content/mnemonics/<lang>/*.json: {"k:生": {"meaning": "...", "reading": "...", "draft": true}}."""
    count = 0
    root = content_dir / "mnemonics"
    if not root.exists():
        return 0
    for lang_dir in sorted(p for p in root.iterdir() if p.is_dir()):
        for path in sorted(lang_dir.glob("*.json")):
            for key, entry in json.loads(path.read_text(encoding="utf-8")).items():
                for kind in ("meaning", "reading"):
                    text = entry.get(kind)
                    if not text:
                        continue
                    if key.startswith("k:") and kind == "reading":
                        if not _reading_mnemonic_ok(text, kanji.get(key[2:])):
                            log.warning("rejected %s reading mnemonic for %s: mentions a reading it doesn't have", lang_dir.name, key)
                            continue
                        if set(re.findall("[(\uff08]([\u3040-\u30ff]+)[)\uff09]", text)) != {primary.get(key[2:])}:
                            log.warning("rejected %s reading mnemonic for %s: doesn't teach the taught reading %s", lang_dir.name, key, primary.get(key[2:]))
                            continue
                    db.execute(
                        "INSERT OR REPLACE INTO mnemonic VALUES (?,?,?,?,?)",
                        (key, lang_dir.name, kind, text, int(entry.get("draft", True))),
                    )
                    count += 1
    return count


def _write_extra_answers(db: sqlite3.Connection, content_dir: Path, path_keys: set[str]) -> int:
    """content/answers/<lang>.json: {"k:先": ["sebelum", ...], "w:1387210": [...]}."""
    root = content_dir / "answers"
    if not root.exists():
        return 0
    known = {k for k in path_keys if not k.startswith("w:")} | {"w:" + k.split(":")[1] for k in path_keys if k.startswith("w:")}
    count = 0
    for path in sorted(root.glob("*.json")):
        for key, answers in json.loads(path.read_text(encoding="utf-8")).items():
            if key not in known:
                log.warning("extra answers for %s in %s: not a course item", key, path.name)
                continue
            clean = [a.strip() for a in answers if isinstance(a, str) and a.strip()]
            if clean:
                db.execute("INSERT OR REPLACE INTO extra_answer VALUES (?,?,?)", (key, path.stem, _j(clean)))
                count += 1
    return count


def _reading_mnemonic_ok(text: str, k) -> bool:
    """The reading a mnemonic teaches is written in parentheses, e.g. "SAY (せい)"; it must be
    a real reading of the kanji. Kana elsewhere (example words such as 出す) is not checked."""
    if k is None:
        return False
    valid = {kata_to_hira(r).replace("-", "") for r in k.on} | {kun_stem(r) for r in k.kun}
    valid |= {kata_to_hira(r).replace(".", "").replace("-", "") for r in k.kun}
    taught = re.findall("[(\uff08]([\u3040-\u30ff]+)[)\uff09]", text)
    return bool(taught) and all(kata_to_hira(t) in valid for t in taught)


# --------------------------------------------------------------------------- validation


def validate(db: sqlite3.Connection, items, prerequisites) -> bool:
    ok = True

    def check(cond: bool, message: str) -> None:
        nonlocal ok
        if not cond:
            ok = False
            log.error("CHECK FAILED: %s", message)

    q = lambda sql: db.execute(sql).fetchone()[0]  # noqa: E731
    joyo = q("SELECT COUNT(*) FROM kanji WHERE kanji_set = 'joyo'")
    check(joyo == 2136, f"expected 2136 Jōyō kanji, found {joyo}")
    jinmei = q("SELECT COUNT(*) FROM kanji WHERE kanji_set = 'jinmeiyo'")
    check(jinmei >= 800, f"expected at least 800 Jinmeiyō kanji, found {jinmei}")
    no_reading = q(
        "SELECT COUNT(*) FROM kanji JOIN path_item ON path_item.item_key = 'k:' || kanji.literal "
        "WHERE kanji.primary_reading IS NULL"
    )
    check(no_reading == 0, f"{no_reading} path kanji have no primary reading")
    no_meaning = q(
        "SELECT COUNT(*) FROM kanji JOIN path_item ON path_item.item_key = 'k:' || kanji.literal "
        "WHERE kanji.meanings = '[]'"
    )
    check(no_meaning == 0, f"{no_meaning} path kanji have no meaning")
    no_strokes = q("SELECT COUNT(*) FROM kanji WHERE kanji_set = 'joyo' AND stroke_count_vg = 0")
    check(no_strokes == 0, f"{no_strokes} Jōyō kanji have no stroke data")
    check(q("SELECT COUNT(*) FROM word") > 150_000, "too few words")
    check(q("SELECT COUNT(*) FROM gloss_fts") > 150_000, "gloss index is empty")
    check(q("SELECT COUNT(*) FROM sentence") > 10_000, "too few example sentences")

    position = {it.item_key: i for i, it in enumerate(items)}
    check(len(position) == len(items), "duplicate path item keys")
    for key, reqs in prerequisites.items():
        for req in reqs:
            if req not in position:
                check(False, f"{key} requires {req}, which is not in the path")
            elif position[req] > position[key]:
                check(False, f"{key} comes before its prerequisite {req}")
    main_words = sum(1 for it in items if it.item_type == "word" and it.track == "main")
    log.info(
        "path: %d levels, %d components, %d kanji, %d main words, %d extra words",
        max(it.level for it in items),
        sum(it.item_type == "component" for it in items),
        sum(it.item_type == "kanji" for it in items),
        main_words,
        sum(it.item_type == "word" and it.track == "more" for it in items),
    )
    return ok


def write_attribution(path: Path, lock: dict) -> None:
    lines = [
        "# Data sources and attribution",
        "",
        "Generated by `tools/dictbuilder`. The dictionary database built from these sources",
        "(`dict.db`) is distributed under **CC BY-SA 4.0**.",
        "",
        "| Source | Version | License |",
        "|---|---|---|",
    ]
    for s in ALL_SOURCES:
        version = lock["sources"].get(s.key, {}).get("version", "?")
        lines.append(f"| [{s.name}]({s.homepage}) | `{version}` | {s.license} |")
    lines += ["", "## Notices", ""]
    for s in ALL_SOURCES:
        if s.attribution != "See JMdict." and not s.attribution.startswith("See "):
            lines += [f"- **{s.name}**: {s.attribution}"]
    lines += [
        "",
        "## This project's own files",
        "",
        "- Code (the app and `tools/`): Apache License 2.0, see `LICENSE`.",
        "- `content/` (Indonesian translations, mnemonics, component names, sound keywords): CC BY-SA 4.0,",
        "  see `content/LICENSE.md`. The Indonesian translations adapt JMdict and KANJIDIC2 meanings and",
        "  keep their English source text. All mnemonics, component names and sound keywords were written",
        "  with AI; the mnemonics are marked as drafts in the app.",
        "- App icon (`ic_launcher_*.xml` and `ic_notification.xml` in `composeApp/src/androidMain/res/drawable/`,",
        "  made by `tools/icon/generate.py`): built from KanjiVG's strokes for 道, CC BY-SA 3.0.",
        "",
        "The app uses the device's fonts; none are bundled.",
        "",
    ]
    path.write_text("\n".join(lines), encoding="utf-8")
