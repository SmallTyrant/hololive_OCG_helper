package com.smalltyrant.hocgh.data

import com.smalltyrant.hocgh.model.PrintRow

data class OcrCardCatalogRow(
    val printId: Long,
    val cardNumber: String,
    val nameJa: String,
    val nameKo: String,
    val cardType: String,
    val jaText: String,
)

data class OcrScoredCandidate(
    val row: PrintRow,
    val score: Int,
    val isAutoLockable: Boolean = true,
)

data class OcrMatchResult(
    val autoMatched: PrintRow?,
    val candidates: List<OcrScoredCandidate>,
)

class CardOcrIndex internal constructor(
    private val entries: List<IndexedEntry>,
    private val byCardNumber: Map<String, PrintRow>,
) {
    internal data class PhraseWeight(
        val phrase: String,
        val docFreq: Int,
    )

    internal data class IndexedEntry(
        val row: PrintRow,
        val normNameJa: String,
        val nameJaFreq: Int,
        val hp: String,
        val life: String,
        val stage: String,
        val skillNames: List<PhraseWeight>,
        val effectPhrases: List<PhraseWeight>,
        val tags: Set<String>,
        val isTagCollidingSupport: Boolean,
        val uniqueKanaSuffix: String,
    )

    fun match(rawText: String, isPhotoPick: Boolean = false): OcrMatchResult {
        if (rawText.isBlank()) {
            return OcrMatchResult(autoMatched = null, candidates = emptyList())
        }

        // 1단계: 카드번호 후보(앞의 작은 'h' 누락 포함) 즉시 매칭
        for (candidate in CardOcrMatcher.extractCardNumberCandidates(rawText)) {
            val exact = byCardNumber[candidate.uppercase()]
            if (exact != null) {
                return OcrMatchResult(
                    autoMatched = exact,
                    candidates = listOf(OcrScoredCandidate(row = exact, score = 1000, isAutoLockable = true)),
                )
            }
        }

        // 2단계: 영역 구분 없이 전체 화면에서 인식 (상단 일러스트 이벤트/서포트 카드 포함 모든 레이아웃 대응)
        val obsTags = HashSet<String>()
        for (rawLine in rawText.lineSequence()) {
            obsTags.addAll(CardOcrMatcher.extractHashtagKeys(rawLine))
        }

        val cleaned = CardOcrMatcher.cleanNonTagZoneText(rawText)
        val ocrBlob = CardOcrMatcher.normalizeOcrKey(cleaned.text)
        if (ocrBlob.length < 2) {
            return OcrMatchResult(autoMatched = null, candidates = emptyList())
        }
        // 효과 본문의 〈타 카드명〉 언급이 카드명 부분일치로 오인식되지 않도록 꺾쇠 참조만 제거한 이름 전용 blob 생성
        val nameBlob = CardOcrMatcher.normalizeOcrKey(CardOcrMatcher.stripQuotedCardRefs(cleaned.text))
        val ocrLines = cleaned.normLines

        val obsHp = CardOcrMatcher.extractHpValue(cleaned.text)
        val obsLife = CardOcrMatcher.extractLifeValue(cleaned.text)
        val obsStage = CardOcrMatcher.detectObservedStage(cleaned.text, obsLife, obsHp)
        val obsFamily = CardOcrMatcher.stageFamily(obsStage)

        val nameMatchCache = HashMap<String, Int>()
        fun evaluateNameMatch(entry: IndexedEntry, phraseHits: Int): Int {
            val nja = entry.normNameJa
            if (nja.isEmpty()) return 0

            if (entry.isTagCollidingSupport) {
                return if (ocrLines.contains(nja)) 5 else 0
            }

            val cached = nameMatchCache.getOrPut(nja) {
                when {
                    ocrLines.contains(nja) -> 5
                    nja.length >= 4 && nameBlob.contains(nja) -> 4
                    else -> {
                        var kind = 0
                        if (nja.length >= 4) {
                            val maxDist = if (nja.length >= 7) 2 else 1
                            var bestDist = maxDist + 1
                            for (line in ocrLines) {
                                if (kotlin.math.abs(line.length - nja.length) <= maxDist) {
                                    val dist = CardOcrMatcher.levenshteinBounded(line, nja, maxDist)
                                    if (dist < bestDist) {
                                        bestDist = dist
                                    }
                                }
                            }
                            if (bestDist <= maxDist) {
                                kind = if (bestDist == 1) 3 else 2
                            }
                        }
                        if (kind == 0 && entry.uniqueKanaSuffix.isNotEmpty()) {
                            val suf = entry.uniqueKanaSuffix
                            if (ocrLines.contains(suf) || nameBlob.contains(suf)) {
                                kind = 1
                            }
                        }
                        kind
                    }
                }
            }
            if (cached == 0 && nja.length >= 2 && phraseHits > 0 && nameBlob.contains(nja)) {
                return 4
            }
            return cached
        }

        val scored = ArrayList<OcrScoredCandidate>(8)
        for (entry in entries) {
            var score = 0
            var skillHits = 0
            var effectHits = 0
            var effectScore = 0

            for (sk in entry.skillNames) {
                val matchedSkill = ocrLines.contains(sk.phrase) ||
                    (sk.phrase.length >= 3 && ocrBlob.contains(sk.phrase))
                if (matchedSkill) {
                    skillHits += 1
                    val lenBonus = ((sk.phrase.length - 4).coerceAtLeast(0) * 2).coerceAtMost(14)
                    score += when {
                        sk.docFreq == 1 -> 64 + lenBonus
                        sk.docFreq <= 3 -> 48 + lenBonus
                        sk.docFreq <= 8 -> 30
                        else -> 16
                    }
                }
            }

            val isSupportCard = entry.stage == "support"
            for (ef in entry.effectPhrases) {
                if (ocrBlob.contains(ef.phrase)) {
                    effectHits += 1
                    effectScore += if (isSupportCard) {
                        when {
                            ef.docFreq == 1 -> 46
                            ef.docFreq <= 3 -> 34
                            ef.docFreq <= 8 -> 22
                            else -> 12
                        }
                    } else {
                        when {
                            ef.docFreq == 1 -> 28
                            ef.docFreq <= 3 -> 18
                            ef.docFreq <= 8 -> 12
                            else -> 6
                        }
                    }
                }
            }
            score += effectScore.coerceAtMost(if (isSupportCard) 76 else 52)

            val nameMatchKind = evaluateNameMatch(entry, skillHits + effectHits)
            val hasName = nameMatchKind > 0
            if (hasName) {
                val base = when {
                    entry.nameJaFreq == 1 -> 92
                    entry.nameJaFreq <= 3 -> 62
                    else -> 44
                }
                score += when (nameMatchKind) {
                    5 -> base + 20
                    4, 3 -> base
                    2 -> (base - 8).coerceAtLeast(20)
                    else -> (base - 10).coerceAtLeast(20)
                }
            }

            if (!hasName && skillHits == 0 && effectHits == 0) {
                continue
            }

            if ((hasName || skillHits > 0) && obsTags.isNotEmpty() && entry.tags.isNotEmpty()) {
                var tagHits = 0
                for (t in obsTags) {
                    if (entry.tags.contains(t)) tagHits += 1
                }
                if (tagHits > 0) {
                    score += (tagHits * 8).coerceAtMost(16)
                }
            }

            var hpContradicted = false
            if (obsHp.isNotEmpty()) {
                when {
                    entry.hp == obsHp -> score += 20
                    entry.hp.isNotEmpty() -> {
                        score -= 14
                        hpContradicted = true
                    }
                    else -> {
                        score -= 45
                        hpContradicted = true
                    }
                }
            }

            var lifeContradicted = false
            if (obsLife.isNotEmpty()) {
                when {
                    entry.life == obsLife -> score += 18
                    entry.life.isNotEmpty() -> {
                        score -= 12
                        lifeContradicted = true
                    }
                    else -> {
                        score -= 45
                        lifeContradicted = true
                    }
                }
            }

            var stageFamilyContradicted = false
            if (obsStage.isNotEmpty()) {
                if (entry.stage == obsStage) {
                    score += 14
                } else if (entry.stage.isNotEmpty()) {
                    val entryFamily = CardOcrMatcher.stageFamily(entry.stage)
                    if (obsFamily.isNotEmpty() && entryFamily.isNotEmpty() && obsFamily != entryFamily) {
                        score -= 40
                        stageFamilyContradicted = true
                    } else {
                        score -= 12
                    }
                }
            }

            val hasSupportEvidence = obsStage == "support" || effectHits > 0 || skillHits > 0
            if (entry.isTagCollidingSupport && !hasSupportEvidence) {
                score -= 45
            }

            // 이름·스킬명 없이 단일 효과 문구 1개만 우연히 걸린 경우에는 멋대로 자동 이동하지 않도록 방어
            val isAutoLockable = when {
                hpContradicted || lifeContradicted || stageFamilyContradicted -> false
                entry.isTagCollidingSupport && !hasSupportEvidence -> false
                hasName || skillHits > 0 -> true
                isSupportCard && effectHits >= 2 -> true
                effectHits >= 3 -> true
                else -> false
            }

            if (score >= 52) {
                scored += OcrScoredCandidate(row = entry.row, score = score, isAutoLockable = isAutoLockable)
            }
        }

        scored.sortWith(
            compareByDescending<OcrScoredCandidate> { it.score }
                .thenBy { it.row.cardNumber },
        )
        val topCandidates = scored.take(3)
        var autoMatched: PrintRow? = null
        if (topCandidates.isNotEmpty()) {
            val top = topCandidates[0]
            val secondScore = topCandidates.getOrNull(1)?.score ?: 0
            val margin = top.score - secondScore
            if (top.isAutoLockable) {
                autoMatched = if (isPhotoPick) {
                    if ((top.score >= 80 && margin >= 16) || (topCandidates.size == 1 && top.score >= 56)) {
                        top.row
                    } else {
                        null
                    }
                } else {
                    if (top.score >= 105 && margin >= 28) {
                        top.row
                    } else {
                        null
                    }
                }
            }
        }

        return OcrMatchResult(
            autoMatched = autoMatched,
            candidates = topCandidates,
        )
    }
}

