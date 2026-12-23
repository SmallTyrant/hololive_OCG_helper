"""UI-independent collection jobs. Fetch everything before changing the DB."""
from contextlib import closing
from datetime import datetime
from pathlib import Path
import sqlite3
import threading
from urllib.parse import quote, unquote, urlsplit, urlunsplit
from uuid import uuid4

from app.services.sqlite_store import replace_database
from tools import card_pipeline as cp


class CollectionCancelled(Exception):
    pass


def normalize_namu_urls(text: str) -> list[str]:
    urls = []
    for line in text.splitlines():
        value = line.strip()
        if not value:
            continue
        if value.startswith("namu.wiki/"):
            value = "https://" + value
        parsed = urlsplit(value)
        if (parsed.scheme not in ("http", "https") or parsed.netloc.lower() != "namu.wiki"
                or not parsed.path.startswith("/w/") or not unquote(parsed.path[3:]).strip()):
            raise ValueError("나무위키 문서 주소(https://namu.wiki/w/문서명)를 한 줄에 하나씩 입력하세요.")
        path = "/w/" + quote(unquote(parsed.path[3:]), safe="/")
        url = urlunsplit(("https", "namu.wiki", path, "", ""))
        if url not in urls:
            urls.append(url)
    if not urls:
        raise ValueError("나무위키 주소를 입력하세요.")
    return urls


def existing_numbers(path: Path) -> set[str]:
    if not path.exists():
        return set()
    with closing(sqlite3.connect(path.as_uri() + "?mode=ro", uri=True, timeout=5)) as conn:
        if not conn.execute("SELECT 1 FROM sqlite_master WHERE type='table' AND name='prints'").fetchone():
            raise ValueError("선택한 파일에 카드 테이블이 없습니다. 카드 DB 또는 새 파일 경로를 선택하세요.")
        return {cp.canonical_number(row[0]) for row in conn.execute("SELECT card_number FROM prints")}


def run_collection(db_path, *, mode="namu", urls="", expansion="all", overwrite=False,
                   add_missing=True, dry_run=False, cancel=None, emit=None):
    """emit(kind, text) runs on the calling worker; never touches GUI controls."""
    cancel = cancel if cancel is not None else threading.Event()
    emit = emit or (lambda kind, text: None)

    def check_cancel():
        if cancel.is_set():
            raise CollectionCancelled("중단했습니다. DB에 반영하지 않았습니다.")

    class ProgressSource(cp.HtmlSource):
        def fetch(self, url):
            check_cancel()
            emit("log", f"페이지 수집: {unquote(url)}")
            data = super().fetch(url)
            check_cancel()
            return data

    if not str(db_path).strip():
        raise ValueError("대상 DB 경로를 선택하세요.")
    target = Path(db_path).expanduser().resolve()
    if target.is_dir():
        raise ValueError("폴더가 아닌 DB 파일 경로를 선택하세요.")
    if mode not in ("namu", "official"):
        raise ValueError("Unknown collection mode")
    pages = normalize_namu_urls(urls) if mode == "namu" else []
    check_cancel()
    known = existing_numbers(target)
    korean_rows = []
    cards = []
    with closing(ProgressSource(delay=0.3, timeout=20, retries=1)) as source:
        if mode == "namu":
            groups = []
            for index, url in enumerate(pages, 1):
                html = source.fetch(url).decode("utf-8-sig")
                rows = cp.parse_korean(html, url)
                groups.append(rows)
                emit("log", f"문서 {index}/{len(pages)}: 번호가 있는 카드 {len(rows)}개 파싱")
            korean_rows = cp.merge_korean_rows(groups)
            missing = {cp.canonical_number(row.card_number) for row in korean_rows} - known
            if missing:
                if not add_missing:
                    raise ValueError(f"DB에 없는 카드 {len(missing)}개: {', '.join(sorted(missing)[:10])}. '없는 카드 추가'를 켜세요.")
                emit("log", f"DB에 없는 카드 {len(missing)}개를 공식 전체 목록에서 찾습니다. 수 분 걸릴 수 있습니다.")
                cards = [row for row in cp.collect_cards(source) if row["card_number"] in missing]
                unresolved = missing - {row["card_number"] for row in cards}
                if unresolved:
                    raise ValueError(f"공식 목록에서도 찾지 못한 카드: {', '.join(sorted(unresolved)[:10])}. 저장을 중단합니다.")
        else:
            cards = cp.collect_cards(source, expansion.strip())
        check_cancel()
        backup = None
        emit("saving", "검증 중…" if dry_run else "백업 및 DB 저장 중… 이 단계는 완료될 때까지 기다려 주세요.")
        if target.exists() and not dry_run:
            stamp = datetime.now().strftime("%Y%m%d-%H%M%S")
            backup = target.parent / "backups" / f"{target.stem}-{stamp}-{uuid4().hex[:8]}.sqlite"
            replace_database(target, backup)
            emit("log", f"원본 백업: {backup}")
        report = cp.import_cards(target, cards, dry_run=dry_run,
                                 korean_rows=korean_rows, ko_overwrite=overwrite)
        report.update(korean_cards=len(korean_rows), backup=str(backup) if backup else None,
                      db=str(target), pages=source.pages)
        return report
