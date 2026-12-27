import AVFoundation
import PhotosUI
import SwiftUI
import UIKit
import Vision

// MARK: - 홀로라이브 OCG 카드 다중 신호 OCR 인덱스 & 매처 (일본어/영어 전용)

struct OcrCardCatalogRow {
    let printId: Int64
    let cardNumber: String
    let nameJa: String
    let nameKo: String
    let cardType: String
    let jaText: String
}

struct OcrScoredCandidate: Identifiable {
    let row: PrintRow
    let score: Int
    let isAutoLockable: Bool

    init(row: PrintRow, score: Int, isAutoLockable: Bool = true) {
        self.row = row
        self.score = score
        self.isAutoLockable = isAutoLockable
    }

    var id: Int64 { row.printId }
}

struct OcrMatchResult {
    let autoMatched: PrintRow?
    let candidates: [OcrScoredCandidate]
}

final class CardOcrIndex: @unchecked Sendable {
    struct PhraseWeight {
        let phrase: String
        let docFreq: Int
    }

    struct IndexedEntry {
        let row: PrintRow
        let normNameJa: String
        let nameJaFreq: Int
        let hp: String
        let life: String
        let stage: String
        let skillNames: [PhraseWeight]
        let effectPhrases: [PhraseWeight]
        let tags: Set<String>
        let isTagCollidingSupport: Bool
        let uniqueKanaSuffix: String
    }

    private let entries: [IndexedEntry]
    private let byCardNumber: [String: PrintRow]

    init(entries: [IndexedEntry], byCardNumber: [String: PrintRow]) {
        self.entries = entries
        self.byCardNumber = byCardNumber
    }

    func match(rawText: String, isPhotoPick: Bool = false) -> OcrMatchResult {
        let trimmed = rawText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else {
            return OcrMatchResult(autoMatched: nil, candidates: [])
        }

        // 1단계: 카드번호 후보(앞의 작은 'h' 누락 포함) 즉시 매칭
        for candidate in CardOcrMatcher.extractCardNumberCandidates(from: trimmed) {
            if let hit = byCardNumber[candidate.uppercased()] {
                return OcrMatchResult(
                    autoMatched: hit,
                    candidates: [OcrScoredCandidate(row: hit, score: 1000, isAutoLockable: true)]
                )
            }
        }

        // 2단계: 영역 구분 없이 전체 화면에서 인식 (상단 일러스트 이벤트/서포트 카드 포함 모든 레이아웃 대응)
        var obsTags = Set<String>()
        for rawLine in trimmed.components(separatedBy: .newlines) {
            for tag in CardOcrMatcher.extractHashtagKeys(from: rawLine) {
                obsTags.insert(tag)
            }
        }

        let cleaned = CardOcrMatcher.cleanNonTagZoneText(trimmed)
        let ocrBlob = CardOcrMatcher.normalizeOcrKey(cleaned.text)
        guard ocrBlob.count >= 2 else {
            return OcrMatchResult(autoMatched: nil, candidates: [])
        }
        // 효과 본문의 〈타 카드명〉 언급이 카드명 부분일치로 오인식되지 않도록 꺾쇠 참조만 제거한 이름 전용 blob 생성
        let nameBlob = CardOcrMatcher.normalizeOcrKey(CardOcrMatcher.stripQuotedCardRefs(cleaned.text))
        let ocrLines = cleaned.normLines

        let obsHp = CardOcrMatcher.extractHpValue(from: cleaned.text)
        let obsLife = CardOcrMatcher.extractLifeValue(from: cleaned.text)
        let obsStage = CardOcrMatcher.detectObservedStage(rawText: cleaned.text, obsLife: obsLife, obsHp: obsHp)
        let obsFamily = CardOcrMatcher.stageFamily(obsStage)

        var nameMatchCache: [String: Int] = [:]
        func evaluateNameMatch(_ entry: IndexedEntry, phraseHits: Int) -> Int {
            let nja = entry.normNameJa
            guard !nja.isEmpty else { return 0 }

            if entry.isTagCollidingSupport {
                return ocrLines.contains(nja) ? 5 : 0
            }

            let cached: Int
            if let existing = nameMatchCache[nja] {
                cached = existing
            } else {
                let computed: Int
                if ocrLines.contains(nja) {
                    computed = 5
                } else if nja.count >= 4 && nameBlob.contains(nja) {
                    computed = 4
                } else {
                    var kind = 0
                    if nja.count >= 4 {
                        let maxDist = nja.count >= 7 ? 2 : 1
                        var bestDist = maxDist + 1
                        for line in ocrLines {
                            if abs(line.count - nja.count) <= maxDist {
                                let dist = CardOcrMatcher.levenshteinBounded(line, nja, maxDist: maxDist)
                                if dist < bestDist {
                                    bestDist = dist
                                }
                            }
                        }
                        if bestDist <= maxDist {
                            kind = bestDist == 1 ? 3 : 2
                        }
                    }
                    if kind == 0 && !entry.uniqueKanaSuffix.isEmpty {
                        let suf = entry.uniqueKanaSuffix
                        if ocrLines.contains(suf) || nameBlob.contains(suf) {
                            kind = 1
                        }
                    }
                    computed = kind
                }
                nameMatchCache[nja] = computed
                cached = computed
            }

            if cached == 0 && nja.count >= 2 && phraseHits > 0 && nameBlob.contains(nja) {
                return 4
            }
            return cached
        }

        var scored: [OcrScoredCandidate] = []
        for entry in entries {
            var score = 0
            var skillHits = 0
            var effectHits = 0
            var effectScore = 0

            for sk in entry.skillNames {
                let matchedSkill = ocrLines.contains(sk.phrase)
                    || (sk.phrase.count >= 3 && ocrBlob.contains(sk.phrase))
                if matchedSkill {
                    skillHits += 1
                    let lenBonus = min(14, max(0, sk.phrase.count - 4) * 2)
                    if sk.docFreq == 1 {
                        score += 64 + lenBonus
                    } else if sk.docFreq <= 3 {
                        score += 48 + lenBonus
                    } else if sk.docFreq <= 8 {
                        score += 30
                    } else {
                        score += 16
                    }
                }
            }

            let isSupportCard = entry.stage == "support"
            for ef in entry.effectPhrases {
                if ocrBlob.contains(ef.phrase) {
                    effectHits += 1
                    if isSupportCard {
                        if ef.docFreq == 1 {
                            effectScore += 46
                        } else if ef.docFreq <= 3 {
                            effectScore += 34
                        } else if ef.docFreq <= 8 {
                            effectScore += 22
                        } else {
                            effectScore += 12
                        }
                    } else {
                        if ef.docFreq == 1 {
                            effectScore += 28
                        } else if ef.docFreq <= 3 {
                            effectScore += 18
                        } else if ef.docFreq <= 8 {
                            effectScore += 12
                        } else {
                            effectScore += 6
                        }
                    }
                }
            }
            score += min(isSupportCard ? 76 : 52, effectScore)

            let nameMatchKind = evaluateNameMatch(entry, phraseHits: skillHits + effectHits)
            let hasName = nameMatchKind > 0
            if hasName {
                let base: Int
                if entry.nameJaFreq == 1 {
                    base = 92
                } else if entry.nameJaFreq <= 3 {
                    base = 62
                } else {
                    base = 44
                }
                switch nameMatchKind {
                case 5:
                    score += base + 20
                case 4, 3:
                    score += base
                case 2:
                    score += max(20, base - 8)
                default:
                    score += max(20, base - 10)
                }
            }

            if !hasName && skillHits == 0 && effectHits == 0 {
                continue
            }

            if (hasName || skillHits > 0) && !obsTags.isEmpty && !entry.tags.isEmpty {
                var tagHits = 0
                for t in obsTags where entry.tags.contains(t) {
                    tagHits += 1
                }
                if tagHits > 0 {
                    score += min(16, tagHits * 8)
                }
            }

            var hpContradicted = false
            if !obsHp.isEmpty {
                if entry.hp == obsHp {
                    score += 20
                } else if !entry.hp.isEmpty {
                    score -= 14
                    hpContradicted = true
                } else {
                    score -= 45
                    hpContradicted = true
                }
            }

            var lifeContradicted = false
            if !obsLife.isEmpty {
                if entry.life == obsLife {
                    score += 18
                } else if !entry.life.isEmpty {
                    score -= 12
                    lifeContradicted = true
                } else {
                    score -= 45
                    lifeContradicted = true
                }
            }

            var stageFamilyContradicted = false
            if !obsStage.isEmpty {
                if entry.stage == obsStage {
                    score += 14
                } else if !entry.stage.isEmpty {
                    let entryFamily = CardOcrMatcher.stageFamily(entry.stage)
                    if !obsFamily.isEmpty && !entryFamily.isEmpty && obsFamily != entryFamily {
                        score -= 40
                        stageFamilyContradicted = true
                    } else {
                        score -= 12
                    }
                }
            }

            let hasSupportEvidence = obsStage == "support" || effectHits > 0 || skillHits > 0
            if entry.isTagCollidingSupport && !hasSupportEvidence {
                score -= 45
            }

            // 이름·스킬명 없이 단일 효과 문구 1개만 우연히 걸린 경우에는 멋대로 자동 이동하지 않도록 방어
            let isAutoLockable: Bool
            if hpContradicted || lifeContradicted || stageFamilyContradicted {
                isAutoLockable = false
            } else if entry.isTagCollidingSupport && !hasSupportEvidence {
                isAutoLockable = false
            } else if hasName || skillHits > 0 {
                isAutoLockable = true
            } else if isSupportCard && effectHits >= 2 {
                isAutoLockable = true
            } else if effectHits >= 3 {
                isAutoLockable = true
            } else {
                isAutoLockable = false
            }

            if score >= 52 {
                scored.append(OcrScoredCandidate(row: entry.row, score: score, isAutoLockable: isAutoLockable))
            }
        }

        scored.sort { lhs, rhs in
            if lhs.score != rhs.score {
                return lhs.score > rhs.score
            }
            return lhs.row.cardNumber < rhs.row.cardNumber
        }

        let topCandidates = Array(scored.prefix(3))
        var autoMatched: PrintRow?
        if let top = topCandidates.first, top.isAutoLockable {
            let secondScore = topCandidates.count > 1 ? topCandidates[1].score : 0
            let margin = top.score - secondScore
            if isPhotoPick {
                if (top.score >= 80 && margin >= 16) || (topCandidates.count == 1 && top.score >= 56) {
                    autoMatched = top.row
                }
            } else {
                if top.score >= 105 && margin >= 28 {
                    autoMatched = top.row
                }
            }
        }

        return OcrMatchResult(autoMatched: autoMatched, candidates: topCandidates)
    }
}

