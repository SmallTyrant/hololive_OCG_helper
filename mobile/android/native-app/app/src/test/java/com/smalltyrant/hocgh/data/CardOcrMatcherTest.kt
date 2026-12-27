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

    @Test
    fun `hashtags do not hijack Holomen OCR into tag-named support cards and fuzzy kanji matches Raden`() {
        val index = CardOcrMatcher.buildIndex(
            listOf(
                OcrCardCatalogRow(
                    printId = 10L,
                    cardNumber = "hBP04-020",
                    nameJa = "儒烏風亭らでん",
                    nameKo = "주우후테이 라덴",
                    cardType = "ホロメン",
                    jaText = "儒烏風亭らでん\nカードタイプ ホロメン\nタグ\n#DEV_IS #ReGLOSS #お酒\nHP 110\nBloomレベル\nDebut\nアーツ\n儒烏風亭一門は前座見習い！\u300020",
                ),
                OcrCardCatalogRow(
                    printId = 11L,
                    cardNumber = "hBP04-021",
                    nameJa = "儒烏風亭らでん",
                    nameKo = "주우후테이 라덴",
                    cardType = "ホロメン",
                    jaText = "儒烏風亭らでん\nカードタイプ ホロメン\nタグ\n#DEV_IS #ReGLOSS #お酒\nHP 90\nBloomレベル\nDebut",
                ),
                OcrCardCatalogRow(
                    printId = 12L,
                    cardNumber = "hBP04-022",
                    nameJa = "儒烏風亭らでん",
                    nameKo = "주우후테이 라덴",
                    cardType = "ホロメン",
                    jaText = "儒烏風亭らでん\nカードタイプ ホロメン\nタグ\n#DEV_IS #ReGLOSS #お酒\nHP 160\nBloomレベル\n1st",
                ),
                OcrCardCatalogRow(
                    printId = 13L,
                    cardNumber = "hPR-002",
                    nameJa = "ReGLOSS",
                    nameKo = "ReGLOSS",
                    cardType = "サポート / イベント",
                    jaText = "ReGLOSS\nカードタイプ サポート\n自分のデッキから、#ReGLOSSを持つホロメンを好きな枚数公開し、手札に加える。",
                ),
                OcrCardCatalogRow(
                    printId = 14L,
                    cardNumber = "hBP08-101",
                    nameJa = "We are ReGLOSS",
                    nameKo = "We are ReGLOSS",
                    cardType = "サポート / イベント",
                    jaText = "We are ReGLOSS\nカードタイプ サポート\n自分のデッキから、#ReGLOSSを持つホロメン2枚を公開し、手札に加える。LIMITED:ターンに1枚しか使えない。",
                ),
            ),
        )

        // 1) 태그 줄만 인식됐을 때 ReGLOSS / We are ReGLOSS 서포트 카드로 오인식되면 안 됨
        val tagOnly = index.match("#DEV_IS #ReGLOSS #お酒", isPhotoPick = false)
        assertNull(tagOnly.autoMatched)
        assertTrue(tagOnly.candidates.isEmpty())

        // 2) 라덴 한자 1글자 오인식(烏->鳥) + Debut + HP 110 + #ReGLOSS 태그 -> 라덴 hBP04-020이 1위
        val radenMisread = index.match("Debut\n儒鳥風亭らでん\nHP 110\n#DEV_IS #ReGLOSS #お酒", isPhotoPick = false)
        assertEquals("hBP04-020", radenMisread.candidates.firstOrNull()?.row?.cardNumber)

        // 3) 라덴 히라가나 꼬리(らでん) + Debut + HP 110 -> 라덴 hBP04-020이 1위
        val radenKana = index.match("Debut\nらでん\nHP 110\n#DEV_IS #ReGLOSS #お酒", isPhotoPick = false)
        assertEquals("hBP04-020", radenKana.candidates.firstOrNull()?.row?.cardNumber)

        // 4) 실제 서포트 카드 ReGLOSS / We are ReGLOSS 촬영 시에는 정상 인식
        val realRegloss = index.match("サポート イベント\nReGLOSS\n#ReGLOSSを持つホロメンを好きな枚数公開し", isPhotoPick = false)
        assertEquals("hPR-002", realRegloss.autoMatched?.cardNumber)

        val realWeAre = index.match("サポート イベント LIMITED\nWe are ReGLOSS\n#ReGLOSSを持つホロメン2枚を公開し", isPhotoPick = false)
        assertEquals("hBP08-101", realWeAre.autoMatched?.cardNumber)

        // 5) fallback extractNameCandidates도 #태그 줄을 제외
        val nameCands = CardOcrMatcher.extractNameCandidates("#DEV_IS #ReGLOSS #お酒\n儒烏風亭らでん")
        assertEquals(listOf("儒烏風亭らでん"), nameCands)
    }

    @Test
    fun `unzoned matching handles top-art event support cards, ignores quoted cross-card refs, and blocks single-effect false jumps`() {
        val index = CardOcrMatcher.buildIndex(
            listOf(
                OcrCardCatalogRow(
                    printId = 20L,
                    cardNumber = "hBP04-020",
                    nameJa = "儒烏風亭らでん",
                    nameKo = "주우후테이 라덴",
                    cardType = "ホロメン",
                    jaText = "儒烏風亭らでん\nカードタイプ ホロメン\nタグ\n#DEV_IS #ReGLOSS #お酒\nHP 110\nBloomレベル\nDebut\nアーツ\n儒烏風亭一門は前座見習い！\u300020",
                ),
                OcrCardCatalogRow(
                    printId = 21L,
                    cardNumber = "hBP01-076",
                    nameJa = "星街すいせい",
                    nameKo = "호시마치 스이세이",
                    cardType = "ホロメン",
                    jaText = "星街すいせい\nカードタイプ ホロメン\nHP 100\nBloomレベル\nDebut\nアーツ\n彗星のごとく\u300030\n自分の推しホロメンが〈儒烏風亭らでん〉なら、デッキを1枚引く。",
                ),
                OcrCardCatalogRow(
                    printId = 22L,
                    cardNumber = "hBP01-104",
                    nameJa = "ふつうのパソコン",
                    nameKo = "보통 컴퓨터",
                    cardType = "サポート / アイテム",
                    jaText = "自分のデッキから、Debutホロメン1枚を公開し、ステージに出す。そしてデッキをシャッフルする。",
                ),
                OcrCardCatalogRow(
                    printId = 23L,
                    cardNumber = "hBP02-084",
                    nameJa = "みっころね24",
                    nameKo = "밋코로네24",
                    cardType = "サポート / イベント",
                    jaText = "自分のデッキを2枚引く。その後、サイコロを1回振り、出た目が奇数の時、さらに1枚引く。LIMITED：ターンに1枚しか使えない。",
                ),
            ),
        )

        // 1) 상단 일러스트·중단 타이틀 구조의 이벤트/서포트 카드도 영역 제한 없이 즉시 확정
        val eventCard = index.match("みっころね24\n自分のデッキを2枚引く。LIMITED：ターンに1枚しか使えない。", isPhotoPick = false)
        assertEquals("hBP02-084", eventCard.autoMatched?.cardNumber)

        // 2) 효과 본문 내 〈타 카드명〉 언급 및 '自分の推しホロメン' 문구가 있어도 본래 카드(星街すいせい)로 정확히 확정
        val crossRef = index.match(
            "Debut 星街すいせい HP 100\n彗星のごとく 30\n自分の推しホロメンが〈儒烏風亭らでん〉なら、デッキを1枚引く。",
            isPhotoPick = false,
        )
        assertEquals("hBP01-076", crossRef.autoMatched?.cardNumber)

        // 3) 이름·스킬명 없이 단일 효과 문장 1개만 잡힌 경우 멋대로 자동 확정되지 않음
        val singleClauseOnly = index.match("自分のデッキから、Debutホロメン1枚を公開し", isPhotoPick = false)
        assertNull(singleClauseOnly.autoMatched)
        assertTrue(singleClauseOnly.candidates.all { !it.isAutoLockable })
    }
}
