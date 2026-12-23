"""Deterministic HTML -> validated cards -> transactional SQLite import.

No model, API key, browser, or generated translation is required.
Run: python tools/card_pipeline.py --db data/cards.sqlite --expansion hBP09
"""
from __future__ import annotations

import argparse
from collections import defaultdict
from contextlib import closing
import hashlib
import json
import math
from pathlib import Path
import re
import sqlite3
import sys
import time
from urllib.parse import parse_qs, urlencode, urljoin, urlparse

import requests
from bs4 import BeautifulSoup

if __package__ in (None, ""):
    sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from tools import hocg_tool2 as legacy
from app.services.schema import init_db

BASE = legacy.BASE
RARITIES = "C U R RR OSR SR S RE RRR OUR UR SEC SY OC HR P".split()


class ImportFailure(ValueError):
    """Source is incomplete or cannot be mapped without guessing."""


def canonical_number(value: str) -> str:
    if not legacy.CARDNO_RE.fullmatch(value.strip()):
        raise ImportFailure(f"Invalid card number: {value!r}")
    return "h" + value.strip()[1:].upper()


def expand_icons(soup):
    for node in soup.select("script, style, noscript"):
        node.decompose()
    for img in soup.select("img[alt]"):
        if "/texticon/" in img.get("src", ""):
            img.insert_before("[" + img["alt"] + "]")
            # Some official HTML has text nested inside an unclosed img tag.
            img.unwrap()
    return soup


def parse_cards(html: bytes) -> list[dict]:
    soup = expand_icons(BeautifulSoup(html, "html.parser"))
    rows = []
    for anchor in soup.select("a[href*='cardlist/?id=']"):
        number = anchor.select_one(".number")
        name = anchor.select_one(".name")
        img = anchor.select_one(".img img")
        if number is None or name is None or img is None:
            raise ImportFailure("Card markup changed: number, name or image is missing")
        card_number = canonical_number(number.get_text(strip=True))
        detail_id = parse_qs(urlparse(anchor["href"]).query).get("id", [""])[0]
        if not detail_id.isdigit() or int(detail_id) <= 0:
            raise ImportFailure(f"Invalid detail id for {card_number}")
        fields = {}
        for dt in anchor.select("dt"):
            dd = dt.find_next_sibling("dd")
            if dd is not None:
                fields[dt.get_text(strip=True)] = dd.get_text(" ", strip=True)
        for required in ("カードタイプ", "レアリティ", "収録商品"):
            if not fields.get(required):
                raise ImportFailure(f"Missing {required} for {card_number}")
        card_name = name.get_text(" ", strip=True)
        image_url = urljoin(BASE, img.get("src", ""))
        if not card_name or "CARDLIST" in card_name.upper() or "/cardlist/" not in urlparse(image_url).path:
            raise ImportFailure(f"Invalid name/image for {card_number}")
        effects = [b.get_text("\n", strip=True) for b in anchor.select(".skill, .arts, .keyword, .extra")]
        if fields.get("能力テキスト"):
            effects.insert(0, fields["能力テキスト"])
        if fields["カードタイプ"] != "エール" and not any(effects):
            raise ImportFailure(f"Missing ability blocks for {card_number}")
        stats = [f"{label}\n{fields[label]}" for label in ("LIFE", "HP", "Bloomレベル", "バトンタッチ") if fields.get(label)]
        rows.append(dict(
            card_number=card_number, name=card_name,
            card_type=fields["カードタイプ"], rarity=fields["レアリティ"],
            color="/".join(re.findall(r"\[([^]]+)\]", fields.get("色", ""))),
            product=fields["収録商品"].split("【使用可能カード】")[0].strip(),
            tags=re.findall(r"#[^#]+?(?=\s+#|$)", fields.get("タグ", "")),
            image_url=image_url, detail_id=int(detail_id),
            detail_url=f"{BASE}/cardlist/?id={detail_id}&view=text",
            set_code=card_number.split("-")[0], raw_text="\n".join(stats + effects),
        ))
    return rows


