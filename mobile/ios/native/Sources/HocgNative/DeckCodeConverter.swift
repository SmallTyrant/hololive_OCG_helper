import Foundation

// MARK: - HoloDuel deck code
// Format: O:<oshiID>|D:<id>x<n>,...|C:<id>x<n>,...
// Then Base64-encoded

enum DeckCodeConverter {

    // MARK: - 카드 분류 helpers

    static func isOshiCard(_ card: DeckCardCandidate) -> Bool {
        AppConfig.DeckRules.oshiTypeKeywords.contains(where: { card.cardType.contains($0) })
    }

    private static func isYellCardNumber(_ cardNumber: String) -> Bool {
        let trimmed = cardNumber.trimmingCharacters(in: .whitespacesAndNewlines)
        guard trimmed.count >= 3 else { return false }
        let prefix = trimmed.prefix(2).uppercased()
        let thirdIndex = trimmed.index(trimmed.startIndex, offsetBy: 2)
        return prefix == "HY" && trimmed[thirdIndex].isNumber
    }

    static func isYellCard(_ card: DeckCardCandidate) -> Bool {
        if isOshiCard(card) { return false }
        if isYellCardNumber(card.cardNumber) { return true }
        let c = card.color.lowercased()
        let t = card.cardType.lowercased()
        return AppConfig.DeckRules.yellKeywords.contains(where: { c.contains($0) || t.contains($0) })
    }

    // MARK: - HoloDuel Export

    /// (cardNumber, qty, card) 배열 → HoloDuel Base64 코드
    static func exportHoloDuel(entries: [(cardNumber: String, qty: Int, card: DeckCardCandidate)]) -> String? {
        var oshiID: String? = nil
        var deckOrder: [String] = []
        var deckCounts: [String: Int] = [:]
        var cheerOrder: [String] = []
        var cheerCounts: [String: Int] = [:]

        for (cardNumber, qty, card) in entries where qty > 0 {
            if isOshiCard(card) {
                oshiID = cardNumber
            } else if isYellCard(card) {
                if cheerCounts[cardNumber] == nil { cheerOrder.append(cardNumber) }
                cheerCounts[cardNumber, default: 0] += qty
            } else {
                if deckCounts[cardNumber] == nil { deckOrder.append(cardNumber) }
                deckCounts[cardNumber, default: 0] += qty
            }
        }

        guard let oshi = oshiID else { return nil }

        let deckPart = deckOrder.compactMap { cn in deckCounts[cn].map { "\(cn)x\($0)" } }.joined(separator: ",")
        let cheerPart = cheerOrder.compactMap { cn in cheerCounts[cn].map { "\(cn)x\($0)" } }.joined(separator: ",")
        let raw = "O:\(oshi)|D:\(deckPart)|C:\(cheerPart)"

        return Data(raw.utf8).base64EncodedString()
    }

    // MARK: - HoloDuel Import

    struct HoloDuelDeck {
        let oshiCardNumber: String
        let deckEntries: [(cardNumber: String, qty: Int)]
        let cheerEntries: [(cardNumber: String, qty: Int)]
    }

    static func importHoloDuel(_ code: String) -> HoloDuelDeck? {
        let trimmed = code.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let data = Data(base64Encoded: trimmed),
              let raw = String(data: data, encoding: .utf8) else { return nil }

        let parts = raw.components(separatedBy: "|")
        guard parts.count == 3 else { return nil }

        guard let oshiPart = parts.first(where: { $0.hasPrefix("O:") }),
              let deckPart = parts.first(where: { $0.hasPrefix("D:") }),
              let cheerPart = parts.first(where: { $0.hasPrefix("C:") }) else { return nil }

        let oshi = String(oshiPart.dropFirst(2))
        guard !oshi.isEmpty else { return nil }

        func parseEntries(_ str: String) -> [(String, Int)]? {
            let body = String(str.dropFirst(2))
            if body.isEmpty { return [] }
            var result: [(String, Int)] = []
            for token in body.components(separatedBy: ",") {
                let p = token.components(separatedBy: "x")
                guard p.count == 2, let qty = Int(p[1]), (1...999).contains(qty) else { return nil }
                result.append((p[0], qty))
            }
            return result
        }

        guard let deck = parseEntries(deckPart),
              let cheer = parseEntries(cheerPart) else { return nil }

        return HoloDuelDeck(oshiCardNumber: oshi, deckEntries: deck, cheerEntries: cheer)
    }

    // MARK: - 기존 앱 JSON 폴백 임포트 (하위 호환)

