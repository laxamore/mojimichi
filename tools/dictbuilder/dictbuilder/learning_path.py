"""Learning path generation: components -> kanji -> words, grouped into levels."""

from __future__ import annotations

import heapq
import logging
from collections import Counter
from dataclasses import dataclass

from .kana import kanji_in
from .loaders import KanjiEntry

log = logging.getLogger(__name__)

# RADKFILE uses ordinary kanji as stand-ins for some component shapes (化 for 亻 ...).
# Those are always components, never prerequisite kanji.
STAND_INS = frozenset("化个并刈乞込尚忙扎汁犯艾邦阡老杰礼疔禹初買滴")

TIER = {"joyo": 0, "jinmeiyo": 1}
# JMdict priority follows newspaper frequency (会見 and 大蔵省 outrank 見る), so JLPT-listed
# words move ahead of news vocabulary when picking words for a kanji.
JLPT_BOOST = {5: 24, 4: 18, 3: 12, 2: 6, 1: 0}
_GRADE_ORDER = {1: 0, 2: 1, 3: 2, 4: 3, 5: 4, 6: 5, 8: 6, 9: 7, 10: 8}


@dataclass
class PathItem:
    level: int
    item_type: str  # 'component' | 'kanji' | 'word'
    item_key: str
    track: str = "main"


@dataclass
class WordCandidate:
    ent_seq: int
    form: str
    priority: int
    jlpt: int | None = None


def kanji_score(k: KanjiEntry) -> float:
    """Lower is taught earlier. Blends frequency, school grade and JLPT level."""
    freq = k.freq_rank if k.freq_rank else 2600
    grade = _GRADE_ORDER.get(k.grade, 9) * (2500 / 8)
    jlpt = {5: 0, 4: 600, 3: 1200, 2: 1800, 1: 2400}.get(k.jlpt, 2600)
    return 0.5 * freq + 0.25 * grade + 0.25 * jlpt + k.strokes