enum CardOcrMatcher {
    private static let looseCardNumberRegex = try! NSRegularExpression(
        pattern: #"(?<![A-Za-z0-9])(?:[hHnbkIl1]\s*)?([Bb8][Pp]|[Ss5][Dd]|[Ee][Bb8]|[Bb8][Dd]|[Yy][Ss5]|[Pp][Rr]|[Pp][Cc]|[Yy])\s*([0-9OoQqDdIl|!ZzSsGgBb]{0,2})\s*[-–—−~_=·.\s]\s*([0-9OoQqDdIl|!ZzSsGgBb]{3,4})(?![A-Za-z0-9])"#,
        options: []
    )
    private static let compactCardNumberRegex = try! NSRegularExpression(
        pattern: #"(?<![A-Za-z0-9])[hH]?([Bb][Pp]|[Ss][Dd]|[Ee][Bb]|[Bb][Dd]|[Yy][Ss]|[Pp][Rr]|[Pp][Cc]|[Yy])([0-9OoIl]{2})([0-9OoIl]{3})(?![A-Za-z0-9])"#,
        options: []
    )
    private static let pureStatRegex = try! NSRegularExpression(
        pattern: #"^[\d\s/+:.\-()]+$"#,
        options: []
    )
    private static let ocrKeyStripRegex = try! NSRegularExpression(
        pattern: #"[\s\u3000【】\[\]「」『』()（）<>＜＞|｜/／・:：;；,，.。!！?？~～〜\-−–—_■#＃+＋*＊'’"“”]+"#,
        options: []
    )
    private static let leadingBracketTagRegex = try! NSRegularExpression(
        pattern: #"^\[[^\]]+\]\s*"#,
        options: []
    )
    private static let artsDamageSuffixRegex = try! NSRegularExpression(
        pattern: #"[\s\u3000]+[0-9０-９+＋\-－×xX？?]+$"#,
        options: []
    )
    private static let hpRegex = try! NSRegularExpression(
        pattern: #"(?<!残り)(?:HP|ＨＰ)\s*[:：]?\s*([0-9０-９]{2,3})(?!\s*回復)"#,
        options: [.caseInsensitive]
    )
    private static let lifeRegex = try! NSRegularExpression(
        pattern: #"(?:LIFE|ＬＩＦＥ)\s*[:：]?\s*([0-9０-９]{1,2})"#,
        options: [.caseInsensitive]
    )
    private static let quotedCardRefRegex = try! NSRegularExpression(
        pattern: #"[〈《][^〉》]+[〉》]"#,
        options: []
    )
    private static let word2ndRegex = try! NSRegularExpression(
        pattern: #"\b2nd\b"#,
        options: [.caseInsensitive]
    )
    private static let word1stRegex = try! NSRegularExpression(
        pattern: #"\b1st\b"#,
        options: [.caseInsensitive]
    )
    private static let hashtagTokenRegex = try! NSRegularExpression(
        pattern: #"[#＃][^\s#＃\u3000]+"#,
        options: []
    )
    private static let kanaSuffixRegex = try! NSRegularExpression(
        pattern: #"[\u3041-\u3096\u30A1-\u30FAー]{3,}$"#,
        options: []
    )

    private static let noiseLines: Set<String> = [
        "hp", "life", "debut", "1st", "2nd", "buzz", "spot", "limited",
        "hololive", "official", "card", "game", "cover", "corp",
        "推しホロメン", "ホロメン", "サポート", "エール", "アイテム", "スタッフ", "イベント", "ツール", "マスコット", "ファン",
    ]
    private static let skillSectionHeaders: Set<String> = [
        "推しスキル",
        "SP推しスキル",
        "推しステージスキル",
        "コラボエフェクト",
        "ブルームエフェクト",
        "ギフト",
        "アーツ",
    ]
    private static let skipPhraseLinePrefixes: [String] = [
        "カードタイプ",
        "レアリティ",
        "色 ",
        "HP ",
        "LIFE ",
        "ホロパワー",
        "[ホロパワー",
        "スタートデッキ",
        "ライブスタートデッキ",
        "ブースターパック",
        "エクストラブースター",
        "LIMITED：",
        "LIMITED:",
    ]
    private static let boilerplatePhraseKeys: Set<String> = [
        "カードタイプ",
        "カードタイプ推しホロメン",
        "カードタイプホロメン",
        "カードタイプサポート",
        "カードタイプエール",
        "推しホロメン",
        "ホロメン",
        "サポート",
        "エール",
        "サポートアイテム",
        "サポートスタッフ",
        "サポートイベント",
        "サポートツール",
        "サポートマスコット",
        "サポートファン",
        "サポートアイテムlimited",
        "サポートイベントlimited",
        "サポートスタッフlimited",
        "limited",
        "limitedターンに1枚しか使えない",
        "レアリティ",
        "色",
        "タグ",
        "hp",
        "life",
        "bloomレベル",
        "debut",
        "1st",
        "2nd",
        "buzz",
        "spot",
        "バトンタッチ",
        "キーワード",
        "推しスキル",
        "sp推しスキル",
        "推しステージスキル",
        "コラボエフェクト",
        "ブルームエフェクト",
        "ギフト",
        "アーツ",
        "エクストラ",
        "能力テキスト",
        "ターンに1回",
        "ゲームに1回",
        "このホロメンはデッキに何枚でも入れられる",
    ]

