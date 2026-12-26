import SwiftUI
import UIKit
import Combine
import Foundation
import Photos
import UniformTypeIdentifiers
import ImageIO

private let sectionLabels: [String] = [
    "서포트 / 아이템",
    "서포트 / 스태프",
    "서포트 / 이벤트",
    "서포트 / 툴",
    "서포트 / 마스코트",
    "서포트 / 팬",
    "SP 오시 스킬",
    "오시 스테이지 스킬",
    "오시 스킬",
    "콜라보 이펙트",
    "블룸 이펙트",
    "기프트",
    "태그",
    "카드 타입",
    "카드타입",
    "레어리티",
    "아츠",
    "엑스트라",
    "Bloom 레벨",
    "키워드",
    "속성",
    "레벨",
    "배턴 터치",
    "サポート / アイテム",
    "サポート / スタッフ",
    "サポート / イベント",
    "サポート / ツール",
    "サポート / マスコット",
    "サポート / ファン",
    "サポート・アイテム・LIMITED",
    "サポート・イベント・LIMITED",
    "サポート・スタッフ・LIMITED",
    "サポート・アイテム",
    "サポート・スタッフ",
    "サポート・イベント",
    "サポート・ツール",
    "サポート・マスコット",
    "サポート・ファン",
    "SP推しスキル",
    "推しステージスキル",
    "推しスキル",
    "コラボエフェクト",
    "ブルームエフェクト",
    "ギフト",
    "カードタイプ",
    "タグ",
    "レアリティ",
    "能力テキスト",
    "色",
    "アーツ",
    "エクストラ",
    "Bloomレベル",
    "キーワード",
    "バトンタッチ",
    "LIFE",
    "HP",
]
private let detailPrefixPattern = #"^(?:(?:.+?)\s+)?(?:서포트|サポート)\s*[/／]\s*(?:아이템|스태프|이벤트|이벤타|툴|마스코트|팬|アイテム|スタッフ|イベント|ツール|マスコット|ファン)(?=$|\s|[/／:：(\[])"#
private let sectionLabelsSorted = sectionLabels.sorted { $0.count > $1.count }
private let japaneseCharPattern = "[\\u3040-\\u30ff\\u31f0-\\u31ff\\u3400-\\u4dbf\\u4e00-\\u9fff\\uf900-\\ufaff々〆ヵヶ]"
private let koSectionMarkerRegex = try! NSRegularExpression(
    pattern: "서포트 / 아이템|서포트 / 스태프|서포트 / 이벤트|서포트 / 툴|서포트 / 마스코트|서포트 / 팬|SP 오시 스킬|오시 스테이지 스킬|오시 스킬|콜라보 이펙트|블룸 이펙트|기프트|엑스트라|아츠(?=\\s+(?![+\\-]\\d)\\S)|#"
)
private let jaSectionMarkerRegex = try! NSRegularExpression(
    pattern: "SP推しスキル|推しステージスキル|推しスキル|コラボエフェクト|ブルームエフェクト|ギフト|エクストラ|アーツ(?=\\s+(?![+\\-]\\d)\\S)|カードタイプ|タグ|レアリティ|能力テキスト|バトンタッチ(?=\\s|$)|#"
)
private let tagTokenRegex = try! NSRegularExpression(pattern: "#[^\\s#]+")
private let koMetadataTokenSet: Set<String> = [
    "레벨",
    "속성",
    "hp",
    "life",
    "배턴",
    "터치",
    "배턴터치",
    "1st",
    "2nd",
    "debut",
    "buzz",
]
private let jaMetadataTokenSet: Set<String> = [
    "レベル",
    "hp",
    "life",
    "1st",
    "2nd",
    "debut",
    "buzz",
]
private let koDetailReplacements: [(String, String)] = [
    ("【SP 오시 스킬】", "SP 오시 스킬"),
    ("【오시 스테이지 스킬】", "오시 스테이지 스킬"),
    ("【오시 스킬】", "오시 스킬"),
    ("【콜라보 이펙트】", "콜라보 이펙트"),
    ("【블룸 이펙트】", "블룸 이펙트"),
    ("【기프트】", "기프트"),
    ("【아츠】", "아츠"),
    ("【엑스트라】", "엑스트라"),
]
private let jaDetailReplacements: [(String, String)] = [
    ("【SP推しスキル】", "SP推しスキル"),
    ("【推しスキル】", "推しスキル"),
    ("【コラボエフェクト】", "コラボエフェクト"),
    ("【ブルームエフェクト】", "ブルームエフェクト"),
    ("【ギフト】", "ギフト"),
    ("【エクストラ】", "エクストラ"),
    ("【アーツ】", "アーツ"),
    ("【カードタイプ】", "カードタイプ"),
    ("【タグ】", "タグ"),
    ("【レアリティ】", "レアリティ"),
    ("【能力テキスト】", "能力テキスト"),
    ("【バトンタッチ】", "バトンタッチ"),
    ("【色】", "色"),
]
private let koLineBreakRules: [(String, String)] = [
    ("\\s*SP 오시 스킬\\s*", "\nSP 오시 스킬\n"),
    ("\\s*오시 스테이지 스킬\\s*", "\n오시 스테이지 스킬\n"),
    ("\\s*(?<!SP )오시 스킬\\s*", "\n오시 스킬\n"),
    ("\\s*콜라보 이펙트\\s*", "\n콜라보 이펙트\n"),
    ("\\s*기프트\\s*", "\n기프트\n"),
    ("\\s*엑스트라\\s*", "\n엑스트라\n"),
    ("\\s*아츠(?=\\s+(?![+\\-]\\d)\\S)\\s*", "\n아츠\n"),
    ("\\s*■\\s*", "\n■"),
    ("\\s+#", "\n#"),
]
private let jaLineBreakRules: [(String, String)] = [
    ("\\s*SP推しスキル\\s*", "\nSP推しスキル\n"),
    ("\\s*推しステージスキル\\s*", "\n推しステージスキル\n"),
    ("\\s*(?<!SP)推しスキル\\s*", "\n推しスキル\n"),
    ("\\s*コラボエフェクト\\s*", "\nコラボエフェクト\n"),
    ("\\s*ブルームエフェクト\\s*", "\nブルームエフェクト\n"),
    ("\\s*ギフト\\s*", "\nギフト\n"),
    ("\\s*エクストラ\\s*", "\nエクストラ\n"),
    ("\\s*アーツ(?=\\s+(?![+\\-]\\d)\\S)\\s*", "\nアーツ\n"),
    ("\\s*カードタイプ\\s*", "\nカードタイプ\n"),
    ("\\s*タグ\\s*", "\nタグ\n"),
    ("\\s*レアリティ\\s*", "\nレアリティ\n"),
    ("\\s*能力テキスト\\s*", "\n能力テキスト\n"),
    ("\\s*バトンタッチ(?=\\s|$)\\s*", "\nバトンタッチ\n"),
    ("(?:^|\\s)色(?=\\s+\\S)", "\n色\n"),
    ("\\s*■\\s*", "\n■"),
    ("\\s+#", "\n#"),
]
private let htmlTagPattern = "<[^>]+>"
private let widthArtifactPattern = "(?i)\\bwidth\\s*=\\s*\\d+%?>?"
private let detailPrefixRegex = try! NSRegularExpression(
    pattern: #"^(?:(?:.+?)\s+)?(?:서포트|サポート)\s*[/／]\s*(?:아이템|스태프|이벤트|이벤타|툴|마스코트|팬|アイテム|スタッフ|イベント|ツール|マスコット|ファン)(?=$|\s|[/／:：(\[])"#
)
private let jaTagObjectSplitRegex = try! NSRegularExpression(
    pattern: #"^(#[^\s#を]+(?:\s+[^\s#を]+)*)(を.+)$"#
)
private let scalarMetadataPattern = try! NSRegularExpression(
    pattern: #"^(hp\s*\d{2,3}|(1st|2nd)\s*\d{2,3})$"#,
    options: .caseInsensitive
)
private let digitTokenPattern = try! NSRegularExpression(pattern: #"^\d{2,3}$"#)
private let koMwTagCompiledPatterns: [NSRegularExpression] = [
    try! NSRegularExpression(pattern: "#ID\\s+\\d+기생"),
    try! NSRegularExpression(pattern: "#[^\\s#]+['\\u2019]s\\s+[^\\s#]+"),
]

private enum AppThemeMode: String, CaseIterable, Identifiable {
    case system
    case light
    case dark

    var id: String { rawValue }

    var label: String {
        switch self {
        case .system:
            "시스템 기본"
        case .light:
            "라이트 모드"
        case .dark:
            "다크 모드"
        }
    }

    var colorScheme: ColorScheme? {
        switch self {
        case .system:
            nil
        case .light:
            .light
        case .dark:
            .dark
        }
    }
}

private enum PreferredLanguage: String, CaseIterable, Identifiable {
    case korean = "ko"
    case japanese = "ja"

    var id: String { rawValue }

    var label: String {
        switch self {
        case .korean:
            "한국어"
        case .japanese:
            "일본어"
        }
    }

    static var defaultFromSystem: PreferredLanguage {
        let preferred = Locale.preferredLanguages.first?.lowercased() ?? "ko"
        return preferred.hasPrefix("ja") ? .japanese : .korean
    }
}

private enum DetailTextLanguage {
    case korean
    case japanese
}

struct ContentView: View {
    private enum AppBottomTab: String, CaseIterable, Identifiable {
        case search
        case deck
        case menu

        var id: String { rawValue }
        var label: String {
            switch self {
            case .search: return "카드 검색"
            case .deck: return "덱 빌딩"
            case .menu: return "메뉴"
            }
        }
        var systemImage: String {
            switch self {
            case .search: return "magnifyingglass"
            case .deck: return "rectangle.on.rectangle.angled"
            case .menu: return "slider.horizontal.3"
            }
        }
    }

    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.colorScheme) private var colorScheme
    @StateObject private var viewModel = HocgViewModel()
    @State private var activeTab: AppBottomTab = .search
    @State private var showingOcrScanner = false
    @Namespace private var glassDockNamespace
    @State private var imageExpanded = false
    @State private var searchDropdownOpen = false
    @State private var recentCards: [PrintRow] = []
    @State private var koExpanded = true
    @State private var jaExpanded = false
    @State private var showingDeckList = false
    @State private var showingDeckEditor = false
    @State private var deckListReturnToEditor = false
    @State private var editingDeckID: UUID?
    @State private var deckTitle = "새 덱"
    @State private var deckEntries: [DeckEntryState] = []
    @State private var savedDecks: [SavedDeckState] = []
    @State private var deckSearchQuery = ""
    @State private var deckCardFilter: DeckCardFilter = .all
    @State private var deckCandidates: [DeckCardCandidate] = []
    @State private var deckSearchTask: Task<Void, Never>?
    @State private var showingDeckImportSheet = false
    @State private var deckImportText = ""
    @State private var deckImportMode: DeckImportMode = .holoDuel
    @State private var selectedBushiServer: DeckCodeConverter.BushiServer = .japan
    @State private var bushiExportTargetDeck: SavedDeckState?
    @State private var exportFileItem: ExportFileItem?

    private enum DeckImportMode: String, CaseIterable {
        case holoDuel = "홀로듀얼"
        case bushiroad = "부시나비"
    }

    private enum DeckCardFilter: String, CaseIterable, Identifiable {
        case all = "전체"
        case oshi = "오시"
        case normal = "일반"
        case yell = "옐"
        case skill = "스킬"

        var id: String { rawValue }
    }

    @State private var deckToastMessage: String?
    @State private var deckToastTask: Task<Void, Never>?
    @State private var renamingDeckID: UUID?
    /// 레어리티 선택 시트를 위해 대기 중인 카드 (2개 이상 레어리티 보유 시)
    @State private var pendingCardForRarity: DeckCardCandidate?
    /// 이미 덱에 있는 엔트리의 레어리티 변경 시 대상 entryId
    @State private var pendingRarityChangeEntryId: Int64?
    @State private var renamingDeckTitle = ""
    @State private var multiWordTags: [String] = []
    @AppStorage("theme_mode") private var themeModeRawValue: String = AppThemeMode.system.rawValue
    @AppStorage("preferred_language") private var preferredLanguageRawValue: String = PreferredLanguage.defaultFromSystem.rawValue

    // Cached tag token regex — rebuilt only when multiWordTags changes
    @State private var cachedTagRegexKey: [String] = []
    @State private var cachedTagRegex: NSRegularExpression = tagTokenRegex
    @State private var cachedHighlightRegex: NSRegularExpression = tagTokenRegex

    private var tagRegexForHighlight: NSRegularExpression {
        cachedHighlightRegex
    }

    // Cached detail lines — computed off main thread
    @State private var cachedKoLines: [String] = []
    @State private var cachedJaLines: [String] = []
    @State private var cachedDetailKey: String = ""

    private struct DeckEntryState: Identifiable {
        let id: Int64
        let card: DeckCardCandidate
        var qty: Int
        let maxPerCard: Int
        /// 사용자가 선택한 레어리티. nil 이면 기본값(card.rarity) 사용.
        var selectedRarity: String?

        /// 현재 선택된 레어리티의 이미지 URL
        var effectiveImageUrl: String {
            guard let rarity = selectedRarity,
                  let option = card.selectableIllustrations.first(where: { $0.rarity == rarity }),
                  !option.imageUrl.isEmpty else {
                return card.imageUrl
            }
            return option.imageUrl
        }

        /// 현재 선택된 레어리티의 manage_id (DeckLog 내보내기용)
        var effectiveManageId: Int? {
            guard let rarity = selectedRarity else {
                return card.selectableIllustrations.first(where: { $0.rarity == card.rarity })?.manageIdJp
                    ?? card.illustrations.first(where: { $0.rarity == card.rarity })?.manageIdJp
            }
            return card.selectableIllustrations.first(where: { $0.rarity == rarity })?.manageIdJp
                ?? card.illustrations.first(where: { $0.rarity == rarity })?.manageIdJp
        }

        /// 현재 선택된 레어리티 표시 문자열
        var displayRarity: String {
            selectedRarity ?? card.selectableIllustrations.first?.rarity ?? ""
        }
    }

    private struct SavedDeckState: Identifiable {
        var id: UUID
        var title: String
        var entries: [DeckEntryState]
    }

    private struct ExportFileItem: Identifiable {
        let id = UUID()
        let url: URL
    }

    private func isYellCardNumber(_ cardNumber: String) -> Bool {
        let trimmed = cardNumber.trimmingCharacters(in: .whitespacesAndNewlines)
        guard trimmed.count >= 3 else { return false }
        let prefix = trimmed.prefix(2).uppercased()
        let thirdIndex = trimmed.index(trimmed.startIndex, offsetBy: 2)
        return prefix == "HY" && trimmed[thirdIndex].isNumber
    }

    private func isOshi(_ card: DeckCardCandidate) -> Bool {
        AppConfig.DeckRules.oshiTypeKeywords.contains(where: { card.cardType.contains($0) })
    }

    private func isYell(_ card: DeckCardCandidate) -> Bool {
        if isOshi(card) {
            return false
        }
        if isYellCardNumber(card.cardNumber) {
            return true
        }
        let c = card.color.lowercased()
        let t = card.cardType.lowercased()
        return AppConfig.DeckRules.yellKeywords.contains(where: { c.contains($0) || t.contains($0) })
    }

    private func isSupportCard(_ card: DeckCardCandidate) -> Bool {
        let t = card.cardType.lowercased()
        return t.contains("서포트") || t.contains("サポート") || t.contains("support")
    }

    private func matchesDeckCardFilter(_ card: DeckCardCandidate, filter: DeckCardFilter) -> Bool {
        switch filter {
        case .all:
            return true
        case .oshi:
            return isOshi(card)
        case .yell:
            return !isOshi(card) && isYell(card)
        case .skill:
            return !isOshi(card) && !isYell(card) && isSupportCard(card)
        case .normal:
            return !isOshi(card) && !isYell(card) && !isSupportCard(card)
        }
    }

    private struct DeckSlotSummary {
        let oshi: Int
        let yell: Int
        let main: Int
        let total: Int
        let entryByPrintId: [Int64: DeckEntryState]
    }

    private func makeDeckSlotSummary() -> DeckSlotSummary {
        var oshi = 0
        var yell = 0
        var main = 0
        var total = 0
        var byPrintId: [Int64: DeckEntryState] = [:]
        byPrintId.reserveCapacity(deckEntries.count)
        for entry in deckEntries {
            let qty = max(0, entry.qty)
            total = total.addingReportingOverflow(qty).overflow ? Int.max : total + qty
            byPrintId[entry.id] = entry
            if isOshi(entry.card) {
                oshi += qty
            } else if isYell(entry.card) {
                yell += qty
            } else {
                main += qty
            }
        }
        return DeckSlotSummary(oshi: oshi, yell: yell, main: main, total: total, entryByPrintId: byPrintId)
    }

    private func blockReason(for card: DeckCardCandidate, summary: DeckSlotSummary) -> String? {
        let existing = summary.entryByPrintId[card.printId]
        let qty = existing?.qty ?? 0
        let perCardLimit = existing?.maxPerCard ?? maxPerCard(card)
        if perCardLimit != .max, qty >= perCardLimit {
            return "이 카드는 최대 \(perCardLimit)장까지만 편성 가능합니다."
        }
        let cardIsOshi = isOshi(card)
        if cardIsOshi, summary.oshi >= AppConfig.DeckRules.maxOshiCards {
            return "오시는 \(AppConfig.DeckRules.maxOshiCards)장만 편성 가능합니다."
        }
        let cardIsYell = !cardIsOshi && isYell(card)
        if cardIsYell, summary.yell >= AppConfig.DeckRules.maxYellCards {
            return "옐 슬롯이 가득 찼습니다 (\(AppConfig.DeckRules.maxYellCards)/\(AppConfig.DeckRules.maxYellCards))."
        }
        if !cardIsOshi && !cardIsYell && summary.main >= AppConfig.DeckRules.maxMainCards {
            return "덱이 가득 찼습니다 (\(AppConfig.DeckRules.maxMainCards)/\(AppConfig.DeckRules.maxMainCards))."
        }
        return nil
    }

    private func hasUnlimitedPerCardRule(_ card: DeckCardCandidate) -> Bool {
        let normalizedKo = card.koText
            .lowercased()
            .filter { !$0.isWhitespace }
        let normalizedJa = card.jaText
            .filter { !$0.isWhitespace }
        return AppConfig.DeckRules.unlimitedKoPhrases.contains(where: { normalizedKo.contains($0) })
            || normalizedJa.contains(AppConfig.DeckRules.unlimitedJaFullPhrase)
            || (normalizedJa.contains(AppConfig.DeckRules.unlimitedJaPartA)
                && normalizedJa.contains(AppConfig.DeckRules.unlimitedJaPartB))
    }

    private func hasOneCopyByRarity(_ card: DeckCardCandidate) -> Bool {
        var rarities = Set<String>()
        let base = card.rarity.trimmingCharacters(in: .whitespacesAndNewlines).uppercased()
        if !base.isEmpty {
            rarities.insert(base)
        }
        for option in card.illustrations {
            let rarity = option.rarity.trimmingCharacters(in: .whitespacesAndNewlines).uppercased()
            if !rarity.isEmpty {
                rarities.insert(rarity)
            }
        }
        return !rarities.isDisjoint(with: AppConfig.DeckRules.oneCopyRarities)
    }

    private func maxPerCard(_ card: DeckCardCandidate) -> Int {
        if isOshi(card) { return AppConfig.DeckRules.oneCopyLimit }
        if hasOneCopyByRarity(card) { return AppConfig.DeckRules.oneCopyLimit }
        if isYell(card) { return Int.max }
        if hasUnlimitedPerCardRule(card) { return Int.max }
        return AppConfig.DeckRules.defaultMaxCopiesPerCard
    }

    private func totalQuantity(_ entries: [DeckEntryState]) -> Int {
        entries.reduce(0) { total, entry in
            let (next, overflow) = total.addingReportingOverflow(max(0, entry.qty))
            return overflow ? Int.max : next
        }
    }

    private var deckOshiCount: Int {
        totalQuantity(deckEntries.filter { isOshi($0.card) })
    }

    private var deckYellCount: Int {
        totalQuantity(deckEntries.filter { !isOshi($0.card) && isYell($0.card) })
    }

    private var deckMainCount: Int {
        totalQuantity(deckEntries.filter { !isOshi($0.card) && !isYell($0.card) })
    }

    private var deckTotalCount: Int {
        totalQuantity(deckEntries)
    }

    private func openDeckBuilder() {
        activeTab = .deck
        deckListReturnToEditor = false
        showingDeckList = false
        showingDeckEditor = true
        let targetQuery = deckSearchQuery
        deckSearchTask?.cancel()
        deckSearchTask = Task {
            let rows = await viewModel.searchDeckCards(targetQuery, limit: 5000)
            if !Task.isCancelled && deckSearchQuery == targetQuery {
                deckCandidates = rows
            }
        }
    }

    private func deckQuantity(for card: DeckCardCandidate) -> Int {
        deckEntries.first(where: { $0.id == card.printId })?.qty ?? 0
    }

    private func blockReason(for card: DeckCardCandidate) -> String? {
        blockReason(for: card, summary: makeDeckSlotSummary())
    }

    private func showDeckToast(_ message: String) {
        deckToastTask?.cancel()
        deckToastMessage = message
        deckToastTask = Task {
            try? await Task.sleep(nanoseconds: AppConfig.Network.deckToastDurationNanoseconds)
            guard !Task.isCancelled else { return }
            if deckToastMessage == message {
                deckToastMessage = nil
            }
        }
    }

    private func addCardToDeck(_ card: DeckCardCandidate) {
        if let reason = blockReason(for: card) {
            showDeckToast(reason)
            return
        }
        // 이미 덱에 있으면 수량만 증가
        if let idx = deckEntries.firstIndex(where: { $0.id == card.printId }) {
            deckEntries[idx].qty += 1
            return
        }
        // 레어리티가 2개 이상이면 선택 시트를 먼저 표시
        if card.hasMultipleRarities {
            pendingRarityChangeEntryId = nil
            pendingCardForRarity = card
            return
        }
        // 레어리티가 1개이면 즉시 추가
        deckEntries.append(
            DeckEntryState(
                id: card.printId,
                card: card,
                qty: 1,
                maxPerCard: maxPerCard(card),
                selectedRarity: nil
            )
        )
    }

    private func addCardToDeckWithRarity(_ card: DeckCardCandidate, rarity: String) {
        pendingCardForRarity = nil
        if let reason = blockReason(for: card) {
            showDeckToast(reason)
            return
        }
        if let idx = deckEntries.firstIndex(where: { $0.id == card.printId }) {
            deckEntries[idx].qty += 1
            deckEntries[idx].selectedRarity = rarity
            return
        }
        deckEntries.append(
            DeckEntryState(
                id: card.printId,
                card: card,
                qty: 1,
                maxPerCard: maxPerCard(card),
                selectedRarity: rarity
            )
        )
    }

    private func changeEntryRarity(entryId: Int64, rarity: String) {
        pendingCardForRarity = nil
        pendingRarityChangeEntryId = nil
        guard let idx = deckEntries.firstIndex(where: { $0.id == entryId }) else { return }
        deckEntries[idx].selectedRarity = rarity
    }

    private static let sharedPaths = AppPaths()
    private static let sharedDeckStorage = DeckStorage(paths: sharedPaths)

    private func deckThumbnail(url: String, qty: Int, width: CGFloat, height: CGFloat) -> some View {
        ZStack(alignment: .topTrailing) {
            CachedDeckThumbnailView(url: Self.sharedPaths.resolveImageURL(url), width: width, height: height)

            if qty > 0 {
                Text("\(qty)")
                    .font(.caption2.weight(.bold))
                    .foregroundColor(.white)
                    .padding(.horizontal, 6)
                    .padding(.vertical, 3)
                    .background(Color.black.opacity(0.75), in: Capsule())
                    .padding(4)
            }
        }
    }

    private var deckStorage: DeckStorage {
        Self.sharedDeckStorage
    }

    private func makeDeckRecords(from decks: [SavedDeckState]) -> [SavedDeckRecord] {
        decks.map { deck in
            SavedDeckRecord(
                id: deck.id,
                title: deck.title,
                entries: deck.entries.map {
                    DeckEntryRecord(
                        printId: $0.card.printId,
                        cardNumber: $0.card.cardNumber,
                        qty: $0.qty,
                        selectedRarity: $0.selectedRarity
                    )
                },
                updatedAt: Date()
            )
        }
    }

    private func unresolvedDeckCard(for entry: DeckEntryRecord) -> DeckCardCandidate {
        let cardNumber = entry.cardNumber.isEmpty ? "UNKNOWN-\(entry.printId)" : entry.cardNumber
        let inferredType = isYellCardNumber(cardNumber) ? "エール" : ""
        let inferredRarity = entry.selectedRarity ?? ""
        let inferredId = entry.printId > 0 ? entry.printId : Int64(cardNumber.hashValue | Int.min)
        return DeckCardCandidate(
            printId: inferredId,
            cardNumber: cardNumber,
            nameJa: cardNumber,
            nameKo: "미복원 카드",
            imageUrl: "",
            cardType: inferredType,
            color: inferredType.isEmpty ? "" : "옐",
            rarity: inferredRarity,
            koText: "업데이트 후 현재 DB와 매칭되지 않아 원본 덱 엔트리를 보존한 카드입니다.",
            jaText: "",
            illustrations: []
        )
    }

    private func resolveDeckStates(from records: [SavedDeckRecord], cards: [DeckCardCandidate]) -> [SavedDeckState] {
        let byPrintId = Dictionary(cards.map { ($0.printId, $0) }, uniquingKeysWith: { first, _ in first })
        let byCardNumber = Dictionary(cards.map { ($0.cardNumber.uppercased(), $0) }, uniquingKeysWith: { first, _ in first })
        return records.compactMap { record in
            let resolvedEntries = record.entries.compactMap { entry -> DeckEntryState? in
                guard entry.qty > 0 else { return nil }
                let card = byPrintId[entry.printId] ?? byCardNumber[entry.cardNumber.uppercased()] ?? unresolvedDeckCard(for: entry)
                let qty = max(1, entry.qty)
                let selectedRarity = entry.selectedRarity?.trimmingCharacters(in: .whitespacesAndNewlines)
                let resolvedRarity = selectedRarity.flatMap { rarity in
                    card.selectableIllustrations.isEmpty || card.selectableIllustrations.contains(where: { $0.rarity == rarity }) ? rarity : nil
                }
                return DeckEntryState(
                    id: card.printId,
                    card: card,
                    qty: {
                        let limit = maxPerCard(card)
                        if limit == .max { return qty }
                        return min(qty, limit)
                    }(),
                    maxPerCard: maxPerCard(card),
                    selectedRarity: resolvedRarity
                )
            }
            guard !resolvedEntries.isEmpty else { return nil }
            return SavedDeckState(
                id: record.id,
                title: record.title,
                entries: resolvedEntries
            )
        }
    }

    @discardableResult
    private func persistSavedDecks(revertingTo previous: [SavedDeckState]? = nil) -> Bool {
        let records = makeDeckRecords(from: savedDecks)
        let saved = deckStorage.saveLibrary(DeckLibraryRecord(decks: records))
        if !saved {
            if let previous {
                savedDecks = previous
            }
            showDeckToast("덱 저장에 실패했습니다. 저장 공간과 권한을 확인해 주세요.")
        }
        return saved
    }

    private func loadSavedDecks() async {
        let library = deckStorage.loadLibrary()
        let cards = await viewModel.searchDeckCards("", limit: 5000)
        let resolved = resolveDeckStates(from: library.decks, cards: cards)
        savedDecks = resolved
    }

    private func mergeImportedDecks(_ records: [SavedDeckRecord]) async -> Int {
        guard !records.isEmpty else { return 0 }
        let cards = await viewModel.searchDeckCards("", limit: 5000)
        let importedStates = resolveDeckStates(from: records, cards: cards)
        guard !importedStates.isEmpty else { return 0 }
        let previous = savedDecks
        for deck in importedStates {
            if let idx = savedDecks.firstIndex(where: { $0.id == deck.id }) {
                savedDecks[idx] = deck
            } else {
                savedDecks.append(deck)
            }
        }
        return persistSavedDecks(revertingTo: previous) ? importedStates.count : 0
    }

    private func importDeckLibraryFromText() {
        let raw = deckImportText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !raw.isEmpty else {
            showDeckToast("가져오기 코드가 비어 있습니다.")
            return
        }

        switch deckImportMode {
        case .holoDuel:
            importHoloDuelCode(raw)
        case .bushiroad:
            importBushiroadCode(raw)
        }
    }

    private func importHoloDuelCode(_ raw: String) {
        // 1) HoloDuel Base64 시도
        if let holoDuelDeck = DeckCodeConverter.importHoloDuel(raw) {
            showingDeckImportSheet = false
            deckImportText = ""
            Task {
                let merged = await mergeHoloDuelDeck(holoDuelDeck)
                if merged {
                    showDeckToast("홀로듀얼 덱 가져오기가 완료되었습니다.")
                } else {
                    showDeckToast("카드 정보를 찾을 수 없습니다.")
                }
            }
            return
        }
        // 2) 폴백: 기존 앱 JSON 형식
        guard let data = raw.data(using: .utf8) else {
            showDeckToast("코드 형식이 올바르지 않습니다.")
            return
        }
        let imported = deckStorage.importData(data)
        guard !imported.isEmpty else {
            showDeckToast("가져올 수 있는 덱이 없습니다.")
            return
        }
        showingDeckImportSheet = false
        deckImportText = ""
        Task {
            let merged = await mergeImportedDecks(imported)
            showDeckToast(merged > 0 ? "덱 가져오기가 완료되었습니다." : "가져온 코드에서 유효한 덱을 찾지 못했습니다.")
        }
    }

    private func importBushiroadCode(_ raw: String) {
        showingDeckImportSheet = false
        deckImportText = ""
        Task {
            await MainActor.run { showDeckToast("부시나비에서 덱 정보를 불러오는 중...") }
            do {
                let bushiDeck = try await DeckCodeConverter.fetchBushiDeck(codeOrURL: raw, server: selectedBushiServer)
                let merged = await mergeBushiDeck(bushiDeck)
                await MainActor.run {
                    showDeckToast(merged ? "부시나비 덱 가져오기가 완료되었습니다." : "카드 정보를 찾을 수 없습니다.")
                }
            } catch {
                await MainActor.run {
                    showDeckToast("부시나비 불러오기 실패: \(error.localizedDescription)")
                }
            }
        }
    }

    private func convertDeckCodeFromText() {
        let raw = deckImportText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !raw.isEmpty else {
            showDeckToast("변환할 코드가 비어 있습니다.")
            return
        }

        Task {
            switch deckImportMode {
            case .holoDuel:
                await convertHoloDuelToBushiroad(raw)
            case .bushiroad:
                await convertBushiroadToHoloDuel(raw)
            }
        }
    }

    private func convertHoloDuelToBushiroad(_ raw: String) async {
        guard let holoDuelDeck = DeckCodeConverter.importHoloDuel(raw) else {
            await MainActor.run {
                showDeckToast("홀로듀얼 코드 형식이 올바르지 않습니다.")
            }
            return
        }

        let allCards = await viewModel.searchDeckCards("", limit: 5000)
        let byCardNumber = Dictionary(allCards.map { ($0.cardNumber.uppercased(), $0) }, uniquingKeysWith: { first, _ in first })

        var entries: [(cardNumber: String, qty: Int, card: DeckCardCandidate)] = []
        if let card = byCardNumber[holoDuelDeck.oshiCardNumber.uppercased()] {
            entries.append((card.cardNumber, 1, card))
        }
        for (cn, qty) in holoDuelDeck.deckEntries {
            if let card = byCardNumber[cn.uppercased()] {
                entries.append((card.cardNumber, qty, card))
            }
        }
        for (cn, qty) in holoDuelDeck.cheerEntries {
            if let card = byCardNumber[cn.uppercased()] {
                entries.append((card.cardNumber, qty, card))
            }
        }

        guard !entries.isEmpty else {
            await MainActor.run {
                showDeckToast("카드 정보를 찾을 수 없습니다.")
            }
            return
        }

        let targetServer = selectedBushiServer
        await MainActor.run { showDeckToast("부시나비(\(targetServer.label)) 코드로 변환 중...") }
        do {
            let url = try await DeckCodeConverter.publishBushiDeck(
                entries: entries,
                title: "변환 덱",
                server: targetServer,
                manageIdLookup: { printId in viewModel.getManageIdJp(printId: printId) },
                manageIdEnLookup: { cn, rarity in viewModel.getManageIdEn(cardNumber: cn, rarity: rarity) }
            )
            await MainActor.run {
                UIPasteboard.general.string = url
                showDeckToast("부시나비(\(targetServer.label)) URL이 클립보드에 복사되었습니다.")
                showingDeckImportSheet = false
                deckImportText = ""
            }
        } catch {
            await MainActor.run {
                showDeckToast("변환 실패: \(error.localizedDescription)")
            }
        }
    }

    private func convertBushiroadToHoloDuel(_ raw: String) async {
        await MainActor.run { showDeckToast("홀로듀얼 코드로 변환 중...") }
        do {
            let bushiDeck = try await DeckCodeConverter.fetchBushiDeck(codeOrURL: raw, server: selectedBushiServer)
            let allCards = await viewModel.searchDeckCards("", limit: 5000)
            let byCardNumber = Dictionary(allCards.map { ($0.cardNumber.uppercased(), $0) }, uniquingKeysWith: { first, _ in first })
            let entries: [(cardNumber: String, qty: Int, card: DeckCardCandidate)] =
                (bushiDeck.pList + bushiDeck.list + bushiDeck.subList).compactMap { bc in
                    guard let card = byCardNumber[bc.cardNumber.uppercased()] else { return nil }
                    return (card.cardNumber, bc.num, card)
                }

            guard let code = DeckCodeConverter.exportHoloDuel(entries: entries) else {
                await MainActor.run {
                    showDeckToast("변환 실패: 오시 카드가 없습니다.")
                }
                return
            }

            await MainActor.run {
                UIPasteboard.general.string = code
                showDeckToast("홀로듀얼 코드가 클립보드에 복사되었습니다.")
                showingDeckImportSheet = false
                deckImportText = ""
            }
        } catch {
            await MainActor.run {
                showDeckToast("변환 실패: \(error.localizedDescription)")
            }
        }
    }

    private func mergeHoloDuelDeck(_ holoDuelDeck: DeckCodeConverter.HoloDuelDeck) async -> Bool {
        let allCards = await viewModel.searchDeckCards("", limit: 5000)
        let byCardNumber = Dictionary(allCards.map { ($0.cardNumber.uppercased(), $0) }, uniquingKeysWith: { first, _ in first })

        var entries: [DeckEntryState] = []

        // 오시
        if let card = byCardNumber[holoDuelDeck.oshiCardNumber.uppercased()] {
            entries.append(DeckEntryState(id: card.printId, card: card, qty: 1, maxPerCard: maxPerCard(card)))
        }
        // 메인덱
        for (cn, qty) in holoDuelDeck.deckEntries {
            if let card = byCardNumber[cn.uppercased()] {
                entries.append(DeckEntryState(id: card.printId, card: card, qty: qty, maxPerCard: maxPerCard(card)))
            }
        }
        // 치어덱
        for (cn, qty) in holoDuelDeck.cheerEntries {
            if let card = byCardNumber[cn.uppercased()] {
                entries.append(DeckEntryState(id: card.printId, card: card, qty: qty, maxPerCard: maxPerCard(card)))
            }
        }

        guard !entries.isEmpty else { return false }

        let previous = savedDecks
        let newDeck = SavedDeckState(id: UUID(), title: "가져온 덱", entries: entries)
        savedDecks.append(newDeck)
        return persistSavedDecks(revertingTo: previous)
    }

    private func mergeBushiDeck(_ bushiDeck: DeckCodeConverter.BushiDeck) async -> Bool {
        let allCards = await viewModel.searchDeckCards("", limit: 5000)
        let byCardNumber = Dictionary(allCards.map { ($0.cardNumber.uppercased(), $0) }, uniquingKeysWith: { first, _ in first })

        var entries: [DeckEntryState] = []
        for bc in bushiDeck.pList + bushiDeck.list + bushiDeck.subList {
            if let card = byCardNumber[bc.cardNumber.uppercased()] {
                entries.append(DeckEntryState(id: card.printId, card: card, qty: bc.num, maxPerCard: maxPerCard(card)))
            }
        }

        guard !entries.isEmpty else { return false }

        let title = bushiDeck.title.isEmpty ? "부시나비 덱" : bushiDeck.title
        let previous = savedDecks
        let newDeck = SavedDeckState(id: UUID(), title: title, entries: entries)
        savedDecks.append(newDeck)
        return persistSavedDecks(revertingTo: previous)
    }

    // MARK: - 홀로듀얼 코드 내보내기
    private func exportHoloDuelCodeToClipboard(_ deck: SavedDeckState) {
        let entries = deck.entries.map { (cardNumber: $0.card.cardNumber, qty: $0.qty, card: $0.card) }
        guard let code = DeckCodeConverter.exportHoloDuel(entries: entries) else {
            showDeckToast("오시 카드가 없습니다. 덱을 확인해 주세요.")
            return
        }
        UIPasteboard.general.string = code
        showDeckToast("홀로듀얼 코드가 클립보드에 복사되었습니다.")
    }

    private func exportHoloDeltaCodeToClipboard(_ deck: SavedDeckState) {
        let entries = deck.entries.map { (cardNumber: $0.card.cardNumber, qty: $0.qty, card: $0.card.withRarity($0.selectedRarity)) }
        guard let code = DeckCodeConverter.exportHoloDelta(entries: entries, title: deck.title) else {
            showDeckToast("오시 카드가 없습니다. 덱을 확인해 주세요.")
            return
        }
        let safeName = sanitizeDeckFilename(deck.title)
        let fileURL = FileManager.default.temporaryDirectory
            .appendingPathComponent("deck_\(safeName)_\(Int(Date().timeIntervalSince1970)).json")

        do {
            try code.write(to: fileURL, atomically: true, encoding: .utf8)
            exportFileItem = ExportFileItem(url: fileURL)
            showDeckToast("홀로델타 .json 파일 저장 위치를 선택해 주세요.")
        } catch {
            showDeckToast("홀로델타 .json 파일 생성에 실패했습니다.")
        }
    }

    private func sanitizeDeckFilename(_ raw: String) -> String {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return "deck" }
        let allowed = CharacterSet.alphanumerics.union(CharacterSet(charactersIn: "._-가-힣"))
        let mapped = trimmed.unicodeScalars.map { allowed.contains($0) ? Character($0) : "_" }
        let value = String(mapped)
        return value.isEmpty ? "deck" : value
    }

    // MARK: - 부시나비 코드 내보내기 (비동기, DeckLog 업로드 — 일본/글로벌 서버 선택 지원)
    private func exportBushiroadCodeToClipboard(_ deck: SavedDeckState, server: DeckCodeConverter.BushiServer) {
        Task {
            await MainActor.run { showDeckToast("부시나비(\(server.label))에 업로드 중...") }
            let entries = deck.entries.map { (cardNumber: $0.card.cardNumber, qty: $0.qty, card: $0.card.withRarity($0.selectedRarity)) }
            do {
                let url = try await DeckCodeConverter.publishBushiDeck(
                    entries: entries,
                    title: deck.title,
                    server: server,
                    manageIdLookup: { printId in
                        viewModel.getManageIdJp(printId: printId)
                    },
                    manageIdEnLookup: { cn, rarity in
                        viewModel.getManageIdEn(cardNumber: cn, rarity: rarity)
                    }
                )
                await MainActor.run {
                    UIPasteboard.general.string = url
                    showDeckToast("부시나비(\(server.label)) URL이 클립보드에 복사되었습니다.")
                }
            } catch {
                await MainActor.run {
                    showDeckToast("부시나비 업로드 실패: \(error.localizedDescription)")
                }
            }
        }
    }

    private func exportDeckImage(_ deck: SavedDeckState) {
        guard !deck.entries.isEmpty, deck.entries.count <= 200 else {
            showDeckToast("이미지로 내보낼 수 있는 카드 항목 수를 초과했습니다.")
            return
        }
        Task {
            await MainActor.run {
                showDeckToast("덱 이미지를 생성하는 중입니다...")
            }
            let images = await loadDeckImages(for: deck)
            guard let image = buildDeckGridImage(deck: deck, images: images) else {
                await MainActor.run {
                    showDeckToast("덱 이미지 생성에 실패했습니다.")
                }
                return
            }
            let saved = await saveDeckImageToGallery(image)
            await MainActor.run {
                showDeckToast(saved ? "덱 이미지가 갤러리에 저장되었습니다." : "갤러리 저장 권한이 없거나 저장에 실패했습니다.")
            }
        }
    }

    private func requestPhotoLibraryAddPermission() async -> PHAuthorizationStatus {
        let status = PHPhotoLibrary.authorizationStatus(for: .addOnly)
        if status == .notDetermined {
            return await withCheckedContinuation { continuation in
                PHPhotoLibrary.requestAuthorization(for: .addOnly) { updatedStatus in
                    continuation.resume(returning: updatedStatus)
                }
            }
        }
        return status
    }

    private func saveDeckImageToGallery(_ image: UIImage) async -> Bool {
        let status = await requestPhotoLibraryAddPermission()
        guard status == .authorized || status == .limited else {
            return false
        }
        return await withCheckedContinuation { continuation in
            PHPhotoLibrary.shared().performChanges({
                PHAssetChangeRequest.creationRequestForAsset(from: image)
            }) { success, _ in
                continuation.resume(returning: success)
            }
        }
    }

    private func loadDeckImages(for deck: SavedDeckState) async -> [Int64: UIImage] {
        let unique = Dictionary(deck.entries.map { ($0.card.printId, $0.effectiveImageUrl) }, uniquingKeysWith: { first, _ in first })
        return await withTaskGroup(of: (Int64, UIImage?).self) { group in
            for (printId, imageURL) in unique {
                group.addTask {
                    guard let url = URL(string: imageURL) else {
                        return (printId, nil)
                    }
                    var request = URLRequest(url: url)
                    request.timeoutInterval = AppConfig.Network.imageRequestTimeoutSeconds
                    guard let (file, response) = try? await URLSession.shared.download(for: request) else {
                        return (printId, nil)
                    }
                    defer { try? FileManager.default.removeItem(at: file) }
                    guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode),
                          let attributes = try? FileManager.default.attributesOfItem(atPath: file.path),
                          let size = attributes[.size] as? NSNumber, size.int64Value <= AppConfig.Network.maxDeckImageDownloadBytes,
                          let source = CGImageSourceCreateWithURL(file as CFURL, nil),
                          let thumbnail = CGImageSourceCreateThumbnailAtIndex(source, 0, [
                              kCGImageSourceCreateThumbnailFromImageAlways: true,
                              kCGImageSourceThumbnailMaxPixelSize: AppConfig.Network.deckGridThumbnailMaxPixelSize,
                              kCGImageSourceCreateThumbnailWithTransform: true,
                          ] as CFDictionary) else {
                        return (printId, nil)
                    }
                    return (printId, UIImage(cgImage: thumbnail))
                }
            }
            var result: [Int64: UIImage] = [:]
            for await (printId, image) in group {
                if let image {
                    result[printId] = image
                }
            }
            return result
        }
    }

    private func buildDeckGridImage(deck: SavedDeckState, images: [Int64: UIImage]) -> UIImage? {
        let entries = deck.entries
        guard !entries.isEmpty, entries.count <= AppConfig.DeckRules.maxSavedDeckEntries else { return nil }

        let oshiEntries = entries.filter { isOshi($0.card) }
        let yellEntries = entries.filter { !isOshi($0.card) && isYell($0.card) }
        // 오시 홀로멤 → 옐 → 홀로멤 → 서포트 순 정렬
        func mainSortOrder(_ card: DeckCardCandidate) -> Int {
            let ct = card.cardType.lowercased()
            if ct.contains("홀로멤") || ct.contains("holomem") || ct.contains("ホロメン") { return 0 }
            return 1 // 서포트
        }
        let mainEntries = entries
            .filter { !isOshi($0.card) && !isYell($0.card) }
            .sorted { mainSortOrder($0.card) < mainSortOrder($1.card) }

        let mainColumns = 5
        let sideColumns = 2
        let cardWidth: CGFloat = 140
        let cardHeight: CGFloat = 196
        let gridSpacing: CGFloat = 12
        let padding: CGFloat = 18
        let sideGap: CGFloat = 16
        let titleHeight: CGFloat = 44
        let sectionLabelHeight: CGFloat = 24
        let sectionSubLabelHeight: CGFloat = 24
        let sectionSpacing: CGFloat = 16
        let separatorHeight: CGFloat = 1
        let minEmptySectionHeight: CGFloat = 36

        let canvasWidth = padding * 2 + CGFloat(mainColumns) * cardWidth + CGFloat(mainColumns - 1) * gridSpacing
        let contentWidth = canvasWidth - padding * 2
        let sideWidth = (contentWidth - sideGap) / 2
        let sideGridWidth = CGFloat(sideColumns) * cardWidth + CGFloat(sideColumns - 1) * gridSpacing
        let sideGridOffset = max(0, (sideWidth - sideGridWidth) / 2)

        let oshiRows = Int(ceil(Double(oshiEntries.count) / Double(sideColumns)))
        let yellRows = Int(ceil(Double(yellEntries.count) / Double(sideColumns)))
        let sideRows = max(oshiRows, yellRows)
        let sideGridHeight = sideRows > 0
            ? CGFloat(sideRows) * cardHeight + CGFloat(max(0, sideRows - 1)) * gridSpacing
            : minEmptySectionHeight

        let mainRows = Int(ceil(Double(mainEntries.count) / Double(mainColumns)))
        let mainGridHeight = mainRows > 0
            ? CGFloat(mainRows) * cardHeight + CGFloat(max(0, mainRows - 1)) * gridSpacing
            : minEmptySectionHeight

        let canvasHeight = padding +
            titleHeight +
            sectionSpacing +
            sectionLabelHeight +
            sectionSubLabelHeight +
            sectionSpacing +
            sideGridHeight +
            sectionSpacing +
            separatorHeight +
            sectionSpacing +
            sectionLabelHeight +
            sectionSpacing +
            mainGridHeight +
            padding
        guard canvasWidth * canvasHeight * 4 <= 32 * 1024 * 1024 else { return nil }
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        format.opaque = true
        let renderer = UIGraphicsImageRenderer(size: CGSize(width: canvasWidth, height: canvasHeight), format: format)

        return renderer.image { context in
            let cg = context.cgContext
            UIColor.white.setFill()
            context.fill(CGRect(x: 0, y: 0, width: canvasWidth, height: canvasHeight))

            let title = deck.title.isEmpty ? "덱" : deck.title
            let titleAttrs: [NSAttributedString.Key: Any] = [
                .font: UIFont.boldSystemFont(ofSize: 28),
                .foregroundColor: UIColor.black,
            ]
            let sectionAttrs: [NSAttributedString.Key: Any] = [
                .font: UIFont.systemFont(ofSize: 20, weight: .bold),
                .foregroundColor: UIColor.black,
            ]
            let subSectionAttrs: [NSAttributedString.Key: Any] = [
                .font: UIFont.systemFont(ofSize: 16, weight: .semibold),
                .foregroundColor: UIColor.darkGray,
            ]
            let emptyAttrs: [NSAttributedString.Key: Any] = [
                .font: UIFont.systemFont(ofSize: 16, weight: .medium),
                .foregroundColor: UIColor.gray,
            ]
            let fallbackAttrs: [NSAttributedString.Key: Any] = [
                .font: UIFont.systemFont(ofSize: 12, weight: .medium),
                .foregroundColor: UIColor.secondaryLabel,
            ]
            let qtyAttrs: [NSAttributedString.Key: Any] = [
                .font: UIFont.boldSystemFont(ofSize: 16),
                .foregroundColor: UIColor.white,
            ]

            func drawCenteredText(_ text: String, in rect: CGRect, attrs: [NSAttributedString.Key: Any]) {
                let textSize = (text as NSString).size(withAttributes: attrs)
                let textRect = CGRect(
                    x: rect.midX - textSize.width / 2,
                    y: rect.midY - textSize.height / 2,
                    width: textSize.width,
                    height: textSize.height
                )
                (text as NSString).draw(in: textRect, withAttributes: attrs)
            }

            func drawCard(_ entry: DeckEntryState, in frame: CGRect) {
                if let image = images[entry.card.printId] {
                    image.draw(in: frame)
                } else {
                    UIColor.secondarySystemFill.setFill()
                    UIBezierPath(roundedRect: frame, cornerRadius: 10).fill()
                    (entry.card.cardNumber as NSString).draw(
                        in: frame.insetBy(dx: 6, dy: 6),
                        withAttributes: fallbackAttrs
                    )
                }

                let qtyText = "\(entry.qty)"
                let qtySize = (qtyText as NSString).size(withAttributes: qtyAttrs)
                let badgeW = max(28, qtySize.width + 14)
                let badgeH: CGFloat = 24
                let badgeRect = CGRect(
                    x: frame.maxX - badgeW - 6,
                    y: frame.minY + 6,
                    width: badgeW,
                    height: badgeH
                )
                UIColor.black.withAlphaComponent(0.8).setFill()
                UIBezierPath(roundedRect: badgeRect, cornerRadius: badgeH / 2).fill()
                let textRect = CGRect(
                    x: badgeRect.midX - qtySize.width / 2,
                    y: badgeRect.midY - qtySize.height / 2,
                    width: qtySize.width,
                    height: qtySize.height
                )
                (qtyText as NSString).draw(in: textRect, withAttributes: qtyAttrs)
            }

            (title as NSString).draw(
                in: CGRect(x: padding, y: padding, width: canvasWidth - padding * 2, height: titleHeight),
                withAttributes: titleAttrs
            )

            let leftSectionX = padding
            let rightSectionX = padding + sideWidth + sideGap
            let splitX = padding + sideWidth + sideGap / 2

            var currentY = padding + titleHeight + sectionSpacing
            let sideLabelTop = currentY

            drawCenteredText(
                "오시",
                in: CGRect(x: leftSectionX, y: currentY, width: sideWidth, height: sectionLabelHeight),
                attrs: sectionAttrs
            )
            drawCenteredText(
                "옐",
                in: CGRect(x: rightSectionX, y: currentY, width: sideWidth, height: sectionLabelHeight),
                attrs: sectionAttrs
            )
            currentY += sectionLabelHeight

            drawCenteredText(
                "오시 카드",
                in: CGRect(x: leftSectionX, y: currentY, width: sideWidth, height: sectionSubLabelHeight),
                attrs: subSectionAttrs
            )
            drawCenteredText(
                "옐 카드",
                in: CGRect(x: rightSectionX, y: currentY, width: sideWidth, height: sectionSubLabelHeight),
                attrs: subSectionAttrs
            )
            currentY += sectionSubLabelHeight + sectionSpacing

            let sideCardsTop = currentY
            if oshiEntries.isEmpty {
                drawCenteredText(
                    "카드 없음",
                    in: CGRect(x: leftSectionX, y: sideCardsTop, width: sideWidth, height: sideGridHeight),
                    attrs: emptyAttrs
                )
            } else {
                for (index, entry) in oshiEntries.enumerated() {
                    let row = index / sideColumns
                    let col = index % sideColumns
                    let x = leftSectionX + sideGridOffset + CGFloat(col) * (cardWidth + gridSpacing)
                    let y = sideCardsTop + CGFloat(row) * (cardHeight + gridSpacing)
                    drawCard(entry, in: CGRect(x: x, y: y, width: cardWidth, height: cardHeight))
                }
            }

            if yellEntries.isEmpty {
                drawCenteredText(
                    "카드 없음",
                    in: CGRect(x: rightSectionX, y: sideCardsTop, width: sideWidth, height: sideGridHeight),
                    attrs: emptyAttrs
                )
            } else {
                for (index, entry) in yellEntries.enumerated() {
                    let row = index / sideColumns
                    let col = index % sideColumns
                    let x = rightSectionX + sideGridOffset + CGFloat(col) * (cardWidth + gridSpacing)
                    let y = sideCardsTop + CGFloat(row) * (cardHeight + gridSpacing)
                    drawCard(entry, in: CGRect(x: x, y: y, width: cardWidth, height: cardHeight))
                }
            }

            let sideBottom = sideCardsTop + sideGridHeight
            cg.setStrokeColor(UIColor(white: 0.82, alpha: 1).cgColor)
            cg.setLineWidth(1)
            cg.move(to: CGPoint(x: splitX, y: sideLabelTop))
            cg.addLine(to: CGPoint(x: splitX, y: sideBottom))
            cg.strokePath()

            currentY = sideBottom + sectionSpacing
            cg.setStrokeColor(UIColor(white: 0.82, alpha: 1).cgColor)
            cg.setLineWidth(separatorHeight)
            cg.move(to: CGPoint(x: padding, y: currentY))
            cg.addLine(to: CGPoint(x: canvasWidth - padding, y: currentY))
            cg.strokePath()

            currentY += sectionSpacing
            ("덱 카드" as NSString).draw(
                in: CGRect(x: padding, y: currentY, width: contentWidth, height: sectionLabelHeight),
                withAttributes: sectionAttrs
            )
            currentY += sectionLabelHeight + sectionSpacing

            if mainEntries.isEmpty {
                drawCenteredText(
                    "카드 없음",
                    in: CGRect(x: padding, y: currentY, width: contentWidth, height: mainGridHeight),
                    attrs: emptyAttrs
                )
            } else {
                for (index, entry) in mainEntries.enumerated() {
                    let row = index / mainColumns
                    let col = index % mainColumns
                    let x = padding + CGFloat(col) * (cardWidth + gridSpacing)
                    let y = currentY + CGFloat(row) * (cardHeight + gridSpacing)
                    drawCard(entry, in: CGRect(x: x, y: y, width: cardWidth, height: cardHeight))
                }
            }
        }
    }

    private func startRenameDeck(_ deck: SavedDeckState) {
        renamingDeckID = deck.id
        renamingDeckTitle = deck.title
    }

    private func commitRenameDeck() {
        guard let id = renamingDeckID else { return }
        let title = renamingDeckTitle.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !title.isEmpty else {
            renamingDeckID = nil
            return
        }
        if let idx = savedDecks.firstIndex(where: { $0.id == id }) {
            let previous = savedDecks
            savedDecks[idx].title = title
            persistSavedDecks(revertingTo: previous)
        }
        renamingDeckID = nil
    }

    private func removeDeck(_ id: UUID) {
        let previous = savedDecks
        let previousEditingID = editingDeckID
        let previousEntries = deckEntries
        let previousTitle = deckTitle
        savedDecks.removeAll { $0.id == id }
        if editingDeckID == id {
            editingDeckID = nil
            deckEntries = []
            deckTitle = "새 덱"
        }
        if !persistSavedDecks(revertingTo: previous) {
            editingDeckID = previousEditingID
            deckEntries = previousEntries
            deckTitle = previousTitle
        }
    }

    var body: some View {
        GeometryReader { geo in
            let metrics = ResponsiveMetrics(size: geo.size)
            ZStack(alignment: .top) {
                Group {
                    if activeTab == .menu {
                        MenuTabView(
                            state: viewModel.state,
                            metrics: metrics,
                            themeMode: selectedThemeModeBinding,
                            preferredLanguage: selectedPreferredLanguageBinding,
                            onBulkImageDownload: {
                                viewModel.onBulkImageDownload()
                            },
                            onManualUpdate: {
                                viewModel.onManualUpdate()
                            }
                        )
                    } else if activeTab == .deck && showingDeckList {
                        deckListLayout(metrics: metrics)
                    } else if activeTab == .deck {
                        deckEditorLayout(metrics: metrics)
                    } else {
                        mobileLayout(metrics: metrics)
                    }
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .safeAreaInset(edge: .bottom, spacing: 0) {
                    if !imageExpanded {
                        liquidGlassBottomBar(metrics: metrics)
                            .overlay(alignment: .top) {
                                if let toast = deckToastMessage ?? viewModel.toastMessage {
                                    Text(toast)
                                        .font(.subheadline.weight(.semibold))
                                        .foregroundColor(.white)
                                        .multilineTextAlignment(.center)
                                        .padding(.horizontal, 16)
                                        .padding(.vertical, 10)
                                        .background(Color.black.opacity(0.88), in: Capsule())
                                        .overlay(
                                            Capsule().stroke(Color.white.opacity(0.16), lineWidth: 1)
                                        )
                                        .shadow(color: .black.opacity(0.28), radius: 10, x: 0, y: 4)
                                        .padding(.horizontal, 20)
                                        .fixedSize(horizontal: false, vertical: true)
                                        .alignmentGuide(.top) { d in d[.bottom] + 13 }
                                        .transition(.opacity.combined(with: .move(edge: .bottom)))
                                        .allowsHitTesting(false)
                                }
                            }
                    }
                }

                if imageExpanded {
                    expandedImageOverlay
                }
            }
            .simultaneousGesture(
                TapGesture().onEnded {
                    dismissKeyboard()
                },
                including: .all
            )
            .fullScreenCover(isPresented: $showingOcrScanner) {
                CardOcrScannerSheet(
                    onMatchOcrText: { rawText, isPhotoPick in
                        await viewModel.matchOcrText(rawText, isPhotoPick: isPhotoPick)
                    },
                    onCardRecognized: { matched in
                        showingOcrScanner = false
                        activeTab = .search
                        showingDeckList = false
                        showingDeckEditor = false
                        searchDropdownOpen = false
                        dismissKeyboard()
                        viewModel.onOcrCardMatched(matched)
                    },
                    onSearchQueryRecognized: { recognizedQuery in
                        showingOcrScanner = false
                        activeTab = .search
                        showingDeckList = false
                        showingDeckEditor = false
                        searchDropdownOpen = true
                        dismissKeyboard()
                        viewModel.onOcrQueryMatched(recognizedQuery)
                    },
                    onDismiss: {
                        showingOcrScanner = false
                    }
                )
            }
            .alert(
                "DB 업데이트",
                isPresented: Binding(
                    get: { viewModel.state.updateDialog != nil },
                    set: { newValue in
                        if !newValue {
                            viewModel.onUpdateDialogDismiss()
                        }
                    }
                ),
                presenting: viewModel.state.updateDialog,
            ) { _ in
                Button("나중에", role: .cancel) {
                    viewModel.onUpdateDialogDismiss()
                }
                Button("업데이트") {
                    viewModel.onUpdateDialogConfirm()
                }
            } message: { dialog in
                Text(
                    "DB 업데이트가 있습니다. 업데이트 하시겠습니까?\n로컬 DB 날짜: \(dialog.localDate ?? "없음")\nGitHub DB 날짜: \(dialog.remoteDate)\(dialog.remoteDigest.map { "\nGitHub DB 식별자: \($0.prefix(8))" } ?? "")"
                )
            }
            .onChange(of: scenePhase) { newPhase in
                if newPhase == .active {
                    viewModel.onAppForegrounded()
                }
            }
            .onReceive(NotificationCenter.default.publisher(for: UIApplication.willEnterForegroundNotification)) { _ in
                viewModel.onAppForegrounded()
            }
            .onChange(of: viewModel.state.detailKoText) { _ in
                refreshDetailLines()
            }
            .onChange(of: viewModel.state.detailJaText) { _ in
                refreshDetailLines()
            }
            .onChange(of: preferredLanguageRawValue) { _ in
                refreshDetailLines()
            }
            .onChange(of: multiWordTags) { tags in
                rebuildTagRegexCache(tags)
                refreshDetailLines()
            }
            .sheet(isPresented: $showingDeckImportSheet) {
                NavigationStack {
                    VStack(alignment: .leading, spacing: 12) {
                        Picker("가져오기 방식", selection: $deckImportMode) {
                            ForEach(DeckImportMode.allCases, id: \.self) { mode in
                                Text(mode.rawValue).tag(mode)
                            }
                        }
                        .pickerStyle(.segmented)

                        Text(
                            deckImportMode == .holoDuel
                            ? "홀로듀얼 덱 코드(Base64)를 붙여넣어 주세요."
                            : "부시나비 URL 또는 코드를 붙여넣어 주세요.\n예: 6ADJR (URL 전체 입력 불필요)"
                        )
                            .font(.subheadline)
                            .foregroundColor(.secondary)

                        TextEditor(text: $deckImportText)
                            .font(.system(.footnote, design: .monospaced))
                            .frame(maxWidth: .infinity, maxHeight: .infinity)
                            .padding(8)
                            .overlay(
                                RoundedRectangle(cornerRadius: 8)
                                    .stroke(Color.secondary.opacity(0.35), lineWidth: 1)
                            )

                        VStack(alignment: .leading, spacing: 4) {
                            Text(deckImportMode == .holoDuel ? "변환 대상 부시나비 서버" : "부시나비 서버 (URL 입력 시 자동 감지)")
                                .font(.caption)
                                .foregroundColor(.secondary)
                            Picker("부시나비 서버", selection: $selectedBushiServer) {
                                Text("일본").tag(DeckCodeConverter.BushiServer.japan)
                                Text("글로벌(일판)").tag(DeckCodeConverter.BushiServer.globalJp)
                                Text("글로벌(영판)").tag(DeckCodeConverter.BushiServer.globalEn)
                            }
                            .pickerStyle(.segmented)
                        }

                        Button(
                            deckImportMode == .holoDuel
                            ? "부시나비 코드로 변환"
                            : "홀로듀얼 코드로 변환"
                        ) {
                            convertDeckCodeFromText()
                        }
                        .buttonStyle(.borderedProminent)
                    }
                    .padding(14)
                    .navigationTitle("덱 가져오기")
                    .navigationBarTitleDisplayMode(.inline)
                    .toolbar {
                        ToolbarItem(placement: .cancellationAction) {
                            Button("취소") {
                                showingDeckImportSheet = false
                            }
                        }
                        ToolbarItem(placement: .confirmationAction) {
                            Button("가져오기") {
                                importDeckLibraryFromText()
                            }
                        }
                    }
                }
            }
            .confirmationDialog(
                "부시나비 서버 선택",
                isPresented: Binding(
                    get: { bushiExportTargetDeck != nil },
                    set: { if !$0 { bushiExportTargetDeck = nil } }
                ),
                titleVisibility: .visible
            ) {
                if let targetDeck = bushiExportTargetDeck {
                    ForEach(DeckCodeConverter.BushiServer.allCases) { server in
                        Button("\(server.label) (\(server.subtitle))") {
                            selectedBushiServer = server
                            bushiExportTargetDeck = nil
                            exportBushiroadCodeToClipboard(targetDeck, server: server)
                        }
                    }
                }
                Button("취소", role: .cancel) {
                    bushiExportTargetDeck = nil
                }
            } message: {
                Text("내보낼 부시나비(DeckLog) 서버를 선택해 주세요.")
            }
            .sheet(item: $exportFileItem) { item in
                ActivityShareSheet(activityItems: [item.url])
            }
            // 레어리티 선택 시트
            .sheet(item: $pendingCardForRarity) { card in
                RarityPickerSheet(
                    card: card,
                    currentRarity: pendingRarityChangeEntryId.flatMap { eid in
                        deckEntries.first(where: { $0.id == eid })?.selectedRarity
                    } ?? card.selectableIllustrations.first?.rarity ?? "",
                    onSelect: { rarity in
                        if let eid = pendingRarityChangeEntryId {
                            changeEntryRarity(entryId: eid, rarity: rarity)
                        } else {
                            addCardToDeckWithRarity(card, rarity: rarity)
                        }
                    },
                    onCancel: {
                        pendingCardForRarity = nil
                        pendingRarityChangeEntryId = nil
                    }
                )
                .presentationDetents([.medium])
            }
            .alert(
                "덱 이름 수정",
                isPresented: Binding(
                    get: { renamingDeckID != nil },
                    set: { newValue in
                        if !newValue {
                            renamingDeckID = nil
                        }
                    }
                )
            ) {
                TextField("덱 이름", text: $renamingDeckTitle)
                Button("취소", role: .cancel) {
                    renamingDeckID = nil
                }
                Button("저장") {
                    commitRenameDeck()
                }
            } message: {
                Text("변경할 덱 이름을 입력하세요.")
            }
            .animation(.easeInOut(duration: 0.2), value: viewModel.toastMessage)
            .animation(.easeInOut(duration: 0.2), value: deckToastMessage)
            .task {
                multiWordTags = await viewModel.loadMultiWordTags()
                await loadSavedDecks()
            }
            .preferredColorScheme(selectedThemeMode.colorScheme)
        }
    }

    private var selectedThemeMode: AppThemeMode {
        AppThemeMode(rawValue: themeModeRawValue) ?? .system
    }

    private var selectedThemeModeBinding: Binding<AppThemeMode> {
        Binding(
            get: { selectedThemeMode },
            set: { themeModeRawValue = $0.rawValue }
        )
    }

    private var selectedPreferredLanguage: PreferredLanguage {
        PreferredLanguage(rawValue: preferredLanguageRawValue) ?? .defaultFromSystem
    }

    private var selectedPreferredLanguageBinding: Binding<PreferredLanguage> {
        Binding(
            get: { selectedPreferredLanguage },
            set: { preferredLanguageRawValue = $0.rawValue }
        )
    }

    private func resetDetailExpansion() {
        let hasKo = !cachedKoLines.isEmpty
        let hasJa = !cachedJaLines.isEmpty

        guard hasKo || hasJa else {
            koExpanded = false
            jaExpanded = false
            return
        }

        if hasKo && hasJa {
            koExpanded = selectedPreferredLanguage == .korean
            jaExpanded = selectedPreferredLanguage == .japanese
        } else {
            koExpanded = hasKo
            jaExpanded = hasJa
        }
    }

    private func refreshDetailLines() {
        let koText = viewModel.state.detailKoText
        let jaText = viewModel.state.detailJaText
        let lang = selectedPreferredLanguage
        let tags = multiWordTags
        let key = "\(koText.hashValue)|\(jaText.hashValue)|\(lang.rawValue)|\(tags.count)"
        guard key != cachedDetailKey else { return }
        cachedDetailKey = key

        // Capture value-type copy of self so computation runs off main thread safely
        let snapshot = self
        Task.detached(priority: .userInitiated) {
            let ko = snapshot.splitDetailLines(koText, language: .korean)
            let ja = snapshot.splitDetailLines(jaText, language: .japanese)
            await MainActor.run {
                self.cachedKoLines = ko
                self.cachedJaLines = ja
                self.resetDetailExpansion()
            }
        }
    }

    private func rebuildTagRegexCache(_ tags: [String]) {
        var parts: [String] = tags.map { NSRegularExpression.escapedPattern(for: $0) }
        for pat in Self.koMwTagPatterns {
            parts.append(pat)
        }
        parts.append("#[^\\s#]+")
        let pattern = parts.joined(separator: "|")
        let base = (try? NSRegularExpression(pattern: pattern)) ?? tagTokenRegex
        let highlightPattern = "\(pattern)|블룸 이펙트|ブルームエフェクト"
        let highlight = (try? NSRegularExpression(pattern: highlightPattern)) ?? base
        cachedTagRegex = base
        cachedHighlightRegex = highlight
    }

    private func recordRecentCard(printId: Int64) {
        guard let matched = viewModel.state.results.first(where: { $0.printId == printId }) else { return }
        recentCards.removeAll { $0.printId == printId }
        recentCards.insert(matched, at: 0)
        if recentCards.count > 8 {
            recentCards.removeLast(recentCards.count - 8)
        }
    }

    private func pickCard(_ printId: Int64) {
        searchDropdownOpen = false
        dismissKeyboard()
        recordRecentCard(printId: printId)
        viewModel.onSelectPrint(printId)
    }

    private func displayName(for row: PrintRow) -> String {
        switch selectedPreferredLanguage {
        case .korean:
            let k = DatabaseRepository.cleanDisplayName(row.nameKo)
            return k.isEmpty ? (row.nameJa.isEmpty ? "(이름 없음)" : row.nameJa) : k
        case .japanese:
            return row.nameJa.isEmpty ? (row.nameKo.isEmpty ? "(이름 없음)" : DatabaseRepository.cleanDisplayName(row.nameKo)) : row.nameJa
        }
    }

    private func mobileLayout(metrics: ResponsiveMetrics) -> some View {
        let selectedRow = viewModel.state.results.first(where: { $0.printId == viewModel.state.selectedPrintId })
            ?? recentCards.first(where: { $0.printId == viewModel.state.selectedPrintId })
        let heroName = selectedRow.map(displayName(for:)) ?? viewModel.state.selectedCardNumber
        let hasSearchArea = !viewModel.state.searchQuery.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || !viewModel.state.results.isEmpty
        let showListOnly = viewModel.state.selectedPrintId == nil && hasSearchArea

        let hasUpdateStatus = viewModel.state.updateRunning
            || (viewModel.state.updateStatusError && !viewModel.state.updateStatus.isEmpty)
            || !(viewModel.state.persistentMessage ?? "").isEmpty

        return VStack(spacing: 0) {
            // 항시 상단 고정 검색 헤더 (안드로이드 CompactInputField와 동일 모양 + 우측 끝 카메라 뷰파인더 OCR 버튼)
            VStack(alignment: .leading, spacing: metrics.sectionSpacing) {
                HStack(spacing: 6) {
                    Image(systemName: "magnifyingglass")
                        .font(.system(size: 16))
                        .foregroundColor(.secondary)
                    TextField(
                        "카드번호 / 이름 / 태그 검색",
                        text: Binding(
                            get: { viewModel.state.searchQuery },
                            set: { next in
                                viewModel.onSearchQueryChanged(next)
                                searchDropdownOpen = !next.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                            }
                        )
                    )
                    .textFieldStyle(.plain)
                    .disabled(viewModel.state.updateRunning)

                    if !viewModel.state.searchQuery.isEmpty {
                        Button {
                            searchDropdownOpen = false
                            viewModel.onSearchQueryChanged("")
                        } label: {
                            Image(systemName: "xmark.circle.fill")
                                .font(.system(size: 15))
                                .foregroundColor(.secondary)
                        }
                        .buttonStyle(.plain)
                    }

                    Divider()
                        .frame(height: 18)
                        .padding(.horizontal, 2)

                    Button {
                        dismissKeyboard()
                        showingOcrScanner = true
                    } label: {
                        Image(systemName: "camera.viewfinder")
                            .font(.system(size: 18, weight: .semibold))
                            .foregroundColor(AndroidPalette.primary)
                            .frame(width: 30, height: 28)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("카드 OCR 스캔")
                    .disabled(viewModel.state.updateRunning)
                }
                .padding(.horizontal, 12)
                .frame(height: metrics.inputHeight)
                .background(Color(.secondarySystemBackground), in: Capsule())
                .overlay(Capsule().stroke(Color(.separator), lineWidth: 1))

                // 검색 모드 + 목록 드롭다운 토글
                HStack(spacing: 6) {
                    ForEach([(SearchMode.partial, "일부 일치"), (SearchMode.exact, "정확 일치")], id: \.1) { mode, label in
                        let selected = viewModel.state.searchMode == mode
                        Button {
                            viewModel.onSearchModeChanged(mode)
                            if !viewModel.state.searchQuery.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                                searchDropdownOpen = true
                            }
                        } label: {
                            Text(label)
                                .font(.footnote.weight(selected ? .bold : .medium))
                                .foregroundColor(selected ? AndroidPalette.onPrimaryContainer : AndroidPalette.onSurfaceVariant)
                                .padding(.horizontal, metrics.searchModeChipHorizontalPadding)
                                .padding(.vertical, metrics.searchModeChipVerticalPadding)
                                .background(selected ? AndroidPalette.primaryContainer : Color(.secondarySystemBackground), in: Capsule())
                                .overlay(Capsule().stroke(selected ? AndroidPalette.primary : Color(.separator), lineWidth: 1))
                        }
                        .buttonStyle(.plain)
                        .disabled(viewModel.state.updateRunning)
                    }

                    Spacer()

                    if !viewModel.state.results.isEmpty || !viewModel.state.searchQuery.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                        Button {
                            searchDropdownOpen.toggle()
                        } label: {
                            HStack(spacing: 3) {
                                Text(searchDropdownOpen ? "목록 접기 (\(viewModel.state.results.count))" : "목록 펼침 (\(viewModel.state.results.count))")
                                    .font(.caption.weight(.semibold))
                                Image(systemName: searchDropdownOpen ? "chevron.up" : "chevron.down")
                                    .font(.caption2)
                            }
                            .foregroundColor(AndroidPalette.primary)
                            .padding(.horizontal, 10)
                            .padding(.vertical, 4)
                            .background(AndroidPalette.primary.opacity(0.14), in: Capsule())
                            .overlay(Capsule().stroke(AndroidPalette.primary.opacity(0.40), lineWidth: 1))
                        }
                        .buttonStyle(.plain)
                    }
                }

                if hasUpdateStatus {
                    updateStatusBlock
                }
            }
            .padding(.horizontal, metrics.screenPadding)
            .padding(.top, metrics.sectionSpacing)
            .padding(.bottom, metrics.sectionSpacing)

            // 본문: 검색 시에는 목록만 노출하고, 목록에서 카드를 선택해야 상세가 표시됩니다.
            VStack(spacing: metrics.sectionSpacing) {
                if hasSearchArea {
                    VStack(alignment: .leading, spacing: 6) {
                        HStack {
                            Text("검색 목록 (\(viewModel.state.results.count)건)")
                                .font(.caption.weight(.bold))
                            Spacer()
                            Button {
                                searchDropdownOpen.toggle()
                            } label: {
                                HStack(spacing: 3) {
                                    Text(searchDropdownOpen ? "접기" : "펼침")
                                        .font(.caption.weight(.bold))
                                    Image(systemName: searchDropdownOpen ? "chevron.up" : "chevron.down")
                                        .font(.caption2)
                                }
                                .foregroundColor(AndroidPalette.primary)
                                .padding(.horizontal, 10)
                                .padding(.vertical, 4)
                                .background(AndroidPalette.primary.opacity(0.16), in: RoundedRectangle(cornerRadius: 8, style: .continuous))
                                .overlay(RoundedRectangle(cornerRadius: 8, style: .continuous).stroke(AndroidPalette.primary.opacity(0.45), lineWidth: 1))
                            }
                            .buttonStyle(.plain)
                        }
                        .contentShape(Rectangle())
                        .onTapGesture {
                            searchDropdownOpen.toggle()
                        }

                        if searchDropdownOpen {
                            if viewModel.state.results.isEmpty {
                                Text(viewModel.state.searchMode == .exact ? "정확 일치 검색 결과가 없습니다." : "검색 결과가 없습니다.")
                                    .font(.footnote)
                                    .foregroundColor(.secondary)
                                    .padding(.vertical, 8)
                            } else {
                                resultsList
                                    .frame(maxWidth: .infinity, maxHeight: showListOnly ? .infinity : metrics.searchDropdownMaxHeight, alignment: .top)
                            }
                        }
                    }
                    .padding(8)
                    .background(Color(.secondarySystemBackground).opacity(0.65), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                    .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(Color(.separator), lineWidth: 1))
                    .padding(.horizontal, metrics.screenPadding)

                    if showListOnly && searchDropdownOpen && viewModel.state.results.isEmpty {
                        Spacer(minLength: 0)
                    }
                }

                if !showListOnly {
                    ScrollView {
                        VStack(alignment: .leading, spacing: 10) {
                            if viewModel.state.selectedPrintId == nil {
                                panel(height: nil) {
                                    Text("상단 검색창에서 카드번호·이름·태그를 검색하세요.")
                                        .font(.subheadline)
                                        .foregroundColor(.secondary)
                                        .frame(maxWidth: .infinity, alignment: .leading)
                                }
                            } else {
                                if viewModel.state.imageCollapsed {
                                    panel(height: nil) {
                                        HStack(alignment: .top, spacing: 8) {
                                            VStack(alignment: .leading, spacing: 4) {
                                                if !viewModel.state.selectedCardNumber.isEmpty {
                                                    Text(viewModel.state.selectedCardNumber)
                                                        .font(.caption.weight(.semibold))
                                                        .foregroundColor(AndroidPalette.onSecondaryContainer)
                                                        .padding(.horizontal, 8)
                                                        .padding(.vertical, 3)
                                                        .background(AndroidPalette.secondaryContainer, in: RoundedRectangle(cornerRadius: 8))
                                                }
                                                Text(heroName)
                                                    .font(.subheadline.weight(.bold))
                                                    .lineLimit(1)
                                            }
                                            Spacer()
                                            ModernActionButton("펼치기", compact: true) {
                                                viewModel.onToggleImagePanel()
                                            }
                                        }
                                    }
                                } else {
                                    panel(height: nil) {
                                        HStack(alignment: .top, spacing: 12) {
                                            imagePanel
                                                .frame(width: metrics.detailImageWidth, height: metrics.detailImageHeight)
                                                .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))

                                            VStack(alignment: .leading, spacing: 10) {
                                                HStack(alignment: .top, spacing: 8) {
                                                    if !viewModel.state.selectedCardNumber.isEmpty {
                                                        Text(viewModel.state.selectedCardNumber)
                                                            .font(.caption.weight(.semibold))
                                                            .foregroundColor(AndroidPalette.onSecondaryContainer)
                                                            .padding(.horizontal, 8)
                                                            .padding(.vertical, 3)
                                                            .background(AndroidPalette.secondaryContainer, in: RoundedRectangle(cornerRadius: 8))
                                                    }
                                                    Spacer()
                                                    ModernActionButton("접기", compact: true) {
                                                        viewModel.onToggleImagePanel()
                                                    }
                                                }
                                                Text(heroName)
                                                    .font(.headline)
                                                    .lineLimit(2)

                                                searchRaritySelector
                                            }
                                            .frame(maxWidth: .infinity, alignment: .leading)
                                        }
                                    }
                                }

                                Text("카드 효과")
                                    .font(.headline)
                                panel(height: nil) {
                                    detailPanel(scrollable: false)
                                }
                            }
                        }
                        .padding(.horizontal, metrics.screenPadding)
                        .padding(.bottom, metrics.sectionSpacing)
                    }
                } else if !searchDropdownOpen {
                    panel(height: nil) {
                        Text("목록을 펼쳐 카드를 선택하면 상세 정보가 표시됩니다.")
                            .font(.subheadline)
                            .foregroundColor(.secondary)
                            .frame(maxWidth: .infinity, alignment: .leading)
                    }
                    .padding(.horizontal, metrics.screenPadding)
                    Spacer(minLength: 0)
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .onChange(of: viewModel.state.selectedPrintId) { newId in
                if let newId {
                    recordRecentCard(printId: newId)
                }
            }


        }
    }

    private var updateStatusBlock: some View {
        VStack(alignment: .leading, spacing: 8) {
            if viewModel.state.updateRunning || (viewModel.state.updateStatusError && !viewModel.state.updateStatus.isEmpty) {
                Text(viewModel.state.updateStatus.isEmpty ? "작업 중..." : viewModel.state.updateStatus)
                    .font(.footnote)
                    .foregroundColor(viewModel.state.updateStatusError ? .red : AndroidPalette.primary)
            }

            if let message = viewModel.state.persistentMessage, !message.isEmpty {
                Text(message)
                    .font(.footnote)
                    .foregroundColor(.red)
                    .padding(.horizontal, 12)
                    .padding(.vertical, 10)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(Color.red.opacity(0.13), in: RoundedRectangle(cornerRadius: 12))
            }
        }
    }

    private var resultsList: some View {
        Group {
            if viewModel.state.results.isEmpty {
                Text("검색 결과가 없습니다.")
                    .foregroundColor(.secondary)
                    .frame(maxWidth: .infinity, alignment: .leading)
            } else {
                ScrollView {
                    LazyVStack(alignment: .leading, spacing: 4) {
                        ForEach(viewModel.state.results) { row in
                            let isSelected = viewModel.state.selectedPrintId == row.printId
                            let displayName: String = {
                                switch selectedPreferredLanguage {
                                case .korean:
                                    let k = DatabaseRepository.cleanDisplayName(row.nameKo)
                                    return k.isEmpty ? (row.nameJa.isEmpty ? "(이름 없음)" : row.nameJa) : k
                                case .japanese:
                                    return row.nameJa.isEmpty ? (row.nameKo.isEmpty ? "(이름 없음)" : DatabaseRepository.cleanDisplayName(row.nameKo)) : row.nameJa
                                }
                            }()
                            HStack(spacing: 0) {
                                Rectangle()
                                    .fill(isSelected ? AndroidPalette.primary : Color.clear)
                                    .frame(width: 3)
                                    .clipShape(UnevenRoundedRectangle(topLeadingRadius: 8, bottomLeadingRadius: 8))
                                HStack(spacing: 6) {
                                    if !row.cardNumber.isEmpty {
                                        Text(row.cardNumber)
                                            .font(.caption2)
                                            .foregroundColor(AndroidPalette.onSecondaryContainer)
                                            .padding(.horizontal, 6)
                                            .padding(.vertical, 2)
                                            .background(AndroidPalette.secondaryContainer, in: RoundedRectangle(cornerRadius: 8))
                                    }
                                    Text(displayName)
                                        .font(.body)
                                        .fontWeight(isSelected ? .semibold : .regular)
                                        .lineLimit(1)
                                        .frame(maxWidth: .infinity, alignment: .leading)
                                }
                                .padding(.horizontal, 8)
                                .padding(.vertical, 9)
                            }
                            .background(isSelected ? AndroidPalette.secondaryContainer : Color.clear, in: RoundedRectangle(cornerRadius: 8))
                            .contentShape(Rectangle())
                            .onTapGesture { pickCard(row.printId) }
                        }
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                }
                // 내부 ScrollView 스크롤이 외부 ScrollView(전체 페이지)로 전파되는 것을 방지
                .simultaneousGesture(DragGesture(), including: .all)
            }
        }
    }

    private var imagePanel: some View {
        cardImageContent
            .contentShape(Rectangle())
            .onTapGesture { imageExpanded = true }
            .simultaneousGesture(raritySwipeGesture)
    }

    private var expandedImageOverlay: some View {
        ZStack {
            Color.black.opacity(0.92)
                .ignoresSafeArea()

            cardImageContent
                .padding(16)
                .contentShape(Rectangle())
                .onTapGesture { imageExpanded = false }
                .simultaneousGesture(raritySwipeGesture)
        }
        .zIndex(10)
    }

    private var raritySwipeGesture: some Gesture {
        DragGesture(minimumDistance: 24)
            .onEnded { value in
                if value.translation.width <= -48 {
                    selectAdjacentIllustration(direction: 1)
                } else if value.translation.width >= 48 {
                    selectAdjacentIllustration(direction: -1)
                }
            }
    }

    private func selectAdjacentIllustration(direction: Int) {
        let options = viewModel.state.selectedIllustrations
        guard options.count > 1, direction != 0 else { return }
        let currentIndex = options.firstIndex { $0.rarity == viewModel.state.selectedRarity } ?? 0
        let nextIndex = (currentIndex + direction).positiveModulo(options.count)
        let option = options[nextIndex]
        let imageURL = option.imageUrl.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? viewModel.state.selectedImageUrl : option.imageUrl
        viewModel.onSelectIllustration(rarity: option.rarity, imageURL: imageURL)
    }

    @ViewBuilder
    private var cardImageContent: some View {
        switch viewModel.state.imageState {
        case .loading:
            VStack(spacing: 8) {
                ProgressView()
                Text("이미지 로딩 중...")
                    .font(.footnote)
                    .foregroundColor(.secondary)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)

        case .local(let url):
            AsyncImage(url: url) { phase in
                imagePhaseView(phase)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)

        case .remote(let url):
            AsyncImage(url: url) { phase in
                imagePhaseView(phase)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)

        case .placeholder(let message):
            placeholder(message: message, error: false)

        case .error(let message):
            placeholder(message: message, error: true)
        }
    }

    @ViewBuilder
    private var searchRaritySelector: some View {
        let options = viewModel.state.selectedIllustrations
        if options.count > 1 {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(options) { option in
                        let selected = option.rarity == viewModel.state.selectedRarity
                        Button {
                            let imageURL = option.imageUrl.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? viewModel.state.selectedImageUrl : option.imageUrl
                            viewModel.onSelectIllustration(rarity: option.rarity, imageURL: imageURL)
                        } label: {
                            Text(option.rarity)
                                .font(.subheadline.weight(selected ? .bold : .medium))
                                .padding(.horizontal, 14)
                                .padding(.vertical, 7)
                                .background(
                                    selected ? Color.accentColor.opacity(0.22) : Color(.secondarySystemBackground),
                                    in: RoundedRectangle(cornerRadius: 10, style: .continuous)
                                )
                                .overlay(
                                    RoundedRectangle(cornerRadius: 10, style: .continuous)
                                        .stroke(selected ? Color.accentColor : Color(.separator), lineWidth: selected ? 1.5 : 1)
                                )
                                .foregroundColor(selected ? .accentColor : .primary)
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
        }
    }

    private func detailPanel(scrollable: Bool) -> some View {
        let koLines = cachedKoLines
        let jaLines = cachedJaLines

        return Group {
            if scrollable {
                ScrollView {
                    detailLinesView(koLines: koLines, jaLines: jaLines)
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
            } else {
                detailLinesView(koLines: koLines, jaLines: jaLines)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
        }
    }

    private func detailLinesView(koLines: [String], jaLines: [String]) -> some View {
        let hasKo = !koLines.isEmpty
        let hasJa = !jaLines.isEmpty

        return VStack(alignment: .leading, spacing: 6) {
            if !hasKo && !hasJa {
                if viewModel.state.detailLoading {
                    HStack(spacing: 8) {
                        ProgressView()
                            .controlSize(.small)
                        Text("(본문 로딩 중...)")
                            .foregroundColor(.secondary)
                    }
                } else {
                    Text("(본문 없음)")
                }
            } else if hasKo && hasJa {
                detailSection(title: "한국어", lines: koLines, expanded: $koExpanded)
                detailSection(title: "일본어", lines: jaLines, expanded: $jaExpanded)
            } else if hasKo {
                sectionChip("한국어")
                ForEach(Array(koLines.enumerated()), id: \.offset) { item in
                    detailLine(item.element)
                }
            } else {
                sectionChip("일본어")
                ForEach(Array(jaLines.enumerated()), id: \.offset) { item in
                    detailLine(item.element)
                }
            }
        }
    }

    private func splitDetailLines(_ text: String, language: DetailTextLanguage) -> [String] {
        let payload: String
        switch language {
        case .korean:
            payload = prettifyKoDetailText(text)
        case .japanese:
            payload = prettifyJaDetailText(text)
        }

        let lines = payload
            .split(whereSeparator: { $0.isNewline })
            .map { sanitizeDetailLine(String($0)) }
            .map(normalizeInlineWhitespace)
            .filter { !$0.isEmpty }

        return mergeBrokenTagLines(lines)
    }

    private func mergeBrokenTagLines(_ lines: [String]) -> [String] {
        var output: [String] = []
        var index = 0

        while index < lines.count {
            let line = lines[index].trimmingCharacters(in: .whitespacesAndNewlines)
            if line == "태그" || line == "タグ" {
                var tags: [String] = []
                var cursor = index

                while cursor < lines.count {
                    let current = lines[cursor].trimmingCharacters(in: .whitespacesAndNewlines)
                    if current == line,
                       cursor + 1 < lines.count,
                       lines[cursor + 1].trimmingCharacters(in: .whitespacesAndNewlines).hasPrefix("#") {
                        tags.append(lines[cursor + 1].trimmingCharacters(in: .whitespacesAndNewlines))
                        cursor += 2
                        continue
                    }
                    if current.hasPrefix("#") {
                        tags.append(current)
                        cursor += 1
                        continue
                    }
                    break
                }

                if !tags.isEmpty {
                    output.append("\(line) \(tags.joined(separator: " "))")
                    index = cursor
                    continue
                }
            }

            output.append(lines[index])
            index += 1
        }

        return output
    }

    private func sanitizeDetailLine(_ line: String) -> String {
        let noHtml = line.replacingOccurrences(of: htmlTagPattern, with: " ", options: .regularExpression)
        let noWidth = noHtml.replacingOccurrences(of: widthArtifactPattern, with: " ", options: .regularExpression)
        let trimmed = noWidth.trimmingCharacters(in: .whitespacesAndNewlines)
        let fullRange = NSRange(location: 0, length: trimmed.utf16.count)
        if !trimmed.isEmpty, let match = detailPrefixRegex.firstMatch(in: trimmed, range: fullRange), match.range.location == 0, match.range.length == fullRange.length {
            return trimmed
        }
        let range = NSRange(location: 0, length: trimmed.utf16.count)
        return detailPrefixRegex.stringByReplacingMatches(in: trimmed, range: range, withTemplate: "")
            .trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private func prettifyKoDetailText(_ text: String) -> String {
        return prettifyDetailText(
            text,
            replacements: koDetailReplacements,
            sectionMarkerRegex: koSectionMarkerRegex,
            lineBreakRules: koLineBreakRules,
            sectionBreakOnceLabels: ["블룸 이펙트"],
            tagLabel: "태그",
            metadataTokens: koMetadataTokenSet,
            stripJapaneseCharacters: true,
            multiWordTags: multiWordTags
        )
    }

    private func prettifyJaDetailText(_ text: String) -> String {
        return prettifyDetailText(
            text,
            replacements: jaDetailReplacements,
            sectionMarkerRegex: jaSectionMarkerRegex,
            lineBreakRules: jaLineBreakRules,
            sectionBreakOnceLabels: ["ブルームエフェクト"],
            tagLabel: "タグ",
            metadataTokens: jaMetadataTokenSet,
            multiWordTags: multiWordTags
        )
    }

    private func prettifyDetailText(
        _ text: String,
        replacements: [(String, String)],
        sectionMarkerRegex: NSRegularExpression,
        lineBreakRules: [(String, String)],
        sectionBreakOnceLabels: [String],
        tagLabel: String,
        metadataTokens: Set<String>,
        stripJapaneseCharacters: Bool = false,
        multiWordTags: [String] = []
    ) -> String {
        var normalized = text.trimmingCharacters(in: .whitespacesAndNewlines)
        if normalized.isEmpty {
            return ""
        }

        for (before, after) in replacements {
            normalized = normalized.replacingOccurrences(of: before, with: after)
        }
        if stripJapaneseCharacters {
            normalized = normalized.replacingOccurrences(of: japaneseCharPattern, with: " ", options: .regularExpression)
        }
        normalized = normalized.replacingOccurrences(of: "(?<!^)(?<!\\n)\\s*■\\s*", with: "\n■", options: .regularExpression)

        var lines = normalized
            .split(whereSeparator: { $0.isNewline })
            .map { normalizeInlineWhitespace(String($0)) }
            .filter { !$0.isEmpty }

        if lines.count <= 2 {
            var merged = normalizeInlineWhitespace(lines.joined(separator: " "))
            if let markerRange = firstSectionRange(in: merged, regex: sectionMarkerRegex), markerRange.lowerBound > merged.startIndex {
                let markerChar = merged[markerRange.lowerBound]
                if markerChar != "#" && !merged.hasPrefix("■") && !merged.hasPrefix("◆") && !matchesDetailPrefix(merged) {
                    merged = String(merged[markerRange.lowerBound...])
                }
            }

            merged = protectMultiWordTags(merged, tags: multiWordTags)
            for label in sectionBreakOnceLabels {
                merged = insertSectionBreakOnce(merged, label: label)
            }
            for (pattern, replacement) in lineBreakRules {
                merged = merged.replacingOccurrences(of: pattern, with: replacement, options: .regularExpression)
            }
            merged = restoreMultiWordTags(merged)

            lines = merged
                .split(whereSeparator: { $0.isNewline })
                .map { normalizeInlineWhitespace(String($0)) }
                .filter { !$0.isEmpty }
        }

        let expanded = lines

        let markerIndex = expanded.firstIndex(where: { splitSectionLabel($0) != nil })
        let hasLeadingBullet = (markerIndex ?? 0) > 0 && expanded.prefix(markerIndex ?? 0).contains(where: { $0.hasPrefix("■") || $0.hasPrefix("◆") })
        let trimmed = (markerIndex != nil && !hasLeadingBullet) ? Array(expanded[markerIndex!...]) : expanded
        let filtered = trimmed.filter { !isNoiseMetadataLine($0, metadataTokens: metadataTokens) }

        var result: [String] = []
        for line in filtered {
            if isStandaloneTagMetadataLine(line) {
                if result.last != tagLabel {
                    result.append(tagLabel)
                }
                result.append(normalizeTagLine(line))
                continue
            }
            if line == tagLabel, result.last == tagLabel {
                continue
            }
            if result.last == line, sectionLabels.contains(line) {
                continue
            }
            result.append(line)
        }

        return result.joined(separator: "\n")
    }

    private func detailSection(title: String, lines: [String], expanded: Binding<Bool>) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack {
                sectionChip(title)
                Spacer()
                Button(expanded.wrappedValue ? "접기" : "펼치기") {
                    expanded.wrappedValue.toggle()
                }
                .buttonStyle(.plain)
                .foregroundColor(AndroidPalette.primary)
                .font(.caption.weight(.semibold))
            }
            if expanded.wrappedValue {
                ForEach(Array(lines.enumerated()), id: \.offset) { item in
                    detailLine(item.element)
                }
            }
        }
    }

    @ViewBuilder
    private func imagePhaseView(_ phase: AsyncImagePhase) -> some View {
        switch phase {
        case .success(let image):
            image
                .resizable()
                .scaledToFit()
                .frame(maxWidth: .infinity, maxHeight: .infinity)
        case .failure:
            placeholder(message: "이미지 로딩 실패", error: true)
        case .empty:
            ProgressView()
        @unknown default:
            placeholder(message: "이미지 없음", error: false)
        }
    }

    @ViewBuilder
    private func remotePhaseView(_ phase: AsyncImagePhase) -> some View {
        switch phase {
        case .success(let image):
            image
                .resizable()
                .scaledToFill()
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .clipped()
                .cornerRadius(6)
        case .failure:
            RoundedRectangle(cornerRadius: 6)
                .fill(Color.secondary.opacity(0.12))
                .overlay(
                    Image(systemName: "exclamationmark.triangle")
                        .font(.caption)
                        .foregroundColor(.secondary)
                )
        case .empty:
            RoundedRectangle(cornerRadius: 6)
                .fill(Color.secondary.opacity(0.1))
                .overlay(ProgressView().controlSize(.small))
        @unknown default:
            RoundedRectangle(cornerRadius: 6)
                .fill(Color.secondary.opacity(0.1))
        }
    }

    private func placeholder(message: String, error: Bool) -> some View {
        VStack(spacing: 8) {
            Image(systemName: error ? "photo.badge.exclamationmark" : "photo")
                .font(.system(size: 28))
                .foregroundColor(.secondary)
            Text(message)
                .font(.footnote)
                .foregroundColor(.secondary)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    private func detailLine(_ line: String) -> AnyView {
        if let (label, rest) = splitSectionLabel(line) {
            if rest.isEmpty {
                return AnyView(sectionChip(label))
            }
            return AnyView(
                VStack(alignment: .leading, spacing: 4) {
                    sectionChip(label)
                    highlightedTagText(rest)
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
            )
        }

        if line.hasPrefix("#") {
            return AnyView(
                tagStyledText(line)
                    .frame(maxWidth: .infinity, alignment: .leading)
            )
        }

        return AnyView(
            highlightedTagText(line)
                .frame(maxWidth: .infinity, alignment: .leading)
        )
    }

    private func highlightedTagText(_ text: String) -> Text {
        let regex = cachedHighlightRegex

        let ns = text as NSString
        let matches = regex.matches(in: text, range: NSRange(location: 0, length: ns.length))
        if matches.isEmpty {
            return Text(text)
        }

        var result = Text("")
        var cursor = 0
        for match in matches {
            if match.range.location > cursor {
                let plain = ns.substring(with: NSRange(location: cursor, length: match.range.location - cursor))
                result = result + Text(plain)
            }
            let tag = ns.substring(with: match.range)
            result = result + Text(tag).foregroundColor(.blue).fontWeight(.semibold)
            cursor = match.range.location + match.range.length
        }
        if cursor < ns.length {
            let tail = ns.substring(with: NSRange(location: cursor, length: ns.length - cursor))
            result = result + Text(tail)
        }
        return result
    }

    private func insertSectionBreakOnce(_ text: String, label: String) -> String {
        let escaped = NSRegularExpression.escapedPattern(for: label)
        guard let regex = try? NSRegularExpression(pattern: "\\s*\(escaped)\\s*") else {
            return text
        }
        let ns = text as NSString
        let range = NSRange(location: 0, length: ns.length)
        guard let first = regex.firstMatch(in: text, range: range) else {
            return text
        }
        return ns.replacingCharacters(in: first.range, with: "\n\(label)\n")
    }

    private func splitSectionLabel(_ line: String) -> (String, String)? {
        let trimmed = line.trimmingCharacters(in: .whitespacesAndNewlines)
        let separators = [" ", ":", "：", "[", "(", "【"]
        for label in sectionLabelsSorted {
            if trimmed == label {
                return (label, "")
            }
            guard trimmed.hasPrefix(label) else {
                continue
            }
            let suffix = String(trimmed.dropFirst(label.count))
            let rest = suffix.trimmingCharacters(in: .whitespacesAndNewlines)
            if rest.isEmpty {
                return (label, "")
            }
            if separators.contains(where: { suffix.hasPrefix($0) }) {
                return (label, rest)
            }
        }
        return nil
    }

    /// Japanese tag-object boundary: split `#TAG を...` into (tag, rest)
    private func jaTagObjectSplit(_ text: String) -> (tag: String, rest: String)? {
        let nsText = text as NSString
        let range = NSRange(location: 0, length: nsText.length)
        guard let match = jaTagObjectSplitRegex.firstMatch(in: text, range: range), match.numberOfRanges == 3 else {
            return nil
        }
        let tag = nsText.substring(with: match.range(at: 1))
        let rest = nsText.substring(with: match.range(at: 2))
        return (tag, rest)
    }

    /// Recursive helper for expanding tag lines with Japanese boundary handling
    private func expandTagLinesHelper(_ lines: [String], tagLabel: String) -> [String] {
        var result: [String] = []
        for line in lines {
            guard line.contains("#") else {
                result.append(line)
                continue
            }
            if let jaMatch = jaTagObjectSplit(line) {
                result.append(tagLabel)
                result.append(normalizeInlineWhitespace(jaMatch.tag))
                let tail = normalizeInlineWhitespace(jaMatch.rest)
                if !tail.isEmpty {
                    if tail.contains("#") {
                        result.append(contentsOf: expandTagLinesHelper([tail], tagLabel: tagLabel))
                    } else {
                        result.append(tail)
                    }
                }
            } else {
                result.append(line)
            }
        }
        return result
    }

    private func normalizeInlineWhitespace(_ text: String) -> String {
        text
            .replacingOccurrences(of: "\\s+", with: " ", options: .regularExpression)
            .trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private func isStandaloneTagMetadataLine(_ line: String) -> Bool {
        let normalized = normalizeInlineWhitespace(line)
        guard normalized.hasPrefix("#") else {
            return false
        }

        let dynamicRegex = cachedTagRegex
        let nsRange = NSRange(normalized.startIndex..., in: normalized)
        let matches = dynamicRegex.matches(in: normalized, options: [], range: nsRange)
        guard !matches.isEmpty else {
            return false
        }

        var remainder = normalized
        for match in matches.reversed() {
            guard let range = Range(match.range, in: remainder) else {
                continue
            }
            remainder.replaceSubrange(range, with: " ")
        }
        return normalizeInlineWhitespace(remainder).isEmpty
    }

    private func firstSectionRange(in text: String, regex: NSRegularExpression) -> Range<String.Index>? {
        let range = NSRange(text.startIndex..., in: text)
        guard let match = regex.firstMatch(in: text, options: [], range: range) else {
            return nil
        }
        return Range(match.range, in: text)
    }

    private func matchesDetailPrefix(_ text: String) -> Bool {
        let range = NSRange(text.startIndex..., in: text)
        guard let match = detailPrefixRegex.firstMatch(in: text, options: [], range: range) else {
            return false
        }
        return match.range.location == 0
    }

    private func normalizeTagLine(_ line: String) -> String {
        let dynamicRegex = cachedTagRegex
        let nsRange = NSRange(line.startIndex..., in: line)
        let matches = dynamicRegex.matches(in: line, options: [], range: nsRange)
        guard !matches.isEmpty else {
            return normalizeInlineWhitespace(line)
        }

        let tags = matches.compactMap { match -> String? in
            guard let range = Range(match.range, in: line) else {
                return nil
            }
            return String(line[range])
        }

        var remainder = line
        for tag in tags {
            remainder = remainder.replacingOccurrences(of: tag, with: " ")
        }
        let tail = normalizeInlineWhitespace(remainder)
        if tail.isEmpty {
            return tags.joined(separator: " ")
        }
        return "\(tags.joined(separator: " ")) \(tail)"
    }

    private func isNoiseMetadataLine(_ line: String, metadataTokens: Set<String>) -> Bool {
        let normalized = normalizeInlineWhitespace(line)
        if normalized.isEmpty {
            return true
        }

        let lowered = normalized.lowercased()
        let nsLowered = lowered as NSString
        let fullRange = NSRange(location: 0, length: nsLowered.length)
        if scalarMetadataPattern.firstMatch(in: lowered, range: fullRange) != nil {
            return true
        }

        let tokens = lowered.split(separator: " ").map(String.init)
        if !tokens.isEmpty && tokens.allSatisfy({ token in
            if metadataTokens.contains(token) { return true }
            let nsToken = token as NSString
            return digitTokenPattern.firstMatch(in: token, range: NSRange(location: 0, length: nsToken.length)) != nil
        }) {
            return true
        }

        return false
    }

    private func tagStyledText(_ line: String) -> Text {
        let dynamicRegex = cachedTagRegex
        let nsRange = NSRange(line.startIndex..., in: line)
        let matches = dynamicRegex.matches(in: line, options: [], range: nsRange)
        guard !matches.isEmpty else {
            return Text(line)
        }

        var composed = Text("")
        var cursor = line.startIndex
        for match in matches {
            guard let range = Range(match.range, in: line) else {
                continue
            }
            if cursor < range.lowerBound {
                composed = composed + Text(String(line[cursor..<range.lowerBound]))
            }
            composed = composed + Text(String(line[range]))
                .fontWeight(.semibold)
                .foregroundColor(.blue)
            cursor = range.upperBound
        }
        if cursor < line.endIndex {
            composed = composed + Text(String(line[cursor...]))
        }
        return composed
    }

    private func sectionChipColor(_ text: String) -> Color {
        let normalized = text.trimmingCharacters(in: .whitespacesAndNewlines)
        if normalized == "아츠" || normalized == "アーツ" {
            return .gray
        }
        if normalized == "기프트" || normalized == "ギフト" {
            return .green
        }
        if normalized == "콜라보 이펙트" || normalized == "コラボエフェクト" {
            return .red
        }
        if normalized == "블룸 이펙트" || normalized == "ブルームエフェクト" {
            return .blue
        }
        if normalized == "SP 오시 스킬" || normalized == "SP推しスキル" {
            return .orange
        }
        if normalized == "오시 스테이지 스킬" || normalized == "推しステージスキル" {
            return .purple
        }
        if normalized == "오시 스킬" || normalized == "推しスキル" {
            return .pink
        }
        if normalized == "엑스트라" || normalized == "エクストラ" {
            return .indigo
        }
        if normalized.hasPrefix("서포트") || normalized.hasPrefix("サポート") {
            return .teal
        }
        if normalized == "태그" || normalized == "タグ" {
            return .cyan
        }
        return .secondary
    }

    private func sectionChip(_ text: String) -> some View {
        let tone = sectionChipColor(text)
        return Text(text)
            .font(.caption.weight(.bold))
            .foregroundColor(tone)
            .padding(.horizontal, 10)
            .padding(.vertical, 4)
            .background(tone.opacity(0.18), in: RoundedRectangle(cornerRadius: 8, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 8, style: .continuous).stroke(tone.opacity(0.55), lineWidth: 1))
    }

    private func panel<Content: View>(height: CGFloat?, fillHeight: Bool = false, @ViewBuilder content: () -> Content) -> some View {
        Group {
            if let height {
                content()
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .frame(height: height, alignment: .top)
            } else if fillHeight {
                content()
                    .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
            } else {
                content()
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
        }
        .padding(10)
        .overlay(
            RoundedRectangle(cornerRadius: 10)
                .stroke(Color.secondary.opacity(0.35), lineWidth: 1)
        )
    }

    private func scaledHeight(screenHeight: CGFloat, ratio: CGFloat, minHeight: CGFloat, maxHeight: CGFloat) -> CGFloat {
        let scaled = screenHeight * ratio
        return Swift.min(Swift.max(scaled, minHeight), maxHeight)
    }

    private func snappedListPanelHeight(_ rawHeight: CGFloat) -> CGFloat {
        let panelVerticalPadding: CGFloat = 20
        let rowHeight: CGFloat = 38
        let rowSpacing: CGFloat = 4
        let rowStride = rowHeight + rowSpacing

        let available = Swift.max(rawHeight - panelVerticalPadding + rowSpacing, rowStride)
        let fullRows = Swift.max(1, Int((available / rowStride).rounded(.down)))
        let snappedInnerHeight = CGFloat(fullRows) * rowStride - rowSpacing
        return snappedInnerHeight + panelVerticalPadding
    }

    private func resultTitle(_ row: PrintRow) -> String {
        let displayName: String
        switch selectedPreferredLanguage {
        case .korean:
            let cleanKo = DatabaseRepository.cleanDisplayName(row.nameKo)
            displayName = !cleanKo.isEmpty ? cleanKo : (!row.nameJa.isEmpty ? row.nameJa : "(이름 없음)")
        case .japanese:
            displayName = !row.nameJa.isEmpty ? row.nameJa : (!row.nameKo.isEmpty ? DatabaseRepository.cleanDisplayName(row.nameKo) : "(이름 없음)")
        }
        if !row.cardNumber.isEmpty {
            return "\(row.cardNumber) | \(displayName)"
        }
        return displayName
    }

    private func deckListLayout(metrics: ResponsiveMetrics) -> some View {
        VStack(spacing: metrics.sectionSpacing) {
            ZStack {
                HStack(spacing: 8) {
                    ModernActionButton("취소", compact: true) {
                        if deckListReturnToEditor {
                            deckListReturnToEditor = false
                            showingDeckList = false
                            showingDeckEditor = true
                        } else {
                            showingDeckList = false
                            showingDeckEditor = false
                            activeTab = .search
                        }
                    }
                    ModernActionButton("가져오기", compact: true) {
                        deckImportText = ""
                        showingDeckImportSheet = true
                    }
                    Spacer()
                    ModernIconButton(systemName: "plus", accessibilityLabel: "덱 추가") {
                        deckTitle = "새 덱"
                        deckEntries = []
                        editingDeckID = nil
                        openDeckBuilder()
                    }
                }
                Text("덱 리스트")
                    .font(.headline.weight(.bold))
                    .frame(maxWidth: .infinity, alignment: .center)
                    .allowsHitTesting(false)
            }
            ScrollView {
                LazyVStack(spacing: 8) {
                    ForEach(savedDecks) { deck in
                        HStack(spacing: 10) {
                            VStack(alignment: .leading, spacing: 6) {
                                Text(deck.title).bold()
                                ScrollView(.horizontal, showsIndicators: false) {
                                    HStack(spacing: 8) {
                                        ForEach(deck.entries.prefix(8)) { entry in
                                            deckThumbnail(
                                                url: entry.effectiveImageUrl,
                                                qty: entry.qty,
                                                width: metrics.deckListThumbWidth,
                                                height: metrics.deckListThumbHeight
                                            )
                                        }
                                    }
                                }
                            }
                            .contentShape(Rectangle())
                            .onTapGesture {
                                editingDeckID = deck.id
                                deckTitle = deck.title
                                deckEntries = deck.entries
                                openDeckBuilder()
                            }
                            Spacer()
                            Menu {
                                Button("이름 수정") {
                                    startRenameDeck(deck)
                                }
                                Menu("코드로 내보내기") {
                                    Button("홀로듀얼 코드") {
                                        exportHoloDuelCodeToClipboard(deck)
                                    }
                                    Button("홀로델타 .json 파일") {
                                        exportHoloDeltaCodeToClipboard(deck)
                                    }
                                    Button("부시나비 코드") {
                                        bushiExportTargetDeck = deck
                                    }
                                }
                                Button("이미지로 내보내기") {
                                    exportDeckImage(deck)
                                }
                                Button("삭제", role: .destructive) {
                                    removeDeck(deck.id)
                                }
                            } label: {
                                Image(systemName: "ellipsis.circle")
                                    .foregroundColor(AndroidPalette.primary)
                                    .padding(.vertical, 8)
                                    .padding(.leading, 8)
                            }
                        }
                        .padding(10)
                        .background(Color(.secondarySystemBackground).opacity(0.45), in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                        .overlay(
                            RoundedRectangle(cornerRadius: 10, style: .continuous)
                                .stroke(Color(.separator).opacity(0.6), lineWidth: 1)
                        )
                    }
                    Color.clear.frame(height: 24)
                }
            }
        }
        .padding(metrics.screenPadding)
    }

    private func deckEditorLayout(metrics: ResponsiveMetrics) -> some View {
        let slotSummary = makeDeckSlotSummary()
        let filteredCandidates = deckCardFilter == .all
            ? deckCandidates
            : deckCandidates.filter { matchesDeckCardFilter($0, filter: deckCardFilter) }

        return VStack(spacing: metrics.sectionSpacing) {
            // 1행: 취소 + 해상도 반응형 덱 이름 입력창
            HStack(spacing: 8) {
                ModernActionButton("취소", compact: true) {
                    deckListReturnToEditor = false
                    showingDeckEditor = false
                    activeTab = .search
                }
                TextField("덱 이름", text: $deckTitle)
                    .padding(.horizontal, 12)
                    .frame(height: metrics.inputHeight)
                    .background(Color(.secondarySystemBackground), in: RoundedRectangle(cornerRadius: metrics.inputHeight / 2, style: .continuous))
                    .overlay(RoundedRectangle(cornerRadius: metrics.inputHeight / 2, style: .continuous).stroke(Color(.separator), lineWidth: 1))
            }
            // 2행: 취소 하단에 덱 목록 · 저장 배치 + 슬롯 카운트
            HStack(spacing: 8) {
                ModernActionButton("덱 목록", compact: true) {
                    deckListReturnToEditor = true
                    showingDeckEditor = false
                    showingDeckList = true
                }
                ModernActionButton("저장", compact: true) {
                    let normalized = deckEntries
                        .filter { $0.qty > 0 }
                        .map {
                            DeckEntryState(
                                id: $0.id,
                                card: $0.card,
                                qty: $0.qty,
                                maxPerCard: $0.maxPerCard,
                                selectedRarity: $0.selectedRarity
                            )
                        }
                    let targetID = editingDeckID ?? UUID()
                    let snapshot = SavedDeckState(
                        id: targetID,
                        title: deckTitle.isEmpty ? "덱" : deckTitle,
                        entries: normalized
                    )
                    let previous = savedDecks
                    if let idx = savedDecks.firstIndex(where: { $0.id == targetID }) {
                        savedDecks[idx] = snapshot
                    } else {
                        savedDecks.append(snapshot)
                    }
                    editingDeckID = targetID
                    if persistSavedDecks(revertingTo: previous) {
                        deckListReturnToEditor = false
                        showingDeckEditor = false
                        showingDeckList = true
                    }
                }
                Spacer(minLength: 4)
                Text("오시 \(slotSummary.oshi)/1 · 옐 \(slotSummary.yell)/20 · 덱 \(slotSummary.main)/50 · 합계 \(slotSummary.total)")
                    .font(.caption)
                    .foregroundColor(.secondary)
                    .lineLimit(1)
                    .minimumScaleFactor(0.75)
            }

            // 카드 검색창 (안드로이드와 동일한 캡슐 모양)
            HStack(spacing: 6) {
                Image(systemName: "magnifyingglass")
                    .font(.system(size: 16))
                    .foregroundColor(.secondary)
                TextField("카드 검색", text: $deckSearchQuery)
                    .onChange(of: deckSearchQuery) { _ in
                        let targetQuery = deckSearchQuery
                        deckSearchTask?.cancel()
                        deckSearchTask = Task {
                            let rows = await viewModel.searchDeckCards(targetQuery, limit: 5000)
                            if !Task.isCancelled && deckSearchQuery == targetQuery {
                                deckCandidates = rows
                            }
                        }
                    }
                if !deckSearchQuery.isEmpty {
                    Button {
                        deckSearchQuery = ""
                    } label: {
                        Image(systemName: "xmark.circle.fill")
                            .font(.system(size: 15))
                            .foregroundColor(.secondary)
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(.horizontal, 12)
            .frame(height: metrics.inputHeight)
            .background(Color(.secondarySystemBackground), in: Capsule())
            .overlay(Capsule().stroke(Color(.separator), lineWidth: 1))

            // 카드 분류 필터 (안드로이드와 동일하게 전체 / 오시 / 일반 / 옐 / 스킬 상시 노출)
            HStack(spacing: 6) {
                ForEach(DeckCardFilter.allCases) { filter in
                    let selected = deckCardFilter == filter
                    Button {
                        dismissKeyboard()
                        deckCardFilter = filter
                        if deckCandidates.isEmpty {
                            let targetQuery = deckSearchQuery
                            deckSearchTask?.cancel()
                            deckSearchTask = Task {
                                let rows = await viewModel.searchDeckCards(targetQuery, limit: 5000)
                                if !Task.isCancelled && deckSearchQuery == targetQuery {
                                    deckCandidates = rows
                                }
                            }
                        }
                    } label: {
                        Text(filter.rawValue)
                            .font(.caption.weight(selected ? .bold : .medium))
                            .foregroundColor(selected ? AndroidPalette.onPrimaryContainer : AndroidPalette.onSurfaceVariant)
                            .lineLimit(1)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 7)
                            .background(
                                selected ? AndroidPalette.primaryContainer : Color(.secondarySystemBackground),
                                in: RoundedRectangle(cornerRadius: 14, style: .continuous)
                            )
                            .overlay(
                                RoundedRectangle(cornerRadius: 14, style: .continuous)
                                    .stroke(selected ? AndroidPalette.primary : Color(.separator), lineWidth: 1)
                            )
                    }
                    .buttonStyle(.plain)
                }
            }

            panel(height: metrics.deckCandidatesHeight) {
                if filteredCandidates.isEmpty {
                    Text("검색 결과가 없습니다.")
                        .foregroundColor(.secondary)
                        .frame(maxWidth: .infinity, alignment: .leading)
                } else {
                    ScrollView {
                        LazyVStack(alignment: .leading, spacing: 4) {
                            ForEach(filteredCandidates) { card in
                                let existingEntry = slotSummary.entryByPrintId[card.printId]
                                let qty = existingEntry?.qty ?? 0
                                let maxQty = existingEntry?.maxPerCard ?? maxPerCard(card)
                                let blockedReason = blockReason(for: card, summary: slotSummary)
                                Button {
                                    addCardToDeck(card)
                                } label: {
                                    HStack(spacing: 8) {
                                        deckThumbnail(
                                            url: card.selectableIllustrations.first?.imageUrl ?? card.imageUrl,
                                            qty: qty,
                                            width: metrics.candidateThumbWidth,
                                            height: metrics.candidateThumbHeight
                                        )
                                        VStack(alignment: .leading, spacing: 2) {
                                            Text("\(card.cardNumber) | \((card.nameKo.isEmpty ? card.nameJa : card.nameKo))")
                                                .lineLimit(1)
                                            // 복수 레어리티 카드에는 선택 가능한 레어리티 칩 표시
                                            if card.hasMultipleRarities {
                                                let activeRarity = existingEntry?.displayRarity ?? card.selectableIllustrations.first?.rarity ?? ""
                                                HStack(spacing: 4) {
                                                    ForEach(card.selectableIllustrations.prefix(5)) { option in
                                                        let isSelected = option.rarity == activeRarity
                                                        Text(option.rarity)
                                                            .font(.caption2.bold())
                                                            .padding(.horizontal, 5).padding(.vertical, 2)
                                                            .background(AndroidPalette.secondaryContainer, in: RoundedRectangle(cornerRadius: 4, style: .continuous))
                                                            .foregroundColor(isSelected ? AndroidPalette.primary : AndroidPalette.onSecondaryContainer)
                                                    }
                                                }
                                            } else {
                                                let rarity = (card.selectableIllustrations.first?.rarity ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
                                                if !rarity.isEmpty {
                                                    Text("레어리티 \(rarity)")
                                                        .font(.caption2)
                                                        .foregroundColor(.secondary)
                                                }
                                            }
                                        }
                                        Spacer()
                                        Text(maxQty == Int.max ? "\(qty)/∞" : "\(qty)/\(maxQty)")
                                            .font(.caption2.monospacedDigit())
                                            .foregroundColor(blockedReason == nil ? .secondary : .orange)
                                    }
                                    .frame(maxWidth: .infinity, alignment: .leading)
                                    .padding(.horizontal, 6)
                                    .padding(.vertical, 4)
                                }
                                .buttonStyle(.plain)
                                .opacity(blockedReason == nil ? 1 : 0.45)
                            }
                        }
                    }
                    .simultaneousGesture(DragGesture(), including: .all)
                }
            }

            Text("선택 카드")
                .font(.headline)

            ScrollView {
                LazyVStack(spacing: 6) {
                    ForEach(deckEntries) { entry in
                        let blockedReason = blockReason(for: entry.card, summary: slotSummary)
                        HStack(spacing: 8) {
                            deckThumbnail(
                                url: entry.effectiveImageUrl,
                                qty: entry.qty,
                                width: metrics.selectedThumbWidth,
                                height: metrics.selectedThumbHeight
                            )
                            VStack(alignment: .leading, spacing: 2) {
                                Text("\(entry.card.cardNumber) | \((entry.card.nameKo.isEmpty ? entry.card.nameJa : entry.card.nameKo))")
                                    .lineLimit(1)
                                // 복수 레어리티이면 변경 버튼 표시
                                if entry.card.hasMultipleRarities {
                                    Button {
                                        pendingRarityChangeEntryId = entry.id
                                        pendingCardForRarity = entry.card
                                    } label: {
                                        HStack(spacing: 4) {
                                            Text(entry.displayRarity)
                                                .font(.caption2.bold())
                                            Image(systemName: "chevron.down")
                                                .font(.caption2)
                                        }
                                        .padding(.horizontal, 6).padding(.vertical, 2)
                                        .background(AndroidPalette.primaryContainer, in: RoundedRectangle(cornerRadius: 4, style: .continuous))
                                        .foregroundColor(AndroidPalette.onPrimaryContainer)
                                    }
                                    .buttonStyle(.plain)
                                } else {
                                    let r = entry.displayRarity
                                    if !r.isEmpty {
                                        Text(r).font(.caption2).foregroundColor(.secondary)
                                    }
                                }
                            }
                            Spacer(minLength: 4)
                            HStack(spacing: 4) {
                                Button {
                                    if let idx = deckEntries.firstIndex(where: { $0.id == entry.id }) {
                                        deckEntries[idx].qty -= 1
                                        if deckEntries[idx].qty <= 0 {
                                            deckEntries.remove(at: idx)
                                        }
                                    }
                                } label: {
                                    Image(systemName: "minus")
                                        .font(.system(size: 18, weight: .semibold))
                                        .foregroundColor(.primary)
                                        .frame(width: metrics.deckQtyButtonSize, height: metrics.deckQtyButtonSize)
                                        .background(AndroidPalette.secondaryContainer.opacity(0.45), in: Circle())
                                        .contentShape(Rectangle())
                                }
                                .buttonStyle(.plain)
                                .accessibilityLabel("감소")

                                Button {
                                    if let reason = blockReason(for: entry.card) {
                                        showDeckToast(reason)
                                    } else if let idx = deckEntries.firstIndex(where: { $0.id == entry.id }) {
                                        deckEntries[idx].qty += 1
                                    }
                                } label: {
                                    Image(systemName: "plus")
                                        .font(.system(size: 18, weight: .semibold))
                                        .foregroundColor(.primary)
                                        .frame(width: metrics.deckQtyButtonSize, height: metrics.deckQtyButtonSize)
                                        .background(AndroidPalette.secondaryContainer.opacity(0.45), in: Circle())
                                        .contentShape(Rectangle())
                                }
                                .buttonStyle(.plain)
                                .opacity(blockedReason == nil ? 1.0 : 0.45)
                                .accessibilityLabel("증가")
                            }
                        }
                        .padding(8)
                        .overlay(
                            RoundedRectangle(cornerRadius: 10, style: .continuous)
                                .stroke(Color(.separator).opacity(0.6), lineWidth: 1)
                        )
                    }
                    Color.clear.frame(height: 24)
                }
            }
        }
        .padding(metrics.screenPadding)
        .task(id: showingDeckEditor) {
            guard showingDeckEditor else { return }
            deckCandidates = await viewModel.searchDeckCards(deckSearchQuery, limit: 5000)
        }
    }

    private func dismissKeyboard() {
        UIApplication.shared.sendAction(#selector(UIResponder.resignFirstResponder), to: nil, from: nil, for: nil)
    }

    // MARK: - Multi-word tag helpers

    private static let mwPlaceholder = "\u{FFFF}"

    // Korean multi-word tag patterns (regex fragments)
    private static let koMwTagPatterns = [
        "#ID\\s+\\d+기생",     // #ID 1기생, #ID 2기생, #ID 3기생
        "#[^\\s#]+['’]s\\s+[^\\s#]+", // #시라카미's 캐릭터
        "#비밀\\s+결사\\s+[Hh]oloX", // #비밀 결사 holoX
        "#FLOW\\s+GLOW", // #FLOW GLOW
    ]

    private func buildTagTokenRegex(multiWordTags: [String]) -> NSRegularExpression {
        var parts: [String] = []
        for tag in multiWordTags {
            parts.append(NSRegularExpression.escapedPattern(for: tag))
        }
        for pat in Self.koMwTagPatterns {
            parts.append(pat)
        }
        parts.append("#[^\\s#]+")
        let pattern = parts.joined(separator: "|")
        return (try? NSRegularExpression(pattern: pattern)) ?? tagTokenRegex
    }

    private func protectMultiWordTags(_ text: String, tags: [String]) -> String {
        var result = text
        for tag in tags {
            result = result.replacingOccurrences(of: tag, with: tag.replacingOccurrences(of: " ", with: Self.mwPlaceholder))
        }
        // Also protect Korean multi-word tag patterns
        for regex in koMwTagCompiledPatterns {
            let nsRange = NSRange(result.startIndex..., in: result)
            let matches = regex.matches(in: result, range: nsRange).reversed()
            for match in matches {
                if let range = Range(match.range, in: result) {
                    let matched = String(result[range])
                    result = result.replacingCharacters(in: range, with: matched.replacingOccurrences(of: " ", with: Self.mwPlaceholder))
                }
            }
        }
        return result
    }

    private func restoreMultiWordTags(_ text: String) -> String {
        text.replacingOccurrences(of: Self.mwPlaceholder, with: " ")
    }

    // MARK: - iOS 26/27 리퀴드 글라스 하단 통합 바

    private func liquidGlassBottomBar(metrics: ResponsiveMetrics) -> some View {
        let isDark = colorScheme == .dark
        return HStack(spacing: 4) {
            ForEach(AppBottomTab.allCases) { tab in
                let selected = activeTab == tab
                Button {
                    dismissKeyboard()
                    withAnimation(.spring(response: 0.32, dampingFraction: 0.82)) {
                        switch tab {
                        case .search:
                            activeTab = .search
                            showingDeckList = false
                            showingDeckEditor = false
                        case .deck:
                            if activeTab != .deck {
                                openDeckBuilder()
                            } else if showingDeckList {
                                deckListReturnToEditor = false
                                showingDeckList = false
                                showingDeckEditor = true
                            }
                        case .menu:
                            activeTab = .menu
                            showingDeckList = false
                            showingDeckEditor = false
                        }
                    }
                } label: {
                    VStack(spacing: 2) {
                        Image(systemName: tab.systemImage)
                            .font(.system(size: 19, weight: selected ? .semibold : .regular))
                        Text(tab.label)
                            .font(.caption2.weight(selected ? .bold : .medium))
                            .lineLimit(1)
                    }
                    .foregroundColor(selected ? AndroidPalette.primary : AndroidPalette.onSurfaceVariant)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 8)
                    .padding(.horizontal, 6)
                    .background {
                        if selected {
                            Capsule()
                                .fill(AndroidPalette.primary.opacity(isDark ? 0.34 : 0.18))
                                .overlay(
                                    Capsule().stroke(AndroidPalette.primary.opacity(isDark ? 0.55 : 0.38), lineWidth: 1)
                                )
                                .matchedGeometryEffect(id: "liquidGlassActiveTab", in: glassDockNamespace)
                        }
                    }
                }
                .buttonStyle(.plain)
                .disabled(viewModel.state.updateRunning)
            }
        }
        .padding(.horizontal, 6)
        .padding(.vertical, 6)
        .modifier(LiquidGlassDockContainerModifier())
        .padding(.horizontal, metrics.bottomBarHorizontalPadding)
        .padding(.bottom, 6)
        .padding(.top, 4)
    }
}

private struct LiquidGlassDockContainerModifier: ViewModifier {
    func body(content: Content) -> some View {
        #if compiler(>=6.2)
        if #available(iOS 26.0, *) {
            GlassEffectContainer(spacing: 10) {
                content
                    .glassEffect(.regular.interactive(), in: .capsule)
            }
        } else {
            content.modifier(LiquidGlassCapsuleModifier(tint: nil, interactive: true))
        }
        #else
        content.modifier(LiquidGlassCapsuleModifier(tint: nil, interactive: true))
        #endif
    }
}

private struct LiquidGlassCapsuleModifier: ViewModifier {
    var tint: Color? = nil
    var interactive: Bool = false

    func body(content: Content) -> some View {
        #if compiler(>=6.2)
        if #available(iOS 26.0, *) {
            if let tint {
                content.glassEffect(
                    interactive ? .regular.tint(tint).interactive() : .regular.tint(tint),
                    in: .capsule
                )
            } else {
                content.glassEffect(
                    interactive ? .regular.interactive() : .regular,
                    in: .capsule
                )
            }
        } else {
            fallbackGlass(content)
        }
        #else
        fallbackGlass(content)
        #endif
    }

    @ViewBuilder
    private func fallbackGlass(_ content: Content) -> some View {
        content
            .background {
                Capsule()
                    .fill(.ultraThinMaterial)
                    .overlay {
                        if let tint {
                            Capsule().fill(tint)
                        }
                    }
                    .overlay {
                        Capsule()
                            .fill(
                                LinearGradient(
                                    colors: [.white.opacity(0.28), .clear, .white.opacity(0.06)],
                                    startPoint: .top,
                                    endPoint: .bottom
                                )
                            )
                    }
                    .overlay {
                        Capsule()
                            .strokeBorder(
                                LinearGradient(
                                    colors: [.white.opacity(0.62), .white.opacity(0.16), Color.accentColor.opacity(0.26)],
                                    startPoint: .topLeading,
                                    endPoint: .bottomTrailing
                                ),
                                lineWidth: 1
                            )
                    }
            }
            .shadow(color: .black.opacity(0.15), radius: 14, x: 0, y: 6)
    }
}

private struct LiquidGlassMenuCard<Content: View>: View {
    @Environment(\.colorScheme) private var colorScheme
    let content: Content

    init(@ViewBuilder content: () -> Content) {
        self.content = content()
    }

    var body: some View {
        let isDark = colorScheme == .dark
        VStack(alignment: .leading, spacing: 10) {
            content
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(14)
        .background(
            isDark
                ? Color(.secondarySystemBackground).opacity(0.55)
                : Color(.systemBackground).opacity(0.92),
            in: RoundedRectangle(cornerRadius: 22, style: .continuous)
        )
        .overlay(
            RoundedRectangle(cornerRadius: 22, style: .continuous)
                .stroke(
                    isDark ? Color.white.opacity(0.14) : Color(.separator).opacity(0.45),
                    lineWidth: 1
                )
        )
    }
}

private struct ResponsiveMetrics {
    let screenPadding: CGFloat
    let sectionSpacing: CGFloat
    let inputHeight: CGFloat
    let searchDropdownMaxHeight: CGFloat
    let deckCandidatesHeight: CGFloat
    let detailImageWidth: CGFloat
    let detailImageHeight: CGFloat
    let candidateThumbWidth: CGFloat
    let candidateThumbHeight: CGFloat
    let selectedThumbWidth: CGFloat
    let selectedThumbHeight: CGFloat
    let deckListThumbWidth: CGFloat
    let deckListThumbHeight: CGFloat
    let bottomBarHorizontalPadding: CGFloat
    let searchModeChipHorizontalPadding: CGFloat
    let searchModeChipVerticalPadding: CGFloat
    let deckQtyButtonSize: CGFloat
    let menuBottomClearance: CGFloat

    init(size: CGSize) {
        let w = max(size.width, 320)
        let h = max(size.height, 560)
        let detailW = min(max(w * 0.33, 108), 164)
        let candW = min(max(w * 0.095, 32), 46)
        let selW = min(max(w * 0.125, 42), 58)
        let listW = min(max(w * 0.105, 36), 50)
        self.screenPadding = min(max(w * 0.028, 8), 16)
        self.sectionSpacing = min(max(h * 0.009, 6), 12)
        self.inputHeight = min(max(h * 0.052, 38), 48)
        self.searchDropdownMaxHeight = min(max(h * 0.24, 150), 260)
        self.deckCandidatesHeight = min(max(h * 0.26, 165), 290)
        self.detailImageWidth = detailW
        self.detailImageHeight = detailW * 88.0 / 63.0
        self.candidateThumbWidth = candW
        self.candidateThumbHeight = candW * 88.0 / 63.0
        self.selectedThumbWidth = selW
        self.selectedThumbHeight = selW * 88.0 / 63.0
        self.deckListThumbWidth = listW
        self.deckListThumbHeight = listW * 88.0 / 63.0
        self.bottomBarHorizontalPadding = min(max(w * 0.04, 12), 22)
        self.searchModeChipHorizontalPadding = min(max(w * 0.036, 12), 18)
        self.searchModeChipVerticalPadding = min(max(h * 0.010, 7), 11)
        self.deckQtyButtonSize = min(max(w * 0.11, 40), 48)
        self.menuBottomClearance = max(84, h * 0.12)
    }
}

private struct MenuTabView: View {
    let state: HocgUiState
    let metrics: ResponsiveMetrics
    @Binding var themeMode: AppThemeMode
    @Binding var preferredLanguage: PreferredLanguage
    let onBulkImageDownload: () -> Void
    let onManualUpdate: () -> Void

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: metrics.sectionSpacing) {
                    if state.updateRunning || (state.updateStatusError && !state.updateStatus.isEmpty) {
                        LiquidGlassMenuCard {
                            HStack(spacing: 10) {
                                if state.updateRunning {
                                    ProgressView()
                                }
                                Text(state.updateStatus.isEmpty ? "작업 중..." : state.updateStatus)
                                    .font(.footnote)
                                    .foregroundColor(state.updateStatusError ? .red : .primary)
                            }
                        }
                    }

                    LiquidGlassMenuCard {
                        Text("데이터 관리")
                            .font(.subheadline.weight(.bold))
                        ModernActionButton("이미지 일괄 다운로드 (오프라인)", maxWidth: true) {
                            onBulkImageDownload()
                        }
                        .disabled(state.updateRunning)

                        ModernActionButton("DB 수동갱신", maxWidth: true, action: onManualUpdate)
                            .disabled(state.updateRunning)
                    }

                    LiquidGlassMenuCard {
                        Text("테마")
                            .font(.subheadline.weight(.bold))
                        ForEach(AppThemeMode.allCases) { mode in
                            let selected = themeMode == mode
                            Button {
                                themeMode = mode
                            } label: {
                                HStack(spacing: 10) {
                                    Image(systemName: selected ? "largecircle.fill.circle" : "circle")
                                        .font(.system(size: 18))
                                        .foregroundColor(selected ? AndroidPalette.primary : .secondary)
                                    Text(mode.label)
                                        .font(.body)
                                        .foregroundColor(.primary)
                                    Spacer()
                                }
                                .padding(.vertical, 6)
                                .contentShape(Rectangle())
                            }
                            .buttonStyle(.plain)
                        }
                    }

                    LiquidGlassMenuCard {
                        Text("선호 언어")
                            .font(.subheadline.weight(.bold))
                        ForEach(PreferredLanguage.allCases) { language in
                            let selected = preferredLanguage == language
                            Button {
                                preferredLanguage = language
                            } label: {
                                HStack(spacing: 10) {
                                    Image(systemName: selected ? "largecircle.fill.circle" : "circle")
                                        .font(.system(size: 18))
                                        .foregroundColor(selected ? AndroidPalette.primary : .secondary)
                                    Text(language.label)
                                        .font(.body)
                                        .foregroundColor(.primary)
                                    Spacer()
                                }
                                .padding(.vertical, 6)
                                .contentShape(Rectangle())
                            }
                            .buttonStyle(.plain)
                        }
                    }

                    LiquidGlassMenuCard {
                        Text("About")
                            .font(.subheadline.weight(.bold))
                        Text("Deck conversion uses hocg-deck-convert. Licensed under MIT.")
                            .font(.footnote)
                            .foregroundColor(.secondary)
                        HStack(spacing: 16) {
                            Link("hocg-deck-convert GitHub", destination: AppConfig.External.deckConvertGitHubURL)
                                .font(.footnote.weight(.semibold))
                                .foregroundColor(AndroidPalette.primary)
                            Link("MIT License", destination: AppConfig.External.deckConvertLicenseURL)
                                .font(.footnote.weight(.semibold))
                                .foregroundColor(AndroidPalette.primary)
                        }
                        .padding(.top, 2)
                    }

                    // 저해상도 단말기(iPhone XR 등)에서도 About 링크가 하단 리퀴드 글라스 바에 가리지 않도록 해상도 기준 여백 확보
                    Color.clear.frame(height: metrics.menuBottomClearance)
                }
                .padding(.horizontal, metrics.screenPadding)
                .padding(.vertical, metrics.sectionSpacing)
            }
            .background(Color(.systemGroupedBackground))
            .navigationTitle("메뉴 및 설정")
            .navigationBarTitleDisplayMode(.inline)
        }
    }
}

// MARK: - 레어리티 선택 시트

private struct RarityPickerSheet: View {
    let card: DeckCardCandidate
    let currentRarity: String
    let onSelect: (String) -> Void
    let onCancel: () -> Void

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                Text(card.nameKo.isEmpty ? card.nameJa : card.nameKo)
                    .font(.headline)
                    .padding(.vertical, 8)
                Text("레어리티를 선택하세요")
                    .font(.subheadline)
                    .foregroundColor(.secondary)
                    .padding(.bottom, 12)

                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 12) {
                        ForEach(card.selectableIllustrations) { option in
                            RarityOptionCell(
                                option: option,
                                fallbackImageUrl: card.imageUrl,
                                isSelected: option.rarity == currentRarity,
                                onTap: { onSelect(option.rarity) }
                            )
                        }
                    }
                    .padding(.horizontal, 16)
                }
            }
            .padding(.vertical, 12)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("취소", action: onCancel)
                }
            }
        }
    }
}

