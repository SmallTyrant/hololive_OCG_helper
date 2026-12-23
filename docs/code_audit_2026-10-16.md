# 코드 점검 및 Python 카드 수집 리팩토링 — 2026-10-16

프로젝트 소유의 Python(`app`, `tools`, `scripts`) 전체에 구문 검사와 미정의 이름·지역 변수 참조 정적 검사를 적용했다. Python 앱/크롤러의 DB·파일·네트워크 경로와 Android/Kotlin, iOS/Swift의 DB 교체·덱 입력/저장·이미지 처리 경로를 소스 수준에서 검토했다. 빌드 산출물과 포함된 외부 라이브러리는 리뷰 대상에서 제외했다.

아래에서 **수정**은 이번 변경에 반영한 항목이고, **남음**은 재현 조건과 수정안을 정리한 항목이다. 예외가 UI에서 잡히는 기능 실패, 프로세스 종료 위험, 데이터 손실 위험을 구분했다. 모바일 실기기 실행이나 전체 화면 조작을 완료한 보고서는 아니다.

## 수정한 문제

| 우선순위 | 위치 | 발생 조건과 영향 | 반영한 수정 |
|---|---|---|---|
| P1 | `tools/hocg_tool2.py`의 이전 `process_list_page` / `cmd_scrape` | 상세 요청 실패를 건너뛰고 종료 코드 0 반환, 50건마다 부분 커밋. 자동화에서 불완전한 DB를 정상으로 오인 | 수집 완료 후 저장. 오류는 비정상 종료, DB 변경은 하나의 트랜잭션 |
| P1 | 이전 `build_list_url` 기반 페이지 순회 | 실제 추가 페이지는 `cardsearch_ex`를 사용. 일반 목록 주소가 같은 페이지를 반환하면 조기 종료 가능 | 첫 페이지는 목록 주소, 이후는 AJAX 주소 사용. 공식 총개수 대조 및 반복 페이지 차단 |
| P1 | 이전 병렬 상세 저장 / `upsert_print` 호출 | 같은 카드 번호의 레어리티마다 마지막 완료 요청이 대표 이미지를 덮어씀. 재록 팩 코드로 원래 세트 코드도 변경 | 카드 번호로 그룹화, 기존 대표 이미지 유지, 신규는 레어리티/상세 ID로 결정. 세트 코드는 카드 번호에서 계산 |
| P2 | 이전 이미지 파일명 기반 레어리티 추출 | `_C_02.png` 같은 재록 이미지가 정규식에 맞지 않아 일러스트 누락 | 공식 HTML의 레어리티 필드 사용. 상세 ID와 이미지 URL을 함께 갱신 |
| P2 | 이전 상세 페이지 `get_text()` | 이미지 아이콘의 색·코스트가 사라짐. 닫히지 않은 `img` 내부 텍스트도 손실될 수 있음 | 공식 아이콘의 alt를 텍스트로 전환하고 unwrap. 목록의 카드별 영역에서 효과/HP/LIFE 추출 |
| P1 | `app/services/pipeline.py`, 환경 변수 생성 | 이미 `PYTHONUTF8` 또는 `PYTHONIOENCODING`가 설정된 상태에서 `dict(**os.environ, ...)` 실행 시 중복 인자 `TypeError` | 사전 병합으로 교체. subprocess 작업 디렉터리 변경 전 DB 경로를 절대 경로로 변환 |
| P1 | `app/services/db.py:ensure_db` | DB가 없는 패키징 환경에서 번들 밖의 `tools.hocg_tool2` import. 도구 미포함 시 `ModuleNotFoundError` | SQLite 스키마를 `app/services/schema.py`로 분리. 앱 DB 생성은 requests/BeautifulSoup에도 의존하지 않음 |
| P2 | `app/ui.py:_on_tablet_deck_search_change` → `list_cards_for_deck` | 존재하지 않던 `query` 인자로 `TypeError`. UI의 넓은 except가 숨겨 검색이 갱신되지 않음 | 서비스 함수에 검색 지원. 이름·카드 번호 검색, LIKE 와일드카드 이스케이프 |
| P2 | `app/services/db.py`의 연결 캐시 | 연결 종료 후 캐시가 남고 Python 객체 ID가 재사용되면 다른 DB의 스키마/JOIN 정보가 적용될 가능성 | `open_db`가 반환하는 연결은 close 시 캐시 자동 제거 |
| P2 | `app/services/images.py` | 같은 이미지 동시 요청이 동일 `.tmp`를 공유하면 교체/삭제 경쟁. 긴 URL variant가 파일명 길이 제한 초과 | 요청마다 고유 임시 파일 사용, variant는 짧은 해시로 파일명 구성. Windows 교체 작업은 잠금과 제한된 재시도로 충돌 처리 |
| P1 | `app/services/pipeline.py:_validate_sqlite` / 다운로드 | `prints` 테이블만 있는 DB도 검증 통과. 이후 조회에서 `OperationalError`. 다운로드 digest 대조 없음 | 조회에 필요한 주요 테이블/컬럼, `quick_check`, 제공된 SHA-256 검증 후 교체 |
| P2 | `tools/namuwiki_ko_import.py:parse_tables` | 한 카드만 있는 가로 표를 세로 표로 오인. 빈 셀 삭제 때문에 이후 컬럼 인덱스 밀림 | 헤더로 가로/세로 표 구분, 빈 셀의 위치 유지. 새 importer는 카드 번호가 모순되면 중단 |

