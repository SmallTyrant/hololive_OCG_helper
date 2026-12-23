# app/services/pipeline.py
import os
import re
import shutil
import sqlite3
import subprocess
import sys
import json
import hashlib
import tempfile
from app.services.sqlite_store import replace_database
from app.services.schema import validate_app_schema
from datetime import datetime, timezone
from pathlib import Path
from typing import Iterator
from urllib.request import Request, urlopen
from urllib.error import URLError, HTTPError

CARD_NUMBER_RE = re.compile(r"\b[hH][A-Za-z]{1,5}\d{2}-\d{3}\b")
GITHUB_REPO = "SmallTyrant/hololive_OCG_helper"
DB_RELEASE_TAG = "DB"
DB_RELEASE_API = f"https://api.github.com/repos/{GITHUB_REPO}/releases/tags/{DB_RELEASE_TAG}"
LATEST_RELEASE_API = f"https://api.github.com/repos/{GITHUB_REPO}/releases/latest"
LATEST_DB_DIRECT_URL = f"https://github.com/{GITHUB_REPO}/releases/download/{DB_RELEASE_TAG}/hololive_ocg.sqlite"


def _fetch_latest_release(timeout: int = 20) -> dict | None:
    headers = {
        "User-Agent": "hOCG_H/1.1",
        "Accept": "application/vnd.github+json",
    }

    req = Request(DB_RELEASE_API, headers=headers)
    try:
        with urlopen(req, timeout=timeout) as response:
            payload = json.loads(response.read().decode("utf-8"))
            if isinstance(payload, dict):
                return payload
    except Exception:
        return None
    return None


def _release_db_info_from_payload(release: dict) -> dict:
    tag = str(release.get("tag_name") or "latest")
    published_at = str(release.get("published_at") or "")
    created_at = str(release.get("created_at") or "")

    asset_name, asset_url = _pick_release_db_asset(release)

    asset_updated_at = ""
    asset_digest = ""
    for asset in release.get("assets") or []:
        name = str(asset.get("name") or "")
        url = str(asset.get("browser_download_url") or "")
        if (asset_name and name == asset_name) or (asset_url and url == asset_url):
            asset_updated_at = str(asset.get("updated_at") or "")
            raw_digest = str(asset.get("digest") or "").strip()
            if raw_digest.lower().startswith("sha256:"):
                asset_digest = raw_digest.split(":", 1)[1].strip().lower()
            elif raw_digest:
                asset_digest = raw_digest.lower()
            break

    return {
        "tag": tag,
        "asset_name": asset_name,
        "asset_url": asset_url,
        "asset_updated_at": asset_updated_at,
        "asset_digest": asset_digest,
        "published_at": published_at,
        "created_at": created_at,
    }


def file_sha256(path: str | Path, *, chunk_size: int = 1024 * 256) -> str | None:
    target = Path(path)
    if not target.exists() or not target.is_file() or target.stat().st_size == 0:
        return None
    hasher = hashlib.sha256()
    with open(target, "rb") as f:
        while True:
            chunk = f.read(chunk_size)
            if not chunk:
                break
            hasher.update(chunk)
    return hasher.hexdigest()


def _normalize_hash_text(value: str | None) -> str:
    text = str(value or "").strip().lower()
    if text.startswith("sha256:"):
        text = text.split(":", 1)[1].strip()
    return text


def _parse_iso_datetime(value: str | None) -> datetime | None:
    text = str(value or "").strip()
    if not text:
        return None
    if text.endswith("Z"):
        text = text[:-1] + "+00:00"
    try:
        dt = datetime.fromisoformat(text)
    except Exception:
        return None
    if dt.tzinfo is None:
        dt = dt.replace(tzinfo=timezone.utc)
    return dt.astimezone(timezone.utc)


def _read_local_release_meta(db_path: str) -> dict[str, str]:
    target = Path(db_path)
    if not target.exists() or not target.is_file() or target.stat().st_size == 0:
        return {}

    try:
        conn = sqlite3.connect(target)
    except Exception:
        return {}

    try:
        row = conn.execute(
            "SELECT 1 FROM sqlite_master WHERE type='table' AND name='meta'"
        ).fetchone()
        if not row:
            return {}
        rows = conn.execute(
            "SELECT key, value FROM meta WHERE key IN (?,?,?,?,?)",
            (
                "release_tag",
                "release_asset_updated_at",
                "release_published_at",
                "release_created_at",
                "release_asset_digest",
            ),
        ).fetchall()
        return {
            str(key): str(value or "").strip()
            for key, value in rows
            if str(key or "").strip()
        }
    except Exception:
        return {}
    finally:
        conn.close()