private struct RarityOptionCell: View {
    let option: IllustrationOption
    let fallbackImageUrl: String
    let isSelected: Bool
    let onTap: () -> Void

    private var imageUrl: URL? {
        let raw = option.imageUrl.isEmpty ? fallbackImageUrl : option.imageUrl
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return nil }
        return URL(string: trimmed)
    }

    var body: some View {
        Button(action: onTap) {
            VStack(spacing: 6) {
                if let imageUrl {
                    AsyncImage(url: imageUrl) { phase in
                        switch phase {
                        case .success(let image):
                            image.resizable().aspectRatio(400.0/558.0, contentMode: .fit)
                        case .failure:
                            Rectangle()
                                .fill(Color.secondary.opacity(0.2))
                                .aspectRatio(400.0/558.0, contentMode: .fit)
                                .overlay(
                                    Image(systemName: "photo.badge.exclamationmark")
                                        .foregroundColor(.secondary)
                                )
                        case .empty:
                            Rectangle()
                                .fill(Color.secondary.opacity(0.2))
                                .aspectRatio(400.0/558.0, contentMode: .fit)
                                .overlay(ProgressView())
                        @unknown default:
                            Rectangle()
                                .fill(Color.secondary.opacity(0.2))
                                .aspectRatio(400.0/558.0, contentMode: .fit)
                                .overlay(
                                    Image(systemName: "photo")
                                        .foregroundColor(.secondary)
                                )
                        }
                    }
                    .frame(width: 100)
                    .clipShape(RoundedRectangle(cornerRadius: 6))
                    .overlay(
                        RoundedRectangle(cornerRadius: 6)
                            .stroke(isSelected ? Color.accentColor : Color.clear, lineWidth: 3)
                    )
                } else {
                    Rectangle()
                        .fill(Color.secondary.opacity(0.2))
                        .aspectRatio(400.0/558.0, contentMode: .fit)
                        .frame(width: 100)
                        .clipShape(RoundedRectangle(cornerRadius: 6))
                        .overlay(
                            Image(systemName: "photo")
                                .foregroundColor(.secondary)
                        )
                        .overlay(
                            RoundedRectangle(cornerRadius: 6)
                                .stroke(isSelected ? Color.accentColor : Color.clear, lineWidth: 3)
                        )
                }

                Text(option.rarity)
                    .font(.caption.bold())
                    .foregroundColor(isSelected ? .accentColor : .primary)

                if isSelected {
                    Image(systemName: "checkmark.circle.fill")
                        .foregroundColor(.accentColor)
                        .font(.caption)
                }
            }
        }
        .buttonStyle(.plain)
    }
}


