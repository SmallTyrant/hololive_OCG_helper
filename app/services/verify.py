from __future__ import annotations

from pathlib import Path
import sqlite3
from app.services.schema import validate_app_schema


def inspect_db(path: str) -> list[str]:
    issues: list[str] = []
    if not path or not path.strip():
        return ["DB 경로가 비어있습니다."]

    db_path = Path(path)
    try:
        if not db_path.exists() or not db_path.is_file() or db_path.stat().st_size == 0:
            return ["DB 파일이 없거나 비어 있습니다."]
        conn = sqlite3.connect(db_path.resolve().as_uri() + "?mode=ro", uri=True)
        try:
            validate_app_schema(conn)
            if conn.execute("PRAGMA quick_check").fetchone()[0] != "ok":
                issues.append("DB 무결성 검사를 통과하지 못했습니다.")
        finally:
            conn.close()
    except Exception as ex:
        issues.append(f"DB 점검 실패: {ex}")
    return issues


def inspect_data_root(data_root: Path) -> list[str]:
    issues: list[str] = []
    try:
        data_root.mkdir(parents=True, exist_ok=True)
    except Exception as ex:
        issues.append(f"데이터 폴더 생성 실패: {ex}")
    return issues


def run_startup_checks(db_path: str, data_root: Path) -> list[str]:
    issues: list[str] = []
    issues.extend(inspect_data_root(data_root))
    issues.extend(inspect_db(db_path))
    return issues