def _local_release_timestamp(db_path: str, meta: dict[str, str]) -> datetime | None:
    for key in ("release_asset_updated_at", "release_published_at", "release_created_at"):
        dt = _parse_iso_datetime(meta.get(key))
        if dt is not None:
            return dt

    try:
        modified = datetime.fromtimestamp(Path(db_path).stat().st_mtime, tz=timezone.utc)
        return modified
    except Exception:
        return None


def _remote_release_timestamp(release_info: dict) -> datetime | None:
    for key in ("asset_updated_at", "published_at", "created_at"):
        dt = _parse_iso_datetime(release_info.get(key))
        if dt is not None:
            return dt
    return None


def check_db_hash_update_needed(db_path: str) -> dict:
    local_hash = file_sha256(db_path)
    if not local_hash:
        return {
            "status": "missing_local",
            "needs_update": True,
            "local_hash": None,
            "remote_hash": None,
            "reason": "local DB is missing",
        }

    info = get_latest_release_db_info()
    if not info:
        return {
            "status": "remote_unavailable",
            "needs_update": False,
            "local_hash": local_hash,
            "remote_hash": None,
            "reason": "failed to fetch latest release info",
        }

    remote_hash = _normalize_hash_text(str(info.get("asset_digest") or ""))
    if not remote_hash:
        local_meta = _read_local_release_meta(db_path)
        remote_ts = _remote_release_timestamp(info)
        local_ts = _local_release_timestamp(db_path, local_meta)
        if remote_ts is not None and local_ts is not None and remote_ts > local_ts:
            return {
                "status": "remote_hash_unavailable_remote_newer",
                "needs_update": True,
                "local_hash": local_hash,
                "remote_hash": None,
                "reason": "release timestamp is newer and digest is unavailable",
            }
        return {
            "status": "remote_hash_unavailable",
            "needs_update": False,
            "local_hash": local_hash,
            "remote_hash": None,
            "reason": "latest release digest is unavailable",
        }

    local_meta = _read_local_release_meta(db_path)
    local_meta_hash = _normalize_hash_text(local_meta.get("release_asset_digest"))
    if local_hash == remote_hash:
        hash_match_mode = "file"
    elif local_meta_hash and local_meta_hash == remote_hash:
        hash_match_mode = "meta"
    else:
        hash_match_mode = ""

    hash_matched = bool(hash_match_mode)

    if not hash_matched:
        return {
            "status": "mismatch",
            "needs_update": True,
            "local_hash": local_hash,
            "remote_hash": remote_hash,
            "reason": "hash mismatch",
        }

    remote_ts = _remote_release_timestamp(info)
    local_ts = _local_release_timestamp(db_path, local_meta)
    if remote_ts is not None and local_ts is not None and remote_ts > local_ts:
        return {
            "status": "remote_newer",
            "needs_update": True,
            "local_hash": local_hash,
            "remote_hash": remote_hash,
            "reason": "release timestamp is newer than local DB metadata",
        }

    return {
        "status": "up_to_date",
        "needs_update": False,
        "local_hash": local_hash,
        "remote_hash": remote_hash,
        "reason": "hash matched" if hash_match_mode == "file" else "hash matched via local meta",
    }


def get_latest_release_db_info() -> dict | None:
    release = _fetch_latest_release(timeout=20)
    if release is None:
        return None

    try:
        return _release_db_info_from_payload(release)
    except Exception:
        return None


def _write_release_meta(db_path: Path, release_info: dict) -> None:
    try:
        conn = sqlite3.connect(db_path)
    except Exception:
        return

    try:
        conn.execute(
            "CREATE TABLE IF NOT EXISTS meta (key TEXT PRIMARY KEY, value TEXT NOT NULL)"
        )
        items = {
            "release_tag": str(release_info.get("tag") or "").strip(),
            "release_asset_name": str(release_info.get("asset_name") or "").strip(),
            "release_asset_updated_at": str(release_info.get("asset_updated_at") or "").strip(),
            "release_asset_digest": str(release_info.get("asset_digest") or "").strip(),
            "release_published_at": str(release_info.get("published_at") or "").strip(),
            "release_created_at": str(release_info.get("created_at") or "").strip(),
        }
        for key, value in items.items():
            if not value:
                continue
            conn.execute(
                """
                INSERT INTO meta(key, value)
                VALUES(?, ?)
                ON CONFLICT(key) DO UPDATE SET value = excluded.value
                """,
                (key, value),
            )
        conn.commit()
    except Exception as _meta_err:
        print(f"[WARN] release meta 저장 실패 (무시): {_meta_err}", flush=True)
    finally:
        conn.close()