class HtmlSource:
    def __init__(self, cache_dir=None, offline=False, delay=0.1, timeout=30.0, retries=2):
        if not math.isfinite(delay) or not math.isfinite(timeout) or delay < 0 or timeout <= 0 or retries < 0:
            raise ValueError("delay/retries must be nonnegative and timeout must be positive")
        if offline and not cache_dir:
            raise ValueError("--offline requires --cache-dir")
        self.cache = Path(cache_dir) if cache_dir else None
        self.offline, self.delay, self.timeout, self.retries = offline, delay, timeout, retries
        self.session = requests.Session()
        self.pages = []

    def close(self):
        self.session.close()

    def fetch(self, url: str) -> bytes:
        cached = self.cache / (hashlib.sha256(url.encode()).hexdigest() + ".html") if self.cache else None
        if self.offline:
            if not cached.is_file():
                raise ImportFailure(f"Missing cached page: {url}")
            content = cached.read_bytes()
        else:
            for attempt in range(self.retries + 1):
                time.sleep(self.delay if attempt == 0 else min(2 ** attempt, 8))
                try:
                    with self.session.get(url, timeout=(10, self.timeout), headers={"User-Agent": "hOCG-Helper/1.1"}) as response:
                        response.raise_for_status()
                        content = response.content
                    break
                except requests.RequestException:
                    if attempt == self.retries:
                        raise
            if cached:
                cached.parent.mkdir(parents=True, exist_ok=True)
                cached.write_bytes(content)
        self.pages.append(dict(url=url, sha256=hashlib.sha256(content).hexdigest()))
        return content


def collect_cards(source: HtmlSource, expansion: str = "all", max_pages: int = 999) -> list[dict]:
    if max_pages < 1 or not re.fullmatch(r"[A-Za-z0-9]+", expansion):
        raise ValueError("Invalid expansion or max_pages")
    selected = None if expansion == "all" else expansion
    first = source.fetch(legacy.build_list_url(selected, 1, "page"))
    total = legacy.detect_total_count(first)
    if total is None or total <= 0:
        raise ImportFailure("Missing/empty official result count; refusing an empty import")
    rows = parse_cards(first)
    seen = {r["detail_id"] for r in rows}
    if not rows or len(seen) != len(rows):
        raise ImportFailure("Empty or duplicate first page")
    page = 1
    while len(rows) < total:
        page += 1
        if page > max_pages:
            raise ImportFailure(f"Page limit reached: {len(rows)}/{total}")
        params = {"expansion": selected, "view": "text", "page": page} if selected else {"view": "text", "page": page}
        url = BASE + "/cardlist/cardsearch_ex?" + urlencode(params)
        batch = parse_cards(source.fetch(url))
        ids = {r["detail_id"] for r in batch}
        if not batch or len(ids) != len(batch) or ids & seen:
            raise ImportFailure(f"Empty/repeated page {page}: {len(rows)}/{total}")
        rows.extend(batch)
        seen.update(ids)
    if len(rows) != total:
        raise ImportFailure(f"Official count mismatch: {len(rows)}/{total}")
    return rows


def _rank(row):
    rarity = row["rarity"]
    return (RARITIES.index(rarity) if rarity in RARITIES else len(RARITIES), row["detail_id"])


