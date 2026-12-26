package com.smalltyrant.hocgh.data

import com.smalltyrant.hocgh.model.PrintRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CardOcrMatcherTest {
    @Test
    fun `extracts standard and typo-corrupted card numbers`() {
        val raw = """
            ホロライブオフィシャルカードゲーム
            ときのそら
            HBP0I-00O  h5D01 — 002  hY02 001  hBD24-010
        """.trimIndent()
        val found = CardOcrMatcher.extractCardNumberCandidates(raw)
        assertTrue(found.contains("hBP01-000"))
        assertTrue(found.contains("hSD01-002"))
        assertTrue(found.contains("hY02-001"))
        assertTrue(found.contains("hBD24-010"))
    }

    @Test
    fun `extracts compact card number without dash`() {
        val found = CardOcrMatcher.extractCardNumberCandidates("hBP09001 RR")
        assertEquals(listOf("hBP09-001"), found)
    }

    @Test
    fun `resolves card number match without name fallback`() {
        val sora = PrintRow(printId = 42L, cardNumber = "hBP01-001", nameJa = "ときのそら", nameKo = "토키노 소라")
        val resolved = CardOcrMatcher.resolveCard(
            rawText = "ときのそら hBP01-001",
            allowNameFallback = false,
            exactLookup = { q -> if (q == "hBP01-001") listOf(sora) else emptyList() },
            suggestLookup = { emptyList() },
        )
        assertNotNull(resolved)
        assertEquals(42L, resolved?.printId)
    }

    @Test
    fun `falls back to card name only when explicitly allowed`() {
        val suisei = PrintRow(printId = 77L, cardNumber = "hBP01-076", nameJa = "星街すいせい", nameKo = "호시마치 스이세이")
        val strictResult = CardOcrMatcher.resolveCard(
            rawText = "HP 100\n星街すいせい",
            allowNameFallback = false,
            exactLookup = { q -> if (q == "星街すいせい") listOf(suisei) else emptyList() },
            suggestLookup = { emptyList() },
        )
        assertNull(strictResult)

        val fallbackResult = CardOcrMatcher.resolveCard(
            rawText = "HP 100\n星街すいせい",
            allowNameFallback = true,
            exactLookup = { q -> if (q == "星街すいせい") listOf(suisei) else emptyList() },
            suggestLookup = { emptyList() },
        )
        assertEquals(77L, fallbackResult?.printId)
    }
}