    /// HoloDuel base64를 먼저 시도, 실패 시 nil 반환 (caller가 JSON fallback 처리)
    static func importAuto(_ code: String) -> HoloDuelDeck? {
        return importHoloDuel(code)
    }

    // MARK: - holoDelta Export/Import

    struct HoloDeltaEntry {
        let cardNumber: String
        let qty: Int
        let artIndex: Int
    }

    struct HoloDeltaDeck {
        let deckName: String?
        let oshiCardNumber: String
        let oshiArtIndex: Int
        let deckEntries: [HoloDeltaEntry]
        let cheerEntries: [HoloDeltaEntry]
    }

    static func exportHoloDelta(
        entries: [(cardNumber: String, qty: Int, card: DeckCardCandidate)],
        title: String
    ) -> String? {
        var oshi: [Any]?
        var deck: [[Any]] = []
        var cheer: [[Any]] = []

        for (cardNumber, qty, card) in entries {
            let artIndex = deltaArtIndex(card: card)
            if isOshiCard(card) {
                oshi = [cardNumber, artIndex]
            } else if isYellCard(card) {
                cheer.append([cardNumber, qty, artIndex])
            } else {
                deck.append([cardNumber, qty, artIndex])
            }
        }
        guard let oshi else { return nil }

        let payload: [String: Any] = [
            "deckName": title,
            "oshi": oshi,
            "deck": deck,
            "cheerDeck": cheer,
        ]
        guard let data = try? JSONSerialization.data(withJSONObject: payload),
              let json = String(data: data, encoding: .utf8) else {
            return nil
        }
        return json
    }

    static func importHoloDelta(_ code: String) -> HoloDeltaDeck? {
        let trimmed = code.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return nil }

        let rawData: Data?
        if trimmed.hasPrefix("{") {
            rawData = trimmed.data(using: .utf8)
        } else {
            rawData = decodeBase64URLSafe(trimmed)
        }

        guard let rawData,
              let json = try? JSONSerialization.jsonObject(with: rawData) as? [String: Any] else {
            return nil
        }

        guard let oshiArr = json["oshi"] as? [Any], oshiArr.count >= 2,
              let oshiCN = oshiArr[0] as? String,
              let oshiArt = toInt(oshiArr[1]), oshiArt >= 0 else {
            return nil
        }

        func parseEntryList(_ key: String) -> [HoloDeltaEntry]? {
            guard let arr = json[key] as? [[Any]] else { return [] }
            var result: [HoloDeltaEntry] = []
            for row in arr {
                guard row.count >= 3,
                      let cardNumber = row[0] as? String,
                      let qty = toInt(row[1]), (1...999).contains(qty),
                      let art = toInt(row[2]), art >= 0 else {
                    return nil
                }
                result.append(HoloDeltaEntry(cardNumber: cardNumber, qty: qty, artIndex: art))
            }
            return result
        }

        guard let deck = parseEntryList("deck"),
              let cheer = parseEntryList("cheerDeck") else {
            return nil
        }

        let deckName = (json["deckName"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines)
        return HoloDeltaDeck(
            deckName: deckName?.isEmpty == true ? nil : deckName,
            oshiCardNumber: oshiCN,
            oshiArtIndex: oshiArt,
            deckEntries: deck,
            cheerEntries: cheer
        )
    }

    // MARK: - Bushiroad (DeckLog) 서버 및 구조체

    /// 부시나비 DeckLog 서버 구분 (일본 / 글로벌 일본어판 / 글로벌 영문판)
    enum BushiServer: String, CaseIterable, Identifiable {
        case japan
        case globalJp
        case globalEn

        var id: String { rawValue }

        var label: String {
            switch self {
            case .japan: return "일본 (JP)"
            case .globalJp: return "글로벌 (일본어 카드)"
            case .globalEn: return "글로벌 (영문 카드)"
            }
        }

        var subtitle: String {
            switch self {
            case .japan: return "decklog.bushiroad.com"
            case .globalJp: return "decklog-en.bushiroad.com/ja"
            case .globalEn: return "decklog-en.bushiroad.com"
            }
        }

        var gameTitleId: Int {
            switch self {
            case .japan: return AppConfig.External.deckLogGameTitleIdJp
            case .globalJp: return AppConfig.External.deckLogGameTitleIdGlobalJp
            case .globalEn: return AppConfig.External.deckLogGameTitleIdGlobalEn
            }
        }

        var viewBaseURL: String {
            switch self {
            case .japan: return AppConfig.External.deckLogJpViewBaseURL
            case .globalJp: return AppConfig.External.deckLogGlobalJpViewBaseURL
            case .globalEn: return AppConfig.External.deckLogGlobalEnViewBaseURL
            }
        }

