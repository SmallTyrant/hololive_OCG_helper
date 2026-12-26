import Foundation

/// iOS 앱 전역 설정·상수 중앙 관리 네임스페이스.
///
/// URL, DB 릴리즈 태그, 파일명, 네트워크 타임아웃, 덱 편성 규칙 등
/// 유지보수 시 변경 가능성이 있는 모든 고정 값을 한곳에서 관리합니다.
/// (Android는 `AppConfig.kt`와 1:1 대칭 구조를 유지합니다.)
enum AppConfig {

    /// 앱 식별자 및 로컬 저장소 경로
    enum App {
        static let appName = "hOCG_H"
        static let httpUserAgent = "hOCG_H/1.1"
        static let dbFileName = "hololive_ocg.sqlite"
        static let deckLibraryFileName = "deck_library.json"
        static let imagesDirName = "images"
        static let decksDirName = "decks"
    }

    /// GitHub Releases 기반 DB 업데이트 설정 (iOS 앱 배포는 TestFlight 전용)
    enum Release {
        static let githubRepo = "SmallTyrant/hololive_OCG_helper"
        static let dbReleaseTag = "DB"
        static let dbAssetName = App.dbFileName
        static let dbAllowedExtensions = [".sqlite", ".sqlite3", ".db"]
        static let dbReleaseAPIURL = URL(string: "https://api.github.com/repos/\(githubRepo)/releases/tags/\(dbReleaseTag)")!
        static let dbDirectDownloadURL = URL(string: "https://github.com/\(githubRepo)/releases/download/\(dbReleaseTag)/\(dbAssetName)")!
    }

    /// 공식 카드 사이트, 부시나비(DeckLog) 프록시 및 오픈소스 링크
    enum External {
        static let officialSiteBaseURL = URL(string: "https://hololive-official-cardgame.com")!
        static let deckConvertProxyBaseURL = "https://hocg-deck-convert-api.onrender.com"
        static let deckLogBaseURL = "https://decklog.bushiroad.com"
        static let deckLogJpViewBaseURL = "https://decklog.bushiroad.com/view"
        static let deckLogGlobalJpViewBaseURL = "https://decklog-en.bushiroad.com/ja/view"
        static let deckLogGlobalEnViewBaseURL = "https://decklog-en.bushiroad.com/view"
        static let deckLogViewPrefixes = [
            "\(deckLogGlobalJpViewBaseURL)/",
            "\(deckLogGlobalEnViewBaseURL)/",
            "\(deckLogJpViewBaseURL)/",
        ]
        static let deckLogGameTitleIdJp = 9
        static let deckLogGameTitleIdGlobalJp = 108
        static let deckLogGameTitleIdGlobalEn = 8
        static let deckLogMaxTitleLength = 25
        static let deckLogUserAgent = "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15"

        static let deckConvertGitHubURL = URL(string: "https://github.com/Qrimpuff/hocg-deck-convert")!
        static let deckConvertLicenseURL = URL(string: "https://github.com/Qrimpuff/hocg-deck-convert/blob/main/LICENSE")!
    }

    /// 네트워크 타임아웃, 동시성 및 UI 쿨다운
    enum Network {
        static let apiTimeoutSeconds: TimeInterval = 20
        static let imageRequestTimeoutSeconds: TimeInterval = 20
        static let imageResourceTimeoutSeconds: TimeInterval = 25
        static let dbDownloadTimeoutSeconds: TimeInterval = 120
        static let deckLogTimeoutSeconds: TimeInterval = 45
        static let foregroundDbCheckCooldownSeconds: TimeInterval = 15.0
        static let deckToastDurationNanoseconds: UInt64 = 2_000_000_000

        static let bulkImageMaxConcurrency = 10
        static let bulkImageRetryCount = 1
        static let detailPrefetchLimit = 20
        static let detailPrefetchMaxConcurrency = 4
        static let maxDeckImageDownloadBytes: Int64 = 5 * 1024 * 1024
        static let deckGridThumbnailMaxPixelSize = 210
    }

