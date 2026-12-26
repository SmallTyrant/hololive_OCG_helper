import Foundation
import SQLite3
import CryptoKit

private let githubRepo = "SmallTyrant/hololive_OCG_helper"
private let dbReleaseTag = "DB"
private let dbReleaseAPI = URL(string: "https://api.github.com/repos/\(githubRepo)/releases/tags/\(dbReleaseTag)")!
private let dbDirectURL = URL(string: "https://github.com/\(githubRepo)/releases/download/\(dbReleaseTag)/hololive_ocg.sqlite")!

struct ReleaseDbInfo {
    let tag: String
    let assetName: String
    let assetURL: URL
    let assetUpdatedAt: String
    let assetDigest: String
    let publishedAt: String
    let createdAt: String
}

/// iOS 업데이트 저장소
/// - 정책: iOS 앱 바이너리 업데이트는 TestFlight로 배포되므로 GitHub 앱 신버전(APK/IPA) 업데이트 팝업을 절대 확인하거나 노출하지 않습니다.
/// - 본 저장소는 오직 GitHub Releases의 `DB` 태그(`hololive_ocg.sqlite`) 데이터 업데이트만 조회·다운로드합니다.
final class UpdateRepository {

    func latestReleaseDbInfo() async throws -> ReleaseDbInfo {
        var request = URLRequest(url: dbReleaseAPI)
        request.timeoutInterval = 20
        request.setValue("hOCG_H/1.1", forHTTPHeaderField: "User-Agent")
        request.setValue("application/vnd.github+json", forHTTPHeaderField: "Accept")

        let (data, response) = try await URLSession.shared.data(for: request)
        guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
            throw URLError(.badServerResponse)
        }

