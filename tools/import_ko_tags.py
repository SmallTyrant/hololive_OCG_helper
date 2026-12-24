#!/usr/bin/env python3
# -*- coding: utf-8 -*-

from __future__ import annotations

import argparse
from contextlib import closing
import csv
from pathlib import Path
import sqlite3
import sys
import tempfile

ROOT = Path(__file__).resolve().parents[1]
if str(ROOT) not in sys.path:
    sys.path.insert(0, str(ROOT))

from app.services.sqlite_store import replace_database


def ensure_tags_ko(conn: sqlite3.Connection) -> None:
    conn.execute(
        """
        CREATE TABLE IF NOT EXISTS tags_ko(
          tag_id INTEGER PRIMARY KEY AUTOINCREMENT,
          tag TEXT NOT NULL UNIQUE,
          normalized TEXT NOT NULL
        );
        """
    )


def normalize(tag: str) -> str:
    t = (tag or "").strip()
    if t.startswith("#"):
        t = t[1:]
    return "".join(t.split()).lower()


def import_csv(db_path: str, csv_path: str) -> None:
    target = Path(db_path)
    if not target.exists():
        raise FileNotFoundError(db_path)
    p = Path(csv_path)
    if not p.exists():
        raise FileNotFoundError(csv_path)

    rows_to_apply: list[tuple[int, str, str]] = []
    with p.open("r", newline="", encoding="utf-8") as f:
        for row in csv.DictReader(f):
            tag_id_raw = (row.get("tag_id") or "").strip()
            ko_tag = (row.get("ko_tag") or "").strip()
            if not tag_id_raw or not ko_tag:
                continue
            try:
                tag_id = int(tag_id_raw)
            except ValueError:
                continue
            rows_to_apply.append((tag_id, ko_tag, normalize(ko_tag)))

    with tempfile.TemporaryDirectory(prefix="hocg_ko_tags_") as tmp_dir:
        staged = Path(tmp_dir) / "staged.sqlite"
        with closing(sqlite3.connect(target.resolve().as_uri() + "?mode=ro", uri=True)) as src:
            with closing(sqlite3.connect(staged)) as dst:
                src.backup(dst)

        with closing(sqlite3.connect(staged)) as conn:
            conn.row_factory = sqlite3.Row
            with conn:
                ensure_tags_ko(conn)
                for tag_id, ko_tag, norm in rows_to_apply:
                    conn.execute(
                        """
                        INSERT INTO tags_ko(tag_id, tag, normalized)
                        VALUES(?, ?, ?)
                        ON CONFLICT(tag_id) DO UPDATE SET
                          tag=excluded.tag,
                          normalized=excluded.normalized
                        """,
                        (tag_id, ko_tag, norm),
                    )
            if conn.execute("PRAGMA quick_check").fetchone()[0] != "ok":
                raise RuntimeError("Staged DB failed integrity check")

        replace_database(staged, target)

    print(f"[DONE] import tags_ko updated={len(rows_to_apply)}")


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--db", required=True, help="SQLite DB path")
    ap.add_argument("--csv", required=True, help="CSV path")
    args = ap.parse_args()

    import_csv(args.db, args.csv)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
