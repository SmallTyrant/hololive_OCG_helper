"""Tests for hololive OCG card OCR matching and Liquid Glass mobile navigation UI."""

from __future__ import annotations

from contextlib import closing
from pathlib import Path
import sqlite3
import tempfile
import unittest
from unittest.mock import patch

from app.services.ocr import (
    extract_card_number_candidates,
    extract_name_candidates,
    recognize_text_from_image,
    resolve_card_from_ocr_text,
)
from app.services.schema import init_db


class CardOcrMatcherTests(unittest.TestCase):
    def test_extracts_standard_and_ocr_typo_card_numbers(self):
        raw = """
        ホロライブオフィシャルカードゲーム
        ときのそら
        HBP0I-00O   h5D01 — 002   hY02 001   hBD24-010   hBP09003
        """
        candidates = extract_card_number_candidates(raw)
        self.assertIn("hBP01-000", candidates)
        self.assertIn("hSD01-002", candidates)
        self.assertIn("hY02-001", candidates)
        self.assertIn("hBD24-010", candidates)
        self.assertIn("hBP09-003", candidates)

    def test_extract_name_candidates_filters_noise(self):
        raw = "HP 120\nLIFE 5\n推しホロメン\n星街すいせい\n© COVER Corp."
        names = extract_name_candidates(raw)
        self.assertEqual(names, ["星街すいせい"])

    def test_resolve_card_from_ocr_text_in_memory_db(self):
        with closing(sqlite3.connect(":memory:")) as conn:
            conn.row_factory = sqlite3.Row
            init_db(conn)
            conn.execute(
                "INSERT INTO prints(print_id, card_number, name_ja, image_url, card_type, updated_at) "
                "VALUES (1, 'hBP01-001', 'ときのそら', '', '推しホロメン', '2026-01-01T00:00:00Z')"
            )
            conn.execute(
                "INSERT INTO card_texts_ko(print_id, name, effect_text, updated_at) "
                "VALUES (1, '토키노 소라', '효과', '2026-01-01T00:00:00Z')"
            )
            conn.commit()

            by_number = resolve_card_from_ocr_text(conn, "HBP0I-00I", allow_name_fallback=False)
            self.assertIsNotNone(by_number)
            self.assertEqual(by_number["card_number"], "hBP01-001")

            strict_miss = resolve_card_from_ocr_text(conn, "ときのそら", allow_name_fallback=False)
            self.assertIsNone(strict_miss)

            by_name = resolve_card_from_ocr_text(conn, "ときのそら", allow_name_fallback=True)
            self.assertIsNotNone(by_name)
            self.assertEqual(by_name["print_id"], 1)

    def test_resolve_card_against_assets_db(self):
        assets_db = Path(__file__).resolve().parents[1] / "app" / "assets" / "hololive_ocg.sqlite"
        if not assets_db.exists():
            self.skipTest("assets DB missing")
        with closing(sqlite3.connect(assets_db.resolve().as_uri() + "?mode=ro", uri=True)) as conn:
            conn.row_factory = sqlite3.Row
            matched = resolve_card_from_ocr_text(conn, "HBP01-001", allow_name_fallback=False)
            self.assertIsNotNone(matched)
            self.assertEqual(matched["card_number"], "hBP01-001")

    def test_recognize_text_from_image_falls_back_to_card_number_filename(self):
        with tempfile.TemporaryDirectory() as tmp:
            fake_img = Path(tmp) / "hBP01-001_scan.png"
            fake_img.write_bytes(b"not-a-real-image")
            with patch("app.services.ocr._windows_ocr_image", return_value=""):
                text = recognize_text_from_image(fake_img)
            self.assertIn("hBP01-001", extract_card_number_candidates(text))


if __name__ == "__main__":
    unittest.main()
