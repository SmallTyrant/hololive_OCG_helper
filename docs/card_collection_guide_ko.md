# Python 카드 수집 상세 사용법

이 문서는 `tools/card_pipeline.py`로 공식 카드 목록을 수집해 SQLite DB를 만들거나 갱신하는 방법을 설명합니다. 명령은 저장소 루트에서 실행합니다. Windows 예제는 PowerShell 기준입니다.

## GUI: 나무위키 주소로 업데이트

Windows에서는 저장소 루트의 **`card_collector.cmd`를 더블클릭**하면 카드 수집 창이 열립니다. 처음에는 아래 명령으로 의존성을 설치하세요. `.venv`가 있으면 실행 파일은 해당 가상환경의 Python을 우선 사용하므로, 그 환경에 의존성을 설치해야 합니다.

```powershell
python -m pip install requests beautifulsoup4
python tools/card_collector_gui.py

# 가상환경을 사용할 경우
.\.venv\Scripts\python.exe -m pip install requests beautifulsoup4
.\.venv\Scripts\python.exe tools/card_collector_gui.py

# 시작할 DB 지정
python tools/card_collector_gui.py --db data/trial.sqlite
```

GUI는 Python 표준 Tkinter를 사용하며 Flet이나 AI API 키가 필요하지 않습니다. Tkinter가 빠진 Python에서는 `ModuleNotFoundError: tkinter`가 표시됩니다. Windows Python 설치의 Tcl/Tk 구성 요소를 추가하고, Linux에서는 배포판의 Tkinter 패키지(예: `python3-tk`)를 설치하세요.

1. **저장할 DB**에서 기존 카드 DB 또는 새 파일 경로를 선택합니다. 기본값은 저장소의 `data/hololive_ocg.sqlite`입니다. 설치 앱이 사용하는 DB와 다를 수 있으므로 대상 경로를 확인하세요.
2. **나무위키 주소로 업데이트** 탭에 카드 표가 있는 `https://namu.wiki/w/문서명` 주소를 붙여 넣습니다. 여러 주소는 한 줄에 하나씩 넣습니다. 문서 이름의 한글·인코딩된 주소 모두 지원하며 중복 주소와 `#문단`은 정리합니다.
3. **기존 한국어 이름·효과를 수집한 내용으로 업데이트**는 기본으로 켜져 있습니다. 기존 번역을 보존하고 없는 번역만 채우려면 끕니다. 빈 효과로 기존 내용을 지우지는 않습니다.
4. **DB에 없는 카드는 공식 전체 목록에서 찾아 추가**도 기본으로 켜져 있습니다. 새 카드의 일본어 정보·이미지 URL을 공식 목록에서 찾아 한국어 내용과 함께 저장합니다. 기존 카드만 갱신할 때는 공식 목록을 다시 수집하지 않습니다. 새 DB 생성도 가능하지만 공식 전체 목록 수집에 수 분 걸릴 수 있습니다.
5. **미리 검사 (저장 안 함)**로 수집·매칭·DB 저장 검증을 실행할 수 있습니다. 이 버튼은 대상 DB나 백업 파일을 만들거나 변경하지 않습니다. 이후 **DB 업데이트**를 누르면 자료를 다시 수집해 반영합니다.
6. 완료 후 화면에서 새 카드 수, 공식 정보 처리 수, 한국어 반영 수와 백업 경로를 확인합니다. 한국어 반영 수는 실제 내용이 달라진 행 수와 같지 않을 수 있습니다.

기존 DB를 변경하기 전에 같은 폴더의 `backups/<DB이름>-<시간>-<고유값>.sqlite`로 SQLite 백업을 만듭니다. WAL에 커밋된 내용도 포함합니다. 백업에 실패하면 저장하지 않습니다. 백업은 자동 삭제하지 않으므로 필요에 따라 관리하세요.

수집은 별도 스레드에서 실행되므로 진행 중에도 창이 반응합니다. **수집 중단**은 진행 중인 HTTP 요청/재시도가 끝난 뒤 적용합니다. 백업·최종 저장 단계에서는 중단 버튼을 비활성화하고 완료를 기다립니다. 실행 중 창을 닫으면 수집 중단을 요청하며, 작업이 끝난 뒤 다시 닫을 수 있습니다.

