"""Card OCR text matching and local image text extraction for hololive OCG cards (Japanese/English)."""

from __future__ import annotations

from collections import Counter
from dataclasses import dataclass
from pathlib import Path
import re
import sqlite3
import subprocess
import sys

from app.services.db import query_exact, query_suggest

# Leading 'h' is tiny on physical cards and frequently omitted by mobile cameras,
# so allow optional leading [hHnbkIl1] before valid hololive OCG set prefixes.
_CARD_NUMBER_LOOSE_RE = re.compile(
    r"(?<![A-Za-z0-9])(?:[hHnbkIl1]\s*)?"
    r"([Bb8][Pp]|[Ss5][Dd]|[Ee][Bb8]|[Bb8][Dd]|[Yy][Ss5]|[Pp][Rr]|[Pp][Cc]|[Yy])\s*"
    r"([0-9OoQqDdIl|!ZzSsGgBb]{0,2})\s*"
    r"[-–—−~_=·.\s]\s*"
    r"([0-9OoQqDdIl|!ZzSsGgBb]{3,4})(?![A-Za-z0-9])"
)
_COMPACT_CARD_NUMBER_RE = re.compile(
    r"(?<![A-Za-z0-9])[hH]?"
    r"([Bb][Pp]|[Ss][Dd]|[Ee][Bb]|[Bb][Dd]|[Yy][Ss]|[Pp][Rr]|[Pp][Cc]|[Yy])"
    r"([0-9OoIl]{2})([0-9OoIl]{3})(?![A-Za-z0-9])"
)
_PURE_STAT_RE = re.compile(r"^[\d\s/+:.\-()]+$")
_BRACKET_STRIP_RE = re.compile(r"[【】\[\]「」『』<>|]")
_OCR_KEY_STRIP_RE = re.compile(
    r"[\s\u3000【】\[\]「」『』()（）<>＜＞|｜/／・:：;；,，.。!！?？~～〜\-−–—_■#＃+＋*＊'’\"“”]+"
)
_LEADING_BRACKET_TAG_RE = re.compile(r"^\[[^\]]+\]\s*")
_ARTS_DAMAGE_SUFFIX_RE = re.compile(r"[\s\u3000]+[0-9０-９+＋\-－×xX？?]+$")
_CLAUSE_SPLIT_RE = re.compile(r"[。、■]")
_HP_RE = re.compile(r"(?:HP|ＨＰ)\s*[:：]?\s*([0-9０-９]{2,3})", re.IGNORECASE)
_LIFE_RE = re.compile(r"(?:LIFE|ＬＩＦＥ)\s*[:：]?\s*([0-9０-９]{1,2})", re.IGNORECASE)

_TWO_DIGIT_PREFIXES = {"BP", "SD", "EB", "BD", "YS", "Y"}
_DIGIT_MAP = str.maketrans(
    {
        "O": "0",
        "o": "0",
        "Q": "0",
        "D": "0",
        "I": "1",
        "l": "1",
        "|": "1",
        "!": "1",
        "Z": "2",
        "z": "2",
        "S": "5",
        "s": "5",
        "G": "6",
        "B": "8",
    }
)
_NOISE_LINES = {
    "hp",
    "life",
    "debut",
    "1st",
    "2nd",
    "buzz",
    "spot",
    "limited",
    "hololive",
    "official",
    "card",
    "game",
    "cover",
    "corp",
    "推しホロメン",
    "ホロメン",
    "サポート",
    "エール",
    "アイテム",
    "スタッフ",
    "イベント",
    "ツール",
    "マスコット",
    "ファン",
}
_SKIP_PHRASE_LINE_PREFIXES = (
    "カードタイプ",
    "レアリティ",
    "色 ",
    "HP ",
    "LIFE ",
    "ホロパワー",
    "[ホロパワー",
    "スタートデッキ",
    "ライブスタートデッキ",
    "ブースターパック",
    "エクストラブースター",
    "LIMITED：",
    "LIMITED:",
)
_BOILERPLATE_PHRASE_KEYS = {
    "カードタイプ",
    "カードタイプ推しホロメン",
    "カードタイプホロメン",
    "カードタイプサポート",
    "カードタイプエール",
    "推しホロメン",
    "ホロメン",
    "サポート",
    "エール",
    "サポートアイテム",
    "サポートスタッフ",
    "サポートイベント",
    "サポートツール",
    "サポートマスコット",
    "サポートファン",
    "サポートアイテムlimited",
    "サポートイベントlimited",
    "サポートスタッフlimited",
    "limited",
    "limitedターンに1枚しか使えない",
    "レアリティ",
    "色",
    "タグ",
    "hp",
    "life",
    "bloomレベル",
    "debut",
    "1st",
    "2nd",
    "buzz",
    "spot",
    "バトンタッチ",
    "キーワード",
    "推しスキル",
    "sp推しスキル",
    "推しステージスキル",
    "コラボエフェクト",
    "ブルームエフェクト",
    "ギフト",
    "アーツ",
    "エクストラ",
    "能力テキスト",
    "ターンに1回",
    "ゲームに1回",
    "このホロメンはデッキに何枚でも入れられる",
}