    static func normalizeOcrKey(_ text: String) -> String {
        guard !text.isEmpty else { return "" }
        var halfwidth = String()
        halfwidth.reserveCapacity(text.count)
        for scalar in text.unicodeScalars {
            if scalar.value >= 0xFF01 && scalar.value <= 0xFF5E,
               let mapped = UnicodeScalar(scalar.value - 0xFEE0) {
                halfwidth.unicodeScalars.append(mapped)
            } else {
                halfwidth.unicodeScalars.append(scalar)
            }
        }
        let lowered = halfwidth.lowercased()
        let range = NSRange(location: 0, length: (lowered as NSString).length)
        return ocrKeyStripRegex.stringByReplacingMatches(in: lowered, options: [], range: range, withTemplate: "")
    }

    static func extractHpValue(from text: String) -> String {
        let ns = text as NSString
        let range = NSRange(location: 0, length: ns.length)
        guard let match = hpRegex.firstMatch(in: text, options: [], range: range),
              match.numberOfRanges >= 2 else { return "" }
        return normalizeOcrKey(ns.substring(with: match.range(at: 1)))
    }

    static func extractLifeValue(from text: String) -> String {
        let ns = text as NSString
        let range = NSRange(location: 0, length: ns.length)
        guard let match = lifeRegex.firstMatch(in: text, options: [], range: range),
              match.numberOfRanges >= 2 else { return "" }
        return normalizeOcrKey(ns.substring(with: match.range(at: 1)))
    }

    static func detectObservedStage(rawText: String, obsLife: String, obsHp: String = "") -> String {
        let low = rawText.lowercased()
        let hasHolomenBloom = low.contains("buzz") || low.contains("2nd") || low.contains("1st") || low.contains("debut")
        let cleanedOshiCheck = rawText
            .replacingOccurrences(of: "自分の推し", with: "")
            .replacingOccurrences(of: "相手の推し", with: "")
        if !obsLife.isEmpty {
            return "oshi"
        }
        if cleanedOshiCheck.contains("推し") && !hasHolomenBloom && obsHp.isEmpty {
            return "oshi"
        }
        if rawText.contains("サポート") || (low.contains("limited") && !hasHolomenBloom && obsHp.isEmpty) {
            return "support"
        }
        if rawText.contains("エール") && !rawText.contains("ホロメン") && !hasHolomenBloom && obsHp.isEmpty {
            return "yell"
        }
        if low.contains("buzz") { return "buzz" }
        if low.contains("2nd") { return "2nd" }
        if low.contains("1st") { return "1st" }
        if low.contains("debut") { return "debut" }
        return ""
    }

    static func stripQuotedCardRefs(_ text: String) -> String {
        let ns = text as NSString
        let range = NSRange(location: 0, length: ns.length)
        return quotedCardRefRegex.stringByReplacingMatches(in: text, options: [], range: range, withTemplate: " ")
    }

    private static func detectCardStage(cardNumber: String, cardType: String, jaText: String) -> String {
        if cardType.contains("推し") || cardType.contains("오시") || jaText.contains("カードタイプ 推し") {
            return "oshi"
        }
        let cn = cardNumber.trimmingCharacters(in: .whitespacesAndNewlines)
        if (cn.count >= 3 && cn.prefix(2).uppercased() == "HY" && cn[cn.index(cn.startIndex, offsetBy: 2)].isNumber)
            || cardType.contains("エール") || cardType.contains("옐") || cardType.contains("엘") {
            return "yell"
        }
        if cardType.contains("サポート") || cardType.contains("서포트") || jaText.contains("カードタイプ サポート") {
            return "support"
        }
        if jaText.contains("Buzz") { return "buzz" }
        let jaRange = NSRange(location: 0, length: (jaText as NSString).length)
        if word2ndRegex.firstMatch(in: jaText, options: [], range: jaRange) != nil { return "2nd" }
        if word1stRegex.firstMatch(in: jaText, options: [], range: jaRange) != nil { return "1st" }
        if jaText.contains("Debut") { return "debut" }
        return ""
    }

    static func cleanNonTagZoneText(_ zoneText: String) -> (text: String, normLines: Set<String>) {
        let trimmedZone = zoneText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmedZone.isEmpty else { return ("", []) }
        var cleanLines: [String] = []
        var normLines = Set<String>()
        for rawLine in trimmedZone.components(separatedBy: .newlines) {
            let trimmed = rawLine.trimmingCharacters(in: .whitespacesAndNewlines)
            if trimmed.isEmpty { continue }
            let foundTags = extractHashtagKeys(from: trimmed)
            if trimmed.hasPrefix("#") || trimmed.hasPrefix("＃") || foundTags.count >= 2 {
                continue
            }
            let stripped = stripHashtagTokens(from: trimmed)
            let normStripped = normalizeOcrKey(stripped)
            if !foundTags.isEmpty && normStripped.count < 4 {
                continue
            }
            if !stripped.isEmpty {
                cleanLines.append(stripped)
                if normStripped.count >= 2 {
                    normLines.insert(normStripped)
                }
                let sRange = NSRange(location: 0, length: (stripped as NSString).length)
                let withoutDamage = artsDamageSuffixRegex
                    .stringByReplacingMatches(in: stripped, options: [], range: sRange, withTemplate: "")
                    .trimmingCharacters(in: .whitespacesAndNewlines)
                if withoutDamage != stripped {
                    let normTitle = normalizeOcrKey(withoutDamage)
                    if normTitle.count >= 2 {
                        normLines.insert(normTitle)
                    }
                }
            }
        }
        return (cleanLines.joined(separator: "\n"), normLines)
    }

    private static func extractSkillsAndEffects(
        normNameJa: String,
        jaText: String
    ) -> (skills: [String], effects: [String]) {
        guard !jaText.isEmpty else { return ([], []) }
        var seenSkills = Set<String>()
        var seenEffects = Set<String>()
        var skills: [String] = []
        var effects: [String] = []
        var expectSkillTitle = false
        let clauseSeparators = CharacterSet(charactersIn: "。、■")

        for rawLine in jaText.components(separatedBy: .newlines) {
            let line = rawLine.trimmingCharacters(in: .whitespacesAndNewlines)
            if line.isEmpty || line.hasPrefix("#") || line.hasPrefix("＃") { continue }
            if skillSectionHeaders.contains(line) {
                expectSkillTitle = true
                continue
            }
            if line.hasPrefix("[ホロパワー") || line.hasPrefix("ホロパワー") {
                continue
            }
            if skipPhraseLinePrefixes.contains(where: { line.hasPrefix($0) }) {
                expectSkillTitle = false
                continue
            }

            if expectSkillTitle {
                expectSkillTitle = false
                let lRange = NSRange(location: 0, length: (line as NSString).length)
                let noDamage = artsDamageSuffixRegex
                    .stringByReplacingMatches(in: line, options: [], range: lRange, withTemplate: "")
                    .trimmingCharacters(in: .whitespacesAndNewlines)
                let dRange = NSRange(location: 0, length: (noDamage as NSString).length)
                let cleanedTitle = leadingBracketTagRegex
                    .stringByReplacingMatches(in: noDamage, options: [], range: dRange, withTemplate: "")
                    .trimmingCharacters(in: .whitespacesAndNewlines)
                let key = normalizeOcrKey(cleanedTitle)
                if !key.isEmpty && !boilerplatePhraseKeys.contains(key) && key != normNameJa
                    && !key.allSatisfy(\.isNumber) && key.count >= 2 && key.count <= 28 {
                    if seenSkills.insert(key).inserted {
                        skills.append(key)
                    }
                }
                continue
            }

            let lineRange = NSRange(location: 0, length: (line as NSString).length)
            let lineNoTag = leadingBracketTagRegex
                .stringByReplacingMatches(in: line, options: [], range: lineRange, withTemplate: "")
                .trimmingCharacters(in: .whitespacesAndNewlines)
            if lineNoTag.isEmpty { continue }

            var rawCandidates: [String] = [lineNoTag]
            if lineNoTag.contains("。") || lineNoTag.contains("、") || lineNoTag.contains("■") {
                for clause in lineNoTag.components(separatedBy: clauseSeparators) {
                    let stripped = clause.trimmingCharacters(in: .whitespacesAndNewlines)
                    if !stripped.isEmpty {
                        rawCandidates.append(stripped)
                    }
                }
            }

            for cand in rawCandidates {
                let key = normalizeOcrKey(cand)
                if key.isEmpty || boilerplatePhraseKeys.contains(key) { continue }
                if key == normNameJa { continue }
                if key.hasPrefix("ホロパワー")
                    || key.hasPrefix("レアリティ") || key.hasPrefix("カードタイプ")
                    || key.hasPrefix("スタートデッキ") {
                    continue
                }
                if key.allSatisfy(\.isNumber) { continue }

                let clipped = key.count > 24 ? String(key.prefix(18)) : key
                if clipped.count >= 4 && !seenSkills.contains(clipped) && seenEffects.insert(clipped).inserted {
                    effects.append(clipped)
                }
            }
        }
        return (skills, effects)
    }

