package com.smalltyrant.hocgh.data

import com.smalltyrant.hocgh.model.PrintRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CardOcrMatcherTest {
    @Test
    fun `extracts standard, typo-corrupted, and bare card numbers without leading h`() {
        val raw = """
            ホロライブオフィシャルカードゲーム
            ときのそら
            HBP0I-00O  h5D01 — 002  hY02 001  hBD24-010
            BP01-104   SD05-003     EB01-025
        """.trimIndent()
        val found = CardOcrMatcher.extractCardNumberCandidates(raw)
        assertTrue(found.contains("hBP01-000"))
        assertTrue(found.contains("hSD01-002"))
        assertTrue(found.contains("hY02-001"))
        assertTrue(found.contains("hBD24-010"))
        assertTrue(found.contains("hBP01-104"))
        assertTrue(found.contains("hSD05-003"))
        assertTrue(found.contains("hEB01-025"))
    }

    @Test
    fun `extracts compact card number with or without leading h`() {
        assertEquals(listOf("hBP09-001"), CardOcrMatcher.extractCardNumberCandidates("hBP09001 RR"))
        assertEquals(listOf("hBP08-002"), CardOcrMatcher.extractCardNumberCandidates("BP08002 C"))
    }

    @Test
    fun `resolves card number match without name fallback`() {
        val sora = PrintRow(printId = 42L, cardNumber = "hBP01-001", nameJa = "ときのそら", nameKo = "토키노 소라")
        val resolved = CardOcrMatcher.resolveCard(
            rawText = "ときのそら BP01-001",
            allowNameFallback = false,
            exactLookup = { q -> if (q == "hBP01-001") listOf(sora) else emptyList() },
            suggestLookup = { emptyList() },
        )
        assertNotNull(resolved)
        assertEquals(42L, resolved?.printId)
    }

    @Test
    fun `falls back to card name only when explicitly allowed in legacy resolver`() {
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

    @Test
    fun `multi-signal index matches Japanese and English only, ignores Korean, and disambiguates prints`() {
        val index = CardOcrMatcher.buildIndex(
            listOf(
                OcrCardCatalogRow(
                    printId = 1L,
                    cardNumber = "hBP01-001",
                    nameJa = "天音かなた",
                    nameKo = "아마네 카나타",
                    cardType = "推しホロメン",
                    jaText = "天音かなた\nカードタイプ 推しホロメン\nLIFE 5\n推しスキル\n[ホロパワー：-3]\nぎゅっぎゅっ\n相手のセンターホロメンの残りHPを50にする。",
                ),
                OcrCardCatalogRow(
                    printId = 2L,
                    cardNumber = "hBP01-009",
                    nameJa = "天音かなた",
                    nameKo = "아마네 카나타",
                    cardType = "ホロメン",
                    jaText = "天音かなた\nカードタイプ ホロメン\nHP 90\nBloomレベル\nDebut\nアーツ\nこんかなた～\u300040",
                ),
                OcrCardCatalogRow(
                    printId = 3L,
                    cardNumber = "hBP01-010",
                    nameJa = "天音かなた",
                    nameKo = "아마네 카나타",
                    cardType = "ホロメン",
                    jaText = "天音かなた\nカードタイプ ホロメン\nHP 60\nBloomレベル\nDebut\nコラボエフェクト\nお出かけ天使\nアーツ\n行ってきまーす\u300020",
                ),
                OcrCardCatalogRow(
                    printId = 4L,
                    cardNumber = "hBP01-104",
                    nameJa = "ふつうのパソコン",
                    nameKo = "보통 컴퓨터",
                    cardType = "サポート / アイテム",
                    jaText = "自分のデッキから、Debutホロメン1枚を公開し、ステージに出す。そしてデッキをシャッフルする。",
                ),
            ),
        )

        val supportMatch = index.match("サポート アイテム\nふつうのパソコン", isPhotoPick = false)
        assertEquals("hBP01-104", supportMatch.autoMatched?.cardNumber)

        val oshiMatch = index.match("推しホロメン LIFE 5\n天音かなた\nぎゅっぎゅっ", isPhotoPick = false)
        assertEquals("hBP01-001", oshiMatch.autoMatched?.cardNumber)

        val debutPMatch = index.match("Debut HP 90\n天音かなた\nこんかなた〜 40", isPhotoPick = false)
        assertEquals("hBP01-009", debutPMatch.autoMatched?.cardNumber)

        val debutUMatch = index.match("Debut HP 60\n天音かなた\nお出かけ天使\n行ってきまーす 20", isPhotoPick = false)
        assertEquals("hBP01-010", debutUMatch.autoMatched?.cardNumber)

        val ambiguous = index.match("Debut\n天音かなた", isPhotoPick = false)
        assertNull(ambiguous.autoMatched)
        assertTrue(ambiguous.candidates.size >= 2)

        val koreanOnly = index.match("아마네 카나타\n오시 스킬 꾹꾹\n보통 컴퓨터", isPhotoPick = false)
        assertNull(koreanOnly.autoMatched)
        assertTrue(koreanOnly.candidates.isEmpty())
    }
}
