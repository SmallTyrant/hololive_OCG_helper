"""Desktop card collector: python tools/card_collector_gui.py [--db PATH]."""
from __future__ import annotations

import argparse
from datetime import datetime
from pathlib import Path
import queue
import sys
import threading
import tkinter as tk
from tkinter import filedialog, ttk
from tkinter.scrolledtext import ScrolledText

ROOT = Path(__file__).resolve().parents[1]
if str(ROOT) not in sys.path:
    sys.path.insert(0, str(ROOT))

from tools.card_collector import CollectionCancelled, normalize_namu_urls, run_collection


class CollectorWindow:
    def __init__(self, root: tk.Tk, db_path: str):
        self.root = root
        self.events = queue.Queue()
        self.cancel = threading.Event()
        self.running = False
        self.saving = False
        self.db = tk.StringVar(value=db_path)
        self.overwrite = tk.BooleanVar(value=True)
        self.add_missing = tk.BooleanVar(value=True)
        self.expansion = tk.StringVar(value="all")
        self.status = tk.StringVar(value="나무위키 주소를 입력한 뒤 업데이트를 눌러 주세요.")
        self.inputs = []
        root.title("hOCG 카드 수집 · DB 업데이트")
        root.geometry("940x790")
        root.minsize(760, 680)
        root.protocol("WM_DELETE_WINDOW", self.close)
        style = ttk.Style(root)
        if "clam" in style.theme_names():
            style.theme_use("clam")
        style.configure("TButton", padding=(10, 6))
        style.configure("Title.TLabel", font=("맑은 고딕", 18, "bold"))
        style.configure("Update.TButton", font=("맑은 고딕", 11, "bold"))
        body = ttk.Frame(root, padding=20)
        body.pack(fill="both", expand=True)
        ttk.Label(body, text="카드 데이터 업데이트", style="Title.TLabel").pack(anchor="w")
        ttk.Label(body, text="나무위키에서 한국어 정보를 가져오고, 공식 카드 정보와 연결합니다.").pack(anchor="w", pady=(6, 16))

        db_box = ttk.LabelFrame(body, text="저장할 DB", padding=10)
        db_box.pack(fill="x")
        entry = ttk.Entry(db_box, textvariable=self.db)
        entry.pack(side="left", fill="x", expand=True)
        browse = ttk.Button(db_box, text="파일 선택…", command=self.browse_db)
        browse.pack(side="left", padx=(8, 0))
        self.inputs.extend([entry, browse])
        ttk.Label(body, text="선택한 파일만 갱신합니다. 기존 DB는 같은 폴더의 backups에 자동 백업됩니다.").pack(anchor="w", pady=(6, 12))

        self.tabs = ttk.Notebook(body)
        self.tabs.pack(fill="x")
        namu = ttk.Frame(self.tabs, padding=12)
        official = ttk.Frame(self.tabs, padding=12)
        self.tabs.add(namu, text="나무위키 주소로 업데이트")
        self.tabs.add(official, text="공식 카드 수집")
        ttk.Label(namu, text="카드 표가 있는 문서 주소 · 여러 주소는 한 줄에 하나씩 입력").pack(anchor="w")
        self.urls = ScrolledText(namu, height=6, wrap="word", font=("맑은 고딕", 10), undo=True)
        self.urls.pack(fill="x", pady=8)
        ttk.Label(namu, text="주소 형식: https://namu.wiki/w/문서명   ·   입력한 문서만 읽으며 하위 링크는 따라가지 않습니다.").pack(anchor="w")
        for text, variable in (
            ("기존 한국어 이름·효과를 수집한 내용으로 업데이트", self.overwrite),
            ("DB에 없는 카드는 공식 전체 목록에서 찾아 추가 (시간이 더 걸릴 수 있음)", self.add_missing),
        ):
            checkbox = ttk.Checkbutton(namu, text=text, variable=variable)
            checkbox.pack(anchor="w", pady=(7, 0))
            self.inputs.append(checkbox)

        ttk.Label(official, text="공식 일본어 정보로 새 DB를 만들거나 기존 카드를 갱신합니다.").pack(anchor="w", pady=(0, 12))
        ttk.Label(official, text="팩 코드 (전체: all / 예: hBP09, hSD01)").pack(anchor="w")
        expansion = ttk.Entry(official, textvariable=self.expansion, width=25)
        expansion.pack(anchor="w", pady=8)
        self.inputs.append(expansion)
        ttk.Label(official, text="기존 카드 ID와 한국어 번역은 보존합니다. 나무위키 주소는 이 탭에서 사용하지 않습니다.").pack(anchor="w", pady=10)

        actions = ttk.Frame(body)
        actions.pack(fill="x", pady=14)
        self.preview = ttk.Button(actions, text="미리 검사 (저장 안 함)", command=lambda: self.start(True))
        self.preview.pack(side="left")
        self.update = ttk.Button(actions, text="DB 업데이트", style="Update.TButton", command=lambda: self.start(False))
        self.update.pack(side="left", padx=8)
        self.stop = ttk.Button(actions, text="수집 중단", command=self.request_cancel, state="disabled")
        self.stop.pack(side="right")
        self.progress = ttk.Progressbar(body, mode="indeterminate")
        self.progress.pack(fill="x")
        ttk.Label(body, textvariable=self.status, wraplength=850).pack(anchor="w", pady=8)
        ttk.Label(body, text="진행 기록 · 완료 시 처리 건수와 백업 경로가 표시됩니다.").pack(anchor="w")
        self.log = ScrolledText(body, height=9, state="disabled", wrap="word", font=("맑은 고딕", 10))
        self.log.pack(fill="both", expand=True, pady=(6, 0))
        self.root.after(100, self.poll)

    def browse_db(self):
        try:
            initial = Path(self.db.get()).expanduser().resolve().parent
            path = filedialog.asksaveasfilename(
                parent=self.root, title="갱신할 DB 또는 새 DB 파일 선택", confirmoverwrite=False,
                initialdir=str(initial if initial.is_dir() else ROOT), defaultextension=".sqlite",
                filetypes=[("SQLite DB", "*.sqlite *.db"), ("모든 파일", "*.*")],
            )
        except (OSError, ValueError, RuntimeError, tk.TclError) as error:
            self.status.set(f"파일 선택 실패: {error}")
            return
        if path:
            self.db.set(path)

    def append_log(self, text):
        self.log.configure(state="normal")
        self.log.insert("end", f"[{datetime.now():%H:%M:%S}] {text}\n")
        self.log.see("end")
        self.log.configure(state="disabled")

    def set_busy(self, busy):
        self.running = busy
        state = "disabled" if busy else "normal"
        for widget in self.inputs + [self.preview, self.update]:
            widget.configure(state=state)
        self.urls.configure(state=state)
        selected = self.tabs.index("current")
        for index in range(2):
            self.tabs.tab(index, state="disabled" if busy and index != selected else "normal")
        self.stop.configure(state="normal" if busy else "disabled")
        if busy:
            self.progress.start(12)
        else:
            self.progress.stop()
            self.saving = False

    def start(self, dry_run):
        if self.running:
            return
        options = dict(
            db_path=self.db.get().strip(), mode="namu" if self.tabs.index("current") == 0 else "official",
            urls=self.urls.get("1.0", "end").strip(), expansion=self.expansion.get().strip(),
            overwrite=self.overwrite.get(), add_missing=self.add_missing.get(), dry_run=dry_run,
        )
        try:
            if not options["db_path"]:
                raise ValueError("대상 DB 경로를 선택하세요.")
            target = Path(options["db_path"]).expanduser().resolve()
            if target.is_dir():
                raise ValueError("폴더가 아닌 DB 파일 경로를 선택하세요.")
            options["db_path"] = str(target)
            if options["mode"] == "namu":
                normalize_namu_urls(options["urls"])
            elif not options["expansion"]:
                raise ValueError("팩 코드를 입력하세요. 전체 수집은 all입니다.")
        except (OSError, ValueError, RuntimeError) as error:
            self.status.set(str(error))
            return
        self.cancel = threading.Event()
        self.saving = False
        self.set_busy(True)
        self.status.set("수집을 시작합니다…")
        self.append_log(f"{'미리 검사' if dry_run else '업데이트'} 시작 · 대상: {Path(options['db_path']).expanduser().resolve()}")
        # Tk variables are read above, only on the main thread.
        try:
            threading.Thread(target=self.worker, args=(options,), daemon=False).start()
        except RuntimeError as error:
            self.set_busy(False)
            self.status.set(f"수집 작업을 시작하지 못했습니다: {error}")

    def worker(self, options):
        try:
            report = run_collection(**options, cancel=self.cancel, emit=lambda kind, text: self.events.put((kind, text)))
        except CollectionCancelled as error:
            self.events.put(("cancelled", str(error)))
        except Exception as error:
            self.events.put(("error", f"{type(error).__name__}: {error}"))
        else:
            self.events.put(("done", report))

    def request_cancel(self):
        if not self.running or self.saving:
            return
        self.cancel.set()
        self.stop.configure(state="disabled")
        self.status.set("중단 요청됨 · 진행 중인 요청이 끝나면 중단합니다.")

    def poll(self):
        try:
            while True:
                kind, payload = self.events.get_nowait()
                if kind == "log":
                    self.append_log(payload)
                elif kind == "saving":
                    self.saving = True
                    self.stop.configure(state="disabled")
                    self.status.set(payload)
                    self.append_log(payload)
                elif kind == "done":
                    prefix = "검사 완료 (DB 저장 안 함)" if payload["dry_run"] else "업데이트 완료"
                    text = (f"{prefix} · 새 카드 {payload['added']}개 / 공식 정보 갱신 {payload['updated']}개 / "
                            f"한국어 반영 {payload['korean_updated']}개 (수집 {payload['korean_cards']}개)")
                    self.status.set(text)
                    self.append_log(text)
                    if payload["backup"]:
                        self.append_log(f"백업 파일: {payload['backup']}")
                    self.set_busy(False)
                elif kind in ("error", "cancelled"):
                    self.status.set("실패 · 아래 기록을 확인하세요." if kind == "error" else payload)
                    self.append_log(payload)
                    if kind == "error":
                        self.append_log("반영을 완료하지 못했습니다. 주소·카드 표·DB 경로를 확인하세요. HTTP 403/429는 사이트 접근 제한입니다.")
                    self.set_busy(False)
        except queue.Empty:
            pass
        self.root.after(100, self.poll)

    def close(self):
        if self.running:
            if self.saving:
                self.status.set("DB 저장이 끝난 뒤 창을 닫을 수 있습니다.")
            else:
                self.request_cancel()
            return
        self.root.destroy()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--db", default=str(ROOT / "data" / "hololive_ocg.sqlite"))
    args = parser.parse_args()
    root = tk.Tk()
    CollectorWindow(root, args.db)
    root.mainloop()


if __name__ == "__main__":
    main()
