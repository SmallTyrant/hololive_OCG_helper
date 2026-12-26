package com.smalltyrant.hocgh.data

import com.smalltyrant.hocgh.model.PrintRow

object CardOcrMatcher {
    private val CARD_NUMBER_LOOSE_REGEX = Regex(
        """(?<![A-Za-z0-9])[hHnbk]\s*([Bb8][Pp]|[Ss5][Dd]|[Ee][Bb8]|[Bb8][Dd]|[Yy][Ss5]|[Pp][Rr]|[Pp][Cc]|[Yy])\s*([0-9OoQqDdIl|!ZzSsGgBb]{0,2})\s*[-–—−~_=·.\s]\s*([0-9OoQqDdIl|!ZzSsGgBb]{3,4})(?![A-Za-z0-9])""",
    )
    private val COMPACT_CARD_NUMBER_REGEX = Regex(
        """(?<![A-Za-z0-9])[hH]([Bb][Pp]|[Ss][Dd]|[Ee][Bb]|[Bb][Dd]|[Yy][Ss]|[Pp][Rr]|[Pp][Cc]|[Yy])([0-9OoIl]{2})([0-9OoIl]{3})(?![A-Za-z0-9])""",
    )
    private val PURE_NUMBER_OR_STAT_REGEX = Regex("""^[\d\s/+:.\-()]+$""")
    private val NOISE_LINE_SET = setOf(
        "hp", "life", "debut", "1st", "2nd", "buzz", "spot", "limited",
        "hololive", "official", "card", "game", "cover", "corp",
        "推しホロメン", "ホロメン", "サポート", "エール", "アイテム", "スタッフ", "イベント", "ツール", "マスコット", "ファン",
        "오시", "홀로멤", "서포트", "옐", "엘", "아이템", "스태프", "이벤트", "툴", "마스코트", "팬",
    )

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
     * OCR 원문에서 홀로라이브 OCG 카드번호 후보(예: hBP01-001, hSD05-003, hY01-001)를 추출합니다.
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
     * 카드번호가 가려졌을 때 이름/제목 기반 fallback 검색용 후보 라인을 추출합니다.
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
     * 추출된 OCR 텍스트를 DB와 대조하여 가장 확실한 카드를 반환합니다.
     * - allowNameFallback=false: 실시간 카메라 자동 스캔(오인식 방지를 위해 카드번호 정확 일치만 허용)
     * - allowNameFallback=true: 수동 촬영/앨범 이미지 인식(카드번호 우선, 실패 시 카드 이름 fallback)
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
                row.nameJa.contains(line, ignoreCase = true) || row.nameKo.contains(line, ignoreCase = true)
            }
            if (nameMatched != null) return nameMatched
        }
        return null
    }
}
