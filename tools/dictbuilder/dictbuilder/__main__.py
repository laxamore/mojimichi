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

    p_brief = sub.add_parser("brief", help="print the data needed to write mnemonics for a level range")
    p_brief.add_argument("first", type=int)
    p_brief.add_argument("last", type=int)
    p_check = sub.add_parser("check-mnemonics", help="validate content/mnemonics against the built dict.db")
    p_check.add_argument("first", type=int, nargs="?")
    p_check.add_argument("last", type=int, nargs="?")
    p_gen = sub.add_parser("generate-mnemonics", help="draft mnemonics with the Claude API (uses API credits)")
    p_gen.add_argument("first", type=int)
    p_gen.add_argument("last", type=int)
    p_gen.add_argument("--model", default="claude-opus-5-5", choices=["claude-opus-5-5", "claude-sonnet-5-5"])
    p_gen.add_argument("--effort", default="medium", choices=["low", "medium", "high", "xhigh", "max"])
    p_gen.add_argument("--batch", action="store_true", help="use the Message Batches API (50%% cheaper, slower)")
    p_gen.add_argument("--force", action="store_true", help="regenerate items that already have a mnemonic")
    p_gen.add_argument("--parallel", type=int, default=6, help="levels in flight at once without --batch (default 6)")
    p_gen.add_argument("--redo-readings", action="store_true", help="only rewrite reading mnemonics that teach an outdated reading")

    p_tr = sub.add_parser("translate-meanings", help="translate learning-path meanings to Indonesian (uses API credits)")
    p_tr.add_argument("what", choices=["kanji", "words", "common-words"], help="common-words: every word JMdict marks common")
    p_tr.add_argument("--model", default="claude-opus-5-5", choices=["claude-opus-5-5", "claude-sonnet-5-5"])
    p_tr.add_argument("--effort", default="medium", choices=["low", "medium", "high"])
    p_tr.add_argument("--chunk-size", type=int, default=0, help="items per request (default: 100 kanji or 40 words)")
    p_tr.add_argument("--limit", type=int, help="translate at most this many items (for a pilot)")
    p_tr.add_argument("--direct", action="store_true", help="regular calls instead of the Batch API (twice the price, no queue)")

    p_ans = sub.add_parser("draft-answers", help="draft extra accepted answers for course items (uses API credits)")
    p_ans.add_argument("lang", choices=["en", "id"])
    p_ans.add_argument("what", nargs="?", default="all", choices=["all", "components", "kanji", "words"])
    p_ans.add_argument("--model", default="deepseek-flash", choices=["deepseek-flash", "deepseek-v4.1-flash-1017", "claude-opus-5-5", "claude-sonnet-5-5"],
                       help="deepseek-flash: DeepSeek's API (DEEPSEEK_API_KEY); deepseek-v4.1-flash-1017: Experiential Labs (EXPLABS_API_KEY)")
    p_ans.add_argument("--effort", default="high", choices=["low", "medium", "high"], help="DeepSeek supports low and high")
    p_ans.add_argument("--chunk-size", type=int, default=40, help="items per request (default 40)")
    p_ans.add_argument("--limit", type=int, help="draft at most this many items (for a pilot)")

    p_cov = sub.add_parser("coverage", help="report translation and mnemonic coverage per language")
    p_cov.add_argument("--write", action="store_true", help="write docs/COVERAGE.md instead of printing")

    for p in (p_brief, p_check, p_gen, p_tr, p_ans, p_cov):
        p.add_argument("--db", type=Path, default=DEFAULT_OUT)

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

    if args.command == "brief":
        from .mnemonics import brief

        print(brief(args.db, DEFAULT_CONTENT, args.first, args.last))
        return 0

    if args.command == "coverage":
        import sqlite3

        from .coverage import compute, markdown

        text = markdown(compute(sqlite3.connect(args.db), DEFAULT_CONTENT))
        if args.write:
            (REPO_ROOT / "docs" / "COVERAGE.md").write_text(text, encoding="utf-8")
        else:
            print(text)
        return 0

    if args.command == "check-mnemonics":
        from .mnemonics import check

        problems = check(args.db, DEFAULT_CONTENT, args.first, args.last)
        for problem in problems:
            print(problem)
        print(f"{len(problems)} problem(s)")
        return 1 if problems else 0

    if args.command == "translate-meanings":
        from .translate import translate

        translate(
            args.db, DEFAULT_CONTENT, TOOL_DIR / "generation-log.jsonl", args.what, args.model, args.effort,
            args.chunk_size or (100 if args.what == "kanji" else 40), args.limit, use_batch=not args.direct,
        )
        return 0

    if args.command == "draft-answers":
        from .answers import draft_answers

        draft_answers(
            args.db, DEFAULT_CONTENT, TOOL_DIR / "generation-log.jsonl", args.lang, args.what, args.model, args.effort,
            args.chunk_size, args.limit,
        )
        return 0

    if args.command == "generate-mnemonics":
        from .generate import generate

        generate(
            args.db, DEFAULT_CONTENT, TOOL_DIR / "generation-log.jsonl", args.first, args.last,
            model=args.model, effort=args.effort, use_batch=args.batch, force=args.force, redo_readings=args.redo_readings, parallel=args.parallel,
        )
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
