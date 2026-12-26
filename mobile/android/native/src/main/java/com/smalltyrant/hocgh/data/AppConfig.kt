package com.smalltyrant.hocgh.data

/**
 * Android 앱 전역 설정·상수 중앙 관리 파일.
 *
 * URL, 릴리즈 태그, 파일명, 네트워크 타임아웃, 덱 편성 규칙 등
 * 유지보수 시 변경 가능성이 있는 모든 고정 값을 한곳에서 관리합니다.
 * (iOS는 `AppPaths.swift`의 `AppConfig`와 1:1 대칭 구조를 유지합니다.)
 */
object AppConfig {

    /** 앱 식별자, 로컬 저장소 경로 및 설정 키 */
    object App {
        const val APP_NAME = "hOCG_H"
        const val HTTP_USER_AGENT = "hOCG_H/1.1"
        const val DB_FILE_NAME = "hololive_ocg.sqlite"
        const val DECK_LIBRARY_FILE_NAME = "deck_library.json"
        const val IMAGES_DIR_NAME = "images"
        const val DECKS_DIR_NAME = "decks"
        const val APK_UPDATES_DIR_NAME = "updates"

        const val PREFS_NAME = "hocg_settings"
        const val PREF_THEME_MODE = "theme_mode"
        const val PREF_PREFERRED_LANGUAGE = "preferred_language"
    }

    /** GitHub Releases 기반 DB·Android APK 자동 업데이트 설정 */
    object Release {
        const val GITHUB_REPO = "SmallTyrant/hololive_OCG_helper"

        const val DB_RELEASE_TAG = "DB"
        const val DB_ASSET_NAME = App.DB_FILE_NAME
        val DB_ALLOWED_EXTENSIONS = listOf(".sqlite", ".sqlite3", ".db")
        const val DB_RELEASE_API_URL = "https://api.github.com/repos/$GITHUB_REPO/releases/tags/$DB_RELEASE_TAG"
        const val DB_DIRECT_DOWNLOAD_URL = "https://github.com/$GITHUB_REPO/releases/download/$DB_RELEASE_TAG/$DB_ASSET_NAME"

        const val APP_RELEASE_TAG = "install_file1"
        const val APP_APK_ASSET_NAME = "app-release.apk"
        const val APP_VERSION_JSON_ASSET_NAME = "version.json"
        const val APP_APK_DIRECT_URL = "https://github.com/$GITHUB_REPO/releases/download/$APP_RELEASE_TAG/$APP_APK_ASSET_NAME"
        const val APP_VERSION_JSON_URL = "https://github.com/$GITHUB_REPO/releases/download/$APP_RELEASE_TAG/$APP_VERSION_JSON_ASSET_NAME"
        const val LATEST_RELEASE_API_URL = "https://api.github.com/repos/$GITHUB_REPO/releases/latest"
    }

    /** 공식 카드 사이트, 부시나비(DeckLog) 프록시 및 오픈소스 링크 */
    object External {
        const val OFFICIAL_SITE_BASE_URL = "https://hololive-official-cardgame.com"
        const val DECK_CONVERT_PROXY_BASE_URL = "https://hocg-deck-convert-api.onrender.com"
        const val DECK_LOG_BASE_URL = "https://decklog.bushiroad.com"
        const val DECK_LOG_JP_VIEW_BASE_URL = "https://decklog.bushiroad.com/view"
        const val DECK_LOG_GLOBAL_JP_VIEW_BASE_URL = "https://decklog-en.bushiroad.com/ja/view"
        const val DECK_LOG_GLOBAL_EN_VIEW_BASE_URL = "https://decklog-en.bushiroad.com/view"
        val DECK_LOG_VIEW_PREFIXES = listOf(
            "$DECK_LOG_GLOBAL_JP_VIEW_BASE_URL/",
            "$DECK_LOG_GLOBAL_EN_VIEW_BASE_URL/",
            "$DECK_LOG_JP_VIEW_BASE_URL/",
        )
        const val DECK_LOG_GAME_TITLE_ID_JP = 9
        const val DECK_LOG_GAME_TITLE_ID_GLOBAL_JP = 108
        const val DECK_LOG_GAME_TITLE_ID_GLOBAL_EN = 8
        const val DECK_LOG_MAX_TITLE_LENGTH = 25
        const val DECK_LOG_USER_AGENT = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36"