        var usesEnglishManageId: Bool {
            self == .globalEn
        }
    }

    struct BushiDeckCard {
        let cardNumber: String
        let num: Int
        let manageId: String
    }

    struct BushiDeck {
        let deckId: String
        let title: String
        let pList: [BushiDeckCard]
        let list: [BushiDeckCard]
        let subList: [BushiDeckCard]
    }

    static func detectBushiServer(from rawInput: String) -> BushiServer? {
        let lower = rawInput.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        if lower.hasPrefix("\(AppConfig.External.deckLogGlobalJpViewBaseURL)/") {
            return .globalJp
        }
        if lower.hasPrefix("\(AppConfig.External.deckLogGlobalEnViewBaseURL)/") {
            return .globalEn
        }
        if lower.hasPrefix("\(AppConfig.External.deckLogJpViewBaseURL)/") {
            return .japan
        }
        return nil
    }

    // MARK: - DeckLog Fetch (import)

    static func fetchBushiDeck(codeOrURL: String, server: BushiServer? = nil) async throws -> BushiDeck {
        let normalizedCode = normalizeBushiCode(codeOrURL)
        guard !normalizedCode.isEmpty,
              normalizedCode.allSatisfy({ $0.isLetter || $0.isNumber }) else {
            throw DeckCodeError.parseError("올바르지 않은 부시나비 코드입니다.")
        }
        let detectedServer = detectBushiServer(from: codeOrURL) ?? server

        let apiURL = URL(string: "\(AppConfig.External.deckConvertProxyBaseURL)/view-deck")!
        var req = URLRequest(url: apiURL)
        req.timeoutInterval = AppConfig.Network.deckLogTimeoutSeconds
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.setValue(AppConfig.External.deckLogUserAgent, forHTTPHeaderField: "User-Agent")
        var requestBody: [String: Any] = [
            "code": normalizedCode,
        ]
        if let detectedServer {
            requestBody["game_title_id"] = detectedServer.gameTitleId
        } else {
            requestBody["game_title_id"] = NSNull()
        }
        req.httpBody = try JSONSerialization.data(withJSONObject: requestBody)

        let (data, resp) = try await URLSession.shared.data(for: req)
        let statusCode = (resp as? HTTPURLResponse)?.statusCode ?? 0
        guard statusCode == 200 else {
            throw DeckCodeError.parseError("HTTP \(statusCode)")
        }

        return try parseBushiResponse(data: data, code: normalizedCode)
    }

    // MARK: - DeckLog Publish (export)

    /// entries: (cardNumber, qty, card) + dbRepository for manage_id
    static func publishBushiDeck(
        entries: [(cardNumber: String, qty: Int, card: DeckCardCandidate)],
        title: String,
        server: BushiServer = .japan,
        manageIdLookup: (Int64) -> Int?,
        manageIdEnLookup: (String, String) -> Int? = { _, _ in nil }
    ) async throws -> String {
        var oshiList: [[String: Any]] = []
        var mainList: [[String: Any]] = []
        var cheerList: [[String: Any]] = []
        var missingEnCards: [String] = []

        for (cardNumber, qty, card) in entries {
            let midInt: Int?
            if server.usesEnglishManageId {
                let enId = manageIdEnLookup(cardNumber, card.rarity)
                if enId == nil {
                    missingEnCards.append(cardNumber)
                }
                midInt = enId
            } else {
                let illustrationMid = card.illustrations
                    .first(where: { $0.rarity.caseInsensitiveCompare(card.rarity) == .orderedSame })?
                    .manageIdJp
                midInt = illustrationMid ?? manageIdLookup(card.printId)
            }
            let mid = midInt.map { "\($0)" } ?? ""
            let item: [String: Any] = ["card_number": cardNumber, "num": qty, "manage_id": mid]
            if isOshiCard(card) {
                oshiList.append(item)
            } else if isYellCard(card) {
                cheerList.append(item)
            } else {
                mainList.append(item)
            }
        }

        if server.usesEnglishManageId && !missingEnCards.isEmpty {
            let unique = Array(NSOrderedSet(array: missingEnCards)).compactMap { $0 as? String }.prefix(3).joined(separator: ", ")
            throw DeckCodeError.publishFailed("글로벌 영문판 미출시 카드가 포함되어 있습니다 (\(unique)). '글로벌 (일본어 카드)' 서버를 선택해 주세요.")
        }

        let clampedTitle = String(title.prefix(AppConfig.External.deckLogMaxTitleLength))
        let body: [String: Any] = [
            "game_title_id": server.gameTitleId,
            "deck_id": "",
            "title": clampedTitle.isEmpty ? "덱" : clampedTitle,
            "p_list": oshiList,
            "list": mainList,
            "sub_list": cheerList,
        ]

        let apiURL = URL(string: "\(AppConfig.External.deckConvertProxyBaseURL)/publish-deck")!
        var req = URLRequest(url: apiURL)
        req.timeoutInterval = AppConfig.Network.deckLogTimeoutSeconds
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.setValue(AppConfig.External.deckLogUserAgent, forHTTPHeaderField: "User-Agent")
        req.httpBody = try JSONSerialization.data(withJSONObject: body)

        let (data, resp) = try await URLSession.shared.data(for: req)
        let statusCode = (resp as? HTTPURLResponse)?.statusCode ?? 0
        guard statusCode == 200 else {
            throw DeckCodeError.publishFailed("HTTP \(statusCode)")
        }

        guard let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let deckId = json["deck_id"] as? String, !deckId.isEmpty else {
            let raw = String(data: data, encoding: .utf8) ?? "(empty)"
            throw DeckCodeError.publishFailed(raw.prefix(120).description)
        }

        return "\(server.viewBaseURL)/\(deckId)"
    }