    /// 홀로라이브 OCG 덱 편성 규칙 및 레어리티 표시 순서 (전 플랫폼 공통)
    enum DeckRules {
        static let maxOshiCards = 1
        static let maxYellCards = 20
        static let maxMainCards = 50
        static let defaultMaxCopiesPerCard = 4
        static let oneCopyLimit = 1
        static let maxSavedDeckEntries = 200
        static let maxSavedEntryQty = 999

        static let oshiTypeKeywords = ["오시", "推し"]
        static let yellKeywords = ["옐", "엘", "yell", "エール"]
        static let oneCopyRarities: Set<String> = ["OUR", "OSR"]

        static let unlimitedKoPhrases = [
            "덱에몇장이라도넣을수있",
            "이카드는갯수제한이없다",
            "이카드는수량제한이없다",
            "갯수제한이없다",
            "수량제한이없다",
            "몇장이라도넣을수있다",
            "갯수상관없이여러장넣을수있다",
            "수량상관없이여러장넣을수있다",
        ]
        static let unlimitedJaFullPhrase = "デッキに何枚でも入れられる"
        static let unlimitedJaPartA = "何枚でも"
        static let unlimitedJaPartB = "入れられる"

        static let rarityDisplayOrder = [
            "C", "U", "R", "RR", "SR", "S", "RE", "RRR",
            "OSR", "OUR", "UR", "SEC", "SY", "OC", "HR", "P",
        ]
    }

    /// 공통 토스트 및 상태 안내 문구
    enum Messages {
        static let dbMissingToast = "DB파일이 없습니다. 네트워크 연결 후 메뉴에서 DB 수동갱신을 실행해주세요"
        static let dbUpdatingToast = "갱신중..."
        static let dbUpdatedToast = "갱신완료"
        static let offlineImageMessage = "네트워크 연결이 필요합니다.\n또는 캐시된 이미지가 없습니다."
    }
}

final class AppPaths {
    private let fileManager: FileManager

    let rootURL: URL
    let dbURL: URL
    let imagesURL: URL
    let decksURL: URL

    init(fileManager: FileManager = .default) {
        self.fileManager = fileManager

        let base = fileManager.urls(for: .documentDirectory, in: .userDomainMask).first!
        let root = base.appendingPathComponent(AppConfig.App.appName, isDirectory: true)
        let images = root.appendingPathComponent(AppConfig.App.imagesDirName, isDirectory: true)
        let decks = root.appendingPathComponent(AppConfig.App.decksDirName, isDirectory: true)

        try? fileManager.createDirectory(at: root, withIntermediateDirectories: true)
        try? fileManager.createDirectory(at: images, withIntermediateDirectories: true)
        try? fileManager.createDirectory(at: decks, withIntermediateDirectories: true)

        rootURL = root
        dbURL = root.appendingPathComponent(AppConfig.App.dbFileName)
        imagesURL = images
        decksURL = decks
    }

    var deckLibraryURL: URL {
        decksURL.appendingPathComponent(AppConfig.App.deckLibraryFileName)
    }

    func localImageURL(cardNumber: String, variant: String = "") -> URL {
        let safe = sanitizeCardNumber(cardNumber)
        let suffix = variant.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? "" : "__\(sanitizeCardNumber(variant))"
        return imagesURL.appendingPathComponent("\(safe)\(suffix).png")
    }

    func resolveImageURL(_ raw: String) -> URL? {
        let input = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !input.isEmpty else {
            return nil
        }
        if input.hasPrefix("http://") || input.hasPrefix("https://") {
            return URL(string: input)
        }
        if input.hasPrefix("/") {
            return URL(string: AppConfig.External.officialSiteBaseURL.absoluteString + input)
        }
        return AppConfig.External.officialSiteBaseURL.appendingPathComponent(input)
    }

