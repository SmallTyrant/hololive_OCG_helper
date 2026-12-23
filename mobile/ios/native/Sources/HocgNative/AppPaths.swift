import Foundation

private let appName = "hOCG_H"
private let dbFileName = "hololive_ocg.sqlite"
private let imageBaseURL = URL(string: "https://hololive-official-cardgame.com")!

final class AppPaths {
    private let fileManager: FileManager

    let rootURL: URL
    let dbURL: URL
    let imagesURL: URL
    let decksURL: URL

    init(fileManager: FileManager = .default) {
        self.fileManager = fileManager

        let base = fileManager.urls(for: .documentDirectory, in: .userDomainMask).first!
        let root = base.appendingPathComponent(appName, isDirectory: true)
        let images = root.appendingPathComponent("images", isDirectory: true)
        let decks = root.appendingPathComponent("decks", isDirectory: true)

        try? fileManager.createDirectory(at: root, withIntermediateDirectories: true)
        try? fileManager.createDirectory(at: images, withIntermediateDirectories: true)
        try? fileManager.createDirectory(at: decks, withIntermediateDirectories: true)

        rootURL = root
        dbURL = root.appendingPathComponent(dbFileName)
        imagesURL = images
        decksURL = decks
    }

    var deckLibraryURL: URL {
        decksURL.appendingPathComponent("deck_library.json")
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
            return URL(string: imageBaseURL.absoluteString + input)
        }
        return imageBaseURL.appendingPathComponent(input)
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
            deck.entries.count <= 200 && deck.entries.allSatisfy { (1...999).contains($0.qty) }
        }
    }
}