@dataclass(frozen=True)
class OcrScoredCandidate:
    row: dict
    score: int


@dataclass(frozen=True)
class OcrMatchResult:
    auto_matched: dict | None
    candidates: list[OcrScoredCandidate]


@dataclass(frozen=True)
class _IndexedCardEntry:
    row: dict
    norm_name_ja: str
    name_ja_freq: int
    hp: str
    life: str
    stage: str
    phrases: tuple[tuple[str, int], ...]


def _normalize_prefix(raw: str) -> str:
    return raw.upper().replace("8", "B").replace("5", "S")


def _normalize_digits(raw: str) -> str:
    return raw.translate(_DIGIT_MAP)


def normalize_ocr_key(text: str) -> str:
    """Normalize Japanese/English OCR text for fuzzy-resistant signature matching."""
    if not text:
        return ""
    chars: list[str] = []
    for ch in text:
        code = ord(ch)
        if 0xFF01 <= code <= 0xFF5E:
            chars.append(chr(code - 0xFEE0))
        else:
            chars.append(ch)
    lowered = "".join(chars).lower()
    return _OCR_KEY_STRIP_RE.sub("", lowered)


def extract_card_number_candidates(raw_text: str) -> list[str]:
    """Extract canonical hololive OCG card number candidates (with or without leading 'h')."""
    text = (raw_text or "").strip()
    if not text:
        return []

    seen: set[str] = set()
    out: list[str] = []

    for match in _CARD_NUMBER_LOOSE_RE.finditer(text):
        prefix = _normalize_prefix(match.group(1))
        set_digits = _normalize_digits(match.group(2))
        num_digits = _normalize_digits(match.group(3))
        if not num_digits.isdigit():
            continue
        if set_digits and not set_digits.isdigit():
            continue
        if prefix in _TWO_DIGIT_PREFIXES and len(set_digits) != 2:
            continue
        if prefix not in _TWO_DIGIT_PREFIXES and set_digits and len(set_digits) != 2:
            continue
        candidate = f"h{prefix}{set_digits}-{num_digits}"
        if candidate not in seen:
            seen.add(candidate)
            out.append(candidate)

    for match in _COMPACT_CARD_NUMBER_RE.finditer(text):
        prefix = _normalize_prefix(match.group(1))
        set_digits = _normalize_digits(match.group(2))
        num_digits = _normalize_digits(match.group(3))
        if set_digits.isdigit() and num_digits.isdigit():
            candidate = f"h{prefix}{set_digits}-{num_digits}"
            if candidate not in seen:
                seen.add(candidate)
                out.append(candidate)

    return out


