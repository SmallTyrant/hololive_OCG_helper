"""Validated desktop deck files with atomic writes, backup recovery, and shared deck rules."""
import json
import os
from pathlib import Path
import re
import tempfile
import threading

_lock = threading.RLock()
_CARD_TYPE_RE = re.compile(r"カードタイプ\s*([^\r\n]+)")
_YELL_NUMBER_RE = re.compile(r"^hy\d", re.IGNORECASE)
_YELL_TOKENS = ("옐", "엘", "yell", "エール")
_UNLIMITED_KO_PATTERNS = (
    "덱에몇장이라도넣을수있",
    "몇장이라도넣을수있다",
    "이카드는갯수제한이없다",
    "이카드는수량제한이없다",
    "갯수제한이없다",
    "수량제한이없다",
    "갯수상관없이여러장넣을수있다",
    "수량상관없이여러장넣을수있다",
)


def _normalize_rule_text(text: str) -> str:
    return re.sub(r"\s+", "", (text or "").lower())


def extract_card_type(card_type: str = "", ja_text: str = "") -> str:
    direct = (card_type or "").strip()
    if direct:
        return direct
    match = _CARD_TYPE_RE.search(ja_text or "")
    return match.group(1).strip() if match else ""


def is_yell_card_number(card_number: str = "") -> bool:
    return bool(_YELL_NUMBER_RE.match((card_number or "").strip()))


def is_oshi_card(card: dict) -> bool:
    card_type = extract_card_type(str(card.get("card_type") or ""), str(card.get("ja_text") or "")).lower()
    return "오시" in card_type or "推し" in card_type


def is_yell_card(card: dict) -> bool:
    if is_oshi_card(card):
        return False
    if is_yell_card_number(str(card.get("card_number") or "")):
        return True
    color = str(card.get("color") or "").lower()
    card_type = extract_card_type(str(card.get("card_type") or ""), str(card.get("ja_text") or "")).lower()
    return any(tok in color for tok in _YELL_TOKENS) or any(tok in card_type for tok in _YELL_TOKENS)


def has_unlimited_card_rule(ko_text: str = "", ja_text: str = "") -> bool:
    ko_norm = _normalize_rule_text(ko_text)
    ja_norm = _normalize_rule_text(ja_text)
    if any(pattern in ko_norm for pattern in _UNLIMITED_KO_PATTERNS):
        return True
    return "デッキに何枚でも入れられる" in ja_norm or ("何枚でも" in ja_norm and "入れられる" in ja_norm)


def card_rarities(card: dict) -> set[str]:
    found: set[str] = set()
    for key in ("rarity", "selected_rarity"):
        val = str(card.get(key) or "").strip().upper()
        if val:
            found.add(val)
    raw_multi = card.get("illustration_rarities")
    if isinstance(raw_multi, str):
        for part in raw_multi.split(","):
            val = part.strip().upper()
            if val:
                found.add(val)
    elif isinstance(raw_multi, (list, tuple, set)):
        for item in raw_multi:
            val = str(item or "").strip().upper()
            if val:
                found.add(val)
    illustrations = card.get("illustrations")
    if isinstance(illustrations, (list, tuple)):
        for item in illustrations:
            if isinstance(item, dict):
                val = str(item.get("rarity") or "").strip().upper()
                if val:
                    found.add(val)
    return found


def has_one_copy_rarity(card: dict) -> bool:
    return bool(card_rarities(card) & {"OUR", "OSR"})


def max_per_card_limit(card: dict) -> int:
    if is_oshi_card(card):
        return 1
    if has_one_copy_rarity(card):
        return 1
    if is_yell_card(card):
        return 50
    if has_unlimited_card_rule(str(card.get("ko_text") or ""), str(card.get("ja_text") or "")):
        return 50
    return 4