        const val DECK_CONVERT_GITHUB_URL = "https://github.com/Qrimpuff/hocg-deck-convert"
        const val DECK_CONVERT_LICENSE_URL = "https://github.com/Qrimpuff/hocg-deck-convert/blob/main/LICENSE"
    }

    /** 네트워크 타임아웃, 동시성 및 UI 디바운스/쿨다운 */
    object Network {
        const val IMAGE_TIMEOUT_SECONDS = 30L
        const val DB_DOWNLOAD_TIMEOUT_SECONDS = 120L
        const val DECK_LOG_CONNECT_TIMEOUT_MS = 30_000
        const val DECK_LOG_READ_TIMEOUT_MS = 45_000

        const val FOREGROUND_UPDATE_COOLDOWN_MS = 15_000L
        const val SEARCH_DEBOUNCE_MS = 120L
        const val BULK_IMAGE_RETRY_DELAY_MS = 120L
        const val OCR_FOCUS_RING_MS = 850L

        const val BULK_IMAGE_MAX_CONCURRENCY = 10
        const val BULK_IMAGE_RETRY_COUNT = 1
        const val DETAIL_PREFETCH_MAX_CONCURRENCY = 4
        const val DETAIL_PREFETCH_LIMIT = 20
    }

    /** 홀로라이브 OCG 덱 편성 규칙 및 레어리티 표시 순서 (전 플랫폼 공통) */
    object DeckRules {
        const val MAX_OSHI_CARDS = 1
        const val MAX_YELL_CARDS = 20
        const val MAX_MAIN_CARDS = 50
        const val DEFAULT_MAX_COPIES_PER_CARD = 4
        const val ONE_COPY_LIMIT = 1

        val OSHI_TYPE_KEYWORDS = listOf("오시", "推し")
        val YELL_KEYWORDS = listOf("옐", "엘", "yell", "エール")
        val ONE_COPY_RARITIES = setOf("OUR", "OSR")

        val UNLIMITED_KO_PHRASES = listOf(
            "덱에몇장이라도넣을수있",
            "이카드는갯수제한이없다",
            "이카드는수량제한이없다",
            "갯수제한이없다",
            "수량제한이없다",
            "몇장이라도넣을수있다",
            "갯수상관없이여러장넣을수있다",
            "수량상관없이여러장넣을수있다",
        )
        const val UNLIMITED_JA_FULL_PHRASE = "デッキに何枚でも入れられる"
        const val UNLIMITED_JA_PART_A = "何枚でも"
        const val UNLIMITED_JA_PART_B = "入れられる"

        val RARITY_DISPLAY_ORDER = listOf(
            "C", "U", "R", "RR", "SR", "S", "RE", "RRR",
            "OSR", "OUR", "UR", "SEC", "SY", "OC", "HR", "P",
        )
    }

    /** 공통 토스트 및 상태 안내 문구 */
    object Messages {
        const val DB_MISSING_TOAST = "DB파일이 없습니다. 네트워크 연결 후 메뉴에서 DB 수동갱신을 실행해주세요"
        const val DB_UPDATING_TOAST = "갱신중..."
        const val DB_UPDATED_TOAST = "갱신완료"
        const val APP_UPDATE_AVAILABLE_TOAST = "업데이트가 있습니다"
        const val OFFLINE_IMAGE_MESSAGE = "네트워크 연결이 필요합니다.\n또는 캐시된 이미지가 없습니다."
    }
}
