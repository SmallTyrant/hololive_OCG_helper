# hololive OCG Helper

홀로라이브 OCG 카드 정보를 빠르게 검색하고 카드 효과를 확인할 수 있는 멀티 플랫폼 앱입니다.

---

## 📌 Overview
- Android / iOS / Windows / macOS 지원
- 카드 번호 기반 검색
- 카드 이미지 및 효과 텍스트 제공
- 로컬 DB 기반 빠른 조회
- JSON / 이미지 형태 덱 공유 지원

---

## 🎯 Problem
- 카드 효과가 텍스트 형태로 제공되어 검색이 어려움
- 공식 데이터 접근이 제한적
- 반복적인 카드 확인 과정이 비효율적

---

## 💡 Solution
- 크롤링을 통해 카드 데이터를 수집
- 불규칙한 텍스트 데이터를 정제하여 DB 저장
- 네이티브 앱으로 구현하여 사용자 경험 개선
- GitHub 기반 DB 업데이트 방식으로 서버 없이 운영

---

## 🛠 Tech Stack
- Python (크롤링 / 데이터 처리)
- requests / BeautifulSoup (브라우저 없이 HTML 수집·파싱)
- SQLite (로컬 DB)
- Kotlin (Android)
- Swift (iOS)

---

## ⚙️ Architecture
크롤링 → 데이터 정제 → SQLite 저장 → 앱에서 조회

---

## 🔄 Data Pipeline
1. 크롤링 데이터 수집
2. 카드 효과 텍스트 정제
3. DB 저장
4. 앱에서 조회 및 표시
5. DB 변경 시 GitHub 통해 업데이트

### Python만으로 카드 수집 → DB 저장

설치·백업·전체 옵션·한국어 HTML 작성·오류 해결은 [카드 수집 상세 사용법](docs/card_collection_guide_ko.md)을 참고하세요.

