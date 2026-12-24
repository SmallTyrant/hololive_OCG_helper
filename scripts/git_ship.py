#!/usr/bin/env python3
"""AI를 거치지 않고 로컬에서 안전하게 검증·커밋·푸시·릴리즈를 수행하는 도구."""

from __future__ import annotations

import argparse
from contextlib import closing
from datetime import datetime
import fnmatch
import json
import os
from pathlib import Path
import re
import shutil
import sqlite3
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[1]
if str(ROOT) not in sys.path:
    sys.path.insert(0, str(ROOT))

FIXED_APK_URL = (
    "https://github.com/SmallTyrant/hololive_OCG_helper/releases/download/install_file1/app-release.apk"
)
VERSION_JSON_PATH = ROOT / "mobile" / "android" / "native-app" / "version.json"
RELEASE_NOTES_DIR = ROOT / ".github" / "release-notes" / "android"
ASSETS_DB_PATH = ROOT / "app" / "assets" / "hololive_ocg.sqlite"
DATA_DB_PATH = ROOT / "data" / "hololive_ocg.sqlite"

FORBIDDEN_EXACT_NAMES = {
    "keystore.properties",
    ".env",
    "data.zip",
}
FORBIDDEN_GLOBS = (
    "*.jks",
    "*.keystore",
    "*.p8",
    ".env.*",
    "*.sqlite1",
    "*-shm",
    "*-wal",
)
FORBIDDEN_DIR_PREFIXES = (
    "build/",
    "app/build/",
    "backups/",
    ".artifacts/",
    "android/kotlin/app/build/",
    "mobile/android/native-app/build/",
    "mobile/android/native-app/app/build/",
    "mobile/android/native-app/.gradle/",
    "mobile/ios/native-app/build/",
)
ANDROID_TRIGGER_PREFIXES = (
    "mobile/android/native-app/",
    "mobile/android/native/",
    ".github/release-notes/android/",
    ".github/workflows/build-android.yml",
)


def run_cmd(
    cmd: list[str],
    *,
    cwd: Path = ROOT,
    check: bool = True,
    capture: bool = False,
) -> subprocess.CompletedProcess[str]:
    env = {**os.environ, "PYTHONUTF8": "1"}
    return subprocess.run(
        cmd,
        cwd=cwd,
        check=check,
        text=True,
        encoding="utf-8",
        errors="replace",
        capture_output=capture,
        env=env,
    )


def parse_porcelain_paths() -> list[tuple[str, str]]:
    res = run_cmd(["git", "status", "--porcelain", "-uall"], capture=True)
    entries: list[tuple[str, str]] = []
    for raw_line in res.stdout.splitlines():
        if len(raw_line) < 4:
            continue
        status = raw_line[:2]
        path_part = raw_line[3:].strip()
        if " -> " in path_part:
            path_part = path_part.split(" -> ", 1)[1].strip()
        if path_part.startswith('"') and path_part.endswith('"'):
            path_part = path_part[1:-1]
        entries.append((status, path_part.replace("\\", "/")))
    return entries


def print_entries_preview(entries: list[tuple[str, str]], max_items: int = 25) -> None:
    non_deleted = [(st, p) for st, p in entries if "D" not in st]
    deleted = [(st, p) for st, p in entries if "D" in st]
    shown = non_deleted[:max_items]
    for st, path in shown:
        print(f"  {st} {path}")
    remaining_non_del = len(non_deleted) - len(shown)
    if remaining_non_del > 0:
        print(f"  ... 외 수정/추가 파일 {remaining_non_del}개")
    if deleted:
        sample_del = deleted[:5]
        for st, path in sample_del:
            print(f"  {st} {path}")
        if len(deleted) > len(sample_del):
            print(f"  ... 외 삭제/추적해제 파일 {len(deleted) - len(sample_del)}개 (총 변경 {len(entries)}개)")