입력한 문서만 읽으며 목록 문서의 하위 링크를 자동 순회하지 않습니다. 따라서 카드 목록 링크만 있는 문서라면 실제 카드 표가 있는 하위 문서 주소를 입력하세요. 문단 주소도 문서 전체를 읽습니다. 여러 문서에서 같은 카드의 내용이 충돌하거나 공식 목록에도 없는 카드 번호가 있으면 이번 실행 전체를 중단합니다. 사이트의 403/429 또는 접근 제한 화면을 정상 데이터로 저장하거나 제한을 우회하지 않습니다. 실패 원인은 진행 기록에 표시됩니다. URL 접근이 차단된 경우 아래의 로컬 `--ko-html` 방식으로 준비한 자료를 사용할 수 있습니다.

**공식 카드 수집** 탭은 `all` 또는 팩 코드만 입력해 공식 일본어 DB를 생성·갱신하는 기능입니다. 이 탭에서는 나무위키 주소와 한국어 덮어쓰기 옵션을 사용하지 않습니다.

GUI 회귀 확인은 데스크톱 세션에서 `python scripts/smoke_card_collector_gui.py`로 실행할 수 있습니다. 숨겨진 Tk 창, 임시 DB, 테스트 HTML로 버튼과 작업 스레드의 성공·실패·중단 처리를 확인하며 실제 사이트나 프로젝트 DB에는 접근하지 않습니다. 전체 자동 테스트는 `python -m unittest discover -s tests -v`입니다.

## 1. 처리하는 데이터와 필요한 환경

Python 3.10 이상, `requests`, `beautifulsoup4`가 필요합니다. SQLite는 Python 기본 모듈을 사용합니다. AI 서비스, API 키, 브라우저 자동화, Flet 설치는 카드 수집에 필요하지 않습니다.

공식 목록 HTML에서 카드 번호·일본어 이름·유형·색·상품·레어리티·태그·이미지 URL·일본어 효과를 읽습니다. 아이콘의 alt 텍스트도 효과에 포함합니다. 이미지 파일 자체는 다운로드하지 않습니다. 카드 번호가 같은 여러 일러스트는 하나의 카드와 일러스트 목록으로 정리합니다.

한국어는 이미 작성된 HTML 자료를 `--ko-html`로 제공하면 카드 번호로 연결합니다. 일본어를 한국어로 자동 번역하지 않습니다. 한국어 자료가 없어도 일본어 데이터만으로 DB 생성이 가능합니다.

## 2. 설치

저장소 폴더로 이동한 뒤 Python 버전을 확인합니다.

```powershell
Set-Location "C:\Users\perli\Desktop\hololive_OCG_helper"
python --version
python -m venv .venv
.\.venv\Scripts\python.exe -m pip install requests beautifulsoup4
.\.venv\Scripts\python.exe tools/card_pipeline.py --help
```

이후 예제의 `python` 대신 `.\.venv\Scripts\python.exe`를 사용하면 가상환경 활성화나 PowerShell 실행 정책 변경이 필요 없습니다. 이미 의존성이 설치된 Python을 사용한다면 가상환경 생성은 생략해도 됩니다.

macOS/Linux에서는 `python3 -m venv .venv`, `.venv/bin/python -m pip install requests beautifulsoup4`를 사용하고 아래 명령의 `python`을 `.venv/bin/python`으로 바꿉니다.

## 3. 가장 먼저 실행할 예제

기존 배포 DB와 별도의 새 파일로 시험하는 예제입니다.

```powershell
# hBP09 팩을 읽고 메모리 DB에 저장해 검증합니다. DB 파일은 만들지 않습니다.
python tools/card_pipeline.py --db data/trial.sqlite --expansion hBP09 --dry-run

# 같은 팩을 실제 파일에 저장합니다. 부모 폴더도 자동 생성됩니다.
python tools/card_pipeline.py --db data/trial.sqlite --expansion hBP09
```