object CardOcrMatcher {
    private val CARD_NUMBER_LOOSE_REGEX = Regex(
        """(?<![A-Za-z0-9])(?:[hHnbkIl1]\s*)?([Bb8][Pp]|[Ss5][Dd]|[Ee][Bb8]|[Bb8][Dd]|[Yy][Ss5]|[Pp][Rr]|[Pp][Cc]|[Yy])\s*([0-9OoQqDdIl|!ZzSsGgBb]{0,2})\s*[-–—−~_=·.\s]\s*([0-9OoQqDdIl|!ZzSsGgBb]{3,4})(?![A-Za-z0-9])""",
    )
    private val COMPACT_CARD_NUMBER_REGEX = Regex(
        """(?<![A-Za-z0-9])[hH]?([Bb][Pp]|[Ss][Dd]|[Ee][Bb]|[Bb][Dd]|[Yy][Ss]|[Pp][Rr]|[Pp][Cc]|[Yy])([0-9OoIl]{2})([0-9OoIl]{3})(?![A-Za-z0-9])""",
    )
    private val PURE_NUMBER_OR_STAT_REGEX = Regex("""^[\d\s/+:.\-()]+$""")
    private val OCR_KEY_STRIP_REGEX = Regex(
        """[\s\u3000【】\[\]「」『』()（）<>＜＞|｜/／・:：;；,，.。!！?？~～〜\-−–—_■#＃+＋*＊'’"“”]+""",
    )
    private val LEADING_BRACKET_TAG_REGEX = Regex("""^\[[^\]]+]\s*""")
    private val ARTS_DAMAGE_SUFFIX_REGEX = Regex("""[\s\u3000]+[0-9０-９+＋\-－×xX？?]+$""")
    private val CLAUSE_SPLIT_REGEX = Regex("""[。、■]""")
    private val HP_REGEX = Regex("""(?<!残り)(?:HP|ＨＰ)\s*[:：]?\s*([0-9０-９]{2,3})(?!\s*回復)""", RegexOption.IGNORE_CASE)
    private val LIFE_REGEX = Regex("""(?:LIFE|ＬＩＦＥ)\s*[:：]?\s*([0-9０-９]{1,2})""", RegexOption.IGNORE_CASE)
    private val QUOTED_CARD_REF_REGEX = Regex("""[〈《][^〉》]+[〉》]""")
    private val WORD_2ND_REGEX = Regex("""\b2nd\b""", RegexOption.IGNORE_CASE)
    private val WORD_1ST_REGEX = Regex("""\b1st\b""", RegexOption.IGNORE_CASE)
    private val HASHTAG_TOKEN_REGEX = Regex("""[#＃][^\s#＃\u3000]+""")
    private val KANA_SUFFIX_REGEX = Regex("""[\u3041-\u3096\u30A1-\u30FAー]{3,}$""")