def find_forbidden_paths(entries: list[tuple[str, str]]) -> list[str]:
    bad: list[str] = []
    for status, rel_path in entries:
        if "D" in status:
            continue
        lower = rel_path.lower()
        name = Path(rel_path).name.lower()
        if name in FORBIDDEN_EXACT_NAMES:
            bad.append(f"{rel_path} (금지 파일명)")
            continue
        if any(fnmatch.fnmatch(name, pat) for pat in FORBIDDEN_GLOBS):
            bad.append(f"{rel_path} (금지 확장자/시크릿)")
            continue
        if any(lower.startswith(prefix) for prefix in FORBIDDEN_DIR_PREFIXES):
            bad.append(f"{rel_path} (빌드 산출물/백업 경로)")
            continue
        if lower.startswith("data/") and lower.endswith(".sqlite"):
            bad.append(f"{rel_path} (로컬 전용 data DB)")
            continue
    return bad


def validate_assets_db() -> None:
    if not ASSETS_DB_PATH.exists():
        raise RuntimeError(f"DB 파일이 없습니다: {ASSETS_DB_PATH}")
    from app.services.schema import validate_app_schema

    with closing(sqlite3.connect(ASSETS_DB_PATH.resolve().as_uri() + "?mode=ro", uri=True)) as conn:
        validate_app_schema(conn)
        quick = conn.execute("PRAGMA quick_check").fetchone()
        if not quick or quick[0] != "ok":
            raise RuntimeError(f"DB 무결성(quick_check) 실패: {quick}")
        fk_issues = conn.execute("PRAGMA foreign_key_check").fetchall()
        if fk_issues:
            raise RuntimeError(f"DB 외래키 오류 {len(fk_issues)}건 발견")


def run_preflight_checks() -> None:
    steps = [
        ("Python 구문 검사", [sys.executable, "scripts/python_syntax_check.py"]),
        ("단위/회귀 테스트", [sys.executable, "-m", "unittest", "discover", "-s", "tests"]),
        ("덱 매수 제한 DB 감사", [sys.executable, "tools/audit_deck_limits.py"]),
    ]
    for title, cmd in steps:
        print(f"\n[검증] {title} ...")
        res = run_cmd(cmd, check=False)
        if res.returncode != 0:
            raise RuntimeError(f"{title} 실패 (exit={res.returncode})")
    print("\n[검증] SQLite 무결성 및 스키마 검사 ...")
    validate_assets_db()


def load_version_json() -> dict:
    data = json.loads(VERSION_JSON_PATH.read_text(encoding="utf-8"))
    if data.get("apkUrl") != FIXED_APK_URL:
        raise RuntimeError(
            f"version.json의 apkUrl이 고정 주소와 다릅니다:\n  현재: {data.get('apkUrl')}\n  필수: {FIXED_APK_URL}"
        )
    return data


def bump_semver(version_name: str, kind: str) -> str:
    m = re.fullmatch(r"(\d+)\.(\d+)\.(\d+)", version_name.strip())
    if not m:
        raise ValueError(f"올바르지 않은 버전 형식: {version_name}")
    major, minor, patch = (int(m.group(1)), int(m.group(2)), int(m.group(3)))
    if kind == "major":
        return f"{major + 1}.0.0"
    if kind == "minor":
        return f"{major}.{minor + 1}.0"
    return f"{major}.{minor}.{patch + 1}"


