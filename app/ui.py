# app/ui.py
from __future__ import annotations

import asyncio
import re
import sqlite3
import threading
import sys
import time
from datetime import datetime, timezone
from pathlib import Path

import flet as ft

from app.services.db import (
    open_db,
    query_suggest,
    query_exact,
    list_cards,
    list_cards_for_deck,
    list_card_illustrations,
    load_card_detail,
    get_print_brief,
    db_exists,
    clear_conn_cache,
)
from app.services.pipeline import (
    run_update_and_refine,
    get_latest_release_db_info,
    check_db_hash_update_needed,
)
from app.paths import get_default_data_root, get_project_root
from app.services.images import local_image_path, download_image, resolve_url
from app.services.ocr import recognize_text_from_image, resolve_card_from_ocr_text
from app.services.verify import run_startup_checks
from app.services.schema import validate_app_schema
from app.services.decks import (
    extract_card_type,
    get_deck_slot_counts,
    is_oshi_card as _is_oshi_card,
    is_yell_card as _is_yell_card,
    load_decks as read_deck_file,
    max_per_card_limit,
    next_deck_slot_error,
    save_decks as write_deck_file,
)

COLORS = ft.Colors if hasattr(ft, "Colors") else ft.colors
ICONS = ft.Icons if hasattr(ft, "Icons") else ft.icons
SECTION_LABELS = (
    "서포트 / 아이템",
    "서포트 / 스태프",
    "서포트 / 이벤트",
    "서포트 / 툴",
    "서포트 / 마스코트",
    "서포트 / 팬",
    "SP 오시 스킬",
    "오시 스테이지 스킬",
    "오시 스킬",
    "아츠",
    "태그",
    "콜라보 이펙트",
    "블룸 이펙트",
    "기프트",
    "엑스트라",
    "サポート / アイテム",
    "サポート / スタッフ",
    "サポート / イベント",
    "サポート / ツール",
    "サポート / マスコット",
    "サポート / ファン",
    "サポート・アイテム・LIMITED",
    "サポート・イベント・LIMITED",
    "サポート・スタッフ・LIMITED",
    "サポート・アイテム",
    "サポート・スタッフ",
    "サポート・イベント",
    "サポート・ツール",
    "サポート・マスコット",
    "サポート・ファン",
    "カードタイプ",
    "タグ",
    "レアリティ",
    "推しステージスキル",
    "推しスキル",
    "SP推しスキル",
    "コラボエフェクト",
    "ブルームエフェクト",
    "ギフト",
    "アーツ",
    "エクストラ",
    "Bloomレベル",
    "キーワード",
    "能力テキスト",
    "色",
    "バトンタッチ",
    "LIFE",
    "HP",
)
SECTION_LABELS_SORTED = tuple(sorted(SECTION_LABELS, key=len, reverse=True))
JAPANESE_CHAR_RE = re.compile(r"[\u3040-\u30ff\u31f0-\u31ff\u3400-\u4dbf\u4e00-\u9fff\uf900-\ufaff々〆ヵヶ]")
TAG_ONLY_LINE_RE = re.compile(r"^(?:#[^\s#]+(?:\s+|$))+(?:[A-Za-z0-9가-힣]+(?:\s+[A-Za-z0-9가-힣]+)*)?$")
JA_TAG_OBJECT_SPLIT_RE = re.compile(r"^(#[^\s#を]+(?:\s+[^\s#を]+)*)(を.+)$")

# --- Multi-word tag support ---
_MULTI_WORD_TAGS: list[str] = []  # populated from DB, sorted by length desc

_MW_PLACEHOLDER = "\x00"  # null byte as placeholder (won't appear in card text)


def load_multi_word_tags(conn: sqlite3.Connection) -> None:
    """Load tags containing spaces from all DB tag tables."""
    global _MULTI_WORD_TAGS
    try:
        all_tags: list[str] = []
        for table in ("tags", "tags_ja", "tags_ko"):
            try:
                rows = conn.execute(
                    f"SELECT tag FROM {table} WHERE tag LIKE '% %' ORDER BY LENGTH(tag) DESC"
                ).fetchall()
                for r in rows:
                    tag = r[0] if r[0].startswith("#") else "#" + r[0]
                    if tag not in all_tags:
                        all_tags.append(tag)
            except Exception:
                continue
        _MULTI_WORD_TAGS = sorted(all_tags, key=len, reverse=True)
    except Exception:
        _MULTI_WORD_TAGS = []


# Korean multi-word tag patterns (regex, not literal)
_KO_MW_TAG_PATTERNS = [
    r"#ID\s+\d+기생",       # #ID 1기생, #ID 2기생, #ID 3기생
    r"#[^\s#]+['’]s\s+[^\s#]+",  # #시라카미's 캐릭터
]


def _build_tag_token_re() -> re.Pattern:
    """Build regex matching tag tokens, trying multi-word tags first."""
    parts: list[str] = []
    for mwt in _MULTI_WORD_TAGS:
        parts.append(re.escape(mwt))
    for pat in _KO_MW_TAG_PATTERNS:
        parts.append(pat)
    parts.append(r"#[^\s#]+")  # fallback: single-word tag
    return re.compile("|".join(parts))


def _is_tag_only_line(line: str) -> bool:
    """Check if line consists entirely of tag tokens (optionally with trailing text)."""
    tag_re = _build_tag_token_re()
    remainder = line
    found_tag = False
    while remainder:
        m = tag_re.match(remainder)
        if m:
            found_tag = True
            remainder = remainder[m.end():].lstrip()
        else:
            break
    if found_tag and (not remainder or re.fullmatch(r"[A-Za-z0-9가-힣]+(?:\s+[A-Za-z0-9가-힣]+)*", remainder)):
        return True
    return False


def _protect_multiword_tags(text: str) -> str:
    """Replace spaces in known multi-word tags with placeholder."""
    for mwt in _MULTI_WORD_TAGS:
        text = text.replace(mwt, mwt.replace(" ", _MW_PLACEHOLDER))
    for pat in _KO_MW_TAG_PATTERNS:
        text = re.sub(pat, lambda m: m.group().replace(" ", _MW_PLACEHOLDER), text)
    return text


def _restore_multiword_tags(text: str) -> str:
    """Restore placeholders back to spaces."""
    return text.replace(_MW_PLACEHOLDER, " ")

KO_SECTION_MARKER_RE = re.compile(
    r"SP 오시 스킬|오시 스테이지 스킬|오시 스킬|콜라보 이펙트|블룸 이펙트|기프트|엑스트라|아츠(?=\s+(?![+\-]\d)\S)|#"
)
JA_SECTION_MARKER_RE = re.compile(
    r"SP推しスキル|推しステージスキル|推しスキル|コラボエフェクト|ブルームエフェクト|ギフト|エクストラ|アーツ(?=\s+(?![+\-]\d)\S)|カードタイプ|レアリティ|能力テキスト|タグ|バトンタッチ(?=\s|$)|#"
)


DETAIL_PREFIX_RE = re.compile(
    r"^(?:(?:.+?)\s+)?(?:서포트|サポート)\s*[\/／]\s*(?:아이템|스태프|이벤트|이벤타|툴|마스코트|팬|アイテム|スタッフ|イベント|ツール|マスコット|ファン)(?=$|\s|[\/／:：(\[])"
)

HTML_TAG_RE = re.compile(r"<[^>]+>", re.IGNORECASE)
WIDTH_ARTIFACT_RE = re.compile(r"(?i)\bwidth\s*=\s*\d+%?>?")

DB_MISSING_TOAST = "DB파일이 존재하지 않습니다. 메뉴에서 DB 수동갱신을 실행해주세요"
DB_UPDATING_TOAST = "갱신중..."
DB_UPDATED_TOAST = "갱신완료"
APP_NAME = "hOCG_H"
SEARCH_MODE_PARTIAL = "partial"
SEARCH_MODE_EXACT = "exact"
MOBILE_SAFE_BOTTOM_PADDING = 34
REMOTE_DB_CHECK_INTERVAL_SECONDS = 300

def with_opacity(opacity: float, color: str) -> str:
    return COLORS.with_opacity(opacity, color)


def normalize_inline_ws(text: str) -> str:
    return re.sub(r"\s+", " ", text or "").strip()


def _normalize_nonempty_lines(text: str) -> list[str]:
    lines = [normalize_inline_ws(ln) for ln in text.splitlines()]
    return [ln for ln in lines if ln]


def _expand_tag_lines(lines: list[str], tag_label: str) -> list[str]:
    expanded: list[str] = []
    for line in lines:
        if "#" not in line:
            expanded.append(line)
            continue

        line_ja_split = JA_TAG_OBJECT_SPLIT_RE.match(line)
        if line_ja_split:
            expanded.append(tag_label)
            expanded.append(normalize_inline_ws(line_ja_split.group(1)))
            tail = normalize_inline_ws(line_ja_split.group(2))
            if tail:
                if "#" in tail:
                    expanded.extend(_expand_tag_lines([tail], tag_label))
                else:
                    expanded.append(tail)
            continue

        if _is_tag_only_line(line):
            expanded.append(tag_label)
            expanded.append(line)
            continue

        prefix, sep, suffix = line.partition("#")
        if not sep:
            expanded.append(line)
            continue

        prefix_text = normalize_inline_ws(prefix)
        tag_text = normalize_inline_ws("#" + suffix)
        ja_split = JA_TAG_OBJECT_SPLIT_RE.match(tag_text)
        if ja_split:
            if prefix_text:
                expanded.append(prefix_text)
            expanded.append(tag_label)
            expanded.append(normalize_inline_ws(ja_split.group(1)))
            tail = normalize_inline_ws(ja_split.group(2))
            if tail:
                if "#" in tail:
                    expanded.extend(_expand_tag_lines([tail], tag_label))
                else:
                    expanded.append(tail)
        elif prefix_text and _is_tag_only_line(tag_text):
            expanded.append(prefix_text)
            expanded.append(tag_label)
            expanded.append(tag_text)
        else:
            expanded.append(line)
    return expanded


def _dedupe_detail_lines(lines: list[str], tag_label: str) -> list[str]:
    result: list[str] = []
    for line in lines:
        if line == tag_label and result and result[-1] == tag_label:
            continue
        if result and result[-1] == line and line in SECTION_LABELS:
            continue
        result.append(line)
    return result


def _prettify_detail_text(
    text: str,
    *,
    replacements: tuple[tuple[str, str], ...],
    section_marker_re: re.Pattern[str],
    section_break_rules: tuple[tuple[str, str], ...],
    tag_label: str,
    strip_japanese_chars: bool = False,
    section_break_once_labels: tuple[str, ...] = (),
) -> str:
    raw = (text or "").strip()
    if not raw:
        return ""

    normalized = raw
    for before, after in replacements:
        normalized = normalized.replace(before, after)
    if strip_japanese_chars:
        normalized = JAPANESE_CHAR_RE.sub(" ", normalized)
    normalized = re.sub(r"(?<!^)(?<!\n)\s*■\s*", "\n■", normalized)

    lines = _normalize_nonempty_lines(normalized)
    if len(lines) <= 2:
        merged = normalize_inline_ws(" ".join(lines) if lines else normalized)
        marker = section_marker_re.search(merged)
        if (
            marker
            and marker.start() > 0
            and marker.group() != "#"
            and not merged.startswith(("■", "◆"))
            and not DETAIL_PREFIX_RE.match(merged)
        ):
            merged = merged[marker.start():]

        merged = _protect_multiword_tags(merged)
        for label in section_break_once_labels:
            merged = re.sub(rf"\s*{re.escape(label)}\s*", f"\n{label}\n", merged, count=1)
        for pattern, replacement in section_break_rules:
            merged = re.sub(pattern, replacement, merged)
        merged = _restore_multiword_tags(merged)
        lines = _normalize_nonempty_lines(merged)

    expanded = _expand_tag_lines(lines, tag_label)
    deduped = _dedupe_detail_lines(expanded, tag_label)
    return "\n".join(deduped)


def prettify_ko_detail_text(text: str) -> str:
    return _prettify_detail_text(
        text,
        replacements=(
            ("【SP 오시 스킬】", "SP 오시 스킬"),
            ("【오시 스테이지 스킬】", "오시 스테이지 스킬"),
            ("【오시 스킬】", "오시 스킬"),
            ("【콜라보 이펙트】", "콜라보 이펙트"),
            ("【블룸 이펙트】", "블룸 이펙트"),
            ("【기프트】", "기프트"),
            ("【아츠】", "아츠"),
            ("【엑스트라】", "엑스트라"),
        ),
        section_marker_re=KO_SECTION_MARKER_RE,
        section_break_rules=(
            (r"\s*SP 오시 스킬\s*", "\nSP 오시 스킬\n"),
            (r"\s*오시 스테이지 스킬\s*", "\n오시 스테이지 스킬\n"),
            (r"\s*(?<!SP )오시 스킬\s*", "\n오시 스킬\n"),
            (r"\s*콜라보 이펙트\s*", "\n콜라보 이펙트\n"),
            (r"\s*기프트\s*", "\n기프트\n"),
            (r"\s*엑스트라\s*", "\n엑스트라\n"),
            (r"\s*아츠(?=\s+(?![+\-]\d)\S)\s*", "\n아츠\n"),
            (r"\s*■\s*", "\n■"),
            (r"\s+#", "\n#"),
        ),
        tag_label="태그",
        strip_japanese_chars=True,
        section_break_once_labels=("블룸 이펙트",),
    )


def prettify_ja_detail_text(text: str) -> str:
    return _prettify_detail_text(
        text,
        replacements=(
            ("【SP推しスキル】", "SP推しスキル"),
            ("【推しスキル】", "推しスキル"),
            ("【コラボエフェクト】", "コラボエフェクト"),
            ("【ブルームエフェクト】", "ブルームエフェクト"),
            ("【ギフト】", "ギフト"),
            ("【エクストラ】", "エクストラ"),
            ("【アーツ】", "アーツ"),
            ("【カードタイプ】", "カードタイプ"),
            ("【タグ】", "タグ"),
            ("【レアリティ】", "レアリティ"),
            ("【能力テキスト】", "能力テキスト"),
            ("【バトンタッチ】", "バトンタッチ"),
            ("【色】", "色"),
        ),
        section_marker_re=JA_SECTION_MARKER_RE,
        section_break_rules=(
            (r"\s*SP推しスキル\s*", "\nSP推しスキル\n"),
            (r"\s*推しステージスキル\s*", "\n推しステージスキル\n"),
            (r"\s*(?<!SP)推しスキル\s*", "\n推しスキル\n"),
            (r"\s*コラボエフェクト\s*", "\nコラボエフェクト\n"),
            (r"\s*ギフト\s*", "\nギフト\n"),
            (r"\s*エクストラ\s*", "\nエクストラ\n"),
            (r"\s*アーツ(?=\s+(?![+\-]\d)\S)\s*", "\nアーツ\n"),
            (r"\s*カードタイプ\s*", "\nカードタイプ\n"),
            (r"\s*タグ\s*", "\nタグ\n"),
            (r"\s*レアリティ\s*", "\nレアリティ\n"),
            (r"\s*能力テキスト\s*", "\n能力テキスト\n"),
            (r"\s*バトンタッチ(?=\s|$)\s*", "\nバトンタッチ\n"),
            (r"(?:^|\s)色(?=\s+\S)", "\n色\n"),
            (r"\s*■\s*", "\n■"),
            (r"\s+#", "\n#"),
        ),
        tag_label="タグ",
        section_break_once_labels=("ブルームエフェクト",),
    )

