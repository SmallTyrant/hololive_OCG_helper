"""Shared SQLite schema; usable in packaged apps without crawler dependencies."""
import sqlite3


APP_REQUIRED_COLUMNS = {
    "prints": {"print_id", "card_number", "name_ja", "image_url", "card_type", "color", "rarity", "product", "set_code"},
    "card_texts_ja": {"print_id", "name", "effect_text"},
    "card_texts_ko": {"print_id", "name", "effect_text"},
}


def validate_app_schema(conn: sqlite3.Connection) -> None:
    for table, required in APP_REQUIRED_COLUMNS.items():
        actual = {row[1] for row in conn.execute(f"PRAGMA table_info({table})")}
        if not required <= actual:
            raise ValueError(f"DB is missing {table} columns: {', '.join(sorted(required - actual))}")


def init_db(conn: sqlite3.Connection, *, configure: bool = True, commit: bool = True) -> None:
    if configure:
        conn.execute("PRAGMA journal_mode=WAL;")
        conn.execute("PRAGMA synchronous=NORMAL;")
        conn.execute("PRAGMA cache_size=-32768;")  # 32 MiB page cache
        conn.execute("PRAGMA temp_store=MEMORY;")
        conn.execute("PRAGMA foreign_keys=ON;")
    conn.execute(
        """
        CREATE TABLE IF NOT EXISTS meta(
          key TEXT PRIMARY KEY,
          value TEXT NOT NULL
        );
        """
    )
    conn.execute(
        """
        CREATE TABLE IF NOT EXISTS prints(
          print_id INTEGER PRIMARY KEY AUTOINCREMENT,
          card_number TEXT NOT NULL UNIQUE,
          set_code TEXT,
          rarity TEXT,
          color TEXT,
          card_type TEXT,
          product TEXT,
          name_ja TEXT,
          image_url TEXT,
          image_sha256 TEXT,
          detail_id INTEGER,
          detail_url TEXT,
          updated_at TEXT NOT NULL
        );
        """
    )
    conn.execute(
        """
        CREATE TABLE IF NOT EXISTS card_texts_ja(
          print_id INTEGER PRIMARY KEY,
          name TEXT,
          effect_text TEXT,
          raw_text TEXT,
          updated_at TEXT NOT NULL,
          FOREIGN KEY(print_id) REFERENCES prints(print_id) ON DELETE CASCADE
        );
        """
    )
    conn.execute(
        """
        CREATE TABLE IF NOT EXISTS card_texts_ko(
          print_id INTEGER PRIMARY KEY,
          name TEXT,
          effect_text TEXT,
          memo TEXT,
          source TEXT DEFAULT 'manual',
          version INTEGER DEFAULT 1,
          updated_at TEXT NOT NULL,
          FOREIGN KEY(print_id) REFERENCES prints(print_id) ON DELETE CASCADE
        );
        """
    )
    conn.execute(
        """
        CREATE TABLE IF NOT EXISTS tags(
          tag_id INTEGER PRIMARY KEY AUTOINCREMENT,
          tag TEXT NOT NULL UNIQUE,
          normalized TEXT NOT NULL
        );
        """
    )
    conn.execute(
        """
        CREATE TABLE IF NOT EXISTS tags_ja(
          tag_id INTEGER PRIMARY KEY AUTOINCREMENT,
          tag TEXT NOT NULL UNIQUE,
          normalized TEXT NOT NULL
        );
        """
    )
    conn.execute(
        """
        CREATE TABLE IF NOT EXISTS tags_ko(
          tag_id INTEGER PRIMARY KEY AUTOINCREMENT,
          tag TEXT NOT NULL UNIQUE,
          normalized TEXT NOT NULL
        );
        """
    )
    conn.execute(
        """
        CREATE TABLE IF NOT EXISTS print_tags(
          print_id INTEGER NOT NULL,
          tag_id INTEGER NOT NULL,
          PRIMARY KEY(print_id, tag_id),
          FOREIGN KEY(print_id) REFERENCES prints(print_id) ON DELETE CASCADE,
          FOREIGN KEY(tag_id) REFERENCES tags(tag_id) ON DELETE CASCADE
        );
        """
    )
    conn.execute(
        """
        CREATE TABLE IF NOT EXISTS raw_snapshots(
          snapshot_id INTEGER PRIMARY KEY AUTOINCREMENT,
          print_id INTEGER NOT NULL,
          fetched_at TEXT NOT NULL,
          url TEXT NOT NULL,
          content_sha256 TEXT NOT NULL,
          raw_html BLOB NOT NULL,
          FOREIGN KEY(print_id) REFERENCES prints(print_id) ON DELETE CASCADE
        );
        """
    )
    conn.execute(
        """
        CREATE TABLE IF NOT EXISTS card_illustrations(
          illustration_id INTEGER PRIMARY KEY AUTOINCREMENT,
          card_number     TEXT NOT NULL,
          rarity          TEXT NOT NULL,
          manage_id_jp    INTEGER,
          manage_id_en    INTEGER,
          image_url       TEXT,
          is_default      INTEGER NOT NULL DEFAULT 0,
          UNIQUE(card_number, rarity)
        );
        """
    )
    conn.execute(
        """
        CREATE INDEX IF NOT EXISTS idx_card_illustrations_cn
        ON card_illustrations(card_number);
        """
    )
    if commit:
        conn.commit()