/// Android Material 3 기본 팔레트와 1:1 일치하는 동적 라이트/다크 색상 정의
private enum AndroidPalette {
    private static func dynamic(light: UInt32, dark: UInt32) -> Color {
        Color(uiColor: UIColor { trait in
            let hex = trait.userInterfaceStyle == .dark ? dark : light
            let r = CGFloat((hex >> 16) & 0xFF) / 255.0
            let g = CGFloat((hex >> 8) & 0xFF) / 255.0
            let b = CGFloat(hex & 0xFF) / 255.0
            return UIColor(red: r, green: g, blue: b, alpha: 1.0)
        })
    }

    static let primary = dynamic(light: 0x6750A4, dark: 0xD0BCFF)
    static let primaryContainer = dynamic(light: 0xEADDFF, dark: 0x4F378B)
    static let onPrimaryContainer = dynamic(light: 0x21005D, dark: 0xEADDFF)
    static let secondaryContainer = dynamic(light: 0xE8DEF8, dark: 0x4A4458)
    static let onSecondaryContainer = dynamic(light: 0x1D192B, dark: 0xE8DEF8)
    static let onSurfaceVariant = dynamic(light: 0x49454F, dark: 0xCAC4D0)
}

private struct ModernActionButton: View {
    let title: String
    var compact: Bool = false
    var maxWidth: Bool = false
    let action: () -> Void

