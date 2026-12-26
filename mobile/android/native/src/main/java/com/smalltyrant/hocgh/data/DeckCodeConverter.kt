package com.smalltyrant.hocgh.data

import android.util.Base64
import com.smalltyrant.hocgh.model.DeckCardCandidate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets

// ──────────────────────────────────────────────
// HoloDuel 덱 코드 포맷
// O:<oshiID>|D:<id>x<n>,...|C:<id>x<n>,...
// → Base64 (Android-standard)
// ──────────────────────────────────────────────

object DeckCodeConverter {

    // ─── 카드 분류 helpers ───

    fun isOshi(card: DeckCardCandidate): Boolean =
        AppConfig.DeckRules.OSHI_TYPE_KEYWORDS.any { card.cardType.contains(it) }

    private fun isYellCardNumber(cardNumber: String): Boolean {
        val cn = cardNumber.trim()
        return cn.length >= 3 && cn.startsWith("HY", ignoreCase = true) && cn[2].isDigit()
    }

    fun isYell(card: DeckCardCandidate): Boolean {
        if (isOshi(card)) return false
        if (isYellCardNumber(card.cardNumber)) return true
        val c = card.color.lowercase()
        val t = card.cardType.lowercase()
        return AppConfig.DeckRules.YELL_KEYWORDS.any { kw -> c.contains(kw) || t.contains(kw) }
    }

    // ─── HoloDuel Export ───

    data class HoloDuelEntry(val cardNumber: String, val qty: Int)