def store_cards(conn: sqlite3.Connection, cards: list[dict]) -> dict:
    """Caller owns the transaction. Preserve print IDs and Korean text."""
    grouped = defaultdict(list)
    for row in cards:
        grouped[canonical_number(row["card_number"])].append(row)
    stats = dict(cards=len(grouped), variants=len(cards), added=0, updated=0)
    has_manage_id = any(r[1] == "manage_id_jp" for r in conn.execute("PRAGMA table_info(prints)"))
    for number, variants in sorted(grouped.items()):
        old = conn.execute("SELECT * FROM prints WHERE UPPER(card_number)=?", (number.upper(),)).fetchall()
        if len(old) > 1:
            raise ImportFailure(f"Case-duplicate card number in DB: {number}")
        old = old[0] if old else None
        # Keep an already selected artwork, even for reprints in another set.
        main = next((r for r in variants if old and r["detail_id"] == old["detail_id"]), None)
        preserve_main = old is not None and main is None
        main = dict(main or min(variants, key=_rank))
        products = [old["product"] or ""] if old else []
        products.extend(r["product"] for r in sorted(variants, key=_rank))
        main["product"] = " | ".join(dict.fromkeys(p.strip() for text in products for p in text.split(" | ") if p.strip()))
        if preserve_main:
            for field in ("rarity", "color", "card_type", "image_url", "detail_id", "detail_url"):
                if old[field]:
                    main[field] = old[field]
            main["name"] = old["name_ja"] or main["name"]
        number = old["card_number"] if old else number
        pid = legacy.upsert_print(conn, number, main)
        if has_manage_id:
            conn.execute("UPDATE prints SET manage_id_jp=? WHERE print_id=?", (main["detail_id"], pid))
        stats["updated" if old else "added"] += 1
        if not preserve_main or not conn.execute("SELECT 1 FROM card_texts_ja WHERE print_id=?", (pid,)).fetchone():
            legacy.upsert_text_ja(conn, pid, main["name"], main["raw_text"])
            legacy.replace_print_tags(conn, pid, [t.strip() for t in main["tags"]])
        # Existing schema can store one image per (number, rarity).
        # Choose the lowest ID deterministically and keep its URL paired with it.
        for variant in sorted(variants, key=lambda r: r["detail_id"]):
            conn.execute("""INSERT INTO card_illustrations(card_number,rarity,manage_id_jp,image_url,is_default)
                VALUES(?,?,?,?,0) ON CONFLICT(card_number,rarity) DO UPDATE SET
                manage_id_jp=excluded.manage_id_jp,image_url=excluded.image_url
                WHERE card_illustrations.manage_id_jp IS NULL
                   OR excluded.manage_id_jp <= card_illustrations.manage_id_jp""",
                (number, variant["rarity"], variant["detail_id"], variant["image_url"]))
        # Default illustration must refer to the same artwork as prints.
        conn.execute("UPDATE card_illustrations SET is_default=0 WHERE card_number=?", (number,))
        conn.execute("""INSERT INTO card_illustrations(card_number,rarity,manage_id_jp,image_url,is_default)
            VALUES(?,?,?,?,1) ON CONFLICT(card_number,rarity) DO UPDATE SET
            manage_id_jp=excluded.manage_id_jp,image_url=excluded.image_url,is_default=1""",
            (number, main["rarity"], main["detail_id"], main["image_url"]))
    return stats


def parse_korean(html: str, source_url: str) -> list:
    from tools import namuwiki_ko_import as namu
    soup = BeautifulSoup(html, "html.parser")
    icon_colors = dict(W="백", G="녹", R="적", B="청", P="자", Y="황", C="무색", N="무색")
    for img in soup.select("img[alt]"):
        match = re.fullmatch(r"홀로(?:아츠|옐) ([WGRBPYCN])", img["alt"])
        if match:
            img.insert_before("[" + icon_colors[match[1]] + "]")
            img.unwrap()
    for table in soup.select("table"):
        numbers = {canonical_number(m[0]) for m in namu.CARDNO_RE.finditer(table.get_text(" ", strip=True))}
        context = namu.infer_card_number_from_table_context(table)
        if len(numbers) == 1 and context and canonical_number(context) not in numbers:
            raise ImportFailure(f"Korean heading/table number conflict: {source_url}: {context} / {numbers}")
    rows = namu.parse_tables(str(soup), source_url)
    if not rows:
        raise ImportFailure(f"No Korean card tables found: {source_url}")
    if not any(row.card_number for row in rows):
        raise ImportFailure(f"No numbered Korean card tables found: {source_url}")
    return [row for row in rows if row.card_number]