def build_path(
    kanji: dict[str, KanjiEntry],
    krad: dict[str, list[str]],
    words: list[WordCandidate],
    kanji_per_level: int,
    words_per_kanji: int,
) -> tuple[list[PathItem], dict[str, list[str]]]:
    # Old-form duplicates without readings in KANJIDIC2 (e.g. 歷 next to 歴) stay out of the path.
    path_kanji = {lit: k for lit, k in kanji.items() if k.kanji_set in TIER and (k.on or k.kun)}

    # Prerequisites per kanji: components, or earlier kanji when the element is itself a path kanji.
    prereq_kanji: dict[str, set[str]] = {}
    prereq_comp: dict[str, list[str]] = {}
    for lit, k in path_kanji.items():
        kd, comps = set(), []
        for el in krad.get(lit, []):
            if el == lit:
                continue
            other = path_kanji.get(el)
            if el not in STAND_INS and other is not None and TIER[other.kanji_set] <= TIER[k.kanji_set]:
                kd.add(el)
            else:
                comps.append(el)
        prereq_kanji[lit] = kd
        prereq_comp[lit] = comps

    # Priority topological sort, one tier at a time (Jōyō first, then Jinmeiyō).
    order: list[str] = []
    placed: set[str] = set()
    for tier in sorted(set(TIER.values())):
        remaining = {lit for lit, k in path_kanji.items() if TIER[k.kanji_set] == tier}
        dependents: dict[str, list[str]] = {}
        indeg: dict[str, int] = {}
        for lit in remaining:
            deps = [d for d in prereq_kanji[lit] if d not in placed]
            indeg[lit] = len(deps)
            for d in deps:
                dependents.setdefault(d, []).append(lit)
        # A prerequisite is due as soon as the most urgent kanji that needs it: 斤 on its own
        # would come late and hold back 新 for dozens of levels.
        own = {l: kanji_score(path_kanji[l]) for l in remaining}
        urgency = dict(own)
        for _ in range(len(remaining)):
            changed = False
            for lit in remaining:
                for d in prereq_kanji[lit]:
                    if d in urgency and urgency[lit] < urgency[d]:
                        urgency[d] = urgency[lit]
                        changed = True
            if not changed:
                break

        def rank(l: str) -> tuple[float, float, str]:
            return urgency[l], own[l], l

        heap = [rank(l) for l in remaining if indeg[l] == 0]
        heapq.heapify(heap)
        while remaining:
            if not heap:
                # A dependency cycle: release the best-scoring blocked kanji.
                lit = min(remaining, key=rank)
                log.warning("breaking prerequisite cycle at %s", lit)
            else:
                *_, lit = heapq.heappop(heap)
                if lit in placed:
                    continue
            order.append(lit)
            placed.add(lit)
            remaining.discard(lit)
            for dep in dependents.get(lit, []):
                indeg[dep] -= 1
                if indeg[dep] == 0 and dep in remaining:
                    heapq.heappush(heap, rank(dep))

    # Levels: a fixed number of kanji each; Jinmeiyō starts on a fresh level.
    kanji_level: dict[str, int] = {}
    level, count, prev_tier = 1, 0, 0
    for lit in order:
        tier = TIER[path_kanji[lit].kanji_set]
        if (count >= kanji_per_level) or (tier != prev_tier and count > 0):
            level += 1
            count = 0
        kanji_level[lit] = level
        count += 1
        prev_tier = tier

    # A short last level in a tier (fewer than half the usual kanji) joins the level before it.
    for tier in set(TIER.values()):
        tier_levels = Counter(kanji_level[l] for l in order if TIER[path_kanji[l].kanji_set] == tier)
        if not tier_levels:
            continue
        last = max(tier_levels)
        if tier_levels[last] < kanji_per_level / 2 and last - 1 in tier_levels:
            for l in order:
                if kanji_level[l] == last:
                    kanji_level[l] = last - 1
    used = sorted(set(kanji_level.values()))
    renumber = {old: new for new, old in enumerate(used, start=1)}
    kanji_level = {l: renumber[v] for l, v in kanji_level.items()}

    items: list[PathItem] = []
    prerequisites: dict[str, list[str]] = {}
    seen_components: set[str] = set()
    for lit in order:
        lv = kanji_level[lit]
        for comp in prereq_comp[lit]:
            if comp not in seen_components:
                seen_components.add(comp)
                items.append(PathItem(lv, "component", f"c:{comp}"))
        items.append(PathItem(lv, "kanji", f"k:{lit}"))
        prerequisites[f"k:{lit}"] = [f"c:{c}" for c in prereq_comp[lit]] + [f"k:{d}" for d in sorted(prereq_kanji[lit])]

    # Words: ~N per kanji on the main track, up to N more on the optional track. Each kanji
    # first gets its most common word written with it alone (見る, 大きい, 水), which also
    # teaches its kun'yomi; the other slots go by rank.
    ranked = sorted(words, key=lambda w: (w.priority - JLPT_BOOST.get(w.jlpt, 0), len(w.form), w.ent_seq))
    own: dict[str, WordCandidate] = {}
    for cand in ranked:
        ks = set(kanji_in(cand.form))
        if len(ks) == 1 and (k := next(iter(ks))) in kanji_level:
            own.setdefault(k, cand)
    first = {c.ent_seq for c in own.values()}
    counts: dict[str, int] = {}
    for cand in list(own.values()) + [c for c in ranked if c.ent_seq not in first]:
        ks = kanji_in(cand.form)
        if not ks or any(k not in kanji_level for k in ks):
            continue
        lowest = min(counts.get(k, 0) for k in ks)
        if lowest >= 2 * words_per_kanji:
            continue
        track = "main" if lowest < words_per_kanji else "more"
        for k in ks:
            counts[k] = counts.get(k, 0) + 1
        key = f"w:{cand.ent_seq}:{cand.form}"
        items.append(PathItem(max(kanji_level[k] for k in ks), "word", key, track))
        prerequisites[key] = [f"k:{k}" for k in ks]

    type_order = {"component": 0, "kanji": 1, "word": 2}
    items = [it for _, it in sorted(enumerate(items), key=lambda p: (p[1].level, type_order[p[1].item_type], p[0]))]
    return items, prerequisites