    static func extractHashtagKeys(from text: String) -> [String] {
        let ns = text as NSString
        let range = NSRange(location: 0, length: ns.length)
        var out: [String] = []
        for match in hashtagTokenRegex.matches(in: text, options: [], range: range) {
            let key = normalizeOcrKey(ns.substring(with: match.range))
            if key.count >= 2 {
                out.append(key)
            }
        }
        return out
    }

    static func stripHashtagTokens(from text: String) -> String {
        let ns = text as NSString
        let range = NSRange(location: 0, length: ns.length)
        return hashtagTokenRegex
            .stringByReplacingMatches(in: text, options: [], range: range, withTemplate: " ")
            .trimmingCharacters(in: .whitespacesAndNewlines)
    }

    static func stageFamily(_ stage: String) -> String {
        switch stage {
        case "debut", "1st", "2nd", "buzz":
            return "holomen"
        default:
            return stage
        }
    }

    static func levenshteinBounded(_ a: String, _ b: String, maxDist: Int) -> Int {
        let aChars = Array(a)
        let bChars = Array(b)
        let m = aChars.count
        let n = bChars.count
        if abs(m - n) > maxDist { return maxDist + 1 }
        if aChars == bChars { return 0 }
        var prev = Array(0...n)
        var curr = Array(repeating: 0, count: n + 1)
        for i in 1...m {
            curr[0] = i
            var rowMin = i
            let ca = aChars[i - 1]
            for j in 1...n {
                let cost = ca == bChars[j - 1] ? 0 : 1
                let v = min(prev[j] + 1, curr[j - 1] + 1, prev[j - 1] + cost)
                curr[j] = v
                if v < rowMin { rowMin = v }
            }
            if rowMin > maxDist { return maxDist + 1 }
            swap(&prev, &curr)
        }
        return prev[n]
    }

    private static func extractCardTags(from jaText: String) -> Set<String> {
        guard !jaText.isEmpty else { return [] }
        var tags = Set<String>()
        for rawLine in jaText.components(separatedBy: .newlines) {
            let trimmed = rawLine.trimmingCharacters(in: .whitespacesAndNewlines)
            if trimmed.hasPrefix("#") || trimmed.hasPrefix("＃") {
                for key in extractHashtagKeys(from: trimmed) {
                    tags.insert(key)
                }
            }
        }
        return tags
    }

    private static func extractKanaSuffix(from normNameJa: String) -> String {
        let ns = normNameJa as NSString
        let range = NSRange(location: 0, length: ns.length)
        guard let match = kanaSuffixRegex.firstMatch(in: normNameJa, options: [], range: range) else {
            return ""
        }
        let suf = ns.substring(with: match.range)
        return suf.count < normNameJa.count ? suf : ""
    }

    static func buildIndex(rows: [OcrCardCatalogRow]) -> CardOcrIndex {
        struct Prepared {
            let row: PrintRow
            let normNameJa: String
            let hp: String
            let life: String
            let stage: String
            let skills: [String]
            let effects: [String]
            let tags: Set<String>
        }

        var nameJaFreq: [String: Int] = [:]
        var skillFreq: [String: Int] = [:]
        var effectFreq: [String: Int] = [:]
        var tagDocFreq: [String: Int] = [:]
        var byCardNumber: [String: PrintRow] = [:]
        var distinctNames = Set<String>()
        var candidateSuffixes: [String: String] = [:]
        var prepared: [Prepared] = []
        prepared.reserveCapacity(rows.count)

        for item in rows {
            let cardNo = item.cardNumber.trimmingCharacters(in: .whitespacesAndNewlines)
            let printRow = PrintRow(
                printId: item.printId,
                cardNumber: cardNo,
                nameJa: item.nameJa.trimmingCharacters(in: .whitespacesAndNewlines),
                nameKo: item.nameKo.trimmingCharacters(in: .whitespacesAndNewlines)
            )
            if !cardNo.isEmpty, byCardNumber[cardNo.uppercased()] == nil {
                byCardNumber[cardNo.uppercased()] = printRow
            }

            let nja = normalizeOcrKey(item.nameJa)
            if !nja.isEmpty {
                nameJaFreq[nja, default: 0] += 1
                distinctNames.insert(nja)
            }

            let extracted = extractSkillsAndEffects(normNameJa: nja, jaText: item.jaText)
            for s in extracted.skills {
                skillFreq[s, default: 0] += 1
            }
            for e in extracted.effects {
                effectFreq[e, default: 0] += 1
            }

            let tags = extractCardTags(from: item.jaText)
            for t in tags {
                tagDocFreq[t, default: 0] += 1
            }

            let hp = extractHpValue(from: item.jaText)
            let life = extractLifeValue(from: item.jaText)
            let stage = detectCardStage(cardNumber: cardNo, cardType: item.cardType, jaText: item.jaText)

            if !nja.isEmpty && stage != "support" && stage != "yell" && candidateSuffixes[nja] == nil {
                let suf = extractKanaSuffix(from: nja)
                if !suf.isEmpty {
                    candidateSuffixes[nja] = suf
                }
            }

            prepared.append(
                Prepared(
                    row: printRow,
                    normNameJa: nja,
                    hp: hp,
                    life: life,
                    stage: stage,
                    skills: extracted.skills,
                    effects: extracted.effects,
                    tags: tags
                )
            )
        }

        // 태그로 3장 이상 쓰이는 키와 이름 충돌하는 서포트 카드 자동 식별
        var knownTagKeys = Set<String>()
        for (tagKey, freq) in tagDocFreq where freq >= 3 {
            knownTagKeys.insert(tagKey)
        }

        // 다른 카드 이름의 부분문자열과 겹치지 않는 고유 가나 접미사만 허용 (예: 儒烏風亭らでん -> らでん)
        var uniqueSuffixByName: [String: String] = [:]
        for (ownerName, suf) in candidateSuffixes {
            let hasConflict = distinctNames.contains { other in
                other != ownerName && other.contains(suf)
            }
            if !hasConflict {
                uniqueSuffixByName[ownerName] = suf
            }
        }

        var entries: [CardOcrIndex.IndexedEntry] = []
        entries.reserveCapacity(prepared.count)
        for p in prepared {
            let keptSkills = p.skills.compactMap { skill -> CardOcrIndex.PhraseWeight? in
                let freq = skillFreq[skill] ?? 999
                return freq <= 18 ? CardOcrIndex.PhraseWeight(phrase: skill, docFreq: freq) : nil
            }
            let keptEffects = p.effects.compactMap { ef -> CardOcrIndex.PhraseWeight? in
                let freq = effectFreq[ef] ?? 999
                return freq <= 18 ? CardOcrIndex.PhraseWeight(phrase: ef, docFreq: freq) : nil
            }
            let isTagSupport = p.stage == "support" && knownTagKeys.contains(p.normNameJa)
            let uniqSuf = (p.stage != "support" && p.stage != "yell") ? (uniqueSuffixByName[p.normNameJa] ?? "") : ""
            entries.append(
                CardOcrIndex.IndexedEntry(
                    row: p.row,
                    normNameJa: p.normNameJa,
                    nameJaFreq: !p.normNameJa.isEmpty ? (nameJaFreq[p.normNameJa] ?? 999) : 999,
                    hp: p.hp,
                    life: p.life,
                    stage: p.stage,
                    skillNames: keptSkills,
                    effectPhrases: keptEffects,
                    tags: p.tags,
                    isTagCollidingSupport: isTagSupport,
                    uniqueKanaSuffix: uniqSuf
                )
            )
        }

        return CardOcrIndex(entries: entries, byCardNumber: byCardNumber)
    }

