"""Build real Flet controls without opening a window or making network requests."""
from contextlib import contextmanager
from pathlib import Path
import sqlite3
import tempfile
from types import SimpleNamespace
import unittest
from unittest.mock import patch

try:
    from app import ui
except ModuleNotFoundError as error:
    if error.name != "flet":
        raise
    ui = None


class PageHarness:
    def __init__(self, width, height, platform):
        self.width, self.height, self.platform = width, height, platform
        self.window = SimpleNamespace(width=width, height=height)
        self.overlay, self.controls, self.tasks = [], [], []
        self.client_user_agent = ""

    def update(self):
        pass

    def add(self, *controls):
        self.controls.extend(controls)

    def run_task(self, callback, *args, **kwargs):
        self.tasks.append((callback, args))


def walk(controls):
    for control in controls:
        yield control
        child = getattr(control, "content", None)
        if child is not None and not isinstance(child, str):
            yield from walk([child])
        yield from walk(getattr(control, "controls", []))


@unittest.skipIf(ui is None, "Flet is not installed")
class AppRuntimeTests(unittest.TestCase):
    @contextmanager
    def app_page(self, width, platform, incomplete_db=False, seed_sample_card=False):
        connect = sqlite3.connect
        connections = []

        def tracked_connect(*args, **kwargs):
            conn = connect(*args, **kwargs)
            connections.append(conn)
            return conn

        with tempfile.TemporaryDirectory() as folder:
            page = PageHarness(width, 820, platform)
            path = Path(folder) / "cards.sqlite"
            if incomplete_db:
                seed = connect(path)
                try:
                    seed.execute("CREATE TABLE prints(print_id,card_number,name_ja,image_url)")
                    seed.execute("INSERT INTO prints VALUES(1,'hBP09-001','name','')")
                    seed.commit()
                finally:
                    seed.close()
            elif seed_sample_card:
                from app.services.schema import init_db

                seed = connect(path)
                try:
                    init_db(seed)
                    seed.execute(
                        "INSERT INTO prints(print_id, card_number, name_ja, image_url, card_type, updated_at) "
                        "VALUES (101, 'hBP01-001', '天音かなた', '', '推しホロメン', '2026-01-01T00:00:00Z')"
                    )
                    seed.execute(
                        "INSERT INTO card_texts_ko(print_id, name, effect_text, updated_at) "
                        "VALUES (101, '아마네 카나타', '오시 스킬', '2026-01-01T00:00:00Z')"
                    )
                    seed.commit()
                finally:
                    seed.close()
            try:
                with patch.object(ui, "get_default_data_root", return_value=Path(folder)), patch.object(ui, "get_project_root", return_value=Path(folder)), patch.object(ui.ft, "app", side_effect=lambda target: target(page)), patch.object(ui.ft.Control, "page", new=property(lambda _: page)), patch.object(ui.ft.Control, "update"), patch.object(sqlite3, "connect", side_effect=tracked_connect):
                    ui.launch_app(str(path))
                    yield page
            finally:
                for connection in connections:
                    connection.close()

    def assert_screen(self, page):
        self.assertTrue(page.controls, "No root controls were built")
        texts = [str(getattr(control, "value", "")) for control in walk(page.controls)]
        self.assertFalse(any("화면 구성 실패:" in text for text in texts), texts)

    def test_wide_layout_and_deck_tabs_build_with_installed_flet(self):
        with self.app_page(1280, "windows") as page:
            self.assert_screen(page)
            for label in ("덱빌더", "덱목록", "카드검색"):
                button = next(control for control in walk(page.controls) if isinstance(control, ui.ft.TextButton) and control.content == label)
                button.on_click(SimpleNamespace(control=button))
                self.assert_screen(page)

    def test_mobile_and_tablet_layouts_have_root_controls(self):
        for width, platform in ((390, "android"), (800, "ios"), (1280, "android")):
            with self.subTest(width=width, platform=platform), self.app_page(width, platform) as page:
                self.assert_screen(page)

    def test_mobile_layout_has_liquid_glass_bottom_tabs_and_ocr_button(self):
        with self.app_page(390, "ios") as page:
            self.assert_screen(page)
            texts = {str(getattr(control, "value", "")) for control in walk(page.controls)}
            for tab_label in ("카드 검색", "덱 빌딩", "메뉴"):
                self.assertIn(tab_label, texts)
            search_fields = [c for c in walk(page.controls) if isinstance(c, ui.ft.TextField) and "카드번호" in str(c.label)]
            self.assertTrue(search_fields)
            self.assertIsNotNone(search_fields[0].suffix)
            self.assertEqual(getattr(search_fields[0].suffix, "tooltip", ""), "카드 OCR 스캔")

    def test_mobile_search_shows_list_only_until_card_is_picked(self):
        with self.app_page(390, "ios", seed_sample_card=True) as page:
            search_field = next(c for c in walk(page.controls) if isinstance(c, ui.ft.TextField) and "카드번호" in str(c.label))
            search_field.value = "hBP01-001"
            search_field.on_change(SimpleNamespace(control=search_field))
            texts_after_search = [str(getattr(control, "value", "")) for control in walk(page.controls)]
            self.assertTrue(any("검색 목록 (1건)" in t for t in texts_after_search), texts_after_search)
            self.assertFalse(any(t == "효과" for t in texts_after_search), texts_after_search)

            # Tap the search result row -> card detail ('효과') now appears
            card_row = next(
                c
                for c in walk(page.controls)
                if isinstance(c, ui.ft.Container)
                and c.on_click is not None
                and any("아마네 카나타" in str(getattr(child, "value", "")) for child in walk([c]))
            )
            card_row.on_click(SimpleNamespace(control=card_row))
            texts_after_pick = [str(getattr(control, "value", "")) for control in walk(page.controls)]
            self.assertTrue(any(t == "효과" for t in texts_after_pick), texts_after_pick)

    def test_incomplete_database_shows_recovery_message_instead_of_blank_screen(self):
        with self.app_page(1280, "windows", incomplete_db=True) as page:
            self.assert_screen(page)
            texts = [getattr(control, "value", "") for control in walk(page.overlay)]
            self.assertIn(ui.DB_MISSING_TOAST, texts)


if __name__ == "__main__":
    unittest.main()