        let payload = try JSONSerialization.jsonObject(with: data) as? [String: Any]
        guard let payload else {
            throw URLError(.cannotParseResponse)
        }
        return try releaseInfo(from: payload)
    }

    func fetchRemoteDbDate() async -> String? {
        guard let info = try? await latestReleaseDbInfo() else {
            return nil
        }
        return formatIsoDateOrNil(
            !info.assetUpdatedAt.isEmpty
                ? info.assetUpdatedAt
                : (!info.publishedAt.isEmpty ? info.publishedAt : info.createdAt)
        )
    }

    func downloadLatestDb(to targetDBURL: URL) async throws -> ReleaseDbInfo {
        let releaseInfo: ReleaseDbInfo
        do {
            releaseInfo = try await latestReleaseDbInfo()
        } catch {
            releaseInfo = ReleaseDbInfo(
                tag: dbReleaseTag,
                assetName: "hololive_ocg.sqlite",
                assetURL: dbDirectURL,
                assetUpdatedAt: "",
                assetDigest: "",
                publishedAt: "",
                createdAt: "",
            )
        }

        var request = URLRequest(url: releaseInfo.assetURL)
        request.timeoutInterval = 120
        request.setValue("hOCG_H/1.1", forHTTPHeaderField: "User-Agent")
        request.setValue("application/octet-stream", forHTTPHeaderField: "Accept")

        let (tempDownloadedURL, response) = try await URLSession.shared.download(for: request)
        guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
            throw URLError(.badServerResponse)
        }

        let fm = FileManager.default
        let tempTarget = targetDBURL.appendingPathExtension(UUID().uuidString + ".download")
        if fm.fileExists(atPath: tempTarget.path) {
            try? fm.removeItem(at: tempTarget)
        }
        if fm.fileExists(atPath: targetDBURL.deletingLastPathComponent().path) == false {
            try fm.createDirectory(at: targetDBURL.deletingLastPathComponent(), withIntermediateDirectories: true)
        }

        try fm.copyItem(at: tempDownloadedURL, to: tempTarget)
        defer { try? fm.removeItem(at: tempTarget) }

        do {
            try validateSQLite(fileURL: tempTarget)
            if !releaseInfo.assetDigest.isEmpty {
                let bytes = try Data(contentsOf: tempTarget, options: .mappedIfSafe)
                let digest = SHA256.hash(data: bytes).map { String(format: "%02x", $0) }.joined()
                guard digest == releaseInfo.assetDigest else {
                    throw SQLiteError.execute("DB SHA-256 mismatch")
                }
            }
            try writeReleaseMeta(dbURL: tempTarget, info: releaseInfo)
            try replaceDatabase(sourceURL: tempTarget, targetURL: targetDBURL)
            // Repository fingerprints must change even when the DB uses WAL.
            try? fm.setAttributes([.modificationDate: Date()], ofItemAtPath: targetDBURL.path)
            return releaseInfo
        } catch {
            try? fm.removeItem(at: tempTarget)
            throw error
        }
    }

    private func releaseInfo(from payload: [String: Any]) throws -> ReleaseDbInfo {
        let tag = payload["tag_name"] as? String ?? "latest"
        let publishedAt = payload["published_at"] as? String ?? ""
        let createdAt = payload["created_at"] as? String ?? ""

        let assets = payload["assets"] as? [[String: Any]] ?? []
        guard let asset = pickAsset(from: assets) else {
            throw URLError(.resourceUnavailable)
        }

        let assetName = asset.name
        let assetURL = asset.url

        var assetUpdatedAt = ""
        var assetDigest = ""
        for item in assets {
            let name = item["name"] as? String ?? ""
            let urlString = item["browser_download_url"] as? String ?? ""
            if (name == assetName || urlString == assetURL.absoluteString),
               let updated = item["updated_at"] as? String {
                assetUpdatedAt = updated
                assetDigest = normalizeHash(item["digest"] as? String)
                break
            }
        }

        return ReleaseDbInfo(
            tag: tag,
            assetName: assetName,
            assetURL: assetURL,
            assetUpdatedAt: assetUpdatedAt,
            assetDigest: assetDigest,
            publishedAt: publishedAt,
            createdAt: createdAt,
        )
    }

    private func pickAsset(from assets: [[String: Any]]) -> (name: String, url: URL)? {
        for item in assets {
            let name = item["name"] as? String ?? ""
            let urlString = item["browser_download_url"] as? String ?? ""
            if name == "hololive_ocg.sqlite", let url = URL(string: urlString) {
                return (name, url)
            }
        }

        for item in assets {
            let name = item["name"] as? String ?? ""
            let urlString = item["browser_download_url"] as? String ?? ""
            if [".sqlite", ".sqlite3", ".db"].contains(where: { name.hasSuffix($0) }),
               let url = URL(string: urlString) {
                return (name, url)
            }
        }

        return nil
    }

    private func validateSQLite(fileURL: URL) throws {
        let data = try Data(contentsOf: fileURL, options: .mappedIfSafe)
        guard data.count > 16 else {
            throw URLError(.cannotDecodeContentData)
        }
        let header = Data("SQLite format 3\u{0}".utf8)
        guard data.prefix(16) == header else {
            throw URLError(.cannotDecodeContentData)
        }
        try withSQLite(path: fileURL.path, readOnly: true) { db in
            try validateAppSchema(db: db)
            let check = try sqlitePrepare(db: db, sql: "PRAGMA quick_check")
            defer { sqlite3_finalize(check) }
            guard sqlite3_step(check) == SQLITE_ROW, sqliteColumnString(check, index: 0) == "ok" else {
                throw SQLiteError.execute("DB integrity check failed")
            }
        }
    }

    private func replaceDatabase(sourceURL: URL, targetURL: URL) throws {
        try withSQLite(path: sourceURL.path, readOnly: true) { source in
            try withSQLite(path: targetURL.path, readOnly: false) { target in
                sqlite3_busy_timeout(target, 100)
                guard let backup = sqlite3_backup_init(target, "main", source, "main") else {
                    throw SQLiteError.execute(sqliteErrorMessage(target))
                }
                let deadline = Date().addingTimeInterval(15)
                var status: Int32
                repeat {
                    status = sqlite3_backup_step(backup, 128)
                    if status == SQLITE_BUSY || status == SQLITE_LOCKED {
                        Thread.sleep(forTimeInterval: 0.05)
                    }
                } while (status == SQLITE_OK || status == SQLITE_BUSY || status == SQLITE_LOCKED) && Date() < deadline
                // Finishing an incomplete backup rolls back its destination transaction.
                let finished = sqlite3_backup_finish(backup)
                guard status == SQLITE_DONE, finished == SQLITE_OK else {
                    throw SQLiteError.execute("DB replacement failed or timed out")
                }
            }
        }
    }

    private func normalizeHash(_ raw: String?) -> String {
        let value = (raw ?? "").trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        if value.hasPrefix("sha256:") {
            return String(value.dropFirst("sha256:".count)).trimmingCharacters(in: .whitespacesAndNewlines)
        }
        return value
    }

    private func writeReleaseMeta(dbURL: URL, info: ReleaseDbInfo) throws {
        try withSQLite(path: dbURL.path, readOnly: false) { db in
            if sqlite3_exec(
                db,
                "CREATE TABLE IF NOT EXISTS meta (key TEXT PRIMARY KEY, value TEXT NOT NULL)",
                nil,
                nil,
                nil
            ) != SQLITE_OK {
                throw SQLiteError.execute(sqliteErrorMessage(db))
            }

            let values: [String: String] = [
                "release_tag": info.tag,
                "release_asset_name": info.assetName,
                "release_asset_updated_at": info.assetUpdatedAt,
                "release_asset_digest": info.assetDigest,
                "release_published_at": info.publishedAt,
                "release_created_at": info.createdAt,
            ]

            sqlite3_exec(db, "BEGIN TRANSACTION", nil, nil, nil)
            do {
                for (key, value) in values where !value.isEmpty {
                    let deleteStmt = try sqlitePrepare(db: db, sql: "DELETE FROM meta WHERE key=?")
                    defer { sqlite3_finalize(deleteStmt) }
                    try sqliteBind([.text(key)], to: deleteStmt)
                    if sqlite3_step(deleteStmt) != SQLITE_DONE {
                        throw SQLiteError.step(sqliteErrorMessage(db))
                    }

                    let insertStmt = try sqlitePrepare(
                        db: db,
                        sql: "INSERT INTO meta(key, value) VALUES(?, ?)",
                    )
                    defer { sqlite3_finalize(insertStmt) }
                    try sqliteBind([.text(key), .text(value)], to: insertStmt)
                    if sqlite3_step(insertStmt) != SQLITE_DONE {
                        throw SQLiteError.step(sqliteErrorMessage(db))
                    }
                }
                sqlite3_exec(db, "COMMIT", nil, nil, nil)
            } catch {
                sqlite3_exec(db, "ROLLBACK", nil, nil, nil)
                throw error
            }
        }
    }
}