def extract_name_candidates(raw_text: str) -> list[str]:
    """Extract plausible Japanese/English card title lines from OCR text."""
    seen: set[str] = set()
    out: list[str] = []
    for raw_line in (raw_text or "").splitlines():
        cleaned = " ".join(_BRACKET_STRIP_RE.sub(" ", raw_line).split()).strip()
        if len(cleaned) < 2 or len(cleaned) > 36:
            continue
        if _PURE_STAT_RE.match(cleaned):
            continue
        lower = cleaned.lower()
        if lower in _NOISE_LINES:
            continue
        if lower.startswith("©") or "cover corp" in lower:
            continue
        if lower.startswith("hp ") or lower.startswith("life "):
            continue
        if cleaned not in seen:
            seen.add(cleaned)
            out.append(cleaned)
            if len(out) >= 12:
                break
    return out


def _extract_card_phrases(norm_name_ja: str, ja_text: str) -> list[str]:
    if not ja_text:
        return []
    found: set[str] = set()
    for raw_line in ja_text.splitlines():
        line = raw_line.strip()
        if not line or line.startswith("#") or line.startswith(_SKIP_PHRASE_LINE_PREFIXES):
            continue
        line_no_tag = _LEADING_BRACKET_TAG_RE.sub("", line).strip()
        if not line_no_tag:
            continue
        arts_title = _ARTS_DAMAGE_SUFFIX_RE.sub("", line_no_tag).strip()
        raw_candidates = [arts_title]
        if "。" in line_no_tag or "、" in line_no_tag or "■" in line_no_tag:
            for clause in _CLAUSE_SPLIT_RE.split(line_no_tag):
                stripped = clause.strip()
                if stripped:
                    raw_candidates.append(stripped)
        for cand in raw_candidates:
            key = normalize_ocr_key(cand)
            if not key or key in _BOILERPLATE_PHRASE_KEYS:
                continue
            if key == norm_name_ja:
                continue
            if key.startswith(("ホロパワー", "レアリティ", "カードタイプ", "スタートデッキ")):
                continue
            if key.isdigit():
                continue
            if 3 <= len(key) <= 24:
                found.add(key)
            elif len(key) > 24:
                found.add(key[:16])
    return list(found)


def _detect_card_stage(card_number: str, card_type: str, ja_text: str) -> str:
    ct = card_type or ""
    jt = ja_text or ""
    if "推し" in ct or "오시" in ct or "カードタイプ 推し" in jt:
        return "oshi"
    cn = (card_number or "").strip()
    if (len(cn) >= 3 and cn[:2].upper() == "HY" and cn[2].isdigit()) or "エール" in ct or "옐" in ct or "엘" in ct:
        return "yell"
    if "サポート" in ct or "서포트" in ct or "カードタイプ サポート" in jt:
        return "support"
    if "Buzz" in jt:
        return "buzz"
    if re.search(r"\b2nd\b", jt):
        return "2nd"
    if re.search(r"\b1st\b", jt):
        return "1st"
    if "Debut" in jt:
        return "debut"
    return ""


def _detect_observed_stage(raw_text: str, obs_life: str) -> str:
    low = raw_text.lower()
    if "推し" in raw_text or obs_life:
        return "oshi"
    if "サポート" in raw_text or "limited" in low:
        return "support"
    if "エール" in raw_text and "ホロメン" not in raw_text:
        return "yell"
    if "buzz" in low:
        return "buzz"
    if "2nd" in low:
        return "2nd"
    if "1st" in low:
        return "1st"
    if "debut" in low:
        return "debut"
    return ""