`--dry-run` 결과의 `added`는 실제 반영 시 추가될 카드 수입니다. 해당 옵션이 없으면 실제로 쓰기 때문에 첫 실행의 경로와 옵션을 확인하세요. 중간에 SQL 오류가 나면 이번 실행의 카드·번역·일러스트·스키마 변경을 롤백합니다. 새 경로에서는 실패 후 빈 DB 파일만 남을 수 있습니다.

팩 하나를 수집해도 그 팩에 재록된 다른 카드 번호가 포함될 수 있습니다. 예를 들어 hBP09 수집 결과에 hBP01 카드가 들어오는 것은 정상입니다. `set_code`는 재록 팩이 아니라 카드 번호의 접두어를 기준으로 합니다.

## 4. 기존 DB 백업 및 갱신

`data/hololive_ocg.sqlite`를 갱신하기 전에 백업을 남길 수 있습니다. 아래 코드는 SQLite backup API를 사용하므로 WAL에 기록된 커밋 내용도 포함합니다. 백업 이름은 실행마다 바꾸세요. 이미 존재하는 백업 경로이면 중단합니다.

```powershell
@'
from contextlib import closing
from pathlib import Path
import sqlite3

source = Path("data/hololive_ocg.sqlite").resolve()
backup = Path("data/hololive_before_crawl.sqlite").resolve()
if backup.exists():
    raise SystemExit("Backup already exists: choose a new filename")
with closing(sqlite3.connect(source.as_uri() + "?mode=ro", uri=True)) as src:
    with closing(sqlite3.connect(backup)) as dst:
        src.backup(dst)
print(backup)
'@ | python -
```

기존 DB를 기준으로 시험한 뒤 같은 명령에서 `--dry-run`을 빼면 반영됩니다.

```powershell
python tools/card_pipeline.py --db data/hololive_ocg.sqlite --expansion hBP09 --dry-run
python tools/card_pipeline.py --db data/hololive_ocg.sqlite --expansion hBP09
```

기존 `print_id`와 한국어 번역을 기본 보존하며 카드 번호가 같은 카드는 갱신합니다. 기존 카드나 다른 팩의 데이터를 삭제하지 않습니다. 이미 저장된 대표 일러스트는 유지하고 상품 정보를 합칩니다. 다시 실행해도 카드 번호별 행은 중복 삽입되지 않습니다.

다른 프로그램에서 DB를 쓰고 있으면 `database is locked`가 발생할 수 있습니다. 해당 프로그램의 DB 갱신/편집을 종료한 뒤 재실행하세요. 앱이 DB를 메모리에 캐시한다면 갱신 후 앱을 다시 실행해 결과를 확인합니다.

## 5. 팩 코드와 전체 수집

`--expansion`에는 공식 목록 URL의 `expansion=` 값을 넣습니다. 예시는 `hSD01`, `hBP08`, `hEB01`, `hBP09`입니다. 사이트에 아직 없는 팩은 정상적으로 수집할 수 없습니다.

```powershell
# 팩 코드 목록을 확인하는 기존 호환 도구
python tools/hocg_tool2.py --db data/hololive_ocg.sqlite list-exps

# 팩별 수집
python tools/card_pipeline.py --db data/hololive_ocg.sqlite --expansion hEB01

# 필터 없이 전체 목록 수집 (--expansion 생략 시에도 all)
python tools/card_pipeline.py --db data/hololive_ocg.sqlite --expansion all --delay 0.3
```

전체 수집은 개별 팩보다 오래 걸립니다. 페이지 수를 낮게 제한하면 부분 저장하는 대신 오류로 종료합니다. 현재 HTML 구조가 달라져 파싱할 수 없는 카드가 있으면 전체 반영이 중단됩니다.

## 6. HTML 캐시와 오프라인 재현

온라인 수집 HTML을 보관하면 네트워크 없이 재검증할 수 있습니다.

```powershell
python tools/card_pipeline.py --db data/trial.sqlite --expansion hBP09 --cache-dir data/crawl_cache/hBP09 --dry-run
python tools/card_pipeline.py --db data/offline.sqlite --expansion hBP09 --cache-dir data/crawl_cache/hBP09 --offline
```

