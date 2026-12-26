"""Card OCR text matching and local image text extraction for hololive OCG cards."""

from __future__ import annotations

from pathlib import Path
import re
import sqlite3
import subprocess
import sys

from app.services.db import query_exact, query_suggest

_CARD_NUMBER_LOOSE_RE = re.compile(
    r"(?<![A-Za-z0-9])[hHnbk]\s*"
    r"([Bb8][Pp]|[Ss5][Dd]|[Ee][Bb8]|[Bb8][Dd]|[Yy][Ss5]|[Pp][Rr]|[Pp][Cc]|[Yy])\s*"
    r"([0-9OoQqDdIl|!ZzSsGgBb]{0,2})\s*"
    r"[-–—−~_=·.\s]\s*"
    r"([0-9OoQqDdIl|!ZzSsGgBb]{3,4})(?![A-Za-z0-9])"
)
_COMPACT_CARD_NUMBER_RE = re.compile(
    r"(?<![A-Za-z0-9])[hH]"
    r"([Bb][Pp]|[Ss][Dd]|[Ee][Bb]|[Bb][Dd]|[Yy][Ss]|[Pp][Rr]|[Pp][Cc]|[Yy])"
    r"([0-9OoIl]{2})([0-9OoIl]{3})(?![A-Za-z0-9])"
)
_PURE_STAT_RE = re.compile(r"^[\d\s/+:.\-()]+$")
_BRACKET_STRIP_RE = re.compile(r"[【】\[\]「」『』<>|]")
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
    "오시",
    "홀로멤",
    "서포트",
    "옐",
    "엘",
    "아이템",
    "스태프",
    "이벤트",
    "툴",
    "마스코트",
    "팬",
}


def _normalize_prefix(raw: str) -> str:
    return raw.upper().replace("8", "B").replace("5", "S")


def _normalize_digits(raw: str) -> str:
    return raw.translate(_DIGIT_MAP)


def extract_card_number_candidates(raw_text: str) -> list[str]:
    """Extract canonical hololive OCG card number candidates from OCR text."""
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
    """Extract plausible card title/name lines from OCR text for fallback matching."""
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


def resolve_card_from_ocr_text(
    conn: sqlite3.Connection,
    raw_text: str,
    *,
    allow_name_fallback: bool = True,
) -> dict | None:
    """Resolve raw OCR text to a single matching card row from SQLite."""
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

    name_lines = extract_name_candidates(raw_text)
    for line in name_lines:
        rows = query_exact(conn, line, limit=10)
        if rows:
            return dict(rows[0])

    for line in name_lines:
        if len(line) < 3:
            continue
        rows = query_suggest(conn, line, limit=10)
        lower_line = line.lower()
        for row in rows:
            name_ja = str(row["name_ja"] or "").lower()
            name_ko = str(row["name_ko"] or "").lower()
            if lower_line in name_ja or lower_line in name_ko:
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

    # 2. pytesseract (if installed)
    try:
        import pytesseract  # type: ignore
        from PIL import Image

        with Image.open(path) as img:
            text = pytesseract.image_to_string(img, lang="jpn+kor+eng") or ""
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
