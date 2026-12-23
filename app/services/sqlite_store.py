"""Replace database contents through SQLite, including open/WAL databases."""
from contextlib import closing
from pathlib import Path
import sqlite3
import time


def replace_database(source: Path, target: Path, timeout: float = 15) -> None:
    source, target = source.resolve(), target.resolve()
    if source == target:
        raise ValueError("Source and destination DB must differ")
    deadline = time.monotonic() + timeout

    def progress(status, remaining, total):
        # DONE means the destination has already committed successfully.
        if status != 101 and time.monotonic() >= deadline:
            raise TimeoutError("DB is busy; replacement cancelled")

    target.parent.mkdir(parents=True, exist_ok=True)
    with closing(sqlite3.connect(source.as_uri() + "?mode=ro", uri=True)) as src:
        if src.execute("PRAGMA quick_check").fetchone()[0] != "ok":
            raise ValueError("Source DB failed integrity check")
        with closing(sqlite3.connect(target, timeout=min(timeout, 0.1))) as dest:
            dest.execute("PRAGMA synchronous=FULL")
            # backup holds a destination transaction; aborts leave its old data intact.
            src.backup(dest, pages=128, progress=progress, sleep=0.05)