def apply_android_version_bump(
    *,
    bump_kind: str | None,
    explicit_version: str | None,
    notes_lines: list[str],
    dry_run: bool,
) -> tuple[str, int, Path]:
    data = load_version_json()
    cur_name = str(data["versionName"]).strip()
    cur_code = int(data["versionCode"])

    if explicit_version:
        if not re.fullmatch(r"\d+\.\d+\.\d+", explicit_version.strip()):
            raise ValueError(f"--set-version은 X.Y.Z 형식이어야 합니다: {explicit_version}")
        new_name = explicit_version.strip()
    else:
        new_name = bump_semver(cur_name, bump_kind or "patch")
    new_code = cur_code + 1

    notes_file = RELEASE_NOTES_DIR / f"{new_name}.md"
    bullets = "\n".join(f"- {line.strip().lstrip('- ').strip()}" for line in notes_lines if line.strip())
    if not bullets:
        bullets = "- 앱 안정성 및 기능 개선"
    notes_content = f"## Android v{new_name} (build {new_code})\n\n{bullets}\n"

    updated_json = {
        "tag": "install_file1",
        "versionName": new_name,
        "versionCode": new_code,
        "apkUrl": FIXED_APK_URL,
    }

    print(f"\n[버전업] Android {cur_name} (build {cur_code}) -> {new_name} (build {new_code})")
    print(f"[릴리즈 노트] {notes_file.relative_to(ROOT)}")
    if not dry_run:
        VERSION_JSON_PATH.write_bytes((json.dumps(updated_json, indent=2, ensure_ascii=False) + "\n").encode("utf-8"))
        RELEASE_NOTES_DIR.mkdir(parents=True, exist_ok=True)
        if not notes_file.exists():
            notes_file.write_bytes(notes_content.encode("utf-8"))
    return new_name, new_code, notes_file


def check_remote_release_collision(entries: list[tuple[str, str]]) -> str | None:
    touches_android = any(
        any(path.startswith(prefix) for prefix in ANDROID_TRIGGER_PREFIXES)
        for status, path in entries
        if "D" not in status
    )
    if not touches_android or shutil.which("gh") is None:
        return None
    try:
        data = load_version_json()
    except Exception:
        return None
    tag = f"android-v{data['versionName']}-build{data['versionCode']}"
    res = run_cmd(["gh", "release", "view", tag, "--json", "tagName"], check=False, capture=True)
    if res.returncode == 0:
        return tag
    return None


def upload_db_release(*, dry_run: bool) -> None:
    if shutil.which("gh") is None:
        raise RuntimeError("GitHub CLI(gh)가 설치되어 있지 않아 DB 릴리즈 업로드를 실행할 수 없습니다.")
    validate_assets_db()
    if DATA_DB_PATH.exists() and not dry_run:
        from app.services.sqlite_store import replace_database

        replace_database(ASSETS_DB_PATH, DATA_DB_PATH)
        print(f"[DB 동기화] {ASSETS_DB_PATH.relative_to(ROOT)} -> {DATA_DB_PATH.relative_to(ROOT)} 완료")

    cmd = ["gh", "release", "upload", "DB", str(ASSETS_DB_PATH), "--clobber"]
    print(f"\n[DB 업로드] {' '.join(cmd)}")
    if not dry_run:
        run_cmd(cmd)
        print("[DB 업로드] GitHub 'DB' 릴리즈 자산 갱신 완료")


def quick_commit_prompt(args: argparse.Namespace) -> None:
    print("=" * 60)
    print("  hololive OCG Helper — 빠른 커밋 & 푸시 (commit_push.cmd)")
    print("=" * 60)
    entries = parse_porcelain_paths()
    if not entries:
        print("\n현재 커밋할 변경 사항이 없습니다.")
        raise SystemExit(0)
    print(f"\n변경된 항목 ({len(entries)}개):")
    print_entries_preview(entries)
    default_msg = f"Update workspace ({datetime.now().strftime('%Y-%m-%d %H:%M')})"
    msg = input(f"\n커밋 메시지 입력 (엔터 시 '{default_msg}'): ").strip()
    args.message = msg or default_msg