    private val NOISE_LINE_SET = setOf(
        "hp", "life", "debut", "1st", "2nd", "buzz", "spot", "limited",
        "hololive", "official", "card", "game", "cover", "corp",
        "推しホロメン", "ホロメン", "サポート", "エール", "アイテム", "スタッフ", "イベント", "ツール", "マスコット", "ファン",
    )
    private val SKILL_SECTION_HEADERS = setOf(
        "推しスキル",
        "SP推しスキル",
        "推しステージスキル",
        "コラボエフェクト",
        "ブルームエフェクト",
        "ギフト",
        "アーツ",
    )
    private val SKIP_PHRASE_LINE_PREFIXES = listOf(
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
    )
    private val BOILERPLATE_PHRASE_KEYS = setOf(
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
    )

    fun normalizeOcrKey(text: String): String {
        if (text.isEmpty()) return ""
        val sb = StringBuilder(text.length)
        for (ch in text) {
            val code = ch.code
            if (code in 0xFF01..0xFF5E) {
                sb.append((code - 0xFEE0).toChar())
            } else {
                sb.append(ch)
            }
        }
        val lowered = sb.toString().lowercase()
        return OCR_KEY_STRIP_REGEX.replace(lowered, "")
    }

    internal fun extractHpValue(text: String): String {
        val m = HP_REGEX.find(text) ?: return ""
        return normalizeOcrKey(m.groupValues[1])
    }