    init(_ title: String, compact: Bool = false, maxWidth: Bool = false, action: @escaping () -> Void) {
        self.title = title
        self.compact = compact
        self.maxWidth = maxWidth
        self.action = action
    }

    var body: some View {
        Button(action: action) {
            Text(title)
                .font((compact ? Font.caption : Font.subheadline).weight(.semibold))
                .lineLimit(1)
                .minimumScaleFactor(0.82)
                .foregroundColor(AndroidPalette.onPrimaryContainer)
                .padding(.horizontal, compact ? 10 : 14)
                .padding(.vertical, compact ? 7 : 10)
                .frame(maxWidth: maxWidth ? .infinity : nil)
                .background(AndroidPalette.primary.opacity(0.18), in: RoundedRectangle(cornerRadius: compact ? 9 : 12, style: .continuous))
                .overlay(
                    RoundedRectangle(cornerRadius: compact ? 9 : 12, style: .continuous)
                        .stroke(AndroidPalette.primary.opacity(0.18), lineWidth: 1)
                )
        }
        .buttonStyle(.plain)
    }
}

private struct ModernIconButton: View {
    let systemName: String
    let accessibilityLabel: String
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Image(systemName: systemName)
                .font(.headline.weight(.semibold))
                .foregroundColor(AndroidPalette.onPrimaryContainer)
                .frame(width: 36, height: 36)
                .background(AndroidPalette.primary.opacity(0.18), in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                .overlay(
                    RoundedRectangle(cornerRadius: 10, style: .continuous)
                        .stroke(AndroidPalette.primary.opacity(0.18), lineWidth: 1)
                )
        }
        .buttonStyle(.plain)
        .accessibilityLabel(accessibilityLabel)
    }
}

