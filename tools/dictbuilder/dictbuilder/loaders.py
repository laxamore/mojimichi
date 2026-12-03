"""Parsers for each upstream source. Each returns plain Python structures."""

from __future__ import annotations

import gzip
import json
import re
import tomllib
import unicodedata
import xml.etree.ElementTree as ET
import zipfile
from dataclasses import dataclass, field
from pathlib import Path

from .kana import kata_to_hira


def _zip_json(path: Path):
    with zipfile.ZipFile(path) as z:
        return json.loads(z.read(z.namelist()[0]))


def _tsv(path: Path):
    with path.open(encoding="utf-8-sig") as f:
        for line in f:
            if line.startswith("#") or not line.strip():
                continue
            yield line.rstrip("\n").split("\t")


# --------------------------------------------------------------------------- kanji


@dataclass
class KanjiEntry:
    literal: str
    strokes: int
    grade: int | None
    freq_rank: int | None
    jlpt_old: int | None
    meanings: list[str]
    on: list[str]
    kun: list[str]
    nanori: list[str]
    jlpt: int | None = None
    reg_on: list[str] = field(default_factory=list)  # hiragana
    reg_kun: list[str] = field(default_factory=list)  # 'い.きる' style
    lookalikes: list[str] = field(default_factory=list)

    @property
    def kanji_set(self) -> str:
        if self.grade is not None and (1 <= self.grade <= 6 or self.grade == 8):
            return "joyo"
        if self.grade in (9, 10):
            return "jinmeiyo"
        return "other"


def load_kanjidic(path: Path) -> dict[str, KanjiEntry]:
    data = _zip_json(path)
    out: dict[str, KanjiEntry] = {}
    for c in data["characters"]:
        # CJK compatibility ideographs (神 U+FA19 next to 神 U+795E) are duplicates of a kanji
        # already listed; keeping them would teach the same kanji twice.
        if unicodedata.normalize("NFKC", c["literal"]) != c["literal"]:
            continue
        misc = c["misc"]
        on, kun, meanings = [], [], []
        rm = c.get("readingMeaning") or {}
        for group in rm.get("groups", []):
            for r in group["readings"]:
                if r["type"] == "ja_on":
                    on.append(r["value"])
                elif r["type"] == "ja_kun":
                    kun.append(r["value"])
            meanings += [m["value"] for m in group["meanings"] if m["lang"] == "en"]
        # KANJIDIC2 also lists radical descriptions ("one radical (no.1)") as meanings. Drop them,
        # unless that is all there is ("seal radical (no. 26)" then becomes "seal").
        real = [m for m in meanings if "radical (no" not in m and m != "(kokuji)"]
        meanings = real or [re.sub(r"\s*radical \(no\.?\s*\d+\)", "", m).strip() for m in meanings]
        out[c["literal"]] = KanjiEntry(
            literal=c["literal"],
            strokes=misc["strokeCounts"][0],
            grade=misc.get("grade"),
            freq_rank=misc.get("frequency"),
            jlpt_old=misc.get("jlptLevel"),
            meanings=meanings,
            on=on,
            kun=kun,
            nanori=list(rm.get("nanori", [])),
        )
    return out


_JLPT = re.compile(r"N([1-5])")


def _split_jp_list(value: str) -> list[str]:
    return [v.strip() for v in value.split("、") if v.strip()]


def _kun_paren_to_dot(kun: str) -> str:
    """Kanjium writes okurigana in brackets: 'つ（ぐ）' -> 'つ.ぐ'."""
    return kun.replace("（", ".").replace("）", "")


def apply_kanjium_kanjidict(path: Path, kanji: dict[str, KanjiEntry]) -> None:
    for row in _tsv(path):
        k = kanji.get(row[0])
        if k is None or len(row) < 14:
            continue
        if m := _JLPT.search(row[13]):
            k.jlpt = int(m.group(1))
        k.reg_on = [kata_to_hira(r) for r in _split_jp_list(row[6])]
        k.reg_kun = [_kun_paren_to_dot(r) for r in _split_jp_list(row[7])]


def apply_lookalikes(path: Path, kanji: dict[str, KanjiEntry]) -> None:
    for row in _tsv(path):
        if len(row) >= 2 and row[0] in kanji:
            kanji[row[0]].lookalikes = [s for s in row[1].split(",") if s and s != row[0]]