    internal fun extractLifeValue(text: String): String {
        val m = LIFE_REGEX.find(text) ?: return ""
        return normalizeOcrKey(m.groupValues[1])
    }

    internal fun detectObservedStage(rawText: String, obsLife: String, obsHp: String = ""): String {
        val low = rawText.lowercase()
        val hasHolomenBloom = low.contains("buzz") || low.contains("2nd") || low.contains("1st") || low.contains("debut")
        val cleanedOshiCheck = rawText
            .replace("自分の推し", "")
            .replace("相手の推し", "")
        return when {
            obsLife.isNotEmpty() -> "oshi"
            cleanedOshiCheck.contains("推し") && !hasHolomenBloom && obsHp.isEmpty() -> "oshi"
            rawText.contains("サポート") || (low.contains("limited") && !hasHolomenBloom && obsHp.isEmpty()) -> "support"
            rawText.contains("エール") && !rawText.contains("ホロメン") && !hasHolomenBloom && obsHp.isEmpty() -> "yell"
            low.contains("buzz") -> "buzz"
            low.contains("2nd") -> "2nd"
            low.contains("1st") -> "1st"
            low.contains("debut") -> "debut"
            else -> ""
        }
    }

    internal fun stripQuotedCardRefs(text: String): String {
        return QUOTED_CARD_REF_REGEX.replace(text, " ")
    }