def _center_alignment():
    if hasattr(ft, "Alignment"):
        return ft.Alignment.CENTER if hasattr(ft.Alignment, "CENTER") else ft.Alignment(0.0, 0.0)
    if hasattr(ft, "alignment") and hasattr(ft.alignment, "center"):
        return ft.alignment.center
    return None

ALIGN_CENTER = _center_alignment()

def _image_fit_contain():
    if hasattr(ft, "ImageFit"):
        return ft.ImageFit.CONTAIN
    if hasattr(ft, "BoxFit"):
        return ft.BoxFit.CONTAIN
    return None

IMAGE_FIT_CONTAIN = _image_fit_contain()


def _image_fit_cover():
    if hasattr(ft, "ImageFit"):
        return ft.ImageFit.COVER
    if hasattr(ft, "BoxFit"):
        return ft.BoxFit.COVER
    return None


IMAGE_FIT_COVER = _image_fit_cover()
MENU_ICON = ICONS.MENU if hasattr(ICONS, "MENU") else ICONS.MORE_VERT

def icon_dir(project_root: Path) -> Path:
    return project_root / "app"

def icon_paths(project_root: Path) -> tuple[Path, Path]:
    d = icon_dir(project_root)
    png_path = d / "app_icon.png"
    return d / "app_icon.ico", png_path


def mobile_icon_path(project_root: Path) -> Path:
    return project_root / "app" / "assets" / "icon_ios.png"