- 캐시 파일명은 요청 URL의 SHA-256과 `.html` 확장자입니다. 직접 파일명을 추정할 필요가 없습니다.
- 온라인 모드는 기존 캐시가 있어도 사이트에서 다시 받습니다. 캐시만 읽는 것은 `--offline`을 지정했을 때입니다.
- 오프라인 실행의 팩 코드와 캐시를 만든 팩 코드를 맞춰야 합니다. `all`의 요청 URL과 개별 팩의 URL은 다릅니다.
- 첫 페이지뿐 아니라 모든 추가 페이지가 있어야 합니다. 캐시 누락 시 네트워크로 우회하지 않고 오류를 냅니다.
- `--dry-run`은 대상 DB를 변경하지 않지만 `--cache-dir`의 HTML은 저장할 수 있습니다.
- 캐시는 그 시점의 자료입니다. 최신 반영이 필요하면 온라인으로 다시 수집합니다.

## 7. 한국어 자료 함께 넣기

UTF-8 HTML 파일에 카드 번호, 카드명, 효과가 있는 표를 준비합니다. 예를 들어 `data/korean_cards.html`을 아래처럼 작성할 수 있습니다. 내용은 실제 번역으로 바꿉니다.

```html
<!doctype html>
<meta charset="utf-8">
<table>
  <tr><th>카드번호</th><th>카드명</th><th>효과</th></tr>
  <tr>
    <td>hBP09-001</td>
    <td>한국어 카드 이름</td>
    <td>실제 카드에 해당하는 검증된 한국어 효과를 입력합니다.</td>
  </tr>
</table>
```

```powershell
# 공식 카드 수집과 한국어 저장을 같은 트랜잭션으로 시험
python tools/card_pipeline.py --db data/hololive_ocg.sqlite --expansion hBP09 --ko-html data/korean_cards.html --dry-run

# 한국어가 없는 카드에 자료 반영
python tools/card_pipeline.py --db data/hololive_ocg.sqlite --expansion hBP09 --ko-html data/korean_cards.html

# 여러 파일 연결
python tools/card_pipeline.py --db data/hololive_ocg.sqlite --expansion hBP09 --ko-html data/ko_members.html --ko-html data/ko_supports.html

# 기존 한국어 효과도 수정할 때
python tools/card_pipeline.py --db data/hololive_ocg.sqlite --expansion hBP09 --ko-html data/korean_cards.html --ko-overwrite
```

`--ko-html`은 URL이 아닌 로컬 파일 경로입니다. 저장한 웹페이지를 사용할 수도 있지만 광고/목록만 있는 HTML이나 사이트의 모든 표 변형이 지원되는 것은 아닙니다. 단순 가로 표 형식이 가장 명확합니다.

기존 한국어 효과가 있으면 기본적으로 덮어쓰지 않습니다. `--ko-overwrite`도 빈 효과로 정상 효과를 지우지 않습니다. 새 자료는 카드 번호로 연결하며 이름만 같다고 매칭하지 않습니다. 다음 상황에서는 저장을 중단합니다.

1. 한국어 표에 대응하는 카드 번호를 찾을 수 없음.
2. 한국어 자료에 있는 번호가 수집/기존 DB에 없음.
3. 제목에 적힌 번호와 표에 적힌 번호가 다름.
4. 여러 한국어 파일의 같은 카드에 다른 이름/효과가 있음.

여러 팩의 번역이 섞인 파일을 새 DB에 넣으려면 대응하는 공식 카드를 먼저 모두 수집하거나 `--expansion all`을 사용합니다. 원문 오류는 HTML에서 교정한 뒤 시험 실행을 다시 수행합니다.

기존 원격 도구 `namuwiki_ko_import.py --page/--sheet-url`도 남아 있습니다. 원격 요청 실패 시 해당 함수의 DB 변경을 롤백하고, 번호가 없는 행을 이름으로 추측하지 않도록 수정했습니다. 공식 수집과 원격 한국어 도구를 별도 명령으로 실행하면 두 명령 전체가 하나의 트랜잭션이 되는 것은 아닙니다. 두 단계를 함께 검증하려면 `--ko-html`을 사용합니다.

## 8. 옵션 전체 목록