    private static func normalizePrefix(_ raw: String) -> String {
        raw.uppercased()
            .replacingOccurrences(of: "8", with: "B")
            .replacingOccurrences(of: "5", with: "S")
    }

    private static func normalizeDigits(_ raw: String) -> String {
        var out = ""
        out.reserveCapacity(raw.count)
        for ch in raw {
            switch ch {
            case "O", "o", "Q", "D": out.append("0")
            case "I", "l", "|", "!": out.append("1")
            case "Z", "z": out.append("2")
            case "S", "s": out.append("5")
            case "G": out.append("6")
            case "B": out.append("8")
            default: out.append(ch)
            }
        }
        return out
    }

    static func extractCardNumberCandidates(from rawText: String) -> [String] {
        let trimmed = rawText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return [] }
        let nsText = trimmed as NSString
        let fullRange = NSRange(location: 0, length: nsText.length)

        var seen = Set<String>()
        var result: [String] = []
        let twoDigitPrefixes: Set<String> = ["BP", "SD", "EB", "BD", "YS", "Y"]

        for match in looseCardNumberRegex.matches(in: trimmed, options: [], range: fullRange) {
            guard match.numberOfRanges >= 4 else { continue }
            let prefix = normalizePrefix(nsText.substring(with: match.range(at: 1)))
            let setDigits = normalizeDigits(nsText.substring(with: match.range(at: 2)))
            let numDigits = normalizeDigits(nsText.substring(with: match.range(at: 3)))
            guard numDigits.allSatisfy(\.isNumber) else { continue }
            guard setDigits.isEmpty || setDigits.allSatisfy(\.isNumber) else { continue }

            if twoDigitPrefixes.contains(prefix) && setDigits.count != 2 { continue }
            if !twoDigitPrefixes.contains(prefix) && !setDigits.isEmpty && setDigits.count != 2 { continue }

            let candidate = "h\(prefix)\(setDigits)-\(numDigits)"
            if seen.insert(candidate).inserted {
                result.append(candidate)
            }
        }

        for match in compactCardNumberRegex.matches(in: trimmed, options: [], range: fullRange) {
            guard match.numberOfRanges >= 4 else { continue }
            let prefix = normalizePrefix(nsText.substring(with: match.range(at: 1)))
            let setDigits = normalizeDigits(nsText.substring(with: match.range(at: 2)))
            let numDigits = normalizeDigits(nsText.substring(with: match.range(at: 3)))
            guard setDigits.allSatisfy(\.isNumber), numDigits.allSatisfy(\.isNumber) else { continue }
            let candidate = "h\(prefix)\(setDigits)-\(numDigits)"
            if seen.insert(candidate).inserted {
                result.append(candidate)
            }
        }

        return result
    }

    static func extractNameCandidates(from rawText: String) -> [String] {
        var seen = Set<String>()
        var out: [String] = []
        let stripSet = CharacterSet(charactersIn: "【】[]「」『』<>|")
        for line in rawText.components(separatedBy: .newlines) {
            let trimmedRaw = line.trimmingCharacters(in: .whitespacesAndNewlines)
            if trimmedRaw.isEmpty || trimmedRaw.contains("#") || trimmedRaw.contains("＃") {
                continue
            }
            let stripped = trimmedRaw.components(separatedBy: stripSet).joined(separator: " ")
            let cleaned = stripped
                .components(separatedBy: .whitespacesAndNewlines)
                .filter { !$0.isEmpty }
                .joined(separator: " ")
            guard cleaned.count >= 2, cleaned.count <= 36 else { continue }
            let range = NSRange(location: 0, length: (cleaned as NSString).length)
            if pureStatRegex.firstMatch(in: cleaned, options: [], range: range) != nil { continue }
            let lower = cleaned.lowercased()
            if noiseLines.contains(lower) { continue }
            if lower.hasPrefix("©") || lower.contains("cover corp") { continue }
            if lower.hasPrefix("hp ") || lower.hasPrefix("life ") { continue }
            if seen.insert(cleaned).inserted {
                out.append(cleaned)
                if out.count >= 12 { break }
            }
        }
        return out
    }

    static func resolveCard(
        rawText: String,
        allowNameFallback: Bool,
        exactLookup: (String) -> [PrintRow],
        suggestLookup: (String) -> [PrintRow]
    ) -> PrintRow? {
        for candidate in extractCardNumberCandidates(from: rawText) {
            let rows = exactLookup(candidate)
            if let exact = rows.first(where: { $0.cardNumber.caseInsensitiveCompare(candidate) == .orderedSame }) ?? rows.first {
                return exact
            }
        }
        guard allowNameFallback else { return nil }

        let nameLines = extractNameCandidates(from: rawText)
        for line in nameLines {
            let exactRows = exactLookup(line)
            if let first = exactRows.first {
                return first
            }
        }
        for line in nameLines where line.count >= 3 {
            let suggested = suggestLookup(line)
            if let hit = suggested.first(where: { $0.nameJa.localizedCaseInsensitiveContains(line) }) {
                return hit
            }
        }
        return nil
    }
}

// MARK: - Vision OCR 유틸리티 (일본어·영어 전용 · 제로카피 고속 인식)

private enum VisionTextRecognizer {
    static func rotated180(_ orientation: CGImagePropertyOrientation) -> CGImagePropertyOrientation {
        switch orientation {
        case .up: return .down
        case .down: return .up
        case .left: return .right
        case .right: return .left
        case .upMirrored: return .downMirrored
        case .downMirrored: return .upMirrored
        case .leftMirrored: return .rightMirrored
        case .rightMirrored: return .leftMirrored
        @unknown default: return .down
        }
    }

    static func recognizeText(
        cgImage: CGImage,
        useLanguageCorrection: Bool,
        orientation: CGImagePropertyOrientation = .up
    ) -> String {
        let request = VNRecognizeTextRequest()
        request.recognitionLevel = .accurate
        request.usesLanguageCorrection = useLanguageCorrection
        request.recognitionLanguages = ["ja-JP", "en-US"]
        let handler = VNImageRequestHandler(cgImage: cgImage, orientation: orientation, options: [:])
        do {
            try handler.perform([request])
        } catch {
            return ""
        }
        let observations = request.results ?? []
        return observations
            .compactMap { $0.topCandidates(1).first?.string }
            .joined(separator: "\n")
    }

