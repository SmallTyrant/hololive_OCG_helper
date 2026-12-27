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
        val phrases: List<PhraseWeight>,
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
                    candidates = listOf(OcrScoredCandidate(row = exact, score = 1000)),
                )
            }
        }

        // 2단계: #태그 토큰/줄을 이름·구절 매칭 대상에서 분리하고 보조 검증 신호로만 사용
        val obsTags = HashSet<String>()
        val cleanLines = ArrayList<String>()
        val ocrLines = HashSet<String>()
        for (rawLine in rawText.lineSequence()) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) continue

            val foundTags = CardOcrMatcher.extractHashtagKeys(trimmed)
            obsTags.addAll(foundTags)

            // '#'으로 시작하거나 다중 태그가 나열된 태그 줄은 카드명/구절 매칭에서 제외
            if (trimmed.startsWith('#') || trimmed.startsWith('＃') || foundTags.size >= 2) {
                continue
            }

            val stripped = CardOcrMatcher.stripHashtagTokens(trimmed)
            val normStripped = CardOcrMatcher.normalizeOcrKey(stripped)
            if (foundTags.isNotEmpty() && normStripped.length < 4) {
                continue
            }
            if (stripped.isNotEmpty()) {
                cleanLines += stripped
                if (normStripped.length >= 2) {
                    ocrLines += normStripped
                }
            }
        }

        val nonTagText = cleanLines.joinToString("\n")
        val ocrBlob = CardOcrMatcher.normalizeOcrKey(nonTagText)
        if (ocrBlob.length < 2) {
            return OcrMatchResult(autoMatched = null, candidates = emptyList())
        }

        val obsHp = CardOcrMatcher.extractHpValue(nonTagText)
        val obsLife = CardOcrMatcher.extractLifeValue(nonTagText)
        val obsStage = CardOcrMatcher.detectObservedStage(nonTagText, obsLife)
        val obsFamily = CardOcrMatcher.stageFamily(obsStage)

        // 이름 유사도/부분일치 결과 캐시 (고유 normNameJa 기준 1회만 계산)
        // 0=미일치, 1=고유 가나 접미사, 2=편집거리2(7자+), 3=편집거리1, 4=본문 포함, 5=라인 정확일치
        val nameMatchCache = HashMap<String, Int>()
        fun evaluateNameMatch(entry: IndexedEntry, phraseHits: Int): Int {
            val nja = entry.normNameJa
            if (nja.isEmpty()) return 0

            // 태그와 이름이 동일한 서포트 카드(ReGLOSS, 秘密結社holoX 등)는 단독 라인 정확일치만 인정
            if (entry.isTagCollidingSupport) {
                return if (ocrLines.contains(nja)) 5 else 0
            }

            val cached = nameMatchCache.getOrPut(nja) {
                when {
                    ocrLines.contains(nja) -> 5
                    nja.length >= 4 && ocrBlob.contains(nja) -> 4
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
                            if (ocrLines.contains(suf) || ocrBlob.contains(suf)) {
                                kind = 1
                            }
                        }
                        kind
                    }
                }
            }
            if (cached == 0 && nja.length >= 2 && phraseHits > 0 && ocrBlob.contains(nja)) {
                return 4
            }
            return cached
        }

        data class ScoredInternal(
            val row: PrintRow,
            val score: Int,
            val allowAuto: Boolean,
        )

        val scored = ArrayList<ScoredInternal>(8)
        for (entry in entries) {
            var score = 0
            var phraseHits = 0

            for (pw in entry.phrases) {
                if (ocrBlob.contains(pw.phrase)) {
                    phraseHits += 1
                    val lenBonus = ((pw.phrase.length - 4).coerceAtLeast(0) * 2).coerceAtMost(14)
                    score += when {
                        pw.docFreq == 1 -> 60 + lenBonus
                        pw.docFreq <= 3 -> 44 + lenBonus
                        pw.docFreq <= 8 -> 28
                        else -> 15
                    }
                }
            }

            val nameMatchKind = evaluateNameMatch(entry, phraseHits)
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

            if (!hasName && phraseHits == 0) {
                continue
            }

            // #태그는 주 신호(이름/구절)가 있을 때 보조 검증 가점으로만 반영
            if (obsTags.isNotEmpty() && entry.tags.isNotEmpty()) {
                var tagHits = 0
                for (t in obsTags) {
                    if (entry.tags.contains(t)) tagHits += 1
                }
                if (tagHits > 0) {
                    score += (tagHits * 8).coerceAtMost(16)
                }
            }

            // 카드 타입/스탯 모순 강력 감점
            if (obsHp.isNotEmpty()) {
                score += when {
                    entry.hp == obsHp -> 20
                    entry.hp.isNotEmpty() -> -14
                    else -> -45
                }
            }

            if (obsLife.isNotEmpty()) {
                score += when {
                    entry.life == obsLife -> 18
                    entry.life.isNotEmpty() -> -12
                    else -> -45
                }
            }

            if (obsStage.isNotEmpty()) {
                if (entry.stage == obsStage) {
                    score += 14
                } else if (entry.stage.isNotEmpty()) {
                    val entryFamily = CardOcrMatcher.stageFamily(entry.stage)
                    score += if (obsFamily.isNotEmpty() && entryFamily.isNotEmpty() && obsFamily != entryFamily) {
                        -40
                    } else {
                        -12
                    }
                }
            }

            val hasSupportEvidence = obsStage == "support" || phraseHits > 0
            if (entry.isTagCollidingSupport && !hasSupportEvidence) {
                score -= 45
            }

            if (score >= 52) {
                val allowAuto = !entry.isTagCollidingSupport || hasSupportEvidence
                scored += ScoredInternal(row = entry.row, score = score, allowAuto = allowAuto)
            }
        }

        scored.sortWith(
            compareByDescending<ScoredInternal> { it.score }
                .thenBy { it.row.cardNumber },
        )
        val topInternal = scored.take(3)
        val topCandidates = topInternal.map { OcrScoredCandidate(row = it.row, score = it.score) }
        var autoMatched: PrintRow? = null
        if (topInternal.isNotEmpty()) {
            val top = topInternal[0]
            val secondScore = topInternal.getOrNull(1)?.score ?: 0
            val margin = top.score - secondScore
            if (top.allowAuto) {
                autoMatched = if (isPhotoPick) {
                    if ((top.score >= 80 && margin >= 16) || (topInternal.size == 1 && top.score >= 56)) {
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

    internal fun detectObservedStage(rawText: String, obsLife: String): String {
        val low = rawText.lowercase()
        return when {
            rawText.contains("推し") || obsLife.isNotEmpty() -> "oshi"
            rawText.contains("サポート") || low.contains("limited") -> "support"
            rawText.contains("エール") && !rawText.contains("ホロメン") -> "yell"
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

    private fun extractCardPhrases(
        normNameJa: String,
        jaText: String,
    ): List<String> {
        if (jaText.isBlank()) return emptyList()
        val found = LinkedHashSet<String>()
        for (rawLine in jaText.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            if (SKIP_PHRASE_LINE_PREFIXES.any { line.startsWith(it) }) continue

            val lineNoTag = LEADING_BRACKET_TAG_REGEX.replace(line, "").trim()
            if (lineNoTag.isEmpty()) continue
            val artsTitle = ARTS_DAMAGE_SUFFIX_REGEX.replace(lineNoTag, "").trim()

            val rawCandidates = ArrayList<String>(4)
            rawCandidates += artsTitle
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
                if (key.length in 3..24) {
                    found += key
                } else if (key.length > 24) {
                    found += key.substring(0, 16)
                }
            }
        }
        return found.toList()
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
        val phraseFreq = HashMap<String, Int>(rows.size * 3)
        val tagDocFreq = HashMap<String, Int>(256)
        val byCardNumber = LinkedHashMap<String, PrintRow>(rows.size)

        data class Prepared(
            val row: PrintRow,
            val normNameJa: String,
            val hp: String,
            val life: String,
            val stage: String,
            val phrases: List<String>,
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

            val phrases = extractCardPhrases(nja, item.jaText)
            for (p in phrases) {
                phraseFreq[p] = (phraseFreq[p] ?: 0) + 1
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
                phrases = phrases,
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
            val keptPhrases = p.phrases.mapNotNull { phrase ->
                val freq = phraseFreq[phrase] ?: 999
                if (freq <= 18) CardOcrIndex.PhraseWeight(phrase, freq) else null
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
                phrases = keptPhrases,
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
