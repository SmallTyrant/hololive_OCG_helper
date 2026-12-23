---
description: hololive OCG Helper 워크스페이스 공통 개발·덱 도메인·데이터 무결성·릴리즈 규칙
---

# hololive OCG Helper — Workspace Rules

이 문서는 저장소 전체에 항상 적용되는 에이전트 작업 규칙입니다. 코드 수정·리뷰·데이터 처리·빌드 작업 시 아래 규칙을 준수합니다.

## 1. 아키텍처 및 영역별 책임 경계

- **Python 데스크톱 앱 & 서비스 (`app/**`)**: Flet 기반 UI(`flet>=0.80.5,<0.81`), SQLite 조회, 이미지 캐시, 덱 파일 저장/검증.
- **데이터 수집·정제 도구 (`tools/**`)**: 공식 카드 목록/나무위키 파서(`card_pipeline.py`, `card_collector.py`, `card_collector_gui.py`), CSV 변환, DB 감사 스크립트.
- **Android 네이티브 (`mobile/android/native/**`, `mobile/android/native-app/**`)**: Kotlin / Jetpack Compose 런타임 및 Gradle 앱 래퍼.
- **iOS 네이티브 (`mobile/ios/native/**`, `mobile/ios/native-app/**`)**: Swift / SwiftUI 런타임 및 Xcode 프로젝트.
- **빌드·품질·CI (`scripts/**`, `.github/workflows/**`)**: 구문/회귀 검증 루프 및 릴리즈 자동화.
- **플랫폼 동기화 원칙**: 덱 편성 규칙, DB 필수 스키마 검증(`validate_app_schema`), 릴리즈 메타데이터(`meta` 테이블) 변경 시 Python·Android·iOS 3개 플랫폼의 동작이 어긋나지 않도록 함께 점검·동기화합니다.

## 2. 홀로라이브 OCG 덱 구성 규칙 (전 플랫폼 공통)

모든 플랫폼(Python `app/services/decks.py`·`app/ui.py`, Android `HocgScreen.kt`·`DeckCodeConverter.kt`, iOS `ContentView.swift`·`DeckCodeConverter.swift`, 감사 도구 `tools/audit_deck_limits.py`)은 동일한 카드 분류 및 매수 제한 규칙을 따릅니다.

1. **슬롯별 총 매수 상한**
   - **오시(Oshi)**: 최대 **1장**
   - **옐(Yell)**: 최대 **20장**
   - **메인 덱(오시·옐 제외)**: 최대 **50장**
2. **카드 분류 기준**
   - `prints.card_type`이 비어 있는 레거시 행이 다수 존재하므로, 반드시 `ja.effect_text`의 `カードタイプ <유형>` 라인 fallback 추출을 지원해야 합니다.
   - **오시 판정**: 유효 `card_type`에 `오시` 또는 `推し`가 포함된 카드.
   - **옐 판정**: **오시 카드가 아니면서**, 카드 번호가 `^hY\d`(대소문자 무시, 예: `hY01-001`~`hY06-012`)로 시작하거나 `card_type`/`color`에 `옐`·`엘`·`yell`·`エール`이 포함된 카드. (`hYS01-*` 등 스타트 덱 오시 카드를 `HY` 접두만으로 옐로 오분류하지 않도록 주의)
3. **개별 카드 매수 상한 (`max_per_card`) 우선순위**
   1. 오시 카드 → **1장**
   2. 레어리티(`prints.rarity` 또는 `card_illustrations.rarity`)에 `OUR` 또는 `OSR`이 포함된 카드 → **1장**
   3. 옐 카드 → **개별 4장 제한 없음** (옐 슬롯 총합 20장 한도; Python 정책 상한값 `50`, 네이티브 `Int.MAX_VALUE`/`Int.max`)
   4. 무제한 룰 텍스트 보유 카드(공백·줄바꿈 제거 기준 `덱에몇장이라도넣을수있`, `몇장이라도넣을수있다`, `갯수제한이없다`, `수량제한이없다`, `デッキに何枚でも入れられる`, `何枚でも...入れられる` 등) → **개별 4장 제한 없음** (메인 슬롯 총합 50장 한도; Python 정책 상한값 `50`, 네이티브 `Int.MAX_VALUE`/`Int.max`)
   5. 그 외 일반 카드 → **4장**

## 3. DB·파일 저장 안전성 및 번들링 규칙

- **모바일 DB 번들링 금지**: Android(APK/AAB) 및 iOS(IPA) 릴리즈 아티팩트에 `hololive_ocg.sqlite`를 번들링하거나 `data/hololive_ocg.sqlite`를 앱 번들로 자동 복사하는 빌드 로직을 추가하지 않습니다. 모바일 앱은 첫 실행/갱신 시 GitHub Releases(`DB` 태그)에서 DB를 내려받습니다.
- **산출물 커밋 금지**: `build/`, `app/build/`, `android/**/build/`, `.artifacts/`, 임시 DB 복사본(`*.sqlite1`, `data/data.zip`, `backups/`)을 Git에 커밋하지 않습니다.
- **원자적 쓰기 및 트랜잭션**:
  - 크롤링/한국어 임포트/CSV 임포트는 모든 입력 검증 완료 후 단일 트랜잭션 및 SQLite backup API(`replace_database`)로 반영하며, 중간 실패 시 원본 DB를 보존하고 비정상 종료 코드를 반환해야 합니다.
  - 기존 DB나 덱 저장 파일을 교체할 때 **원본 파일을 먼저 삭제하지 말고**, 임시 파일 `flush`/`fsync` + 무결성(`PRAGMA quick_check`·필수 스키마·SHA-256) 검증 후 원자적 교체 및 `.bak` 백업 복구를 유지합니다.
- **한국어 텍스트 매칭**: 나무위키/외부 한국어 데이터는 반드시 정규화된 **카드 번호**로만 매칭하며, 카드 이름 기반 추측 매칭이나 임의 자동 번역을 생성하지 않습니다.

## 4. 빌드·릴리즈 및 보안 규칙

- **시크릿 보호**: 키스토어(`*.jks`), 비밀번호, API 토큰, 환경변수 값을 로그나 응답에 평문 출력하거나 저장소에 추적시키지 않습니다.
- **Android 버전/릴리즈 규칙**: 배포 시 `mobile/android/native-app/version.json`(`apkUrl`은 고정 업데이트 주소 `.../releases/download/install_file1/app-release.apk` 유지)과 `.github/release-notes/android/<version>.md`를 함께 관리합니다.
- **무단 배포 금지**: 사용자의 명시적 요청 없이 `git commit`, `git push`, GitHub Release 게시, 스토어 업로드를 실행하지 않습니다.

## 5. 필수 검증 루프

코드 변경 후 관련 검증 명령을 실행하고, 실행하지 못한 플랫폼 빌드는 완료된 것처럼 보고하지 않고 미검증 항목으로 명시합니다.

- Python 구문 검사: `python scripts/python_syntax_check.py`
- Python 단위/회귀 테스트: `python -m unittest discover -s tests -v`
- 덱 매수 제한 DB 감사: `python tools/audit_deck_limits.py`
- 통합 품질 루프: `python scripts/run_quality_loop.py --max-attempts 3` (로컬에 JDK/Xcode가 없는 환경에서는 `--skip-android --skip-ios` 사용)