    // MARK: - Private helpers

    static func normalizeBushiCode(_ rawInput: String) -> String {
        let trimmed = rawInput.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return "" }
        let lower = trimmed.lowercased()

        let extracted: String
        if let matchedPrefix = AppConfig.External.deckLogViewPrefixes.first(where: { lower.hasPrefix($0) }) {
            extracted = String(trimmed.dropFirst(matchedPrefix.count))
        } else {
            extracted = trimmed
        }

        let withoutQuery = extracted.split(separator: "?", maxSplits: 1, omittingEmptySubsequences: false).first.map(String.init) ?? extracted
        let withoutHash = withoutQuery.split(separator: "#", maxSplits: 1, omittingEmptySubsequences: false).first.map(String.init) ?? withoutQuery
        return withoutHash.trimmingCharacters(in: CharacterSet(charactersIn: "/").union(.whitespacesAndNewlines)).lowercased()
    }

    private static func parseBushiResponse(data: Data, code: String) throws -> BushiDeck {
        guard let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            throw DeckCodeError.parseError("응답을 파싱할 수 없습니다.")
        }
        guard !(json.isEmpty), let _ = json["deck_id"] else {
            throw DeckCodeError.parseError("덱을 찾을 수 없습니다. 코드: \(code)")
        }

        let deckId = json["deck_id"] as? String ?? code
        let title = json["title"] as? String ?? ""

        func parseList(_ key: String) -> [BushiDeckCard] {
            guard let arr = json[key] as? [[String: Any]] else { return [] }
            return arr.compactMap { item in
                guard let cn = item["card_number"] as? String, !cn.isEmpty else { return nil }
                let num: Int
                if let n = item["num"] as? Int { num = n }
                else if let n = item["num"] as? String, let nInt = Int(n) { num = nInt }
                else { return nil }
                guard (1...999).contains(num) else { return nil }
                let mid = item["manage_id"] as? String ?? ""
                return BushiDeckCard(cardNumber: cn, num: num, manageId: mid)
            }
        }

        return BushiDeck(
            deckId: deckId,
            title: title,
            pList: parseList("p_list"),
            list: parseList("list"),
            subList: parseList("sub_list")
        )
    }

    private static func decodeBase64URLSafe(_ text: String) -> Data? {
        var base64 = text
            .replacingOccurrences(of: "-", with: "+")
            .replacingOccurrences(of: "_", with: "/")
        let remainder = base64.count % 4
        if remainder != 0 {
            base64 += String(repeating: "=", count: 4 - remainder)
        }
        return Data(base64Encoded: base64)
    }

    private static func toInt(_ value: Any) -> Int? {
        if let i = value as? Int { return i }
        if let s = value as? String { return Int(s) }
        if let d = value as? Double { return Int(exactly: d) }
        return nil
    }

    private static func deltaArtIndex(card: DeckCardCandidate) -> Int {
        guard !card.illustrations.isEmpty else { return 0 }
        if let idx = card.illustrations.firstIndex(where: { $0.rarity.caseInsensitiveCompare(card.rarity) == .orderedSame }) {
            return idx
        }
        return 0
    }
}

enum DeckCodeError: LocalizedError {
    case noOshi
    case parseError(String)
    case publishFailed(String)

    var errorDescription: String? {
        switch self {
        case .noOshi: return "덱에 오시 카드가 없습니다."
        case .parseError(let s): return "코드 파싱 실패: \(s)"
        case .publishFailed(let s): return "부시나비 업로드 실패: \(s)"
        }
    }
}