class CardOcrIndex:
    """In-memory multi-signal index for fast Japanese/English card OCR recognition."""

    def __init__(self, entries: list[_IndexedCardEntry], by_card_number: dict[str, dict]) -> None:
        self._entries = entries
        self._by_card_number = by_card_number

    def match(self, raw_text: str, *, is_photo_pick: bool = False) -> OcrMatchResult:
        if not raw_text or not raw_text.strip():
            return OcrMatchResult(auto_matched=None, candidates=[])

        # Tier 1: Canonical card number (with or without leading 'h')
        for cand in extract_card_number_candidates(raw_text):
            hit = self._by_card_number.get(cand.upper())
            if hit is not None:
                return OcrMatchResult(
                    auto_matched=dict(hit),
                    candidates=[OcrScoredCandidate(row=dict(hit), score=1000)],
                )

        # Tier 2: Japanese/English card name + skill/arts/effect phrases + HP/LIFE/stage
        ocr_blob = normalize_ocr_key(raw_text)
        if len(ocr_blob) < 2:
            return OcrMatchResult(auto_matched=None, candidates=[])

        ocr_lines = {
            norm_line
            for line in raw_text.splitlines()
            if len(norm_line := normalize_ocr_key(line)) >= 2
        }
        hp_match = _HP_RE.search(raw_text)
        life_match = _LIFE_RE.search(raw_text)
        obs_hp = normalize_ocr_key(hp_match.group(1)) if hp_match else ""
        obs_life = normalize_ocr_key(life_match.group(1)) if life_match else ""
        obs_stage = _detect_observed_stage(raw_text, obs_life)

        scored: list[OcrScoredCandidate] = []
        for entry in self._entries:
            score = 0
            phrase_hits = 0

            for phrase, freq in entry.phrases:
                if phrase in ocr_blob:
                    phrase_hits += 1
                    len_bonus = min(14, max(0, len(phrase) - 4) * 2)
                    if freq == 1:
                        score += 60 + len_bonus
                    elif freq <= 3:
                        score += 44 + len_bonus
                    elif freq <= 8:
                        score += 28
                    else:
                        score += 15

            has_name = False
            nja = entry.norm_name_ja
            line_exact_ja = bool(nja and nja in ocr_lines)
            blob_ja = bool(nja and ((len(nja) >= 4 and nja in ocr_blob) or (len(nja) >= 2 and phrase_hits > 0 and nja in ocr_blob)))

            if line_exact_ja or blob_ja:
                has_name = True
                base = 92 if entry.name_ja_freq == 1 else (62 if entry.name_ja_freq <= 3 else 44)
                score += base + (20 if line_exact_ja else 0)

            if not has_name and phrase_hits == 0:
                continue

            if obs_hp:
                if entry.hp == obs_hp:
                    score += 20
                elif entry.hp:
                    score -= 12

            if obs_life:
                if entry.life == obs_life:
                    score += 18
                elif entry.life:
                    score -= 10

            if obs_stage:
                if entry.stage == obs_stage:
                    score += 14
                elif entry.stage:
                    score -= 10

            if score >= 52:
                scored.append(OcrScoredCandidate(row=dict(entry.row), score=score))

        scored.sort(key=lambda item: (-item.score, str(item.row.get("card_number") or "")))
        top_candidates = scored[:3]
        auto_matched: dict | None = None
        if top_candidates:
            top = top_candidates[0]
            second_score = top_candidates[1].score if len(top_candidates) > 1 else 0
            margin = top.score - second_score
            if is_photo_pick:
                if (top.score >= 80 and margin >= 16) or (len(top_candidates) == 1 and top.score >= 56):
                    auto_matched = dict(top.row)
            else:
                if top.score >= 105 and margin >= 28:
                    auto_matched = dict(top.row)

        return OcrMatchResult(auto_matched=auto_matched, candidates=top_candidates)