def interactive_wizard(args: argparse.Namespace) -> None:
    print("=" * 60)
    print("  hololive OCG Helper — 로컬 Git 커밋·푸시·릴리즈 도구")
    print("=" * 60)
    entries = parse_porcelain_paths()
    if entries:
        print(f"\n현재 변경된 파일 ({len(entries)}개):")
        print_entries_preview(entries)
    else:
        print("\n현재 변경된 파일이 없습니다.")

    print("\n원하는 작업을 선택하세요:")
    print("  1) 일반 커밋 & 푸시 (버전 변경 없음)")
    print("  2) Android 패치 버전업(+0.0.1) + 릴리즈 노트 생성 + 커밋 & 푸시")
    print("  3) Android 버전업 + DB 릴리즈 업로드 + 커밋 & 푸시")
    print("  4) DB 릴리즈(hololive_ocg.sqlite)만 GitHub에 업로드")
    print("  q) 취소")
    choice = input("\n선택 [1/2/3/4/q]: ").strip().lower()
    if choice in ("", "q", "quit", "exit"):
        raise SystemExit(0)

    if choice == "4":
        args.only_upload_db = True
        return
    if choice in ("2", "3"):
        args.bump = "patch"
    if choice == "3":
        args.upload_db = True

    msg = input("\n커밋 메시지(릴리즈 노트에 함께 사용): ").strip()
    if not msg:
        print("커밋 메시지가 비어 있어 중단합니다.")
        raise SystemExit(1)
    args.message = msg

    watch_ans = input("푸시 후 GitHub Actions 완료까지 대기할까요? [y/N]: ").strip().lower()
    args.watch = watch_ans in ("y", "yes")


def watch_latest_runs() -> None:
    if shutil.which("gh") is None:
        print("[알림] gh CLI가 없어 Actions 모니터링을 건너뜁니다.")
        return
    import time

    time.sleep(4)
    res = run_cmd(
        ["gh", "run", "list", "--limit", "3", "--json", "databaseId,workflowName,status,headSha"],
        check=False,
        capture=True,
    )
    if res.returncode != 0:
        return
    head = run_cmd(["git", "rev-parse", "HEAD"], capture=True).stdout.strip()
    runs = json.loads(res.stdout or "[]")
    matching = [r for r in runs if r.get("headSha") == head]
    for run_info in matching:
        run_id = str(run_info["databaseId"])
        print(f"\n[Actions 대기] {run_info['workflowName']} ({run_id}) ...")
        run_cmd(["gh", "run", "watch", run_id, "--exit-status"], check=False)