    /// Mobile builds intentionally do not bundle hololive_ocg.sqlite.
    /// The app creates its private data directory first and downloads the DB
    /// from the GitHub DB release on first launch/update.
    @discardableResult
    func copyBundledDbIfMissing() -> Bool { false }

    /// No bundled DB fallback exists; users recover by downloading the DB again.
    @discardableResult
    func restoreBundledDb() -> Bool { false }

    private func sanitizeCardNumber(_ cardNumber: String) -> String {
        let trimmed = cardNumber.trimmingCharacters(in: .whitespacesAndNewlines)
        if trimmed.isEmpty {
            return "unknown"
        }
        let replaced = trimmed.replacingOccurrences(of: "/", with: "_")
        let safe = replaced.replacingOccurrences(
            of: "[^A-Za-z0-9._-]+",
            with: "_",
            options: .regularExpression,
        )
        return safe.isEmpty ? "unknown" : safe
    }
}

final class DeckStorage {
    private static let fileLock = NSRecursiveLock()
    private let paths: AppPaths
    private let fileManager: FileManager
    private let encoder: JSONEncoder
    private let decoder: JSONDecoder

    init(paths: AppPaths = AppPaths(), fileManager: FileManager = .default) {
        self.paths = paths
        self.fileManager = fileManager
        self.encoder = JSONEncoder()
        self.decoder = JSONDecoder()

        encoder.outputFormatting = [.prettyPrinted, .sortedKeys]
        decoder.dateDecodingStrategy = .iso8601
        encoder.dateEncodingStrategy = .iso8601
    }

    func loadLibrary() -> DeckLibraryRecord {
        Self.fileLock.lock()
        defer { Self.fileLock.unlock() }
        let url = paths.deckLibraryURL
        for candidate in [url, url.appendingPathExtension("bak")] {
            if let data = try? Data(contentsOf: candidate),
               let decoded = try? decoder.decode(DeckLibraryRecord.self, from: data),
               isValid(decoded) {
                return decoded
            }
        }
        return DeckLibraryRecord()
    }

    @discardableResult
    func saveLibrary(_ library: DeckLibraryRecord) -> Bool {
        Self.fileLock.lock()
        defer { Self.fileLock.unlock() }
        guard isValid(library) else { return false }
        let url = paths.deckLibraryURL
        let backup = url.appendingPathExtension("bak")
        do {
            let data = try encoder.encode(library)
            if fileManager.fileExists(atPath: url.path) {
                let previous = try Data(contentsOf: url)
                if let decoded = try? decoder.decode(DeckLibraryRecord.self, from: previous), isValid(decoded) {
                    try previous.write(to: backup, options: .atomic)
                } else {
                    try previous.write(to: url.appendingPathExtension("invalid.\(UUID().uuidString)"), options: .atomic)
                }
            }
            try data.write(to: url, options: .atomic)
            return true
        } catch {
            return false
        }
    }

    func exportData(for decks: [SavedDeckRecord]) -> Data? {
        Self.fileLock.lock()
        defer { Self.fileLock.unlock() }
        let library = DeckLibraryRecord(decks: decks)
        guard isValid(library) else { return nil }
        return try? encoder.encode(library)
    }

    func importData(_ data: Data) -> [SavedDeckRecord] {
        Self.fileLock.lock()
        defer { Self.fileLock.unlock() }
        guard let decoded = try? decoder.decode(DeckLibraryRecord.self, from: data), isValid(decoded) else {
            return []
        }
        return decoded.decks
    }

    private func isValid(_ library: DeckLibraryRecord) -> Bool {
        library.decks.allSatisfy { deck in
            deck.entries.count <= AppConfig.DeckRules.maxSavedDeckEntries &&
                deck.entries.allSatisfy { (1...AppConfig.DeckRules.maxSavedEntryQty).contains($0.qty) }
        }
    }
}
