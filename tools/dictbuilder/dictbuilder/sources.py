"""Upstream data sources.

Each source is pinned to an exact release in ``sources.lock`` (written by
``dictbuilder fetch``). ``dictbuilder fetch --update`` resolves the latest
releases again; everything else only ever reads the lock file, so builds are
reproducible.
"""

from __future__ import annotations

from dataclasses import dataclass


@dataclass(frozen=True)
class Source:
    key: str
    name: str
    license: str
    homepage: str
    attribution: str
    # How to resolve the download URL when updating.
    github_repo: str | None = None
    asset_prefix: str | None = None
    asset_suffix: str | None = None
    raw_paths: tuple[str, ...] = ()
    # Sources without versioned releases: a single URL whose content changes upstream.
    rolling_url: str | None = None


JMDICT = Source(
    key="jmdict",
    name="JMdict (via jmdict-simplified, with Tatoeba examples)",
    license="CC BY-SA 4.0",
    homepage="https://www.edrdg.org/jmdict/j_jmdict.html",
    attribution=(
        "This app uses the JMdict dictionary file. This file is the property of the "
        "Electronic Dictionary Research and Development Group, and is used in conformance "
        "with the Group's licence (https://www.edrdg.org/edrdg/licence.html). Example "
        "sentences come from the Tatoeba project (https://tatoeba.org), CC BY 2.0 FR."
    ),
    github_repo="scriptin/jmdict-simplified",
    asset_prefix="jmdict-examples-eng-",
    asset_suffix=".json.zip",
)

JMDICT_PRIORITY = Source(
    key="jmdict_priority",
    name="JMdict XML (priority tags only)",
    license="CC BY-SA 4.0",
    homepage="https://www.edrdg.org/jmdict/j_jmdict.html",
    attribution="See JMdict.",
    rolling_url="https://www.edrdg.org/pub/Nihongo/JMdict_e.gz",
)

KANJIDIC = Source(
    key="kanjidic",
    name="KANJIDIC2 (via jmdict-simplified)",
    license="CC BY-SA 4.0",
    homepage="https://www.edrdg.org/wiki/index.php/KANJIDIC_Project",
    attribution=(
        "This app uses the KANJIDIC2 dictionary file, the property of the Electronic "
        "Dictionary Research and Development Group, used in conformance with the Group's "
        "licence (https://www.edrdg.org/edrdg/licence.html)."
    ),
    github_repo="scriptin/jmdict-simplified",
    asset_prefix="kanjidic2-en-",
    asset_suffix=".json.zip",
)

KRADFILE = Source(
    key="kradfile",
    name="KRADFILE (via jmdict-simplified)",
    license="CC BY-SA 4.0",
    homepage="https://www.edrdg.org/krad/kradinf.html",
    attribution=(
        "This app uses the KRADFILE/RADKFILE component files, the property of the "
        "Electronic Dictionary Research and Development Group, used in conformance with "
        "the Group's licence (https://www.edrdg.org/edrdg/licence.html)."
    ),
    github_repo="scriptin/jmdict-simplified",
    asset_prefix="kradfile-",
    asset_suffix=".json.zip",
)

RADKFILE = Source(
    key="radkfile",
    name="RADKFILE (via jmdict-simplified)",
    license="CC BY-SA 4.0",
    homepage="https://www.edrdg.org/krad/kradinf.html",
    attribution="See KRADFILE.",
    github_repo="scriptin/jmdict-simplified",
    asset_prefix="radkfile-",
    asset_suffix=".json.zip",
)

FURIGANA = Source(
    key="furigana",
    name="JmdictFurigana",
    license="CC BY-SA 4.0",
    homepage="https://github.com/Doublevil/JmdictFurigana",
    attribution="Furigana data from JmdictFurigana by Doublevil (CC BY-SA 4.0).",
    github_repo="Doublevil/JmdictFurigana",
    asset_prefix="JmdictFurigana",
    asset_suffix=".json.zip",
)

KANJIVG = Source(
    key="kanjivg",
    name="KanjiVG",
    license="CC BY-SA 3.0",
    homepage="https://kanjivg.tagaini.net",
    attribution=(
        "Stroke order data from KanjiVG, copyright (C) 2009-2026 Ulrich Apel, "
        "CC BY-SA 3.0 (https://kanjivg.tagaini.net)."
    ),
    github_repo="KanjiVG/kanjivg",
    asset_prefix="kanjivg-",
    asset_suffix=".xml.gz",
)

KANJIUM = Source(
    key="kanjium",
    name="Kanjium",
    license="CC BY-SA 4.0",
    homepage="https://github.com/mifunetoshiro/kanjium",
    attribution=(
        "Pitch accent, JLPT levels, radical names and look-alike kanji from Kanjium by "
        "mifunetoshiro (CC BY-SA 4.0), which includes JLPT data by Jonathan Waller "
        "(http://www.tanos.co.uk/)."
    ),
    github_repo="mifunetoshiro/kanjium",
    raw_paths=(
        "data/source_files/raw/accents.txt",
        "data/source_files/kanjidict.txt",
        "data/source_files/edict.txt",
        "data/source_files/lookalikes.txt",
        "data/source_files/radicals.txt",
        "data/source_files/radicals_variants.txt",
    ),
)

ALL_SOURCES: tuple[Source, ...] = (
    JMDICT,
    JMDICT_PRIORITY,
    KANJIDIC,
    KRADFILE,
    RADKFILE,
    FURIGANA,
    KANJIVG,
    KANJIUM,
)
