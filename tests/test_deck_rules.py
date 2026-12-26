from contextlib import closing
from pathlib import Path
import sqlite3
import unittest

from app.services.db import list_cards_for_deck
from app.services.decks import (
    extract_card_type,
    get_deck_slot_counts,
    has_one_copy_rarity,
    has_unlimited_card_rule,
    is_oshi_card,
    is_yell_card,
    is_yell_card_number,
    max_per_card_limit,
    next_deck_slot_error,
)

ASSETS_DB = Path(__file__).resolve().parents[1] / "app" / "assets" / "hololive_ocg.sqlite"


class DeckRulesTests(unittest.TestCase):
    def test_oshi_card_with_empty_card_type_falls_back_to_ja_text(self):
        card = {
            "card_number": "hYS01-001",
            "card_type": "",
            "color": "",
            "ja_text": "七詩ムメイ\nカードタイプ 推しホロメン\nレアリティ OC\nLIFE 5",
        }
        self.assertEqual(extract_card_type(card["card_type"], card["ja_text"]), "推しホロメン")
        self.assertTrue(is_oshi_card(card))
        self.assertFalse(is_yell_card_number(card["card_number"]))
        self.assertFalse(is_yell_card(card))
        self.assertEqual(max_per_card_limit(card), 1)

    def test_yell_cards_allow_up_to_twenty_in_slot_and_no_four_card_cap(self):
        yell = {"card_number": "hY01-001", "card_type": "옐", "color": "백", "ja_text": "", "ko_text": ""}
        self.assertTrue(is_yell_card_number(yell["card_number"]))
        self.assertTrue(is_yell_card(yell))
        self.assertFalse(is_oshi_card(yell))
        self.assertEqual(max_per_card_limit(yell), 50)

        entries = [{"print_id": 1, "is_oshi": False, "is_yell": True, "qty": 19}]
        self.assertIsNone(next_deck_slot_error(False, True, entries))
        entries[0]["qty"] = 20
        self.assertIsNotNone(next_deck_slot_error(False, True, entries))

    def test_our_and_osr_rarity_limited_to_one(self):
        for rarity in ("OUR", "OSR"):
            card = {
                "card_number": "hBP01-001",
                "card_type": "홀로멤",
                "rarity": rarity,
                "ko_text": "",
                "ja_text": "",
            }
            self.assertTrue(has_one_copy_rarity(card))
            self.assertEqual(max_per_card_limit(card), 1)

        ill_card = {
            "card_number": "hBP01-002",
            "card_type": "홀로멤",
            "rarity": "",
            "illustration_rarities": "C,OSR,S",
        }
        self.assertEqual(max_per_card_limit(ill_card), 1)

    def test_sec_non_oshi_allows_four_copies(self):
        card = {
            "card_number": "hBP05-016",
            "card_type": "홀로멤",
            "illustration_rarities": "RR,SEC",
            "ko_text": "",
            "ja_text": "",
        }
        self.assertFalse(is_oshi_card(card))
        self.assertFalse(has_one_copy_rarity(card))
        self.assertEqual(max_per_card_limit(card), 4)

    def test_unlimited_rule_handles_newlines_and_slot_limit(self):
        ko_card = {"card_number": "hBP01-009", "card_type": "홀로멤", "ko_text": "이 카드는 덱에\n몇 장이라도\n넣을 수 있다."}
        ja_card = {"card_number": "hBP01-015", "card_type": "홀로멤", "ja_text": "このカードは\n何枚でも\n入れられる。"}
        alt_ko = {"card_number": "hBP01-021", "card_type": "홀로멤", "ko_text": "이 카드는 갯수 제한이 없다."}
        for card in (ko_card, ja_card, alt_ko):
            self.assertTrue(has_unlimited_card_rule(card.get("ko_text", ""), card.get("ja_text", "")))
            self.assertEqual(max_per_card_limit(card), 50)

        main_entries = [{"print_id": 10, "is_oshi": False, "is_yell": False, "qty": 50}]
        self.assertIsNotNone(next_deck_slot_error(False, False, main_entries))
        self.assertEqual(get_deck_slot_counts(main_entries), (0, 0, 50))

    @unittest.skipUnless(ASSETS_DB.exists(), "app/assets DB is missing")
    def test_assets_db_deck_rules_and_full_listing(self):
        with closing(sqlite3.connect(ASSETS_DB.resolve().as_uri() + "?mode=ro", uri=True)) as conn:
            conn.row_factory = sqlite3.Row
            cards = list_cards_for_deck(conn)
            self.assertGreaterEqual(len(cards), 1529)
            by_number = {row["card_number"].upper(): row for row in cards}

            for num in ("HYS01-001", "HYS01-002", "HYS01-003", "HYS01-004", "HBD24-067", "HBP10-001", "HBP10-006", "HSD20-001", "HSD21-001"):
                card = by_number[num]
                self.assertTrue(is_oshi_card(card), num)
                self.assertFalse(is_yell_card(card), num)
                self.assertEqual(max_per_card_limit(card), 1, num)

            for num in ("HY01-001", "HY01-016", "HY01-021", "HY02-001", "HY03-001", "HY04-001", "HY05-001", "HY06-012", "HY06-013", "HY06-016"):
                card = by_number[num]
                self.assertFalse(is_oshi_card(card), num)
                self.assertTrue(is_yell_card(card), num)
                self.assertEqual(max_per_card_limit(card), 50, num)

            for num in ("HBP02-084", "HBP05-016", "HBP05-080", "HBP10-015", "HSD20-011", "HPR-001", "HPR-002"):
                self.assertEqual(max_per_card_limit(by_number[num]), 4, num)

            for num in ("HBP10-072", "HSD20-002", "HSD20-008", "HSD21-002"):
                self.assertEqual(max_per_card_limit(by_number[num]), 50, num)

            unlimited = [row for row in cards if has_unlimited_card_rule(row.get("ko_text", ""), row.get("ja_text", ""))]
            self.assertEqual(len({row["card_number"] for row in unlimited}), 76)


if __name__ == "__main__":
    unittest.main()
