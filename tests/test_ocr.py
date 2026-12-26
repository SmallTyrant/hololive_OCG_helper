"""Tests for hololive OCG Japanese/English OCR, scanner controls, search list behavior, and update policies."""

from __future__ import annotations

from contextlib import closing
from pathlib import Path
import sqlite3
import tempfile
import unittest
from unittest.mock import patch

from app.services.ocr import (
    build_ocr_index,
    extract_card_number_candidates,
    extract_name_candidates,
    recognize_text_from_image,
    resolve_card_from_ocr_text,
)
from app.services.schema import init_db

REPO_ROOT = Path(__file__).resolve().parents[1]


class CardOcrMatcherTests(unittest.TestCase):
    def test_extracts_standard_typo_and_bare_card_numbers(self):
        raw = """
        ホロライブオフィシャルカードゲーム
        ときのそら
        HBP0I-00O   h5D01 — 002   hY02 001   hBD24-010   hBP09003
        BP01-104    SD05-003      EB01-025   BP08001
        """
        candidates = extract_card_number_candidates(raw)
        self.assertIn("hBP01-000", candidates)
        self.assertIn("hSD01-002", candidates)
        self.assertIn("hY02-001", candidates)
        self.assertIn("hBD24-010", candidates)
        self.assertIn("hBP09-003", candidates)
        self.assertIn("hBP01-104", candidates)
        self.assertIn("hSD05-003", candidates)
        self.assertIn("hEB01-025", candidates)
        self.assertIn("hBP08-001", candidates)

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

            by_bare_number = resolve_card_from_ocr_text(conn, "BP01-001", allow_name_fallback=False)
            self.assertIsNotNone(by_bare_number)
            self.assertEqual(by_bare_number["card_number"], "hBP01-001")

            strict_miss = resolve_card_from_ocr_text(conn, "ときのそら", allow_name_fallback=False)
            self.assertIsNone(strict_miss)

            by_name = resolve_card_from_ocr_text(conn, "ときのそら", allow_name_fallback=True)
            self.assertIsNotNone(by_name)
            self.assertEqual(by_name["print_id"], 1)

    def test_multi_signal_japanese_english_index_ignores_korean_and_disambiguates(self):
        with closing(sqlite3.connect(":memory:")) as conn:
            conn.row_factory = sqlite3.Row
            init_db(conn)
            cards = [
                (
                    1,
                    "hBP01-001",
                    "天音かなた",
                    "推しホロメン",
                    "아마네 카나타",
                    "天音かなた\nカードタイプ 推しホロメン\nLIFE 5\n推しスキル\n[ホロパワー：-3]\nぎゅっぎゅっ\n相手のセンターホロメンの残りHPを50にする。",
                    "오시 스킬 꾹꾹",
                ),
                (
                    2,
                    "hBP01-009",
                    "天音かなた",
                    "ホロメン",
                    "아마네 카나타",
                    "天音かなた\nカードタイプ ホロメン\nHP 90\nBloomレベル\nDebut\nアーツ\nこんかなた～\u300040",
                    "아츠 콘카나타~",
                ),
                (
                    3,
                    "hBP01-010",
                    "天音かなた",
                    "ホロメン",
                    "아마네 카나타",
                    "天音かなた\nカードタイプ ホロメン\nHP 60\nBloomレベル\nDebut\nコラボエフェクト\nお出かけ天使\nアーツ\n行ってきまーす\u300020",
                    "콜라보 이펙트 외출 천사",
                ),
                (
                    4,
                    "hBP01-104",
                    "ふつうのパソコン",
                    "サポート / アイテム",
                    "보통 컴퓨터",
                    "自分のデッキから、Debutホロメン1枚を公開し、ステージに出す。そしてデッキをシャッフルする。",
                    "자신의 덱에서 Debut 홀로멤 1장을 공개하고 스테이지에 낸다.",
                ),
            ]
            for pid, cno, nja, ctype, nko, ja_txt, ko_txt in cards:
                conn.execute(
                    "INSERT INTO prints(print_id, card_number, name_ja, image_url, card_type, updated_at) "
                    "VALUES (?, ?, ?, '', ?, '2026-01-01T00:00:00Z')",
                    (pid, cno, nja, ctype),
                )
                conn.execute(
                    "INSERT INTO card_texts_ja(print_id, effect_text, updated_at) "
                    "VALUES (?, ?, '2026-01-01T00:00:00Z')",
                    (pid, ja_txt),
                )
                conn.execute(
                    "INSERT INTO card_texts_ko(print_id, name, effect_text, updated_at) "
                    "VALUES (?, ?, ?, '2026-01-01T00:00:00Z')",
                    (pid, nko, ko_txt),
                )
            conn.commit()

            index = build_ocr_index(conn)

            # 1) Unique Japanese support card title locks immediately
            pc = index.match("サポート アイテム\nふつうのパソコン", is_photo_pick=False)
            self.assertIsNotNone(pc.auto_matched)
            self.assertEqual(pc.auto_matched["card_number"], "hBP01-104")

            # 2) Same-name holomem cards disambiguated via Japanese skill / arts / collab text
            oshi = index.match("推しホロメン LIFE 5\n天音かなた\nぎゅっぎゅっ", is_photo_pick=False)
            self.assertIsNotNone(oshi.auto_matched)
            self.assertEqual(oshi.auto_matched["card_number"], "hBP01-001")

            debut_p = index.match("Debut HP 90\n天音かなた\nこんかなた〜 40", is_photo_pick=False)
            self.assertIsNotNone(debut_p.auto_matched)
            self.assertEqual(debut_p.auto_matched["card_number"], "hBP01-009")

            debut_u = index.match("Debut HP 60\n天音かなた\nお出かけ天使\n行ってきまーす 20", is_photo_pick=False)
            self.assertIsNotNone(debut_u.auto_matched)
            self.assertEqual(debut_u.auto_matched["card_number"], "hBP01-010")

            # 3) Ambiguous character name alone yields same-name candidates without false single-print lock
            ambig = index.match("Debut\n天音かなた", is_photo_pick=False)
            self.assertIsNone(ambig.auto_matched)
            self.assertGreaterEqual(len(ambig.candidates), 2)

            # 4) Korean-only text must NOT match in Japanese/English-only OCR index
            ko_only = index.match("아마네 카나타\n오시 스킬 꾹꾹\n보통 컴퓨터", is_photo_pick=False)
            self.assertIsNone(ko_only.auto_matched)
            self.assertEqual(ko_only.candidates, [])

            # 5) Random desk text produces zero false matches
            noise = index.match("MacBook Pro QWERTY 12345 COVER Corp.", is_photo_pick=False)
            self.assertIsNone(noise.auto_matched)
            self.assertEqual(noise.candidates, [])

    def test_resolve_card_against_assets_db(self):
        assets_db = REPO_ROOT / "app" / "assets" / "hololive_ocg.sqlite"
        if not assets_db.exists():
            self.skipTest("assets DB missing")
        with closing(sqlite3.connect(assets_db.resolve().as_uri() + "?mode=ro", uri=True)) as conn:
            conn.row_factory = sqlite3.Row
            matched = resolve_card_from_ocr_text(conn, "BP01-001", allow_name_fallback=False)
            self.assertIsNotNone(matched)
            self.assertEqual(matched["card_number"], "hBP01-001")

            by_ja_text = resolve_card_from_ocr_text(
                conn,
                "推しホロメン LIFE 5\n天音かなた\nぎゅっぎゅっ",
                allow_name_fallback=True,
            )
            self.assertIsNotNone(by_ja_text)
            self.assertEqual(by_ja_text["card_number"], "hBP01-001")

    def test_recognize_text_from_image_falls_back_to_card_number_filename(self):
        with tempfile.TemporaryDirectory() as tmp:
            fake_img = Path(tmp) / "hBP01-001_scan.png"
            fake_img.write_bytes(b"not-a-real-image")
            with patch("app.services.ocr._windows_ocr_image", return_value=""):
                text = recognize_text_from_image(fake_img)
            self.assertIn("hBP01-001", extract_card_number_candidates(text))

    def test_mobile_ocr_ui_search_list_only_and_update_policies(self):
        py_ocr = (REPO_ROOT / "app" / "services" / "ocr.py").read_text(encoding="utf-8")
        self.assertIn('lang="jpn+eng"', py_ocr)
        self.assertNotIn("jpn+kor+eng", py_ocr)

        android_scanner = (
            REPO_ROOT
            / "mobile"
            / "android"
            / "native"
            / "src"
            / "main"
            / "java"
            / "com"
            / "smalltyrant"
            / "hocgh"
            / "ui"
            / "CardOcrScannerDialog.kt"
        ).read_text(encoding="utf-8")
        ios_scanner = (
            REPO_ROOT / "mobile" / "ios" / "native" / "Sources" / "HocgNative" / "CardOcrScanner.swift"
        ).read_text(encoding="utf-8")

        # Left '사진 불러오기' + Right '초점 조절', no '지금 인식', no zoom preset buttons
        for src in (android_scanner, ios_scanner):
            self.assertIn("사진 불러오기", src)
            self.assertIn("초점 조절", src)
            self.assertIn("onSearchQueryRecognized", src)
            self.assertNotIn("지금 인식", src)
            self.assertNotIn("ZOOM_PRESETS", src)
            self.assertNotIn("zoomPresets", src)

        # iOS Vision OCR must recognize Japanese + English only (no Korean)
        self.assertIn('["ja-JP", "en-US"]', ios_scanner)
        self.assertNotIn("ko-KR", ios_scanner)

        # Search list-only before user taps a card + foreground update hooks
        android_vm = (
            REPO_ROOT
            / "mobile"
            / "android"
            / "native"
            / "src"
            / "main"
            / "java"
            / "com"
            / "smalltyrant"
            / "hocgh"
            / "ui"
            / "HocgViewModel.kt"
        ).read_text(encoding="utf-8")
        android_screen = (
            REPO_ROOT
            / "mobile"
            / "android"
            / "native"
            / "src"
            / "main"
            / "java"
            / "com"
            / "smalltyrant"
            / "hocgh"
            / "ui"
            / "HocgScreen.kt"
        ).read_text(encoding="utf-8")
        ios_vm = (
            REPO_ROOT / "mobile" / "ios" / "native" / "Sources" / "HocgNative" / "HocgViewModel.swift"
        ).read_text(encoding="utf-8")
        ios_content = (
            REPO_ROOT / "mobile" / "ios" / "native" / "Sources" / "HocgNative" / "ContentView.swift"
        ).read_text(encoding="utf-8")

        self.assertIn("Lifecycle.Event.ON_RESUME", android_screen)
        self.assertIn("onAppForegrounded()", android_screen)
        self.assertIn("showListOnly", android_screen)
        self.assertIn("onOcrQueryMatched", android_vm)
        self.assertNotIn("showDetail(first.printId)", android_vm)

        self.assertIn("scenePhase", ios_content)
        self.assertIn("onAppForegrounded()", ios_content)
        self.assertIn("showListOnly", ios_content)
        self.assertIn('"DB 업데이트"', ios_content)
        self.assertIn("onOcrQueryMatched", ios_vm)
        self.assertNotIn("showDetail(first.printId)", ios_vm)

        # iOS must NEVER show GitHub app-version update popups (TestFlight handles app updates)
        ios_dir = REPO_ROOT / "mobile" / "ios" / "native" / "Sources" / "HocgNative"
        for swift_file in ios_dir.glob("*.swift"):
            text = swift_file.read_text(encoding="utf-8")
            self.assertNotIn("appUpdateDialog", text, f"{swift_file.name} must not have appUpdateDialog")
            self.assertNotIn("fetchLatestApkInfo", text, f"{swift_file.name} must not check GitHub app binary")
            self.assertNotIn('"앱 업데이트"', text, f"{swift_file.name} must not show app update alert")


if __name__ == "__main__":
    unittest.main()