    /**
     * entries: (cardNumber, qty, card) 목록 → HoloDuel Base64 코드
     * 오시 카드가 없으면 null 반환
     */
    fun exportHoloDuel(entries: List<Triple<String, Int, DeckCardCandidate>>): String? {
        var oshiId: String? = null
        val deckCounts = LinkedHashMap<String, Int>()
        val cheerCounts = LinkedHashMap<String, Int>()

        for ((cn, qty, card) in entries) {
            if (qty <= 0) continue
            when {
                isOshi(card) -> oshiId = cn
                isYell(card) -> cheerCounts[cn] = (cheerCounts[cn] ?: 0) + qty
                else         -> deckCounts[cn]  = (deckCounts[cn] ?: 0) + qty
            }
        }
        val oshi = oshiId ?: return null

        val deckPart  = deckCounts.entries.joinToString(",")  { "${it.key}x${it.value}" }
        val cheerPart = cheerCounts.entries.joinToString(",") { "${it.key}x${it.value}" }
        val raw = "O:$oshi|D:$deckPart|C:$cheerPart"
        return Base64.encodeToString(raw.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
    }

    // ─── HoloDuel Import ───

    data class HoloDuelDeck(
        val oshiCardNumber: String,
        val deckEntries: List<HoloDuelEntry>,
        val cheerEntries: List<HoloDuelEntry>,
    )

    fun importHoloDuel(code: String): HoloDuelDeck? {
        val trimmed = code.trim()
        val raw = runCatching {
            Base64.decode(trimmed, Base64.DEFAULT).toString(Charsets.UTF_8)
        }.getOrNull() ?: return null

        val parts = raw.split("|")
        if (parts.size != 3) return null

        val oshiPart  = parts.firstOrNull { it.startsWith("O:") } ?: return null
        val deckPart  = parts.firstOrNull { it.startsWith("D:") } ?: return null
        val cheerPart = parts.firstOrNull { it.startsWith("C:") } ?: return null

        val oshi = oshiPart.removePrefix("O:").trim()
        if (oshi.isEmpty()) return null

        fun parseEntries(str: String): List<HoloDuelEntry>? {
            val body = str.removePrefix(str.take(2))   // drop "D:" or "C:"
            if (body.isEmpty()) return emptyList()
            return body.split(",").map { token ->
                val p = token.split("x")
                if (p.size != 2) return null
                val qty = p[1].toIntOrNull()?.takeIf { it in 1..999 } ?: return null
                HoloDuelEntry(p[0], qty)
            }
        }

        val deck  = parseEntries(deckPart)  ?: return null
        val cheer = parseEntries(cheerPart) ?: return null
        return HoloDuelDeck(oshi, deck, cheer)
    }

    // ─── holoDelta Export / Import ───

    data class HoloDeltaEntry(val cardNumber: String, val qty: Int, val artIndex: Int)
    data class HoloDeltaDeck(
        val deckName: String?,
        val oshiCardNumber: String,
        val oshiArtIndex: Int,
        val deckEntries: List<HoloDeltaEntry>,
        val cheerEntries: List<HoloDeltaEntry>,
    )

    fun exportHoloDelta(entries: List<Triple<String, Int, DeckCardCandidate>>, title: String): String? {
        var oshi: JSONArray? = null
        val deck = JSONArray()
        val cheer = JSONArray()

        for ((cn, qty, card) in entries) {
            val artIndex = deltaArtIndex(card)
            val row = JSONArray().apply {
                put(cn)
                put(qty)
                put(artIndex)
            }
            when {
                isOshi(card) -> oshi = JSONArray().apply { put(cn); put(artIndex) }
                isYell(card) -> cheer.put(row)
                else -> deck.put(row)
            }
        }
        val oshiRow = oshi ?: return null

        return JSONObject().apply {
            put("deckName", title)
            put("oshi", oshiRow)
            put("deck", deck)
            put("cheerDeck", cheer)
        }.toString()
    }

    fun importHoloDelta(code: String): HoloDeltaDeck? {
        val trimmed = code.trim()
        if (trimmed.isEmpty()) return null

        val json = runCatching {
            if (trimmed.startsWith("{")) {
                JSONObject(trimmed)
            } else {
                val raw = decodeBase64UrlSafe(trimmed) ?: return null
                JSONObject(String(raw, StandardCharsets.UTF_8))
            }
        }.getOrNull() ?: return null

        val oshi = json.optJSONArray("oshi") ?: return null
        val oshiCardNumber = oshi.optString(0).takeIf { it.isNotEmpty() } ?: return null
        val oshiArtIndex = oshi.optInt(1, Int.MIN_VALUE).takeIf { it >= 0 } ?: return null

        fun parseList(key: String): List<HoloDeltaEntry>? {
            val arr = json.optJSONArray(key) ?: return emptyList()
            val result = mutableListOf<HoloDeltaEntry>()
            for (i in 0 until arr.length()) {
                val row = arr.optJSONArray(i) ?: return null
                val cardNumber = row.optString(0).takeIf { it.isNotEmpty() } ?: return null
                val qty = row.optInt(1, 0)
                if (qty !in 1..999) return null
                val artIndex = row.optInt(2, Int.MIN_VALUE).takeIf { it >= 0 } ?: return null
                result += HoloDeltaEntry(cardNumber, qty, artIndex)
            }
            return result
        }

        val deck = parseList("deck") ?: return null
        val cheer = parseList("cheerDeck") ?: return null
        val deckName = json.optString("deckName", "").trim().ifEmpty { null }

        return HoloDeltaDeck(
            deckName = deckName,
            oshiCardNumber = oshiCardNumber,
            oshiArtIndex = oshiArtIndex,
            deckEntries = deck,
            cheerEntries = cheer,
        )
    }

    // ─── Bushiroad (DeckLog) ───

    /** 부시나비 DeckLog 서버 구분 (일본 / 글로벌 일본어판 / 글로벌 영문판) */
    enum class BushiServer(
        val label: String,
        val subtitle: String,
        val gameTitleId: Int,
        val viewBaseUrl: String,
        val usesEnglishManageId: Boolean,
    ) {
        JAPAN(
            label = "일본 (JP)",
            subtitle = "decklog.bushiroad.com",
            gameTitleId = AppConfig.External.DECK_LOG_GAME_TITLE_ID_JP,
            viewBaseUrl = AppConfig.External.DECK_LOG_JP_VIEW_BASE_URL,
            usesEnglishManageId = false,
        ),
        GLOBAL_JP(
            label = "글로벌 (일본어 카드)",
            subtitle = "decklog-en.bushiroad.com/ja",
            gameTitleId = AppConfig.External.DECK_LOG_GAME_TITLE_ID_GLOBAL_JP,
            viewBaseUrl = AppConfig.External.DECK_LOG_GLOBAL_JP_VIEW_BASE_URL,
            usesEnglishManageId = false,
        ),
        GLOBAL_EN(
            label = "글로벌 (영문 카드)",
            subtitle = "decklog-en.bushiroad.com",
            gameTitleId = AppConfig.External.DECK_LOG_GAME_TITLE_ID_GLOBAL_EN,
            viewBaseUrl = AppConfig.External.DECK_LOG_GLOBAL_EN_VIEW_BASE_URL,
            usesEnglishManageId = true,
        ),
    }

    data class BushiCard(val cardNumber: String, val num: Int, val manageId: String)
    data class BushiDeck(
        val deckId: String,
        val title: String,
        val pList: List<BushiCard>,
        val list: List<BushiCard>,
        val subList: List<BushiCard>,
    )

    fun detectBushiServerFromInput(rawInput: String): BushiServer? {
        val lower = rawInput.trim().lowercase()
        return when {
            lower.startsWith("${AppConfig.External.DECK_LOG_GLOBAL_JP_VIEW_BASE_URL}/") -> BushiServer.GLOBAL_JP
            lower.startsWith("${AppConfig.External.DECK_LOG_GLOBAL_EN_VIEW_BASE_URL}/") -> BushiServer.GLOBAL_EN
            lower.startsWith("${AppConfig.External.DECK_LOG_JP_VIEW_BASE_URL}/") -> BushiServer.JAPAN
            else -> null
        }
    }

    /** DeckLog 코드 또는 URL → BushiDeck  (IO 디스패처에서 실행) */
    suspend fun fetchBushiDeck(
        codeOrURL: String,
        server: BushiServer? = null,
    ): BushiDeck = withContext(Dispatchers.IO) {
        val normalizedCode = normalizeBushiCode(codeOrURL)
        require(normalizedCode.isNotEmpty() && normalizedCode.all { it.isLetterOrDigit() }) {
            "올바르지 않은 부시나비 코드입니다."
        }
        val detectedServer = detectBushiServerFromInput(codeOrURL) ?: server

        val apiUrl = URL("${AppConfig.External.DECK_CONVERT_PROXY_BASE_URL}/view-deck")
        val conn = apiUrl.openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json")
        conn.setRequestProperty("User-Agent", AppConfig.External.DECK_LOG_USER_AGENT)
        conn.connectTimeout = AppConfig.Network.DECK_LOG_CONNECT_TIMEOUT_MS
        conn.readTimeout    = AppConfig.Network.DECK_LOG_READ_TIMEOUT_MS

        try {
            val body = JSONObject().apply {
                if (detectedServer != null) {
                    put("game_title_id", detectedServer.gameTitleId)
                } else {
                    put("game_title_id", JSONObject.NULL)
                }
                put("code", normalizedCode)
            }.toString()
            OutputStreamWriter(conn.outputStream).use { it.write(body) }

            val code = conn.responseCode
            val text = if (code in 200..299) {
                conn.inputStream.bufferedReader().use { it.readText() }
            } else {
                val errBody = conn.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty().take(200)
                throw java.io.IOException("부시나비 조회 HTTP $code${if (errBody.isNotBlank()) ": $errBody" else ""}")
            }
            parseBushiResponse(text, normalizedCode)
        } finally {
            conn.disconnect()
        }
    }

    /** 현재 덱 → DeckLog 업로드 → URL 반환  (IO 디스패처에서 실행) */
    suspend fun publishBushiDeck(
        entries: List<Triple<String, Int, DeckCardCandidate>>,
        title: String,
        server: BushiServer = BushiServer.JAPAN,
        manageIdLookup: (Long) -> Int?,
        manageIdEnLookup: (String, String) -> Int? = { _, _ -> null },
    ): String = withContext(Dispatchers.IO) {

        val pList   = JSONArray()
        val mainList = JSONArray()
        val subList = JSONArray()
        val missingEnCards = mutableListOf<String>()

        for ((cn, qty, card) in entries) {
            val midInt = if (server.usesEnglishManageId) {
                val enId = manageIdEnLookup(cn, card.rarity)
                if (enId == null) {
                    missingEnCards += cn
                }
                enId
            } else {
                val illustrationMid = card.illustrations
                    .firstOrNull { it.rarity.equals(card.rarity, ignoreCase = true) }
                    ?.manageIdJp
                illustrationMid ?: manageIdLookup(card.printId)
            }
            val mid = midInt?.toString() ?: ""
            val item = JSONObject().apply {
                put("card_number", cn)
                put("num", qty)
                put("manage_id", mid)
            }
            when {
                isOshi(card) -> pList.put(item)
                isYell(card) -> subList.put(item)
                else         -> mainList.put(item)
            }
        }

        if (server.usesEnglishManageId && missingEnCards.isNotEmpty()) {
            val sample = missingEnCards.distinct().take(3).joinToString(", ")
            error("글로벌 영문판 미출시 카드가 포함되어 있습니다 ($sample). '글로벌 (일본어 카드)' 서버를 선택해 주세요.")
        }

        val safeTitle = title.take(AppConfig.External.DECK_LOG_MAX_TITLE_LENGTH).ifBlank { "덱" }
        val body = JSONObject().apply {
            put("game_title_id", server.gameTitleId)
            put("deck_id", "")
            put("title", safeTitle)
            put("p_list", pList)
            put("list", mainList)
            put("sub_list", subList)
        }.toString()

        val apiUrl  = URL("${AppConfig.External.DECK_CONVERT_PROXY_BASE_URL}/publish-deck")
        val conn = apiUrl.openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json")
        conn.setRequestProperty("User-Agent", AppConfig.External.DECK_LOG_USER_AGENT)
        conn.connectTimeout = AppConfig.Network.DECK_LOG_CONNECT_TIMEOUT_MS
        conn.readTimeout    = AppConfig.Network.DECK_LOG_READ_TIMEOUT_MS

        val respText = try {
            OutputStreamWriter(conn.outputStream).use { it.write(body) }
            val code = conn.responseCode
            if (code in 200..299) {
                conn.inputStream.bufferedReader().use { it.readText() }
            } else {
                val errBody = conn.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty().take(200)
                throw java.io.IOException("부시나비 업로드 HTTP $code${if (errBody.isNotBlank()) ": $errBody" else ""}")
            }
        } finally {
            conn.disconnect()
        }

        val json = JSONObject(respText)
        val deckId = json.optString("deck_id", "").takeIf { it.isNotEmpty() }
            ?: error("부시나비 업로드 실패: ${respText.take(200)}")

        "${server.viewBaseUrl}/$deckId"
    }

    // ─── private helpers ───

    fun normalizeBushiCode(rawInput: String): String {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return ""

        val lower = trimmed.lowercase()
        val matchedPrefix = AppConfig.External.DECK_LOG_VIEW_PREFIXES.firstOrNull { lower.startsWith(it) }
        val extracted = if (matchedPrefix != null) trimmed.drop(matchedPrefix.length) else trimmed

        val withoutQuery = extracted.substringBefore('?')
        val withoutHash = withoutQuery.substringBefore('#')
        return withoutHash.trim().trim('/').lowercase()
    }

    private fun decodeBase64UrlSafe(text: String): ByteArray? {
        var fixed = text.replace('-', '+').replace('_', '/')
        val rem = fixed.length % 4
        if (rem != 0) {
            fixed += "=".repeat(4 - rem)
        }
        return runCatching {
            Base64.decode(fixed, Base64.DEFAULT)
        }.getOrNull()
    }

    private fun deltaArtIndex(card: DeckCardCandidate): Int {
        if (card.illustrations.isEmpty()) return 0
        val idx = card.illustrations.indexOfFirst { it.rarity.equals(card.rarity, ignoreCase = true) }
        return if (idx >= 0) idx else 0
    }

    private fun parseBushiResponse(text: String, code: String): BushiDeck {
        val json = JSONObject(text)
        require(json.has("deck_id")) { "덱을 찾을 수 없습니다. 코드: $code" }

        fun parseList(key: String): List<BushiCard> {
            val arr = json.optJSONArray(key) ?: return emptyList()
            val result = mutableListOf<BushiCard>()
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val cn  = item.optString("card_number").takeIf { it.isNotEmpty() } ?: continue
                val num = item.optInt("num", 0).takeIf { it in 1..999 } ?: continue
                val mid = item.optString("manage_id", "")
                result += BushiCard(cn, num, mid)
            }
            return result
        }

        return BushiDeck(
            deckId  = json.optString("deck_id", code),
            title   = json.optString("title", ""),
            pList   = parseList("p_list"),
            list    = parseList("list"),
            subList = parseList("sub_list"),
        )
    }
}