def build_ocr_index(conn: sqlite3.Connection) -> CardOcrIndex:
    """Build a Japanese/English CardOcrIndex from all cards in SQLite."""
    has_ja = (
        conn.execute(
            "SELECT 1 FROM sqlite_master WHERE type='table' AND name='card_texts_ja'"
        ).fetchone()
        is not None
    )
    has_ko = (
        conn.execute(
            "SELECT 1 FROM sqlite_master WHERE type='table' AND name='card_texts_ko'"
        ).fetchone()
        is not None
    )
    ja_select = "COALESCE(ja.effect_text, '') AS ja_text" if has_ja else "'' AS ja_text"
    ja_join = "LEFT JOIN card_texts_ja ja ON ja.print_id = p.print_id" if has_ja else ""
    ko_select = "COALESCE(ko.name, '') AS name_ko" if has_ko else "'' AS name_ko"
    ko_join = "LEFT JOIN card_texts_ko ko ON ko.print_id = p.print_id" if has_ko else ""

    rows = conn.execute(
        f"""
        SELECT
            p.print_id,
            COALESCE(p.card_number, '') AS card_number,
            COALESCE(p.name_ja, '') AS name_ja,
            COALESCE(p.card_type, '') AS card_type,
            {ko_select},
            {ja_select}
        FROM prints p
        {ko_join}
        {ja_join}
        WHERE COALESCE(p.card_number, '') <> ''
        ORDER BY p.print_id
        """
    ).fetchall()

    name_ja_freq: Counter[str] = Counter()
    phrase_freq: Counter[str] = Counter()
    prepared: list[tuple[dict, str, str, str, str, list[str]]] = []
    by_card_number: dict[str, dict] = {}

    for r in rows:
        card_no = str(r["card_number"] or "").strip()
        name_ja = str(r["name_ja"] or "").strip()
        card_type = str(r["card_type"] or "").strip()
        ja_text = str(r["ja_text"] or "")

        row_dict = {
            "print_id": int(r["print_id"]),
            "card_number": card_no,
            "name_ja": name_ja,
            "name_ko": str(r["name_ko"] or "").strip(),
        }
        if card_no:
            by_card_number.setdefault(card_no.upper(), row_dict)

        nja = normalize_ocr_key(name_ja)
        if nja:
            name_ja_freq[nja] += 1

        phrases = _extract_card_phrases(nja, ja_text)
        for p in phrases:
            phrase_freq[p] += 1

        hp_m = _HP_RE.search(ja_text)
        life_m = _LIFE_RE.search(ja_text)
        hp = normalize_ocr_key(hp_m.group(1)) if hp_m else ""
        life = normalize_ocr_key(life_m.group(1)) if life_m else ""
        stage = _detect_card_stage(card_no, card_type, ja_text)
        prepared.append((row_dict, nja, hp, life, stage, phrases))

    indexed: list[_IndexedCardEntry] = []
    for row_dict, nja, hp, life, stage, phrases in prepared:
        kept_phrases = tuple((p, phrase_freq[p]) for p in phrases if phrase_freq[p] <= 18)
        indexed.append(
            _IndexedCardEntry(
                row=row_dict,
                norm_name_ja=nja,
                name_ja_freq=name_ja_freq[nja] if nja else 999,
                hp=hp,
                life=life,
                stage=stage,
                phrases=kept_phrases,
            )
        )

    return CardOcrIndex(entries=indexed, by_card_number=by_card_number)


def resolve_card_from_ocr_text(
    conn: sqlite3.Connection,
    raw_text: str,
    *,
    allow_name_fallback: bool = True,
) -> dict | None:
    """Resolve raw Japanese/English OCR text to a single matching card row from SQLite."""
    for candidate in extract_card_number_candidates(raw_text):
        rows = query_exact(conn, candidate, limit=10)
        if not rows:
            continue
        for row in rows:
            if str(row["card_number"]).lower() == candidate.lower():
                return dict(row)
        return dict(rows[0])

    if not allow_name_fallback:
        return None

    # Multi-signal Japanese/English signature index (card name + skill/arts/effect + HP/LIFE)
    index_result = build_ocr_index(conn).match(raw_text, is_photo_pick=True)
    if index_result.auto_matched is not None:
        return index_result.auto_matched
    if index_result.candidates:
        return index_result.candidates[0].row

    name_lines = extract_name_candidates(raw_text)
    for line in name_lines:
        rows = query_exact(conn, line, limit=10)
        for row in rows:
            if str(row["name_ja"] or "").strip():
                return dict(row)

    for line in name_lines:
        if len(line) < 3:
            continue
        rows = query_suggest(conn, line, limit=10)
        lower_line = line.lower()
        for row in rows:
            name_ja = str(row["name_ja"] or "").lower()
            if lower_line in name_ja:
                return dict(row)

    return None


