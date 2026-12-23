"""Exercise actual Tk widgets and worker events with fixture HTML and a temporary DB.

Requires a desktop session. Does not access the network or the project card DB.
"""
from contextlib import closing
from pathlib import Path
import sqlite3
import sys
import tempfile
import time
import tkinter as tk
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from app.services.schema import init_db
from tools import card_pipeline as cp
from tools.card_collector_gui import CollectorWindow


def main():
    root = tk.Tk()
    root.withdraw()
    callback_errors = []
    root.report_callback_exception = lambda *args: callback_errors.append(args)
    try:
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder) / "cards.sqlite"
            with closing(sqlite3.connect(path)) as conn:
                init_db(conn)
                conn.execute("INSERT INTO prints(card_number,updated_at) VALUES('hBP09-001','test')")
                conn.commit()
            window = CollectorWindow(root, str(path))
            window.urls.insert("1.0", "https://namu.wiki/w/test")
            html = ("<table><tr><th>카드번호</th><th>카드명</th><th>효과</th></tr>"
                    "<tr><td>hBP09-001</td><td>테스트</td><td>카드를 한 장 뽑는다.</td></tr></table>").encode()

            def wait_done():
                deadline = time.monotonic() + 10
                while window.running and time.monotonic() < deadline:
                    root.update()
                    time.sleep(0.01)
                assert not window.running, "GUI worker did not finish"
                assert not callback_errors, callback_errors
                assert str(window.update["state"]) == "normal"
                assert window.tabs.index("current") == 0

            with patch.object(cp.HtmlSource, "fetch", return_value=html):
                window.preview.invoke()
                wait_done()
                assert "검사 완료" in window.status.get(), window.status.get()
                with closing(sqlite3.connect(path)) as conn:
                    assert conn.execute("SELECT COUNT(*) FROM card_texts_ko").fetchone()[0] == 0
                window.update.invoke()
                wait_done()
                assert "업데이트 완료" in window.status.get(), window.status.get()
                with closing(sqlite3.connect(path)) as conn:
                    assert conn.execute("SELECT COUNT(*) FROM card_texts_ko").fetchone()[0] == 1
                assert len(list((path.parent / "backups").glob("*.sqlite"))) == 1

            with patch.object(cp.HtmlSource, "fetch", side_effect=ValueError("Simulated fetch failure")):
                window.update.invoke()
                wait_done()
                assert "실패" in window.status.get(), window.status.get()

            def cancelled_fetch(url):
                window.cancel.set()
                return html

            with patch.object(cp.HtmlSource, "fetch", side_effect=cancelled_fetch):
                window.update.invoke()
                wait_done()
                assert "중단" in window.status.get(), window.status.get()
            window.tabs.select(1)
            root.update()
            assert window.tabs.index("current") == 1
            with patch.object(Path, "expanduser", side_effect=RuntimeError("Invalid home path")):
                window.update.invoke()
                assert not window.running
                assert "Invalid home path" in window.status.get()
                window.browse_db()
                assert "파일 선택 실패" in window.status.get()
            with patch("tools.card_collector_gui.threading.Thread.start", side_effect=RuntimeError("No worker available")):
                window.update.invoke()
                assert not window.running
                assert str(window.update["state"]) == "normal"
                assert "시작하지 못했습니다" in window.status.get()
            assert not callback_errors, callback_errors
            print("GUI smoke passed: preview, update, backup, failure, cancellation, tabs, invalid paths, worker startup failure")
    finally:
        root.destroy()


if __name__ == "__main__":
    main()