| 옵션 | 기본값 | 설명 |
|---|---|---|
| `--db PATH` | 필수 | 생성하거나 갱신할 SQLite 파일 경로. 상대 경로는 현재 작업 폴더 기준 |
| `--expansion CODE` | `all` | 공식 팩 코드 또는 전체 목록 |
| `--dry-run` | 끔 | 메모리에서 기존 DB를 복제해 실제 저장/검증 실행. 대상 DB는 변경하지 않음 |
| `--cache-dir DIR` | 없음 | HTML 보관 폴더. 온라인에서는 쓰고 오프라인에서는 읽음 |
| `--offline` | 끔 | 캐시만 사용. `--cache-dir` 필수 |
| `--delay SECONDS` | `0.1` | 각 첫 요청 전 대기 시간. 0 이상의 유한 숫자 |
| `--timeout SECONDS` | `30` | HTTP 응답 읽기 타임아웃. 연결 타임아웃은 10초. 0보다 큰 유한 숫자 |
| `--retries N` | `2` | 실패 후 추가 시도 횟수. 기본 총 3회. 재시도 대기는 2/4/최대 8초 |
| `--max-pages N` | `999` | 허용할 최대 페이지. 총개수 수집 전에 도달하면 실패. 부분 수집 옵션이 아님 |
| `--ko-html PATH` | 없음 | 한국어 HTML 경로. 여러 번 지정 가능 |
| `--ko-overwrite` | 끔 | 한국어 자료가 있는 카드의 기존 번역 교체 허용 |
| `--help` | — | 명령 도움말 |

`--timeout`은 명령 전체의 제한 시간이 아닙니다. 페이지 수와 재시도 수에 따라 실행 시간이 달라집니다.

## 9. 출력과 자동화

성공하면 stdout에 JSON이 출력됩니다. 예시 숫자는 설명용입니다.

```json
{
  "cards": 131,
  "variants": 255,
  "added": 2,
  "updated": 129,
  "korean_updated": 0,
  "dry_run": false,
  "expansion": "hBP09",
  "pages": [{"url": "수집한 URL", "sha256": "원본 HTML의 SHA-256"}]
}
```

`cards`는 고유 카드 번호 수, `variants`는 수집한 공식 목록 항목 수입니다. `updated`는 기존 카드 중 처리한 수이므로 실제 필드가 달라진 수와 같지 않을 수 있습니다. `korean_updated=0`은 한국어 자료를 주지 않았거나 기존 번역을 보존했다는 의미일 수도 있습니다.

성공 종료 코드는 0, 수집/DB 오류는 1, 잘못된 CLI 인자는 2입니다. 종료 코드를 확인해야 실패한 작업을 완료로 오인하지 않습니다.

```powershell
python tools/card_pipeline.py --db data/trial.sqlite --expansion hBP09 --dry-run > crawl-report.json
if ($LASTEXITCODE -ne 0) { throw "카드 수집 실패: 오류 메시지를 확인하세요." }
Get-Content crawl-report.json
```

현재 최종 보고서는 작업 완료 후 출력됩니다. 큰 전체 수집은 완료 전까지 콘솔 출력이 없을 수 있습니다. 파일 리디렉션 인코딩은 PowerShell 버전에 따라 달라지므로 JSON을 다른 도구에서 읽을 때 인코딩을 확인하세요.

## 10. 오류별 대응

