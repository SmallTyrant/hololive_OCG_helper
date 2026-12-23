# 앱 크래시 및 코드 상태 재점검 — 2026-10-17

## 점검 범위와 현재 상태

이전 수집기/GUI 작업을 포함한 현재 작업 트리에서 Python 앱 시작·화면 전환·DB 갱신·덱 저장과 Android/iOS의 DB 검증·덱 가져오기·이미지 내보내기를 검토했다. 작업은 미커밋 상태이며 기존에 스테이징되어 있던 DB/압축파일은 유지했다.

가장 직접적으로 재현된 문제는 **Flet 넓은 화면의 빈 화면**이다. 설치된 Flet 0.80.5에서 `ft.TextButton(text=label)`이 `TypeError`를 발생시켰고, `clear_selection`의 넓은 예외 처리가 이를 숨겼다. 화면 캐시는 이미 갱신되어 다음 레이아웃 요청도 생략될 수 있었다. 이 문제를 수정하고 실제 Flet 컨트롤 생성 검사를 추가했다.

이 보고서의 '수정'은 코드 반영 상태다. 네이티브 코드의 빌드·실기기 검증 완료를 의미하지 않는다.

## 확인한 문제와 반영한 수정

| 우선순위 | 위치 | 발생 조건 / 영향 | 수정 및 검증 |
|---|---|---|---|
| P1 | `app/ui.py:tab_button`, `clear_selection` | Flet 0.80.5에서 `TextButton(text=...)` 생성 실패. 예외를 숨겨 데스크톱/가로 화면이 비어 있음 | 버튼 제목을 위치 인자로 전달. 화면 구성 오류는 화면/로그에 표시하고 레이아웃 재시도 가능하게 처리. 넓은 화면 및 덱빌더·덱목록·카드검색 탭 검사 통과 |
| P1 | iOS `ContentView.swift:loadDeckImages`, 덱 조회 사전 생성 | 가져온 덱에 동일 printId가 여러 번 있거나 카드 번호의 대소문자 정규화 후 키가 중복되면 `Dictionary(uniqueKeysWithValues:)`에서 런타임 trap 가능 | 해당 사전을 중복 처리 생성자로 변경해 첫 항목 유지. 소스 검토만 완료 |
| P1 | iOS `ContentView.swift:deck*Count`, `DeckCodeConverter.swift` | 외부 덱에 매우 큰 수량이 있으면 Int 수량 합산이 overflow trap 가능 | overflow를 검사하는 합산으로 변경. HoloDuel 수량 1…999 검사. 저장/불러오기 경계에서도 수량과 덱당 항목 수 검사. 소스 검토만 완료 |
| P1 | iOS `ContentView.swift:exportDeckImage`, `buildDeckGridImage` | 많은 원본 이미지를 메모리에 디코딩하고 화면 배율을 적용한 대형 캔버스 생성 시 메모리 부족으로 종료될 위험 | 내보내기 전 최대 200개 항목 검사. 파일 다운로드 후 5 MiB 이하만 210px 썸네일로 디코딩. 캔버스 32 MiB 제한, 렌더 배율 1 지정. 실기기 메모리 검증 필요 |
| P1 | iOS `AppPaths.swift:DeckStorage.saveLibrary/loadLibrary` | 기존 파일 삭제 후 move 실패 시 원본이 사라짐. 원본이 없으면 남은 `.bak`을 읽지 않음 | 원본 삭제 없이 `.atomic` 쓰기. 원본/백업 순서로 복구. 정상 백업 보호 및 손상 원본 별도 보관. 파일 접근 잠금 추가. 소스 검토만 완료 |
| P2 | Python `app/services/decks.py` | `selected_rarity`, `selected_rarity_key`, `color`가 숫자/객체이면 UI의 `.strip()`에서 실패. 깊이 중첩된 JSON은 `RecursionError`가 로딩 경계를 벗어남 | 선택 필드도 문자열 정규화. 중첩 오류는 손상 파일로 처리해 백업 복구하며 원본 보존. 회귀 테스트 통과 |
| P2 | `app/services/verify.py`, UI DB 건강 검사, 네이티브 DB 검증 | `prints` 일부 컬럼만 있으면 정상 DB로 오인해 이후 텍스트/일러스트 조회가 계속 실패. 정상 DB라고 판단해 복구 안내도 누락 | Python은 공통 `validate_app_schema`를 시작/갱신 검사에 사용. Android/iOS도 실제 조회에 필요한 텍스트·일러스트 스키마 확인. Android 다운로드 무결성 검사 추가. Python 누락 스키마/복구 안내 테스트 통과, 네이티브는 빌드 미검증 |
| P2 | `tools/card_collector_gui.py:start/browse_db` | 홈 경로 확장·경로 해석 실패가 Tk 콜백을 벗어남. 작업 스레드 시작 실패 시 입력이 계속 비활성 상태 | 경로 검증을 실행 상태 변경 전에 수행. 파일 선택 오류를 상태에 표시. 스레드 시작 실패 시 버튼 복구. 숨김 Tk GUI 검사 통과 |
| P2 | iOS `ContentView.swift:unresolvedDeckCard` | 임시 카드 ID 생성의 `abs(Int.min)`은 극히 드문 해시값에서 overflow trap 가능 | 부호 비트로 음수 ID를 만들도록 변경. 소스 검토만 완료 |
| P2 | Android `DeckCodeConverter.kt:importHoloDuel/importHoloDelta` | 비정상적으로 큰 수량·음수 아트 인덱스를 허용해 후속 계산/선택이 비정상 처리될 수 있음 | 수량 1…999, 아트 인덱스 0 이상 검사. 회귀 테스트 추가, Gradle 실행 불가로 미실행 |