private struct ActivityShareSheet: UIViewControllerRepresentable {
    let activityItems: [Any]

    func makeUIViewController(context: Context) -> UIActivityViewController {
        UIActivityViewController(activityItems: activityItems, applicationActivities: nil)
    }

    func updateUIViewController(_ uiViewController: UIActivityViewController, context: Context) {}
}

private final class DeckThumbnailCache {
    static let shared = DeckThumbnailCache()

    private let cache: NSCache<NSString, UIImage> = {
        let c = NSCache<NSString, UIImage>()
        c.countLimit = 160
        c.totalCostLimit = 24 * 1024 * 1024
        return c
    }()

    func image(for url: URL) -> UIImage? {
        cache.object(forKey: url.absoluteString as NSString)
    }

    func loadThumbnail(url: URL) async -> UIImage? {
        let key = url.absoluteString as NSString
        if let hit = cache.object(forKey: key) {
            return hit
        }
        var request = URLRequest(url: url)
        request.timeoutInterval = AppConfig.Network.imageRequestTimeoutSeconds
        request.cachePolicy = .returnCacheDataElseLoad
        guard let (data, response) = try? await URLSession.shared.data(for: request) else {
            return nil
        }
        if let http = response as? HTTPURLResponse, !(200..<300).contains(http.statusCode) {
            return nil
        }
        let decoded: UIImage? = await Task.detached(priority: .utility) {
            guard let source = CGImageSourceCreateWithData(data as CFData, nil),
                  let cgImage = CGImageSourceCreateThumbnailAtIndex(source, 0, [
                      kCGImageSourceCreateThumbnailFromImageAlways: true,
                      kCGImageSourceThumbnailMaxPixelSize: 224,
                      kCGImageSourceCreateThumbnailWithTransform: true,
                  ] as CFDictionary) else {
                return UIImage(data: data)
            }
            return UIImage(cgImage: cgImage)
        }.value
        if let decoded {
            let cost = Int(decoded.size.width * decoded.size.height * decoded.scale * decoded.scale * 4)
            cache.setObject(decoded, forKey: key, cost: max(1, cost))
        }
        return decoded
    }
}

private struct CachedDeckThumbnailView: View {
    let url: URL?
    let width: CGFloat
    let height: CGFloat

    @State private var loadedImage: UIImage?

    var body: some View {
        Group {
            if let image = loadedImage ?? url.flatMap({ DeckThumbnailCache.shared.image(for: $0) }) {
                Image(uiImage: image)
                    .resizable()
                    .scaledToFill()
            } else {
                Color.secondary.opacity(0.12)
            }
        }
        .frame(width: width, height: height)
        .clipShape(RoundedRectangle(cornerRadius: 6, style: .continuous))
        .task(id: url) {
            guard let url else {
                loadedImage = nil
                return
            }
            if let cached = DeckThumbnailCache.shared.image(for: url) {
                loadedImage = cached
                return
            }
            let image = await DeckThumbnailCache.shared.loadThumbnail(url: url)
            if !Task.isCancelled {
                loadedImage = image
            }
        }
    }
}

private extension Int {
    func positiveModulo(_ modulus: Int) -> Int {
        ((self % modulus) + modulus) % modulus
    }
}
