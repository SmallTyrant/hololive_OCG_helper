#!/usr/bin/env python3
from __future__ import annotations

import sqlite3
import sys
from collections import Counter
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
if str(ROOT) not in sys.path:
    sys.path.insert(0, str(ROOT))

from app.services.decks import (
    card_rarities,
    extract_card_type,
    has_unlimited_card_rule,
    is_oshi_card,
    is_yell_card,
    max_per_card_limit,
)

DB_PATH = ROOT / "app" / "assets" / "hololive_ocg.sqlite"


def parse_card_type(row: sqlite3.Row) -> str:
    return extract_card_type(row["card_type"] or "", row["ja_text"] or "")


def is_oshi(row: sqlite3.Row) -> bool:
    return is_oshi_card(dict(row))


def is_yell(row: sqlite3.Row) -> bool:
    return is_yell_card(dict(row))


def has_unlimited_rule(row: sqlite3.Row) -> bool:
    return has_unlimited_card_rule(row["ko_text"] or "", row["ja_text"] or "")


def rarity_set(row: sqlite3.Row) -> set[str]:
    return card_rarities(dict(row))


def max_per_card_policy(row: sqlite3.Row) -> int:
    return max_per_card_limit(dict(row))


def main() -> int:
    conn = sqlite3.connect(DB_PATH)
    conn.row_factory = sqlite3.Row
    rows = conn.execute(
        """
        SELECT
            p.print_id,
            p.card_number,
            COALESCE(p.card_type, '') AS card_type,
            COALESCE(p.color, '') AS color,
            COALESCE(p.rarity, '') AS rarity,
            COALESCE(ko.effect_text, '') AS ko_text,
            COALESCE(ja.effect_text, '') AS ja_text,
            COALESCE((
                SELECT GROUP_CONCAT(DISTINCT UPPER(COALESCE(ci.rarity, '')))
                FROM card_illustrations ci
                WHERE UPPER(ci.card_number) = UPPER(p.card_number)
            ), '') AS illustration_rarities
        FROM prints p
        LEFT JOIN card_texts_ko ko ON ko.print_id = p.print_id
        LEFT JOIN card_texts_ja ja ON ja.print_id = p.print_id
        ORDER BY p.card_number, p.print_id
        """
    ).fetchall()

    counts = Counter()
    sec_non_oshi: list[tuple[str, str]] = []
    unlimited_cards: list[str] = []

    for row in rows:
        limit = max_per_card_policy(row)
        counts[limit] += 1
        rset = rarity_set(row)
        if "SEC" in rset and not is_oshi(row):
            sec_non_oshi.append((row["card_number"], parse_card_type(row)))
        if has_unlimited_rule(row):
            unlimited_cards.append(row["card_number"])

    print(f"DB: {DB_PATH}")
    print(f"Total prints: {len(rows)}")
    print("Limit distribution:")
    for key in sorted(counts.keys()):
        print(f"  {key}: {counts[key]}")

    print(f"SEC non-oshi card count: {len(sec_non_oshi)}")
    for card_number, card_type in sec_non_oshi[:20]:
        print(f"  - {card_number} ({card_type})")

    unique_unlimited = sorted(set(unlimited_cards))
    print(f"Unlimited-rule card count: {len(unique_unlimited)}")
    for card_number in unique_unlimited[:20]:
        print(f"  - {card_number}")

    # Spot checks requested in thread.
    print("Spot check:")
    targets = ["hBP07-102", "hBP04-104", "hBP04-072", "hBP02-084", "hBP05-016", "hBP05-080"]
    by_upper = {str(r["card_number"]).upper(): r for r in rows}
    for cn in targets:
        row = by_upper.get(cn.upper())
        if not row:
            print(f"  - {cn}: not found")
            continue
        print(f"  - {cn}: {max_per_card_policy(row)}")

    conn.close()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
