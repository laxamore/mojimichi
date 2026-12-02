"""KanjiVG parsing: SVG stroke paths to absolute cubic Béziers and sampled points."""

from __future__ import annotations

import gzip
import math
import re
import xml.etree.ElementTree as ET
from dataclasses import dataclass
from pathlib import Path

KVG_NS = "http://kanjivg.tagaini.net"
SAMPLE_POINTS = 32

_TOKEN = re.compile(r"[MmCcSsLlHhVvZz]|-?(?:\d+\.?\d*|\.\d+)(?:[eE][-+]?\d+)?")

Point = tuple[float, float]
Cubic = tuple[Point, Point, Point, Point]


@dataclass
class Stroke:
    type: str
    cubics: list[Cubic]


def parse_path(d: str) -> list[Cubic]:
    """Convert an SVG path (as used by KanjiVG) into absolute cubic segments."""
    tokens = _TOKEN.findall(d)
    i = 0
    cmd = ""
    cur: Point = (0.0, 0.0)
    start: Point = (0.0, 0.0)
    last_ctrl: Point | None = None
    out: list[Cubic] = []

    def num() -> float:
        nonlocal i
        value = float(tokens[i])
        i += 1
        return value

    while i < len(tokens):
        if tokens[i].isalpha():
            cmd = tokens[i]
            i += 1
            if cmd in "Zz":
                if cur != start:
                    out.append(_line(cur, start))
                cur = start
                last_ctrl = None
                continue
        rel = cmd.islower()
        ox, oy = cur if rel else (0.0, 0.0)
        c = cmd.upper()
        if c == "M":
            cur = (ox + num(), oy + num())
            start = cur
            last_ctrl = None
            cmd = "l" if rel else "L"  # subsequent pairs are implicit line-tos
        elif c == "L":
            p = (ox + num(), oy + num())
            out.append(_line(cur, p))
            cur, last_ctrl = p, None
        elif c == "H":
            p = ((ox if rel else 0.0) + num(), cur[1])
            out.append(_line(cur, p))
            cur, last_ctrl = p, None
        elif c == "V":
            p = (cur[0], (oy if rel else 0.0) + num())
            out.append(_line(cur, p))
            cur, last_ctrl = p, None
        elif c == "C":
            c1 = (ox + num(), oy + num())
            c2 = (ox + num(), oy + num())
            p = (ox + num(), oy + num())
            out.append((cur, c1, c2, p))
            cur, last_ctrl = p, c2
        elif c == "S":
            c1 = (2 * cur[0] - last_ctrl[0], 2 * cur[1] - last_ctrl[1]) if last_ctrl else cur
            c2 = (ox + num(), oy + num())
            p = (ox + num(), oy + num())
            out.append((cur, c1, c2, p))
            cur, last_ctrl = p, c2
        else:
            raise ValueError(f"Unsupported path command {cmd!r} in {d!r}")
    return out


def _line(a: Point, b: Point) -> Cubic:
    return (a, _lerp(a, b, 1 / 3), _lerp(a, b, 2 / 3), b)


def _lerp(a: Point, b: Point, t: float) -> Point:
    return (a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t)


def _bezier(c: Cubic, t: float) -> Point:
    (x0, y0), (x1, y1), (x2, y2), (x3, y3) = c
    u = 1 - t
    a, b, cc, d = u * u * u, 3 * u * u * t, 3 * u * t * t, t * t * t
    return (a * x0 + b * x1 + cc * x2 + d * x3, a * y0 + b * y1 + cc * y2 + d * y3)


def sample(cubics: list[Cubic], n: int = SAMPLE_POINTS) -> list[Point]:
    """``n`` points evenly spaced along the stroke's arc length."""
    dense: list[Point] = []
    for c in cubics:
        steps = 24
        for k in range(steps + (1 if c is cubics[-1] else 0)):
            dense.append(_bezier(c, k / steps))
    if len(dense) < 2:
        return [dense[0]] * n if dense else []
    lengths = [0.0]
    for a, b in zip(dense, dense[1:]):
        lengths.append(lengths[-1] + math.dist(a, b))
    total = lengths[-1]
    if total == 0:
        return [dense[0]] * n
    out: list[Point] = []
    j = 0
    for k in range(n):
        target = total * k / (n - 1)
        while j < len(lengths) - 2 and lengths[j + 1] < target:
            j += 1
        seg = lengths[j + 1] - lengths[j]
        t = 0.0 if seg == 0 else (target - lengths[j]) / seg
        out.append(_lerp(dense[j], dense[j + 1], min(max(t, 0.0), 1.0)))
    return out


def format_path(cubics: list[Cubic]) -> str:
    """Compact form: "x y,x1 y1 x2 y2 x y,..." (start point, then one group per cubic)."""
    if not cubics:
        return ""
    parts = [f"{_f(cubics[0][0][0])} {_f(cubics[0][0][1])}"]
    for _, c1, c2, p in cubics:
        parts.append(" ".join(_f(v) for v in (*c1, *c2, *p)))
    return ",".join(parts)


def format_points(points: list[Point]) -> str:
    return ";".join(f"{x:.1f},{y:.1f}" for x, y in points)


def _f(v: float) -> str:
    s = f"{v:.1f}".rstrip("0").rstrip(".")
    return "0" if s in ("-0", "") else s


def load_kanjivg(path: Path) -> dict[str, list[Stroke]]:
    """Map each character to its strokes, in stroke order."""
    with gzip.open(path, "rb") as f:
        root = ET.parse(f).getroot()
    result: dict[str, list[Stroke]] = {}
    for kanji_el in root.iter("kanji"):
        kid = kanji_el.get("id", "")
        # Variants (e.g. kvg:kanji_05b57-Kaisho) are skipped: only the standard form is used.
        if not re.fullmatch(r"kvg:kanji_[0-9a-f]+", kid):
            continue
        char = chr(int(kid.rsplit("_", 1)[1], 16))
        strokes: list[tuple[int, Stroke]] = []
        for path_el in kanji_el.iter("path"):
            pid = path_el.get("id", "")
            m = re.search(r"-s(\d+)$", pid)
            if not m:
                continue
            stype = path_el.get(f"{{{KVG_NS}}}type", "") or ""
            strokes.append((int(m.group(1)), Stroke(stype, parse_path(path_el.get("d", "")))))
        strokes.sort(key=lambda s: s[0])
        result[char] = [s for _, s in strokes]
    return result