# --------------------------------------------------------------------------- components


@dataclass
class ComponentEntry:
    key: str
    glyph: str
    name_en: str
    name_id: str | None
    strokes: int


def load_components(radkfile: Path, toml_path: Path) -> dict[str, ComponentEntry]:
    radk = _zip_json(radkfile)["radicals"]
    names = {c["key"]: c for c in tomllib.loads(toml_path.read_text(encoding="utf-8"))["component"]}
    missing = sorted(set(radk) - set(names))
    if missing:
        raise ValueError(f"components.toml is missing names for: {' '.join(missing)}")
    return {
        key: ComponentEntry(
            key=key,
            glyph=names[key].get("glyph", key),
            name_en=names[key]["name_en"],
            name_id=names[key].get("name_id"),
            strokes=info["strokeCount"],
        )
        for key, info in radk.items()
    }


def load_kradfile(path: Path) -> dict[str, list[str]]:
    return _zip_json(path)["kanji"]


# --------------------------------------------------------------------------- words


@dataclass
class WordEntry:
    ent_seq: int
    forms: list[dict]  # {"text", "tags", "common"}
    readings: list[dict]  # {"text", "tags", "common", "appliesToKanji"}
    senses: list[dict]
    priority: int = 100
    jlpt: int | None = None


def load_jmdict(path: Path) -> dict[int, WordEntry]:
    data = _zip_json(path)
    out: dict[int, WordEntry] = {}
    for w in data["words"]:
        seq = int(w["id"])
        out[seq] = WordEntry(ent_seq=seq, forms=w["kanji"], readings=w["kana"], senses=w["sense"])
    return out


_PRI_BAND = {"news1": 24, "ichi1": 24, "spec1": 24, "gai1": 30, "news2": 48, "ichi2": 48, "spec2": 48, "gai2": 60}


def _priority_from_tags(tags: list[str]) -> int:
    """Map JMdict priority tags to 1 (very common) .. 100 (no tags).

    nfXX bands (newspaper frequency, 500 words each) give the finest ranking; the other
    tags mark membership of common-word lists and get a fixed band.
    """
    best = 100
    for tag in tags:
        if tag.startswith("nf"):
            best = min(best, int(tag[2:]))
        elif tag in _PRI_BAND:
            best = min(best, _PRI_BAND[tag])
    return best


def load_jmdict_priority(path: Path) -> dict[int, int]:
    """ent_seq -> priority, from the <ke_pri>/<re_pri> tags of the raw JMdict XML."""
    out: dict[int, int] = {}
    with gzip.open(path, "rb") as f:
        for _, el in ET.iterparse(f, events=("end",)):
            if el.tag != "entry":
                continue
            seq = int(el.findtext("ent_seq"))
            tags = [p.text for p in el.iter() if p.tag in ("ke_pri", "re_pri") and p.text]
            out[seq] = _priority_from_tags(tags)
            el.clear()
    return out


def load_word_jlpt(path: Path) -> dict[tuple[str, str], int]:
    """(form, reading in hiragana) -> JLPT level, from Kanjium's edict.txt (Tanos data)."""
    out: dict[tuple[str, str], int] = {}
    for row in _tsv(path):
        if len(row) < 11:
            continue
        if m := _JLPT.search(row[10]):
            form = row[3] or row[1]
            out.setdefault((form, kata_to_hira(row[2])), int(m.group(1)))
    return out


def load_furigana(path: Path) -> dict[tuple[str, str], list[dict]]:
    """(text, reading) -> [{"t": ruby, "r": rt or ""}]."""
    out: dict[tuple[str, str], list[dict]] = {}
    for item in _zip_json(path):
        out[(item["text"], item["reading"])] = [{"t": f["ruby"], "r": f.get("rt") or ""} for f in item["furigana"]]
    return out


def load_accents(path: Path) -> dict[tuple[str, str], str]:
    out: dict[tuple[str, str], str] = {}
    for row in _tsv(path):
        if len(row) >= 3:
            out.setdefault((row[0], row[1]), row[2])
    return out


# --------------------------------------------------------------------------- authored content


def load_json_if_exists(path: Path) -> dict:
    return json.loads(path.read_text(encoding="utf-8")) if path.exists() else {}