def _py() -> str:
    return sys.executable

def _mask_card_numbers(text: str) -> str:
    return CARD_NUMBER_RE.sub("[REDACTED]", text)

def _stream_output(process: subprocess.Popen[str]) -> Iterator[str]:
    if process.stdout is None:
        raise RuntimeError("process stdout not available")
    for line in process.stdout:
        yield _mask_card_numbers(line.rstrip("\n"))

def _run_tool(
    cmd: list[str],
    root: Path,
    env: dict[str, str],
    label: str,
) -> Iterator[str]:
    process = subprocess.Popen(
        cmd,
        cwd=str(root),
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
        text=True,
        encoding="utf-8",
        errors="replace",
        env=env,
    )
    for line in _stream_output(process):
        yield line
    rc = process.wait()
    if rc != 0:
        raise RuntimeError(f"{label} failed rc={rc}")


def _pick_release_db_asset(release: dict) -> tuple[str, str]:
    assets = release.get("assets") or []
    if not assets:
        raise RuntimeError("latest release has no assets")

    preferred_names = ("hololive_ocg.sqlite",)
    db_extensions = (".sqlite", ".sqlite3", ".db")

    for preferred in preferred_names:
        for asset in assets:
            name = str(asset.get("name") or "")
            url = str(asset.get("browser_download_url") or "")
            if name == preferred and url:
                return name, url

    for asset in assets:
        name = str(asset.get("name") or "")
        url = str(asset.get("browser_download_url") or "")
        if url and any(name.endswith(ext) for ext in db_extensions):
            return name, url

    names = ", ".join(str(a.get("name") or "") for a in assets)
    raise RuntimeError(f"no sqlite asset in latest release: {names}")


def _validate_sqlite(path: Path) -> None:
    if not path.exists() or not path.is_file() or path.stat().st_size == 0:
        raise RuntimeError("downloaded DB file is missing or empty")
    with open(path, "rb") as f:
        head = f.read(16)
    if head != b"SQLite format 3\x00":
        raise RuntimeError("downloaded file is not a valid SQLite database")

    conn = sqlite3.connect(path)
    try:
        try:
            validate_app_schema(conn)
        except ValueError as ex:
            raise RuntimeError(f"downloaded {ex}") from ex
        if conn.execute("PRAGMA quick_check").fetchone()[0] != "ok":
            raise RuntimeError("downloaded DB failed SQLite integrity check")
    finally:
        conn.close()


def _download_latest_release_db(db_path: str) -> tuple[str, str]:
    release = _fetch_latest_release(timeout=20)
    release_info = None

    if release is not None:
        try:
            release_info = _release_db_info_from_payload(release)
            asset_name = str(release_info.get("asset_name") or "hololive_ocg.sqlite")
            asset_url = str(release_info.get("asset_url") or LATEST_DB_DIRECT_URL)
            tag = str(release_info.get("tag") or "latest")
        except Exception:
            asset_name, asset_url = "hololive_ocg.sqlite", LATEST_DB_DIRECT_URL
            tag = str(release.get("tag_name") or "latest")
    else:
        asset_name, asset_url = "hololive_ocg.sqlite", LATEST_DB_DIRECT_URL
        tag = "latest"

    target = Path(db_path)
    target.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.NamedTemporaryFile(dir=target.parent, prefix=target.name + ".", suffix=".download", delete=False) as staged:
        tmp = Path(staged.name)

    dl_req = Request(
        asset_url,
        headers={
            "User-Agent": "hOCG_H/1.1",
            "Accept": "application/octet-stream",
        },
    )
    try:
        with urlopen(dl_req, timeout=120) as response, open(tmp, "wb") as f:
            while True:
                chunk = response.read(1024 * 256)
                if not chunk:
                    break
                f.write(chunk)
        _validate_sqlite(tmp)
        expected_digest = _normalize_hash_text((release_info or {}).get("asset_digest"))
        if expected_digest and file_sha256(tmp) != expected_digest:
            raise RuntimeError("downloaded DB SHA-256 mismatch")
        if release_info is not None:
            _write_release_meta(tmp, release_info)
        replace_database(tmp, target)
    except HTTPError as ex:
        raise RuntimeError(f"DB asset HTTP {ex.code}") from ex
    except URLError as ex:
        raise RuntimeError(f"DB asset download failed: {ex}") from ex
    finally:
        if tmp.exists():
            try:
                tmp.unlink()
            except Exception:
                pass

    return tag, asset_name