    static func recognizeText(pixelBuffer: CVPixelBuffer, upsideDown: Bool) -> String {
        let request = VNRecognizeTextRequest()
        // Apple Vision의 .fast 모드는 라틴 문자만 지원하므로 일본어(ja-JP)·영어(en-US) 실시간 인식에 .accurate 사용
        request.recognitionLevel = .accurate
        request.usesLanguageCorrection = false
        request.recognitionLanguages = ["ja-JP", "en-US"]
        let orientation: CGImagePropertyOrientation = upsideDown ? .left : .right
        let handler = VNImageRequestHandler(cvPixelBuffer: pixelBuffer, orientation: orientation, options: [:])
        do {
            try handler.perform([request])
        } catch {
            return ""
        }
        let observations = request.results ?? []
        return observations
            .compactMap { $0.topCandidates(1).first?.string }
            .joined(separator: "\n")
    }
}

// MARK: - 실시간 카메라 컨트롤러 (초점/노출 조정 지원)

private final class CardCameraController: NSObject, ObservableObject, AVCaptureVideoDataOutputSampleBufferDelegate {
    let session = AVCaptureSession()
    @Published var cameraAvailable = false
    @Published var permissionDenied = false
    @Published var torchEnabled = false

    var onFrameText: ((String, Bool) -> Void)?
    private let sessionQueue = DispatchQueue(label: "com.smalltyrant.hocgh.ocr.camera")
    private let analysisQueue = DispatchQueue(label: "com.smalltyrant.hocgh.ocr.vision", qos: .userInitiated)
    private var lastAnalysisTime: CFTimeInterval = 0
    private var isAnalyzing = false
    private var isConfigured = false
    private var frameCounter: Int = 0
    private var stickyUpsideDownFrames: Int = 0
    private var videoDevice: AVCaptureDevice?

    func markUpsideDownCandidateHit() {
        analysisQueue.async { [weak self] in
            self?.stickyUpsideDownFrames = 3
        }
    }

    func start() {
        switch AVCaptureDevice.authorizationStatus(for: .video) {
        case .authorized:
            configureAndRun()
        case .notDetermined:
            AVCaptureDevice.requestAccess(for: .video) { [weak self] granted in
                DispatchQueue.main.async {
                    if granted {
                        self?.configureAndRun()
                    } else {
                        self?.permissionDenied = true
                    }
                }
            }
        default:
            DispatchQueue.main.async {
                self.permissionDenied = true
            }
        }
    }

    func stop() {
        sessionQueue.async { [weak self] in
            guard let self else { return }
            self.setTorchLocked(false)
            if self.session.isRunning {
                self.session.stopRunning()
            }
        }
    }

    func toggleTorch() {
        sessionQueue.async { [weak self] in
            guard let self else { return }
            self.setTorchLocked(!self.torchEnabled)
        }
    }

    func focus(at normalizedPoint: CGPoint = CGPoint(x: 0.5, y: 0.5)) {
        let clampedPoint = CGPoint(
            x: min(max(normalizedPoint.x, 0.05), 0.95),
            y: min(max(normalizedPoint.y, 0.05), 0.95)
        )
        sessionQueue.async { [weak self] in
            guard let self, let device = self.videoDevice else { return }
            do {
                try device.lockForConfiguration()
                if device.isFocusPointOfInterestSupported {
                    device.focusPointOfInterest = clampedPoint
                }
                if device.isFocusModeSupported(.autoFocus) {
                    device.focusMode = .autoFocus
                } else if device.isFocusModeSupported(.continuousAutoFocus) {
                    device.focusMode = .continuousAutoFocus
                }
                if device.isExposurePointOfInterestSupported {
                    device.exposurePointOfInterest = clampedPoint
                }
                if device.isExposureModeSupported(.continuousAutoExposure) {
                    device.exposureMode = .continuousAutoExposure
                }
                device.unlockForConfiguration()
            } catch {
                return
            }

            self.sessionQueue.asyncAfter(deadline: .now() + 1.8) { [weak self] in
                guard let self, let dev = self.videoDevice else { return }
                do {
                    try dev.lockForConfiguration()
                    if dev.isFocusModeSupported(.continuousAutoFocus) {
                        dev.focusMode = .continuousAutoFocus
                    }
                    dev.unlockForConfiguration()
                } catch {}
            }
        }
    }

    private func setTorchLocked(_ on: Bool) {
        guard let device = videoDevice, device.hasTorch else { return }
        do {
            try device.lockForConfiguration()
            device.torchMode = on ? .on : .off
            device.unlockForConfiguration()
            DispatchQueue.main.async {
                self.torchEnabled = on
            }
        } catch {
            // Ignore torch errors on unsupported hardware
        }
    }

    private func configureAndRun() {
        sessionQueue.async { [weak self] in
            guard let self else { return }
            if !self.isConfigured {
                self.session.beginConfiguration()
                if self.session.canSetSessionPreset(.hd1920x1080) {
                    self.session.sessionPreset = .hd1920x1080
                } else {
                    self.session.sessionPreset = .hd1280x720
                }

                guard let device = AVCaptureDevice.default(.builtInWideAngleCamera, for: .video, position: .back),
                      let input = try? AVCaptureDeviceInput(device: device),
                      self.session.canAddInput(input) else {
                    self.session.commitConfiguration()
                    DispatchQueue.main.async {
                        self.cameraAvailable = false
                    }
                    return
                }
                self.videoDevice = device
                self.session.addInput(input)

                do {
                    try device.lockForConfiguration()
                    if device.isFocusModeSupported(.continuousAutoFocus) {
                        device.focusMode = .continuousAutoFocus
                    }
                    if device.isExposureModeSupported(.continuousAutoExposure) {
                        device.exposureMode = .continuousAutoExposure
                    }
                    // 슬리브/호일 카드의 조명 반사(과노출)를 줄이기 위해 노출을 소폭 낮춤
                    let targetBias = min(max(Float(-0.35), device.minExposureTargetBias), device.maxExposureTargetBias)
                    device.setExposureTargetBias(targetBias, completionHandler: nil)
                    device.unlockForConfiguration()
                } catch {}

                let output = AVCaptureVideoDataOutput()
                output.alwaysDiscardsLateVideoFrames = true
                output.setSampleBufferDelegate(self, queue: self.analysisQueue)
                if self.session.canAddOutput(output) {
                    self.session.addOutput(output)
                }

                self.session.commitConfiguration()
                self.isConfigured = true
            }

            if !self.session.isRunning {
                self.session.startRunning()
            }
            DispatchQueue.main.async {
                self.cameraAvailable = true
                self.permissionDenied = false
            }
        }
    }

    func captureOutput(
        _ output: AVCaptureOutput,
        didOutput sampleBuffer: CMSampleBuffer,
        from connection: AVCaptureConnection
    ) {
        let now = CACurrentMediaTime()
        guard !isAnalyzing, now - lastAnalysisTime >= 0.15 else { return }
        guard let pixelBuffer = CMSampleBufferGetImageBuffer(sampleBuffer) else { return }

        isAnalyzing = true
        lastAnalysisTime = now
        let upsideDown: Bool
        if stickyUpsideDownFrames > 0 {
            stickyUpsideDownFrames -= 1
            upsideDown = true
        } else {
            frameCounter += 1
            upsideDown = (frameCounter % 4) == 0
        }
        let text = VisionTextRecognizer.recognizeText(pixelBuffer: pixelBuffer, upsideDown: upsideDown)
        isAnalyzing = false

        if !text.isEmpty {
            DispatchQueue.main.async { [weak self] in
                self?.onFrameText?(text, upsideDown)
            }
        }
    }
}

private struct CameraPreviewRepresentable: UIViewRepresentable {
    let session: AVCaptureSession
    let onTapDevicePoint: (CGPoint, CGPoint) -> Void

    final class PreviewContainerView: UIView {
        override class var layerClass: AnyClass { AVCaptureVideoPreviewLayer.self }
        var previewLayer: AVCaptureVideoPreviewLayer { layer as! AVCaptureVideoPreviewLayer }
        var tapHandler: ((CGPoint, CGPoint) -> Void)?

