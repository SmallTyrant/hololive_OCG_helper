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

data class OcrObservedLine(
    val text: String,
    val minY: Double,
    val maxY: Double,
)

/**
 * 카드 물리 구조 기준 4영역 분할 OCR 텍스트.
 * - nameZoneText: 상단 이름 영역 (카드명 / Bloom / HP / LIFE)
 * - imageZoneText: 일러스트 이미지 영역 (오인식 방지를 위해 매칭 제외)
 * - skillZoneText: 하단 스킬·아츠 이름 영역
 * - effectZoneText: 하단 효과 본문 텍스트 영역
 */
data class OcrZonedText(
    val rawText: String,
    val nameZoneText: String,
    val imageZoneText: String,
    val skillZoneText: String,
    val effectZoneText: String,
    val hasZoneLayout: Boolean = true,
) {
    val isBlank: Boolean
        get() = rawText.isBlank()

    companion object {
        fun fromRawText(rawText: String): OcrZonedText = OcrZonedText(
            rawText = rawText,
            nameZoneText = rawText,
            imageZoneText = "",
            skillZoneText = rawText,
            effectZoneText = rawText,
            hasZoneLayout = false,
        )
    }
}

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
        return match(OcrZonedText.fromRawText(rawText), isPhotoPick = isPhotoPick)
    }

    fun match(zoned: OcrZonedText, isPhotoPick: Boolean = false): OcrMatchResult {
        if (zoned.isBlank) {
            return OcrMatchResult(autoMatched = null, candidates = emptyList())
        }

        // 1단계: 카드번호 후보(앞의 작은 'h' 누락 포함) 즉시 매칭
        for (candidate in CardOcrMatcher.extractCardNumberCandidates(zoned.rawText)) {
            val exact = byCardNumber[candidate.uppercase()]
            if (exact != null) {
                return OcrMatchResult(
                    autoMatched = exact,
                    candidates = listOf(OcrScoredCandidate(row = exact, score = 1000, isAutoLockable = true)),
                )
            }
        }

        // 2단계: 4영역(이름 / 이미지[제외] / 스킬이름 / 효과텍스트) 분리 정규화
        val obsTags = HashSet<String>()
        for (rawLine in zoned.rawText.lineSequence()) {
            obsTags.addAll(CardOcrMatcher.extractHashtagKeys(rawLine))
        }

        val nameClean = CardOcrMatcher.cleanNonTagZoneText(zoned.nameZoneText)
        val skillClean = CardOcrMatcher.cleanNonTagZoneText(zoned.skillZoneText)
        val effectClean = CardOcrMatcher.cleanNonTagZoneText(zoned.effectZoneText)

        val nameBlob = CardOcrMatcher.normalizeOcrKey(nameClean.text)
        val skillBlob = CardOcrMatcher.normalizeOcrKey(skillClean.text)
        val effectBlob = CardOcrMatcher.normalizeOcrKey(effectClean.text)

        if (nameBlob.length < 2 && skillBlob.length < 2 && effectBlob.length < 2) {
            return OcrMatchResult(autoMatched = null, candidates = emptyList())
        }

        val nameLines = nameClean.normLines
        val skillLines = skillClean.normLines

        // 스탯/스테이지는 상단 이름 영역에서 추출 (효과 본문의 '自分の推しホロメン', 'HP20回復' 오감지 방지)
        // 단, 서포트 카드 하단의 'LIMITED'만 텍스트 영역에서 보조 감지
        val obsHp = CardOcrMatcher.extractHpValue(nameClean.text)
        val obsLife = CardOcrMatcher.extractLifeValue(nameClean.text)
        var obsStage = CardOcrMatcher.detectObservedStage(nameClean.text, obsLife, obsHp)
        if (obsStage.isEmpty() && effectClean.text.contains("limited", ignoreCase = true)) {
            obsStage = "support"
        }
        val obsFamily = CardOcrMatcher.stageFamily(obsStage)

        // 이름 영역 전용 유사도/부분일치 캐시 (고유 normNameJa 기준 1회 계산)
        // 0=미일치, 1=고유 가나 접미사, 2=편집거리2(7자+), 3=편집거리1, 4=이름영역 포함, 5=이름영역 라인 정확일치
        val nameMatchCache = HashMap<String, Int>()
        fun evaluateNameMatch(entry: IndexedEntry, skillOrEffectHits: Int): Int {
            val nja = entry.normNameJa
            if (nja.isEmpty() || nameBlob.length < 2) return 0

            // 태그와 이름이 동일한 서포트 카드(ReGLOSS, 秘密結社holoX 등)는 이름 영역 단독 라인 정확일치만 인정
            if (entry.isTagCollidingSupport) {
                return if (nameLines.contains(nja)) 5 else 0
            }

            val cached = nameMatchCache.getOrPut(nja) {
                when {
                    nameLines.contains(nja) -> 5
                    nja.length >= 4 && nameBlob.contains(nja) -> 4
                    else -> {
                        var kind = 0
                        if (nja.length >= 4) {
                            val maxDist = if (nja.length >= 7) 2 else 1
                            var bestDist = maxDist + 1
                            for (line in nameLines) {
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
                            if (nameLines.contains(suf) || nameBlob.contains(suf)) {
                                kind = 1
                            }
                        }
                        kind
                    }
                }
            }
            if (cached == 0 && nja.length >= 2 && skillOrEffectHits > 0 && nameBlob.contains(nja)) {
                return 4
            }
            return cached
        }

        val scored = ArrayList<OcrScoredCandidate>(8)
        for (entry in entries) {
            var score = 0
            var skillHits = 0
            var uniqueSkillHits = 0
            var effectHits = 0
            var effectScore = 0

            // 1) 스킬 이름 영역 매칭
            if (skillBlob.length >= 2) {
                for (sk in entry.skillNames) {
                    val matchedSkill = skillLines.contains(sk.phrase) ||
                        (sk.phrase.length >= 3 && skillBlob.contains(sk.phrase))
                    if (matchedSkill) {
                        skillHits += 1
                        if (sk.docFreq == 1 && sk.phrase.length >= 5) {
                            uniqueSkillHits += 1
                        }
                        val lenBonus = ((sk.phrase.length - 4).coerceAtLeast(0) * 2).coerceAtMost(14)
                        score += when {
                            sk.docFreq == 1 -> 66 + lenBonus
                            sk.docFreq <= 3 -> 48 + lenBonus
                            sk.docFreq <= 8 -> 30
                            else -> 16
                        }
                    }
                }
            }

            // 2) 텍스트 영역(효과 본문) 매칭 — 가중치 제한(최대 +50), 단독 자동 확정 불가
            if (effectBlob.length >= 4) {
                for (ef in entry.effectPhrases) {
                    if (effectBlob.contains(ef.phrase)) {
                        effectHits += 1
                        effectScore += when {
                            ef.docFreq == 1 -> 28
                            ef.docFreq <= 3 -> 18
                            ef.docFreq <= 8 -> 12
                            else -> 6
                        }
                    }
                }
                score += effectScore.coerceAtMost(50)
            }

            // 3) 이름 영역 매칭 (이미지 영역/효과 본문 텍스트에서는 이름 매칭 불가)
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

            // #태그는 이름 또는 스킬 이름이 일치했을 때만 보조 검증 가점으로 반영
            if ((hasName || skillHits > 0) && obsTags.isNotEmpty() && entry.tags.isNotEmpty()) {
                var tagHits = 0
                for (t in obsTags) {
                    if (entry.tags.contains(t)) tagHits += 1
                }
                if (tagHits > 0) {
                    score += (tagHits * 8).coerceAtMost(16)
                }
            }

            // 카드 타입/스탯 일관성 검증
            var hpMatched = false
            var hpContradicted = false
            if (obsHp.isNotEmpty()) {
                when {
                    entry.hp == obsHp -> {
                        score += 20
                        hpMatched = true
                    }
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

            var lifeMatched = false
            var lifeContradicted = false
            if (obsLife.isNotEmpty()) {
                when {
                    entry.life == obsLife -> {
                        score += 18
                        lifeMatched = true
                    }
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

            // 엄격한 다중 영역 자동 확정 게이트 (멋대로 다른 카드 선택 방지)
            val isAutoLockable = when {
                hpContradicted || lifeContradicted || stageFamilyContradicted -> false
                hasName -> {
                    when {
                        entry.isTagCollidingSupport -> hasSupportEvidence
                        entry.nameJaFreq == 1 ->
                            nameMatchKind == 5 || obsStage == entry.stage || effectHits > 0 || skillHits > 0
                        else ->
                            skillHits > 0 || effectHits > 0 || hpMatched || lifeMatched
                    }
                }
                else -> {
                    // 이름 미일치 시에는 고유 스킬 이름(docFreq==1, 5자+) + 추가 교차 신호가 있어야만 자동 확정 허용
                    uniqueSkillHits >= 1 && (uniqueSkillHits >= 2 || effectHits > 0 || hpMatched || lifeMatched)
                }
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
                    if ((top.score >= 82 && margin >= 18) || (topCandidates.size == 1 && top.score >= 60)) {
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
    private val HP_REGEX = Regex("""(?:HP|ＨＰ)\s*[:：]?\s*([0-9０-９]{2,3})""", RegexOption.IGNORE_CASE)
    private val LIFE_REGEX = Regex("""(?:LIFE|ＬＩＦＥ)\s*[:：]?\s*([0-9０-９]{1,2})""", RegexOption.IGNORE_CASE)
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
        return when {
            obsLife.isNotEmpty() -> "oshi"
            rawText.contains("推し") && !hasHolomenBloom && obsHp.isEmpty() -> "oshi"
            rawText.contains("サポート") || (low.contains("limited") && !hasHolomenBloom && obsHp.isEmpty()) -> "support"
            rawText.contains("エール") && !rawText.contains("ホロメン") && !hasHolomenBloom && obsHp.isEmpty() -> "yell"
            low.contains("buzz") -> "buzz"
            low.contains("2nd") -> "2nd"
            low.contains("1st") -> "1st"
            low.contains("debut") -> "debut"
            else -> ""
        }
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

    /**
     * OCR 관측 라인(top-down 정규화 Y좌표 0..1)을 카드의 4개 영역으로 분할합니다.
     * - 이름 영역 (0.00 ~ 0.25)
     * - 이미지 영역 (0.25 ~ 0.45): 일러스트 노이즈 차단을 위해 별도 격리(매칭 미사용)
     * - 스킬 이름 영역 (0.45 ~ 0.90 중 타이틀 형태 줄)
     * - 텍스트 영역 (0.45 ~ 0.92 중 효과 본문 줄)
     */
    fun partitionObservations(
        observations: List<OcrObservedLine>,
        isRectified: Boolean,
    ): OcrZonedText {
        val valid = observations.filter { it.text.isNotBlank() }
        if (valid.isEmpty()) {
            return OcrZonedText("", "", "", "", "", hasZoneLayout = true)
        }

        val rawLines = valid.map { it.text.trim() }
        val minY = valid.minOf { it.minY }.coerceIn(0.0, 1.0)
        val maxY = valid.maxOf { it.maxY }.coerceIn(0.0, 1.0)
        val span = maxY - minY
        val useRelative = !isRectified && span >= 0.35

        val nameLines = ArrayList<String>()
        val imageLines = ArrayList<String>()
        val skillLines = ArrayList<String>()
        val effectLines = ArrayList<String>()

        for (obs in valid) {
            val line = obs.text.trim()
            val midY = ((obs.minY + obs.maxY) * 0.5).coerceIn(0.0, 1.0)
            val relY = if (useRelative) ((midY - minY) / span).coerceIn(0.0, 1.0) else midY

            when {
                relY <= 0.25 -> {
                    nameLines += line
                }
                relY < 0.45 -> {
                    // 이미지 영역: 일러스트 속 글자/로고 오인식 방지를 위해 격리
                    imageLines += line
                }
                relY <= 0.92 -> {
                    val isTagLine = line.startsWith('#') || line.startsWith('＃') || extractHashtagKeys(line).size >= 2
                    if (!isTagLine) {
                        effectLines += line
                        // 스킬/아츠 이름 후보: 문장 마침표(。/■)가 없고 제목 길이 범위이거나 대미지 숫자를 동반한 줄
                        val titleCandidate = ARTS_DAMAGE_SUFFIX_REGEX.replace(line, "").trim()
                        val normTitle = normalizeOcrKey(titleCandidate)
                        val looksLikeSentence = line.contains('。') || line.contains('■') || line.startsWith('[')
                        if (!looksLikeSentence && normTitle.length in 2..24 && relY <= 0.90) {
                            skillLines += titleCandidate
                        }
                    }
                }
                else -> {
                    // 하단 카드번호 / 태그 메타 영역 (rawText에 포함)
                }
            }
        }

        return OcrZonedText(
            rawText = rawLines.joinToString("\n"),
            nameZoneText = nameLines.joinToString("\n"),
            imageZoneText = imageLines.joinToString("\n"),
            skillZoneText = skillLines.joinToString("\n"),
            effectZoneText = effectLines.joinToString("\n"),
            hasZoneLayout = true,
        )
    }

    fun mergeZonedFrames(frames: List<OcrZonedText>): OcrZonedText {
        fun mergeField(selector: (OcrZonedText) -> String): String {
            val seen = LinkedHashSet<String>()
            for (f in frames) {
                for (line in selector(f).lineSequence()) {
                    val t = line.trim()
                    if (t.isNotEmpty()) seen += t
                }
            }
            return seen.joinToString("\n")
        }
        return OcrZonedText(
            rawText = mergeField { it.rawText },
            nameZoneText = mergeField { it.nameZoneText },
            imageZoneText = "",
            skillZoneText = mergeField { it.skillZoneText },
            effectZoneText = mergeField { it.effectZoneText },
            hasZoneLayout = frames.any { it.hasZoneLayout },
        )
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