def _find_project_root_with_tools() -> tuple[Path, Path, Path] | None:
    pipeline_file = Path(__file__).resolve()
    candidates = [
        pipeline_file.parents[2],  # project root in local dev
        pipeline_file.parents[1],  # app root in packaged app
        pipeline_file.parents[2] / "app",  # fallback for unusual layouts
    ]
    seen: set[Path] = set()
    for root in candidates:
        if root in seen:
            continue
        seen.add(root)
        tool_scrape = root / "tools" / "card_pipeline.py"
        tool_ko = root / "tools" / "namuwiki_ko_import.py"
        if tool_scrape.exists() and tool_ko.exists():
            return root, tool_scrape, tool_ko
    return None


def _find_bundled_db() -> Path | None:
    pipeline_file = Path(__file__).resolve()
    roots = [
        pipeline_file.parents[1],  # .../app
        pipeline_file.parents[2],  # .../ (project root or extracted bundle root)
    ]
    candidates = [
        roots[0] / "assets" / "hololive_ocg.sqlite",
        roots[1] / "assets" / "hololive_ocg.sqlite",
        roots[1] / "app" / "assets" / "hololive_ocg.sqlite",
        roots[1] / "data" / "hololive_ocg.sqlite",
    ]
    for candidate in candidates:
        if candidate.exists() and candidate.is_file() and candidate.stat().st_size > 0:
            return candidate
    return None


def _restore_db_from_bundle(db_path: str) -> Path | None:
    source = _find_bundled_db()
    if source is None:
        return None
    target = Path(db_path)
    target.parent.mkdir(parents=True, exist_ok=True)
    if source.resolve() == target.resolve():
        return source
    shutil.copyfile(source, target)
    return source


def run_update_and_refine(
    db_path: str,
    delay: float = 0.1,
    workers: int = 8,
    *,
    ko_page: str | None = None,
    ko_page_file: str | None = None,
    ko_overwrite: bool = False,
    ko_sheet_url: str | None = None,
    ko_sheet_gid: str | None = None,
):
    """
    1) GitHub Releases 최신 DB 다운로드
    2) 실패 시 로컬 tools 갱신 파이프라인 fallback
    stdout 라인 단위로 yield
    """
    try:
        yield "[INFO] GitHub Releases에서 최신 DB 확인 중..."
        tag, asset_name = _download_latest_release_db(db_path)
        yield f"[INFO] 다운로드 완료: {asset_name} (release: {tag})"
        yield "[DONE] DB 갱신 완료"
        return
    except Exception as ex:
        yield f"[WARN] 릴리즈 DB 다운로드 실패: {ex}"

    located = _find_project_root_with_tools()
    if located is None:
        existing_db = Path(db_path)
        if existing_db.exists() and existing_db.is_file() and existing_db.stat().st_size > 0:
            yield "[INFO] DB 갱신 도구가 번들에 없어 기존 DB를 유지합니다."
            return
        restored = _restore_db_from_bundle(db_path)
        if restored is not None:
            yield f"[INFO] 모바일 번들 DB 복원: {restored}"
            yield "[DONE] DB 복원 완료"
            return
        expected_root = Path(__file__).resolve().parents[2]
        raise FileNotFoundError(
            f"missing: {expected_root / 'tools' / 'card_pipeline.py'}; no bundled DB found"
        )

    root, tool_scrape, tool_ko = located

    env = {**os.environ, "PYTHONUTF8": "1", "PYTHONIOENCODING": "utf-8"}
    db_path = str(Path(db_path).expanduser().resolve())

    # 1) scrape
    cmd1 = [
        _py(),
        str(tool_scrape),
        "--db",
        db_path,
        "--delay",
        str(delay),
    ]
    yield from _run_tool(cmd1, root, env, "scrape")

    # Structured source fields are already normalized by card_pipeline.
    # Do not apply the legacy full-page text cleaner a second time.

    sheet_url = ko_sheet_url or os.environ.get("HOCG_KO_SHEET_URL")
    sheet_gid = ko_sheet_gid or os.environ.get("HOCG_KO_SHEET_GID")

    if ko_page or ko_page_file or sheet_url:
        cmd3 = [_py(), str(tool_ko), "--db", db_path]
        if ko_page:
            cmd3.extend(["--page", ko_page])
        if ko_page_file:
            cmd3.extend(["--page-file", ko_page_file])
        if sheet_url:
            cmd3.extend(["--sheet-url", sheet_url])
        if sheet_gid:
            cmd3.extend(["--sheet-gid", sheet_gid])
        if ko_overwrite:
            cmd3.append("--overwrite")
        yield from _run_tool(cmd3, root, env, "namuwiki import")
