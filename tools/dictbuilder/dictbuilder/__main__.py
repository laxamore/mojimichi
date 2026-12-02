"""Command line entry point: ``python -m dictbuilder <command>``."""

from __future__ import annotations

import argparse
import logging
import sys
from pathlib import Path

from . import fetch as fetch_mod

TOOL_DIR = Path(__file__).resolve().parent.parent
REPO_ROOT = TOOL_DIR.parent.parent
DEFAULT_LOCK = TOOL_DIR / "sources.lock"
DEFAULT_CACHE = TOOL_DIR / "cache"
DEFAULT_OUT = REPO_ROOT / "composeApp" / "src" / "androidMain" / "assets" / "dict.db"
DEFAULT_SQ = REPO_ROOT / "composeApp" / "src" / "commonMain" / "sqldelight" / "dict" / "dev" / "laxa" / "mojimichi" / "data" / "dict"
DEFAULT_CONTENT = REPO_ROOT / "content"


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(prog="dictbuilder", description="Build Mojimichi's dictionary database.")
    parser.add_argument("-v", "--verbose", action="store_true")
    sub = parser.add_subparsers(dest="command", required=True)

    p_fetch = sub.add_parser("fetch", help="download pinned sources into the cache")
    p_fetch.add_argument("--update", action="store_true", help="re-resolve the newest upstream releases first")

    p_build = sub.add_parser("build", help="build dict.db from cached sources")
    p_build.add_argument("--out", type=Path, default=DEFAULT_OUT)
    p_build.add_argument("--kanji-per-level", type=int, default=30)
    p_build.add_argument("--words-per-kanji", type=int, default=3)

    for p in (p_fetch, p_build):
        p.add_argument("--lock", type=Path, default=DEFAULT_LOCK)
        p.add_argument("--cache", type=Path, default=DEFAULT_CACHE)

    args = parser.parse_args(argv)
    logging.basicConfig(level=logging.DEBUG if args.verbose else logging.INFO, format="%(levelname)s %(message)s")

    if args.command == "fetch":
        if args.update or not args.lock.exists():
            fetch_mod.update_lock(args.lock)
        fetch_mod.fetch(args.lock, args.cache)
        return 0

    if args.command == "build":
        from .build import BuildConfig, build

        lock = fetch_mod.fetch(args.lock, args.cache)
        config = BuildConfig(
            cache_dir=args.cache,
            lock=lock,
            out=args.out,
            sq_dir=DEFAULT_SQ,
            content_dir=DEFAULT_CONTENT,
            repo_root=REPO_ROOT,
            kanji_per_level=args.kanji_per_level,
            words_per_kanji=args.words_per_kanji,
        )
        return 0 if build(config) else 1

    return 2


if __name__ == "__main__":
    sys.exit(main())