**GUI로 수집:** Windows에서 `card_collector.cmd`를 더블클릭하거나 `python tools/card_collector_gui.py`를 실행하세요. 대상 DB를 선택하고 나무위키 문서 주소를 붙여 넣은 뒤 **DB 업데이트**를 누르면 됩니다. 여러 주소 입력, 없는 카드의 공식 정보 추가, 미리 검사, 자동 백업, 진행 로그를 지원합니다. 첫 설치와 자세한 동작은 [GUI 사용법](docs/card_collection_guide_ko.md#gui-나무위키-주소로-업데이트)을 참고하세요.

Python 3.10 이상과 `requests`, `beautifulsoup4`가 필요합니다. AI/API 키나 Playwright 없이 공식 목록 HTML을 읽습니다.

```sh
python -m pip install requests beautifulsoup4

# 기존 DB의 복제본을 메모리에서 갱신해 검증 (원본 변경 없음)
python tools/card_pipeline.py --db data/hololive_ocg.sqlite --expansion hBP09 --dry-run

# 검증된 전체 팩을 DB에 반영 (새 경로면 DB 생성)
python tools/card_pipeline.py --db data/hololive_ocg.sqlite --expansion hBP09

# 모든 카드 수집, HTML 캐시 보관
python tools/card_pipeline.py --db data/hololive_ocg.sqlite --cache-dir data/crawl_cache

# 보관한 HTML만으로 동일 수집 재현
python tools/card_pipeline.py --db data/check.sqlite --expansion hBP09 --cache-dir data/crawl_cache --offline

# 저장된 한국어 카드 HTML도 같은 트랜잭션에서 반영
python tools/card_pipeline.py --db data/hololive_ocg.sqlite --expansion hBP09 --ko-html data/korean_cards.html
```

공식 총개수와 수집 개수가 일치하고 필수 필드가 있어야 저장합니다. 페이지 누락·중복·차단 응답이면 오류로 종료하고, DB 저장 중 실패하면 해당 실행의 변경을 롤백합니다. 기존 카드 ID와 한국어 번역은 유지하며, 재실행해도 카드가 중복 삽입되지 않습니다. `--dry-run`도 실제 저장 로직과 무결성 검사를 수행합니다.

일본어 효과는 원문으로 저장합니다. 한국어는 제공된 HTML의 카드 번호로 연결하며, 번역이 없으면 생성하지 않습니다. 기존 한국어 효과를 교체하려면 `--ko-overwrite`를 지정합니다. 원문 번호가 서로 모순되면 수정할 수 있도록 오류로 알립니다. 같은 카드 번호·레어리티에 여러 이미지가 있는 경우 현재 DB 구조상 대표 이미지 하나만 저장합니다.

기존 `python tools/hocg_tool2.py --db ... scrape --expansion hBP09` 명령도 새 저장 경로를 사용합니다. `--workers`, `--detail-timeout`은 호환용 인자로만 남고, 불완전한 수집을 방지하기 위해 `--max-cards`는 0만 허용합니다. 앱의 릴리즈 다운로드 실패 시에도 새 크롤러를 사용합니다.

검증: `python -m unittest discover -s tests -v`

점검 결과와 남은 크래시·데이터 손실 위험의 수정안: [코드 점검 보고서](docs/code_audit_2026-10-16.md).

최신 앱 실행·네이티브 덱 처리 재점검: [2026-10-17 크래시 점검](docs/crash_review_2026-10-17.md). 수정 항목과 미검증·남은 위험을 구분해 기록했습니다.

---

## 📱 Features
- 카드 번호 검색
- 카드 이미지 및 효과 확인
- 덱 저장 (앱 내부)
- JSON 기반 덱 공유
- 이미지 형태 내보내기

---

## 🚀 Installation

### Android
- APK 설치

Android 새 버전 배포 시 `mobile/android/native-app/version.json`의 버전과 빌드 번호를 갱신하고,
`.github/release-notes/android/<version>.md`에 변경사항을 작성합니다.
배포 워크플로는 `Android v<version> (build <build>)`라는 별도 릴리스를 만들고 APK를 보관합니다.
태그는 `android-v<version>-build<build>`이며, 이미 공개된 버전의 APK는 덮어쓰지 않습니다.
`install_file1`은 설치된 앱의 고정 업데이트 주소로 유지하고, 버전별 릴리스를 Latest로 지정합니다.

### iOS
- TestFlight 참여
https://testflight.apple.com/join/xfQ2hPbT

---

## 📊 DB / CSV 변환

### DB → CSV
python3 tools/export_db_to_csv.py --db data/hololive_ocg.sqlite --out-dir data/csv_dump

### CSV → DB
python3 tools/import_db_from_csv.py --csv-dir data/csv_dump --db data/hololive_from_csv.sqlite --overwrite-db

---

## 🤔 Why No Server?
- 정적인 카드 데이터 특성상 서버 필요성 낮음
- GitHub 기반 DB 배포로 유지 비용 최소화
- 앱에서 직접 DB 업데이트 가능

---

## 📌 Challenges
- 카드 효과 텍스트 구조가 일정하지 않아 정제 작업이 어려움
- 크롤링 대상 사이트의 DOM 변경 대응 필요

---

## 🔧 Future Work
- 카드 이미지 선택 기능 추가
- 자동 DB 업데이트 개선
- 테스트 자동화 강화

---

## ✅ Repeatable Dev Loop
- 로컬 반복 루프: `python3 scripts/run_quality_loop.py --max-attempts 3`
- Python 회귀 테스트 CI: `.github/workflows/python-quality.yml` (Windows / Linux)
- 실패 로그 분석: `python3 scripts/analyze_ci_failures.py --log-dir <dir>`
- 운영 가이드: `docs/parallel_agent_loop.md`
- OpenCode 병렬 작업 가이드: `docs/opencode_parallel.md`