def main() -> int:
    parser = argparse.ArgumentParser(
        description="AI 없이 로컬에서 검증·커밋·푸시·Android/DB 릴리즈를 수행합니다."
    )
    parser.add_argument("-m", "--message", help="Git 커밋 메시지")
    parser.add_argument("--quick-commit", action="store_true", help="빠른 일반 커밋 & 푸시 모드 (commit_push.cmd용)")
    parser.add_argument("--bump", choices=["patch", "minor", "major"], help="Android version.json 자동 버전업")
    parser.add_argument("--set-version", help="Android versionName 직접 지정 (예: 1.2.28)")
    parser.add_argument(
        "--note",
        action="append",
        default=[],
        help="릴리즈 노트 항목 추가 (여러 번 지정 가능, 미지정 시 커밋 메시지 사용)",
    )
    parser.add_argument("--upload-db", action="store_true", help="app/assets/hololive_ocg.sqlite를 DB 릴리즈에 업로드")
    parser.add_argument("--only-upload-db", action="store_true", help="커밋/푸시 없이 DB 릴리즈 업로드만 수행")
    parser.add_argument("--skip-checks", action="store_true", help="사전 Python 테스트/감사 생략")
    parser.add_argument("--no-push", action="store_true", help="로컬 커밋만 하고 git push 생략")
    parser.add_argument("--watch", action="store_true", help="푸시 후 gh run watch로 CI 결과 확인")
    parser.add_argument("-y", "--yes", action="store_true", help="확인 프롬프트 없이 즉시 진행")
    parser.add_argument("--dry-run", action="store_true", help="실제 변경/커밋/푸시 없이 시뮬레이션")
    args = parser.parse_args()

    if args.quick_commit and not args.message:
        quick_commit_prompt(args)
    else:
        interactive = (
            not args.message
            and not args.quick_commit
            and not args.bump
            and not args.set_version
            and not args.upload_db
            and not args.only_upload_db
        )
        if interactive:
            interactive_wizard(args)

    if args.only_upload_db:
        upload_db_release(dry_run=args.dry_run)
        return 0

    if not args.skip_checks:
        run_preflight_checks()

    if args.bump or args.set_version:
        notes = list(args.note) if args.note else ([args.message] if args.message else [])
        new_ver, new_code, _ = apply_android_version_bump(
            bump_kind=args.bump,
            explicit_version=args.set_version,
            notes_lines=notes,
            dry_run=args.dry_run,
        )
        if not args.message:
            args.message = f"Release Android {new_ver} (build {new_code})"

    entries = parse_porcelain_paths()
    if not entries and not args.dry_run:
        print("\n커밋할 변경 사항이 없습니다.")
        if args.upload_db:
            upload_db_release(dry_run=args.dry_run)
        return 0

    forbidden = find_forbidden_paths(entries)
    if forbidden:
        print("\n[차단] 커밋 금지 파일이 감지되어 중단합니다 (AGENTS.md 보안/산출물 규칙):")
        for item in forbidden:
            print(f"  - {item}")
        return 1

    if not (args.bump or args.set_version):
        collided_tag = check_remote_release_collision(entries)
        if collided_tag:
            print(
                f"\n[안내] 현재 Android 버전 태그({collided_tag})가 이미 게시되어 있으므로,\n"
                "       이번 푸시는 CI에서 빌드·테스트·서명 검증만 수행하고 새 APK 릴리즈 업로드는 건너뜁니다.\n"
                "       (새 APK 릴리즈를 원하면 git_ship.cmd의 2번 또는 '--bump patch'를 사용하세요.)"
            )

    if not args.message:
        print("[오류] 커밋 메시지(-m)가 필요합니다.")
        return 1

    branch = run_cmd(["git", "rev-parse", "--abbrev-ref", "HEAD"], capture=True).stdout.strip()
    print(f"\n[요약] 브랜치: {branch}")
    print(f"[요약] 커밋 메시지: {args.message}")
    print(f"[요약] 대상 파일 ({len(entries)}개):")
    print_entries_preview(entries)

    if args.dry_run:
        print("\n[DRY-RUN] 실제 git add / commit / push는 실행하지 않았습니다.")
        if args.upload_db:
            upload_db_release(dry_run=True)
        return 0

    if not args.yes:
        confirm = input("\n위 내용으로 스테이징·커밋" + ("" if args.no_push else "·푸시") + "를 진행할까요? [y/N]: ").strip().lower()
        if confirm not in ("y", "yes"):
            print("취소되었습니다.")
            return 0

    if args.upload_db:
        upload_db_release(dry_run=False)

    run_cmd(["git", "add", "-A"])
    staged_lines = run_cmd(["git", "diff", "--cached", "--name-status"], capture=True).stdout.splitlines()
    print(f"\n[스테이징 완료] 총 {len(staged_lines)}개 항목")
    for line in staged_lines[:25]:
        print(f"  {line}")
    if len(staged_lines) > 25:
        print(f"  ... 외 {len(staged_lines) - 25}개 항목")

    run_cmd(["git", "commit", "-m", args.message])
    short_sha = run_cmd(["git", "rev-parse", "--short", "HEAD"], capture=True).stdout.strip()
    print(f"[커밋 완료] {short_sha}")

    if not args.no_push:
        run_cmd(["git", "push", "origin", branch])
        print(f"[푸시 완료] origin/{branch} ({short_sha})")
        if args.watch:
            watch_latest_runs()

    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except KeyboardInterrupt:
        print("\n사용자 취소")
        raise SystemExit(130)
    except Exception as exc:
        print(f"\n[오류] {exc}", file=sys.stderr)
        raise SystemExit(1)
