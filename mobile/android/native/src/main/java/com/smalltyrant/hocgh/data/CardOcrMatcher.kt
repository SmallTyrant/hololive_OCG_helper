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

        // 2단계: 일본어·영어 카드명 + 일본어 스킬/아츠/효과 고유 구절 + HP/LIFE/스테이지 다중 신호 매칭
        val ocrBlob = CardOcrMatcher.normalizeOcrKey(rawText)
        if (ocrBlob.length < 2) {
            return OcrMatchResult(autoMatched = null, candidates = emptyList())
        }

        val ocrLines = HashSet<String>()
        for (line in rawText.lineSequence()) {
            val norm = CardOcrMatcher.normalizeOcrKey(line)
            if (norm.length >= 2) {
                ocrLines += norm
            }
        }

        val obsHp = CardOcrMatcher.extractHpValue(rawText)
        val obsLife = CardOcrMatcher.extractLifeValue(rawText)
        val obsStage = CardOcrMatcher.detectObservedStage(rawText, obsLife)

        val scored = ArrayList<OcrScoredCandidate>(8)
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

            var hasName = false
            val nja = entry.normNameJa
            val lineExactJa = nja.isNotEmpty() && ocrLines.contains(nja)
            val blobJa = nja.isNotEmpty() && (
                (nja.length >= 4 && ocrBlob.contains(nja)) ||
                    (nja.length >= 2 && phraseHits > 0 && ocrBlob.contains(nja))
                )

            if (lineExactJa || blobJa) {
                hasName = true
                val base = when {
                    entry.nameJaFreq == 1 -> 92
                    entry.nameJaFreq <= 3 -> 62
                    else -> 44
                }
                score += base + if (lineExactJa) 20 else 0
            }

            if (!hasName && phraseHits == 0) {
                continue
            }

            if (obsHp.isNotEmpty()) {
                if (entry.hp == obsHp) {
                    score += 20
                } else if (entry.hp.isNotEmpty()) {
                    score -= 12
                }
            }

            if (obsLife.isNotEmpty()) {
                if (entry.life == obsLife) {
                    score += 18
                } else if (entry.life.isNotEmpty()) {
                    score -= 10
                }
            }

            if (obsStage.isNotEmpty()) {
                if (entry.stage == obsStage) {
                    score += 14
                } else if (entry.stage.isNotEmpty()) {
                    score -= 10
                }
            }

            if (score >= 52) {
                scored += OcrScoredCandidate(row = entry.row, score = score)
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

    fun buildIndex(rows: List<OcrCardCatalogRow>): CardOcrIndex {
        val nameJaFreq = HashMap<String, Int>(rows.size)
        val phraseFreq = HashMap<String, Int>(rows.size * 3)
        val byCardNumber = LinkedHashMap<String, PrintRow>(rows.size)

        data class Prepared(
            val row: PrintRow,
            val normNameJa: String,
            val hp: String,
            val life: String,
            val stage: String,
            val phrases: List<String>,
        )

        val preparedList = ArrayList<Prepared>(rows.size)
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
            }

            val phrases = extractCardPhrases(nja, item.jaText)
            for (p in phrases) {
                phraseFreq[p] = (phraseFreq[p] ?: 0) + 1
            }

            val hp = extractHpValue(item.jaText)
            val life = extractLifeValue(item.jaText)
            val stage = detectCardStage(cardNo, item.cardType, item.jaText)
            preparedList += Prepared(
                row = printRow,
                normNameJa = nja,
                hp = hp,
                life = life,
                stage = stage,
                phrases = phrases,
            )
        }

        val entries = ArrayList<CardOcrIndex.IndexedEntry>(preparedList.size)
        for (p in preparedList) {
            val keptPhrases = p.phrases.mapNotNull { phrase ->
                val freq = phraseFreq[phrase] ?: 999
                if (freq <= 18) CardOcrIndex.PhraseWeight(phrase, freq) else null
            }
            entries += CardOcrIndex.IndexedEntry(
                row = p.row,
                normNameJa = p.normNameJa,
                nameJaFreq = if (p.normNameJa.isNotEmpty()) (nameJaFreq[p.normNameJa] ?: 999) else 999,
                hp = p.hp,
                life = p.life,
                stage = p.stage,
                phrases = keptPhrases,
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
            val cleaned = rawLine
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
