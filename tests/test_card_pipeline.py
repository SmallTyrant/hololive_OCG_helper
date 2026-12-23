import copy
from contextlib import closing
import hashlib
import io
import os
from pathlib import Path
import sqlite3
import tempfile
from concurrent.futures import ThreadPoolExecutor
import threading
import unittest
from unittest.mock import patch

from app.services import db, images, pipeline
from app.services.schema import init_db
from tools import card_pipeline as cp
from tools.namuwiki_ko_import import KoRow


def card_html(number="hBP09-001", detail_id=1, rarity="OSR", ability=True):
    effect = '<div class="arts">アーツ<img src="/texticon/white.png" alt="白">Test ability 20</img></div>' if ability else ''
    return f'''<a href="/cardlist/?id={detail_id}">
    <div class="img"><img src="/wp-content/images/cardlist/hBP09/{number}_{rarity}_02.png"></div>
    <p class="number">{number}</p><p class="name">Test name</p><dl>
    <dt>カードタイプ</dt><dd>推しホロメン</dd>
    <dt>レアリティ</dt><dd>{rarity}</dd><dt>収録商品</dt><dd>Test pack</dd>
    <dt>色</dt><dd><img src="/texticon/white.png" alt="白"></dd>
    <dt>タグ</dt><dd>#JP #0期生 #My tag</dd>
    <dt>LIFE</dt><dd>5</dd></dl>{effect}</a>'''.encode()


def page(total=1, **kwargs):
    return f'<div class="cardlist-Result_Target_Num"><span class="num">{total}</span></div>'.encode() + card_html(**kwargs)


def records():
    return cp.parse_cards(card_html())


class ParserTests(unittest.TestCase):
    def test_icons_and_unclosed_image_content_survive(self):
        row = records()[0]
        self.assertEqual(row["color"], "白")
        self.assertIn("[白]", row["raw_text"])
        self.assertIn("Test ability 20", row["raw_text"])
        self.assertIn("LIFE\n5", row["raw_text"])
        self.assertEqual(row["tags"], ["#JP", "#0期生", "#My tag"])

    def test_changed_markup_is_rejected(self):
        with self.assertRaises(cp.ImportFailure):
            cp.parse_cards(card_html().replace(b'class="name"', b'class="unknown"'))

    def test_missing_ability_is_rejected(self):
        with self.assertRaises(cp.ImportFailure):
            cp.parse_cards(card_html(ability=False))

    def test_effectless_cheer_is_accepted(self):
        html = card_html(ability=False).decode().replace("推しホロメン", "エール")
        self.assertEqual(len(cp.parse_cards(html.encode())), 1)

    def test_ajax_pagination(self):
        with closing(cp.HtmlSource()) as source, patch.object(source, "fetch", side_effect=[page(2), card_html(detail_id=2, rarity="OUR")]) as fetch:
            rows = cp.collect_cards(source, "hBP09")
            self.assertEqual(len(rows), 2)
            self.assertIn("cardsearch_ex?expansion=hBP09&view=text&page=2", fetch.call_args.args[0])

    def test_repeated_and_empty_pages_fail(self):
        for second in (card_html(), b"<html>blocked</html>"):
            with self.subTest(second=second[:20]), closing(cp.HtmlSource()) as source:
                with patch.object(source, "fetch", side_effect=[page(2), second]), self.assertRaises(cp.ImportFailure):
                    cp.collect_cards(source)

    def test_missing_count_and_page_limit_fail(self):
        for first, limit in ((card_html(), 3), (page(2), 1)):
            with closing(cp.HtmlSource()) as source, patch.object(source, "fetch", return_value=first):
                with self.assertRaises(cp.ImportFailure):
                    cp.collect_cards(source, max_pages=limit)

    def test_offline_cache_miss_does_not_fetch(self):
        with tempfile.TemporaryDirectory() as tmp, closing(cp.HtmlSource(tmp, offline=True)) as source:
            with patch.object(source.session, "get") as get, self.assertRaises(cp.ImportFailure):
                source.fetch("https://example.invalid")
            get.assert_not_called()


class DatabaseTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.path = Path(self.temp.name) / "cards.sqlite"

    def test_reimport_preserves_ids_and_korean(self):
        cp.import_cards(self.path, records())
        with closing(sqlite3.connect(self.path)) as conn:
            pid = conn.execute("SELECT print_id FROM prints").fetchone()[0]
            conn.execute("INSERT INTO card_texts_ko(print_id,name,effect_text,updated_at) VALUES(?,?,?,?)", (pid,"한글 이름","수동 번역","today"))
            conn.commit()
        cp.import_cards(self.path, records())
        with closing(sqlite3.connect(self.path)) as conn:
            self.assertEqual(conn.execute("SELECT print_id FROM prints").fetchone()[0], pid)
            self.assertEqual(conn.execute("SELECT effect_text FROM card_texts_ko").fetchone()[0], "수동 번역")
            self.assertEqual(conn.execute("SELECT count(*) FROM prints").fetchone()[0], 1)

    def test_variant_selection_is_order_independent(self):
        rows = records() + cp.parse_cards(card_html(detail_id=2, rarity="OUR"))
        snapshots = []
        for index, batch in enumerate((rows, list(reversed(rows)))):
            target = self.path.with_name(f"cards{index}.sqlite")
            cp.import_cards(target, batch)
            with closing(sqlite3.connect(target)) as conn:
                snapshots.append(conn.execute("SELECT card_number,rarity,detail_id FROM prints").fetchall())
                self.assertEqual(conn.execute("SELECT count(*) FROM card_illustrations").fetchone()[0], 2)
        self.assertEqual(*snapshots)

    def test_reprint_does_not_change_set_or_primary_artwork(self):
        cp.import_cards(self.path, records())
        later = copy.deepcopy(records())
        later[0].update(detail_id=100, product="Reprint pack", image_url="https://example.com/reprint.png")
        cp.import_cards(self.path, later)
        with closing(sqlite3.connect(self.path)) as conn:
            row = conn.execute("SELECT set_code,detail_id,product FROM prints").fetchone()
            self.assertEqual(row, ("hBP09", 1, "Test pack | Reprint pack"))
            self.assertEqual(conn.execute("SELECT manage_id_jp FROM card_illustrations WHERE is_default=1").fetchone()[0], 1)

    def test_transaction_rolls_back_all_card_writes(self):
        cp.import_cards(self.path, records())
        with closing(sqlite3.connect(self.path)) as conn:
            conn.execute("CREATE TRIGGER reject_new BEFORE INSERT ON prints WHEN NEW.card_number='hBP09-002' BEGIN SELECT RAISE(ABORT,'test failure'); END")
            conn.commit()
        rows = records() + cp.parse_cards(card_html(number="hBP09-002", detail_id=2))
        rows[0]["name"] = "Should roll back"
        with self.assertRaises(sqlite3.IntegrityError):
            cp.import_cards(self.path, rows)
        with closing(sqlite3.connect(self.path)) as conn:
            self.assertEqual(conn.execute("SELECT name_ja FROM prints").fetchall(), [("Test name",)])

    def test_dry_run_does_not_create_or_change_target(self):
        cp.import_cards(self.path, records(), dry_run=True)
        self.assertFalse(self.path.exists())
        cp.import_cards(self.path, records())
        before = self.path.read_bytes()
        changed = records()
        changed[0]["name"] = "new"
        cp.import_cards(self.path, changed, dry_run=True)
        self.assertEqual(self.path.read_bytes(), before)

    def test_korean_source_import_and_unknown_number_rollback(self):
        row = KoRow(card_number="hBP09-001", name="한국어 이름", effect="자신의 카드를 한 장 뽑는다.", source_url="file:///source.html")
        report = cp.import_cards(self.path, records(), korean_rows=[row])
        self.assertEqual(report["korean_updated"], 1)
        row.card_number = "hBP09-999"
        with self.assertRaises(cp.ImportFailure):
            cp.import_cards(self.path, cp.parse_cards(card_html(number="hBP09-002", detail_id=2)), korean_rows=[row])
        with closing(sqlite3.connect(self.path)) as conn:
            self.assertEqual(conn.execute("SELECT count(*) FROM prints").fetchone()[0], 1)

    def test_deck_search_handles_query_and_literal_wildcards(self):
        cp.import_cards(self.path, records())
        with closing(db.open_db(str(self.path))) as conn:
            self.assertEqual(len(db.list_cards_for_deck(conn, query="Test")), 1)
            self.assertEqual(db.list_cards_for_deck(conn, query="%"), [])
            self.assertEqual(db.list_cards_for_deck(conn, query="missing"), [])

    def test_schema_initialization_does_not_import_crawler(self):
        with patch.dict("sys.modules", {"tools.hocg_tool2": None}):
            self.assertTrue(db.ensure_db(str(self.path)))
        conn = db.open_db(str(self.path))
        db._cols(conn, "prints")
        key = id(conn)
        conn.close()
        self.assertNotIn(key, db._COL_CACHE)

    def test_invalid_download_schema_rejected(self):
        with closing(sqlite3.connect(self.path)) as conn:
            conn.execute("CREATE TABLE prints(id INTEGER)")
            conn.commit()
        with self.assertRaises(RuntimeError):
            pipeline._validate_sqlite(self.path)

    def test_valid_download_schema_accepted(self):
        cp.import_cards(self.path, records())
        pipeline._validate_sqlite(self.path)

    def test_fallback_accepts_existing_utf8_env(self):
        root = Path(__file__).resolve().parents[1]
        located = (root, root / "tools/card_pipeline.py", root / "tools/namuwiki_ko_import.py")
        with patch.dict(os.environ, {"PYTHONUTF8": "1", "PYTHONIOENCODING": "utf-8"}), patch.object(pipeline, "_download_latest_release_db", side_effect=OSError("offline")), patch.object(pipeline, "_find_project_root_with_tools", return_value=located), patch.object(pipeline, "_run_tool", return_value=iter([])) as run:
            list(pipeline.run_update_and_refine(str(self.path)))
            self.assertEqual(run.call_count, 1)
            self.assertIn("card_pipeline.py", run.call_args.args[0][1])

    def test_long_image_variant_has_bounded_filename(self):
        result = images.local_image_path(Path(self.temp.name), "hBP09-001", "https://example.com/" + "a" * 1000)
        self.assertLess(len(result.name), 60)

    def test_parallel_image_downloads_use_separate_tempfiles(self):
        dest = Path(self.temp.name) / "image.png"
        barrier = threading.Barrier(2)
        def response(*args, **kwargs):
            barrier.wait(timeout=5)
            return io.BytesIO(b"image bytes")
        with patch.object(images, "urlopen", side_effect=response), ThreadPoolExecutor(max_workers=2) as pool:
            futures = [pool.submit(images.download_image, "https://example.com/image.png", dest) for _ in range(2)]
            for future in futures:
                future.result()
        self.assertEqual(dest.read_bytes(), b"image bytes")
        self.assertEqual(list(dest.parent.glob("*.tmp")), [])

    def test_hash_mismatch_preserves_download_target(self):
        cp.import_cards(self.path, records())
        before = self.path.read_bytes()
        payload = {"tag_name": "DB", "assets": [{"name": "hololive_ocg.sqlite", "browser_download_url": "https://example.com/cards.sqlite", "digest": "sha256:" + "0" * 64}]}
        with patch.object(pipeline, "_fetch_latest_release", return_value=payload), patch.object(pipeline, "urlopen", return_value=io.BytesIO(before)):
            with self.assertRaisesRegex(RuntimeError, "SHA-256 mismatch"):
                pipeline._download_latest_release_db(str(self.path))
        self.assertEqual(self.path.read_bytes(), before)
        self.assertFalse(self.path.with_suffix(".sqlite.download").exists())

    def test_schema_changes_roll_back_with_card_failure(self):
        with patch.object(cp, "store_cards", side_effect=cp.ImportFailure("source failure")):
            with self.assertRaises(cp.ImportFailure):
                cp.import_cards(self.path, records())
        with closing(sqlite3.connect(self.path)) as conn:
            self.assertEqual(conn.execute("SELECT name FROM sqlite_master").fetchall(), [])

    def test_korean_html_import(self):
        source = Path(self.temp.name) / "ko.html"
        source.write_text('''<table><tr><th>카드번호</th><th>카드명</th><th>효과</th></tr>
        <tr><td>hBP09-001</td><td>한국어 이름</td><td>자신의 카드를 한 장 뽑는다.</td></tr></table>''', encoding="utf-8")
        rows = cp.read_korean([source])
        self.assertEqual(len(rows), 1)
        report = cp.import_cards(self.path, records(), korean_rows=rows)
        self.assertEqual(report["korean_updated"], 1)

    def test_korean_empty_columns_keep_effect_alignment(self):
        source = Path(self.temp.name) / "ko.html"
        source.write_text('''<table><tr><th>카드번호</th><th>카드명</th><th>메모</th><th>효과</th></tr>
        <tr><td>hBP09-001</td><td>한국어 이름</td><td></td><td>자신의 카드를 한 장 뽑는다.</td></tr></table>''', encoding="utf-8")
        self.assertEqual(cp.read_korean([source])[0].effect, "자신의 카드를 한 장 뽑는다.")

    def test_korean_vertical_table_remains_supported(self):
        source = Path(self.temp.name) / "ko.html"
        source.write_text('''<table><tr><td>한국어 이름</td></tr>
        <tr><td>홀로멤</td></tr><tr><td>아츠</td><td>자신의 카드를 한 장 뽑는다.</td></tr>
        <tr><td>카드 넘버</td><td>hBP09-001</td></tr></table>''', encoding="utf-8")
        rows = cp.read_korean([source])
        self.assertEqual(len(rows), 1)
        self.assertIn("자신의 카드를 한 장 뽑는다.", rows[0].effect)


if __name__ == "__main__":
    unittest.main()