## 후속 수정 상태

상세 사용법은 [카드 수집 사용법](card_collection_guide_ko.md)에 분리했다. 아래 항목은 최초 점검에서 남았던 문제를 후속 요청에 따라 수정한 결과다.

| 문제 | 반영한 수정 | 검증 상태 |
|---|---|---|
| iOS 덱 숫자 변환 trap | `DeckCodeConverter.toInt`에서 Double을 `Int(exactly:)`로 변환. 음수 아트 인덱스와 비정상 수량 거부 | 소스 검토 완료. Xcode/실기기 검증 필요 |
| Android DB 삭제 후 교체 실패 | `UpdateRepository.replaceFile`은 기존 DB를 삭제하지 않고 동일 디렉터리에서 원자적 rename. 소스 부재/빈 파일 거부, fsync, 다운로드 SHA-256 대조. 메타데이터는 교체 전 기록 | 회귀 테스트 추가. JDK 경로 오류로 Gradle 실행 불가 |
| Android 덱 저장/백업 복구 | `DeckStorage`를 `AtomicFile` 저장과 잠금으로 변경. 원본이 없을 때도 기존 `.bak` 복구 경로 진입 | Robolectric 테스트 추가, 실행은 JDK 복구 후 필요 |
| CSV 덮어쓰기 중 원본 손실 | 입력 파일 확인→임시 DB 구축→외래키/무결성 검증→SQLite backup 트랜잭션으로 반영. 기존 테이블에 추가하는 경우도 전체 롤백. 빈 컬럼/행 길이 불일치 거부 | 빈 CSV·잘못된 행·중간 실패·정상 덮어쓰기 회귀 테스트 통과 |
| 데스크톱 덱 파일 잘림 | `app/services/decks.py`에서 고유 임시 파일→flush/fsync→원자 교체. 이전 정상 파일을 `.bak`으로 보관 | 저장 실패 시 원본 유지 테스트 통과 |
| 잘못된 덱 JSON의 화면 예외 | 루트/레코드/ID/수량을 읽기 경계에서 검증. 손상 파일은 백업으로 복구하며 덮어쓸 때 `.invalid.*`로 보존. 저장 실패를 UI에 표시하고 성공 알림 중단 | 잘못된 수량·원본 부재 복구·손상 원본 보존 테스트 통과 |
| 열려 있는 DB 및 WAL과 파일 교체 충돌 | Python/iOS는 SQLite backup API로 DB 내용을 트랜잭션 교체. Python은 바쁜 DB의 대기 시간 제한. Android는 DB 읽기/교체 공유 잠금, WAL checkpoint/journal 종료를 확인한 후 교체 | Python WAL reader 유지/바쁜 writer에서 원본 보존 테스트 통과. 네이티브는 플랫폼 검증 필요 |
| 대형 덱 이미지 OOM | Android는 항목 수/캔버스와 썸네일 예상 메모리 한도 검사, 렌더링 실패/OOM을 UI 실패로 처리. 출력 비트맵은 사용 후 해제 | 실기기 저메모리 테스트 필요 |
| 원격 한국어 실패를 성공 처리/이름 매칭 오염 | 요청 실패/검색 결과 부재/매칭 카드 부재 시 오류. 카드 번호만 매칭. 연결/세션을 항상 닫고 예외 시 함수 전체 롤백. `namu_sync.py`도 표 기반 importer로 연결 | 두 번째 원격 페이지 실패 시 첫 페이지 변경 롤백, 이름 fallback 차단 테스트 통과 |
| 정제기 내구성/연결 누수 | `hocg_refine_update.py`에서 synchronous=FULL, 연결/트랜잭션 context로 실패 시 롤백 및 close | Python 구문/정적 검사 통과 |
| Windows 검증 명령/누락 CI | `run_quality_loop.py`가 현재 Python과 Windows Gradle wrapper 사용. 회귀 테스트 추가, `python-quality.yml`에 Windows/Linux 테스트 구성 | 로컬 Python 검증 통과. GitHub CI 실행은 아직 아님 |