    private fun detectCardStage(cardNumber: String, cardType: String, jaText: String): String {
        if (cardType.contains("推し") || cardType.contains("오시") || jaText.contains("カードタイプ 推し")) {
            return "oshi"
        }
        val cn = cardNumber.trim()
        if ((cn.length >= 3 && cn.startsWith("HY", ignoreCase = true) && cn[2].isDigit()) ||
            cardType.contains("エール") || cardType.contains("옐") || cardType.contains("엘")
        ) {
            return "yell"
        }
        if (cardType.contains("サポート") || cardType.contains("서포트") || jaText.contains("カードタイプ サポート")) {
            return "support"
        }
        if (jaText.contains("Buzz")) return "buzz"
        if (WORD_2ND_REGEX.containsMatchIn(jaText)) return "2nd"
        if (WORD_1ST_REGEX.containsMatchIn(jaText)) return "1st"
        if (jaText.contains("Debut")) return "debut"
        return ""
    }

    internal data class CleanZoneResult(
        val text: String,
        val normLines: Set<String>,
    )

    internal fun cleanNonTagZoneText(zoneText: String): CleanZoneResult {
        if (zoneText.isBlank()) return CleanZoneResult("", emptySet())
        val cleanLines = ArrayList<String>()
        val normLines = HashSet<String>()
        for (rawLine in zoneText.lineSequence()) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) continue
            val foundTags = extractHashtagKeys(trimmed)
            if (trimmed.startsWith('#') || trimmed.startsWith('＃') || foundTags.size >= 2) {
                continue
            }
            val stripped = stripHashtagTokens(trimmed)
            val normStripped = normalizeOcrKey(stripped)
            if (foundTags.isNotEmpty() && normStripped.length < 4) {
                continue
            }
            if (stripped.isNotEmpty()) {
                cleanLines += stripped
                if (normStripped.length >= 2) {
                    normLines += normStripped
                }
                // 아츠/스킬 줄 끝의 대미지 숫자("こんかなた～ 40" -> "こんかなた")도 라인 키로 추가
                val withoutDamage = ARTS_DAMAGE_SUFFIX_REGEX.replace(stripped, "").trim()
                if (withoutDamage != stripped) {
                    val normTitle = normalizeOcrKey(withoutDamage)
                    if (normTitle.length >= 2) {
                        normLines += normTitle
                    }
                }
            }
        }
        return CleanZoneResult(text = cleanLines.joinToString("\n"), normLines = normLines)
    }

    private fun extractSkillsAndEffects(
        normNameJa: String,
        jaText: String,
    ): Pair<List<String>, List<String>> {
        if (jaText.isBlank()) return Pair(emptyList(), emptyList())
        val skills = LinkedHashSet<String>()
        val effects = LinkedHashSet<String>()
        var expectSkillTitle = false

        for (rawLine in jaText.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("＃")) continue
            if (line in SKILL_SECTION_HEADERS) {
                expectSkillTitle = true
                continue
            }
            if (line.startsWith("[ホロパワー") || line.startsWith("ホロパワー")) {
                // 스킬 헤더 다음 줄의 [ホロパワー:-N] 비용 표시는 건너뛰고 그 다음 줄을 스킬명으로 추출
                continue
            }
            if (SKIP_PHRASE_LINE_PREFIXES.any { line.startsWith(it) }) {
                expectSkillTitle = false
                continue
            }

            if (expectSkillTitle) {
                expectSkillTitle = false
                val noDamage = ARTS_DAMAGE_SUFFIX_REGEX.replace(line, "").trim()
                val cleanedTitle = LEADING_BRACKET_TAG_REGEX.replace(noDamage, "").trim()
                val key = normalizeOcrKey(cleanedTitle)
                if (key.isNotEmpty() &&
                    key !in BOILERPLATE_PHRASE_KEYS &&
                    key != normNameJa &&
                    !key.all { it.isDigit() } &&
                    key.length in 2..28
                ) {
                    skills += key
                }
                continue
            }

            val lineNoTag = LEADING_BRACKET_TAG_REGEX.replace(line, "").trim()
            if (lineNoTag.isEmpty()) continue
            val rawCandidates = ArrayList<String>(4)
            rawCandidates += lineNoTag
            if (lineNoTag.contains('。') || lineNoTag.contains('、') || lineNoTag.contains('■')) {
                for (clause in CLAUSE_SPLIT_REGEX.split(lineNoTag)) {
                    val stripped = clause.trim()
                    if (stripped.isNotEmpty()) {
                        rawCandidates += stripped
                    }
                }
            }

            for (cand in rawCandidates) {
                val key = normalizeOcrKey(cand)
                if (key.isEmpty() || key in BOILERPLATE_PHRASE_KEYS) continue
                if (key == normNameJa) continue
                if (key.startsWith("ホロパワー") ||
                    key.startsWith("レアリティ") ||
                    key.startsWith("カードタイプ") ||
                    key.startsWith("スタートデッキ")
                ) {
                    continue
                }
                if (key.all { it.isDigit() }) continue
                val clipped = if (key.length > 24) key.substring(0, 18) else key
                if (clipped.length >= 4 && clipped !in skills) {
                    effects += clipped
                }
            }
        }
        return Pair(skills.toList(), effects.toList())
    }

    internal fun extractHashtagKeys(text: String): List<String> {
        val out = ArrayList<String>(4)
        for (m in HASHTAG_TOKEN_REGEX.findAll(text)) {
            val k = normalizeOcrKey(m.value)
            if (k.length >= 2) out += k
        }
        return out
    }

    internal fun stripHashtagTokens(text: String): String {
        return HASHTAG_TOKEN_REGEX.replace(text, " ").trim()
    }

    internal fun stageFamily(stage: String): String {
        return when (stage) {
            "debut", "1st", "2nd", "buzz" -> "holomen"
            else -> stage
        }
    }

    internal fun levenshteinBounded(a: String, b: String, maxDist: Int): Int {
        if (kotlin.math.abs(a.length - b.length) > maxDist) return maxDist + 1
        if (a == b) return 0
        val m = a.length
        val n = b.length
        var prev = IntArray(n + 1) { it }
        var curr = IntArray(n + 1)
        for (i in 1..m) {
            curr[0] = i
            var rowMin = i
            val ca = a[i - 1]
            for (j in 1..n) {
                val cost = if (ca == b[j - 1]) 0 else 1
                val v = minOf(prev[j] + 1, curr[j - 1] + 1, prev[j - 1] + cost)
                curr[j] = v
                if (v < rowMin) rowMin = v
            }
            if (rowMin > maxDist) return maxDist + 1
            val tmp = prev
            prev = curr
            curr = tmp
        }
        return prev[n]
    }

    private fun extractCardTags(jaText: String): Set<String> {
        if (jaText.isBlank()) return emptySet()
        val tags = HashSet<String>()
        for (rawLine in jaText.lineSequence()) {
            val trimmed = rawLine.trim()
            if (trimmed.startsWith('#') || trimmed.startsWith('＃')) {
                tags.addAll(extractHashtagKeys(trimmed))
            }
        }
        return tags
    }

    private fun extractKanaSuffix(normNameJa: String): String {
        val m = KANA_SUFFIX_REGEX.find(normNameJa) ?: return ""
        val suf = m.value
        return if (suf.length < normNameJa.length) suf else ""
    }

    fun buildIndex(rows: List<OcrCardCatalogRow>): CardOcrIndex {
        val nameJaFreq = HashMap<String, Int>(rows.size)
        val skillFreq = HashMap<String, Int>(rows.size * 2)
        val effectFreq = HashMap<String, Int>(rows.size * 4)
        val tagDocFreq = HashMap<String, Int>(256)
        val byCardNumber = LinkedHashMap<String, PrintRow>(rows.size)

        data class Prepared(
            val row: PrintRow,
            val normNameJa: String,
            val hp: String,
            val life: String,
            val stage: String,
            val skills: List<String>,
            val effects: List<String>,
            val tags: Set<String>,
        )

        val preparedList = ArrayList<Prepared>(rows.size)
        val distinctNames = HashSet<String>()
        val candidateSuffixes = HashMap<String, String>()
        for (item in rows) {
            val cardNo = item.cardNumber.trim()
            val printRow = PrintRow(
                printId = item.printId,
                cardNumber = cardNo,
                nameJa = item.nameJa.trim(),
                nameKo = item.nameKo.trim(),
            )
            if (cardNo.isNotEmpty()) {
                byCardNumber.putIfAbsent(cardNo.uppercase(), printRow)
            }

            val nja = normalizeOcrKey(item.nameJa)
            if (nja.isNotEmpty()) {
                nameJaFreq[nja] = (nameJaFreq[nja] ?: 0) + 1
                distinctNames += nja
            }

            val (skills, effects) = extractSkillsAndEffects(nja, item.jaText)
            for (s in skills) {
                skillFreq[s] = (skillFreq[s] ?: 0) + 1
            }
            for (e in effects) {
                effectFreq[e] = (effectFreq[e] ?: 0) + 1
            }

            val tags = extractCardTags(item.jaText)
            for (t in tags) {
                tagDocFreq[t] = (tagDocFreq[t] ?: 0) + 1
            }

            val hp = extractHpValue(item.jaText)
            val life = extractLifeValue(item.jaText)
            val stage = detectCardStage(cardNo, item.cardType, item.jaText)

            if (nja.isNotEmpty() && stage != "support" && stage != "yell") {
                val suf = extractKanaSuffix(nja)
                if (suf.isNotEmpty()) {
                    candidateSuffixes.putIfAbsent(nja, suf)
                }
            }

            preparedList += Prepared(
                row = printRow,
                normNameJa = nja,
                hp = hp,
                life = life,
                stage = stage,
                skills = skills,
                effects = effects,
                tags = tags,
            )
        }

        // 태그로 3장 이상 쓰이는 키와 이름 충돌하는 서포트 카드 자동 식별
        val knownTagKeys = HashSet<String>()
        for ((tagKey, freq) in tagDocFreq) {
            if (freq >= 3) knownTagKeys += tagKey
        }

        // 다른 카드 이름의 부분문자열과 겹치지 않는 고유 가나 접미사만 허용 (예: 儒烏風亭らでん -> らでん)
        val uniqueSuffixByName = HashMap<String, String>()
        for ((ownerName, suf) in candidateSuffixes) {
            val hasConflict = distinctNames.any { other -> other != ownerName && other.contains(suf) }
            if (!hasConflict) {
                uniqueSuffixByName[ownerName] = suf
            }
        }

        val entries = ArrayList<CardOcrIndex.IndexedEntry>(preparedList.size)
        for (p in preparedList) {
            val keptSkills = p.skills.mapNotNull { skill ->
                val freq = skillFreq[skill] ?: 999
                if (freq <= 18) CardOcrIndex.PhraseWeight(skill, freq) else null
            }
            val keptEffects = p.effects.mapNotNull { ef ->
                val freq = effectFreq[ef] ?: 999
                if (freq <= 18) CardOcrIndex.PhraseWeight(ef, freq) else null
            }
            val isTagSupport = p.stage == "support" && p.normNameJa in knownTagKeys
            val uniqSuf = if (p.stage != "support" && p.stage != "yell") {
                uniqueSuffixByName[p.normNameJa].orEmpty()
            } else {
                ""
            }
            entries += CardOcrIndex.IndexedEntry(
                row = p.row,
                normNameJa = p.normNameJa,
                nameJaFreq = if (p.normNameJa.isNotEmpty()) (nameJaFreq[p.normNameJa] ?: 999) else 999,
                hp = p.hp,
                life = p.life,
                stage = p.stage,
                skillNames = keptSkills,
                effectPhrases = keptEffects,
                tags = p.tags,
                isTagCollidingSupport = isTagSupport,
                uniqueKanaSuffix = uniqSuf,
            )
        }
        return CardOcrIndex(entries = entries, byCardNumber = byCardNumber)
    }

    private fun normalizePrefix(raw: String): String {
        val up = raw.uppercase()
            .replace('8', 'B')
            .replace('5', 'S')
        return when (up) {
            "BP", "SD", "EB", "BD", "YS", "PR", "PC", "Y" -> up
            else -> up
        }
    }

    private fun normalizeDigits(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            sb.append(
                when (ch) {
                    'O', 'o', 'Q', 'D' -> '0'
                    'I', 'l', '|', '!' -> '1'
                    'Z', 'z' -> '2'
                    'S', 's' -> '5'
                    'G' -> '6'
                    'B' -> '8'
                    else -> ch
                },
            )
        }
        return sb.toString()
    }

    /**
     * OCR 원문에서 홀로라이브 OCG 카드번호 후보(예: hBP01-001, BP01-001, hSD05-003, hY01-001)를 추출합니다.
     */
    fun extractCardNumberCandidates(rawText: String): List<String> {
        if (rawText.isBlank()) return emptyList()
        val out = LinkedHashSet<String>()

        for (match in CARD_NUMBER_LOOSE_REGEX.findAll(rawText)) {
            val prefix = normalizePrefix(match.groupValues[1])
            val setDigits = normalizeDigits(match.groupValues[2])
            val numDigits = normalizeDigits(match.groupValues[3])
            if (!numDigits.all { it.isDigit() }) continue
            if (setDigits.isNotEmpty() && !setDigits.all { it.isDigit() }) continue

            val needsTwoDigits = prefix in setOf("BP", "SD", "EB", "BD", "YS", "Y")
            if (needsTwoDigits && setDigits.length != 2) continue
            if (!needsTwoDigits && setDigits.isNotEmpty() && setDigits.length != 2) continue

            out += "h$prefix$setDigits-$numDigits"
        }

        for (match in COMPACT_CARD_NUMBER_REGEX.findAll(rawText)) {
            val prefix = normalizePrefix(match.groupValues[1])
            val setDigits = normalizeDigits(match.groupValues[2])
            val numDigits = normalizeDigits(match.groupValues[3])
            if (setDigits.all { it.isDigit() } && numDigits.all { it.isDigit() }) {
                out += "h$prefix$setDigits-$numDigits"
            }
        }

        return out.toList()
    }

    /**
     * 카드번호가 가려졌을 때 일본어/영어 이름 기반 fallback 검색용 후보 라인을 추출합니다.
     */
    fun extractNameCandidates(rawText: String): List<String> {
        if (rawText.isBlank()) return emptyList()
        val seen = LinkedHashSet<String>()
        rawText.lines().forEach { rawLine ->
            val trimmedRaw = rawLine.trim()
            if (trimmedRaw.isEmpty() || trimmedRaw.contains('#') || trimmedRaw.contains('＃')) {
                return@forEach
            }
            val cleaned = trimmedRaw
                .replace(Regex("[【】\\[\\]「」『』<>|]"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
            if (cleaned.length < 2 || cleaned.length > 36) return@forEach
            if (PURE_NUMBER_OR_STAT_REGEX.matches(cleaned)) return@forEach
            val lower = cleaned.lowercase()
            if (lower in NOISE_LINE_SET) return@forEach
            if (lower.startsWith("©") || lower.contains("cover corp")) return@forEach
            if (lower.startsWith("hp ") || lower.startsWith("life ")) return@forEach
            seen += cleaned
        }
        return seen.toList().take(12)
    }

    /**
     * 추출된 일본어/영어 OCR 텍스트를 DB와 대조하여 가장 확실한 카드를 반환합니다.
     */
    fun resolveCard(
        rawText: String,
        allowNameFallback: Boolean,
        exactLookup: (String) -> List<PrintRow>,
        suggestLookup: (String) -> List<PrintRow>,
    ): PrintRow? {
        val numberCandidates = extractCardNumberCandidates(rawText)
        for (candidate in numberCandidates) {
            val rows = exactLookup(candidate)
            val exact = rows.firstOrNull { it.cardNumber.equals(candidate, ignoreCase = true) } ?: rows.firstOrNull()
            if (exact != null) return exact
        }

        if (!allowNameFallback) return null

        val nameCandidates = extractNameCandidates(rawText)
        for (line in nameCandidates) {
            val exactRows = exactLookup(line)
            if (exactRows.isNotEmpty()) {
                return exactRows.first()
            }
        }
        for (line in nameCandidates) {
            if (line.length < 3) continue
            val suggested = suggestLookup(line)
            val nameMatched = suggested.firstOrNull { row ->
                row.nameJa.contains(line, ignoreCase = true)
            }
            if (nameMatched != null) return nameMatched
        }
        return null
    }
}
