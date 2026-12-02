"""Kana helpers shared by the pipeline."""

from __future__ import annotations

_KATA_START, _KATA_END = 0x30A1, 0x30F6
_OFFSET = 0x60

_DAKUTEN = dict(
    zip(
        "かきくけこさしすせそたちつてとはひふへほ",
        "がぎぐげござじずぜぞだぢづでどばびぶべぼ",
    )
)
_HANDAKUTEN = dict(zip("はひふへほ", "ぱぴぷぺぽ"))


def kata_to_hira(text: str) -> str:
    return "".join(chr(ord(c) - _OFFSET) if _KATA_START <= ord(c) <= _KATA_END else c for c in text)


def hira_to_kata(text: str) -> str:
    return "".join(chr(ord(c) + _OFFSET) if _KATA_START - _OFFSET <= ord(c) <= _KATA_END - _OFFSET else c for c in text)


def is_kanji(ch: str) -> bool:
    cp = ord(ch)
    return (
        0x4E00 <= cp <= 0x9FFF
        or 0x3400 <= cp <= 0x4DBF
        or 0xF900 <= cp <= 0xFAFF
        or 0x20000 <= cp <= 0x2FFFF
        or ch == "々"
    )


def is_kana(ch: str) -> bool:
    cp = ord(ch)
    return 0x3040 <= cp <= 0x30FF or ch == "ー"


def has_kanji(text: str) -> bool:
    return any(is_kanji(c) for c in text)


def kanji_in(text: str) -> list[str]:
    seen: list[str] = []
    for c in text:
        if is_kanji(c) and c != "々" and c not in seen:
            seen.append(c)
    return seen


def kun_stem(kun: str) -> str:
    """'い.きる' -> 'い'; '-がわ' -> 'がわ'."""
    return kun.split(".")[0].replace("-", "")


def reading_variants(base: str) -> set[str]:
    """Spellings a reading can take inside a compound.

    Covers rendaku (か -> が/ぱ on the first kana) and gemination (がく -> がっ),
    which is how readings appear in JmdictFurigana segments.
    """
    variants = {base}
    if not base:
        return variants
    first = base[0]
    for table in (_DAKUTEN, _HANDAKUTEN):
        if first in table:
            variants.add(table[first] + base[1:])
    for v in list(variants):
        if len(v) >= 2 and v[-1] in "くきちつ":
            variants.add(v[:-1] + "っ")
    return variants