Flet 의존성은 현재 검증한 `>=0.80.5,<0.81` 범위로 제한했다. 테스트 실행 시 `border`/`padding` 헬퍼와 `ElevatedButton`의 deprecation 경고가 남았다. 현재 검증 버전의 실행 오류는 아니며, 범위를 넓히기 전에 해당 API를 이행해야 한다. CI에는 Flet 0.80.5를 설치해 화면 생성 검사도 실행하도록 구성했다. GitHub Actions 실행 결과를 확인한 것은 아니다.

## 남은 위험과 후속 확인

1. **P2 — 모바일 UI의 저장 실패 결과 무시:** iOS `ContentView.swift:persistSavedDecks` 및 Android `HocgScreen.kt`의 여러 저장 호출은 저장 함수의 Bool 결과를 무시한다. 디스크 부족/권한 오류에서 원본 파일은 보존하더라도 화면은 저장된 것처럼 보이거나 성공 알림을 낼 수 있다. 이번 점검에서는 UI 전체의 저장 흐름을 변경하지 않았다. 수정 시 저장 성공 여부를 호출자까지 전달하고, 실패 시 알림 및 메모리 상태 복구를 함께 적용해야 한다.
2. **네이티브 빌드/실기기 검사:** 이번 iOS/Android 수정은 컴파일 완료 상태로 판단하면 안 된다. Android는 `JAVA_HOME` 복구 후 `testDebugUnitTest`와 `assembleDebug`, iOS는 Xcode 빌드와 중복 카드·극단 수량 덱 가져오기, 갤러리 내보내기, 저메모리 및 저장 실패 검증이 필요하다.
3. **백그라운드 작업과 화면 수명:** Flet 검사는 컨트롤 생성과 동기 탭 전환을 확인했다. 실제 Flutter 클라이언트의 창 종료/재연결 중 다운로드 완료, 장시간 사용 후 연결 정리, 네이티브의 화면 회전 중 갱신은 추가 사용자 시나리오 검사 대상이다.
4. **외부 사이트 변경/제한:** 나무위키 403/429, DOM 변경, 원문 번호 오류는 작업 실패로 처리한다. 회귀 테스트 성공이 실시간 사이트 접근 성공을 보장하지 않는다.

## 이번 검증 결과

- `python -m unittest discover -s tests -v`: **60개 통과**, 스킵 없음. Flet 컨트롤은 실제 설치 버전을 사용하고 Page/네트워크 작업 실행만 대체했다. 전체 GUI 화면 조작 테스트는 아니다.
- Flet 검사: Windows 넓은 화면, Android 휴대전화/태블릿, iOS 폭의 루트 컨트롤 생성, 덱 탭 전환, 불완전한 DB의 복구 메시지 확인.
- `python scripts/smoke_card_collector_gui.py`: **통과**. 실제 숨김 Tk 창에서 미리 검사, 업데이트, 백업, 실패, 취소, 탭, 경로 오류, 스레드 시작 실패 확인. 테스트 HTML과 임시 DB만 사용.
- `python scripts/python_syntax_check.py`: 앱/도구/스크립트 **46개 파일 통과**.
- `python -m ruff check app tools scripts tests --no-respect-gitignore --exclude build --select F821,F822,F823,E9`: **통과**.
- `git diff --check`: **통과**. Git의 LF→CRLF 안내만 발생.
- 실제 `data/hololive_ocg.sqlite`: 읽기 전용 시작 검사 정상, 네이티브 검증 대상 테이블/컬럼 조회 정상. SHA-256은 `1b4b457e04b7bf6de445dd4c8dff2314367d8f85802dba3b6092045ccea6bad9`로 이전과 동일.
- Android `mobile/android/native-app/gradlew.bat testDebugUnitTest`: **컴파일 전 실패**. `JAVA_HOME=C:\Program Files\Eclipse Adoptium\jdk-17.0.18.8-hotspot` 디렉터리가 존재하지 않음. 테스트 미실행.
- iOS: 이 Windows 환경에 Swift/Xcode가 없어 **빌드 미실행**.

이전 작업의 변경 사항과 상세 수집 사용법은 [이전 점검 보고서](code_audit_2026-10-16.md), [카드 수집 사용법](card_collection_guide_ko.md)을 참고한다.