def _windows_ocr_image(image_path: Path) -> str:
    if not sys.platform.startswith("win"):
        return ""
    escaped = str(image_path.resolve()).replace("'", "''")
    ps_script = (
        "$ErrorActionPreference='Stop';"
        "Add-Type -AssemblyName System.Runtime.WindowsRuntime;"
        "[void][Windows.Storage.StorageFile,Windows.Storage,ContentType=WindowsRuntime];"
        "[void][Windows.Graphics.Imaging.BitmapDecoder,Windows.Graphics.Imaging,ContentType=WindowsRuntime];"
        "[void][Windows.Media.Ocr.OcrEngine,Windows.Foundation,ContentType=WindowsRuntime];"
        "$asTask=[System.WindowsRuntimeSystemExtensions].GetMethods()|Where-Object{$_.Name -eq 'AsTask' -and $_.GetParameters().Count -eq 1 -and $_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation`1'}|Select-Object -First 1;"
        "function Await($op,$type){$t=$asTask.MakeGenericMethod($type).Invoke($null,@($op));$t.Wait();return $t.Result};"
        f"$file=Await ([Windows.Storage.StorageFile]::GetFileFromPathAsync('{escaped}')) ([Windows.Storage.StorageFile]);"
        "$stream=Await ($file.OpenAsync([Windows.Storage.FileAccessMode]::Read)) ([Windows.Storage.Streams.IRandomAccessStream]);"
        "$decoder=Await ([Windows.Graphics.Imaging.BitmapDecoder]::CreateAsync($stream)) ([Windows.Graphics.Imaging.BitmapDecoder]);"
        "$bitmap=Await ($decoder.GetSoftwareBitmapAsync()) ([Windows.Graphics.Imaging.SoftwareBitmap]);"
        "$engine=[Windows.Media.Ocr.OcrEngine]::TryCreateFromUserProfileLanguages();"
        "if($null -eq $engine){exit 0};"
        "$res=Await ($engine.RecognizeAsync($bitmap)) ([Windows.Media.Ocr.OcrResult]);"
        "$res.Lines | ForEach-Object { $_.Text }"
    )
    try:
        proc = subprocess.run(
            ["powershell", "-NoProfile", "-Command", ps_script],
            capture_output=True,
            text=True,
            encoding="utf-8",
            errors="replace",
            timeout=15,
            check=False,
        )
        if proc.returncode == 0 and proc.stdout.strip():
            return proc.stdout.strip()
    except Exception:
        pass
    return ""


def recognize_text_from_image(image_path: str | Path) -> str:
    """Extract text from a card image using available local OCR backends with filename fallback."""
    path = Path(image_path)
    if not path.exists() or not path.is_file():
        return ""

    # 1. RapidOCR (if installed)
    try:
        from rapidocr_onnxruntime import RapidOCR  # type: ignore

        engine = RapidOCR()
        result, _ = engine(str(path))
        if result:
            lines = [str(item[1]).strip() for item in result if len(item) >= 2 and str(item[1]).strip()]
            if lines:
                return "\n".join(lines)
    except Exception:
        pass

    # 2. pytesseract (if installed — Japanese & English only)
    try:
        import pytesseract  # type: ignore
        from PIL import Image

        with Image.open(path) as img:
            text = pytesseract.image_to_string(img, lang="jpn+eng") or ""
            if text.strip():
                return text.strip()
    except Exception:
        pass

    # 3. Windows built-in WinRT OCR (zero external pip deps)
    win_text = _windows_ocr_image(path)
    if win_text:
        return win_text

    # 4. Filename fallback (e.g. hBP01-001.png)
    if extract_card_number_candidates(path.stem):
        return path.stem
    return ""