Python/iOS의 DB 교체는 [SQLite backup API](https://www.sqlite.org/backup.html)의 목적지 트랜잭션을 사용한다. Android 덱 저장은 [AtomicFile](https://developer.android.com/reference/android/util/AtomicFile)을 사용하며 별도 잠금으로 동시 저장을 직렬화한다.

남은 확인 사항은 네이티브 빌드/실기기 테스트, 공식/한국어 사이트 DOM 변경에 대한 지속 점검, 동일 카드·레어리티의 모든 일러스트를 저장하는 스키마 확장이다. 고정된 정적 검사만으로 모든 크래시가 없다고 보장하지 않는다.

## 새 수집 경로

`tools/card_pipeline.py`가 수집(HtmlSource), 파싱(parse_cards), 검증(collect_cards), 저장(import_cards/store_cards)을 분리한다. 새 라이브러리나 AI SDK는 추가하지 않았다. 기존 도구의 DB 보조 함수를 재사용하며 `hocg_tool2.py scrape`와 앱의 로컬 갱신 fallback도 새 경로로 연결했다.

1. 공식 검색 목록과 AJAX 추가 페이지를 HTTP로 수집한다. 타임아웃/제한된 재시도를 사용한다.
2. HTML의 카드명·번호·유형·레어리티·상품·이미지·태그·효과·아이콘을 추출한다.
3. 공식 총개수와 일치하는지, 누락/반복 페이지인지 검사한다. 문제가 있으면 저장을 시작하지 않는다.
4. 카드별 대표 이미지를 결정하고 print_id를 유지한 upsert를 수행한다. 한국어 효과는 기본 보존한다.
5. 스키마 생성/카드/일러스트/선택적 한국어 저장을 한 트랜잭션에 넣고 SQLite 무결성과 외래키를 검사한다. 실패 시 스키마 변경도 롤백한다.
6. stdout에 카드 수·원본 URL·HTML SHA-256의 JSON 보고서를 출력한다. 실패 종료 코드는 1이다.

`--dry-run`은 기존 DB를 메모리에 복제한 뒤 동일한 저장/검증을 수행한다. DB 경로가 없으면 메모리에서 새 DB를 시험한다. `--cache-dir`은 온라인 수집 HTML을 저장하고, `--offline`은 캐시만 읽는다. 온라인 모드는 캐시를 자동 재사용하지 않아 오래된 수집 결과가 최신 데이터인 것처럼 처리되지 않는다.

한국어 자동 번역은 제공하지 않는다. `--ko-html`로 공급한 한국어 출처를 번호로 연결하며 기존 번역을 교체하려면 `--ko-overwrite`가 필요하다. 한국어 출처의 표/헤더 번호가 충돌하거나 여러 파일의 동일 카드 내용이 충돌하면 자동 추측 대신 오류를 반환한다. 새 경로가 모든 나무위키 표 변형을 완벽히 파싱한다고 보장하지는 않는다.

현재 `card_illustrations`의 UNIQUE(card_number, rarity) 제약은 유지했다. 같은 번호·같은 레어리티의 모든 대체 그림을 보관하려면 `(card_number, detail_id)` 기준으로 별도 스키마 마이그레이션하고 Android/iOS의 일러스트 선택 로직도 함께 바꿔야 한다. 보고서의 variants는 수집한 공식 항목 수로, 저장된 일러스트 행 수와 항상 같지는 않다.

## 검증 결과

- 최초 검증: Python 41개 파일 구문 검사 통과. 후속 수정에서는 43개 파일 통과.
- `python -m ruff check app tools scripts tests --no-respect-gitignore --exclude build --select F821,F822,F823,E9`: 통과.
- `python -m unittest discover -s tests -v`: 후속 수정 포함 40개 회귀 테스트 통과.
- `python scripts/run_quality_loop.py --max-attempts 1 --skip-android --skip-ios`: Python 구문·회귀 테스트 및 덱 제한/이미지 DB 감사 통과. 명시적으로 생략한 네이티브 검사는 통과 판정에 포함하지 않음.
- `import app.ui`: 현재 설치된 Flet 환경에서 모듈 로딩 통과. 실제 GUI 조작 검증은 아님.
- 저장된 실제 공식 HTML을 이용한 새 DB 통합 검증:

| 팩 | 고유 카드 번호 | 공식 수집 항목 |
|---|---:|---:|
| hBP08 | 127 | 251 |
| hEB01 | 114 | 214 |
| hBP09 | 131 | 255 |
| 합계 | 372 | 720 |

- 위 3개 팩을 새 임시 DB에 실제 저장하고 `integrity_check=ok`, 외래키 위반 0건 확인.
- 공식 사이트 실시간 `hSD01 --dry-run`: 2페이지, 23개 카드/항목 성공. 샌드박스 네트워크 차단 후 승인된 외부 실행으로 확인.
- 기존 `data/hololive_ocg.sqlite`의 전후 SHA-256 동일: `1b4b457e04b7bf6de445dd4c8dff2314367d8f85802dba3b6092045ccea6bad9`.
- 새 코드 검증은 임시 DB와 dry-run으로 수행했다. 저장소의 실제 카드 DB를 대량 갱신하거나 릴리즈하지 않았다.
- Android 테스트 실행 시도: `JAVA_HOME=C:\Program Files\Eclipse Adoptium\jdk-17.0.18.8-hotspot` 경로가 없어 Gradle 시작 실패. 일반 JDK 설치 경로도 확인했지만 설치본을 찾지 못함.
- iOS는 Windows 환경으로 Xcode 검증 미실행. 후속 네이티브 수정은 빌드/실기기 검증이 남아 있음.

회귀 테스트는 반복 페이지/차단 HTML/필드 누락, 아이콘 보존, 가로·세로 한국어 표, 중간 SQL 실패 및 스키마 롤백, 한국어 보존, 대표 이미지 결정, dry-run 무변경, 새 DB 생성, 잘못된 다운로드 스키마/해시 차단, 동일 이미지 병렬 다운로드, 덱 검색 오류를 포함한다.

오프라인 수집의 상세 URL/해시는 로컬 `.artifacts/code-audit/offline-import-report.json`에 남겼다. 사용 명령은 [상세 사용법](card_collection_guide_ko.md)을 참고한다.

최신 앱 크래시 재점검 결과와 남은 위험은 [2026-10-17 재점검 보고서](crash_review_2026-10-17.md)를 참고한다.

## 나무위키 GUI 후속 구현

- `card_collector.cmd` / `tools/card_collector_gui.py`: Tkinter 독립 실행형 GUI. DB 선택, 여러 문서 주소, 한국어 덮어쓰기 선택, 없는 카드 공식 정보 추가, 공식 팩 수집, 미리 검사, 진행 로그와 중단 지원.
- `tools/card_collector.py`: 모든 원문 수집·매칭을 마친 뒤 기존 DB를 SQLite backup API로 백업하고 하나의 트랜잭션으로 반영. 문서 간 충돌·알 수 없는 카드·접근 차단은 실패 처리. 작업 스레드와 UI 큐를 분리하고 저장 중 종료를 막음.
- 기존 로컬 HTML 파서를 URL 입력과 공유하도록 분리. 한국어만 갱신할 때도 동일한 저장·무결성 검사 사용. 출처 URL은 `card_texts_ko.memo`에 보존.
- GUI 작업 추가 후 전체 자동 회귀 테스트 52개 통과. 새 테스트는 URL 검증, 출처/백업, 신규 카드 추가, 미리 검사 무변경, 중간 요청 실패, 상충 자료, 차단 HTML, 취소, SQL 실패 롤백 등을 확인.
- `python scripts/smoke_card_collector_gui.py`: 실제 숨김 Tk 창에서 미리 검사, 업데이트, 백업, 실패 표시, 중단, 탭 전환 통과. 임시 DB와 테스트 HTML을 사용한 검증이며 실시간 나무위키 접속 성공을 보장하는 테스트는 아님.
