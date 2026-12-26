import Foundation
import Network

actor ImageDownloadTracker {
    private var running: Set<String> = []

    func start(_ key: String) -> Bool {
        if running.contains(key) {
            return false
        }
        running.insert(key)
        return true
    }

    func finish(_ key: String) {
        running.remove(key)
    }
}

final class ImageRepository {
    private let paths: AppPaths
    private let tracker = ImageDownloadTracker()
    private let monitor = NWPathMonitor()
    private let monitorQueue = DispatchQueue(label: "hocg.network.monitor")
    private let offlineImageMessage = AppConfig.Messages.offlineImageMessage
    private let session: URLSession

    init(paths: AppPaths) {
        self.paths = paths
        let config = URLSessionConfiguration.ephemeral
        config.waitsForConnectivity = false
        config.timeoutIntervalForRequest = AppConfig.Network.imageRequestTimeoutSeconds
        config.timeoutIntervalForResource = AppConfig.Network.imageResourceTimeoutSeconds
        self.session = URLSession(configuration: config)
        monitor.start(queue: monitorQueue)
    }

    deinit {
        monitor.cancel()
    }

    func downloadIfNeeded(cardNumber: String, imageURL: String, variant: String = "") async -> CardImageState {
        let trimmedCard = cardNumber.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmedCard.isEmpty else {
            return .placeholder("이미지 없음")
        }

        let localURL = paths.localImageURL(cardNumber: trimmedCard, variant: variant)
        if FileManager.default.fileExists(atPath: localURL.path) {
            let size = (try? FileManager.default.attributesOfItem(atPath: localURL.path)[.size] as? NSNumber)?.int64Value ?? 0
            if size > 0 {
                return .local(localURL)
            }
            try? FileManager.default.removeItem(at: localURL)
        }

        guard let resolved = paths.resolveImageURL(imageURL) else {
            return .placeholder("이미지 URL 없음")
        }

        if monitor.currentPath.status == .unsatisfied {
            return .error(offlineImageMessage)
        }

        let shouldDownload = await tracker.start("\(trimmedCard)|\(variant)")
        if !shouldDownload {
            return .remote(resolved)
        }

        defer {
            Task {
                await tracker.finish("\(trimmedCard)|\(variant)")
            }
        }

        do {
            var request = URLRequest(url: resolved)
            request.timeoutInterval = AppConfig.Network.imageRequestTimeoutSeconds
            request.setValue(AppConfig.App.httpUserAgent, forHTTPHeaderField: "User-Agent")
            let (tempFile, response) = try await session.download(for: request)
            guard let http = response as? HTTPURLResponse else {
                return .error("이미지 로딩 실패")
            }
            guard (200..<300).contains(http.statusCode) else {
                return .error("이미지 로딩 실패 (HTTP \(http.statusCode))")
            }
            if let mime = http.mimeType?.lowercased(), !mime.isEmpty, !mime.hasPrefix("image/") {
                return .error("이미지 로딩 실패")
            }
            let downloadedSize = (try? FileManager.default.attributesOfItem(atPath: tempFile.path)[.size] as? NSNumber)?.int64Value ?? 0
            guard downloadedSize > 0 else {
                return .error("이미지 로딩 실패")
            }

            let destination = localURL
            let tempDestination = destination.appendingPathExtension("tmp")
            let fm = FileManager.default
            if fm.fileExists(atPath: tempDestination.path) {
                try? fm.removeItem(at: tempDestination)
            }
            try fm.moveItem(at: tempFile, to: tempDestination)
            if fm.fileExists(atPath: destination.path) {
                try fm.removeItem(at: destination)
            }
            try fm.moveItem(at: tempDestination, to: destination)
            return .local(destination)
        } catch {
            if let urlError = error as? URLError {
                switch urlError.code {
                case .notConnectedToInternet,
                        .networkConnectionLost,
                        .cannotConnectToHost,
                        .cannotFindHost,
                        .dnsLookupFailed,
                        .timedOut:
                    return .error(offlineImageMessage)
                default:
                    break
                }
            }
            if monitor.currentPath.status == .unsatisfied {
                return .error(offlineImageMessage)
            }
            return .error("이미지 로딩 실패")
        }
    }
}
