from contextlib import closing
from pathlib import Path
import sqlite3
import tempfile
import threading
import unittest
from unittest.mock import patch

import requests

from app.services.schema import init_db
from tools import card_collector as collector, card_pipeline as cp


URL = "https://namu.wiki/w/카드"


def korean(number="hBP09-001", effect="카드를 한 장 뽑는다."):
    return (f"<meta charset='utf-8'><table><tr><th>카드번호</th><th>카드명</th><th>효과</th></tr>"
            f"<tr><td>{number}</td><td>한국어 이름</td><td>{effect}</td></tr></table>").encode()


def official(number="hBP09-001"):
    return dict(card_number=number, name="Official name", card_type="ホロメン", rarity="C",
                color="白", product="Pack", tags=[], image_url="https://example.invalid/card.png",
                detail_id=1, detail_url="https://example.invalid/card", set_code="hBP09", raw_text="Effect")


class CollectorTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.db = self.root / "cards.sqlite"
        with closing(sqlite3.connect(self.db)) as conn:
            init_db(conn)
            conn.execute("INSERT INTO prints(card_number,name_ja,updated_at) VALUES('hBP09-001','Official name','2026-10-16')")
            conn.commit()

    def effects(self, path=None):
        with closing(sqlite3.connect(path or self.db)) as conn:
            return conn.execute("SELECT effect_text FROM card_texts_ko ORDER BY print_id").fetchall()

    def test_url_normalization_deduplicates_and_rejects_non_article_urls(self):
        urls = collector.normalize_namu_urls(URL + "#section\nhttps://namu.wiki/w/%EC%B9%B4%EB%93%9C\n")
        self.assertEqual(len(urls), 1)
        self.assertNotIn("#", urls[0])
        for invalid in ("", "https://example.com/w/card", "https://namu.wiki.evil/w/a", "file:///tmp/a", "https://namu.wiki/w/", "https://namu.wiki/search?q=a"):
            with self.subTest(url=invalid), self.assertRaises(ValueError):
                collector.normalize_namu_urls(invalid)

    def test_existing_card_updates_with_provenance_and_backup(self):
        events = []
        with patch.object(cp.HtmlSource, "fetch", return_value=korean()), patch.object(cp, "collect_cards") as official_fetch:
            report = collector.run_collection(self.db, urls=URL, overwrite=True, emit=lambda *event: events.append(event))
        official_fetch.assert_not_called()
        self.assertEqual(report["korean_updated"], 1)
        self.assertEqual(self.effects(), [("카드를 한 장 뽑는다.",)])
        self.assertEqual(self.effects(report["backup"]), [])
        with closing(sqlite3.connect(self.db)) as conn:
            source = conn.execute("SELECT memo FROM card_texts_ko").fetchone()[0]
        self.assertEqual(source, collector.normalize_namu_urls(URL)[0])
        self.assertIn("saving", [event[0] for event in events])

    def test_missing_cards_added_from_official_to_new_database(self):
        target = self.root / "new" / "cards.sqlite"
        with patch.object(cp.HtmlSource, "fetch", return_value=korean()), patch.object(cp, "collect_cards", return_value=[official()]):
            report = collector.run_collection(target, urls=URL)
        self.assertEqual(report["added"], 1)
        self.assertIsNone(report["backup"])
        self.assertEqual(self.effects(target), [("카드를 한 장 뽑는다.",)])

    def test_missing_card_disabled_and_unresolved_preserve_original(self):
        before = self.db.read_bytes()
        for enabled in (False, True):
            with self.subTest(add_missing=enabled), patch.object(cp.HtmlSource, "fetch", return_value=korean("hBP09-002")), patch.object(cp, "collect_cards", return_value=[]), self.assertRaises(ValueError):
                collector.run_collection(self.db, urls=URL, add_missing=enabled)
        self.assertEqual(self.db.read_bytes(), before)
        self.assertFalse((self.root / "backups").exists())

    def test_failed_second_page_never_saves_first_page(self):
        with patch.object(cp.HtmlSource, "fetch", side_effect=[korean(), requests.HTTPError("403")]), self.assertRaises(requests.HTTPError):
            collector.run_collection(self.db, urls=URL + "\n" + URL + "2")
        self.assertEqual(self.effects(), [])
        self.assertFalse((self.root / "backups").exists())

    def test_conflicting_pages_never_write(self):
        with patch.object(cp.HtmlSource, "fetch", side_effect=[korean(), korean(effect="다른 효과")]), self.assertRaises(cp.ImportFailure):
            collector.run_collection(self.db, urls=URL + "\n" + URL + "2")
        self.assertEqual(self.effects(), [])

    def test_block_page_is_not_reported_as_success(self):
        with patch.object(cp.HtmlSource, "fetch", return_value=b"<html>Access denied</html>"), self.assertRaises(cp.ImportFailure):
            collector.run_collection(self.db, urls=URL)
        self.assertEqual(self.effects(), [])

    def test_dry_run_preserves_existing_and_does_not_create_new_database(self):
        before = self.db.read_bytes()
        with patch.object(cp.HtmlSource, "fetch", return_value=korean()):
            report = collector.run_collection(self.db, urls=URL, dry_run=True)
        self.assertEqual(report["korean_updated"], 1)
        self.assertEqual(self.db.read_bytes(), before)
        target = self.root / "new" / "dry.sqlite"
        with patch.object(cp.HtmlSource, "fetch", return_value=korean()), patch.object(cp, "collect_cards", return_value=[official()]):
            collector.run_collection(target, urls=URL, dry_run=True)
        self.assertFalse(target.parent.exists())
        self.assertFalse((self.root / "backups").exists())

    def test_preserve_and_overwrite_existing_translation(self):
        with patch.object(cp.HtmlSource, "fetch", return_value=korean()):
            collector.run_collection(self.db, urls=URL)
        with patch.object(cp.HtmlSource, "fetch", return_value=korean(effect="새 효과")):
            preserved = collector.run_collection(self.db, urls=URL, overwrite=False)
            self.assertEqual(preserved["korean_updated"], 0)
            self.assertEqual(self.effects(), [("카드를 한 장 뽑는다.",)])
            collector.run_collection(self.db, urls=URL, overwrite=True)
        self.assertEqual(self.effects(), [("새 효과",)])

    def test_cancellation_after_request_preserves_database(self):
        cancel = threading.Event()

        def fetch(url):
            cancel.set()
            return korean()

        with patch.object(cp.HtmlSource, "fetch", side_effect=fetch), self.assertRaises(collector.CollectionCancelled):
            collector.run_collection(self.db, urls=URL, cancel=cancel)
        self.assertEqual(self.effects(), [])
        self.assertFalse((self.root / "backups").exists())

    def test_official_mode_uses_selected_expansion_and_no_korean_sources(self):
        with patch.object(cp, "collect_cards", return_value=[official()]) as fetch:
            report = collector.run_collection(self.db, mode="official", expansion="hBP09", urls="not used")
        self.assertEqual(fetch.call_args.args[1], "hBP09")
        self.assertEqual(report["updated"], 1)
        self.assertEqual(report["korean_cards"], 0)

    def test_storage_failure_rolls_back_added_card_and_keeps_backup(self):
        with closing(sqlite3.connect(self.db)) as conn, conn:
            conn.execute("CREATE TRIGGER reject_ko BEFORE INSERT ON card_texts_ko BEGIN SELECT RAISE(ABORT,'test failure'); END")
        with patch.object(cp.HtmlSource, "fetch", return_value=korean("hBP09-002")), patch.object(cp, "collect_cards", return_value=[official("hBP09-002")]), self.assertRaises(sqlite3.IntegrityError):
            collector.run_collection(self.db, urls=URL)
        self.assertEqual(self.effects(), [])
        with closing(sqlite3.connect(self.db)) as conn:
            self.assertEqual(conn.execute("SELECT card_number FROM prints").fetchall(), [("hBP09-001",)])
        self.assertEqual(len(list((self.root / "backups").glob("*.sqlite"))), 1)


if __name__ == "__main__":
    unittest.main()
