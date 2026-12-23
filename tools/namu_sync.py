#!/usr/bin/env python3
"""Compatibility entry point for card-number-based Korean source import."""
import argparse
from pathlib import Path
import sys

if __package__ in (None, ""):
    sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from tools import namuwiki_ko_import as namu


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--db", required=True)
    parser.add_argument("--delay", type=float, default=0.8)
    parser.add_argument("--timeout", type=float, default=20)
    parser.add_argument("--max-cards", type=int, default=0)
    parser.add_argument("--force", action="store_true")
    args = parser.parse_args()
    if args.max_cards or args.delay < 0 or args.timeout <= 0:
        parser.error("Use --max-cards 0, a nonnegative delay and positive timeout")
    updated = namu.import_from_pages(args.db, [], None, timeout=args.timeout,
        overwrite=args.force, search_card_numbers=True, crawl_linked=False,
        link_include=None, link_exclude=None, delay=args.delay)
    print(f"[DONE] updated={updated}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