def launch_app(db_path: str) -> None:
    project_root = get_project_root()
    data_root = get_default_data_root(APP_NAME)

    def main(page: ft.Page) -> None:
        thread_local = threading.local()
        conn_epoch = {"value": 0}
        db_health_cache = {"path": None, "value": None, "checked_at": 0.0}
        DB_HEALTH_CACHE_TTL = 2.0

        page.title = APP_NAME
        page.padding = 0

        def is_mobile_platform() -> bool:
            platform = getattr(page, "platform", None)
            if hasattr(ft, "PagePlatform") and platform in (
                ft.PagePlatform.IOS,
                ft.PagePlatform.ANDROID,
            ):
                return True
            platform_name = str(platform).lower()
            user_agent = (getattr(page, "client_user_agent", "") or "").lower()
            return any(token in platform_name for token in ("ios", "android")) or any(
                token in user_agent for token in ("iphone", "ipad", "android")
            )

        def get_view_size() -> tuple[float, float]:
            # Flet 0.80+에서는 page.window_width/page.window_height가 기본 속성이 아님.
            # 모바일에서 해당 속성을 직접 읽으면 AttributeError가 날 수 있어 안전하게 조회.
            window = getattr(page, "window", None)
            window_width = getattr(window, "width", None) if window is not None else None
            window_height = getattr(window, "height", None) if window is not None else None
            legacy_width = getattr(page, "window_width", None)
            legacy_height = getattr(page, "window_height", None)
            width = window_width or legacy_width or getattr(page, "width", None) or 0
            height = window_height or legacy_height or getattr(page, "height", None) or 0
            return float(width), float(height)

        def set_desktop_window_size(width: int, height: int) -> None:
            window = getattr(page, "window", None)
            if window is not None:
                try:
                    window.width = width
                    window.height = height
                    return
                except Exception:
                    pass
            # 구버전/호환 경로
            page.window_width = width
            page.window_height = height

        if not is_mobile_platform():
            set_desktop_window_size(1280, 820)

        # --- Controls ---
        OCR_ICON = getattr(ICONS, "DOCUMENT_SCANNER", getattr(ICONS, "CAMERA_ALT", ICONS.SEARCH))
        SEARCH_TAB_ICON = getattr(ICONS, "SEARCH", MENU_ICON)
        DECK_TAB_ICON = getattr(ICONS, "STYLE", getattr(ICONS, "LAYERS", MENU_ICON))
        MENU_TAB_ICON = getattr(ICONS, "TUNE", MENU_ICON)

        tf_db = ft.TextField(label="DB", value=db_path, expand=True)
        btn_ocr = ft.IconButton(
            icon=OCR_ICON,
            tooltip="카드 OCR 스캔",
            icon_color=COLORS.BLUE_300,
        )
        tf_search = ft.TextField(
            label="카드번호 / 이름 / 태그 검색",
            expand=True,
            suffix=btn_ocr,
        )
        btn_menu = ft.IconButton(icon=MENU_ICON, tooltip="메뉴")
        ocr_file_picker = ft.FilePicker()
        if hasattr(page, "services") and isinstance(getattr(page, "services", None), list):
            page.services.append(ocr_file_picker)
        update_progress = ft.ProgressRing(width=18, height=18, stroke_width=2, visible=False)
        update_status = ft.Text("", size=12, color=COLORS.RED_300, visible=False)

        # --- Results / Detail ---
        lv = ft.Column(spacing=2, scroll=ft.ScrollMode.AUTO, expand=True)
        detail_lv = ft.Column(spacing=4, scroll=ft.ScrollMode.AUTO, expand=True)
        detail_texts = {"ko": "", "ja": ""}
        image_zoom_state = {"enabled": False}

        # --- Image area ---
        def build_image_placeholder(text: str, loading: bool = False) -> ft.Control:
            marker: ft.Control
            if loading:
                marker = ft.ProgressRing(width=24, height=24, stroke_width=2)
            else:
                marker = ft.Icon(ICONS.IMAGE_NOT_SUPPORTED_OUTLINED, size=28, color=COLORS.GREY_400)
            return ft.Container(
                content=ft.Column(
                    [marker, ft.Text(text, color=COLORS.GREY_400)],
                    spacing=8,
                    tight=True,
                    horizontal_alignment=ft.CrossAxisAlignment.CENTER,
                ),
                alignment=ALIGN_CENTER,
                expand=True,
                border=ft.border.all(1, with_opacity(0.15, COLORS.WHITE)),
            )

        def build_image_widget(
            image_path: Path | None,
            image_url: str | None = None,
            *,
            loading: bool = False,
            placeholder_text: str = "이미지 없음",
        ) -> ft.Control:
            if loading:
                return build_image_placeholder("이미지 로딩 중...", loading=True)

            error_content = build_image_placeholder("이미지 로딩 실패")
            if image_path and image_path.exists():
                image_control = ft.Image(
                    src=str(image_path),
                    fit=IMAGE_FIT_COVER if image_zoom_state["enabled"] else IMAGE_FIT_CONTAIN,
                    expand=True,
                    error_content=error_content,
                )
                return ft.GestureDetector(content=image_control, on_tap=lambda e: on_image_tap(e))
            if image_url:
                image_control = ft.Image(
                    src=image_url,
                    fit=IMAGE_FIT_COVER if image_zoom_state["enabled"] else IMAGE_FIT_CONTAIN,
                    expand=True,
                    error_content=error_content,
                )
                return ft.GestureDetector(content=image_control, on_tap=lambda e: on_image_tap(e))
            return build_image_placeholder(placeholder_text)

        img_container = ft.Container(
            content=build_image_widget(None),
            expand=True,
            padding=10,
            bgcolor=None,
            border=ft.border.all(1, with_opacity(0.15, COLORS.WHITE)),
        )

        selected_print_id = {"id": None}
        selected_card_number = {"no": ""}
        selected_card_name = {"value": ""}
        selected_image_url = {"url": ""}
        selected_fallback_image_url = {"url": ""}
        selected_image_variant = {"value": ""}
        selected_rarity_state = {"value": "", "selected_key": "", "options": []}
        results_state = {"rows": []}
        recent_cards_state: list[dict] = []
        mobile_dropdown_state = {"open": False}
        image_panel_state = {"collapsed": False}
        search_mode_state = {"value": SEARCH_MODE_PARTIAL}
        update_state = {"running": False}
        update_prompt_state = {"last_marker": None}
        downloading = set()
        download_lock = threading.Lock()

        deck_screen_state = {"name": "main", "deck_id": None}
        deck_cards_state = {"rows": []}
        deck_editor_state = {"title": "", "entries": []}
        deck_search_state = {"query": ""}
        tablet_tab_state: dict = {"tab": 0}  # 0=카드검색, 1=덱빌더, 2=덱목록
        tablet_deck_preview_state: dict = {"deck": None}
        deck_file = data_root / "deck_lists.json"

        def load_decks() -> list[dict]:
            return read_deck_file(deck_file)

        def save_decks(decks: list[dict]) -> bool:
            try:
                write_deck_file(deck_file, decks)
                return True
            except (OSError, ValueError) as ex:
                show_toast(f"덱 저장 실패: {ex}")
                return False

        def is_oshi(card: dict) -> bool:
            return _is_oshi_card(card)

        def is_yell(card: dict) -> bool:
            return _is_yell_card(card)

        def get_entry_counts(entries: list[dict]) -> tuple[int, int, int]:
            return get_deck_slot_counts(entries)

        def next_deck_count_error(is_oshi_flag: bool, is_yell_flag: bool, entries: list[dict]) -> str | None:
            return next_deck_slot_error(is_oshi_flag, is_yell_flag, entries)

        def rebuild_deck_entries_for_rules(entries: list[dict]) -> list[dict]:
            if not entries:
                return []

            normalized: list[dict] = []
            print_ids = sorted({int(e.get("print_id") or 0) for e in entries if int(e.get("print_id") or 0) > 0})
            meta_by_pid: dict[int, dict] = {}

            if print_ids:
                try:
                    conn = get_conn()
                    has_illustrations = (
                        conn.execute(
                            "SELECT 1 FROM sqlite_master WHERE type='table' AND name='card_illustrations'"
                        ).fetchone()
                        is not None
                    )
                    illustrations_sql = (
                        """COALESCE((
                            SELECT GROUP_CONCAT(DISTINCT UPPER(COALESCE(ci.rarity, '')))
                            FROM card_illustrations ci
                            WHERE UPPER(ci.card_number) = UPPER(p.card_number)
                        ), '') AS illustration_rarities"""
                        if has_illustrations
                        else "'' AS illustration_rarities"
                    )
                    placeholders = ",".join(["?"] * len(print_ids))
                    rows = conn.execute(
                        f"""
                        SELECT
                            p.print_id,
                            COALESCE(p.card_number,'') AS card_number,
                            COALESCE(p.card_type,'') AS card_type,
                            COALESCE(p.color,'') AS color,
                            COALESCE(p.rarity,'') AS rarity,
                            COALESCE(ko.effect_text,'') AS ko_text,
                            COALESCE(ja.effect_text,'') AS ja_text,
                            {illustrations_sql}
                        FROM prints p
                        LEFT JOIN card_texts_ko ko ON ko.print_id = p.print_id
                        LEFT JOIN card_texts_ja ja ON ja.print_id = p.print_id
                        WHERE p.print_id IN ({placeholders})
                        """,
                        print_ids,
                    ).fetchall()
                    meta_by_pid = {int(row["print_id"]): dict(row) for row in rows}
                except Exception:
                    meta_by_pid = {}

            for raw in entries:
                entry = dict(raw)
                pid = int(entry.get("print_id") or 0)
                meta = meta_by_pid.get(pid, {})

                probe = {
                    "card_number": meta.get("card_number") or entry.get("card_number") or "",
                    "card_type": meta.get("card_type") or entry.get("card_type") or "",
                    "color": meta.get("color") or entry.get("color") or "",
                    "rarity": meta.get("rarity") or entry.get("rarity") or "",
                    "selected_rarity": entry.get("selected_rarity") or "",
                    "illustration_rarities": meta.get("illustration_rarities") or entry.get("illustration_rarities") or "",
                    "ko_text": meta.get("ko_text") or entry.get("ko_text") or "",
                    "ja_text": meta.get("ja_text") or entry.get("ja_text") or "",
                }
                is_oshi_flag = is_oshi(probe) or bool(entry.get("is_oshi"))
                is_yell_flag = False if is_oshi_flag else (is_yell(probe) or bool(entry.get("is_yell")))

                if meta:
                    max_per_card = max_per_card_limit(probe)
                elif is_oshi_flag:
                    max_per_card = 1
                elif is_yell_flag:
                    max_per_card = 50
                else:
                    old_limit = int(entry.get("max_per_card", 4) or 4)
                    max_per_card = 1 if old_limit == 1 else (50 if old_limit >= 50 else 4)

                qty = max(0, int(entry.get("qty", 0) or 0))
                cap = 20 if is_yell_flag else max_per_card
                qty = min(qty, cap)
                if qty <= 0:
                    continue

                entry["card_type"] = extract_card_type(probe["card_type"], probe["ja_text"])
                entry["rarity"] = str(probe["rarity"] or "").strip().upper()
                entry["is_oshi"] = is_oshi_flag
                entry["is_yell"] = is_yell_flag
                entry["max_per_card"] = max_per_card
                normalized.append(entry)

            return normalized

        def try_add_card_to_deck(card: dict) -> str | None:
            entries = deck_editor_state["entries"]
            is_oshi_flag = is_oshi(card)
            is_yell_flag = is_yell(card)
            max_per_card = max_per_card_limit(card)
            card_id = int(card.get("print_id") or 0)
            found = next((entry for entry in entries if int(entry.get("print_id") or 0) == card_id), None)

            count_error = next_deck_count_error(is_oshi_flag, is_yell_flag, entries)
            if count_error:
                return count_error

            if found:
                found["max_per_card"] = max_per_card
                found["is_oshi"] = is_oshi_flag
                found["is_yell"] = is_yell_flag
                found["rarity"] = (card.get("rarity") or found.get("rarity") or "").strip().upper()
                if (card.get("image_url") or "").strip():
                    found["image_url"] = resolve_url((card.get("image_url") or "").strip())
                found["selected_rarity"] = (card.get("selected_rarity") or found.get("selected_rarity") or "").strip().upper()
                found["selected_rarity_key"] = (card.get("selected_rarity_key") or found.get("selected_rarity_key") or "").strip()
                if int(found.get("qty", 0)) >= int(found.get("max_per_card", max_per_card)):
                    return f"이 카드는 최대 {found.get('max_per_card', max_per_card)}장까지 가능합니다."
                found["qty"] = int(found.get("qty", 0)) + 1
                return None

            entries.append(
                {
                    "print_id": card_id,
                    "card_number": (card.get("card_number") or "").strip(),
                    "name": (card.get("name_ko") or card.get("name_ja") or "(이름 없음)").strip(),
                    "image_url": resolve_url((card.get("image_url") or "").strip()),
                    "rarity": (card.get("rarity") or "").strip().upper(),
                    "selected_rarity": (card.get("selected_rarity") or "").strip().upper(),
                    "selected_rarity_key": (card.get("selected_rarity_key") or "").strip(),
                    "is_oshi": is_oshi_flag,
                    "is_yell": is_yell_flag,
                    "max_per_card": max_per_card,
                    "card_type": extract_card_type(card.get("card_type") or "", card.get("ja_text") or ""),
                    "color": (card.get("color") or "").strip(),
                    "qty": 1,
                }
            )
            return None

        def decrease_entry_qty(entry: dict) -> None:
            pid = int(entry.get("print_id") or 0)
            target = next((x for x in deck_editor_state["entries"] if int(x.get("print_id") or 0) == pid), None)
            if not target:
                return
            target["qty"] = max(0, int(target.get("qty", 0)) - 1)
            deck_editor_state["entries"] = [x for x in deck_editor_state["entries"] if int(x.get("qty", 0)) > 0]

        def increase_entry_qty(entry: dict) -> str | None:
            pid = int(entry.get("print_id") or 0)
            target = next((x for x in deck_editor_state["entries"] if int(x.get("print_id") or 0) == pid), None)
            if not target:
                return None
            qty = int(target.get("qty", 0))
            max_per_card = int(target.get("max_per_card", 4))
            if qty >= max_per_card:
                return f"이 카드는 최대 {max_per_card}장까지 가능합니다."
            count_error = next_deck_count_error(bool(target.get("is_oshi")), bool(target.get("is_yell")), deck_editor_state["entries"])
            if count_error:
                return count_error
            target["qty"] = qty + 1
            return None

        def open_deck_list_screen() -> None:
            deck_screen_state["name"] = "deck_list"
            deck_editor_state["title"] = ""
            deck_editor_state["entries"] = []
            build_layout(force=True)
            page.update()

        def open_deck_editor(deck_id: int | None = None) -> None:
            deck_screen_state["name"] = "deck_editor"
            deck_screen_state["deck_id"] = deck_id
            if deck_id is None:
                deck_editor_state["title"] = "새 덱"
                deck_editor_state["entries"] = []
            else:
                decks = load_decks()
                deck = next((d for d in decks if int(d.get("id", -1)) == int(deck_id)), None)
                if deck:
                    deck_editor_state["title"] = deck.get("title") or "덱"
                    deck_editor_state["entries"] = rebuild_deck_entries_for_rules([dict(x) for x in (deck.get("entries") or [])])
            build_layout(force=True)
            page.update()

        def append_log(s: str) -> None:
            print(s, flush=True)

        toast_text = ft.Text(
            "",
            size=14,
            weight=ft.FontWeight.W_600,
            color=COLORS.WHITE,
            text_align=ft.TextAlign.CENTER,
        )
        toast_card = ft.Container(
            content=toast_text,
            padding=ft.padding.symmetric(horizontal=18, vertical=10),
            bgcolor=with_opacity(0.88, COLORS.BLACK),
            border=ft.border.all(1, with_opacity(0.12, COLORS.WHITE)),
            border_radius=18,
            shadow=[
                ft.BoxShadow(
                    blur_radius=18,
                    color=with_opacity(0.35, COLORS.BLACK),
                    offset=ft.Offset(0, 6),
                )
            ],
        )
        toast_host = ft.Container(
            content=toast_card,
            alignment=ALIGN_CENTER,
            expand=True,
            visible=False,
        )
        page.overlay.append(ft.TransparentPointer(content=toast_host, expand=True))
        page.update()

        toast_state = {"seq": 0, "message": None}

        def invalidate_db_health_cache() -> None:
            db_health_cache["path"] = None
            db_health_cache["value"] = None
            db_health_cache["checked_at"] = 0.0

        def needs_db_update() -> bool:
            path = (tf_db.value or "").strip()
            now = time.monotonic()
            if (
                db_health_cache["path"] == path
                and db_health_cache["value"] is not None
                and now - db_health_cache["checked_at"] < DB_HEALTH_CACHE_TTL
            ):
                return bool(db_health_cache["value"])
            if not path:
                db_health_cache.update({"path": path, "value": True, "checked_at": now})
                return True
            try:
                p = Path(path)
                if not p.exists() or not p.is_file() or p.stat().st_size == 0:
                    db_health_cache.update({"path": path, "value": True, "checked_at": now})
                    return True
            except Exception:
                db_health_cache.update({"path": path, "value": True, "checked_at": now})
                return True
            try:
                conn = sqlite3.connect(path)
                try:
                    validate_app_schema(conn)
                    row = conn.execute(
                        "SELECT 1 FROM sqlite_master WHERE type='table' AND name='prints'"
                    ).fetchone()
                    if not row:
                        db_health_cache.update({"path": path, "value": True, "checked_at": now})
                        return True
                    has_rows = conn.execute("SELECT 1 FROM prints LIMIT 1").fetchone()
                    value = has_rows is None
                    db_health_cache.update(
                        {"path": path, "value": value, "checked_at": now}
                    )
                    return value
                finally:
                    conn.close()
            except Exception:
                db_health_cache.update({"path": path, "value": True, "checked_at": now})
                return True

        def show_toast(
            message: str,
            persist: bool = False,
            duration_ms: int | None = None,
            restore_missing_after: bool = False,
        ) -> None:
            if (
                toast_state["message"] == message
                and persist
                and duration_ms is None
            ):
                return

            toast_state["seq"] += 1
            seq = toast_state["seq"]
            toast_state["message"] = message

            toast_text.value = message
            toast_host.visible = True
            if toast_host.page is None:
                page.update()
            if toast_host.page is not None:
                toast_host.update()

            if duration_ms is not None and duration_ms > 0:
                async def _after_hide(
                    token: int,
                    delay_ms: int,
                    should_restore_missing: bool,
                    keep_persist: bool,
                ) -> None:
                    await asyncio.sleep(delay_ms / 1000.0)
                    if toast_state["seq"] != token:
                        return
                    if keep_persist:
                        return
                    toast_host.visible = False
                    if should_restore_missing and needs_db_update():
                        show_toast(DB_MISSING_TOAST, persist=True)
                    page.update()

                page.run_task(
                    _after_hide,
                    seq,
                    duration_ms,
                    restore_missing_after,
                    persist,
                )

        def format_iso_date(value: str | None) -> str | None:
            raw = (value or "").strip()
            if not raw:
                return None
            if raw.endswith("Z"):
                raw = raw[:-1] + "+00:00"
            try:
                dt = datetime.fromisoformat(raw)
            except Exception:
                return None
            if dt.tzinfo is None:
                dt = dt.replace(tzinfo=timezone.utc)
            return dt.astimezone(timezone.utc).date().isoformat()

        def local_db_date(path_value: str) -> str | None:
            path = (path_value or "").strip()
            if not path:
                return None
            try:
                p = Path(path)
                if not p.exists() or not p.is_file() or p.stat().st_size == 0:
                    return None
                conn = sqlite3.connect(str(p))
                try:
                    has_meta = conn.execute(
                        "SELECT 1 FROM sqlite_master WHERE type='table' AND name='meta'"
                    ).fetchone()
                    if has_meta:
                        for key in (
                            "release_asset_updated_at",
                            "release_published_at",
                            "release_created_at",
                        ):
                            row = conn.execute(
                                "SELECT value FROM meta WHERE key=?",
                                (key,),
                            ).fetchone()
                            if row and row[0]:
                                normalized = format_iso_date(str(row[0]))
                                if normalized:
                                    return normalized

                    for table in ("prints", "card_texts_ko", "card_texts_ja"):
                        has_table = conn.execute(
                            "SELECT 1 FROM sqlite_master WHERE type='table' AND name=?",
                            (table,),
                        ).fetchone()
                        if not has_table:
                            continue
                        row = conn.execute(
                            f"SELECT MAX(updated_at) FROM {table} WHERE updated_at IS NOT NULL AND updated_at <> ''"
                        ).fetchone()
                        if row and row[0]:
                            normalized = format_iso_date(str(row[0]))
                            if normalized:
                                return normalized
                finally:
                    conn.close()

                ts = p.stat().st_mtime
                return datetime.fromtimestamp(ts, tz=timezone.utc).date().isoformat()
            except Exception:
                return None

        def setup_window_icon() -> None:
            ico_path, png_path = icon_paths(project_root)
            mobile_png_path = mobile_icon_path(project_root)

            def set_icon(path: Path) -> bool:
                try:
                    page.window.icon = str(path)
                    return True
                except Exception as ex:
                    append_log(f"[WARN] 앱 아이콘 설정 실패: {ex}")
                    return False

            def ensure_ico_from_png() -> bool:
                if not png_path.exists():
                    return False
                try:
                    if ico_path.exists() and ico_path.stat().st_mtime >= png_path.stat().st_mtime:
                        return True
                except Exception:
                    pass
                try:
                    from PIL import Image
                except Exception as ex:
                    append_log(f"[WARN] 앱 아이콘 변환 실패(PIL): {ex}")
                    return False
                try:
                    ico_path.parent.mkdir(parents=True, exist_ok=True)
                    img = Image.open(png_path)
                    if img.mode not in ("RGBA", "RGB"):
                        img = img.convert("RGBA")
                    sizes = [(256, 256), (128, 128), (64, 64), (48, 48), (32, 32), (16, 16)]
                    img.save(ico_path, format="ICO", sizes=sizes)
                    return True
                except Exception as ex:
                    append_log(f"[WARN] 앱 아이콘 변환 실패: {ex}")
                    return False

            is_windows = sys.platform.startswith("win")
            is_macos = sys.platform == "darwin"

            # Windows: prefer ICO; PNG can be ignored by the OS without error.
            if is_windows:
                if ico_path.exists() or ensure_ico_from_png():
                    if set_icon(ico_path):
                        return
                if png_path.exists():
                    set_icon(png_path)
                return

            # macOS: match mobile icon first.
            if is_macos:
                for candidate in (mobile_png_path, png_path, ico_path):
                    if candidate.exists() and set_icon(candidate):
                        return
                if ensure_ico_from_png():
                    set_icon(ico_path)
                return

            # Non-Windows: PNG first, ICO fallback.
            if png_path.exists() and set_icon(png_path):
                return
            if ico_path.exists() and set_icon(ico_path):
                return
            if ensure_ico_from_png():
                set_icon(ico_path)

        setup_window_icon()

        async def run_startup_checks_async() -> None:
            issues = await asyncio.to_thread(run_startup_checks, tf_db.value, data_root)
            for issue in issues:
                append_log(f"[WARN] {issue}")

        def get_conn() -> sqlite3.Connection:
            path = tf_db.value
            if not path or not path.strip():
                raise ValueError("DB 경로가 비어있습니다.")
            conn = getattr(thread_local, "conn", None)
            if (
                conn is None
                or getattr(thread_local, "epoch", -1) != conn_epoch["value"]
                or getattr(thread_local, "path", None) != path
            ):
                try:
                    if conn is not None:
                        clear_conn_cache(conn)
                        conn.close()
                except Exception:
                    pass
                conn = open_db(path)
                thread_local.conn = conn
                thread_local.epoch = conn_epoch["value"]
                thread_local.path = path
                if not _MULTI_WORD_TAGS:
                    load_multi_word_tags(conn)
            return conn

        def close_thread_conn() -> None:
            conn = getattr(thread_local, "conn", None)
            if conn is not None:
                try:
                    clear_conn_cache(conn)
                    conn.close()
                except Exception:
                    pass
            thread_local.conn = None
            thread_local.epoch = -1
            thread_local.path = None

        def set_image_for_card(
            card_number: str,
            image_url: str | None = None,
            *,
            image_variant: str = "",
            loading: bool = False,
            placeholder_text: str = "이미지 없음",
        ) -> None:
            image_path = local_image_path(data_root, card_number, image_variant) if card_number else None
            resolved = resolve_url((image_url or "").strip())
            img_container.content = build_image_widget(
                image_path if image_path and image_path.exists() else None,
                resolved,
                loading=loading and not (image_path and image_path.exists()),
                placeholder_text=placeholder_text,
            )
            page.update()

        def on_image_tap(e=None) -> None:
            if not selected_card_number["no"] and not (selected_image_url["url"] or "").strip():
                return
            image_zoom_state["enabled"] = not image_zoom_state["enabled"]
            set_image_for_card(
                selected_card_number["no"],
                selected_image_url["url"],
                image_variant=selected_image_variant["value"],
                placeholder_text="이미지 없음",
            )
            build_layout(force=True)
            page.update()

        def clear_image(placeholder_text: str = "이미지 없음") -> None:
            img_container.content = build_image_widget(None, placeholder_text=placeholder_text)
            page.update()

        async def download_selected_image(
            card_number: str,
            image_url: str,
            image_variant: str = "",
        ) -> None:
            dest = local_image_path(data_root, card_number, image_variant)
            try:
                append_log(f"[IMG] downloading: {card_number} -> {dest.name}")
                await asyncio.to_thread(download_image, image_url, dest)
                append_log("[IMG] done")
                if selected_card_number["no"] == card_number and selected_image_variant["value"] == image_variant:
                    set_image_for_card(card_number, image_url, image_variant=image_variant)
            except Exception as ex:
                append_log(f"[IMG][ERROR] {ex}")
                fallback_url = resolve_url((selected_fallback_image_url["url"] or "").strip())
                fallback_dest = local_image_path(data_root, card_number, "")
                if fallback_url and fallback_url != resolve_url((image_url or "").strip()):
                    try:
                        if not (fallback_dest.exists() and fallback_dest.stat().st_size > 0):
                            await asyncio.to_thread(download_image, fallback_url, fallback_dest)
                        if selected_card_number["no"] == card_number and selected_image_variant["value"] == image_variant:
                            set_image_for_card(card_number, fallback_url, image_variant="")
                            return
                    except Exception as fallback_ex:
                        append_log(f"[IMG][FALLBACK_ERROR] {fallback_ex}")
                elif image_variant and fallback_dest.exists() and fallback_dest.stat().st_size > 0:
                    if selected_card_number["no"] == card_number and selected_image_variant["value"] == image_variant:
                        set_image_for_card(card_number, fallback_url or image_url, image_variant="")
                        return
                if selected_card_number["no"] == card_number and selected_image_variant["value"] == image_variant:
                    clear_image("이미지 로딩 실패")
            finally:
                with download_lock:
                    downloading.discard((card_number, image_variant))
                page.update()

        def ensure_image_download(card_number: str, image_url: str, image_variant: str = "") -> None:
            if not card_number:
                clear_image()
                return

            resolved_url = resolve_url((image_url or "").strip())
            dest = local_image_path(data_root, card_number, image_variant)

            if dest.exists():
                if dest.stat().st_size > 0:
                    set_image_for_card(card_number, resolved_url, image_variant=image_variant)
                    return
                try:
                    dest.unlink()
                except OSError:
                    pass

            if not resolved_url:
                clear_image("이미지 URL 없음")
                return

            with download_lock:
                download_key = (card_number, image_variant)
                if download_key in downloading:
                    return
                downloading.add(download_key)

            page.run_task(download_selected_image, card_number, resolved_url, image_variant)

        def get_rarity_options(conn: sqlite3.Connection, card_number: str, fallback_image_url: str = "") -> list[dict]:
            return list_card_illustrations(conn, card_number, fallback_image_url=fallback_image_url)

        def rarity_label(option: dict) -> str:
            return (option.get("rarity") or "기본").strip() or "기본"

        def get_default_rarity_option(options: list[dict], fallback_image_url: str = "") -> dict:
            if options:
                return options[0]
            return {"option_key": "default", "rarity": "", "image_url": fallback_image_url, "is_default": 1}

        def select_search_rarity(option: dict, *, update_layout: bool = False) -> None:
            rarity = (option.get("rarity") or "").strip().upper()
            image_url = resolve_url((option.get("image_url") or "").strip())
            selected_rarity_state["value"] = rarity
            selected_rarity_state["selected_key"] = (option.get("option_key") or "").strip()
            selected_image_variant["value"] = rarity
            selected_image_url["url"] = image_url
            set_image_for_card(
                selected_card_number["no"],
                image_url,
                image_variant=rarity,
                loading=True,
                placeholder_text="이미지 없음",
            )
            ensure_image_download(selected_card_number["no"], image_url, rarity)
            if update_layout:
                build_layout(force=True)
            page.update()

        def build_search_rarity_selector() -> ft.Control:
            options = selected_rarity_state["options"]
            if len(options) <= 1:
                return ft.Container(height=0)

            current_key = (selected_rarity_state.get("selected_key") or "").strip()
            controls: list[ft.Control] = []
            for option in options:
                option_key = (option.get("option_key") or "").strip()
                label = rarity_label(option)
                is_active = option_key == current_key
                controls.append(
                    ft.Container(
                        content=ft.Text(
                            label,
                            size=13,
                            weight=ft.FontWeight.BOLD if is_active else ft.FontWeight.W_500,
                            color=COLORS.WHITE if is_active else COLORS.GREY_300,
                        ),
                        bgcolor=with_opacity(0.30, COLORS.BLUE_400) if is_active else with_opacity(0.09, COLORS.WHITE),
                        border=ft.border.all(1.5 if is_active else 1, COLORS.BLUE_400 if is_active else with_opacity(0.25, COLORS.WHITE)),
                        border_radius=10,
                        padding=ft.padding.symmetric(horizontal=14, vertical=7),
                        on_click=lambda e, _option=option: select_search_rarity(_option, update_layout=True),
                    )
                )

            return ft.Container(
                content=ft.Row(controls, scroll=ft.ScrollMode.AUTO, spacing=8),
                padding=ft.padding.only(bottom=2),
            )

        def _resolve_section_chip_style(text: str) -> tuple[str, str, str]:
            t = (text or "").strip()
            if t in ("아츠", "アーツ"):
                return (with_opacity(0.26, "#9E9E9E"), with_opacity(0.60, "#BDBDBD"), "#EEEEEE")
            if t in ("기프트", "ギフト"):
                return (with_opacity(0.32, "#2E7D32"), with_opacity(0.70, "#66BB6A"), "#A5D6A7")
            if t in ("콜라보 이펙트", "コラボエフェクト"):
                return (with_opacity(0.32, "#C62828"), with_opacity(0.70, "#EF5350"), "#FFCDD2")
            if t in ("블룸 이펙트", "ブルームエフェクト"):
                return (with_opacity(0.32, "#1565C0"), with_opacity(0.70, "#42A5F5"), "#90CAF9")
            if t in ("SP 오시 스킬", "SP推しスキル"):
                return (with_opacity(0.32, "#EF6C00"), with_opacity(0.70, "#FFA726"), "#FFCC80")
            if t in ("오시 스테이지 스킬", "推しステージスキル"):
                return (with_opacity(0.32, "#7B1FA2"), with_opacity(0.70, "#AB47BC"), "#CE93D8")
            if t in ("오시 스킬", "推しスキル"):
                return (with_opacity(0.32, "#AD1457"), with_opacity(0.70, "#EC407A"), "#F48FB1")
            if t in ("엑스트라", "エクストラ"):
                return (with_opacity(0.32, "#4527A0"), with_opacity(0.70, "#7E57C2"), "#B39DDB")
            if t.startswith("서포트") or t.startswith("サポート"):
                return (with_opacity(0.32, "#00695C"), with_opacity(0.70, "#26A69A"), "#80CBC4")
            if t in ("태그", "タグ"):
                return (with_opacity(0.28, "#0277BD"), with_opacity(0.65, "#29B6F6"), "#81D4FA")
            return (
                with_opacity(0.18, COLORS.BLUE_GREY_700),
                with_opacity(0.40, COLORS.BLUE_GREY_200),
                COLORS.WHITE,
            )

        def build_section_chip(text: str) -> ft.Control:
            bg, border_col, fg = _resolve_section_chip_style(text)
            return ft.Container(
                content=ft.Text(text, weight=ft.FontWeight.BOLD, size=12, color=fg),
                bgcolor=bg,
                padding=ft.padding.symmetric(horizontal=10, vertical=4),
                border_radius=8,
                border=ft.border.all(1, border_col),
            )

        def build_detail_line(line: str) -> ft.Control:
            if line in SECTION_LABELS:
                return build_section_chip(line)

            for label in SECTION_LABELS_SORTED:
                if line.startswith(label) and len(line) > len(label) and line[len(label)] in (" ", ":", "：", "[", "(", "【"):
                    rest = line[len(label):].strip()
                    if not rest:
                        return build_section_chip(label)
                    return ft.Column(
                        controls=[
                            build_section_chip(label),
                            ft.Text(rest),
                        ],
                        spacing=4,
                        tight=True,
                    )
            return ft.Text(line)

        def sanitize_detail_line(line: str) -> str:
            no_html = HTML_TAG_RE.sub(" ", line)
            no_width = WIDTH_ARTIFACT_RE.sub(" ", no_html)
            trimmed = no_width.strip()
            return DETAIL_PREFIX_RE.sub("", trimmed).strip()

        def append_detail_lines(text: str, *, lang: str | None = None) -> None:
            payload = text or ""
            if lang == "ko":
                payload = prettify_ko_detail_text(payload)
            elif lang == "ja":
                payload = prettify_ja_detail_text(payload)

            lines = [sanitize_detail_line(ln) for ln in payload.splitlines()]
            for line in lines:
                if line:
                    detail_lv.controls.append(build_detail_line(line))

        def render_detail() -> None:
            detail_lv.controls.clear()
            ko = (detail_texts["ko"] or "").strip()
            ja = (detail_texts["ja"] or "").strip()

            if ko:
                detail_lv.controls.append(build_section_chip("한국어"))
                append_detail_lines(ko, lang="ko")
            elif ja:
                detail_lv.controls.append(build_section_chip("일본어 원문"))
                append_detail_lines(ja, lang="ja")
            else:
                detail_lv.controls.append(ft.Text("(본문 없음)"))

            page.update()

        def set_detail_text(ko_text: str | None, ja_text: str | None = None) -> None:
            detail_texts["ko"] = (ko_text or "")
            detail_texts["ja"] = (ja_text or "")
            render_detail()

        def clear_selection() -> None:
            selected_print_id["id"] = None
            selected_card_number["no"] = ""
            selected_card_name["value"] = ""
            selected_image_url["url"] = ""
            selected_image_variant["value"] = ""
            selected_rarity_state["value"] = ""
            selected_rarity_state["selected_key"] = ""
            selected_rarity_state["options"] = []
            image_zoom_state["enabled"] = False
            set_detail_text("")
            clear_image("카드를 검색 후 선택하면 이미지가 표시됩니다.")
            try:
                build_layout(force=True)
            except Exception as ex:
                layout_state["size"] = None
                append_log(f"[ERROR] 화면 구성 실패: {ex}")
                page.controls.clear()
                page.add(ft.Text(f"화면 구성 실패: {ex}", color=COLORS.RED_300))

        def render_result_list() -> None:
            lv.controls.clear()
            rows = results_state["rows"]
            if not rows:
                lv.controls.append(
                    ft.Container(
                        content=ft.Text("검색 결과가 없습니다.", color=COLORS.GREY_400),
                        padding=ft.padding.symmetric(horizontal=12, vertical=10),
                    )
                )
                return

            for row in rows:
                pid = row["print_id"]
                card_number = (row.get("card_number") or "").strip()
                name_ko = (row.get("name_ko") or "").strip()
                name_ja = (row.get("name_ja") or "").strip()
                display_name = name_ko or name_ja or "(이름 없음)"
                is_selected = selected_print_id["id"] == pid

                if is_mobile_layout():
                    num_chip = ft.Container(
                        content=ft.Text(card_number, size=10),
                        bgcolor=with_opacity(0.30 if is_selected else 0.18, COLORS.BLUE_GREY_700),
                        padding=ft.padding.symmetric(horizontal=6, vertical=2),
                        border_radius=8,
                    ) if card_number else ft.Container(width=0)
                    accent_bar = ft.Container(width=3, bgcolor=COLORS.BLUE_400) if is_selected else ft.Container(width=0)
                    lv.controls.append(
                        ft.Container(
                            content=ft.Row([accent_bar, num_chip, ft.Text(display_name, expand=True, weight=ft.FontWeight.BOLD if is_selected else ft.FontWeight.NORMAL)], spacing=6),
                            bgcolor=with_opacity(0.22, COLORS.BLUE_GREY_700) if is_selected else None,
                            padding=ft.padding.only(left=0 if is_selected else 10, right=10, top=6, bottom=6),
                            border_radius=6,
                            on_click=lambda e, _pid=pid: show_detail(_pid, close_mobile_dropdown=True),
                        )
                    )
                else:
                    title = f"{card_number} | {display_name}" if card_number else display_name
                    lv.controls.append(
                        ft.ListTile(
                            title=ft.Text(title),
                            selected=is_selected,
                            selected_tile_color=with_opacity(0.22, COLORS.BLUE_GREY_700),
                            selected_color=COLORS.WHITE,
                            dense=True,
                            on_click=lambda e, _pid=pid: show_detail(_pid),
                        )
                    )

        def record_recent_card(pid: int, card_number: str, name: str) -> None:
            if not pid:
                return
            recent_cards_state[:] = [item for item in recent_cards_state if int(item.get("print_id") or 0) != int(pid)]
            recent_cards_state.insert(0, {"print_id": int(pid), "card_number": card_number, "name": name})
            if len(recent_cards_state) > 8:
                del recent_cards_state[8:]

        def show_detail(pid: int, *, close_mobile_dropdown: bool = False) -> None:
            selected_print_id["id"] = pid
            if close_mobile_dropdown:
                mobile_dropdown_state["open"] = False
            render_result_list()

            try:
                conn = get_conn()
                brief = get_print_brief(conn, pid) or {}
                card_number = (brief.get("card_number") or "").strip()
                display_name = (brief.get("name_ko") or brief.get("name_ja") or card_number).strip()
                selected_card_number["no"] = card_number
                selected_card_name["value"] = display_name
                record_recent_card(pid, card_number, display_name)
                fallback_raw = (brief.get("image_url") or "").strip()
                selected_fallback_image_url["url"] = resolve_url(fallback_raw)
                rarity_options = get_rarity_options(conn, selected_card_number["no"], fallback_raw)
                selected_rarity_state["options"] = rarity_options
                default_option = get_default_rarity_option(rarity_options, fallback_raw)
                selected_rarity_state["value"] = (default_option.get("rarity") or "").strip().upper()
                selected_rarity_state["selected_key"] = (default_option.get("option_key") or "").strip()
                selected_image_variant["value"] = selected_rarity_state["value"]
                selected_image_url["url"] = resolve_url((default_option.get("image_url") or "").strip())
                image_zoom_state["enabled"] = False
                build_layout(force=True)

                if selected_card_number["no"]:
                    set_image_for_card(
                        selected_card_number["no"],
                        selected_image_url["url"],
                        image_variant=selected_image_variant["value"],
                        loading=True,
                        placeholder_text="이미지 없음",
                    )
                    ensure_image_download(
                        selected_card_number["no"],
                        selected_image_url["url"],
                        selected_image_variant["value"],
                    )
                else:
                    clear_image("이미지 없음")

                card = load_card_detail(conn, pid)
                ko_text = (card.get("ko_text", "") if card else "")
                ja_text = (card.get("ja_text", "") if card else "")
                # Strip duplicate card name from start of effect_text
                ko_name = (card.get("ko_name", "") if card else "").strip()
                ko_name = ko_name.strip(" -\u2013\u2014\u2015\u30fc")
                if ko_name and ko_text.lstrip().startswith(ko_name):
                    ko_text = ko_text.lstrip()[len(ko_name):].lstrip()
                set_detail_text(ko_text, ja_text)

            except Exception as ex:
                set_detail_text(f"[ERROR] 상세 로드 실패: {ex}")
                clear_image("이미지 로딩 실패")

            page.update()

        def refresh_list() -> None:
            query = (tf_search.value or "").strip()
            results_state["rows"] = []
            selected_print_id["id"] = None

            if not query:
                try:
                    conn = get_conn()
                    results_state["rows"] = list_cards(conn, limit=180)
                    render_result_list()
                    clear_selection()
                except Exception as ex:
                    message = f"초기 목록 로드 실패: {ex}"
                    append_log(f"[ERROR] {message}")
                    update_status.value = message
                    update_status.visible = True
                    update_status.color = COLORS.RED_300
                    render_result_list()
                    clear_selection()
                page.update()
                return

            if needs_db_update():
                append_log("[INFO] DB가 없거나 손상되어 검색 불가. 메뉴에서 DB 수동갱신을 실행하세요.")
                show_toast(DB_MISSING_TOAST, persist=True)
                render_result_list()
                clear_selection()
                page.update()
                return

            try:
                conn = get_conn()
                if search_mode_state["value"] == SEARCH_MODE_EXACT:
                    results_state["rows"] = query_exact(conn, query)
                else:
                    results_state["rows"] = query_suggest(conn, query)
                # 검색 시에는 목록만 노출하고, 상세는 목록에서 카드를 직접 선택해야 표시합니다.
                render_result_list()
                clear_selection()
                build_layout(force=True)
            except Exception as ex:
                message = f"검색 실패: {ex}"
                append_log(f"[ERROR] {message}")
                update_status.value = message
                update_status.visible = True
                update_status.color = COLORS.RED_300
                render_result_list()
                clear_selection()

            page.update()

        def on_search_change(e) -> None:
            if (tf_search.value or "").strip():
                mobile_dropdown_state["open"] = True
            else:
                mobile_dropdown_state["open"] = False
            refresh_list()

        tf_search.on_change = on_search_change
        tf_search.on_submit = on_search_change

        def on_search_mode_change(e) -> None:
            selected_mode = (
                (getattr(e, "data", None) if e is not None else None)
                or (getattr(getattr(e, "control", None), "value", None) if e is not None else None)
                or search_mode_group.value
                or SEARCH_MODE_PARTIAL
            ).strip()
            if selected_mode not in (SEARCH_MODE_PARTIAL, SEARCH_MODE_EXACT):
                selected_mode = SEARCH_MODE_PARTIAL
            if search_mode_state["value"] == selected_mode:
                return
            search_mode_state["value"] = selected_mode
            show_toast(
                "검색 모드: 정확 일치(태그/카드번호/이름)"
                if selected_mode == SEARCH_MODE_EXACT
                else "검색 모드: 일부 일치",
                duration_ms=1300,
            )
            refresh_list()

        def on_db_change(e) -> None:
            invalidate_db_health_cache()
            update_prompt_state["last_marker"] = None

        tf_db.on_change = on_db_change

        def set_update_running(running: bool) -> None:
            update_state["running"] = running
            btn_menu.disabled = running
            btn_manual_update.disabled = running
            tf_search.disabled = running
            tf_db.disabled = running
            update_progress.visible = running

        def set_update_status(message: str = "", is_error: bool = False) -> None:
            text = (message or "").strip()
            update_status.value = text
            update_status.visible = bool(text)
            update_status.color = COLORS.RED_300 if is_error else COLORS.GREEN_300

        def run_update_pipeline_blocking(dbp: str) -> None:
            for line in run_update_and_refine(dbp):
                append_log(line)

        async def do_update_async() -> None:
            if update_state["running"]:
                return

            dbp = (tf_db.value or "").strip()
            if not dbp:
                set_update_status("DB 경로가 비어 있습니다.", is_error=True)
                show_toast("DB 경로가 비어 있습니다.", duration_ms=3000)
                page.update()
                return

            try:
                set_update_running(True)
                set_update_status("DB 갱신 중...")
                show_toast(DB_UPDATING_TOAST, persist=True)
                page.update()

                append_log("[START] DB 갱신")
                await asyncio.to_thread(run_update_pipeline_blocking, dbp)
                append_log("[DONE] DB 갱신")

                conn_epoch["value"] += 1
                close_thread_conn()
                invalidate_db_health_cache()
                _MULTI_WORD_TAGS.clear()

                set_update_status("DB 갱신 완료")
                show_toast(
                    DB_UPDATED_TOAST,
                    duration_ms=3000,
                    restore_missing_after=True,
                )
                refresh_list()
            except Exception as ex:
                message = f"DB 갱신 실패: {ex}"
                append_log(f"[ERROR] {message}")
                set_update_status(message, is_error=True)
                show_toast(message, duration_ms=4000, restore_missing_after=True)
                if needs_db_update():
                    show_toast(DB_MISSING_TOAST, persist=True)
            finally:
                set_update_running(False)
                page.update()

        search_mode_group = ft.RadioGroup(
            value=search_mode_state["value"],
            on_change=on_search_mode_change,
            content=ft.Column(
                [
                    ft.Radio(
                        value=SEARCH_MODE_PARTIAL,
                        label="일부 일치 검색 (기본)",
                    ),
                    ft.Radio(
                        value=SEARCH_MODE_EXACT,
                        label="정확 검색",
                    ),
                ],
                tight=True,
                spacing=4,
            ),
        )

        db_update_dialog = ft.AlertDialog(modal=True)
        btn_manual_update = ft.ElevatedButton(
            "DB 수동갱신",
            icon=ICONS.SYNC,
        )
        menu_panel = ft.NavigationDrawer(
            controls=[
                ft.Container(
                    content=ft.Row(
                        [
                            ft.Text("메뉴", weight=ft.FontWeight.W_700),
                        ],
                        alignment=ft.MainAxisAlignment.SPACE_BETWEEN,
                    ),
                    padding=ft.padding.only(left=16, right=16, top=14, bottom=4),
                ),
                ft.Container(
                    content=btn_manual_update,
                    padding=ft.padding.symmetric(horizontal=12, vertical=6),
                ),
                ft.Divider(height=8),
                ft.Container(
                    content=ft.Text("DB 검색 옵션", weight=ft.FontWeight.W_600),
                    padding=ft.padding.only(left=16, right=16, top=4, bottom=2),
                ),
                ft.Container(
                    content=search_mode_group,
                    padding=ft.padding.symmetric(horizontal=16, vertical=4),
                ),
            ],
        )
        page.end_drawer = menu_panel

        async def close_menu_panel_async() -> None:
            try:
                await page.close_end_drawer()
            except Exception:
                pass

        async def open_menu_panel_async() -> None:
            if update_state["running"]:
                return
            search_mode_group.value = search_mode_state["value"]
            page.update()
            try:
                await page.show_end_drawer()
            except Exception as ex:
                append_log(f"[ERROR] 메뉴 패널 열기 실패: {ex}")

        async def run_manual_update_from_panel_async() -> None:
            await close_menu_panel_async()
            await do_update_async()

        def on_manual_update_click(e=None) -> None:
            page.run_task(run_manual_update_from_panel_async)

        btn_manual_update.on_click = on_manual_update_click

        def close_db_update_dialog(e=None) -> None:
            if db_update_dialog.open:
                page.pop_dialog()

        def on_db_update_confirm(e=None) -> None:
            close_db_update_dialog()
            page.run_task(do_update_async)

        def open_db_update_dialog(local_date_value: str | None, remote_date_value: str) -> None:
            local_label = local_date_value or "없음"
            db_update_dialog.title = ft.Text("DB 업데이트")
            db_update_dialog.content = ft.Column(
                [
                    ft.Text("DB 업데이트가 있습니다. 업데이트 하시겠습니까?"),
                    ft.Text(f"로컬 DB 날짜: {local_label}", size=12, color=COLORS.GREY_400),
                    ft.Text(f"GitHub DB 날짜: {remote_date_value}", size=12, color=COLORS.GREY_400),
                ],
                tight=True,
                spacing=6,
            )
            db_update_dialog.actions = [
                ft.TextButton("나중에", on_click=close_db_update_dialog),
                ft.ElevatedButton("업데이트", on_click=on_db_update_confirm),
            ]
            db_update_dialog.actions_alignment = ft.MainAxisAlignment.END
            if db_update_dialog.open:
                return
            page.show_dialog(db_update_dialog)

        async def check_remote_db_update_async() -> None:
            if update_state["running"]:
                return

            dbp = (tf_db.value or "").strip()
            if not dbp:
                return

            def _resolve_dates(path_value: str) -> tuple[str | None, str | None, bool, str | None]:
                hash_check = check_db_hash_update_needed(path_value)
                if bool(hash_check.get("needs_update")):
                    marker = f"hash:{(hash_check.get('remote_hash') or '').strip().lower()}"
                    return None, None, True, marker

                local_date_value = local_db_date(path_value)
                info = get_latest_release_db_info()
                if not info:
                    return local_date_value, None, False, None
                remote_date_value = format_iso_date(
                    info.get("asset_updated_at")
                    or info.get("published_at")
                    or info.get("created_at")
                )
                marker = "date:" + "|".join(
                    [
                        str(info.get("tag") or "").strip(),
                        str(info.get("asset_digest") or "").strip().lower(),
                        str(info.get("asset_updated_at") or "").strip(),
                        str(info.get("published_at") or "").strip(),
                        str(info.get("created_at") or "").strip(),
                    ]
                )
                return local_date_value, remote_date_value, False, marker

            local_date_value, remote_date_value, auto_update_needed, marker = await asyncio.to_thread(_resolve_dates, dbp)
            if marker and marker == update_prompt_state["last_marker"]:
                return

            if auto_update_needed:
                update_prompt_state["last_marker"] = marker
                show_toast("DB 해시 변경 감지: 자동 업데이트를 시작합니다.", duration_ms=2200)
                await do_update_async()
                return
            if not remote_date_value:
                return
            if local_date_value == remote_date_value:
                return

            update_prompt_state["last_marker"] = marker
            open_db_update_dialog(local_date_value, remote_date_value)

        async def monitor_remote_db_updates_async() -> None:
            while True:
                try:
                    await check_remote_db_update_async()
                except Exception as ex:
                    append_log(f"[WARN] 원격 DB 업데이트 확인 실패: {ex}")
                await asyncio.sleep(REMOTE_DB_CHECK_INTERVAL_SECONDS)

        def on_menu_click(e=None) -> None:
            if is_mobile_layout():
                deck_screen_state["name"] = "menu"
                build_layout(force=True)
                page.update()
                return
            if sys.platform != "darwin":
                return
            page.run_task(open_menu_panel_async)

        btn_menu.on_click = on_menu_click

        async def run_ocr_scan_async() -> None:
            if update_state["running"]:
                return
            if needs_db_update():
                show_toast(DB_MISSING_TOAST, persist=True)
                return

            picked_path: str | None = None
            try:
                files = await ocr_file_picker.pick_files(
                    dialog_title="카드 이미지 선택 (OCR)",
                    allowed_extensions=["png", "jpg", "jpeg", "webp", "bmp"],
                    allow_multiple=False,
                )
                if files and getattr(files[0], "path", None):
                    picked_path = str(files[0].path)
            except Exception:
                picked_path = None

            if not picked_path:
                def _tk_pick() -> str:
                    try:
                        import tkinter as tk
                        from tkinter import filedialog

                        root = tk.Tk()
                        root.withdraw()
                        try:
                            return filedialog.askopenfilename(
                                title="카드 이미지 선택 (OCR)",
                                filetypes=[("Image files", "*.png *.jpg *.jpeg *.webp *.bmp"), ("All files", "*.*")],
                            ) or ""
                        finally:
                            root.destroy()
                    except Exception:
                        return ""

                picked_path = await asyncio.to_thread(_tk_pick)

            if not picked_path:
                return

            show_toast("카드 이미지 OCR 인식 중...", duration_ms=1500)
            dbp = (tf_db.value or "").strip()

            def _scan_and_match(img_path: str, db_file_path: str) -> tuple[str, dict | None]:
                raw_ocr = recognize_text_from_image(img_path)
                if not raw_ocr:
                    return "", None
                conn = open_db(db_file_path)
                try:
                    matched_row = resolve_card_from_ocr_text(conn, raw_ocr, allow_name_fallback=True)
                    return raw_ocr, matched_row
                finally:
                    conn.close()

            raw_text, matched = await asyncio.to_thread(_scan_and_match, picked_path, dbp)
            if not matched:
                msg = (
                    "이미지의 카드를 인식하지 못했습니다. 카드번호가 선명한 이미지를 선택해 주세요."
                    if raw_text
                    else "이미지에서 텍스트를 읽지 못했습니다. (로컬 OCR 엔진 또는 카드번호 파일명 확인)"
                )
                show_toast(msg, duration_ms=3000)
                return

            card_no = str(matched.get("card_number") or "").strip()
            pid = int(matched.get("print_id") or 0)
            display_name = str(matched.get("name_ko") or matched.get("name_ja") or card_no).strip()
            tf_search.value = card_no
            search_mode_state["value"] = SEARCH_MODE_EXACT
            deck_screen_state["name"] = "main"
            tablet_tab_state["tab"] = 0
            mobile_dropdown_state["open"] = False
            image_panel_state["collapsed"] = False
            results_state["rows"] = [matched]
            render_results_list([matched])
            show_detail(pid, close_mobile_dropdown=True)
            build_layout(force=True)
            page.update()
            show_toast(f"카드 인식: {card_no} ({display_name})", duration_ms=2400)

        btn_ocr.on_click = lambda e: page.run_task(run_ocr_scan_async)

        # --- first-run: 초기 렌더 속도를 위해 DB open/init은 지연 ---
        if not db_exists(tf_db.value):
            if not tf_db.value or not tf_db.value.strip():
                append_log("[WARN] DB 경로가 비어있습니다. 상단 DB 경로를 지정해주세요.")
            else:
                append_log("[INFO] DB 파일이 없습니다.")
                append_log("[INFO] 메뉴의 'DB 수동갱신'으로 GitHub Releases 최신 DB를 내려받습니다.")

        # --- Layout ---
        layout_state = {"mobile": None, "tablet": None, "size": (0, 0)}

        def image_toggle_label() -> str:
            return "이미지 펼치기" if image_panel_state["collapsed"] else "이미지 접기"

        def image_section_header_mobile() -> ft.Control:
            return ft.Row(
                [
                    ft.Column(
                        [
                            ft.Text("이미지", weight=ft.FontWeight.BOLD, size=13),
                            ft.Divider(height=1, thickness=1),
                        ],
                        spacing=2,
                        expand=True,
                    ),
                    ft.IconButton(
                        icon=ICONS.EXPAND_LESS if not image_panel_state["collapsed"] else ICONS.EXPAND_MORE,
                        tooltip=image_toggle_label(),
                        on_click=toggle_image_panel,
                    ),
                ],
                alignment=ft.MainAxisAlignment.SPACE_BETWEEN,
                vertical_alignment=ft.CrossAxisAlignment.CENTER,
            )

        def has_selected_card() -> bool:
            return bool((selected_card_number["no"] or "").strip())

        def toggle_image_panel(e=None) -> None:
            image_panel_state["collapsed"] = not image_panel_state["collapsed"]
            if image_panel_state["collapsed"]:
                image_zoom_state["enabled"] = False
            build_layout(force=True)
            page.update()

        def is_android_tablet() -> bool:
            platform = getattr(page, "platform", None)
            is_android = False
            if platform is not None:
                if hasattr(ft, "PagePlatform") and platform == ft.PagePlatform.ANDROID:
                    is_android = True
                elif isinstance(platform, str) and platform.lower() == "android":
                    is_android = True

            user_agent = (getattr(page, "client_user_agent", "") or "").lower()
            ua_android = "android" in user_agent
            ua_mobile = "mobile" in user_agent
            ua_tablet_hint = "tablet" in user_agent or (ua_android and not ua_mobile)

            width, height = get_view_size()
            min_dim = min([dim for dim in (width, height) if dim]) if width or height else 0
            size_tablet_hint = min_dim >= 600

            return (is_android or ua_android) and (ua_tablet_hint or size_tablet_hint)

        def is_mobile_layout() -> bool:
            width, _ = get_view_size()
            if width <= 0:
                # 초기 사이즈가 아직 확정되지 않은 모바일 환경은 플랫폼 정보로 우선 판정.
                return is_mobile_platform() and not is_android_tablet()
            return bool(width) and width < 900 and not is_android_tablet()

        def is_tablet_layout() -> bool:
            width, height = get_view_size()
            if width <= 0 or height <= 0:
                return is_android_tablet()
            # landscape tablet: wide AND in tablet form factor
            return width >= 900 and height >= 500 and (
                is_android_tablet() or (width / max(height, 1) >= 1.2)
            )

        def grouped_deck_entries(entries: list[dict]) -> list[dict]:
            grouped: dict[int, dict] = {}
            for entry in entries:
                pid = int(entry.get("print_id") or 0)
                if pid not in grouped:
                    grouped[pid] = dict(entry)
                else:
                    grouped[pid]["qty"] = int(grouped[pid].get("qty", 0)) + int(entry.get("qty", 0))
            return sorted(grouped.values(), key=lambda x: (x.get("card_number") or "", x.get("name") or ""))

        def render_deck_list_screen() -> ft.Control:
            decks = load_decks()
            items: list[ft.Control] = []
            for deck in decks:
                entries = grouped_deck_entries(deck.get("entries") or [])
                preview = ft.Column(
                    [
                        ft.Row(
                            [
                                ft.Image(src=(e.get("image_url") or ""), width=48, height=68, fit=IMAGE_FIT_COVER),
                                ft.Text(f"x {int(e.get('qty', 0))}"),
                            ],
                            spacing=8,
                        )
                        for e in entries[:5]
                    ],
                    spacing=6,
                )
                items.append(
                    ft.Container(
                        content=ft.Column(
                            [
                                ft.Text(deck.get("title") or "덱", weight=ft.FontWeight.BOLD),
                                preview,
                            ],
                            spacing=8,
                        ),
                        border=ft.border.all(1, with_opacity(0.15, COLORS.WHITE)),
                        border_radius=10,
                        padding=10,
                        on_click=lambda e, _id=deck.get("id"): open_deck_editor(int(_id)),
                    )
                )
            return ft.SafeArea(
                content=ft.Container(
                    content=ft.Column(
                        [
                            ft.Row(
                                [
                                    ft.TextButton("뒤로", on_click=lambda e: (deck_screen_state.update({"name": "main"}), build_layout(True), page.update())),
                                    ft.Text("덱 리스트", weight=ft.FontWeight.BOLD),
                                    ft.IconButton(icon=ICONS.ADD, on_click=lambda e: open_deck_editor(None)),
                                ],
                                alignment=ft.MainAxisAlignment.SPACE_BETWEEN,
                            ),
                            ft.Column(items or [ft.Text("저장된 덱이 없습니다.")], scroll=ft.ScrollMode.AUTO, expand=True),
                        ],
                        expand=True,
                    ),
                    padding=10,
                ),
                expand=True,
            )

        def open_card_pick_dialog() -> None:
            if needs_db_update():
                show_toast(DB_MISSING_TOAST, persist=True)
                return
            try:
                conn = get_conn()
                deck_cards_state["rows"] = list_cards_for_deck(conn, limit=5000)
            except Exception as ex:
                show_toast(f"카드 목록 로드 실패: {ex}", duration_ms=2000)
                return

            search = ft.TextField(label="카드 검색", value=deck_search_state["query"], on_change=lambda e: refresh_dialog())
            body = ft.Column(scroll=ft.ScrollMode.AUTO, height=420, spacing=6)
            rarity_cache: dict[str, list[dict]] = {}

            def get_cached_rarity_options(row: dict) -> list[dict]:
                card_number = (row.get("card_number") or "").strip()
                if card_number not in rarity_cache:
                    rarity_cache[card_number] = get_rarity_options(conn, card_number, (row.get("image_url") or "").strip())
                return rarity_cache[card_number]

            def add_card_with_option(row: dict, option: dict) -> None:
                payload = dict(row)
                payload["image_url"] = resolve_url((option.get("image_url") or row.get("image_url") or "").strip())
                payload["selected_rarity"] = (option.get("rarity") or "").strip().upper()
                payload["selected_rarity_key"] = (option.get("option_key") or "").strip()
                show_toast(try_add_card_to_deck(payload) or "카드가 추가되었습니다.", duration_ms=1200)
                build_layout(True)
                page.pop_dialog()
                page.update()

            def open_rarity_pick_dialog(row: dict, options: list[dict]) -> None:
                current_option = get_default_rarity_option(options, (row.get("image_url") or ""))
                preview = ft.Image(
                    src=resolve_url((current_option.get("image_url") or row.get("image_url") or "").strip()),
                    width=140,
                    height=196,
                    fit=IMAGE_FIT_COVER,
                )
                rarity_row = ft.Row(scroll=ft.ScrollMode.AUTO, spacing=8)

                def sync_preview() -> None:
                    preview.src = resolve_url((current_option.get("image_url") or row.get("image_url") or "").strip())
                    rarity_row.controls = []
                    current_option_key = (current_option.get("option_key") or "").strip()
                    for option in options:
                        option_key = (option.get("option_key") or "").strip()
                        label = rarity_label(option)
                        if option_key == current_option_key:
                            rarity_row.controls.append(ft.ElevatedButton(label, on_click=lambda e, _option=option: on_select(_option)))
                        else:
                            rarity_row.controls.append(ft.OutlinedButton(label, on_click=lambda e, _option=option: on_select(_option)))
                    page.update()

                def on_select(option: dict) -> None:
                    nonlocal current_option
                    current_option = option
                    sync_preview()

                def on_add(e=None) -> None:
                    page.pop_dialog()
                    add_card_with_option(row, current_option)

                sync_preview()
                page.show_dialog(
                    ft.AlertDialog(
                        modal=True,
                        title=ft.Text("레어도 선택"),
                        content=ft.Column(
                            [
                                ft.Text(f"{row.get('card_number') or ''} | {row.get('name_ko') or row.get('name_ja') or ''}"),
                                preview,
                                rarity_row,
                            ],
                            tight=True,
                            spacing=10,
                        ),
                        actions=[
                            ft.TextButton("취소", on_click=lambda e: page.pop_dialog()),
                            ft.ElevatedButton("추가", on_click=on_add),
                        ],
                    )
                )

            def open_rarity_pick_from_picker(row: dict, options: list[dict]) -> None:
                page.pop_dialog()
                open_rarity_pick_dialog(row, options)

            def refresh_dialog() -> None:
                deck_search_state["query"] = (search.value or "").strip().lower()
                rows = deck_cards_state["rows"]
                q = deck_search_state["query"]
                body.controls.clear()
                for row in rows:
                    card_no = (row.get("card_number") or "").lower()
                    name = ((row.get("name_ko") or row.get("name_ja") or "")).lower()
                    if q and q not in card_no and q not in name:
                        continue
                    options = get_cached_rarity_options(row)
                    default_option = get_default_rarity_option(options, (row.get("image_url") or ""))
                    image_src = resolve_url((default_option.get("image_url") or row.get("image_url") or "").strip())
                    subtitle = None
                    if len(options) > 1:
                        subtitle = ft.Text(
                            f"레어도: {' / '.join(rarity_label(option) for option in options)}",
                            size=11,
                            color=COLORS.GREY_400,
                        )
                    body.controls.append(
                        ft.ListTile(
                            leading=ft.Image(src=image_src, width=36, height=50, fit=IMAGE_FIT_COVER),
                            title=ft.Text(f"{row.get('card_number') or ''} | {row.get('name_ko') or row.get('name_ja') or ''}"),
                            subtitle=subtitle,
                            on_click=lambda e, _row=row, _options=options: open_rarity_pick_from_picker(_row, _options) if len(_options) > 1 else add_card_with_option(_row, _options[0] if _options else {"rarity": "", "image_url": _row.get("image_url") or ""}),
                        )
                    )
                page.update()

            refresh_dialog()
            dlg = ft.AlertDialog(
                modal=True,
                title=ft.Text("카드 선택"),
                content=ft.Column([search, body], tight=True),
                actions=[ft.TextButton("닫기", on_click=lambda e: page.pop_dialog())],
            )
            page.show_dialog(dlg)

        def on_add_entry_click(entry: dict) -> None:
            message = increase_entry_qty(entry)
            if message:
                show_toast(message, duration_ms=1000)
            build_layout(True)
            page.update()

        def on_remove_entry_click(entry: dict) -> None:
            decrease_entry_qty(entry)
            build_layout(True)
            page.update()

        def render_deck_editor_screen() -> ft.Control:
            entries = grouped_deck_entries(deck_editor_state["entries"])
            oshi_count, yell_count, main_count = get_entry_counts(entries)
            entry_controls: list[ft.Control] = []
            for entry in entries:
                qty = int(entry.get("qty", 0))
                max_qty = int(entry.get("max_per_card", 4))
                entry_controls.append(
                    ft.Container(
                        content=ft.Row(
                            [
                                ft.Image(src=(entry.get("image_url") or ""), width=60, height=84, fit=IMAGE_FIT_COVER),
                                ft.Text(f"{entry.get('card_number') or ''} | {entry.get('name') or ''} x {qty}", expand=True),
                                ft.IconButton(icon=ICONS.REMOVE, on_click=lambda e, _entry=entry: on_remove_entry_click(_entry)),
                                ft.IconButton(icon=ICONS.ADD, on_click=lambda e, _entry=entry: on_add_entry_click(_entry)),
                            ]
                        ),
                        border=ft.border.all(1, with_opacity(0.15, COLORS.WHITE)),
                        border_radius=10,
                        padding=8,
                    )
                )

            def save_current_deck(e=None) -> None:
                decks = load_decks()
                deck_id = deck_screen_state.get("deck_id")
                payload = {
                    "id": int(time.time() * 1000) if deck_id is None else deck_id,
                    "title": (deck_editor_state.get("title") or "덱").strip() or "덱",
                    "entries": grouped_deck_entries(deck_editor_state["entries"]),
                }
                if deck_id is None:
                    decks.append(payload)
                else:
                    decks = [payload if int(d.get("id", -1)) == int(deck_id) else d for d in decks]
                if not save_decks(decks):
                    return
                show_toast("덱이 저장되었습니다.", duration_ms=1200)
                open_deck_list_screen()

            return ft.SafeArea(
                content=ft.Container(
                    content=ft.Column(
                        [
                            ft.Row(
                                [
                                    ft.TextButton("취소", on_click=lambda e: open_deck_list_screen()),
                                    ft.TextField(value=deck_editor_state.get("title") or "", on_change=lambda e: deck_editor_state.update({"title": e.control.value}), expand=True, label="덱 이름"),
                                    ft.TextButton("저장", on_click=save_current_deck),
                                ],
                                vertical_alignment=ft.CrossAxisAlignment.CENTER,
                            ),
                            ft.Row(
                                [
                                    ft.Text(f"오시 {oshi_count}/1"),
                                    ft.Text(f"옐 {yell_count}/20"),
                                    ft.Text(f"기타 {main_count}/50"),
                                ],
                                spacing=14,
                            ),
                            ft.Row([ft.Text("카드 목록"), ft.IconButton(icon=ICONS.ADD, on_click=lambda e: open_card_pick_dialog())], alignment=ft.MainAxisAlignment.SPACE_BETWEEN),
                            ft.Column(entry_controls or [ft.Text("카드를 추가해주세요.")], scroll=ft.ScrollMode.AUTO, expand=True),
                        ],
                        expand=True,
                    ),
                    padding=10,
                ),
                expand=True,
            )

        def build_tablet_layout() -> None:
            page.controls.clear()

            active_tab = tablet_tab_state["tab"]

            def switch_tablet_tab(tab_idx: int) -> None:
                tablet_tab_state["tab"] = tab_idx
                if tab_idx == 1:
                    try:
                        rows = list_cards_for_deck(get_conn(), limit=5000)
                        deck_cards_state["rows"] = rows
                    except Exception:
                        pass
                build_layout(force=True)
                page.update()

            def tab_button(label: str, idx: int) -> ft.Control:
                is_active = active_tab == idx
                return ft.Container(
                    content=ft.TextButton(
                        label,
                        on_click=lambda e, i=idx: switch_tablet_tab(i),
                        style=ft.ButtonStyle(
                            color=COLORS.WHITE if is_active else COLORS.GREY_400,
                        ),
                    ),
                    border=ft.border.only(
                        bottom=ft.BorderSide(2, COLORS.WHITE) if is_active else ft.BorderSide(0, COLORS.TRANSPARENT)
                    ),
                )

            def _set_search_mode(mode: str) -> None:
                if search_mode_state["value"] == mode:
                    return
                search_mode_state["value"] = mode
                show_toast(
                    "검색 모드: 정확 일치(태그/카드번호/이름)"
                    if mode == SEARCH_MODE_EXACT
                    else "검색 모드: 일부 일치",
                    duration_ms=1300,
                )
                refresh_list()

            def build_search_mode_chips() -> ft.Control:
                current = search_mode_state["value"]
                chips: list[ft.Control] = []
                for mode_val, label in ((SEARCH_MODE_PARTIAL, "일부 일치"), (SEARCH_MODE_EXACT, "정확 일치")):
                    is_active = current == mode_val
                    chips.append(
                        ft.Container(
                            content=ft.Text(
                                label,
                                size=11,
                                weight=ft.FontWeight.BOLD if is_active else ft.FontWeight.NORMAL,
                                color=COLORS.WHITE if is_active else COLORS.GREY_400,
                            ),
                            bgcolor=with_opacity(0.28, COLORS.BLUE_400) if is_active else with_opacity(0.08, COLORS.WHITE),
                            border=ft.border.all(1, COLORS.BLUE_400 if is_active else with_opacity(0.2, COLORS.WHITE)),
                            border_radius=14,
                            padding=ft.padding.symmetric(horizontal=10, vertical=4),
                            on_click=lambda e, _m=mode_val: _set_search_mode(_m),
                        )
                    )
                return ft.Row(chips, spacing=6, tight=True)

            def build_recent_cards_bar() -> ft.Control:
                if not recent_cards_state:
                    return ft.Container(height=0)
                chips: list[ft.Control] = [ft.Text("최근", size=11, color=COLORS.GREY_400)]
                for item in recent_cards_state:
                    pid = int(item.get("print_id") or 0)
                    label = (item.get("card_number") or item.get("name") or "").strip()
                    if not label:
                        continue
                    is_active = selected_print_id["id"] == pid
                    chips.append(
                        ft.Container(
                            content=ft.Text(
                                label,
                                size=11,
                                weight=ft.FontWeight.BOLD if is_active else ft.FontWeight.NORMAL,
                            ),
                            bgcolor=with_opacity(0.25, COLORS.BLUE_400) if is_active else with_opacity(0.08, COLORS.WHITE),
                            border=ft.border.all(1, COLORS.BLUE_400 if is_active else with_opacity(0.2, COLORS.WHITE)),
                            border_radius=14,
                            padding=ft.padding.symmetric(horizontal=10, vertical=4),
                            on_click=lambda e, _pid=pid: show_detail(_pid, close_mobile_dropdown=True),
                        )
                    )
                return ft.Container(
                    content=ft.Row(chips, scroll=ft.ScrollMode.AUTO, spacing=6),
                    padding=ft.padding.only(top=4),
                )

            tf_search.border_radius = 28
            tf_search.border = ft.InputBorder.OUTLINE
            tf_search.content_padding = ft.padding.symmetric(horizontal=20, vertical=10)
            btn_menu.visible = True

            tab_bar = ft.Row(
                [
                    tab_button("카드검색", 0),
                    tab_button("덱빌더", 1),
                    tab_button("덱목록", 2),
                    ft.Container(content=tf_search, expand=True, padding=ft.padding.only(left=8)),
                    build_search_mode_chips(),
                    btn_menu,
                ],
                spacing=6,
                vertical_alignment=ft.CrossAxisAlignment.CENTER,
            )

            # --- Tab 0: 카드검색 (시안 2 히어로 뷰) ---
            if active_tab == 0:
                lv.expand = True
                lv.scroll = ft.ScrollMode.AUTO
                detail_lv.expand = True
                detail_lv.scroll = ft.ScrollMode.AUTO

                left_panel = ft.Column(
                    [
                        ft.Text(f"목록 ({len(results_state['rows'])})", weight=ft.FontWeight.BOLD, size=12),
                        ft.Container(lv, expand=True, padding=4),
                    ],
                    spacing=6,
                    expand=True,
                )

                if has_selected_card():
                    if image_panel_state["collapsed"]:
                        hero_area: ft.Control = ft.Container(
                            content=ft.Row(
                                [
                                    ft.Column(
                                        [
                                            ft.Text(
                                                selected_card_number["no"],
                                                size=12,
                                                color=COLORS.BLUE_200,
                                                weight=ft.FontWeight.W_600,
                                            ),
                                            ft.Text(
                                                selected_card_name["value"] or selected_card_number["no"],
                                                weight=ft.FontWeight.BOLD,
                                            ),
                                        ],
                                        spacing=2,
                                        expand=True,
                                    ),
                                    ft.TextButton("펼치기", on_click=toggle_image_panel),
                                ],
                                alignment=ft.MainAxisAlignment.SPACE_BETWEEN,
                                vertical_alignment=ft.CrossAxisAlignment.START,
                            ),
                            border=ft.border.all(1, with_opacity(0.15, COLORS.WHITE)),
                            border_radius=10,
                            padding=10,
                        )
                    else:
                        hero_area = ft.Container(
                            content=ft.Row(
                                [
                                    ft.Container(content=img_container, width=190, height=266),
                                    ft.Column(
                                        [
                                            ft.Row(
                                                [
                                                    ft.Text(
                                                        selected_card_number["no"],
                                                        size=12,
                                                        color=COLORS.BLUE_200,
                                                        weight=ft.FontWeight.W_600,
                                                        expand=True,
                                                    ),
                                                    ft.TextButton("접기", on_click=toggle_image_panel),
                                                ],
                                                alignment=ft.MainAxisAlignment.SPACE_BETWEEN,
                                                vertical_alignment=ft.CrossAxisAlignment.START,
                                            ),
                                            ft.Text(
                                                selected_card_name["value"] or selected_card_number["no"],
                                                size=18,
                                                weight=ft.FontWeight.BOLD,
                                            ),
                                            build_search_rarity_selector(),
                                        ],
                                        spacing=8,
                                        expand=True,
                                    ),
                                ],
                                spacing=14,
                                vertical_alignment=ft.CrossAxisAlignment.START,
                            ),
                            border=ft.border.all(1, with_opacity(0.15, COLORS.WHITE)),
                            border_radius=10,
                            padding=10,
                        )
                else:
                    hero_area = ft.Container(
                        content=ft.Text("상단 검색창에서 카드번호·이름·태그를 검색하세요.", color=COLORS.GREY_400),
                        border=ft.border.all(1, with_opacity(0.15, COLORS.WHITE)),
                        border_radius=10,
                        padding=14,
                    )

                right_panel = ft.Column(
                    [
                        hero_area,
                        ft.Text("효과", weight=ft.FontWeight.BOLD, size=13),
                        ft.Container(
                            content=detail_lv,
                            expand=True,
                            padding=10,
                            border=ft.border.all(1, with_opacity(0.15, COLORS.WHITE)),
                            border_radius=10,
                        ),
                    ],
                    spacing=8,
                    expand=True,
                )

                content = ft.Row(
                    [
                        ft.Container(left_panel, expand=3),
                        ft.VerticalDivider(width=1),
                        ft.Container(right_panel, expand=7),
                    ],
                    expand=True,
                    vertical_alignment=ft.CrossAxisAlignment.STRETCH,
                )

            # --- Tab 1: 덱빌더 ---
            elif active_tab == 1:
                picker_column = ft.Column(
                    scroll=ft.ScrollMode.AUTO,
                    expand=True,
                    spacing=0,
                )

                def _tablet_add_card(row: dict) -> None:
                    err = try_add_card_to_deck(row)
                    if err:
                        show_toast(err, duration_ms=1200)
                    build_layout(force=True)
                    page.update()

                def _render_tablet_picker_items(card_rows: list[dict]) -> None:
                    items: list[ft.Control] = []
                    for row in card_rows:
                        display_name = (row.get("name_ko") or row.get("name_ja") or row.get("name") or "(이름 없음)").strip()
                        items.append(
                            ft.Container(
                                content=ft.Row(
                                    [
                                        ft.Text(row.get("card_number") or "", width=90, size=12),
                                        ft.Text(display_name, expand=True, size=12),
                                        ft.ElevatedButton(
                                            "추가",
                                            on_click=lambda e, _row=row: _tablet_add_card(_row),
                                            height=32,
                                        ),
                                    ],
                                    spacing=6,
                                    vertical_alignment=ft.CrossAxisAlignment.CENTER,
                                ),
                                padding=ft.padding.symmetric(horizontal=6, vertical=4),
                                border=ft.border.only(bottom=ft.BorderSide(1, with_opacity(0.1, COLORS.WHITE))),
                            )
                        )
                    picker_column.controls = items or [ft.Text("카드 없음")]

                def _on_tablet_deck_search_change(e) -> None:
                    query = e.control.value or ""
                    deck_search_state["query"] = query
                    try:
                        rows = list_cards_for_deck(get_conn(), limit=5000, query=query.strip())
                        deck_cards_state["rows"] = rows
                    except Exception:
                        rows = []
                    _render_tablet_picker_items(rows)
                    page.update()

                tf_deck_search = ft.TextField(
                    label="카드 검색",
                    value=deck_search_state.get("query") or "",
                    border_radius=28,
                    border=ft.InputBorder.OUTLINE,
                    content_padding=ft.padding.symmetric(horizontal=20, vertical=10),
                    on_change=_on_tablet_deck_search_change,
                )

                _render_tablet_picker_items(deck_cards_state.get("rows") or [])

                left_panel = ft.Column(
                    [
                        tf_deck_search,
                        picker_column,
                    ],
                    spacing=8,
                    expand=True,
                )

                entries = grouped_deck_entries(deck_editor_state["entries"])
                oshi_count, yell_count, main_count = get_entry_counts(entries)

                entry_controls: list[ft.Control] = []
                for entry in entries:
                    qty = int(entry.get("qty", 0))
                    entry_controls.append(
                        ft.Container(
                            content=ft.Row(
                                [
                                    ft.Text(
                                        f"{entry.get('card_number') or ''} | {entry.get('name') or ''} x {qty}",
                                        expand=True,
                                        size=12,
                                    ),
                                    ft.IconButton(icon=ICONS.REMOVE, on_click=lambda e, _entry=entry: on_remove_entry_click(_entry)),
                                    ft.IconButton(icon=ICONS.ADD, on_click=lambda e, _entry=entry: on_add_entry_click(_entry)),
                                ],
                                spacing=4,
                            ),
                            border=ft.border.all(1, with_opacity(0.15, COLORS.WHITE)),
                            border_radius=8,
                            padding=6,
                        )
                    )

                def _tablet_save_deck(e=None) -> None:
                    decks = load_decks()
                    deck_id = deck_screen_state.get("deck_id")
                    payload = {
                        "id": int(time.time() * 1000) if deck_id is None else deck_id,
                        "title": (deck_editor_state.get("title") or "덱").strip() or "덱",
                        "entries": grouped_deck_entries(deck_editor_state["entries"]),
                    }
                    if deck_id is None:
                        decks.append(payload)
                    else:
                        decks = [payload if int(d.get("id", -1)) == int(deck_id) else d for d in decks]
                    if not save_decks(decks):
                        return
                    show_toast("덱이 저장되었습니다.", duration_ms=1200)
                    deck_screen_state["deck_id"] = None
                    deck_editor_state["title"] = ""
                    deck_editor_state["entries"] = []
                    build_layout(force=True)
                    page.update()

                right_panel = ft.Column(
                    [
                        ft.TextField(
                            value=deck_editor_state.get("title") or "",
                            on_change=lambda e: deck_editor_state.update({"title": e.control.value}),
                            label="덱 이름",
                            border_radius=28,
                            border=ft.InputBorder.OUTLINE,
                            content_padding=ft.padding.symmetric(horizontal=20, vertical=10),
                        ),
                        ft.Row(
                            [
                                ft.Text(f"오시 {oshi_count}/1"),
                                ft.Text(f"옐 {yell_count}/20"),
                                ft.Text(f"기타 {main_count}/50"),
                            ],
                            spacing=14,
                        ),
                        ft.Column(
                            entry_controls or [ft.Text("카드를 추가해주세요.")],
                            scroll=ft.ScrollMode.AUTO,
                            expand=True,
                            spacing=4,
                        ),
                        ft.ElevatedButton("저장", on_click=_tablet_save_deck),
                    ],
                    spacing=8,
                    expand=True,
                )

                content = ft.Row(
                    [
                        ft.Container(left_panel, expand=4),
                        ft.VerticalDivider(width=1),
                        ft.Container(right_panel, expand=6),
                    ],
                    expand=True,
                )

            # --- Tab 2: 덱목록 ---
            else:
                decks = load_decks()
                selected_deck = tablet_deck_preview_state.get("deck")

                deck_list_items: list[ft.Control] = []
                for deck in decks:
                    entries = grouped_deck_entries(deck.get("entries") or [])
                    total_qty = sum(int(e.get("qty", 0)) for e in entries)
                    is_selected = selected_deck is not None and int(deck.get("id", -1)) == int(selected_deck.get("id", -2))
                    deck_list_items.append(
                        ft.Container(
                            content=ft.Column(
                                [
                                    ft.Text(deck.get("title") or "덱", weight=ft.FontWeight.BOLD, size=13),
                                    ft.Text(f"카드 {total_qty}장", size=11, color=COLORS.GREY_400),
                                ],
                                spacing=2,
                            ),
                            padding=ft.padding.symmetric(horizontal=10, vertical=8),
                            border=ft.border.all(1, with_opacity(0.3 if is_selected else 0.1, COLORS.WHITE)),
                            border_radius=8,
                            bgcolor=with_opacity(0.12, COLORS.WHITE) if is_selected else None,
                            on_click=lambda e, _deck=deck: _select_tablet_deck(_deck),
                        )
                    )

                def _select_tablet_deck(deck: dict) -> None:
                    tablet_deck_preview_state["deck"] = deck
                    build_layout(force=True)
                    page.update()

                left_panel = ft.Column(
                    [
                        ft.Text("덱 목록", weight=ft.FontWeight.BOLD, size=14),
                        ft.ElevatedButton("새 덱", on_click=lambda e: _tablet_new_deck()),
                        ft.Column(
                            deck_list_items or [ft.Text("저장된 덱 없음")],
                            scroll=ft.ScrollMode.AUTO,
                            expand=True,
                            spacing=6,
                        ),
                    ],
                    spacing=8,
                    expand=True,
                )

                def _tablet_new_deck() -> None:
                    tablet_tab_state["tab"] = 1
                    deck_screen_state["deck_id"] = None
                    deck_editor_state["title"] = "새 덱"
                    deck_editor_state["entries"] = []
                    try:
                        rows = list_cards_for_deck(get_conn(), limit=5000)
                        deck_cards_state["rows"] = rows
                    except Exception:
                        pass
                    build_layout(force=True)
                    page.update()

                if selected_deck is not None:
                    preview_entries = grouped_deck_entries(selected_deck.get("entries") or [])
                    preview_items: list[ft.Control] = []
                    for entry in preview_entries:
                        qty = int(entry.get("qty", 0))
                        preview_items.append(
                            ft.Row(
                                [
                                    ft.Image(src=(entry.get("image_url") or ""), width=48, height=68, fit=IMAGE_FIT_COVER),
                                    ft.Text(f"{entry.get('card_number') or ''} | {entry.get('name') or ''} x {qty}", expand=True, size=12),
                                ],
                                spacing=8,
                            )
                        )

                    def _tablet_edit_deck(e=None) -> None:
                        open_deck_editor(int(selected_deck.get("id")))
                        tablet_tab_state["tab"] = 1
                        try:
                            rows = list_cards_for_deck(get_conn(), limit=5000)
                            deck_cards_state["rows"] = rows
                        except Exception:
                            pass
                        build_layout(force=True)
                        page.update()

                    def _tablet_delete_deck(e=None) -> None:
                        did = int(selected_deck.get("id", -1))
                        decks2 = [d for d in load_decks() if int(d.get("id", -1)) != did]
                        if not save_decks(decks2):
                            return
                        tablet_deck_preview_state["deck"] = None
                        build_layout(force=True)
                        page.update()

                    right_panel = ft.Column(
                        [
                            ft.Row(
                                [
                                    ft.Text(selected_deck.get("title") or "덱", weight=ft.FontWeight.BOLD, size=15),
                                    ft.TextButton("편집", on_click=_tablet_edit_deck),
                                    ft.TextButton("삭제", on_click=_tablet_delete_deck),
                                ],
                                spacing=8,
                            ),
                            ft.Column(
                                preview_items or [ft.Text("카드 없음")],
                                scroll=ft.ScrollMode.AUTO,
                                expand=True,
                                spacing=6,
                            ),
                        ],
                        spacing=8,
                        expand=True,
                    )
                else:
                    right_panel = ft.Column(
                        [ft.Text("왼쪽에서 덱을 선택하세요.", color=COLORS.GREY_400)],
                        expand=True,
                    )

                content = ft.Row(
                    [
                        ft.Container(left_panel, expand=3),
                        ft.VerticalDivider(width=1),
                        ft.Container(right_panel, expand=7),
                    ],
                    expand=True,
                )

            tablet_root = ft.Column(
                [
                    tab_bar,
                    ft.Divider(height=1),
                    content,
                ],
                expand=True,
                spacing=6,
            )

            page.add(
                ft.SafeArea(
                    content=ft.Container(
                        content=tablet_root,
                        padding=ft.padding.only(left=10, right=10, top=6, bottom=10),
                    ),
                    expand=True,
                )
            )

        def build_layout(force: bool = False) -> None:
            mobile = is_mobile_layout()
            tablet = is_tablet_layout()
            show_hamburger_menu = mobile or sys.platform == "darwin"
            width, height = get_view_size()
            size_key = (int(width or 0), int(height or 0))
            prev_tablet = layout_state["tablet"]
            if (
                not force
                and layout_state["mobile"] == mobile
                and layout_state["tablet"] == tablet
                and layout_state["size"] == size_key
            ):
                return
            layout_state["mobile"] = mobile
            layout_state["tablet"] = tablet
            layout_state["size"] = size_key

            # Tablet → Mobile/Desktop 전환: 탭 상태를 모바일 화면으로 매핑
            if prev_tablet is True and not tablet:
                tab = tablet_tab_state.get("tab", 0)
                if tab == 2:
                    deck_screen_state["name"] = "deck_list"
                elif tab == 1:
                    deck_screen_state["name"] = "deck_editor"
                else:
                    deck_screen_state["name"] = "main"
                image_panel_state["collapsed"] = True  # 이미지 탭 초기화

            page.controls.clear()

            def build_liquid_glass_bottom_bar() -> ft.Control:
                current_screen = deck_screen_state["name"]
                active_key = (
                    "menu"
                    if current_screen == "menu"
                    else ("deck" if current_screen in ("deck_editor", "deck_list") else "search")
                )

                def _go_tab(tab_key: str) -> None:
                    if tab_key == "search":
                        deck_screen_state["name"] = "main"
                        build_layout(force=True)
                        page.update()
                    elif tab_key == "deck":
                        if current_screen not in ("deck_editor", "deck_list"):
                            open_deck_editor_screen()
                        elif current_screen == "deck_list":
                            deck_screen_state["name"] = "deck_editor"
                            build_layout(force=True)
                            page.update()
                    elif tab_key == "menu":
                        deck_screen_state["name"] = "menu"
                        build_layout(force=True)
                        page.update()

                tabs = (
                    ("search", "카드 검색", SEARCH_TAB_ICON),
                    ("deck", "덱 빌딩", DECK_TAB_ICON),
                    ("menu", "메뉴", MENU_TAB_ICON),
                )
                tab_controls: list[ft.Control] = []
                for key, label, icon_name in tabs:
                    is_selected = active_key == key
                    tab_controls.append(
                        ft.Container(
                            expand=True,
                            border_radius=24,
                            padding=ft.padding.symmetric(horizontal=6, vertical=7),
                            bgcolor=with_opacity(0.24, COLORS.BLUE_400) if is_selected else COLORS.TRANSPARENT,
                            border=ft.border.all(1, with_opacity(0.48, COLORS.BLUE_300)) if is_selected else None,
                            on_click=lambda e, _k=key: _go_tab(_k),
                            content=ft.Column(
                                [
                                    ft.Icon(
                                        icon_name,
                                        size=18,
                                        color=COLORS.BLUE_200 if is_selected else COLORS.GREY_400,
                                    ),
                                    ft.Text(
                                        label,
                                        size=11,
                                        weight=ft.FontWeight.BOLD if is_selected else ft.FontWeight.NORMAL,
                                        color=COLORS.BLUE_200 if is_selected else COLORS.GREY_400,
                                    ),
                                ],
                                spacing=2,
                                tight=True,
                                horizontal_alignment=ft.CrossAxisAlignment.CENTER,
                            ),
                        )
                    )
                return ft.Container(
                    margin=ft.margin.only(left=6, right=6, top=6, bottom=2),
                    padding=ft.padding.symmetric(horizontal=6, vertical=5),
                    border_radius=30,
                    bgcolor=with_opacity(0.84, "#1A2130"),
                    border=ft.border.all(1, with_opacity(0.28, COLORS.WHITE)),
                    content=ft.Row(tab_controls, spacing=4, vertical_alignment=ft.CrossAxisAlignment.CENTER),
                )

            def render_mobile_menu_screen() -> ft.Control:
                glass_card_style = dict(
                    padding=14,
                    border_radius=20,
                    bgcolor=with_opacity(0.08, COLORS.WHITE),
                    border=ft.border.all(1, with_opacity(0.20, COLORS.WHITE)),
                )
                return ft.Column(
                    [
                        ft.Text("메뉴 및 설정", size=18, weight=ft.FontWeight.BOLD),
                        ft.Container(
                            content=ft.Column(
                                [
                                    ft.Text("데이터 관리", size=13, weight=ft.FontWeight.BOLD),
                                    btn_manual_update,
                                    update_status,
                                ],
                                spacing=8,
                                tight=True,
                            ),
                            **glass_card_style,
                        ),
                        ft.Container(
                            content=ft.Column(
                                [
                                    ft.Text("DB 검색 옵션", size=13, weight=ft.FontWeight.BOLD),
                                    search_mode_group,
                                ],
                                spacing=8,
                                tight=True,
                            ),
                            **glass_card_style,
                        ),
                    ],
                    spacing=12,
                    expand=True,
                    scroll=ft.ScrollMode.AUTO,
                )

            def wrap_mobile_with_glass_dock(content_control: ft.Control) -> ft.Control:
                return ft.SafeArea(
                    content=ft.Container(
                        content=ft.Column(
                            [
                                ft.Container(content=content_control, expand=True),
                                build_liquid_glass_bottom_bar(),
                            ],
                            expand=True,
                            spacing=4,
                        ),
                        padding=ft.padding.only(
                            left=10,
                            right=10,
                            top=6,
                            bottom=max(8, MOBILE_SAFE_BOTTOM_PADDING // 2),
                        ),
                    ),
                    expand=True,
                )

            if deck_screen_state["name"] == "menu":
                page.add(wrap_mobile_with_glass_dock(render_mobile_menu_screen()))
                return
            if deck_screen_state["name"] == "deck_list":
                screen = render_deck_list_screen()
                page.add(wrap_mobile_with_glass_dock(screen) if mobile else screen)
                return
            if deck_screen_state["name"] == "deck_editor":
                screen = render_deck_editor_screen()
                page.add(wrap_mobile_with_glass_dock(screen) if mobile else screen)
                return

            if tablet:
                build_tablet_layout()
                return

            if mobile:
                def _toggle_mobile_dropdown(e=None) -> None:
                    mobile_dropdown_state["open"] = not mobile_dropdown_state["open"]
                    build_layout(force=True)
                    page.update()

                def _set_mobile_search_mode(mode: str) -> None:
                    if (tf_search.value or "").strip():
                        mobile_dropdown_state["open"] = True
                    if search_mode_state["value"] == mode:
                        build_layout(force=True)
                        page.update()
                        return
                    search_mode_state["value"] = mode
                    refresh_list()

                btn_menu.visible = False
                lv.expand = True
                lv.scroll = ft.ScrollMode.AUTO
                detail_lv.expand = True
                detail_lv.scroll = ft.ScrollMode.AUTO

                tf_search.border_radius = 28
                tf_search.border = ft.InputBorder.OUTLINE
                tf_search.content_padding = ft.padding.symmetric(horizontal=18, vertical=10)

                top_row = ft.Row(
                    [tf_search],
                    spacing=4,
                    vertical_alignment=ft.CrossAxisAlignment.CENTER,
                )

                mode_chips: list[ft.Control] = []
                for mode_val, label in ((SEARCH_MODE_PARTIAL, "일부 일치"), (SEARCH_MODE_EXACT, "정확 일치")):
                    is_active = search_mode_state["value"] == mode_val
                    mode_chips.append(
                        ft.Container(
                            content=ft.Text(
                                label,
                                size=11,
                                weight=ft.FontWeight.BOLD if is_active else ft.FontWeight.NORMAL,
                                color=COLORS.WHITE if is_active else COLORS.GREY_400,
                            ),
                            bgcolor=with_opacity(0.28, COLORS.BLUE_400) if is_active else with_opacity(0.08, COLORS.WHITE),
                            border=ft.border.all(1, COLORS.BLUE_400 if is_active else with_opacity(0.2, COLORS.WHITE)),
                            border_radius=14,
                            padding=ft.padding.symmetric(horizontal=10, vertical=4),
                            on_click=lambda e, _m=mode_val: _set_mobile_search_mode(_m),
                        )
                    )

                dropdown_toggle = ft.Container(
                    content=ft.Text(
                        f"{'목록 접기' if mobile_dropdown_state['open'] else '목록 펼침'} ({len(results_state['rows'])})",
                        size=11,
                        weight=ft.FontWeight.BOLD,
                        color=COLORS.BLUE_200,
                    ),
                    bgcolor=with_opacity(0.16, COLORS.BLUE_400),
                    border=ft.border.all(1, with_opacity(0.45, COLORS.BLUE_300)),
                    border_radius=14,
                    padding=ft.padding.symmetric(horizontal=10, vertical=4),
                    on_click=_toggle_mobile_dropdown,
                )
                mode_row = ft.Row(
                    [ft.Row(mode_chips, spacing=6), dropdown_toggle],
                    alignment=ft.MainAxisAlignment.SPACE_BETWEEN,
                    vertical_alignment=ft.CrossAxisAlignment.CENTER,
                )

                body_items: list[ft.Control] = []
                has_search_or_results = bool((tf_search.value or "").strip() or results_state["rows"])
                show_list_only = (not has_selected_card()) and has_search_or_results
                if has_search_or_results:
                    toggle_chip = ft.Container(
                        content=ft.Text(
                            "접기 ▴" if mobile_dropdown_state["open"] else "펼침 ▾",
                            size=11,
                            weight=ft.FontWeight.BOLD,
                            color=COLORS.BLUE_200,
                        ),
                        bgcolor=with_opacity(0.18, COLORS.BLUE_400),
                        border=ft.border.all(1, with_opacity(0.45, COLORS.BLUE_300)),
                        border_radius=8,
                        padding=ft.padding.symmetric(horizontal=10, vertical=4),
                        on_click=_toggle_mobile_dropdown,
                    )
                    panel_children: list[ft.Control] = [
                        ft.Row(
                            [
                                ft.Text(
                                    f"검색 목록 ({len(results_state['rows'])}건)",
                                    size=12,
                                    weight=ft.FontWeight.BOLD,
                                ),
                                toggle_chip,
                            ],
                            alignment=ft.MainAxisAlignment.SPACE_BETWEEN,
                            vertical_alignment=ft.CrossAxisAlignment.CENTER,
                        )
                    ]
                    if mobile_dropdown_state["open"]:
                        panel_children.extend(
                            [
                                ft.Divider(height=1),
                                ft.Container(
                                    content=lv,
                                    height=None if show_list_only else 200,
                                    expand=show_list_only,
                                ),
                            ]
                        )
                    body_items.append(
                        ft.Container(
                            content=ft.Column(panel_children, spacing=4, tight=not show_list_only, expand=show_list_only),
                            padding=8,
                            bgcolor=with_opacity(0.06, COLORS.WHITE),
                            border=ft.border.all(1, with_opacity(0.28, COLORS.BLUE_200)),
                            border_radius=12,
                            expand=show_list_only and mobile_dropdown_state["open"],
                        )
                    )
                    if not show_list_only:
                        body_items.append(ft.Divider(height=2 if mobile_dropdown_state["open"] else 1, thickness=1))

                if has_selected_card():
                    if image_panel_state["collapsed"]:
                        hero_block: ft.Control = ft.Container(
                            content=ft.Row(
                                [
                                    ft.Column(
                                        [
                                            ft.Text(
                                                selected_card_number["no"],
                                                size=11,
                                                color=COLORS.BLUE_200,
                                                weight=ft.FontWeight.W_600,
                                            ),
                                            ft.Text(
                                                selected_card_name["value"] or selected_card_number["no"],
                                                weight=ft.FontWeight.BOLD,
                                            ),
                                        ],
                                        spacing=2,
                                        expand=True,
                                    ),
                                    ft.TextButton("펼치기", on_click=toggle_image_panel),
                                ],
                                alignment=ft.MainAxisAlignment.SPACE_BETWEEN,
                                vertical_alignment=ft.CrossAxisAlignment.START,
                            ),
                            border=ft.border.all(1, with_opacity(0.15, COLORS.WHITE)),
                            border_radius=10,
                            padding=8,
                        )
                    else:
                        hero_block = ft.Container(
                            content=ft.Row(
                                [
                                    ft.Container(content=img_container, width=124, height=174),
                                    ft.Column(
                                        [
                                            ft.Row(
                                                [
                                                    ft.Text(
                                                        selected_card_number["no"],
                                                        size=11,
                                                        color=COLORS.BLUE_200,
                                                        weight=ft.FontWeight.W_600,
                                                        expand=True,
                                                    ),
                                                    ft.TextButton("접기", on_click=toggle_image_panel),
                                                ],
                                                alignment=ft.MainAxisAlignment.SPACE_BETWEEN,
                                                vertical_alignment=ft.CrossAxisAlignment.START,
                                            ),
                                            ft.Text(
                                                selected_card_name["value"] or selected_card_number["no"],
                                                size=15,
                                                weight=ft.FontWeight.BOLD,
                                            ),
                                            build_search_rarity_selector(),
                                        ],
                                        spacing=6,
                                        expand=True,
                                    ),
                                ],
                                spacing=10,
                                vertical_alignment=ft.CrossAxisAlignment.START,
                            ),
                            border=ft.border.all(1, with_opacity(0.15, COLORS.WHITE)),
                            border_radius=10,
                            padding=8,
                        )
                    body_items.append(hero_block)
                    body_items.append(ft.Text("효과", weight=ft.FontWeight.BOLD, size=13))
                    body_items.append(
                        ft.Container(
                            content=detail_lv,
                            expand=True,
                            padding=10,
                            border=ft.border.all(1, with_opacity(0.15, COLORS.WHITE)),
                            border_radius=10,
                        )
                    )
                elif not show_list_only:
                    body_items.append(
                        ft.Container(
                            content=ft.Text("상단 검색창에서 카드번호·이름·태그를 검색하세요.", color=COLORS.GREY_400),
                            border=ft.border.all(1, with_opacity(0.15, COLORS.WHITE)),
                            border_radius=10,
                            padding=12,
                        )
                    )
                elif not mobile_dropdown_state["open"]:
                    body_items.append(
                        ft.Container(
                            content=ft.Text("목록을 펼쳐 카드를 선택하면 상세 정보가 표시됩니다.", color=COLORS.GREY_400),
                            border=ft.border.all(1, with_opacity(0.15, COLORS.WHITE)),
                            border_radius=10,
                            padding=12,
                        )
                    )

                mobile_controls: list[ft.Control] = [
                    top_row,
                    mode_row,
                    update_status,
                    ft.Divider(height=1),
                    ft.Column(body_items, expand=True, spacing=8),
                ]


                mobile_root = ft.Column(mobile_controls, expand=True, spacing=6)
                page.add(wrap_mobile_with_glass_dock(mobile_root))
                return

            lv.expand = True
            lv.scroll = ft.ScrollMode.AUTO
            detail_lv.expand = True
            detail_lv.scroll = ft.ScrollMode.AUTO
            btn_menu.visible = show_hamburger_menu

            top = ft.Row(
                [
                    tf_db,
                    update_progress,
                ],
                vertical_alignment=ft.CrossAxisAlignment.CENTER,
            )
            search_controls: list[ft.Control] = [tf_search]
            if show_hamburger_menu:
                search_controls.append(btn_menu)
            search_row = ft.Row(search_controls, spacing=8, vertical_alignment=ft.CrossAxisAlignment.CENTER)

            left = ft.Column(
                [
                    ft.Container(ft.Text("목록"), padding=ft.padding.only(left=10, top=4)),
                    ft.Container(lv, expand=True, padding=10),
                ],
                expand=True,
                spacing=0,
            )

            middle = ft.Column(
                [
                    ft.Container(ft.Text("이미지"), padding=ft.padding.only(left=10, top=4)),
                    build_search_rarity_selector(),
                    img_container,
                ],
                expand=True,
                spacing=0,
            )

            right = ft.Column(
                [
                    ft.Container(ft.Text("효과"), padding=ft.padding.only(left=10, top=4)),
                    ft.Container(detail_lv, expand=True, padding=10),
                ],
                expand=True,
                spacing=0,
            )

            body_controls: list[ft.Control] = [ft.Container(left, expand=3)]
            if has_selected_card():
                body_controls.extend(
                    [
                        ft.VerticalDivider(width=1),
                        ft.Container(middle, expand=6),
                        ft.VerticalDivider(width=1),
                        ft.Container(right, expand=4),
                    ]
                )
            else:
                body_controls.extend(
                    [
                        ft.VerticalDivider(width=1),
                        ft.Container(right, expand=7),
                    ]
                )
            body = ft.Row(body_controls, expand=True)

            desktop_root = ft.Column(
                [
                    top,
                    search_row,
                    update_status,
                    ft.Divider(height=1),
                    body,
                ],
                expand=True,
                spacing=8,
            )

            page.add(
                ft.SafeArea(
                    content=ft.Container(
                        content=desktop_root,
                        padding=ft.padding.only(left=10, right=10, top=6, bottom=10),
                    ),
                    expand=True,
                )
            )

        def on_resize(e) -> None:
            build_layout()

        page.on_resize = on_resize
        clear_selection()
        build_layout()
        refresh_list()
        page.run_task(run_startup_checks_async)
        page.run_task(monitor_remote_db_updates_async)
        if needs_db_update():
            show_toast(DB_MISSING_TOAST, persist=True)

    ft.app(target=main)