| 메시지/상황 | 원인 | 대응 |
|---|---|---|
| `ModuleNotFoundError: requests` 또는 `bs4` | 명령을 실행한 Python에 의존성 없음 | 같은 Python으로 `-m pip install requests beautifulsoup4` 실행 |
| `Missing/empty official result count` | 잘못된 팩 코드, 차단 화면, HTML 변경 | 팩 코드/접속 상태 확인. 정상 HTML이면 파서 점검 |
| `Empty/repeated page` / `Official count mismatch` | 페이지 누락·중복·수집 도중 원본 변경 | 다시 온라인 수집. 반복 시 페이지 URL과 캐시로 원인 확인 |
| `Missing ability blocks` / `Card markup changed` | 필수 필드나 효과 구조 변경 | 해당 원문을 확인하고 파서 수정. 빈 값으로 강제 저장하지 않음 |
| `Missing cached page` | 캐시 일부 누락 또는 다른 팩 캐시 | 해당 팩을 `--cache-dir`로 온라인 수집 후 재실행 |
| `--offline requires --cache-dir` | 오프라인 파일 위치 없음 | 캐시 폴더를 함께 지정 |
| `Page limit reached` | 전체 수집 전에 `--max-pages` 도달 | 충분히 높이거나 기본값 사용 |
| `HTTP 403/429`, 연결 실패/시간 초과 | 접속 제한, 요청 제한, 네트워크 문제 | 잠시 후 재시도. `--delay 0.5 --timeout 60` 등으로 조정 |
| `database is locked` | 다른 연결이 DB를 쓰는 중 | DB 편집기/갱신 작업 종료 후 재실행. WAL 파일을 임의 삭제하지 않음 |
| `Permission denied` | 폴더 권한 또는 파일 사용 중 | 쓰기 가능한 `--db` 경로 사용, 관련 프로그램 종료 |
| `No Korean card tables found` | HTML에 지원되는 표가 없음 | 위 가로 표 예제에 맞추고 UTF-8로 저장 |
| `Korean source has unknown card numbers` | 공식 카드가 DB에 없음 | 대응 팩 먼저 수집 또는 한국어 파일 범위 조정 |
| `Conflicting Korean sources` / `heading/table number conflict` | 자료 간 내용·번호 모순 | 자료를 검토해 교정 후 재실행 |
| `SQLite foreign key check failed` | 기존 DB 또는 반영 데이터의 관계 오류 | 시험 DB에서 원인을 확인하고 정상 백업으로 복구 |
| `file is not a database` | SQLite가 아닌 파일/손상 파일 지정 | 새 경로로 수집하거나 검증된 백업 사용 |

## 11. DB 확인 및 앱 반영

간단한 무결성/행 수 확인 명령입니다.

```powershell
@'
from contextlib import closing
from pathlib import Path
import sqlite3

path = Path("data/trial.sqlite").resolve()
with closing(sqlite3.connect(path.as_uri() + "?mode=ro", uri=True)) as db:
    print("integrity:", db.execute("PRAGMA integrity_check").fetchall())
    print("foreign keys:", db.execute("PRAGMA foreign_key_check").fetchall())
    print("cards:", db.execute("SELECT COUNT(*) FROM prints").fetchone()[0])
    print("illustrations:", db.execute("SELECT COUNT(*) FROM card_illustrations").fetchone()[0])
'@ | python -
```

`integrity`가 `ok`, `foreign keys`가 빈 목록이면 해당 검사는 통과입니다. 별도로 카드명/효과/레어리티를 앱에서 몇 장 확인하세요.

개발용 Flet 앱을 수집 DB로 열려면 앱 의존성을 설치한 환경에서 `python app/main.py --db data/trial.sqlite`를 실행합니다. 기본 실행은 사용자 데이터 폴더의 DB를 사용하므로 `data`의 파일만 수정했다고 이미 설치된 앱이 자동으로 갱신되지는 않습니다. Android/iOS 설치 앱의 DB 배포는 기존 릴리즈 갱신 절차를 따릅니다. 이 수집 명령은 `app/assets` 복사·Git 커밋·릴리즈 업로드를 수행하지 않습니다.

## 12. 호환성 및 테스트

기존 명령도 새 공식 수집기를 호출합니다.

```powershell
python tools/hocg_tool2.py --db data/trial.sqlite scrape --expansion hBP09 --dry-run
python -m unittest discover -s tests -v
python scripts/python_syntax_check.py
```

기존 `scrape`의 `--workers`, `--detail-timeout`은 호환용으로 남았고 실제 상세 페이지 병렬 요청은 하지 않습니다. `--max-cards`는 0만 허용합니다. 새 `card_pipeline.py`에는 이 세 옵션이 없습니다.

현재 DB는 `(card_number, rarity)`당 일러스트 하나를 저장합니다. 같은 카드·레어리티의 모든 대체 이미지를 보관하는 구조는 아니므로 `variants`와 DB 일러스트 행 수가 다를 수 있습니다. 전체 마이그레이션이 필요한 사항과 수정/검증 상태는 [코드 점검 보고서](code_audit_2026-10-16.md)를 참고하세요.
