# GitHub Secrets 및 워크플로우 설정 가이드

이 문서는 Android 릴리즈 CI, 향후 복구할 iOS TestFlight CI, 그리고 현재 활성 GitHub Actions 워크플로우 구성을 정리합니다.

## 등록된 Secrets

### Android (현재 사용 중 — GitHub Release 배포)

#### 1. `ANDROID_KEYSTORE_BASE64`
- **설명**: Android 릴리즈 키스토어(`.jks`) 파일을 Base64로 인코딩한 문자열
- **생성 방법**:
  ```bash
  base64 -i hocg-release.jks | pbcopy  # macOS
  # 또는
  base64 hocg-release.jks > keystore.b64  # Linux
  ```

#### 2. `ANDROID_KEYSTORE_PASSWORD`
- **설명**: 키스토어 비밀번호 (`storePassword`)

#### 3. `ANDROID_KEY_ALIAS`
- **설명**: 키 별칭 (`-alias`)

#### 4. `ANDROID_KEY_PASSWORD`
- **설명**: 키 비밀번호 (`keyPassword`)

> Android 릴리즈 워크플로우(`.github/workflows/build-android.yml`)는 위 4개 시크릿이 없으면 실패합니다. Debug APK fallback은 사용하지 않으며, 서명 인증서 SHA-256 지문이 시크릿 키스토어와 일치하는지 및 APK 내 `*.sqlite` DB 파일이 포함되지 않았는지 자동 검증합니다.

### iOS (TestFlight 자동 업로드 — `build-ios.yml`)

GitHub Actions macOS 러너(`.github/workflows/build-ios.yml`)에서 Archive · Cloud Signing · TestFlight 업로드에 아래 4개 Secrets를 사용합니다.

#### 5. `IOS_TEAM_ID`
- **설명**: Apple Developer Team ID (10자리 영숫자)

#### 6. `APP_STORE_CONNECT_KEY_ID`
- **설명**: App Store Connect API Key ID

#### 7. `APP_STORE_CONNECT_ISSUER_ID`
- **설명**: App Store Connect Issuer ID (UUID)

#### 8. `APP_STORE_CONNECT_API_KEY`
- **설명**: App Store Connect API Private Key (`.p8` 파일 본문 전체)

> 로컬 macOS 스크립트(`mobile/ios/native-app/ship.sh`, `scripts/build_testflight.sh`, `scripts/build_sideload.sh`)는 GitHub Secrets 대신 로컬 환경변수(`DEVELOPMENT_TEAM` 등)를 직접 사용합니다.

## 현재 활성 워크플로우

| 파일 | 역할 | 트리거 |
| --- | --- | --- |
| `.github/workflows/build-android.yml` | PR 시 단위 테스트+Debug 빌드 검증, `main` 푸시 시 서명 APK 빌드·DB 미번들 검증·서명 검증 후 버전별(`android-vX.Y.Z-buildN`) 및 고정 업데이트(`install_file1`) 릴리즈 배포 | `mobile/android/native-app/**`, `mobile/android/native/**`, `.github/release-notes/android/**`, `.github/workflows/build-android.yml`, `workflow_dispatch` |
| `.github/workflows/python-quality.yml` | Python 구문 검사, 단위/회귀 테스트, `audit_deck_limits.py`, `audit_hy_images.py` (Ubuntu/Windows) | `app/**`, `tools/**`, `scripts/**`, `tests/**`, `requirements.txt`, `.github/workflows/python-quality.yml`, `workflow_dispatch` |
| `.github/workflows/deploy-pages.yml` | `docs/**` 변경 시에만 GitHub Pages 배포 (GitHub 저장소 Settings → Pages → Source를 **GitHub Actions**로 전환 후 활성화) | `main`의 `docs/**`, `.github/workflows/deploy-pages.yml`, `workflow_dispatch` |

### Android 릴리즈 버전 규칙
- 버전의 단일 기준 파일은 `mobile/android/native-app/version.json`입니다 (`app/build.gradle.kts`가 이 파일에서 기본값을 읽습니다).
- `version.json`의 `apkUrl`은 항상 `https://github.com/SmallTyrant/hololive_OCG_helper/releases/download/install_file1/app-release.apk` 고정 URL을 유지합니다.
- 버전 변경 시 `.github/release-notes/android/<versionName>.md` 파일을 함께 추가해야 합니다.
- 모바일 앱(APK/IPA)에는 `hololive_ocg.sqlite`를 번들링하지 않습니다. DB 배포는 별도 `DB` 릴리즈 태그를 통해 이루어집니다.

## 보안 주의사항

**절대 커밋하지 말 것**:
- `.p8` 파일 (iOS API Key)
- `.jks` 파일 (Android 키스토어)
- `keystore.properties` 파일
- 비밀번호, API 키, 토큰이 포함된 파일