        override init(frame: CGRect) {
            super.init(frame: frame)
            let tap = UITapGestureRecognizer(target: self, action: #selector(handleTap(_:)))
            addGestureRecognizer(tap)
        }

        required init?(coder: NSCoder) {
            super.init(coder: coder)
        }

        @objc private func handleTap(_ gesture: UITapGestureRecognizer) {
            guard gesture.state == .ended else { return }
            let viewPoint = gesture.location(in: self)
            let devicePoint = previewLayer.captureDevicePointConverted(fromLayerPoint: viewPoint)
            tapHandler?(devicePoint, viewPoint)
        }
    }

    func makeUIView(context: Context) -> PreviewContainerView {
        let view = PreviewContainerView()
        view.backgroundColor = .black
        view.previewLayer.session = session
        view.previewLayer.videoGravity = .resizeAspectFill
        view.tapHandler = onTapDevicePoint
        return view
    }

    func updateUIView(_ uiView: PreviewContainerView, context: Context) {
        if uiView.previewLayer.session !== session {
            uiView.previewLayer.session = session
        }
        uiView.tapHandler = onTapDevicePoint
    }
}

// MARK: - OCR 스캐너 전체 화면 뷰

struct CardOcrScannerSheet: View {
    let onMatchOcrText: (String, Bool) async -> OcrMatchResult
    let onCardRecognized: (PrintRow) -> Void
    let onSearchQueryRecognized: (String) -> Void
    let onDismiss: () -> Void

    @StateObject private var camera = CardCameraController()
    @State private var selectedPhotoItem: PhotosPickerItem?
    @State private var statusText = "일본어 카드명·스킬명 또는 영문 카드번호를 비추면 바로 검색으로 이동합니다"
    @State private var liveCandidates: [OcrScoredCandidate] = []
    @State private var streakPrintId: Int64 = -1
    @State private var streakCount: Int = 0
    @State private var sharedNameStreakKey: String = ""
    @State private var sharedNameStreakCount: Int = 0
    @State private var focusRingLocation: CGPoint?
    @State private var focusClearTask: Task<Void, Never>?
    @State private var isProcessing = false
    @State private var didMatch = false

    var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()

            if camera.cameraAvailable {
                CameraPreviewRepresentable(
                    session: camera.session,
                    onTapDevicePoint: { devicePt, viewPt in
                        camera.focus(at: devicePt)
                        showFocusRing(at: viewPt)
                    }
                )
                .ignoresSafeArea()

                if let pt = focusRingLocation {
                    RoundedRectangle(cornerRadius: 14, style: .continuous)
                        .stroke(Color.cyan, lineWidth: 2)
                        .frame(width: 56, height: 56)
                        .position(x: pt.x, y: pt.y)
                        .ignoresSafeArea()
                        .allowsHitTesting(false)
                }
            }

            // 전체 오버레이 (이전 깔끔한 디자인 복원)
            VStack(spacing: 10) {
                // 1. 상단 컨트롤 바
                HStack {
                    HStack(spacing: 8) {
                        Image(systemName: "camera.viewfinder")
                        Text("카드 OCR 스캔")
                            .font(.subheadline.weight(.bold))
                    }
                    .foregroundColor(.white)
                    .padding(.horizontal, 14)
                    .padding(.vertical, 9)
                    .background(scannerGlassCapsule)

                    Spacer()

                    if camera.cameraAvailable {
                        Button {
                            camera.toggleTorch()
                        } label: {
                            Image(systemName: camera.torchEnabled ? "bolt.fill" : "bolt.slash.fill")
                                .foregroundColor(camera.torchEnabled ? .yellow : .white)
                                .frame(width: 40, height: 40)
                                .background(scannerGlassCircle)
                        }
                    }

                    Button(action: onDismiss) {
                        Image(systemName: "xmark")
                            .font(.subheadline.weight(.bold))
                            .foregroundColor(.white)
                            .frame(width: 40, height: 40)
                            .background(scannerGlassCircle)
                    }
                }
                .padding(.top, 8)

                // 2. 가변 높이 카드 가이드 프레임 영역 (영역 구분선·라벨 없는 이전 깔끔한 프레임)
                ZStack {
                    if camera.cameraAvailable {
                        RoundedRectangle(cornerRadius: 22, style: .continuous)
                            .strokeBorder(
                                LinearGradient(
                                    colors: [.white.opacity(0.92), Color.cyan.opacity(0.8), .white.opacity(0.55)],
                                    startPoint: .topLeading,
                                    endPoint: .bottomTrailing
                                ),
                                lineWidth: 2
                            )
                            .aspectRatio(63.0 / 88.0, contentMode: .fit)
                            .padding(.horizontal, 26)
                            .overlay(alignment: .bottom) {
                                Text("일본어 카드명·스킬명·카드번호 자동 인식 (화면 탭 초점)")
                                    .font(.caption2.weight(.semibold))
                                    .foregroundColor(.white)
                                    .multilineTextAlignment(.center)
                                    .padding(.horizontal, 12)
                                    .padding(.vertical, 6)
                                    .background(.black.opacity(0.58), in: Capsule())
                                    .padding(.horizontal, 34)
                                    .padding(.bottom, 14)
                            }
                            .allowsHitTesting(false)
                    } else {
                        VStack(spacing: 14) {
                            Image(systemName: "viewfinder")
                                .font(.system(size: 52, weight: .light))
                                .foregroundColor(.white.opacity(0.85))
                            Text(camera.permissionDenied ? "카메라 권한이 필요합니다" : "카메라를 준비하는 중...")
                                .font(.headline)
                                .foregroundColor(.white)
                            Text("카메라 권한 없이도 아래 '사진 불러오기'로 앨범의 카드 이미지를 인식할 수 있습니다.")
                                .font(.caption)
                                .foregroundColor(.white.opacity(0.75))
                                .multilineTextAlignment(.center)
                                .padding(.horizontal, 24)
                            if camera.permissionDenied, let settingsURL = URL(string: UIApplication.openSettingsURLString) {
                                Button("설정에서 카메라 허용") {
                                    UIApplication.shared.open(settingsURL)
                                }
                                .buttonStyle(.borderedProminent)
                            }
                        }
                    }
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)

                // 3. 실시간 인식 후보 빠른 선택 칩
                if !liveCandidates.isEmpty {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 8) {
                            ForEach(liveCandidates) { cand in
                                let displayName = !cand.row.nameKo.isEmpty ? cand.row.nameKo : cand.row.nameJa
                                Button {
                                    guard !didMatch else { return }
                                    didMatch = true
                                    camera.stop()
                                    onCardRecognized(cand.row)
                                } label: {
                                    Text("\(cand.row.cardNumber) · \(displayName)")
                                        .font(.caption.weight(.semibold))
                                        .foregroundColor(.white)
                                        .lineLimit(1)
                                        .padding(.horizontal, 12)
                                        .padding(.vertical, 7)
                                        .background(Color.black.opacity(0.78), in: Capsule())
                                        .overlay(Capsule().stroke(Color.cyan.opacity(0.7), lineWidth: 1))
                                }
                            }
                        }
                        .padding(.horizontal, 4)
                    }
                }

                // 4. 상태 표시 필
                HStack(spacing: 8) {
                    if isProcessing {
                        ProgressView()
                            .tint(.white)
                            .scaleEffect(0.85)
                    }
                    Text(statusText)
                        .font(.caption.weight(.medium))
                        .foregroundColor(.white)
                        .multilineTextAlignment(.center)
                        .lineLimit(2)
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 8)
                .background(scannerGlassCapsule)

