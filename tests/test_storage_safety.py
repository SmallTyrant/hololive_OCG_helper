from contextlib import closing
import json
from pathlib import Path
import sqlite3
import tempfile
import unittest
from unittest.mock import patch

from app import main as app_main
from app.services import db as app_db, decks, pipeline
from app.services.sqlite_store import replace_database
from app.services.schema import init_db
from app.services.verify import inspect_db
from tools import card_pipeline, import_db_from_csv, namuwiki_ko_import as namu


class StorageSafetyTests(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.addCleanup(self.temporary.cleanup)
        self.root = Path(self.temporary.name)

    def database(self, name, value):
        path = self.root / name
        with closing(sqlite3.connect(path)) as conn, conn:
            conn.execute("CREATE TABLE items(value TEXT)")
            conn.execute("INSERT INTO items VALUES(?)", (value,))
        return path

    def value(self, path):
        with closing(sqlite3.connect(path)) as conn:
            return conn.execute("SELECT value FROM items").fetchall()

    def test_db_replace_with_open_wal_reader(self):
        source = self.database("source.sqlite", "new")
        target = self.database("target.sqlite", "old")
        with closing(sqlite3.connect(target)) as reader:
            reader.execute("PRAGMA journal_mode=WAL")
            reader.execute("BEGIN")
            self.assertEqual(reader.execute("SELECT value FROM items").fetchone()[0], "old")
            replace_database(source, target)
            self.assertEqual(reader.execute("SELECT value FROM items").fetchone()[0], "old")
            reader.rollback()
            self.assertEqual(reader.execute("SELECT value FROM items").fetchone()[0], "new")

    def test_busy_db_replacement_times_out_without_losing_data(self):
        source = self.database("source.sqlite", "new")
        target = self.database("target.sqlite", "old")
        with closing(sqlite3.connect(target)) as writer:
            writer.execute("BEGIN EXCLUSIVE")
            with self.assertRaises((TimeoutError, sqlite3.OperationalError)):
                replace_database(source, target, timeout=0.15)
            writer.rollback()
        self.assertEqual(self.value(target), [("old",)])

    def test_missing_source_does_not_change_target(self):
        target = self.database("target.sqlite", "old")
        with self.assertRaises(sqlite3.OperationalError):
            replace_database(self.root / "missing.sqlite", target)
        self.assertEqual(self.value(target), [("old",)])

    def test_empty_csv_does_not_delete_original(self):
        target = self.database("target.sqlite", "old")
        with self.assertRaises(RuntimeError):
            import_db_from_csv.import_db(str(self.root), str(target), None, True, False)
        self.assertEqual(self.value(target), [("old",)])

    def test_invalid_csv_rolls_back_overwrite(self):
        target = self.database("target.sqlite", "old")
        (self.root / "items.csv").write_text("value\nnew,extra\n", encoding="utf-8")
        with self.assertRaises(ValueError):
            import_db_from_csv.import_db(str(self.root), str(target), None, True, False)
        self.assertEqual(self.value(target), [("old",)])

    def test_late_csv_failure_rolls_back_existing_tables(self):
        target = self.database("target.sqlite", "old")
        (self.root / "items.csv").write_text("value\nnew\n", encoding="utf-8")
        (self.root / "z_bad.csv").write_text("id,name\n1\n", encoding="utf-8")
        with self.assertRaises(ValueError):
            import_db_from_csv.import_db(str(self.root), str(target), None, False, True)
        self.assertEqual(self.value(target), [("old",)])

    def test_valid_csv_replaces_data_and_trims_headers(self):
        target = self.database("target.sqlite", "old")
        (self.root / "items.csv").write_text(" value \nnew\n", encoding="utf-8")
        import_db_from_csv.import_db(str(self.root), str(target), None, True, False)
        self.assertEqual(self.value(target), [("new",)])

    def sample_decks(self, title="title"):
        return [{"id": 123, "title": title, "entries": [{"print_id": 1, "qty": 4}]}]

    def test_deck_recovery_when_main_file_missing(self):
        path = self.root / "decks.json"
        decks.save_decks(path, self.sample_decks("first"))
        decks.save_decks(path, self.sample_decks("second"))
        path.unlink()
        self.assertEqual(decks.load_decks(path)[0]["title"], "first")

    def test_invalid_deck_data_does_not_crash_or_overwrite_backup(self):
        path = self.root / "decks.json"
        decks.save_decks(path, self.sample_decks("first"))
        decks.save_decks(path, self.sample_decks("second"))
        path.write_text('{"invalid":true}', encoding="utf-8")
        self.assertEqual(decks.load_decks(path)[0]["title"], "first")
        decks.save_decks(path, self.sample_decks("third"))
        self.assertEqual(len(list(self.root.glob("decks.json.invalid.*"))), 1)
        self.assertEqual(json.loads(path.with_suffix(".json.bak").read_text())[0]["title"], "first")

    def test_invalid_quantity_rejected(self):
        data = self.sample_decks()
        for bad in ("abc", None, True, -1, 1.5, 1000):
            data[0]["entries"][0]["qty"] = bad
            with self.subTest(bad=bad), self.assertRaises(ValueError):
                decks.save_decks(self.root / "decks.json", data)

    def test_atomic_deck_write_failure_keeps_original(self):
        path = self.root / "decks.json"
        decks.save_decks(path, self.sample_decks("first"))
        real_replace = decks.os.replace
        def replace(src, dest):
            if dest == path:
                raise PermissionError("simulated failure")
            return real_replace(src, dest)
        with patch.object(decks.os, "replace", side_effect=replace), self.assertRaises(PermissionError):
            decks.save_decks(path, self.sample_decks("second"))
        self.assertEqual(decks.load_decks(path)[0]["title"], "first")

    def test_unknown_korean_number_cannot_fall_back_to_name(self):
        with closing(sqlite3.connect(":memory:")) as conn:
            row = namu.KoRow("hBP09-999", "same name", "effect", "source")
            with self.assertRaises(ValueError):
                namu.import_rows(conn, [row], include_source=False, overwrite=True,
                    print_map={"HBP09-001": 1}, existing_ko={}, name_map={"samename": 1})

    def test_remote_korean_failure_rolls_back_earlier_page(self):
        target = self.root / "cards.sqlite"
        with closing(sqlite3.connect(target)) as conn:
            conn.row_factory = sqlite3.Row
            card_pipeline.init_db(conn)
            conn.execute("INSERT INTO prints(card_number,updated_at) VALUES('hBP09-001','today')")
            conn.commit()
        rows = [namu.KoRow("hBP09-001", "한국어 이름", "자신의 카드를 한 장 뽑는다.", "source")]
        with patch.object(namu, "fetch_html", side_effect=["ok", namu.requests.ConnectionError("offline")]), patch.object(namu, "parse_tables", return_value=rows):
            with self.assertRaises(RuntimeError):
                namu.import_from_pages(str(target), ["one", "two"], None,
                    timeout=1, overwrite=False, search_card_numbers=False,
                    crawl_linked=False, link_include=None, link_exclude=None)
        with closing(sqlite3.connect(target)) as conn:
            self.assertEqual(conn.execute("SELECT COUNT(*) FROM card_texts_ko").fetchone()[0], 0)

    def test_nonfinite_crawler_options_rejected(self):
        for kwargs in ({"delay": float("inf")}, {"timeout": float("nan")}):
            with self.assertRaises(ValueError):
                card_pipeline.HtmlSource(**kwargs)

    def test_optional_deck_fields_are_safe_for_ui_string_operations(self):
        data = self.sample_decks()
        entry = data[0]["entries"][0]
        entry.update(selected_rarity={"bad": True}, selected_rarity_key=123, color=["red"])
        clean = decks.validate_decks(data)[0]["entries"][0]
        for field in ("selected_rarity", "selected_rarity_key", "color"):
            self.assertIsInstance(clean[field].strip(), str)

    def test_deeply_nested_json_recovers_backup_and_preserves_invalid_source(self):
        path = self.root / "decks.json"
        decks.save_decks(path, self.sample_decks("backup"))
        decks.save_decks(path, self.sample_decks("newer"))
        invalid = "[" * 2000 + "]" * 2000
        path.write_text(invalid, encoding="utf-8")
        self.assertEqual(decks.load_decks(path)[0]["title"], "backup")
        decks.save_decks(path, self.sample_decks("recovered"))
        self.assertEqual(decks.load_decks(path)[0]["title"], "recovered")
        saved_invalid = list(self.root.glob("decks.json.invalid.*"))
        self.assertEqual(len(saved_invalid), 1)
        self.assertEqual(saved_invalid[0].read_text(), invalid)

    def test_startup_rejects_missing_text_tables_and_does_not_change_db(self):
        path = self.root / "invalid.sqlite"
        with closing(sqlite3.connect(path)) as conn, conn:
            conn.execute("CREATE TABLE prints(print_id,card_number,name_ja,image_url,card_type,color,rarity,product,set_code)")
            conn.execute("INSERT INTO prints(print_id) VALUES(1)")
        before = path.read_bytes()
        issues = inspect_db(str(path))
        self.assertTrue(any("card_texts_ja" in issue for issue in issues))
        self.assertEqual(path.read_bytes(), before)

    def test_startup_accepts_complete_schema(self):
        path = self.root / "valid.sqlite"
        with closing(sqlite3.connect(path)) as conn:
            init_db(conn)
        self.assertEqual(inspect_db(str(path)), [])

    def test_startup_path_permission_error_is_reported(self):
        with patch.object(Path, "stat", side_effect=PermissionError("blocked")):
            issues = inspect_db(str(self.root / "blocked.sqlite"))
        self.assertTrue(any("blocked" in issue for issue in issues))

    def test_fetch_latest_release_only_queries_db_release_tag(self):
        seen_urls = []

        class FakeResponse:
            def __enter__(self):
                return self

            def __exit__(self, exc_type, exc, tb):
                return False

            def read(self):
                return b'{"tag_name":"DB","assets":[]}'

        def fake_urlopen(req, timeout=20):
            seen_urls.append(req.full_url)
            return FakeResponse()

        with patch.object(pipeline, "urlopen", side_effect=fake_urlopen):
            payload = pipeline._fetch_latest_release()
        self.assertIsNotNone(payload)
        self.assertEqual(seen_urls, [pipeline.DB_RELEASE_API])

    def test_get_latest_release_db_info_returns_none_without_sqlite_asset(self):
        apk_release = {
            "tag_name": "android-v1.2.22-build184",
            "assets": [{"name": "app-release.apk", "browser_download_url": "https://example.com/app.apk"}],
        }
        with patch.object(pipeline, "_fetch_latest_release", return_value=apk_release):
            self.assertIsNone(pipeline.get_latest_release_db_info())

    def test_illustrations_lookup_is_case_insensitive_and_legacy_tags_ko_safe(self):
        with closing(sqlite3.connect(":memory:")) as conn:
            self.addCleanup(app_db.clear_conn_cache, conn)
            conn.row_factory = sqlite3.Row
            conn.executescript(
                """
                CREATE TABLE prints(print_id INTEGER PRIMARY KEY, card_number TEXT, name_ja TEXT, image_url TEXT);
                CREATE TABLE card_texts_ja(print_id INTEGER PRIMARY KEY, name TEXT, effect_text TEXT);
                CREATE TABLE card_texts_ko(print_id INTEGER PRIMARY KEY, name TEXT, effect_text TEXT);
                CREATE TABLE card_illustrations(card_number TEXT, rarity TEXT, image_url TEXT, is_default INTEGER);
                CREATE TABLE tags(tag TEXT, normalized TEXT);
                CREATE TABLE print_tags(print_id INTEGER, tag TEXT);
                CREATE TABLE tags_ko(tag_id INTEGER, tag TEXT, normalized TEXT);
                INSERT INTO prints VALUES(1, 'hBP09-001', 'Sora', '');
                INSERT INTO card_texts_ja VALUES(1, 'Sora', 'effect');
                INSERT INTO card_texts_ko VALUES(1, '소라', '효과');
                INSERT INTO card_illustrations VALUES('hBP09-001', 'OSR', 'https://example.com/1.png', 1);
                INSERT INTO tags VALUES('#JP', 'jp');
                INSERT INTO print_tags VALUES(1, '#JP');
                INSERT INTO tags_ko VALUES(1, '#일본', '일본');
                """
            )
            options = app_db.list_card_illustrations(conn, "HBP09-001")
            self.assertEqual(len(options), 1)
            self.assertEqual(options[0]["rarity"], "OSR")
            detail = app_db.load_card_detail(conn, 1)
            self.assertIsNotNone(detail)
            self.assertIn("#JP", detail["ko_text"])

    def test_copy_bundled_db_skips_incomplete_database(self):
        fake_root = self.root / "project"
        bad_db = fake_root / "data" / "hololive_ocg.sqlite"
        bad_db.parent.mkdir(parents=True, exist_ok=True)
        with closing(sqlite3.connect(bad_db)) as conn, conn:
            conn.execute("CREATE TABLE prints(print_id INTEGER)")
        dest = self.root / "dest" / "hololive_ocg.sqlite"
        with patch.object(app_main, "get_project_root", return_value=fake_root), patch.object(app_main, "__file__", str(fake_root / "app" / "main.py")):
            app_main._copy_bundled_db(dest)
        self.assertFalse(dest.exists())

    def test_query_exact_matches_korean_tags_and_aliases(self):
        with closing(sqlite3.connect(":memory:")) as conn:
            self.addCleanup(app_db.clear_conn_cache, conn)
            conn.row_factory = sqlite3.Row
            conn.executescript(
                """
                CREATE TABLE prints(print_id INTEGER PRIMARY KEY, card_number TEXT, name_ja TEXT);
                CREATE TABLE card_texts_ko(print_id INTEGER PRIMARY KEY, name TEXT, effect_text TEXT);
                CREATE TABLE card_texts_ja(print_id INTEGER PRIMARY KEY, name TEXT, effect_text TEXT);
                CREATE TABLE tags(tag_id INTEGER PRIMARY KEY, tag TEXT, normalized TEXT);
                CREATE TABLE tags_ko(tag_id INTEGER PRIMARY KEY, tag TEXT, normalized TEXT);
                CREATE TABLE print_tags(print_id INTEGER, tag_id INTEGER);
                INSERT INTO prints VALUES(1, 'hBP01-001', 'ときのそら');
                INSERT INTO prints VALUES(2, 'hBP01-010', '白上フブキ');
                INSERT INTO card_texts_ko VALUES(1, '토키노 소라', '');
                INSERT INTO card_texts_ko VALUES(2, '시라카미 후부키', '');
                INSERT INTO card_texts_ja VALUES(1, 'ときのそら', '');
                INSERT INTO card_texts_ja VALUES(2, '白上フブキ', '');
                INSERT INTO tags VALUES(1, '#0期生', '0期生');
                INSERT INTO tags VALUES(2, '#ケモミミ', 'ケモミミ');
                INSERT INTO tags_ko VALUES(1, '#0기생', '0기생');
                INSERT INTO tags_ko VALUES(2, '#동물귀', '동물귀');
                INSERT INTO print_tags VALUES(1, 1);
                INSERT INTO print_tags VALUES(2, 2);
                """
            )
            self.assertEqual([r["card_number"] for r in app_db.query_exact(conn, "0기생")], ["hBP01-001"])
            self.assertEqual([r["card_number"] for r in app_db.query_exact(conn, "#0기생")], ["hBP01-001"])
            self.assertEqual([r["card_number"] for r in app_db.query_exact(conn, "동물귀")], ["hBP01-010"])
            self.assertEqual([r["card_number"] for r in app_db.query_exact(conn, "인권없음")], ["hBP01-010"])

    def test_query_exact_on_assets_db_finds_korean_tags(self):
        assets_db = Path(__file__).resolve().parents[1] / "app" / "assets" / "hololive_ocg.sqlite"
        if not assets_db.exists():
            self.skipTest("app/assets DB is missing")
        with closing(sqlite3.connect(assets_db.resolve().as_uri() + "?mode=ro", uri=True)) as conn:
            self.addCleanup(app_db.clear_conn_cache, conn)
            conn.row_factory = sqlite3.Row
            for q in ("0기생", "#0기생", "노래", "동물귀", "인권없음"):
                rows = app_db.query_exact(conn, q)
                self.assertTrue(rows, f"Expected exact matches for {q!r}")

    def test_query_exact_matches_yell_and_word_card_names_without_effect_noise(self):
        with closing(sqlite3.connect(":memory:")) as conn:
            self.addCleanup(app_db.clear_conn_cache, conn)
            conn.row_factory = sqlite3.Row
            conn.executescript(
                """
                CREATE TABLE prints(print_id INTEGER PRIMARY KEY, card_number TEXT, name_ja TEXT, card_type TEXT);
                CREATE TABLE card_texts_ko(print_id INTEGER PRIMARY KEY, name TEXT, effect_text TEXT);
                CREATE TABLE card_texts_ja(print_id INTEGER PRIMARY KEY, name TEXT, effect_text TEXT);
                CREATE TABLE tags(tag_id INTEGER PRIMARY KEY, tag TEXT, normalized TEXT);
                CREATE TABLE tags_ko(tag_id INTEGER PRIMARY KEY, tag TEXT, normalized TEXT);
                CREATE TABLE print_tags(print_id INTEGER, tag_id INTEGER);
                INSERT INTO prints VALUES(1, 'hY01-001', '白エール', '옐');
                INSERT INTO prints VALUES(2, 'hY01-002', '白エール', '');
                INSERT INTO prints VALUES(3, 'hBP02-014', '白銀ノエル', '홀로멤');
                INSERT INTO prints VALUES(4, 'hBP01-021', 'ときのそら', '홀로멤');
                INSERT INTO prints VALUES(5, 'hBP06-086', '愛情いっぱい召し上がれ♪', '서포트 / 이벤트');
                INSERT INTO prints VALUES(6, 'hBP01-099', 'サポーター', '서포트 / 이벤트');
                INSERT INTO card_texts_ko VALUES(1, '백 옐', '');
                INSERT INTO card_texts_ko VALUES(2, '백 엘', '');
                INSERT INTO card_texts_ko VALUES(3, '시로가네 노엘', '자신의 옐 덱에서 옐을 1장 보낸다.');
                INSERT INTO card_texts_ko VALUES(4, '토키노 소라', '시로가네 노엘이 스테이지에 있으면 드로우.');
                INSERT INTO card_texts_ko VALUES(5, '애정 가득 드셔주세요♪ ♪', '');
                INSERT INTO card_texts_ko VALUES(6, '응원 카드', '토키노 소라와 엘을 서포트한다.');
                """
            )
            self.assertEqual([r["card_number"] for r in app_db.query_exact(conn, "엘")], ["hY01-001", "hY01-002"])
            self.assertEqual([r["card_number"] for r in app_db.query_exact(conn, "옐")], ["hY01-001", "hY01-002"])
            self.assertEqual([r["card_number"] for r in app_db.query_exact(conn, "백 엘")], ["hY01-001", "hY01-002"])
            self.assertEqual([r["card_number"] for r in app_db.query_exact(conn, "백옐")], ["hY01-001", "hY01-002"])
            self.assertEqual([r["card_number"] for r in app_db.query_exact(conn, "노엘")], ["hBP02-014"])
            self.assertEqual([r["card_number"] for r in app_db.query_exact(conn, "소라")], ["hBP01-021"])
            self.assertEqual([r["card_number"] for r in app_db.query_exact(conn, "토키노 소라")], ["hBP01-021"])
            self.assertEqual([r["card_number"] for r in app_db.query_exact(conn, "애정 가득 드셔주세요")], ["hBP06-086"])

    def test_query_exact_on_assets_db_finds_yell_and_card_names(self):
        assets_db = Path(__file__).resolve().parents[1] / "app" / "assets" / "hololive_ocg.sqlite"
        if not assets_db.exists():
            self.skipTest("app/assets DB is missing")
        with closing(sqlite3.connect(assets_db.resolve().as_uri() + "?mode=ro", uri=True)) as conn:
            self.addCleanup(app_db.clear_conn_cache, conn)
            conn.row_factory = sqlite3.Row
            yell_rows = app_db.query_exact(conn, "엘")
            self.assertTrue(yell_rows)
            self.assertTrue(all(r["card_number"].upper().startswith("HY0") for r in yell_rows))
            for q in ("옐", "소라", "토키노 소라", "노엘", "시로가네 노엘", "스이세이", "컴퓨터"):
                rows = app_db.query_exact(conn, q)
                self.assertTrue(rows, f"Expected exact matches for {q!r}")

    def test_download_image_rejects_non_image_or_empty_payload(self):
        from app.services import images as app_images

        dest = self.root / "bad.png"

        class FakeXmlResponse:
            headers = {"Content-Type": "application/xml"}

            def __enter__(self):
                return self

            def __exit__(self, exc_type, exc, tb):
                return False

            def read(self, _size=-1):
                return b"<Error><Code>AccessDenied</Code></Error>"

        with patch.object(app_images, "urlopen", return_value=FakeXmlResponse()):
            with self.assertRaises(ValueError):
                app_images.download_image("https://example.com/bad.png", dest)
        self.assertFalse(dest.exists())

    def test_assets_db_yell_cards_all_have_effect_texts(self):
        assets_db = Path(__file__).resolve().parents[1] / "app" / "assets" / "hololive_ocg.sqlite"
        if not assets_db.exists():
            self.skipTest("app/assets DB is missing")
        with closing(sqlite3.connect(assets_db.resolve().as_uri() + "?mode=ro", uri=True)) as conn:
            missing = conn.execute(
                """
                SELECT p.card_number
                FROM prints p
                LEFT JOIN card_texts_ko k ON k.print_id = p.print_id
                LEFT JOIN card_texts_ja j ON j.print_id = p.print_id
                WHERE p.card_number LIKE 'hY%' AND p.card_number NOT LIKE 'hYS%'
                  AND (COALESCE(TRIM(k.effect_text), '') = '' OR COALESCE(TRIM(j.effect_text), '') = '')
                """
            ).fetchall()
            self.assertEqual(missing, [])

    def test_bullet_square_always_breaks_onto_separate_lines_in_db_and_ui(self):
        from app.ui import prettify_ja_detail_text, prettify_ko_detail_text

        yell_two_line = (
            "■홀로멤이 스테이지에서 벗어날 때, 그 홀로멤의 엘을 모두 아카이브한다.\n"
            "■홀로멤이 배턴 터치할 때, 그 홀로멤의 엘을 지정된 장수만큼 아카이브한다."
        )
        ko_lines = [ln for ln in prettify_ko_detail_text(yell_two_line).splitlines() if ln.strip()]
        self.assertEqual(len(ko_lines), 2)
        self.assertTrue(all(ln.startswith("■") for ln in ko_lines))

        ja_one_line = "■ホロメンがステージから離れる時、すべてをアーカイブする。 ■ホロメンがバトンタッチする時、アーカイブする。"
        ja_lines = [ln for ln in prettify_ja_detail_text(ja_one_line).splitlines() if ln.strip()]
        self.assertEqual(len(ja_lines), 2)
        self.assertTrue(all(ln.startswith("■") for ln in ja_lines))

        assets_db = Path(__file__).resolve().parents[1] / "app" / "assets" / "hololive_ocg.sqlite"
        if assets_db.exists():
            with closing(sqlite3.connect(assets_db.resolve().as_uri() + "?mode=ro", uri=True)) as conn:
                for tbl in ("card_texts_ko", "card_texts_ja"):
                    for (eff,) in conn.execute(f"SELECT COALESCE(effect_text, '') FROM {tbl} WHERE effect_text LIKE '%■%'"):
                        for ln in eff.splitlines():
                            if "■" in ln:
                                self.assertEqual(ln.count("■"), 1)
                                self.assertTrue(ln.lstrip().startswith("■"))

    def test_gitignore_does_not_globally_ignore_source_extensions(self):
        gitignore = (Path(__file__).resolve().parents[1] / ".gitignore").read_text(encoding="utf-8")
        lines = {ln.strip() for ln in gitignore.splitlines() if ln.strip() and not ln.strip().startswith("#")}
        for dangerous_global in ("*.py", "*.json", "*.md", "*.sh", "*.png"):
            self.assertNotIn(dangerous_global, lines)
        for required_ignore in ("app/build/", "mobile/android/native-app/app/build/", ".artifacts/", "*.jks", "keystore.properties"):
            self.assertIn(required_ignore, lines)

    def test_git_ship_blocks_forbidden_secret_and_build_paths(self):
        git_ship_file = Path(__file__).resolve().parents[1] / "scripts" / "git_ship.py"
        if not git_ship_file.exists():
            self.skipTest("scripts/git_ship.py is local-only")
        from scripts.git_ship import find_forbidden_paths

        entries = [
            (" M", "app/ui.py"),
            ("??", "mobile/android/native-app/hocg-release.jks"),
            ("??", "mobile/android/native-app/keystore.properties"),
            (" M", "app/build/flutter/pubspec.lock"),
            ("??", "backups/tmp.sqlite"),
            ("??", "data/hololive_ocg.sqlite"),
            ("D ", "app/build/.hash/icons"),
        ]
        blocked = find_forbidden_paths(entries)
        self.assertEqual(len(blocked), 5)

    def test_import_ko_tags_preserves_original_db_on_duplicate_failure(self):
        from tools.import_ko_tags import import_csv

        with tempfile.TemporaryDirectory() as tmp:
            db_path = Path(tmp) / "cards.sqlite"
            csv_path = Path(tmp) / "tags.csv"
            with closing(sqlite3.connect(db_path)) as conn:
                conn.execute(
                    "CREATE TABLE tags_ko(tag_id INTEGER PRIMARY KEY AUTOINCREMENT, tag TEXT NOT NULL UNIQUE, normalized TEXT NOT NULL)"
                )
                conn.execute("INSERT INTO tags_ko(tag_id, tag, normalized) VALUES (1, '기존태그', '기존태그')")
                conn.commit()

            # tag_id=2 tries to insert duplicate UNIQUE tag '기존태그' after tag_id=10 succeeds -> whole import must roll back
            csv_path.write_text("tag_id,ko_tag\n10,신규태그\n2,기존태그\n", encoding="utf-8")
            with self.assertRaises(sqlite3.IntegrityError):
                import_csv(str(db_path), str(csv_path))

            with closing(sqlite3.connect(db_path)) as conn:
                rows = conn.execute("SELECT tag_id, tag FROM tags_ko ORDER BY tag_id").fetchall()
            self.assertEqual(rows, [(1, "기존태그")])


if __name__ == "__main__":
    unittest.main()