def merge_korean_rows(groups) -> list:
    best = {}
    for rows in groups:
        for row in rows:
            # Never attach a translation by name: different cards share names.
            if row.card_number:
                number = canonical_number(row.card_number)
                if number in best and (best[number].name, best[number].effect) != (row.name, row.effect):
                    raise ImportFailure(f"Conflicting Korean sources: {number}")
                best[number] = row
    return list(best.values())


def read_korean(paths) -> list:
    return merge_korean_rows(
        parse_korean(Path(path).read_text(encoding="utf-8"), Path(path).resolve().as_uri())
        for path in paths
    )


def import_cards(db_path, cards, *, dry_run=False, korean_rows=(), ko_overwrite=False) -> dict:
    if not cards and not korean_rows:
        raise ImportFailure("No cards to import")
    target = Path(db_path).expanduser().resolve()
    if not dry_run:
        target.parent.mkdir(parents=True, exist_ok=True)
    with closing(sqlite3.connect(":memory:" if dry_run else target, timeout=15)) as conn:
        conn.row_factory = sqlite3.Row
        if dry_run and target.exists():
            with closing(sqlite3.connect(target.as_uri() + "?mode=ro", uri=True)) as source:
                source.backup(conn)
        conn.execute("PRAGMA foreign_keys=ON")
        conn.execute("PRAGMA synchronous=FULL")
        with conn:
            conn.execute("BEGIN IMMEDIATE")
            init_db(conn, configure=False, commit=False)
            stats = store_cards(conn, cards)
            stats["korean_updated"] = 0
            if korean_rows:
                from tools import namuwiki_ko_import as namu
                mapping = namu.load_print_map(conn)
                missing = [r.card_number for r in korean_rows if r.card_number.upper() not in mapping]
                if missing:
                    raise ImportFailure(f"Korean source has unknown card numbers: {missing[:10]}")
                stats["korean_updated"] = namu.import_rows(conn, korean_rows,
                    include_source=namu.has_column(conn, "card_texts_ko", "source"),
                    overwrite=ko_overwrite, print_map=mapping,
                    existing_ko=namu.load_existing_ko(conn), name_map={})
            if conn.execute("PRAGMA quick_check").fetchall()[0][0] != "ok":
                raise ImportFailure("SQLite integrity check failed")
            if conn.execute("PRAGMA foreign_key_check").fetchone():
                raise ImportFailure("SQLite foreign key check failed")
        stats["dry_run"] = dry_run
        return stats


def run_import(db_path, *, expansion="all", cache_dir=None, offline=False, dry_run=False,
               delay=0.1, timeout=30.0, retries=2, max_pages=999, ko_html=(), ko_overwrite=False):
    korean_rows = read_korean(ko_html)
    with closing(HtmlSource(cache_dir, offline, delay, timeout, retries)) as source:
        cards = collect_cards(source, expansion, max_pages)
        stats = import_cards(db_path, cards, dry_run=dry_run, korean_rows=korean_rows, ko_overwrite=ko_overwrite)
        return {**stats, "expansion": expansion, "pages": source.pages}


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--db", required=True)
    parser.add_argument("--expansion", default="all")
    parser.add_argument("--cache-dir")
    parser.add_argument("--offline", action="store_true")
    parser.add_argument("--dry-run", action="store_true")
    parser.add_argument("--delay", type=float, default=0.1)
    parser.add_argument("--timeout", type=float, default=30)
    parser.add_argument("--retries", type=int, default=2)
    parser.add_argument("--max-pages", type=int, default=999)
    parser.add_argument("--ko-html", action="append", default=[])
    parser.add_argument("--ko-overwrite", action="store_true")
    args = vars(parser.parse_args())
    args["db_path"] = args.pop("db")
    try:
        report = run_import(**args)
    except (ImportFailure, requests.RequestException, sqlite3.Error, OSError, ValueError) as ex:
        print(f"[ERROR] {ex}", file=sys.stderr)
        return 1
    print(json.dumps(report, ensure_ascii=True, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