                // 5. 하단 컨트롤 바: 좌측 '사진 불러오기', 우측 '초점 조절' + 넉넉한 하단 마진
                HStack(spacing: 12) {
                    PhotosPicker(selection: $selectedPhotoItem, matching: .images) {
                        HStack(spacing: 7) {
                            Image(systemName: "photo.on.rectangle")
                            Text("사진 불러오기")
                                .font(.subheadline.weight(.bold))
                                .lineLimit(1)
                        }
                        .foregroundColor(.white)
                        .frame(maxWidth: .infinity)
                        .padding(.horizontal, 14)
                        .padding(.vertical, 12)
                        .background(scannerGlassCapsule)
                    }

                    if camera.cameraAvailable {
                        Button {
                            camera.focus(at: CGPoint(x: 0.5, y: 0.5))
                            statusText = "초점을 맞췄습니다 · 카드를 프레임에 맞춰주세요"
                        } label: {
                            HStack(spacing: 7) {
                                Image(systemName: "scope")
                                    .foregroundColor(.cyan)
                                Text("초점 조절")
                                    .font(.subheadline.weight(.bold))
                                    .foregroundColor(.white)
                                    .lineLimit(1)
                            }
                            .frame(maxWidth: .infinity)
                            .padding(.horizontal, 14)
                            .padding(.vertical, 12)
                            .background(focusGlassCapsule)
                        }
                    }
                }
                .padding(.horizontal, 8)
                .padding(.top, 4)
                .padding(.bottom, 64)
            }
            .padding(.horizontal, 16)
        }
        .onAppear {
            camera.onFrameText = { rawText, upsideDown in
                guard !didMatch, !isProcessing else { return }
                Task {
                    let result = await onMatchOcrText(rawText, false)
                    guard !didMatch else { return }

                    if let auto = result.autoMatched {
                        didMatch = true
                        camera.stop()
                        onCardRecognized(auto)
                        return
                    }

                    if !result.candidates.isEmpty {
                        if upsideDown {
                            camera.markUpsideDownCandidateHit()
                        }
                        liveCandidates = result.candidates
                        let top = result.candidates[0]
                        let second = result.candidates.count > 1 ? result.candidates[1].score : 0
                        let margin = top.score - second
                        if top.isAutoLockable && top.score >= 70 && margin >= 16 {
                            sharedNameStreakKey = ""
                            sharedNameStreakCount = 0
                            if streakPrintId == top.row.printId {
                                streakCount += 1
                            } else {
                                streakPrintId = top.row.printId
                                streakCount = 1
                            }
                            if streakCount >= 2 {
                                didMatch = true
                                camera.stop()
                                onCardRecognized(top.row)
                                return
                            }
                        } else {
                            streakPrintId = -1
                            streakCount = 0
                            if let sharedName = sharedJapaneseName(from: result.candidates), top.score >= 56 {
                                let normKey = CardOcrMatcher.normalizeOcrKey(sharedName)
                                if sharedNameStreakKey == normKey {
                                    sharedNameStreakCount += 1
                                } else {
                                    sharedNameStreakKey = normKey
                                    sharedNameStreakCount = 1
                                }
                                if sharedNameStreakCount >= 2 {
                                    didMatch = true
                                    camera.stop()
                                    onSearchQueryRecognized(sharedName)
                                    return
                                }
                            } else {
                                sharedNameStreakKey = ""
                                sharedNameStreakCount = 0
                            }
                        }
                        let topLabel = !top.row.nameKo.isEmpty ? top.row.nameKo : top.row.nameJa
                        statusText = "인식 중: \(top.row.cardNumber) \(topLabel)"
                    }
                }
            }
            camera.start()
        }
        .onDisappear {
            focusClearTask?.cancel()
            camera.stop()
        }
        .onChange(of: selectedPhotoItem) { newItem in
            guard let newItem else { return }
            recognizePickedPhoto(newItem)
        }
    }

    private func sharedJapaneseName(from candidates: [OcrScoredCandidate]) -> String? {
        guard let first = candidates.first else { return nil }
        let name = first.row.nameJa.trimmingCharacters(in: .whitespacesAndNewlines)
        let norm = CardOcrMatcher.normalizeOcrKey(name)
        guard norm.count >= 3 else { return nil }
        let allSame = candidates.allSatisfy { CardOcrMatcher.normalizeOcrKey($0.row.nameJa) == norm }
        return allSame ? name : nil
    }

    private var scannerGlassCapsule: some View {
        Capsule()
            .fill(.black.opacity(0.60))
            .overlay(
                Capsule().stroke(
                    LinearGradient(
                        colors: [.white.opacity(0.48), .white.opacity(0.16)],
                        startPoint: .topLeading,
                        endPoint: .bottomTrailing
                    ),
                    lineWidth: 1
                )
            )
    }

    private var focusGlassCapsule: some View {
        Capsule()
            .fill(.black.opacity(0.60))
            .overlay(
                Capsule().stroke(
                    LinearGradient(
                        colors: [Color.cyan.opacity(0.72), .white.opacity(0.18)],
                        startPoint: .topLeading,
                        endPoint: .bottomTrailing
                    ),
                    lineWidth: 1
                )
            )
    }

    private var scannerGlassCircle: some View {
        Circle()
            .fill(.black.opacity(0.52))
            .overlay(Circle().stroke(.white.opacity(0.32), lineWidth: 1))
    }

    private func showFocusRing(at point: CGPoint) {
        focusClearTask?.cancel()
        focusRingLocation = point
        focusClearTask = Task {
            try? await Task.sleep(nanoseconds: 850_000_000)
            if !Task.isCancelled {
                focusRingLocation = nil
            }
        }
    }

    private func recognizePickedPhoto(_ item: PhotosPickerItem) {
        guard !didMatch, !isProcessing else { return }
        isProcessing = true
        statusText = "선택한 사진에서 카드 인식 중..."
        Task {
            defer {
                selectedPhotoItem = nil
            }
            guard let data = try? await item.loadTransferable(type: Data.self),
                  let image = UIImage(data: data),
                  let cgImage = image.cgImage else {
                isProcessing = false
                statusText = "사진을 불러오지 못했습니다."
                return
            }
            let orientation = cgImageOrientation(from: image.imageOrientation)
            let invertedOrientation = VisionTextRecognizer.rotated180(orientation)

            // 1) 정방향 원본 인식
            let raw0 = await Task.detached(priority: .userInitiated) {
                VisionTextRecognizer.recognizeText(
                    cgImage: cgImage,
                    useLanguageCorrection: true,
                    orientation: orientation
                )
            }.value
            var result = await onMatchOcrText(raw0, true)

            // 2) 미매칭 시 거꾸로 찍힌 상대 카드(180°) 1회 폴백
            if result.autoMatched == nil && result.candidates.isEmpty {
                let raw180 = await Task.detached(priority: .userInitiated) {
                    VisionTextRecognizer.recognizeText(
                        cgImage: cgImage,
                        useLanguageCorrection: true,
                        orientation: invertedOrientation
                    )
                }.value
                if !raw180.isEmpty {
                    result = await onMatchOcrText(raw180, true)
                }
            }

            isProcessing = false
            if let matched = result.autoMatched, !didMatch {
                didMatch = true
                camera.stop()
                onCardRecognized(matched)
            } else if !result.candidates.isEmpty, !didMatch {
                let top = result.candidates[0]
                if let sharedName = sharedJapaneseName(from: result.candidates), result.candidates.count > 1 {
                    didMatch = true
                    camera.stop()
                    onSearchQueryRecognized(sharedName)
                } else if top.isAutoLockable {
                    didMatch = true
                    camera.stop()
                    onCardRecognized(top.row)
                } else {
                    liveCandidates = result.candidates
                    statusText = "아래 후보에서 카드를 선택하거나 더 선명한 사진을 선택해 주세요."
                }
            } else {
                statusText = "카드를 인식하지 못했습니다. 일본어 카드명이나 카드번호가 선명한 사진을 선택해 주세요."
            }
        }
    }

    private func cgImageOrientation(from uiOrientation: UIImage.Orientation) -> CGImagePropertyOrientation {
        switch uiOrientation {
        case .up: return .up
        case .down: return .down
        case .left: return .left
        case .right: return .right
        case .upMirrored: return .upMirrored
        case .downMirrored: return .downMirrored
        case .leftMirrored: return .leftMirrored
        case .rightMirrored: return .rightMirrored
        @unknown default: return .up
        }
    }
}