def get_deck_slot_counts(entries: list[dict]) -> tuple[int, int, int]:
    oshi = 0
    yell = 0
    main = 0
    for entry in entries:
        qty = _integer(entry.get("qty"), 0)
        if entry.get("is_oshi"):
            oshi += qty
        elif entry.get("is_yell"):
            yell += qty
        else:
            main += qty
    return oshi, yell, main


def next_deck_slot_error(is_oshi_flag: bool, is_yell_flag: bool, entries: list[dict]) -> str | None:
    oshi_count, yell_count, main_count = get_deck_slot_counts(entries)
    if is_oshi_flag and oshi_count + 1 > 1:
        return "오시카드는 1장만 선택 가능합니다."
    if not is_oshi_flag and is_yell_flag and yell_count + 1 > 20:
        return "옐 카드는 최대 20장까지 가능합니다."
    if not is_oshi_flag and not is_yell_flag and main_count + 1 > 50:
        return "오시/옐 제외 카드는 최대 50장까지 가능합니다."
    return None


def _integer(value, default=0):
    if isinstance(value, bool) or not isinstance(value, (int, str)):
        return default
    try:
        number = int(value)
        return number if 0 <= number <= 2**63 - 1 else default
    except ValueError:
        return default


def validate_decks(value) -> list[dict]:
    if not isinstance(value, list):
        raise ValueError("Deck file must contain a list")
    result = []
    for deck in value:
        if not isinstance(deck, dict) or not _integer(deck.get("id")):
            raise ValueError("Invalid deck id")
        if not isinstance(deck.get("entries"), list):
            raise ValueError("Invalid deck entries")
        normalized = dict(deck)
        normalized["id"] = _integer(deck["id"])
        normalized["title"] = str(deck.get("title") or "덱")
        normalized["entries"] = []
        for entry in deck["entries"]:
            if not isinstance(entry, dict):
                raise ValueError("Invalid deck entry")
            pid, qty = _integer(entry.get("print_id")), _integer(entry.get("qty"))
            if not pid or not 1 <= qty <= 999:
                raise ValueError("Invalid deck quantity or print_id")
            clean = dict(entry, print_id=pid, qty=qty)
            clean["max_per_card"] = _integer(entry.get("max_per_card"), 4) or 4
            for key in ("card_number", "name", "image_url", "rarity", "selected_rarity", "selected_rarity_key", "card_type", "color", "ko_text", "ja_text"):
                if key in clean:
                    clean[key] = str(clean[key] or "")
            normalized["entries"].append(clean)
        result.append(normalized)
    return result


def _read(path):
    return validate_decks(json.loads(path.read_text(encoding="utf-8")))


def load_decks(path: Path) -> list[dict]:
    with _lock:
        for candidate in (path, path.with_suffix(path.suffix + ".bak")):
            try:
                return _read(candidate)
            except (OSError, ValueError, TypeError, RecursionError):
                continue
        return []


def _atomic_write(path: Path, data: bytes) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.NamedTemporaryFile(dir=path.parent, prefix=path.name + ".", delete=False) as stream:
        temporary = Path(stream.name)
        try:
            stream.write(data)
            stream.flush()
            os.fsync(stream.fileno())
        except BaseException:
            stream.close()
            temporary.unlink(missing_ok=True)
            raise
    try:
        os.replace(temporary, path)
    finally:
        temporary.unlink(missing_ok=True)


def save_decks(path: Path, decks: list[dict]) -> None:
    data = json.dumps(validate_decks(decks), ensure_ascii=False, indent=2).encode("utf-8")
    with _lock:
        if path.exists():
            try:
                _read(path)
            except (ValueError, TypeError, RecursionError):
                # Retain an invalid file for recovery instead of silently overwriting it.
                with tempfile.NamedTemporaryFile(dir=path.parent, prefix=path.name + ".invalid.", delete=False) as stream:
                    stream.write(path.read_bytes())
            else:
                _atomic_write(path.with_suffix(path.suffix + ".bak"), path.read_bytes())
        _atomic_write(path, data)
