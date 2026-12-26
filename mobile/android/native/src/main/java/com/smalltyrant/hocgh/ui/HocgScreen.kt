package com.smalltyrant.hocgh.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CropFree
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Style
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.text.input.ImeAction
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.core.graphics.drawable.toBitmap
import coil.compose.AsyncImage
import coil.ImageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.smalltyrant.hocgh.data.AppPaths
import com.smalltyrant.hocgh.data.DeckCodeConverter
import com.smalltyrant.hocgh.data.DeckStorage
import com.smalltyrant.hocgh.data.AppConfig
import com.smalltyrant.hocgh.data.DbRepository
import com.smalltyrant.hocgh.model.DeckEntryRecord
import com.smalltyrant.hocgh.model.HocgUiState
import com.smalltyrant.hocgh.model.IllustrationOption
import com.smalltyrant.hocgh.model.ImageState
import com.smalltyrant.hocgh.model.DeckLibraryRecord
import com.smalltyrant.hocgh.model.PrintRow
import com.smalltyrant.hocgh.model.SearchMode
import com.smalltyrant.hocgh.model.DeckCardCandidate
import com.smalltyrant.hocgh.model.SavedDeckRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import java.util.Locale
import java.util.UUID

private val SECTION_LABELS = listOf(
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
)
private val SECTION_LABELS_SORTED = SECTION_LABELS.sortedByDescending { it.length }
private val JAPANESE_CHAR_REGEX = Regex("[\\u3040-\\u30ff\\u31f0-\\u31ff\\u3400-\\u4dbf\\u4e00-\\u9fff\\uf900-\\ufaff々〆ヵヶ]")
private val KO_SECTION_MARKER_REGEX = Regex(
    "서포트 / 아이템|서포트 / 스태프|서포트 / 이벤트|서포트 / 툴|서포트 / 마스코트|서포트 / 팬|SP 오시 스킬|오시 스테이지 스킬|오시 스킬|콜라보 이펙트|블룸 이펙트|기프트|엑스트라|아츠(?=\\s+(?![+\\-]\\d)\\S)|#",
)
private val JA_SECTION_MARKER_REGEX = Regex(
    "SP推しスキル|推しステージスキル|推しスキル|コラボエフェクト|ブルームエフェクト|ギフト|エクストラ|アーツ(?=\\s+(?![+\\-]\\d)\\S)|カードタイプ|タグ|レアリティ|能力テキスト|バトンタッチ(?=\\s|$)|#",
)
private val TAG_TOKEN_REGEX = Regex("#[^\\s#]+")
private val JA_TAG_OBJECT_SPLIT_REGEX = Regex("^(#[^\\s#を]+(?:\\s+[^\\s#を]+)*)(を.+)$")
private val KO_METADATA_TOKEN_SET = setOf(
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
)
private val JA_METADATA_TOKEN_SET = setOf(
    "レベル",
    "hp",
    "life",
    "1st",
    "2nd",
    "debut",
    "buzz",
)
private val KO_DETAIL_REPLACEMENTS = listOf(
    "【SP 오시 스킬】" to "SP 오시 스킬",
    "【오시 스테이지 스킬】" to "오시 스테이지 스킬",
    "【오시 스킬】" to "오시 스킬",
    "【콜라보 이펙트】" to "콜라보 이펙트",
    "【블룸 이펙트】" to "블룸 이펙트",
    "【기프트】" to "기프트",
    "【아츠】" to "아츠",
    "【엑스트라】" to "엑스트라",
)
private val JA_DETAIL_REPLACEMENTS = listOf(
    "【SP推しスキル】" to "SP推しスキル",
    "【推しスキル】" to "推しスキル",
    "【コラボエフェクト】" to "コラボエフェクト",
    "【ブルームエフェクト】" to "ブルームエフェクト",
    "【ギフト】" to "ギフト",
    "【エクストラ】" to "エクストラ",
    "【アーツ】" to "アーツ",
    "【カードタイプ】" to "カードタイプ",
    "【タグ】" to "タグ",
    "【レアリティ】" to "レアリティ",
    "【能力テキスト】" to "能力テキスト",
    "【バトンタッチ】" to "バトンタッチ",
    "【色】" to "色",
)
private val BULLET_SQUARE_SPLIT_REGEX = Regex("(?<!^)(?<!\\n)\\s*■\\s*")
private val KO_LINE_BREAK_PATTERNS = listOf(
    Regex("\\s*SP 오시 스킬\\s*") to "\nSP 오시 스킬\n",
    Regex("\\s*오시 스테이지 스킬\\s*") to "\n오시 스테이지 스킬\n",
    Regex("\\s*(?<!SP )오시 스킬\\s*") to "\n오시 스킬\n",
    Regex("\\s*콜라보 이펙트\\s*") to "\n콜라보 이펙트\n",
    Regex("\\s*기프트\\s*") to "\n기프트\n",
    Regex("\\s*엑스트라\\s*") to "\n엑스트라\n",
    Regex("\\s*아츠(?=\\s+(?![+\\-]\\d)\\S)\\s*") to "\n아츠\n",
    Regex("\\s*■\\s*") to "\n■",
    Regex("\\s+#") to "\n#",
)
private val JA_LINE_BREAK_PATTERNS = listOf(
    Regex("\\s*SP推しスキル\\s*") to "\nSP推しスキル\n",
    Regex("\\s*推しステージスキル\\s*") to "\n推しステージスキル\n",
    Regex("\\s*(?<!SP)推しスキル\\s*") to "\n推しスキル\n",
    Regex("\\s*コラボエフェクト\\s*") to "\nコラボエフェクト\n",
    Regex("\\s*ブルームエフェクト\\s*") to "\nブルームエフェクト\n",
    Regex("\\s*ギフト\\s*") to "\nギフト\n",
    Regex("\\s*エクストラ\\s*") to "\nエクストラ\n",
    Regex("\\s*アーツ(?=\\s+(?![+\\-]\\d)\\S)\\s*") to "\nアーツ\n",
    Regex("\\s*カードタイプ\\s*") to "\nカードタイプ\n",
    Regex("\\s*タグ\\s*") to "\nタグ\n",
    Regex("\\s*レアリティ\\s*") to "\nレアリティ\n",
    Regex("\\s*能力テキスト\\s*") to "\n能力テキスト\n",
    Regex("\\s*バトンタッチ(?=\\s|$)\\s*") to "\nバトンタッチ\n",
    Regex("(?:^|\\s)色(?=\\s+\\S)") to "\n色\n",
    Regex("\\s*■\\s*") to "\n■",
    Regex("\\s+#") to "\n#",
)

private val DETAIL_PREFIX_PATTERN = Regex(
    pattern = """^(?:(?:.+?)\s+)?(?:서포트|サポート)\s*[/／]\s*(?:아이템|스태프|이벤트|이벤타|툴|마스코트|팬|アイテム|スタッフ|イベント|ツール|マスコット|ファン)(?=$|\s|[/／:：(\[])""",
)

private val INLINE_TAG_PATTERN = Regex(pattern = """#[\p{L}\p{N}_]+""")
private val HTML_TAG_REGEX = Regex("<[^>]+>", RegexOption.IGNORE_CASE)
private val WIDTH_ARTIFACT_REGEX = Regex("""(?i)\bwidth\s*=\s*\d+%?>?""")
private const val MW_PLACEHOLDER = "\uFFFF"
private val KO_MW_TAG_PATTERNS = listOf(
    Regex("#ID\\s+\\d+기생"),
    Regex("#[^\\s#]+['']s\\s+[^\\s#]+"),
    Regex("#비밀\\s+결사\\s+[Hh]oloX"),
    Regex("#FLOW\\s+GLOW"),
)
private val SCALAR_METADATA_PATTERN = Regex("^(hp\\s*\\d{2,3}|(1st|2nd)\\s*\\d{2,3})$", RegexOption.IGNORE_CASE)
private val DIGIT_TOKEN_PATTERN = Regex("^\\d{2,3}$")

private enum class DetailTextLanguage {
    KOREAN,
    JAPANESE,
}

private enum class DeckImportMode(val label: String) {
    HOLODUEL("홀로듀얼"),
    BUSHIROAD_GL("부시나비GL"),
    BUSHIROAD_JP("부시나비JP"),
}

private enum class AppBottomTab(val label: String) {
    SEARCH("카드 검색"),
    DECK("덱 빌딩"),
    MENU("메뉴"),
}

private enum class DeckCardFilter(val label: String) {
    ALL("전체"),
    OSHI("오시"),
    NORMAL("일반"),
    YELL("옐"),
    SKILL("스킬"),
}

private data class ResponsiveUiMetrics(
    val screenPadding: Dp,
    val sectionSpacing: Dp,
    val inputHeight: Dp,
    val searchDropdownMaxHeight: Dp,
    val deckCandidatesHeight: Dp,
    val detailImageWidth: Dp,
    val detailImageHeight: Dp,
    val candidateThumbWidth: Dp,
    val candidateThumbHeight: Dp,
    val selectedThumbWidth: Dp,
    val selectedThumbHeight: Dp,
    val deckListThumbWidth: Dp,
    val deckListThumbHeight: Dp,
    val bottomBarHorizontalPadding: Dp,
    val actionButtonHorizontalPadding: Dp,
    val actionButtonVerticalPadding: Dp,
    val searchModeChipHorizontalPadding: Dp,
    val searchModeChipVerticalPadding: Dp,
    val deckQtyButtonSize: Dp,
)

@Composable
private fun rememberResponsiveUiMetrics(): ResponsiveUiMetrics {
    val config = LocalConfiguration.current
    val w = config.screenWidthDp.coerceAtLeast(320).toFloat()
    val h = config.screenHeightDp.coerceAtLeast(560).toFloat()
    return remember(w, h) {
        val detailW = (w * 0.33f).coerceIn(108f, 164f)
        val candW = (w * 0.095f).coerceIn(32f, 46f)
        val selW = (w * 0.125f).coerceIn(42f, 58f)
        val listW = (w * 0.105f).coerceIn(36f, 50f)
        ResponsiveUiMetrics(
            screenPadding = (w * 0.028f).coerceIn(8f, 16f).dp,
            sectionSpacing = (h * 0.009f).coerceIn(6f, 12f).dp,
            inputHeight = (h * 0.052f).coerceIn(38f, 48f).dp,
            searchDropdownMaxHeight = (h * 0.24f).coerceIn(150f, 260f).dp,
            deckCandidatesHeight = (h * 0.26f).coerceIn(165f, 290f).dp,
            detailImageWidth = detailW.dp,
            detailImageHeight = (detailW * 88f / 63f).dp,
            candidateThumbWidth = candW.dp,
            candidateThumbHeight = (candW * 88f / 63f).dp,
            selectedThumbWidth = selW.dp,
            selectedThumbHeight = (selW * 88f / 63f).dp,
            deckListThumbWidth = listW.dp,
            deckListThumbHeight = (listW * 88f / 63f).dp,
            bottomBarHorizontalPadding = (w * 0.04f).coerceIn(12f, 22f).dp,
            actionButtonHorizontalPadding = (w * 0.026f).coerceIn(8f, 14f).dp,
            actionButtonVerticalPadding = (h * 0.009f).coerceIn(6f, 10f).dp,
            searchModeChipHorizontalPadding = (w * 0.036f).coerceIn(12f, 18f).dp,
            searchModeChipVerticalPadding = (h * 0.010f).coerceIn(7f, 11f).dp,
            deckQtyButtonSize = (w * 0.11f).coerceIn(38f, 48f).dp,
        )
    }
}

private fun isSupportCard(card: DeckCardCandidate): Boolean {
    val t = card.cardType.lowercase()
    return t.contains("서포트") || t.contains("サポート") || t.contains("support")
}

private fun matchesDeckCardFilter(card: DeckCardCandidate, filter: DeckCardFilter): Boolean {
    return when (filter) {
        DeckCardFilter.ALL -> true
        DeckCardFilter.OSHI -> isOshi(card)
        DeckCardFilter.YELL -> !isOshi(card) && isYell(card)
        DeckCardFilter.SKILL -> !isOshi(card) && !isYell(card) && isSupportCard(card)
        DeckCardFilter.NORMAL -> !isOshi(card) && !isYell(card) && !isSupportCard(card)
    }
}

@Composable
private fun CompactInputField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    height: Dp = 42.dp,
    enabled: Boolean = true,
    leadingContent: (@Composable () -> Unit)? = null,
    trailingContent: (@Composable () -> Unit)? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
    keyboardActions: KeyboardActions = KeyboardActions.Default,
) {
    val colorScheme = MaterialTheme.colorScheme
    Row(
        modifier = modifier
            .height(height)
            .clip(RoundedCornerShape(50))
            .background(colorScheme.surfaceVariant.copy(alpha = 0.45f))
            .border(BorderStroke(1.dp, colorScheme.outlineVariant), RoundedCornerShape(50))
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        leadingContent?.invoke()
        Box(
            modifier = Modifier.weight(1f),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (value.isEmpty()) {
                Text(
                    text = placeholder,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colorScheme.onSurfaceVariant.copy(alpha = 0.68f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                enabled = enabled,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = colorScheme.onSurface),
                cursorBrush = SolidColor(colorScheme.primary),
                keyboardOptions = keyboardOptions,
                keyboardActions = keyboardActions,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        trailingContent?.invoke()
    }
}

private data class DeckEntryUi(
    val card: DeckCardCandidate,
    val qty: Int,
    val maxPerCard: Int,
    /** 사용자가 선택한 레어리티. null 이면 기본값(card.rarity) 사용. */
    val selectedRarity: String? = null,
) {
    val displayRarity: String get() = selectedRarity ?: card.selectableIllustrations.firstOrNull()?.rarity.orEmpty()

    val effectiveImageUrl: String get() {
        val rarity = selectedRarity ?: card.selectableIllustrations.firstOrNull()?.rarity ?: return card.imageUrl
        val option = card.selectableIllustrations.firstOrNull { it.rarity == rarity }
        return if (option != null && option.imageUrl.isNotEmpty()) option.imageUrl else card.imageUrl
    }

    val effectiveManageId: Int? get() {
        val rarity = selectedRarity ?: card.selectableIllustrations.firstOrNull()?.rarity ?: return null
        return card.selectableIllustrations.firstOrNull { it.rarity == rarity }?.manageIdJp
            ?: card.illustrations.firstOrNull { it.rarity == rarity }?.manageIdJp
    }
}

private data class DeckUi(
    val id: String,
    val title: String,
    val entries: List<DeckEntryUi>,
    val updatedAt: Long,
)

private fun unresolvedDeckCard(entry: DeckEntryRecord): DeckCardCandidate {
    val cardNumber = entry.cardNumber.ifBlank { "UNKNOWN-${entry.printId}" }
    val inferredType = if (isYellCardNumber(cardNumber)) "エール" else ""
    val inferredRarity = entry.selectedRarity.orEmpty()
    val inferredId = if (entry.printId > 0) entry.printId else -kotlin.math.abs(cardNumber.hashCode().toLong()).coerceAtLeast(1L)
    return DeckCardCandidate(
        printId = inferredId,
        cardNumber = cardNumber,
        nameJa = cardNumber,
        nameKo = "미복원 카드",
        imageUrl = "",
        cardType = inferredType,
        color = if (inferredType.isNotEmpty()) "옐" else "",
        rarity = inferredRarity,
        koText = "업데이트 후 현재 DB와 매칭되지 않아 원본 덱 엔트리를 보존한 카드입니다.",
        jaText = "",
        illustrations = emptyList(),
    )
}

private fun isYellCardNumber(cardNumber: String): Boolean {
    val cn = cardNumber.trim()
    return cn.length >= 3 && cn.startsWith("HY", ignoreCase = true) && cn[2].isDigit()
}

private fun isOshi(card: DeckCardCandidate): Boolean =
    AppConfig.DeckRules.OSHI_TYPE_KEYWORDS.any { card.cardType.contains(it) }
private fun isYell(card: DeckCardCandidate): Boolean {
    if (isOshi(card)) {
        return false
    }
    if (isYellCardNumber(card.cardNumber)) {
        return true
    }
    val c = card.color.lowercase()
    val t = card.cardType.lowercase()
    return AppConfig.DeckRules.YELL_KEYWORDS.any { kw -> c.contains(kw) || t.contains(kw) }
}

private fun hasUnlimitedPerCardRule(card: DeckCardCandidate): Boolean {
    val normalizedKo = card.koText
        .lowercase()
        .filterNot { it.isWhitespace() }
    val normalizedJa = card.jaText
        .filterNot { it.isWhitespace() }
    return AppConfig.DeckRules.UNLIMITED_KO_PHRASES.any { normalizedKo.contains(it) } ||
        normalizedJa.contains(AppConfig.DeckRules.UNLIMITED_JA_FULL_PHRASE) ||
        (normalizedJa.contains(AppConfig.DeckRules.UNLIMITED_JA_PART_A) &&
            normalizedJa.contains(AppConfig.DeckRules.UNLIMITED_JA_PART_B))
}

private fun hasOneCopyByRarity(card: DeckCardCandidate): Boolean {
    val rarities = buildSet {
        val base = card.rarity.trim().uppercase()
        if (base.isNotEmpty()) add(base)
        card.illustrations.forEach { option ->
            val rarity = option.rarity.trim().uppercase()
            if (rarity.isNotEmpty()) add(rarity)
        }
    }
    return rarities.any { it in AppConfig.DeckRules.ONE_COPY_RARITIES }
}

private fun maxPerCard(card: DeckCardCandidate): Int {
    if (isOshi(card)) return AppConfig.DeckRules.ONE_COPY_LIMIT
    if (hasOneCopyByRarity(card)) return AppConfig.DeckRules.ONE_COPY_LIMIT
    if (isYell(card)) return Int.MAX_VALUE
    if (hasUnlimitedPerCardRule(card)) return Int.MAX_VALUE
    return AppConfig.DeckRules.DEFAULT_MAX_COPIES_PER_CARD
}

private data class DeckSlotSummary(
    val oshi: Int,
    val yell: Int,
    val main: Int,
    val total: Int,
    val entryByPrintId: Map<Long, DeckEntryUi>,
) {
    fun qtyFor(card: DeckCardCandidate): Int = entryByPrintId[card.printId]?.qty ?: 0

    fun blockReasonFor(card: DeckCardCandidate): String? {
        val entry = entryByPrintId[card.printId]
        val qty = entry?.qty ?: 0
        val perCardLimit = entry?.maxPerCard ?: maxPerCard(card)
        if (perCardLimit != Int.MAX_VALUE && qty >= perCardLimit) {
            return "이 카드는 최대 ${perCardLimit}장까지만 편성 가능합니다."
        }
        val cardIsOshi = isOshi(card)
        if (cardIsOshi && oshi >= AppConfig.DeckRules.MAX_OSHI_CARDS) {
            return "오시는 ${AppConfig.DeckRules.MAX_OSHI_CARDS}장만 편성 가능합니다."
        }
        val cardIsYell = !cardIsOshi && isYell(card)
        if (cardIsYell && yell >= AppConfig.DeckRules.MAX_YELL_CARDS) {
            return "옐 슬롯이 가득 찼습니다 (${AppConfig.DeckRules.MAX_YELL_CARDS}/${AppConfig.DeckRules.MAX_YELL_CARDS})."
        }
        if (!cardIsOshi && !cardIsYell && main >= AppConfig.DeckRules.MAX_MAIN_CARDS) {
            return "덱이 가득 찼습니다 (${AppConfig.DeckRules.MAX_MAIN_CARDS}/${AppConfig.DeckRules.MAX_MAIN_CARDS})."
        }
        return null
    }
}

private fun summarizeDeckSlots(entries: List<DeckEntryUi>): DeckSlotSummary {
    var oshi = 0
    var yell = 0
    var main = 0
    var total = 0
    val map = HashMap<Long, DeckEntryUi>(entries.size * 2)
    for (entry in entries) {
        val qty = entry.qty
        total += qty
        map[entry.card.printId] = entry
        when {
            isOshi(entry.card) -> oshi += qty
            isYell(entry.card) -> yell += qty
            else -> main += qty
        }
    }
    return DeckSlotSummary(oshi = oshi, yell = yell, main = main, total = total, entryByPrintId = map)
}

private fun blockReason(entries: List<DeckEntryUi>, card: DeckCardCandidate): String? {
    return summarizeDeckSlots(entries).blockReasonFor(card)
}

private fun deckQuantity(entries: List<DeckEntryUi>, card: DeckCardCandidate): Int {
    return entries.firstOrNull { it.card.printId == card.printId }?.qty ?: 0
}

private fun addCardToDeck(entries: MutableList<DeckEntryUi>, card: DeckCardCandidate): String? {
    val reason = blockReason(entries, card)
    if (reason != null) {
        return reason
    }
    val index = entries.indexOfFirst { it.card.printId == card.printId }
    if (index == -1) {
        entries.add(DeckEntryUi(card = card, qty = 1, maxPerCard = maxPerCard(card)))
        return null
    }
    val found = entries[index]
    val perCardLimit = maxPerCard(found.card)
    entries[index] = found.copy(qty = found.qty + 1, maxPerCard = perCardLimit)
    return null
}

private fun increaseDeckEntryByPrintId(entries: MutableList<DeckEntryUi>, printId: Long): String? {
    val index = entries.indexOfFirst { it.card.printId == printId }
    if (index == -1) {
        return "카드를 찾을 수 없습니다."
    }
    val current = entries[index]
    val reason = blockReason(entries, current.card)
    if (reason != null) {
        return reason
    }
    entries[index] = current.copy(qty = current.qty + 1, maxPerCard = maxPerCard(current.card))
    return null
}

private fun decreaseDeckEntryByPrintId(entries: MutableList<DeckEntryUi>, printId: Long) {
    val index = entries.indexOfFirst { it.card.printId == printId }
    if (index == -1) {
        return
    }
    val current = entries[index]
    if (current.qty <= 1) {
        entries.removeAt(index)
    } else {
        entries[index] = current.copy(qty = current.qty - 1)
    }
}

private fun toDeckRecords(decks: List<DeckUi>): List<SavedDeckRecord> {
    return decks.map { deck ->
        SavedDeckRecord(
            id = deck.id,
            title = deck.title,
            entries = deck.entries
                .filter { it.qty > 0 }
                .map { entry ->
                    DeckEntryRecord(
                        printId = entry.card.printId,
                        cardNumber = entry.card.cardNumber,
                        qty = entry.qty,
                        selectedRarity = entry.selectedRarity,
                    )
                },
            updatedAt = deck.updatedAt,
        )
    }
}

private fun resolveDecksFromRecords(
    records: List<SavedDeckRecord>,
    cards: List<DeckCardCandidate>,
): List<DeckUi> {
    val byPrintId = cards.associateBy { it.printId }
    val byCardNumber = cards.associateBy { it.cardNumber.uppercase() }
    return records.mapNotNull { deck ->
        val entries = deck.entries.mapNotNull { entry ->
            if (entry.qty <= 0) {
                null
            } else {
                val card = byPrintId[entry.printId] ?: byCardNumber[entry.cardNumber.uppercase()] ?: unresolvedDeckCard(entry)
                val perCardLimit = maxPerCard(card)
                val normalizedQty = entry.qty.coerceAtLeast(1)
                val clampedQty = if (perCardLimit == Int.MAX_VALUE) normalizedQty else normalizedQty.coerceAtMost(perCardLimit)
                val resolvedRarity = entry.selectedRarity?.trim()?.takeIf { rarity ->
                    card.selectableIllustrations.isEmpty() || card.selectableIllustrations.any { it.rarity == rarity }
                }
                DeckEntryUi(
                    card = card,
                    qty = clampedQty,
                    maxPerCard = perCardLimit,
                    selectedRarity = resolvedRarity,
                )
            }
        }
        if (entries.isEmpty()) {
            null
        } else {
            DeckUi(
                id = deck.id,
                title = deck.title,
                entries = entries,
                updatedAt = deck.updatedAt,
            )
        }
    }
}

private fun sanitizeDeckFilename(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) {
        return "deck"
    }
    val safe = trimmed.replace(Regex("[^A-Za-z0-9가-힣._-]+"), "_")
    return safe.ifBlank { "deck" }
}

private suspend fun loadDeckCardBitmap(
    context: android.content.Context,
    imageLoader: ImageLoader,
    imageUrl: String,
    width: Int,
    height: Int,
): Bitmap? {
    val request = ImageRequest.Builder(context)
        .data(imageUrl)
        .allowHardware(false)
        .build()
    val result = imageLoader.execute(request)
    val drawable = (result as? SuccessResult)?.drawable ?: return null
    return runCatching { drawable.toBitmap(width, height) }.getOrNull()
}

private suspend fun buildDeckExportBitmap(
    context: android.content.Context,
    imageLoader: ImageLoader,
    deck: DeckUi,
): Bitmap? {
    val entries = deck.entries
    if (entries.isEmpty()) return null
    if (entries.size > 200) return null

    // 맨 위: 오시 카드 → 그 아래: 일반 덱 카드 → 스킬(서포트) 카드 → 옐 카드 순
    val oshiEntries = entries.filter { isOshi(it.card) }
    val normalEntries = entries.filter { !isOshi(it.card) && !isYell(it.card) && !isSupportCard(it.card) }
    val skillEntries = entries.filter { !isOshi(it.card) && !isYell(it.card) && isSupportCard(it.card) }
    val yellEntries = entries.filter { !isOshi(it.card) && isYell(it.card) }

    data class ExportSection(
        val title: String,
        val accentColor: Int,
        val items: List<DeckEntryUi>,
    )

    val sections = listOf(
        ExportSection("오시 카드", Color.rgb(124, 58, 237), oshiEntries),
        ExportSection("일반 덱 카드", Color.rgb(37, 99, 235), normalEntries),
        ExportSection("스킬 카드", Color.rgb(13, 148, 136), skillEntries),
        ExportSection("옐 카드", Color.rgb(217, 119, 6), yellEntries),
    )

    val columns = 5
    val cardW = 200
    val cardH = 280
    val cardGap = 14
    val outerPadding = 28
    val panelPadding = 20
    val headerH = 84
    val sectionHeaderH = 44
    val sectionHeaderGap = 14
    val sectionGap = 20
    val emptySectionH = 56

    val gridW = columns * cardW + (columns - 1) * cardGap
    val panelW = gridW + panelPadding * 2
    val canvasW = panelW + outerPadding * 2

    fun sectionBodyHeight(items: List<DeckEntryUi>): Int {
        if (items.isEmpty()) return emptySectionH
        val rows = (items.size + columns - 1) / columns
        return rows * cardH + (rows - 1) * cardGap
    }

    fun sectionPanelHeight(items: List<DeckEntryUi>): Int {
        return panelPadding + sectionHeaderH + sectionHeaderGap + sectionBodyHeight(items) + panelPadding
    }

    val totalSectionsH = sections.sumOf { sectionPanelHeight(it.items) } + (sections.size - 1) * sectionGap
    val canvasH = outerPadding + headerH + sectionGap + totalSectionsH + outerPadding

    val estimatedBytes = canvasW.toLong() * canvasH * 4L +
        entries.size.toLong() * cardW * cardH * 4L
    val budget = minOf(48L * 1024 * 1024, Runtime.getRuntime().maxMemory() / 6)
    if (canvasH <= 0 || estimatedBytes > budget) return null

    val bitmap = try {
        Bitmap.createBitmap(canvasW, canvasH, Bitmap.Config.ARGB_8888)
    } catch (_: OutOfMemoryError) {
        return null
    }
    val canvas = Canvas(bitmap)
    canvas.drawColor(Color.rgb(244, 246, 250))

    val headerBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(20, 23, 31) }
    val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 38f
        typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD)
        textAlign = Paint.Align.LEFT
    }
    val summaryPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(203, 213, 225)
        textSize = 24f
        typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD)
        textAlign = Paint.Align.RIGHT
    }
    val panelBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    val panelBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(220, 227, 238)
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }
    val sectionTitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(15, 23, 42)
        textSize = 28f
        typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD)
        textAlign = Paint.Align.LEFT
    }
    val sectionCountPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 22f
        typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    val emptyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(148, 163, 184)
        textSize = 22f
        textAlign = Paint.Align.CENTER
    }
    val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    val cardBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(226, 232, 240)
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }
    val placeholderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(226, 232, 240) }
    val placeholderTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(71, 85, 105)
        textSize = 20f
        textAlign = Paint.Align.LEFT
    }
    val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(225, 15, 23, 42) }
    val badgeBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(120, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }
    val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 24f
        typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }

    // 상단 다크 헤더 카드
    val headerRect = RectF(
        outerPadding.toFloat(),
        outerPadding.toFloat(),
        (canvasW - outerPadding).toFloat(),
        (outerPadding + headerH).toFloat(),
    )
    canvas.drawRoundRect(headerRect, 18f, 18f, headerBgPaint)

    val title = deck.title.ifBlank { "덱" }
    val titleY = headerRect.centerY() - (titlePaint.descent() + titlePaint.ascent()) / 2f
    canvas.drawText(title, headerRect.left + 24f, titleY, titlePaint)

    val oshiCount = oshiEntries.sumOf { it.qty }
    val normalCount = normalEntries.sumOf { it.qty }
    val skillCount = skillEntries.sumOf { it.qty }
    val yellCount = yellEntries.sumOf { it.qty }
    val summaryText = "오시 $oshiCount · 일반 $normalCount · 스킬 $skillCount · 옐 $yellCount"
    val summaryY = headerRect.centerY() - (summaryPaint.descent() + summaryPaint.ascent()) / 2f
    canvas.drawText(summaryText, headerRect.right - 24f, summaryY, summaryPaint)

    val imageCache = mutableMapOf<Long, Bitmap?>()
    for (entry in entries) {
        if (imageCache.containsKey(entry.card.printId)) continue
        imageCache[entry.card.printId] = loadDeckCardBitmap(
            context = context,
            imageLoader = imageLoader,
            imageUrl = entry.effectiveImageUrl,
            width = cardW,
            height = cardH,
        )
    }

    fun drawCard(entry: DeckEntryUi, dst: Rect) {
        val dstF = RectF(dst)
        val saveCount = canvas.save()
        val clipPath = android.graphics.Path().apply {
            addRoundRect(dstF, 12f, 12f, android.graphics.Path.Direction.CW)
        }
        canvas.clipPath(clipPath)
        val loaded = imageCache[entry.card.printId]
        if (loaded != null) {
            canvas.drawBitmap(loaded, null, dst, cardPaint)
        } else {
            canvas.drawRect(dstF, placeholderPaint)
            canvas.drawText(entry.card.cardNumber, dstF.left + 10f, dstF.top + 32f, placeholderTextPaint)
        }
        canvas.restoreToCount(saveCount)
        canvas.drawRoundRect(dstF, 12f, 12f, cardBorderPaint)

        val qtyLabel = "×${entry.qty}"
        val qtyWidth = badgeTextPaint.measureText(qtyLabel)
        val badgeW = maxOf(50f, qtyWidth + 22f)
        val badgeH = 34f
        val badgeLeft = dstF.right - badgeW - 8f
        val badgeTop = dstF.top + 8f
        val badgeRect = RectF(badgeLeft, badgeTop, badgeLeft + badgeW, badgeTop + badgeH)
        canvas.drawRoundRect(badgeRect, badgeH / 2f, badgeH / 2f, badgeBgPaint)
        canvas.drawRoundRect(badgeRect, badgeH / 2f, badgeH / 2f, badgeBorderPaint)
        val textY = badgeRect.centerY() - (badgeTextPaint.descent() + badgeTextPaint.ascent()) / 2f
        canvas.drawText(qtyLabel, badgeRect.centerX(), textY, badgeTextPaint)
    }

    var currentY = outerPadding + headerH + sectionGap
    for (section in sections) {
        val panelH = sectionPanelHeight(section.items)
        val panelRect = RectF(
            outerPadding.toFloat(),
            currentY.toFloat(),
            (canvasW - outerPadding).toFloat(),
            (currentY + panelH).toFloat(),
        )
        canvas.drawRoundRect(panelRect, 18f, 18f, panelBgPaint)
        canvas.drawRoundRect(panelRect, 18f, 18f, panelBorderPaint)

        // 섹션 헤더: 컬러 바 + 제목 + 매수 배지
        val headerTop = currentY + panelPadding
        val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = section.accentColor }
        val barRect = RectF(
            (outerPadding + panelPadding).toFloat(),
            (headerTop + 6).toFloat(),
            (outerPadding + panelPadding + 8).toFloat(),
            (headerTop + sectionHeaderH - 6).toFloat(),
        )
        canvas.drawRoundRect(barRect, 4f, 4f, accentPaint)

        val labelX = barRect.right + 12f
        val labelY = headerTop + sectionHeaderH / 2f - (sectionTitlePaint.descent() + sectionTitlePaint.ascent()) / 2f
        canvas.drawText(section.title, labelX, labelY, sectionTitlePaint)

        val sectionQty = section.items.sumOf { it.qty }
        val countLabel = "${sectionQty}장"
        val countW = maxOf(68f, sectionCountPaint.measureText(countLabel) + 26f)
        val countH = 34f
        val countLeft = panelRect.right - panelPadding - countW
        val countTop = headerTop + (sectionHeaderH - countH) / 2f
        val countRect = RectF(countLeft, countTop, countLeft + countW, countTop + countH)
        canvas.drawRoundRect(countRect, countH / 2f, countH / 2f, accentPaint)
        val countY = countRect.centerY() - (sectionCountPaint.descent() + sectionCountPaint.ascent()) / 2f
        canvas.drawText(countLabel, countRect.centerX(), countY, sectionCountPaint)

        // 카드 그리드
        val cardsTop = headerTop + sectionHeaderH + sectionHeaderGap
        val gridLeft = outerPadding + panelPadding
        if (section.items.isEmpty()) {
            val emptyRect = RectF(
                gridLeft.toFloat(),
                cardsTop.toFloat(),
                (gridLeft + gridW).toFloat(),
                (cardsTop + emptySectionH).toFloat(),
            )
            val emptyY = emptyRect.centerY() - (emptyPaint.descent() + emptyPaint.ascent()) / 2f
            canvas.drawText("카드 없음", emptyRect.centerX(), emptyY, emptyPaint)
        } else {
            section.items.forEachIndexed { index, entry ->
                val row = index / columns
                val col = index % columns
                val left = gridLeft + col * (cardW + cardGap)
                val top = cardsTop + row * (cardH + cardGap)
                drawCard(entry, Rect(left, top, left + cardW, top + cardH))
            }
        }

        currentY += panelH + sectionGap
    }

    return bitmap
}

private suspend fun saveDeckBitmapToGallery(
    context: android.content.Context,
    deckTitle: String,
    bitmap: Bitmap,
): Boolean = withContext(Dispatchers.IO) {
    val resolver = context.contentResolver
    val safeName = sanitizeDeckFilename(deckTitle)
    val fileName = "deck_${safeName}_${System.currentTimeMillis()}.jpg"
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
        put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/hOCG_H")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
    }
    val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    } else {
        MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    }

    var savedUri: Uri? = null
    runCatching {
        savedUri = resolver.insert(collection, values) ?: error("갤러리 저장 URI 생성에 실패했습니다.")
        resolver.openOutputStream(savedUri!!)?.use { stream ->
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 92, stream)) {
                error("이미지 인코딩에 실패했습니다.")
            }
        } ?: error("갤러리 출력 스트림 생성에 실패했습니다.")

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val publish = ContentValues().apply {
                put(MediaStore.Images.Media.IS_PENDING, 0)
            }
            resolver.update(savedUri!!, publish, null, null)
        }
        true
    }.getOrElse {
        savedUri?.let { resolver.delete(it, null, null) }
        false
    }
}

private suspend fun saveDeckJsonToDownloads(
    context: android.content.Context,
    deckTitle: String,
    jsonText: String,
): Boolean = withContext(Dispatchers.IO) {
    val resolver = context.contentResolver
    val safeName = sanitizeDeckFilename(deckTitle)
    val fileName = "deck_${safeName}_${System.currentTimeMillis()}.json"

    val values = ContentValues().apply {
        put(MediaStore.Downloads.DISPLAY_NAME, fileName)
        put(MediaStore.Downloads.MIME_TYPE, "application/json")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
    }

    val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    } else {
        MediaStore.Downloads.EXTERNAL_CONTENT_URI
    }

    var savedUri: Uri? = null
    runCatching {
        savedUri = resolver.insert(collection, values) ?: error("다운로드 저장 URI 생성에 실패했습니다.")
        resolver.openOutputStream(savedUri!!)?.use { stream ->
            stream.write(jsonText.toByteArray(Charsets.UTF_8))
            stream.flush()
        } ?: error("다운로드 출력 스트림 생성에 실패했습니다.")

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val publish = ContentValues().apply {
                put(MediaStore.Downloads.IS_PENDING, 0)
            }
            resolver.update(savedUri!!, publish, null, null)
        }
        true
    }.getOrElse {
        savedUri?.let { resolver.delete(it, null, null) }
        false
    }
}

private fun resolveCardImageUrl(url: String): String {
    val s = url.trim()
    return when {
        s.isEmpty() -> ""
        s.startsWith("http://") || s.startsWith("https://") -> s
        s.startsWith("/") -> "${AppConfig.External.OFFICIAL_SITE_BASE_URL}$s"
        else -> "${AppConfig.External.OFFICIAL_SITE_BASE_URL}/$s"
    }
}

@Composable
private fun DeckThumbnail(
    imageUrl: String,
    qty: Int,
    width: Dp,
    height: Dp,
) {
    val context = LocalContext.current
    val resolvedUrl = remember(imageUrl) { resolveCardImageUrl(imageUrl) }
    val request = remember(resolvedUrl) {
        ImageRequest.Builder(context)
            .data(resolvedUrl)
            .size(160, 224)
            .crossfade(true)
            .build()
    }
    Box(
        modifier = Modifier
            .size(width = width, height = height)
            .clip(RoundedCornerShape(6.dp)),
    ) {
        AsyncImage(
            model = request,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        if (qty > 0) {
            Text(
                text = qty.toString(),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(3.dp)
                    .background(
                        color = androidx.compose.ui.graphics.Color(0xCC000000),
                        shape = RoundedCornerShape(999.dp),
                    )
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                color = androidx.compose.ui.graphics.Color.White,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
private fun SearchRaritySelector(
    selectedRarity: String,
    illustrations: List<com.smalltyrant.hocgh.model.IllustrationOption>,
    fallbackImageUrl: String,
    onSelect: (String, String) -> Unit,
) {
    if (illustrations.size <= 1) return

    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(illustrations.size) { index ->
            val option = illustrations[index]
            val imageUrl = option.imageUrl.takeIf { it.isNotBlank() } ?: fallbackImageUrl
            val selected = option.rarity == selectedRarity
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(
                        if (selected) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
                    )
                    .border(
                        BorderStroke(
                            if (selected) 1.5.dp else 1.dp,
                            if (selected) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.outlineVariant,
                        ),
                        RoundedCornerShape(10.dp),
                    )
                    .clickable { onSelect(option.rarity, imageUrl) }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = option.rarity,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
fun HocgScreen(
    viewModel: HocgViewModel = viewModel(),
    themeMode: AppThemeMode,
    onThemeModeChange: (AppThemeMode) -> Unit,
    preferredLanguage: PreferredLanguage,
    onPreferredLanguageChange: (PreferredLanguage) -> Unit,
) {
    val state = viewModel.state
    val focusManager = LocalFocusManager.current
    val context = LocalContext.current

    val snackbarHostState = remember { SnackbarHostState() }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var toastJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val showToast: (String) -> Unit = { message ->
        toastJob?.cancel()
        toastJob = scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(
                message = message,
                duration = SnackbarDuration.Short,
            )
        }
    }
    val deckStorage = remember(context) { DeckStorage(AppPaths(context)) }

    var activeTab by rememberSaveable { mutableStateOf(AppBottomTab.SEARCH) }
    var showingOcrScanner by rememberSaveable { mutableStateOf(false) }
    var ocrCloseDropdownSignal by rememberSaveable { mutableStateOf(0) }
    var ocrOpenDropdownSignal by rememberSaveable { mutableStateOf(0) }
    var showDeckList by remember { mutableStateOf(false) }
    var showDeckEditor by remember { mutableStateOf(false) }
    var deckListReturnToEditor by remember { mutableStateOf(false) }
    var editingDeckId by remember { mutableStateOf<String?>(null) }
    var deckTitle by remember { mutableStateOf("새 덱") }
    var deckSearchQuery by remember { mutableStateOf("") }
    var deckCandidates by remember { mutableStateOf<List<DeckCardCandidate>>(emptyList()) }
    var deckSearchJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var renamingDeckId by remember { mutableStateOf<String?>(null) }
    var renamingDeckTitle by remember { mutableStateOf("") }
    var showingDeckImportDialog by remember { mutableStateOf(false) }
    var deckImportText by remember { mutableStateOf("") }
    var deckImportMode by remember { mutableStateOf(DeckImportMode.HOLODUEL) }
    var selectedBushiServer by remember { mutableStateOf(DeckCodeConverter.BushiServer.JAPAN) }
    var bushiExportTargetDeck by remember { mutableStateOf<DeckUi?>(null) }
    var deckCardFilter by remember { mutableStateOf(DeckCardFilter.ALL) }
    val metrics = rememberResponsiveUiMetrics()
    /** 레어리티 선택 BottomSheet 용 — null 이면 닫힘 */
    var rarityPickerEntry by remember { mutableStateOf<DeckEntryUi?>(null) }
    /** 새 카드 추가 시 레어리티 선택용 — null 이면 닫힘 */
    var rarityPickerNewCard by remember { mutableStateOf<DeckCardCandidate?>(null) }
    val deckDraft = remember { mutableStateListOf<DeckEntryUi>() }
    val savedDecks = remember { mutableStateListOf<DeckUi>() }
    val imageLoader = remember(context) { coil.Coil.imageLoader(context) }
    suspend fun persistSavedDecks(previous: List<DeckUi>? = null): Boolean {
        val snapshot = toDeckRecords(savedDecks.toList())
        val saved = withContext(Dispatchers.IO) {
            deckStorage.saveLibrary(DeckLibraryRecord(decks = snapshot))
        }
        if (!saved) {
            if (previous != null) {
                savedDecks.clear()
                savedDecks.addAll(previous)
            }
            showToast("덱 저장에 실패했습니다. 저장 공간과 권한을 확인해 주세요.")
        }
        return saved
    }

    val openDeckBuilder: () -> Unit = {
        activeTab = AppBottomTab.DECK
        deckListReturnToEditor = false
        showDeckList = false
        showDeckEditor = true
        val targetQuery = deckSearchQuery
        deckSearchJob?.cancel()
        deckSearchJob = scope.launch {
            val rows = viewModel.searchDeckCards(targetQuery, limit = 5000)
            if (deckSearchQuery == targetQuery) {
                deckCandidates = rows
            }
        }
        Unit
    }

    val installPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) {
        viewModel.onInstallPermissionResult()
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.onAppForegrounded()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    LaunchedEffect(Unit) {
        viewModel.toastEvents.collect { message ->
            showToast(message)
        }
    }

    LaunchedEffect(Unit) {
        viewModel.installEvents.collect { event ->
            when (event) {
                is AppInstallEvent.InstallApk -> {
                    runCatching {
                        val apkUri = FileProvider.getUriForFile(
                            context,
                            "${context.packageName}.fileprovider",
                            event.apkFile,
                        )
                        val installIntent = Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(apkUri, "application/vnd.android.package-archive")
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        context.startActivity(installIntent)
                    }.onFailure { ex ->
                        showToast("APK 설치 실행 실패: ${ex.message ?: ex.javaClass.simpleName}")
                    }
                }
                AppInstallEvent.RequestInstallPermission -> {
                    runCatching {
                        val settingsIntent = Intent(
                            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:${context.packageName}"),
                        )
                        installPermissionLauncher.launch(settingsIntent)
                    }.onFailure {
                        showToast("앱 설치 권한 설정 화면을 열지 못했습니다.")
                    }
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        val records = withContext(Dispatchers.IO) { deckStorage.loadLibrary().decks }
        if (records.isEmpty()) {
            return@LaunchedEffect
        }
        val allCards = viewModel.searchDeckCards("", limit = 5000)
        val restored = resolveDecksFromRecords(records, allCards)
        savedDecks.clear()
        savedDecks.addAll(restored)
    }

    if (state.appUpdateDownloading) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("앱 자동 업데이트") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("GitHub에서 최신 APK를 다운로드하고 있습니다...")
                    val fraction = (state.appUpdateProgressPercent.coerceIn(0, 100)) / 100f
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(if (fraction > 0f) fraction else 0.08f)
                                .fillMaxHeight()
                                .background(MaterialTheme.colorScheme.primary),
                        )
                    }
                    if (state.appUpdateProgressText.isNotBlank()) {
                        Text(
                            text = state.appUpdateProgressText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.outline,
                        )
                    }
                }
            },
            confirmButton = {},
        )
    }

    state.appUpdateDialog?.let { dialog ->
        AlertDialog(
            onDismissRequest = viewModel::onAppUpdateDialogDismiss,
            title = { Text("앱 업데이트") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("업데이트가 있습니다. 최신 APK를 다운로드하여 업데이트하시겠습니까?")
                    Text(
                        text = "현재 버전: ${dialog.localVersionName} (${dialog.localVersionCode})",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        text = "최신 버전: ${dialog.remoteVersionName.ifBlank { "알 수 없음" }} (${dialog.remoteVersionCode})",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            },
            confirmButton = {
                ElevatedButton(onClick = viewModel::onAppUpdateDialogConfirm) {
                    Text("다운로드 및 업데이트")
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::onAppUpdateDialogDismiss) {
                    Text("나중에")
                }
            },
        )
    }

    if (state.appUpdateDialog == null) {
        state.updateDialog?.let { dialog ->
            AlertDialog(
                onDismissRequest = viewModel::onUpdateDialogDismiss,
                title = { Text("DB 업데이트") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("DB 업데이트가 있습니다. 업데이트 하시겠습니까?")
                        Text(
                            text = "로컬 DB 날짜: ${dialog.localDate ?: "없음"}",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            text = "GitHub DB 날짜: ${dialog.remoteDate}",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        dialog.remoteDigest?.take(8)?.let { remoteDigest ->
                            Text(
                                text = "GitHub DB 식별자: $remoteDigest",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                },
                confirmButton = {
                    ElevatedButton(onClick = viewModel::onUpdateDialogConfirm) {
                        Text("업데이트")
                    }
                },
                dismissButton = {
                    TextButton(onClick = viewModel::onUpdateDialogDismiss) {
                        Text("나중에")
                    }
                },
            )
        }
    }

    if (renamingDeckId != null) {
        AlertDialog(
            onDismissRequest = { renamingDeckId = null },
            title = { Text("덱 이름 수정") },
            text = {
                OutlinedTextField(
                    value = renamingDeckTitle,
                    onValueChange = { renamingDeckTitle = it },
                    singleLine = true,
                    label = { Text("덱 이름") },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val targetId = renamingDeckId
                        val title = renamingDeckTitle.trim()
                        if (targetId != null && title.isNotEmpty()) {
                            val idx = savedDecks.indexOfFirst { it.id == targetId }
                            if (idx >= 0) {
                                val previous = savedDecks.toList()
                                savedDecks[idx] = savedDecks[idx].copy(title = title, updatedAt = System.currentTimeMillis())
                                scope.launch { persistSavedDecks(previous) }
                            }
                        }
                        renamingDeckId = null
                    },
                ) {
                    Text("저장")
                }
            },
            dismissButton = {
                TextButton(onClick = { renamingDeckId = null }) {
                    Text("취소")
                }
            },
        )
    }

    if (showingDeckImportDialog) {
        val effectiveImportServer = when (deckImportMode) {
            DeckImportMode.BUSHIROAD_JP -> DeckCodeConverter.BushiServer.JAPAN
            DeckImportMode.BUSHIROAD_GL -> if (selectedBushiServer == DeckCodeConverter.BushiServer.GLOBAL_EN) {
                DeckCodeConverter.BushiServer.GLOBAL_EN
            } else {
                DeckCodeConverter.BushiServer.GLOBAL_JP
            }
            DeckImportMode.HOLODUEL -> selectedBushiServer
        }
        AlertDialog(
            onDismissRequest = { showingDeckImportDialog = false },
            title = {
                Text(
                    when (deckImportMode) {
                        DeckImportMode.HOLODUEL -> "홀로듀얼 덱 가져오기"
                        DeckImportMode.BUSHIROAD_GL -> "부시나비GL 덱 가져오기"
                        DeckImportMode.BUSHIROAD_JP -> "부시나비JP 덱 가져오기"
                    }
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = when (deckImportMode) {
                            DeckImportMode.HOLODUEL -> "홀로듀얼 덱 코드(Base64)를 붙여넣어 주세요."
                            DeckImportMode.BUSHIROAD_GL -> "부시나비 글로벌 URL 또는 코드를 붙여넣어 주세요.\n예: 6ADJR (URL 입력 시 서버 자동 감지)"
                            DeckImportMode.BUSHIROAD_JP -> "부시나비 일본 URL 또는 코드를 붙여넣어 주세요.\n예: 6ADJR (URL 전체 입력 불필요)"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline,
                    )
                    OutlinedTextField(
                        value = deckImportText,
                        onValueChange = { deckImportText = it },
                        label = {
                            Text(
                                when (deckImportMode) {
                                    DeckImportMode.HOLODUEL -> "홀로듀얼 코드"
                                    DeckImportMode.BUSHIROAD_GL -> "부시나비GL URL / 코드"
                                    DeckImportMode.BUSHIROAD_JP -> "부시나비JP URL / 코드"
                                }
                            )
                        },
                        placeholder = {
                            Text(
                                when (deckImportMode) {
                                    DeckImportMode.HOLODUEL -> "Base64 코드를 붙여넣어 주세요"
                                    DeckImportMode.BUSHIROAD_GL, DeckImportMode.BUSHIROAD_JP -> "예: 6ADJR"
                                }
                            )
                        },
                        minLines = 4,
                        maxLines = 8,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (deckImportMode == DeckImportMode.BUSHIROAD_GL) {
                        Text(
                            text = "글로벌 카드 언어 (URL 입력 시 자동 감지)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                            listOf(
                                DeckCodeConverter.BushiServer.GLOBAL_JP to "글로벌(일판)",
                                DeckCodeConverter.BushiServer.GLOBAL_EN to "글로벌(영판)",
                            ).forEach { (server, label) ->
                                val selected = effectiveImportServer == server
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(
                                            if (selected) MaterialTheme.colorScheme.primaryContainer
                                            else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                                        )
                                        .border(
                                            BorderStroke(
                                                1.dp,
                                                if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                            ),
                                            RoundedCornerShape(10.dp),
                                        )
                                        .clickable { selectedBushiServer = server }
                                        .padding(horizontal = 6.dp, vertical = 6.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                        color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    } else if (deckImportMode == DeckImportMode.HOLODUEL) {
                        Text(
                            text = "변환 대상 부시나비 서버",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                            DeckCodeConverter.BushiServer.entries.forEach { server ->
                                val selected = selectedBushiServer == server
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(
                                            if (selected) MaterialTheme.colorScheme.primaryContainer
                                            else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                                        )
                                        .border(
                                            BorderStroke(
                                                1.dp,
                                                if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                            ),
                                            RoundedCornerShape(10.dp),
                                        )
                                        .clickable { selectedBushiServer = server }
                                        .padding(horizontal = 6.dp, vertical = 6.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = when (server) {
                                            DeckCodeConverter.BushiServer.JAPAN -> "일본"
                                            DeckCodeConverter.BushiServer.GLOBAL_JP -> "글로벌(일판)"
                                            DeckCodeConverter.BushiServer.GLOBAL_EN -> "글로벌(영판)"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                        color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                    ElevatedButton(
                        onClick = {
                            val raw = deckImportText.trim()
                            if (raw.isEmpty()) {
                                showToast("변환할 코드가 비어 있습니다.")
                                return@ElevatedButton
                            }
                            scope.launch {
                                when (deckImportMode) {
                                    DeckImportMode.HOLODUEL -> {
                                        showToast("부시나비(${selectedBushiServer.label}) 코드로 변환 중...")
                                        runCatching {
                                            val holoDuelDeck = withContext(Dispatchers.IO) {
                                                DeckCodeConverter.importHoloDuel(raw)
                                            } ?: error("홀로듀얼 코드 형식이 올바르지 않습니다.")
                                            val allCards = viewModel.searchDeckCards("", limit = 5000)
                                            val byNumber = allCards.associateBy { it.cardNumber.uppercase() }
                                            val entries = mutableListOf<Triple<String, Int, DeckCardCandidate>>()
                                            byNumber[holoDuelDeck.oshiCardNumber.uppercase()]?.let {
                                                entries += Triple(it.cardNumber, 1, it)
                                            }
                                            for ((cn, qty) in holoDuelDeck.deckEntries) {
                                                byNumber[cn.uppercase()]?.let { entries += Triple(it.cardNumber, qty, it) }
                                            }
                                            for ((cn, qty) in holoDuelDeck.cheerEntries) {
                                                byNumber[cn.uppercase()]?.let { entries += Triple(it.cardNumber, qty, it) }
                                            }
                                            if (entries.isEmpty()) error("카드 정보를 찾을 수 없습니다.")
                                            val dbRepo = viewModel.getDbRepository()
                                            DeckCodeConverter.publishBushiDeck(
                                                entries = entries,
                                                title = "변환 덱",
                                                server = selectedBushiServer,
                                                manageIdLookup = { printId -> dbRepo.getManageIdJp(printId) },
                                                manageIdEnLookup = { cn, rarity -> dbRepo.getManageIdEn(cn, rarity) },
                                            )
                                        }.onSuccess { url ->
                                            val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                            clipboard?.setPrimaryClip(ClipData.newPlainText("bushiroad_deck_url", url))
                                            deckImportText = ""
                                            showingDeckImportDialog = false
                                            showToast("부시나비(${selectedBushiServer.label}) URL이 클립보드에 복사되었습니다.")
                                        }.onFailure { e ->
                                            showToast("변환 실패: ${e.message?.take(80)}")
                                        }
                                    }
                                    DeckImportMode.BUSHIROAD_GL, DeckImportMode.BUSHIROAD_JP -> {
                                        showToast("홀로듀얼 코드로 변환 중...")
                                        runCatching {
                                            val bushiDeck = DeckCodeConverter.fetchBushiDeck(raw, server = effectiveImportServer)
                                            val allCards = viewModel.searchDeckCards("", limit = 5000)
                                            val byNumber = allCards.associateBy { it.cardNumber.uppercase() }
                                            val entries = (bushiDeck.pList + bushiDeck.list + bushiDeck.subList).mapNotNull { bc ->
                                                byNumber[bc.cardNumber.uppercase()]?.let { Triple(it.cardNumber, bc.num, it) }
                                            }
                                            DeckCodeConverter.exportHoloDuel(entries)
                                        }.onSuccess { code ->
                                            if (code.isNullOrBlank()) {
                                                showToast("변환 실패: 오시 카드가 없습니다.")
                                            } else {
                                                val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                                clipboard?.setPrimaryClip(ClipData.newPlainText("holoduel_deck_code", code))
                                                deckImportText = ""
                                                showingDeckImportDialog = false
                                                showToast("홀로듀얼 코드가 클립보드에 복사되었습니다.")
                                            }
                                        }.onFailure { e ->
                                            showToast("변환 실패: ${e.message?.take(80)}")
                                        }
                                    }
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            when (deckImportMode) {
                                DeckImportMode.HOLODUEL -> "부시나비 코드로 변환"
                                DeckImportMode.BUSHIROAD_GL, DeckImportMode.BUSHIROAD_JP -> "홀로듀얼 코드로 변환"
                            }
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val raw = deckImportText.trim()
                        if (raw.isEmpty()) {
                            showToast("가져오기 코드가 비어 있습니다.")
                            return@TextButton
                        }
                        showingDeckImportDialog = false
                        when (deckImportMode) {
                            DeckImportMode.HOLODUEL -> scope.launch {
                                // 1) HoloDuel Base64 시도
                                val holoDuelDeck = withContext(Dispatchers.IO) {
                                    DeckCodeConverter.importHoloDuel(raw)
                                }
                                if (holoDuelDeck != null) {
                                    val allCards = viewModel.searchDeckCards("", limit = 5000)
                                    val byNumber = allCards.associateBy { it.cardNumber.uppercase() }
                                    val entries = mutableListOf<DeckEntryUi>()
                                    byNumber[holoDuelDeck.oshiCardNumber.uppercase()]?.let {
                                        entries += DeckEntryUi(it, 1, maxPerCard(it))
                                    }
                                    for ((cn, qty) in holoDuelDeck.deckEntries) {
                                        byNumber[cn.uppercase()]?.let { entries += DeckEntryUi(it, qty, maxPerCard(it)) }
                                    }
                                    for ((cn, qty) in holoDuelDeck.cheerEntries) {
                                        byNumber[cn.uppercase()]?.let { entries += DeckEntryUi(it, qty, maxPerCard(it)) }
                                    }
                                    if (entries.isEmpty()) {
                                        showToast("카드 정보를 찾을 수 없습니다.")
                                    } else {
                                        val deck = DeckUi(id = java.util.UUID.randomUUID().toString(), title = "가져온 덱", entries = entries, updatedAt = System.currentTimeMillis())
                                        val previous = savedDecks.toList()
                                        savedDecks.add(deck)
                                        if (persistSavedDecks(previous)) {
                                            deckImportText = ""
                                            showToast("덱 불러오기 성공")
                                        }
                                    }
                                    return@launch
                                }
                                // 2) 폴백: 기존 앱 JSON
                                val importedRecords = withContext(Dispatchers.IO) {
                                    runCatching { deckStorage.importText(raw) }.getOrElse { emptyList() }
                                }
                                if (importedRecords.isEmpty()) { showToast("가져올 덱이 없습니다."); return@launch }
                                val allCards = viewModel.searchDeckCards("", limit = 5000)
                                val importedDecks = resolveDecksFromRecords(importedRecords, allCards)
                                if (importedDecks.isEmpty()) { showToast("가져온 코드에서 카드 정보를 찾을 수 없습니다."); return@launch }
                                importedDecks.forEach { deck ->
                                    val existing = savedDecks.indexOfFirst { it.id == deck.id }
                                    if (existing >= 0) savedDecks[existing] = deck else savedDecks.add(deck)
                                }
                                if (persistSavedDecks()) {
                                    deckImportText = ""
                                    showToast("덱 불러오기 성공")
                                }
                            }
                            DeckImportMode.BUSHIROAD_GL, DeckImportMode.BUSHIROAD_JP -> scope.launch {
                                showToast("부시나비에서 덱 정보를 불러오는 중...")
                                runCatching {
                                    val bushiDeck = DeckCodeConverter.fetchBushiDeck(raw, server = effectiveImportServer)
                                    val allCards = viewModel.searchDeckCards("", limit = 5000)
                                    val byNumber = allCards.associateBy { it.cardNumber.uppercase() }
                                    val entries = (bushiDeck.pList + bushiDeck.list + bushiDeck.subList).mapNotNull { bc ->
                                        byNumber[bc.cardNumber.uppercase()]?.let { DeckEntryUi(it, bc.num, maxPerCard(it)) }
                                    }
                                    if (entries.isEmpty()) error("카드 정보를 찾을 수 없습니다.")
                                    val title = bushiDeck.title.ifBlank { "부시나비 덱" }
                                    val deck = DeckUi(id = java.util.UUID.randomUUID().toString(), title = title, entries = entries, updatedAt = System.currentTimeMillis())
                                    val previous = savedDecks.toList()
                                    savedDecks.add(deck)
                                    if (persistSavedDecks(previous)) {
                                        deckImportText = ""
                                        showToast("덱 불러오기 성공")
                                    }
                                }.onFailure { e ->
                                    showToast("부시나비 불러오기 실패: ${e.message?.take(80)}")
                                }
                            }
                        }
                    },
                ) { Text("불러오기") }
            },
            dismissButton = {
                TextButton(onClick = { showingDeckImportDialog = false }) { Text("취소") }
            },
        )
    }

    // 레어리티 선택 BottomSheet — 기존 엔트리 변경
    rarityPickerEntry?.let { entry ->
        RarityPickerBottomSheet(
            card = entry.card,
            currentRarity = entry.displayRarity,
            onSelect = { rarity ->
                val idx = deckDraft.indexOfFirst { it.card.printId == entry.card.printId }
                if (idx >= 0) {
                    deckDraft[idx] = deckDraft[idx].copy(selectedRarity = rarity)
                }
                rarityPickerEntry = null
            },
            onDismiss = { rarityPickerEntry = null },
        )
    }

    // 레어리티 선택 BottomSheet — 새 카드 추가
    rarityPickerNewCard?.let { card ->
        RarityPickerBottomSheet(
            card = card,
            currentRarity = card.selectableIllustrations.firstOrNull()?.rarity.orEmpty(),
            onSelect = { rarity ->
                val reason = blockReason(deckDraft, card)
                if (reason == null) {
                    val existing = deckDraft.firstOrNull { it.card.printId == card.printId }
                    if (existing != null) {
                        val idx = deckDraft.indexOf(existing)
                        deckDraft[idx] = existing.copy(qty = existing.qty + 1, selectedRarity = rarity)
                    } else {
                        deckDraft.add(DeckEntryUi(card = card, qty = 1, maxPerCard = maxPerCard(card), selectedRarity = rarity))
                    }
                } else {
                    showToast(reason)
                }
                rarityPickerNewCard = null
            },
            onDismiss = { rarityPickerNewCard = null },
        )
    }

    val pendingBushiDeck = bushiExportTargetDeck
    if (pendingBushiDeck != null) {
        AlertDialog(
            onDismissRequest = { bushiExportTargetDeck = null },
            title = { Text("부시나비 서버 선택") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "내보낼 부시나비(DeckLog) 서버를 선택해 주세요.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    DeckCodeConverter.BushiServer.entries.forEach { server ->
                        ElevatedButton(
                            onClick = {
                                val targetDeck = pendingBushiDeck
                                selectedBushiServer = server
                                bushiExportTargetDeck = null
                                scope.launch {
                                    showToast("부시나비(${server.label})에 업로드 중...")
                                    val entries = targetDeck.entries.map {
                                        val effectiveCard = it.displayRarity.takeIf { r -> r.isNotBlank() }
                                            ?.let { r -> it.card.copy(rarity = r) } ?: it.card
                                        Triple(it.card.cardNumber, it.qty, effectiveCard)
                                    }
                                    runCatching {
                                        val dbRepo = viewModel.getDbRepository()
                                        val url = DeckCodeConverter.publishBushiDeck(
                                            entries = entries,
                                            title = targetDeck.title,
                                            server = server,
                                            manageIdLookup = { printId -> dbRepo.getManageIdJp(printId) },
                                            manageIdEnLookup = { cn, rarity -> dbRepo.getManageIdEn(cn, rarity) },
                                        )
                                        val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                        clipboard?.setPrimaryClip(ClipData.newPlainText("bushiroad_deck_url", url))
                                        showToast("부시나비(${server.label}) URL이 클립보드에 복사되었습니다.")
                                    }.onFailure { e ->
                                        showToast("부시나비 업로드 실패: ${e.message?.take(100)}")
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                                horizontalAlignment = Alignment.Start,
                            ) {
                                Text(server.label, fontWeight = FontWeight.Bold)
                                Text(
                                    server.subtitle,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { bushiExportTargetDeck = null }) {
                    Text("취소")
                }
            },
        )
    }

    if (showingOcrScanner) {
        CardOcrScannerDialog(
            onMatchOcrText = { rawText, isPhotoPick ->
                viewModel.matchOcrText(rawText, isPhotoPick)
            },
            onCardRecognized = { matched ->
                showingOcrScanner = false
                activeTab = AppBottomTab.SEARCH
                showDeckList = false
                showDeckEditor = false
                ocrCloseDropdownSignal += 1
                viewModel.onOcrCardMatched(matched)
            },
            onSearchQueryRecognized = { recognizedQuery ->
                showingOcrScanner = false
                activeTab = AppBottomTab.SEARCH
                showDeckList = false
                showDeckEditor = false
                ocrOpenDropdownSignal += 1
                viewModel.onOcrQueryMatched(recognizedQuery)
            },
            onDismiss = { showingOcrScanner = false },
        )
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .clearFocusOnTap(focusManager),
        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
            ) { snackbarData ->
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    FloatingToastPill(message = snackbarData.visuals.message)
                }
            }
        },
        bottomBar = {
            LiquidGlassBottomBar(
                activeTab = activeTab,
                enabled = !state.updateRunning,
                onSelectTab = { nextTab ->
                    focusManager.clearFocus()
                    when (nextTab) {
                        AppBottomTab.SEARCH -> {
                            activeTab = AppBottomTab.SEARCH
                            showDeckList = false
                            showDeckEditor = false
                        }
                        AppBottomTab.DECK -> {
                            if (activeTab != AppBottomTab.DECK) {
                                openDeckBuilder()
                            } else if (showDeckList) {
                                deckListReturnToEditor = false
                                showDeckList = false
                                showDeckEditor = true
                            }
                        }
                        AppBottomTab.MENU -> {
                            activeTab = AppBottomTab.MENU
                            showDeckList = false
                            showDeckEditor = false
                        }
                    }
                },
            )
        },
    ) { innerPadding ->
        if (activeTab == AppBottomTab.MENU) {
            MenuTabScreen(
                innerPadding = innerPadding,
                state = state,
                themeMode = themeMode,
                onThemeModeChange = onThemeModeChange,
                preferredLanguage = preferredLanguage,
                onPreferredLanguageChange = onPreferredLanguageChange,
                onBulkImageDownload = viewModel::onBulkImageDownload,
                onManualUpdate = viewModel::onManualUpdate,
                onCheckAppUpdate = viewModel::onCheckAppUpdateManual,
                onOpenUrl = { url -> openExternalUrl(context, url) },
            )
        } else if (activeTab == AppBottomTab.DECK && showDeckList) {
            DeckListScreen(
                innerPadding = innerPadding,
                decks = savedDecks,
                onBack = {
                    if (deckListReturnToEditor) {
                        deckListReturnToEditor = false
                        showDeckList = false
                        showDeckEditor = true
                    } else {
                        showDeckList = false
                        showDeckEditor = false
                        activeTab = AppBottomTab.SEARCH
                    }
                },
                    onImport = { mode ->
                        deckImportMode = mode
                        when (mode) {
                            DeckImportMode.BUSHIROAD_JP -> selectedBushiServer = DeckCodeConverter.BushiServer.JAPAN
                            DeckImportMode.BUSHIROAD_GL -> selectedBushiServer = DeckCodeConverter.BushiServer.GLOBAL_JP
                            DeckImportMode.HOLODUEL -> Unit
                        }
                        deckImportText = ""
                        showingDeckImportDialog = true
                    },
                    onExportCode = { deck ->
                        val entries = deck.entries.map { Triple(it.card.cardNumber, it.qty, it.card) }
                        val code = DeckCodeConverter.exportHoloDuel(entries)
                        if (code == null) {
                            showToast("오시 카드가 없습니다. 덱을 확인해 주세요.")
                        } else {
                            val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            clipboard?.setPrimaryClip(ClipData.newPlainText("holoduel_deck_code", code))
                            showToast("홀로듀얼 코드가 클립보드에 복사되었습니다.")
                        }
                    },
                    onExportDelta = { deck ->
                        scope.launch {
                            val entries = deck.entries.map {
                                val effectiveCard = it.displayRarity.takeIf { r -> r.isNotBlank() }
                                    ?.let { r -> it.card.copy(rarity = r) } ?: it.card
                                Triple(it.card.cardNumber, it.qty, effectiveCard)
                            }
                            val code = DeckCodeConverter.exportHoloDelta(entries, title = deck.title)
                            if (code.isNullOrBlank()) {
                                showToast("오시 카드가 없습니다. 덱을 확인해 주세요.")
                            } else {
                                val ok = saveDeckJsonToDownloads(
                                    context = context,
                                    deckTitle = deck.title,
                                    jsonText = code,
                                )
                                if (ok) {
                                    showToast("홀로델타 .json 파일을 Downloads에 저장했습니다.")
                                } else {
                                    showToast("홀로델타 .json 파일 저장에 실패했습니다.")
                                }
                            }
                        }
                    },
                    onExportBushi = { deck ->
                        bushiExportTargetDeck = deck
                    },
                    onExportImage = { deck ->
                        scope.launch {
                            showToast("덱 이미지를 생성하는 중입니다...")
                            val bitmap = withContext(Dispatchers.IO) {
                                try {
                                    buildDeckExportBitmap(
                                        context = context,
                                        imageLoader = imageLoader,
                                        deck = deck,
                                    )
                                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                    throw cancelled
                                } catch (_: OutOfMemoryError) {
                                    null
                                } catch (_: Exception) {
                                    null
                                }
                            }
                            if (bitmap == null) {
                                showToast("덱 이미지 생성에 실패했습니다.")
                                return@launch
                            }
                            val ok = try {
                                saveDeckBitmapToGallery(
                                    context = context,
                                    deckTitle = deck.title,
                                    bitmap = bitmap,
                                )
                            } finally {
                                bitmap.recycle()
                            }
                            showToast(
                                if (ok) "덱 이미지(JPG)가 갤러리에 저장되었습니다." else "덱 이미지 저장에 실패했습니다. 권한을 확인해 주세요."
                            )
                        }
                    },
                    onAdd = {
                        deckTitle = "새 덱"
                        deckDraft.clear()
                        editingDeckId = null
                        openDeckBuilder()
                    },
                    onEdit = { deck ->
                        editingDeckId = deck.id
                        deckTitle = deck.title
                        deckDraft.clear()
                        deckDraft.addAll(deck.entries.map { it.copy() })
                        openDeckBuilder()
                    },
                    onRename = { deck ->
                        renamingDeckId = deck.id
                        renamingDeckTitle = deck.title
                    },
                    onDelete = { deck ->
                        val previous = savedDecks.toList()
                        savedDecks.removeAll { it.id == deck.id }
                        if (editingDeckId == deck.id) {
                            editingDeckId = null
                            deckDraft.clear()
                            deckTitle = "새 덱"
                        }
                        scope.launch { persistSavedDecks(previous) }
                    },
                )
        } else if (activeTab == AppBottomTab.DECK) {
            DeckEditorScreen(
                innerPadding = innerPadding,
                metrics = metrics,
                title = deckTitle,
                entries = deckDraft,
                searchQuery = deckSearchQuery,
                selectedFilter = deckCardFilter,
                candidates = deckCandidates,
                onTitleChange = { deckTitle = it },
                onFilterChange = { nextFilter ->
                    deckCardFilter = nextFilter
                    if (deckCandidates.isEmpty()) {
                        val targetQuery = deckSearchQuery
                        deckSearchJob?.cancel()
                        deckSearchJob = scope.launch {
                            val rows = viewModel.searchDeckCards(targetQuery, limit = 5000)
                            if (deckSearchQuery == targetQuery) {
                                deckCandidates = rows
                            }
                        }
                    }
                },
                onCancel = {
                    deckListReturnToEditor = false
                    showDeckEditor = false
                    activeTab = AppBottomTab.SEARCH
                },
                    onOpenDeckList = {
                        deckListReturnToEditor = true
                        showDeckEditor = false
                        showDeckList = true
                    },
                    onSave = {
                        val snapshot = deckDraft.groupBy { it.card.printId }.values.map { g ->
                            val first = g.first()
                            DeckEntryUi(first.card, g.sumOf { it.qty }, first.maxPerCard, first.selectedRarity)
                        }
                        val now = System.currentTimeMillis()
                        val targetId = editingDeckId ?: UUID.randomUUID().toString()
                        val deck = DeckUi(
                            id = targetId,
                            title = deckTitle.ifBlank { "덱" },
                            entries = snapshot,
                            updatedAt = now,
                        )
                        val previous = savedDecks.toList()
                        val existing = savedDecks.indexOfFirst { it.id == targetId }
                        if (existing >= 0) {
                            savedDecks[existing] = deck
                        } else {
                            savedDecks.add(deck)
                        }
                        editingDeckId = targetId
                        scope.launch {
                            if (persistSavedDecks(previous)) {
                                deckListReturnToEditor = false
                                showDeckEditor = false
                                showDeckList = true
                            }
                        }
                    },
                    onSearchQueryChange = {
                        deckSearchQuery = it
                        val targetQuery = it
                        deckSearchJob?.cancel()
                        deckSearchJob = scope.launch {
                            val rows = viewModel.searchDeckCards(targetQuery, limit = 5000)
                            if (deckSearchQuery == targetQuery) {
                                deckCandidates = rows
                            }
                        }
                    },
                    onSelectCandidate = { card ->
                        val blocked = blockReason(deckDraft, card)
                        if (blocked != null) {
                            showToast(blocked)
                        } else if (card.hasMultipleRarities) {
                            rarityPickerNewCard = card
                        } else {
                            val reason = addCardToDeck(deckDraft, card)
                            if (reason != null) {
                                showToast(reason)
                            }
                        }
                    },
                    onChangeRarity = { entry ->
                        rarityPickerEntry = entry
                    },
                    quantityForCard = { card -> deckQuantity(deckDraft, card) },
                    onIncrease = { printId ->
                        val reason = increaseDeckEntryByPrintId(deckDraft, printId)
                        if (reason != null) {
                            showToast(reason)
                        }
                    },
                    onDecrease = { printId ->
                        decreaseDeckEntryByPrintId(deckDraft, printId)
                    },
                )
        } else {
            MobileLayout(
                state = state,
                innerPadding = innerPadding,
                metrics = metrics,
                onSearchQueryChanged = viewModel::onSearchQueryChanged,
                onSearchModeChanged = viewModel::onSearchModeChanged,
                onOpenOcrScanner = {
                    focusManager.clearFocus()
                    showingOcrScanner = true
                },
                ocrCloseDropdownSignal = ocrCloseDropdownSignal,
                ocrOpenDropdownSignal = ocrOpenDropdownSignal,
                onDismissKeyboard = { focusManager.clearFocus() },
                onSelectPrint = viewModel::onSelectPrint,
                onSelectIllustration = viewModel::onSelectIllustration,
                onToggleImagePanel = viewModel::onToggleImagePanel,
                preferredLanguage = preferredLanguage,
                multiWordTags = viewModel.multiWordTags,
            )
        }
    }
}

@Composable
private fun LiquidGlassBottomBar(
    activeTab: AppBottomTab,
    enabled: Boolean,
    onSelectTab: (AppBottomTab) -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    val isDark = colorScheme.background.red < 0.5f
    val glassBg = if (isDark) {
        androidx.compose.ui.graphics.Color(0xD21A1F2C)
    } else {
        androidx.compose.ui.graphics.Color(0xDCF7FAFF)
    }
    val topSheen = if (isDark) {
        androidx.compose.ui.graphics.Color.White.copy(alpha = 0.16f)
    } else {
        androidx.compose.ui.graphics.Color.White.copy(alpha = 0.72f)
    }
    val bottomSheen = if (isDark) {
        androidx.compose.ui.graphics.Color.White.copy(alpha = 0.03f)
    } else {
        androidx.compose.ui.graphics.Color(0x18BBD7FF)
    }
    val borderBrush = Brush.linearGradient(
        colors = if (isDark) {
            listOf(
                androidx.compose.ui.graphics.Color.White.copy(alpha = 0.34f),
                androidx.compose.ui.graphics.Color.White.copy(alpha = 0.10f),
                androidx.compose.ui.graphics.Color(0x558CC8FF),
            )
        } else {
            listOf(
                androidx.compose.ui.graphics.Color.White.copy(alpha = 0.95f),
                androidx.compose.ui.graphics.Color(0x448AB4F8),
                androidx.compose.ui.graphics.Color.White.copy(alpha = 0.70f),
            )
        },
    )

    val metrics = rememberResponsiveUiMetrics()
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = metrics.bottomBarHorizontalPadding, vertical = metrics.sectionSpacing),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .shadow(
                    elevation = 16.dp,
                    shape = RoundedCornerShape(32.dp),
                    ambientColor = androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.25f),
                    spotColor = androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.28f),
                )
                .clip(RoundedCornerShape(32.dp))
                .background(glassBg)
                .background(Brush.verticalGradient(listOf(topSheen, bottomSheen)))
                .border(BorderStroke(1.dp, borderBrush), RoundedCornerShape(32.dp))
                .padding(horizontal = 6.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppBottomTab.entries.forEach { tab ->
                val selected = tab == activeTab
                val pillColor by animateColorAsState(
                    targetValue = if (selected) {
                        colorScheme.primary.copy(alpha = if (isDark) 0.34f else 0.18f)
                    } else {
                        androidx.compose.ui.graphics.Color.Transparent
                    },
                    label = "liquid_glass_pill",
                )
                val contentTint by animateColorAsState(
                    targetValue = if (selected) colorScheme.primary else colorScheme.onSurfaceVariant,
                    label = "liquid_glass_tint",
                )
                val icon = when (tab) {
                    AppBottomTab.SEARCH -> Icons.Default.Search
                    AppBottomTab.DECK -> Icons.Default.Style
                    AppBottomTab.MENU -> Icons.Default.Tune
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(26.dp))
                        .background(pillColor)
                        .then(
                            if (selected) {
                                Modifier.border(
                                    BorderStroke(
                                        1.dp,
                                        colorScheme.primary.copy(alpha = if (isDark) 0.55f else 0.38f),
                                    ),
                                    RoundedCornerShape(26.dp),
                                )
                            } else {
                                Modifier
                            },
                        )
                        .clickable(enabled = enabled) { onSelectTab(tab) }
                        .padding(vertical = 8.dp, horizontal = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = tab.label,
                            tint = contentTint,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            text = tab.label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = contentTint,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LiquidGlassCard(
    modifier: Modifier = Modifier,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    val isDark = colorScheme.background.red < 0.5f
    val cardBg = if (isDark) {
        colorScheme.surfaceVariant.copy(alpha = 0.42f)
    } else {
        colorScheme.surface.copy(alpha = 0.84f)
    }
    val stroke = if (isDark) {
        androidx.compose.ui.graphics.Color.White.copy(alpha = 0.16f)
    } else {
        colorScheme.outlineVariant.copy(alpha = 0.65f)
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(cardBg)
            .border(BorderStroke(1.dp, stroke), RoundedCornerShape(22.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = content,
    )
}

@Composable
private fun MenuTabScreen(
    innerPadding: androidx.compose.foundation.layout.PaddingValues,
    state: HocgUiState,
    themeMode: AppThemeMode,
    onThemeModeChange: (AppThemeMode) -> Unit,
    preferredLanguage: PreferredLanguage,
    onPreferredLanguageChange: (PreferredLanguage) -> Unit,
    onBulkImageDownload: () -> Unit,
    onManualUpdate: () -> Unit,
    onCheckAppUpdate: () -> Unit,
    onOpenUrl: (String) -> Unit,
) {
    val metrics = rememberResponsiveUiMetrics()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(innerPadding)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = metrics.screenPadding, vertical = metrics.sectionSpacing),
        verticalArrangement = Arrangement.spacedBy(metrics.sectionSpacing),
    ) {
        Text(
            text = "메뉴 및 설정",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
        )

        if (state.updateRunning || (state.updateStatusError && state.updateStatus.isNotBlank())) {
            LiquidGlassCard {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (state.updateRunning) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    }
                    Text(
                        text = state.updateStatus.ifBlank { "작업 중..." },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (state.updateStatusError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }

        LiquidGlassCard {
            Text("데이터 및 앱 관리", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            ElevatedButton(
                modifier = Modifier.fillMaxWidth(),
                onClick = onBulkImageDownload,
                enabled = !state.updateRunning,
            ) {
                Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("이미지 일괄 다운로드 (오프라인)")
            }
            ElevatedButton(
                modifier = Modifier.fillMaxWidth(),
                onClick = onManualUpdate,
                enabled = !state.updateRunning,
            ) {
                Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("DB 수동갱신")
            }
            ElevatedButton(
                modifier = Modifier.fillMaxWidth(),
                onClick = onCheckAppUpdate,
                enabled = !state.appUpdateDownloading,
            ) {
                Icon(Icons.Default.SystemUpdate, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("앱 업데이트 확인")
            }
        }

        LiquidGlassCard {
            Text("테마", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            AppThemeMode.entries.forEach { mode ->
                ThemeModeItem(
                    mode = mode,
                    selectedMode = themeMode,
                    onSelected = onThemeModeChange,
                )
            }
        }

        LiquidGlassCard {
            Text("선호 언어", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            PreferredLanguage.entries.forEach { language ->
                PreferredLanguageItem(
                    language = language,
                    selectedLanguage = preferredLanguage,
                    onSelected = onPreferredLanguageChange,
                )
            }
        }

        LiquidGlassCard {
            Text("About", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(
                text = "Deck conversion uses hocg-deck-convert. Licensed under MIT.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { onOpenUrl(AppConfig.External.DECK_CONVERT_GITHUB_URL) }) {
                    Text("hocg-deck-convert GitHub")
                }
                TextButton(onClick = { onOpenUrl(AppConfig.External.DECK_CONVERT_LICENSE_URL) }) {
                    Text("MIT License")
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
private fun DeckListScreen(
    innerPadding: androidx.compose.foundation.layout.PaddingValues,
    decks: List<DeckUi>,
    onBack: () -> Unit,
    onImport: (DeckImportMode) -> Unit,
    onExportCode: (DeckUi) -> Unit,
    onExportDelta: (DeckUi) -> Unit,
    onExportBushi: (DeckUi) -> Unit,
    onExportImage: (DeckUi) -> Unit,
    onAdd: () -> Unit,
    onEdit: (DeckUi) -> Unit,
    onRename: (DeckUi) -> Unit,
    onDelete: (DeckUi) -> Unit,
) {
    val metrics = rememberResponsiveUiMetrics()
    Column(
        modifier = Modifier.fillMaxSize().padding(innerPadding).padding(metrics.screenPadding),
        verticalArrangement = Arrangement.spacedBy(metrics.sectionSpacing),
    ) {
        // 1행: 좌측 취소 유지 + 중앙 '덱 목록'
        Box(modifier = Modifier.fillMaxWidth()) {
            ModernActionButton(
                text = "취소",
                onClick = onBack,
                modifier = Modifier.align(Alignment.CenterStart),
            )
            Text(
                "덱 목록",
                modifier = Modifier.align(Alignment.Center),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
        }
        // 2행: '가져오기' 텍스트 + [홀로듀얼] [부시나비GL] [부시나비JP] 버튼 + 우측 끝 [+] 버튼
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "가져오기",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
            DeckImportMode.entries.forEach { mode ->
                ModernActionButton(
                    text = mode.label,
                    onClick = { onImport(mode) },
                )
            }
            Spacer(modifier = Modifier.weight(1f))
            ModernIconActionButton(onClick = onAdd) {
                Icon(Icons.Default.Add, contentDescription = "새 덱 추가", tint = MaterialTheme.colorScheme.onPrimaryContainer)
            }
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(decks.indices.toList(), key = { decks[it].id }) { idx ->
                val deck = decks[idx]
                var menuExpanded by remember(deck.id) { mutableStateOf(false) }
                var exportMenuExpanded by remember(deck.id) { mutableStateOf(false) }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .border(BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), RoundedCornerShape(10.dp))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = deck.title,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .weight(1f)
                                .clickable { onEdit(deck) }
                                .padding(vertical = 4.dp),
                        )
                        Box {
                            IconButton(onClick = { menuExpanded = true }) {
                                Icon(Icons.Default.MoreVert, contentDescription = "덱 메뉴")
                            }
                            DropdownMenu(
                                expanded = menuExpanded,
                                onDismissRequest = {
                                    menuExpanded = false
                                    exportMenuExpanded = false
                                },
                            ) {
                                DropdownMenuItem(
                                    text = { Text("이름 수정") },
                                    onClick = {
                                        menuExpanded = false
                                        exportMenuExpanded = false
                                        onRename(deck)
                                    },
                                )
                                DropdownMenuItem(
                                    text = {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text("내보내기")
                                            Icon(
                                                imageVector = if (exportMenuExpanded) Icons.Default.KeyboardArrowDown else Icons.Default.KeyboardArrowRight,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                    },
                                    onClick = {
                                        exportMenuExpanded = !exportMenuExpanded
                                    },
                                )
                                if (exportMenuExpanded) {
                                    DropdownMenuItem(
                                        text = { Text("부시나비 (GL / JP 선택)") },
                                        onClick = {
                                            menuExpanded = false
                                            exportMenuExpanded = false
                                            onExportBushi(deck)
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("홀로듀얼 코드") },
                                        onClick = {
                                            menuExpanded = false
                                            exportMenuExpanded = false
                                            onExportCode(deck)
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("이미지로 내보내기 (JPG)") },
                                        onClick = {
                                            menuExpanded = false
                                            exportMenuExpanded = false
                                            onExportImage(deck)
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("홀로델타 .json 파일") },
                                        onClick = {
                                            menuExpanded = false
                                            exportMenuExpanded = false
                                            onExportDelta(deck)
                                        },
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text("삭제") },
                                    onClick = {
                                        menuExpanded = false
                                        exportMenuExpanded = false
                                        onDelete(deck)
                                    },
                                )
                            }
                        }
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onEdit(deck) },
                    ) {
                        deck.entries.take(8).forEach { entry ->
                            DeckThumbnail(
                                imageUrl = entry.effectiveImageUrl,
                                qty = entry.qty,
                                width = metrics.deckListThumbWidth,
                                height = metrics.deckListThumbHeight,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DeckEditorScreen(
    innerPadding: androidx.compose.foundation.layout.PaddingValues,
    metrics: ResponsiveUiMetrics,
    title: String,
    entries: List<DeckEntryUi>,
    searchQuery: String,
    selectedFilter: DeckCardFilter,
    candidates: List<DeckCardCandidate>,
    onTitleChange: (String) -> Unit,
    onFilterChange: (DeckCardFilter) -> Unit,
    onCancel: () -> Unit,
    onOpenDeckList: () -> Unit,
    onSave: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onSelectCandidate: (DeckCardCandidate) -> Unit,
    quantityForCard: (DeckCardCandidate) -> Int,
    onIncrease: (Long) -> Unit,
    onDecrease: (Long) -> Unit,
    onChangeRarity: (DeckEntryUi) -> Unit = {},
) {
    val focusManager = LocalFocusManager.current
    val filteredCandidates = remember(candidates, selectedFilter) {
        if (selectedFilter == DeckCardFilter.ALL) candidates
        else candidates.filter { matchesDeckCardFilter(it, selectedFilter) }
    }
    val slotSummary = remember(entries.toList()) { summarizeDeckSlots(entries) }
    val oshi = slotSummary.oshi
    val yell = slotSummary.yell
    val main = slotSummary.main
    val total = slotSummary.total
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(innerPadding)
            .padding(metrics.screenPadding),
        verticalArrangement = Arrangement.spacedBy(metrics.sectionSpacing),
    ) {
        // 1행: 취소 + 해상도 반응형 덱 이름 입력창
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ModernActionButton(text = "취소", onClick = onCancel)
            CompactInputField(
                value = title,
                onValueChange = onTitleChange,
                placeholder = "덱 이름",
                height = metrics.inputHeight,
                modifier = Modifier.weight(1f),
                keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
            )
        }
        // 2행: 취소 하단에 덱 목록 · 저장 배치
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ModernActionButton(text = "덱 목록", onClick = onOpenDeckList)
            ModernActionButton(text = "저장", onClick = onSave)
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = "오시 $oshi/1 · 옐 $yell/20 · 덱 $main/50 · 합계 $total",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        // 카드 검색창 (내부 회색 플레이스홀더)
        CompactInputField(
            value = searchQuery,
            onValueChange = onSearchQueryChange,
            placeholder = "카드 검색",
            height = metrics.inputHeight,
            modifier = Modifier.fillMaxWidth(),
            leadingContent = {
                Icon(
                    imageVector = Icons.Default.Search,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            },
            trailingContent = if (searchQuery.isNotEmpty()) {
                {
                    IconButton(
                        onClick = { onSearchQueryChange("") },
                        modifier = Modifier.size(32.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "검색어 지우기",
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            } else {
                null
            },
            keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
        )
        // 카드 분류 필터 (항시 노출)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DeckCardFilter.entries.forEach { filter ->
                val selected = selectedFilter == filter
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(
                            if (selected) MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                        )
                        .border(
                            BorderStroke(
                                1.dp,
                                if (selected) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.outlineVariant,
                            ),
                            RoundedCornerShape(14.dp),
                        )
                        .clickable {
                            focusManager.clearFocus()
                            onFilterChange(filter)
                        }
                        .padding(vertical = 7.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = filter.label,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(metrics.deckCandidatesHeight)
                .border(BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), RoundedCornerShape(10.dp))
                .padding(8.dp),
        ) {
            if (filteredCandidates.isEmpty()) {
                Text("검색 결과가 없습니다.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(filteredCandidates, key = { it.printId }) { card ->
                        val existingEntry = slotSummary.entryByPrintId[card.printId]
                        val qty = existingEntry?.qty ?: 0
                        val maxQty = existingEntry?.maxPerCard ?: maxPerCard(card)
                        val blockedReason = slotSummary.blockReasonFor(card)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { onSelectCandidate(card) }
                                .padding(horizontal = 6.dp, vertical = 4.dp)
                                .alpha(if (blockedReason == null) 1f else 0.45f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            DeckThumbnail(
                                imageUrl = card.selectableIllustrations.firstOrNull()?.imageUrl?.takeIf { it.isNotBlank() } ?: card.imageUrl,
                                qty = qty,
                                width = metrics.candidateThumbWidth,
                                height = metrics.candidateThumbHeight,
                            )
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text("${card.cardNumber} | ${card.nameKo.ifBlank { card.nameJa }}", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (card.hasMultipleRarities) {
                                    // 복수 레어리티 칩
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        val currentRarity = existingEntry?.displayRarity
                                            ?: card.selectableIllustrations.firstOrNull()?.rarity
                                            ?: ""
                                        card.selectableIllustrations.take(5).forEach { option ->
                                            Text(
                                                option.rarity,
                                                style = MaterialTheme.typography.labelSmall,
                                                modifier = Modifier
                                                    .background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(4.dp))
                                                    .padding(horizontal = 4.dp, vertical = 1.dp),
                                                color = if (option.rarity == currentRarity) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSecondaryContainer,
                                            )
                                        }
                                    }
                                } else if (card.rarity.isNotBlank()) {
                                    Text(
                                        "레어리티 ${card.rarity.trim()}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.outline,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            Text(
                                text = if (maxQty == Int.MAX_VALUE) "${qty}/∞" else "${qty}/${maxQty}",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = if (blockedReason == null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            }
        }
        Text("선택 카드", style = MaterialTheme.typography.titleSmall)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f, fill = true)) {
            items(entries, key = { it.card.printId }) { entry ->
                Row(modifier = Modifier.fillMaxWidth().border(BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), RoundedCornerShape(10.dp)).padding(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DeckThumbnail(
                        imageUrl = entry.effectiveImageUrl,
                        qty = entry.qty,
                        width = metrics.selectedThumbWidth,
                        height = metrics.selectedThumbHeight,
                    )
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("${entry.card.cardNumber} | ${entry.card.nameKo.ifBlank { entry.card.nameJa }}", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (entry.card.hasMultipleRarities) {
                            // 레어리티 변경 버튼
                            Row(
                                modifier = Modifier
                                    .background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(4.dp))
                                    .clickable { onChangeRarity(entry) }
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(entry.displayRarity, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onPrimaryContainer, fontWeight = FontWeight.Bold)
                                Icon(Icons.Default.KeyboardArrowDown, contentDescription = "레어리티 변경", modifier = Modifier.size(12.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
                            }
                        } else if (entry.displayRarity.isNotBlank()) {
                            Text(entry.displayRarity, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
                        }
                    }
                    val blockedReason = slotSummary.blockReasonFor(entry.card)
                    IconButton(
                        onClick = { onDecrease(entry.card.printId) },
                        modifier = Modifier.size(metrics.deckQtyButtonSize),
                    ) { Icon(Icons.Default.Remove, contentDescription = "감소") }
                    IconButton(
                        onClick = { onIncrease(entry.card.printId) },
                        modifier = Modifier.size(metrics.deckQtyButtonSize).alpha(if (blockedReason == null) 1f else 0.45f),
                    ) { Icon(Icons.Default.Add, contentDescription = "증가") }
                }
            }
        }
    }
}


@Composable
private fun ModernActionButton(
    text: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val alpha = if (enabled) 1f else 0.45f
    Box(
        modifier = modifier
            .alpha(alpha)
            .clip(RoundedCornerShape(9.dp))
            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.18f))
            .border(
                BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)),
                RoundedCornerShape(9.dp),
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

@Composable
private fun ModernIconActionButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier = modifier
            .size(36.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.18f))
            .border(
                BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)),
                RoundedCornerShape(10.dp),
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
        content = content,
    )
}

@Composable
private fun MobileLayout(
    state: HocgUiState,
    innerPadding: androidx.compose.foundation.layout.PaddingValues,
    metrics: ResponsiveUiMetrics,
    onSearchQueryChanged: (String) -> Unit,
    onSearchModeChanged: (SearchMode) -> Unit,
    onOpenOcrScanner: () -> Unit,
    ocrCloseDropdownSignal: Int,
    ocrOpenDropdownSignal: Int = 0,
    onDismissKeyboard: () -> Unit,
    onSelectPrint: (Long) -> Unit,
    onSelectIllustration: (String, String) -> Unit,
    onToggleImagePanel: () -> Unit,
    preferredLanguage: PreferredLanguage,
    multiWordTags: List<String> = emptyList(),
) {
    var imageExpanded by rememberSaveable { mutableStateOf(false) }
    var dropdownExpanded by rememberSaveable { mutableStateOf(false) }
    val recentCards = remember { mutableStateListOf<PrintRow>() }

    LaunchedEffect(ocrCloseDropdownSignal) {
        if (ocrCloseDropdownSignal > 0) {
            dropdownExpanded = false
        }
    }

    LaunchedEffect(ocrOpenDropdownSignal) {
        if (ocrOpenDropdownSignal > 0) {
            dropdownExpanded = true
        }
    }

    LaunchedEffect(state.selectedPrintId, state.results) {
        val pid = state.selectedPrintId ?: return@LaunchedEffect
        val matched = state.results.firstOrNull { it.printId == pid } ?: return@LaunchedEffect
        recentCards.removeAll { it.printId == pid }
        recentCards.add(0, matched)
        while (recentCards.size > 8) {
            recentCards.removeAt(recentCards.lastIndex)
        }
    }

    val selectedRow = state.results.firstOrNull { it.printId == state.selectedPrintId }
        ?: recentCards.firstOrNull { it.printId == state.selectedPrintId }
    val selectedDisplayName = selectedRow?.let { row ->
        when (preferredLanguage) {
            PreferredLanguage.KOREAN -> DbRepository.cleanDisplayName(row.nameKo).ifBlank { row.nameJa }
            PreferredLanguage.JAPANESE -> row.nameJa.ifBlank { DbRepository.cleanDisplayName(row.nameKo) }
        }
    }.orEmpty().ifBlank { state.selectedCardNumber }

    val selectAdjacentRarity = remember(state.selectedRarity, state.selectedImageUrl, state.selectedIllustrations) {
        { direction: Int ->
            selectAdjacentIllustration(
                selectedRarity = state.selectedRarity,
                illustrations = state.selectedIllustrations,
                fallbackImageUrl = state.selectedImageUrl,
                direction = direction,
                onSelect = onSelectIllustration,
            )
        }
    }

    val onPickCard: (Long) -> Unit = { printId ->
        dropdownExpanded = false
        onDismissKeyboard()
        onSelectPrint(printId)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(innerPadding)
            .padding(horizontal = metrics.screenPadding, vertical = metrics.sectionSpacing),
        verticalArrangement = Arrangement.spacedBy(metrics.sectionSpacing),
    ) {
        // 항시 상단 고정 검색 헤더 (내부 회색 플레이스홀더 + 우측 끝 카드 OCR 스캔 버튼)
        CompactInputField(
            value = state.searchQuery,
            onValueChange = { next ->
                onSearchQueryChanged(next)
                if (next.isNotBlank()) dropdownExpanded = true
            },
            placeholder = "카드번호 / 이름 / 태그 검색",
            height = metrics.inputHeight,
            enabled = !state.updateRunning,
            modifier = Modifier.fillMaxWidth(),
            leadingContent = {
                Icon(
                    imageVector = Icons.Default.Search,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            },
            trailingContent = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    if (state.searchQuery.isNotEmpty()) {
                        IconButton(
                            onClick = {
                                dropdownExpanded = false
                                onSearchQueryChanged("")
                            },
                            modifier = Modifier.size(32.dp),
                        ) {
                            Icon(
                                Icons.Default.Close,
                                contentDescription = "검색어 지우기",
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .padding(horizontal = 2.dp)
                            .width(1.dp)
                            .height(18.dp)
                            .background(MaterialTheme.colorScheme.outlineVariant),
                    )
                    IconButton(
                        onClick = onOpenOcrScanner,
                        enabled = !state.updateRunning,
                        modifier = Modifier.size(34.dp),
                    ) {
                        // iOS camera.viewfinder 스타일과 동일한 뷰파인더 + 카메라 아이콘
                        Box(
                            modifier = Modifier.size(22.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Default.CropFree,
                                contentDescription = "카드 OCR 스캔",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(21.dp),
                            )
                            Icon(
                                imageVector = Icons.Default.PhotoCamera,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(11.dp),
                            )
                        }
                    }
                }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onDismissKeyboard() }),
        )

        // 콤팩트 검색 모드 + 결과 드롭다운 토글
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                listOf(
                    SearchMode.PARTIAL to "일부 일치",
                    SearchMode.EXACT to "정확 일치",
                ).forEach { (mode, label) ->
                    val selected = state.searchMode == mode
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .background(
                                if (selected) MaterialTheme.colorScheme.primaryContainer
                                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                            )
                            .border(
                                BorderStroke(
                                    1.dp,
                                    if (selected) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.outlineVariant,
                                ),
                                RoundedCornerShape(16.dp),
                            )
                            .clickable(enabled = !state.updateRunning) {
                                onSearchModeChanged(mode)
                                if (state.searchQuery.isNotBlank()) dropdownExpanded = true
                            }
                            .padding(
                                horizontal = metrics.searchModeChipHorizontalPadding,
                                vertical = metrics.searchModeChipVerticalPadding,
                            ),
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            if (state.results.isNotEmpty() || state.searchQuery.isNotBlank()) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f))
                        .border(
                            BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
                            RoundedCornerShape(14.dp),
                        )
                        .clickable { dropdownExpanded = !dropdownExpanded }
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = if (dropdownExpanded) "목록 접기 (${state.results.size})" else "목록 펼침 (${state.results.size})",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Icon(
                        imageVector = if (dropdownExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                        contentDescription = if (dropdownExpanded) "목록 접기" else "목록 펼침",
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }

        UpdateStatusBlock(state)

        val hasSearchArea = state.searchQuery.isNotBlank() || state.results.isNotEmpty()
        val showListOnly = state.selectedPrintId == null && hasSearchArea

        if (hasSearchArea) {
            Surface(
                modifier = if (showListOnly && dropdownExpanded) {
                    Modifier.fillMaxWidth().weight(1f)
                } else {
                    Modifier.fillMaxWidth()
                },
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { dropdownExpanded = !dropdownExpanded },
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "검색 목록 (${state.results.size}건)",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f))
                                .border(
                                    BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                                    RoundedCornerShape(8.dp),
                                )
                                .clickable { dropdownExpanded = !dropdownExpanded }
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = if (dropdownExpanded) "접기" else "펼침",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Bold,
                            )
                            Icon(
                                imageVector = if (dropdownExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                                contentDescription = if (dropdownExpanded) "검색 목록 접기" else "검색 목록 펼침",
                                modifier = Modifier.size(15.dp),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                    if (dropdownExpanded) {
                        if (state.results.isEmpty()) {
                            Text(
                                text = if (state.searchMode == SearchMode.EXACT) {
                                    "정확 일치 검색 결과가 없습니다."
                                } else {
                                    "검색 결과가 없습니다."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.outline,
                                modifier = Modifier.padding(vertical = 8.dp),
                            )
                        } else {
                            Box(
                                modifier = if (showListOnly) {
                                    Modifier.fillMaxWidth().weight(1f)
                                } else {
                                    Modifier.fillMaxWidth().height(metrics.searchDropdownMaxHeight)
                                },
                            ) {
                                ResultsList(
                                    state = state,
                                    onSelect = onPickCard,
                                    preferredLanguage = preferredLanguage,
                                    multiWordTags = multiWordTags,
                                )
                            }
                        }
                    }
                }
            }
        }

        if (!showListOnly) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (state.selectedPrintId == null) {
                    Panel(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "상단 검색창에서 카드번호·이름·태그를 검색하세요.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.outline,
                        )
                    }
                } else {
                    if (state.imageCollapsed) {
                        Panel(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.Top,
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    if (state.selectedCardNumber.isNotBlank()) {
                                        Box(
                                            modifier = Modifier
                                                .background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(8.dp))
                                                .padding(horizontal = 8.dp, vertical = 3.dp),
                                        ) {
                                            Text(
                                                text = state.selectedCardNumber,
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.SemiBold,
                                            )
                                        }
                                    }
                                    Text(
                                        text = selectedDisplayName,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                ModernActionButton(
                                    text = "펼치기",
                                    onClick = onToggleImagePanel,
                                    modifier = Modifier.widthIn(min = 64.dp),
                                )
                            }
                        }
                    } else {
                        Panel(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.Top,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .width(metrics.detailImageWidth)
                                        .height(metrics.detailImageHeight)
                                        .clip(RoundedCornerShape(8.dp)),
                                ) {
                                    ImagePanel(
                                        imageState = state.imageState,
                                        onTap = { imageExpanded = true },
                                        onSwipeRarity = selectAdjacentRarity,
                                    )
                                }
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.Top,
                                    ) {
                                        if (state.selectedCardNumber.isNotBlank()) {
                                            Box(
                                                modifier = Modifier
                                                    .background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(8.dp))
                                                    .padding(horizontal = 8.dp, vertical = 3.dp),
                                            ) {
                                                Text(
                                                    text = state.selectedCardNumber,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.SemiBold,
                                                )
                                            }
                                        } else {
                                            Spacer(modifier = Modifier.width(1.dp))
                                        }
                                        ModernActionButton(
                                            text = "접기",
                                            onClick = onToggleImagePanel,
                                            modifier = Modifier.widthIn(min = 64.dp),
                                        )
                                    }
                                    Text(
                                        text = selectedDisplayName,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    SearchRaritySelector(
                                        selectedRarity = state.selectedRarity,
                                        illustrations = state.selectedIllustrations,
                                        fallbackImageUrl = state.selectedImageUrl,
                                        onSelect = onSelectIllustration,
                                    )
                                }
                            }
                        }
                    }

                    Text("카드 효과", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Panel(modifier = Modifier.fillMaxWidth()) {
                        DetailPanel(
                            koText = state.detailKoText,
                            jaText = state.detailJaText,
                            detailLoading = state.detailLoading,
                            preferredLanguage = preferredLanguage,
                            scrollable = false,
                            multiWordTags = multiWordTags,
                        )
                    }
                }
            }
        } else if (!dropdownExpanded) {
            Panel(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "목록을 펼쳐 카드를 선택하면 상세 정보가 표시됩니다.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.outline,
                )
            }
            Spacer(modifier = Modifier.weight(1f))
        }


    }

    if (imageExpanded) {
        Dialog(
            onDismissRequest = { imageExpanded = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.92f))
                    .padding(16.dp),
                contentAlignment = Alignment.Center,
            ) {
                ImagePanel(
                    imageState = state.imageState,
                    onTap = { imageExpanded = false },
                    onSwipeRarity = selectAdjacentRarity,
                )
            }
        }
    }
}

@Composable
private fun UpdateStatusBlock(state: HocgUiState) {
    if (state.updateRunning || (state.updateStatusError && state.updateStatus.isNotBlank())) {
        Text(
            text = state.updateStatus.ifBlank { "작업 중..." },
            color = if (state.updateStatusError) {
                MaterialTheme.colorScheme.error
            } else {
                MaterialTheme.colorScheme.tertiary
            },
            style = MaterialTheme.typography.bodySmall,
        )
    }

    if (!state.persistentMessage.isNullOrBlank()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(12.dp),
                )
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Text(
                text = state.persistentMessage,
                color = MaterialTheme.colorScheme.onErrorContainer,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun Panel(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier = modifier
            .border(BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), RoundedCornerShape(10.dp))
            .padding(10.dp),
        content = content,
    )
}

@Composable
private fun ResultsList(
    state: HocgUiState,
    onSelect: (Long) -> Unit,
    preferredLanguage: PreferredLanguage,
    multiWordTags: List<String> = emptyList(),
) {
    if (state.results.isEmpty()) {
        Text(
            text = "검색 결과가 없습니다.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.outline,
        )
        return
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(ConsumeScrollNestedScrollConnection),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        items(state.results, key = { it.printId }) { row ->
            ResultItem(
                row = row,
                selected = state.selectedPrintId == row.printId,
                onClick = { onSelect(row.printId) },
                preferredLanguage = preferredLanguage,
            )
        }
    }
}

@Composable
private fun ResultItem(row: PrintRow, selected: Boolean, onClick: () -> Unit, preferredLanguage: PreferredLanguage) {
    val displayName = when (preferredLanguage) {
        PreferredLanguage.KOREAN -> {
            val cleanKo = DbRepository.cleanDisplayName(row.nameKo)
            cleanKo.ifBlank { row.nameJa }
        }
        PreferredLanguage.JAPANESE -> row.nameJa.ifBlank { DbRepository.cleanDisplayName(row.nameKo) }
    }.ifBlank { "(이름 없음)" }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(8.dp),
            )
            .clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .height(32.dp)
                .background(
                    color = if (selected) MaterialTheme.colorScheme.primary else androidx.compose.ui.graphics.Color.Transparent,
                    shape = RoundedCornerShape(topStart = 8.dp, bottomStart = 8.dp),
                )
        )
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 9.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (row.cardNumber.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(8.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(text = row.cardNumber, style = MaterialTheme.typography.labelSmall)
                }
            }
            Text(
                text = displayName,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

private fun selectAdjacentIllustration(
    selectedRarity: String,
    illustrations: List<IllustrationOption>,
    fallbackImageUrl: String,
    direction: Int,
    onSelect: (String, String) -> Unit,
) {
    if (illustrations.size <= 1 || direction == 0) return
    val currentIndex = illustrations.indexOfFirst { it.rarity == selectedRarity }.takeIf { it >= 0 } ?: 0
    val nextIndex = (currentIndex + direction).floorMod(illustrations.size)
    val option = illustrations[nextIndex]
    val imageUrl = option.imageUrl.trim().ifEmpty { fallbackImageUrl }
    onSelect(option.rarity, imageUrl)
}

private fun Int.floorMod(modulus: Int): Int = ((this % modulus) + modulus) % modulus

@Composable
private fun ImagePanel(
    imageState: ImageState,
    onTap: (() -> Unit)? = null,
    onSwipeRarity: ((Int) -> Unit)? = null,
) {
    var totalHorizontalDrag by remember { mutableStateOf(0f) }
    val gestureModifier = Modifier
        .fillMaxSize()
        .then(
            if (onSwipeRarity == null) {
                Modifier
            } else {
                Modifier.pointerInput(onSwipeRarity) {
                    detectHorizontalDragGestures(
                        onDragStart = { totalHorizontalDrag = 0f },
                        onHorizontalDrag = { change, dragAmount ->
                            totalHorizontalDrag += dragAmount
                            change.consume()
                        },
                        onDragEnd = {
                            when {
                                totalHorizontalDrag <= -48f -> onSwipeRarity(1)
                                totalHorizontalDrag >= 48f -> onSwipeRarity(-1)
                            }
                            totalHorizontalDrag = 0f
                        },
                        onDragCancel = { totalHorizontalDrag = 0f },
                    )
                }
            },
        )
        .then(
            if (onTap == null) {
                Modifier
            } else {
                Modifier.pointerInput(onTap) { detectTapGestures(onTap = { onTap() }) }
            },
        )

    Box(modifier = gestureModifier, contentAlignment = Alignment.Center) {
        when (imageState) {
            is ImageState.Local -> {
                AsyncImage(
                    model = imageState.file,
                    contentDescription = "카드 이미지",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Fit,
                )
            }

            is ImageState.Remote -> {
                AsyncImage(
                    model = imageState.url,
                    contentDescription = "카드 이미지",
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Fit,
                )
            }

            ImageState.Loading -> {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CircularProgressIndicator(strokeWidth = 2.dp)
                    Text("이미지 로딩 중...", style = MaterialTheme.typography.bodySmall)
                }
            }

            is ImageState.Placeholder -> {
                Placeholder(imageState.message, error = false)
            }

            is ImageState.Error -> {
                Placeholder(imageState.message, error = true)
            }
        }
    }
}

@Composable
private fun Placeholder(message: String, error: Boolean) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = if (error) Icons.Default.BrokenImage else Icons.Default.Image,
            contentDescription = null,
            modifier = Modifier.size(30.dp),
            tint = MaterialTheme.colorScheme.outline,
        )
        Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
    }
}

@Composable
private fun DetailPanel(
    koText: String,
    jaText: String,
    detailLoading: Boolean,
    preferredLanguage: PreferredLanguage,
    scrollable: Boolean,
    multiWordTags: List<String> = emptyList(),
) {
    val koLines = remember(koText, multiWordTags) { splitDetailLines(koText, language = DetailTextLanguage.KOREAN, multiWordTags = multiWordTags) }
    val jaLines = remember(jaText, multiWordTags) { splitDetailLines(jaText, language = DetailTextLanguage.JAPANESE, multiWordTags = multiWordTags) }

    // Build highlight regex once per multiWordTags change, reuse for all lines
    val highlightRegex = remember(multiWordTags) {
        val base = buildTagTokenRegex(multiWordTags)
        Regex("${base.pattern}|블룸 이펙트|ブルームエフェクト")
    }

    val hasKo = koLines.isNotEmpty()
    val hasJa = jaLines.isNotEmpty()
    val showJaFirst = !hasKo

    var koExpanded by rememberSaveable(koText, jaText, preferredLanguage) {
        mutableStateOf(hasKo && (!hasJa || preferredLanguage == PreferredLanguage.KOREAN))
    }
    var jaExpanded by rememberSaveable(koText, jaText, preferredLanguage) {
        mutableStateOf(hasJa && (!hasKo || preferredLanguage == PreferredLanguage.JAPANESE))
    }

    val contentModifier = if (scrollable) {
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
    } else {
        Modifier.fillMaxWidth()
    }

    Column(
        modifier = contentModifier,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (!hasKo && !hasJa) {
            if (detailLoading) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Text("(본문 로딩 중...)", style = MaterialTheme.typography.bodyMedium)
                }
            } else {
                Text("(본문 없음)", style = MaterialTheme.typography.bodyMedium)
            }
            return@Column
        }

        if (hasKo && hasJa) {
            ExpandableDetailSection(
                title = "한국어",
                lines = koLines,
                expanded = koExpanded,
                onToggle = { koExpanded = !koExpanded },
                highlightRegex = highlightRegex,
            )
            ExpandableDetailSection(
                title = "일본어",
                lines = jaLines,
                expanded = jaExpanded,
                onToggle = { jaExpanded = !jaExpanded },
                highlightRegex = highlightRegex,
            )
            return@Column
        }

        val singleTitle = if (hasKo) "한국어" else "일본어"
        val singleLines = if (showJaFirst) jaLines else koLines
        SectionChip(singleTitle)
        for (line in singleLines) {
            DetailLine(line, highlightRegex)
        }
    }
}

@Composable
private fun ExpandableDetailSection(
    title: String,
    lines: List<String>,
    expanded: Boolean,
    onToggle: () -> Unit,
    highlightRegex: Regex,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        SectionChip(title)
        Text(
            text = if (expanded) "접기" else "펼치기",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
        )
    }

    if (!expanded) {
        return
    }

    for (line in lines) {
        DetailLine(line, highlightRegex)
    }
}

private data class SectionChipPalette(
    val background: androidx.compose.ui.graphics.Color,
    val border: androidx.compose.ui.graphics.Color,
    val content: androidx.compose.ui.graphics.Color,
)

@Composable
private fun resolveSectionChipPalette(text: String): SectionChipPalette {
    val normalized = text.trim()
    val isDark = MaterialTheme.colorScheme.background.red < 0.5f
    return when {
        // 아츠 -> 회색 칩셋 (카드 아츠 배지 색상)
        normalized == "아츠" || normalized == "アーツ" -> if (isDark) {
            SectionChipPalette(
                background = androidx.compose.ui.graphics.Color(0xFF9E9E9E).copy(alpha = 0.26f),
                border = androidx.compose.ui.graphics.Color(0xFFBDBDBD).copy(alpha = 0.60f),
                content = androidx.compose.ui.graphics.Color(0xFFEEEEEE),
            )
        } else {
            SectionChipPalette(
                background = androidx.compose.ui.graphics.Color(0xFF757575).copy(alpha = 0.18f),
                border = androidx.compose.ui.graphics.Color(0xFF616161).copy(alpha = 0.55f),
                content = androidx.compose.ui.graphics.Color(0xFF373737),
            )
        }
        // 기프트 -> 녹색 칩셋 (카드 기프트 배지 색상)
        normalized == "기프트" || normalized == "ギフト" -> if (isDark) {
            SectionChipPalette(
                background = androidx.compose.ui.graphics.Color(0xFF2E7D32).copy(alpha = 0.34f),
                border = androidx.compose.ui.graphics.Color(0xFF66BB6A).copy(alpha = 0.70f),
                content = androidx.compose.ui.graphics.Color(0xFFA5D6A7),
            )
        } else {
            SectionChipPalette(
                background = androidx.compose.ui.graphics.Color(0xFF43A047).copy(alpha = 0.18f),
                border = androidx.compose.ui.graphics.Color(0xFF2E7D32).copy(alpha = 0.60f),
                content = androidx.compose.ui.graphics.Color(0xFF1B5E20),
            )
        }
        // 콜라보 이펙트 -> 빨간 칩셋 (카드 콜라보 배지 색상)
        normalized == "콜라보 이펙트" || normalized == "コラボエフェクト" -> if (isDark) {
            SectionChipPalette(
                background = androidx.compose.ui.graphics.Color(0xFFC62828).copy(alpha = 0.34f),
                border = androidx.compose.ui.graphics.Color(0xFFEF5350).copy(alpha = 0.70f),
                content = androidx.compose.ui.graphics.Color(0xFFFFCDD2),
            )
        } else {
            SectionChipPalette(
                background = androidx.compose.ui.graphics.Color(0xFFE53935).copy(alpha = 0.16f),
                border = androidx.compose.ui.graphics.Color(0xFFC62828).copy(alpha = 0.60f),
                content = androidx.compose.ui.graphics.Color(0xFFB71C1C),
            )
        }
        // 블룸 이펙트 -> 파란 칩셋 (카드 블룸 배지 색상)
        normalized == "블룸 이펙트" || normalized == "ブルームエフェクト" -> if (isDark) {
            SectionChipPalette(
                background = androidx.compose.ui.graphics.Color(0xFF1565C0).copy(alpha = 0.34f),
                border = androidx.compose.ui.graphics.Color(0xFF42A5F5).copy(alpha = 0.70f),
                content = androidx.compose.ui.graphics.Color(0xFF90CAF9),
            )
        } else {
            SectionChipPalette(
                background = androidx.compose.ui.graphics.Color(0xFF1E88E5).copy(alpha = 0.16f),
                border = androidx.compose.ui.graphics.Color(0xFF1565C0).copy(alpha = 0.60f),
                content = androidx.compose.ui.graphics.Color(0xFF0D47A1),
            )
        }
        // SP 오시 스킬 -> 골드/주황 칩셋
        normalized == "SP 오시 스킬" || normalized == "SP推しスキル" -> if (isDark) {
            SectionChipPalette(
                background = androidx.compose.ui.graphics.Color(0xFFEF6C00).copy(alpha = 0.34f),
                border = androidx.compose.ui.graphics.Color(0xFFFFA726).copy(alpha = 0.70f),
                content = androidx.compose.ui.graphics.Color(0xFFFFCC80),
            )
        } else {
            SectionChipPalette(
                background = androidx.compose.ui.graphics.Color(0xFFFB8C00).copy(alpha = 0.18f),
                border = androidx.compose.ui.graphics.Color(0xFFEF6C00).copy(alpha = 0.60f),
                content = androidx.compose.ui.graphics.Color(0xFFE65100),
            )
        }
        // 오시 스테이지 스킬 -> 보라 칩셋
        normalized == "오시 스테이지 스킬" || normalized == "推しステージスキル" -> if (isDark) {
            SectionChipPalette(
                background = androidx.compose.ui.graphics.Color(0xFF7B1FA2).copy(alpha = 0.34f),
                border = androidx.compose.ui.graphics.Color(0xFFAB47BC).copy(alpha = 0.70f),
                content = androidx.compose.ui.graphics.Color(0xFFCE93D8),
            )
        } else {
            SectionChipPalette(
                background = androidx.compose.ui.graphics.Color(0xFF8E24AA).copy(alpha = 0.16f),
                border = androidx.compose.ui.graphics.Color(0xFF6A1B9A).copy(alpha = 0.60f),
                content = androidx.compose.ui.graphics.Color(0xFF4A148C),
            )
        }
        // 오시 스킬 -> 핑크/마젠타 칩셋
        normalized == "오시 스킬" || normalized == "推しスキル" -> if (isDark) {
            SectionChipPalette(
                background = androidx.compose.ui.graphics.Color(0xFFAD1457).copy(alpha = 0.34f),
                border = androidx.compose.ui.graphics.Color(0xFFEC407A).copy(alpha = 0.70f),
                content = androidx.compose.ui.graphics.Color(0xFFF48FB1),
            )
        } else {
            SectionChipPalette(
                background = androidx.compose.ui.graphics.Color(0xFFD81B60).copy(alpha = 0.16f),
                border = androidx.compose.ui.graphics.Color(0xFFAD1457).copy(alpha = 0.60f),
                content = androidx.compose.ui.graphics.Color(0xFF880E4F),
            )
        }
        // 엑스트라 -> 남보라/인디고 칩셋
        normalized == "엑스트라" || normalized == "エクストラ" -> if (isDark) {
            SectionChipPalette(
                background = androidx.compose.ui.graphics.Color(0xFF4527A0).copy(alpha = 0.34f),
                border = androidx.compose.ui.graphics.Color(0xFF7E57C2).copy(alpha = 0.70f),
                content = androidx.compose.ui.graphics.Color(0xFFB39DDB),
            )
        } else {
            SectionChipPalette(
                background = androidx.compose.ui.graphics.Color(0xFF5E35B1).copy(alpha = 0.16f),
                border = androidx.compose.ui.graphics.Color(0xFF4527A0).copy(alpha = 0.60f),
                content = androidx.compose.ui.graphics.Color(0xFF311B92),
            )
        }
        // 서포트 유형 -> 청록/틸 칩셋
        normalized.startsWith("서포트") || normalized.startsWith("サポート") -> if (isDark) {
            SectionChipPalette(
                background = androidx.compose.ui.graphics.Color(0xFF00695C).copy(alpha = 0.34f),
                border = androidx.compose.ui.graphics.Color(0xFF26A69A).copy(alpha = 0.70f),
                content = androidx.compose.ui.graphics.Color(0xFF80CBC4),
            )
        } else {
            SectionChipPalette(
                background = androidx.compose.ui.graphics.Color(0xFF00897B).copy(alpha = 0.16f),
                border = androidx.compose.ui.graphics.Color(0xFF00695C).copy(alpha = 0.60f),
                content = androidx.compose.ui.graphics.Color(0xFF004D40),
            )
        }
        // 태그 -> 스카이블루 칩셋
        normalized == "태그" || normalized == "タグ" -> if (isDark) {
            SectionChipPalette(
                background = androidx.compose.ui.graphics.Color(0xFF0277BD).copy(alpha = 0.30f),
                border = androidx.compose.ui.graphics.Color(0xFF29B6F6).copy(alpha = 0.65f),
                content = androidx.compose.ui.graphics.Color(0xFF81D4FA),
            )
        } else {
            SectionChipPalette(
                background = androidx.compose.ui.graphics.Color(0xFF0288D1).copy(alpha = 0.15f),
                border = androidx.compose.ui.graphics.Color(0xFF0277BD).copy(alpha = 0.55f),
                content = androidx.compose.ui.graphics.Color(0xFF01579B),
            )
        }
        else -> SectionChipPalette(
            background = MaterialTheme.colorScheme.secondaryContainer,
            border = MaterialTheme.colorScheme.outline.copy(alpha = 0.40f),
            content = MaterialTheme.colorScheme.onSecondaryContainer,
        )
    }
}

@Composable
private fun SectionChip(text: String) {
    val palette = resolveSectionChipPalette(text)
    Box(
        modifier = Modifier
            .background(palette.background, RoundedCornerShape(8.dp))
            .border(BorderStroke(1.dp, palette.border), RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = palette.content,
        )
    }
}

@Composable
private fun DetailLine(line: String, highlightRegex: Regex) {
    splitSectionLabel(line)?.let { (label, rest) ->
        if (rest.isBlank()) {
            SectionChip(label)
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SectionChip(label)
                Text(buildHighlightedTagText(rest, MaterialTheme.colorScheme.primary, highlightRegex), style = MaterialTheme.typography.bodyMedium)
            }
        }
        return
    }

    Text(buildHighlightedTagText(line, MaterialTheme.colorScheme.primary, highlightRegex), style = MaterialTheme.typography.bodyMedium)
}

private fun buildHighlightedTagText(text: String, highlightColor: androidx.compose.ui.graphics.Color, highlightRegex: Regex) = buildAnnotatedString {
    var cursor = 0
    for (match in highlightRegex.findAll(text)) {
        if (match.range.first > cursor) {
            append(text.substring(cursor, match.range.first))
        }
        withStyle(
            SpanStyle(
                color = highlightColor,
                fontWeight = FontWeight.SemiBold,
            ),
        ) {
            append(match.value)
        }
        cursor = match.range.last + 1
    }
    if (cursor < text.length) {
        append(text.substring(cursor))
    }
}

private fun splitSectionLabel(line: String): Pair<String, String>? {
    val trimmed = line.trim()
    val separators = listOf(" ", ":", "：", "[", "(", "【")
    for (label in SECTION_LABELS_SORTED) {
        if (trimmed == label) {
            return label to ""
        }
        if (!trimmed.startsWith(label)) {
            continue
        }
        val suffix = trimmed.removePrefix(label)
        val rest = suffix.trim()
        if (rest.isEmpty()) {
            return label to ""
        }
        if (separators.any { suffix.startsWith(it) }) {
            return label to rest
        }
    }
    return null
}

private fun sanitizeDetailLine(line: String): String {
    val strippedHtml = HTML_TAG_REGEX.replace(line, " ")
    val strippedWidth = WIDTH_ARTIFACT_REGEX.replace(strippedHtml, " ")
    val trimmed = strippedWidth.trim()
    if (trimmed.isNotEmpty() && DETAIL_PREFIX_PATTERN.matches(trimmed)) {
        return trimmed
    }
    return DETAIL_PREFIX_PATTERN.replace(trimmed, "")
}

private fun mergeBrokenTagLines(lines: List<String>, tagRegex: Regex? = null): List<String> {
    val output = mutableListOf<String>()
    var index = 0

    while (index < lines.size) {
        val line = lines[index].trim()
        if (line == "태그" || line == "タグ") {
            val tags = mutableListOf<String>()
            var cursor = index

            while (cursor < lines.size) {
                val current = lines[cursor].trim()
                if (current == line && cursor + 1 < lines.size && lines[cursor + 1].trim().startsWith("#")) {
                    tags += lines[cursor + 1].trim()
                    cursor += 2
                    continue
                }
                if (current.startsWith("#")) {
                    tags += current
                    cursor += 1
                    continue
                }
                break
            }

            if (tags.isNotEmpty()) {
                output += "$line ${tags.joinToString(" ")}".trim()
                index = cursor
                continue
            }
        }

        output += lines[index]
        index += 1
    }

    return output
}

private fun splitDetailLines(text: String, language: DetailTextLanguage, multiWordTags: List<String> = emptyList()): List<String> {
    // Build tag regex once for this call — reused in normalizeTagLine
    val tagRegex = buildTagTokenRegex(multiWordTags)
    val payload = when (language) {
        DetailTextLanguage.KOREAN -> prettifyKoDetailText(text, multiWordTags, tagRegex)
        DetailTextLanguage.JAPANESE -> prettifyJaDetailText(text, multiWordTags, tagRegex)
    }
    val lines = payload.lines()
        .map(::sanitizeDetailLine)
        .map(::normalizeInlineWhitespace)
        .filter { it.isNotEmpty() }

    return mergeBrokenTagLines(lines)
}

private fun prettifyKoDetailText(text: String, multiWordTags: List<String> = emptyList(), tagRegex: Regex? = null): String {
    return prettifyDetailText(
        text = text,
        replacements = KO_DETAIL_REPLACEMENTS,
        sectionMarkerRegex = KO_SECTION_MARKER_REGEX,
        lineBreakPatterns = KO_LINE_BREAK_PATTERNS,
        sectionBreakOnceLabels = listOf("블룸 이펙트"),
        tagLabel = "태그",
        metadataTokens = KO_METADATA_TOKEN_SET,
        stripJapaneseChars = true,
        multiWordTags = multiWordTags,
        tagRegex = tagRegex,
    )
}

private fun prettifyJaDetailText(text: String, multiWordTags: List<String> = emptyList(), tagRegex: Regex? = null): String {
    return prettifyDetailText(
        text = text,
        replacements = JA_DETAIL_REPLACEMENTS,
        sectionMarkerRegex = JA_SECTION_MARKER_REGEX,
        lineBreakPatterns = JA_LINE_BREAK_PATTERNS,
        sectionBreakOnceLabels = listOf("ブルームエフェクト"),
        tagLabel = "タグ",
        metadataTokens = JA_METADATA_TOKEN_SET,
        multiWordTags = multiWordTags,
        tagRegex = tagRegex,
    )
}

private fun prettifyDetailText(
    text: String,
    replacements: List<Pair<String, String>>,
    sectionMarkerRegex: Regex,
    lineBreakPatterns: List<Pair<Regex, String>>,
    sectionBreakOnceLabels: List<String>,
    tagLabel: String,
    metadataTokens: Set<String>,
    stripJapaneseChars: Boolean = false,
    multiWordTags: List<String> = emptyList(),
    tagRegex: Regex? = null,
): String {
    val effectiveTagRegex = tagRegex ?: buildTagTokenRegex(multiWordTags)
    var normalized = text.trim()
    if (normalized.isEmpty()) {
        return ""
    }

    replacements.forEach { (before, after) ->
        normalized = normalized.replace(before, after)
    }
    if (stripJapaneseChars) {
        normalized = JAPANESE_CHAR_REGEX.replace(normalized, " ")
    }
    normalized = BULLET_SQUARE_SPLIT_REGEX.replace(normalized, "\n■")

    var lines = normalized.lines()
        .map(::normalizeInlineWhitespace)
        .filter { it.isNotEmpty() }

        if (lines.size <= 2) {
            var merged = normalizeInlineWhitespace(lines.joinToString(" "))
            val marker = sectionMarkerRegex.find(merged)
            if (
                marker != null &&
                marker.range.first > 0 &&
                !marker.value.startsWith("#") &&
                !merged.startsWith("■") &&
                !merged.startsWith("◆") &&
                !DETAIL_PREFIX_PATTERN.containsMatchIn(merged)
            ) {
                merged = merged.substring(marker.range.first)
            }

        merged = protectMultiWordTags(merged, multiWordTags)
        sectionBreakOnceLabels.forEach { label ->
            merged = insertSectionBreakOnce(merged, label)
        }
        lineBreakPatterns.forEach { (pattern, replacement) ->
            merged = merged.replace(pattern, replacement)
        }
        merged = restoreMultiWordTags(merged)

        lines = merged.lines()
            .map(::normalizeInlineWhitespace)
            .filter { it.isNotEmpty() }
    }

    val expanded = lines

    val markerIndex = expanded.indexOfFirst { splitSectionLabel(it) != null }
    val hasLeadingBullet = markerIndex > 0 && expanded.take(markerIndex).any { it.startsWith("■") || it.startsWith("◆") }
    val trimmed = if (markerIndex >= 0 && !hasLeadingBullet) expanded.drop(markerIndex) else expanded
    val filtered = trimmed.filterNot { isNoiseMetadataLine(it, metadataTokens) }

    val result = mutableListOf<String>()
    for (line in filtered) {
        if (isStandaloneTagMetadataLine(line, effectiveTagRegex)) {
            if (result.lastOrNull() != tagLabel) {
                result += tagLabel
            }
            result += normalizeTagLine(line, effectiveTagRegex)
            continue
        }

        if (line == tagLabel && result.lastOrNull() == tagLabel) {
            continue
        }
        if (line in SECTION_LABELS && result.lastOrNull() == line) {
            continue
        }
        result += line
    }

    return result.joinToString("\n")
}

private fun insertSectionBreakOnce(text: String, label: String): String {
    val pattern = Regex("\\s*${Regex.escape(label)}\\s*")
    return pattern.replaceFirst(text, "\n$label\n")
}

private fun normalizeInlineWhitespace(text: String): String {
    return text.replace(Regex("\\s+"), " ").trim()
}

private fun isStandaloneTagMetadataLine(line: String, tagRegex: Regex): Boolean {
    val normalized = normalizeInlineWhitespace(line)
    if (!normalized.startsWith("#")) {
        return false
    }

    val tags = tagRegex.findAll(normalized).map { it.value }.toList()
    if (tags.isEmpty()) {
        return false
    }

    var remainder = normalized
    for (tag in tags) {
        remainder = remainder.replace(tag, " ")
    }
    return normalizeInlineWhitespace(remainder).isEmpty()
}

private fun expandTagLinesHelper(lines: List<String>, tagLabel: String): List<String> {
    val result = mutableListOf<String>()
    for (line in lines) {
        if (!line.contains('#')) {
            result += line
            continue
        }
        val jaMatch = JA_TAG_OBJECT_SPLIT_REGEX.matchEntire(line)
        if (jaMatch != null) {
            result += tagLabel
            result += normalizeInlineWhitespace(jaMatch.groupValues[1])
            val tail = normalizeInlineWhitespace(jaMatch.groupValues[2])
            if (tail.isNotEmpty()) {
                if (tail.contains('#')) {
                    result += expandTagLinesHelper(listOf(tail), tagLabel)
                } else {
                    result += tail
                }
            }
        } else {
            result += line
        }
    }
    return result
}

private fun normalizeTagLine(line: String, tagRegex: Regex): String {
    val tags = tagRegex.findAll(line).map { it.value }.toList()
    if (tags.isEmpty()) {
        return normalizeInlineWhitespace(line)
    }

    var tail = line
    for (tag in tags) {
        tail = tail.replace(tag, " ")
    }
    val remainder = normalizeInlineWhitespace(tail)
    return if (remainder.isEmpty()) {
        tags.joinToString(" ")
    } else {
        "${tags.joinToString(" ")} $remainder"
    }
}

private fun isNoiseMetadataLine(line: String, metadataTokens: Set<String>): Boolean {
    val normalized = normalizeInlineWhitespace(line)
    if (normalized.isEmpty()) {
        return true
    }

    val lowered = normalized.lowercase(Locale.ROOT)
    if (SCALAR_METADATA_PATTERN.matches(lowered)) {
        return true
    }

    val tokens = lowered.split(" ").filter { it.isNotBlank() }
    if (tokens.isNotEmpty() && tokens.all { token ->
            token in metadataTokens || DIGIT_TOKEN_PATTERN.matches(token)
        }) {
        return true
    }

    return false
}

@Composable
private fun ThemeModeItem(
    mode: AppThemeMode,
    selectedMode: AppThemeMode,
    onSelected: (AppThemeMode) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onSelected(mode) }
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(
            selected = selectedMode == mode,
            onClick = { onSelected(mode) },
        )
        Text(
            text = mode.label,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun PreferredLanguageItem(
    language: PreferredLanguage,
    selectedLanguage: PreferredLanguage,
    onSelected: (PreferredLanguage) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onSelected(language) }
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(
            selected = selectedLanguage == language,
            onClick = { onSelected(language) },
        )
        Text(
            text = language.label,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun scaledHeightDp(ratio: Float, minPx: Int, maxPx: Int): Dp {
    val config = androidx.compose.ui.platform.LocalConfiguration.current
    val scaled = (config.screenHeightDp * ratio).roundToInt()
    return scaled.coerceIn(minPx, maxPx).dp
}

private fun snappedListHeightDp(rawHeight: Dp): Dp {
    val panelVerticalPadding = 20
    val rowHeight = 38
    val rowSpacing = 4
    val rowStride = rowHeight + rowSpacing

    val raw = rawHeight.value.roundToInt()
    val available = (raw - panelVerticalPadding + rowSpacing).coerceAtLeast(rowStride)
    val fullRows = (available / rowStride).coerceAtLeast(1)
    val snappedInner = fullRows * rowStride - rowSpacing
    return (snappedInner + panelVerticalPadding).dp
}

private fun buildTagTokenRegex(multiWordTags: List<String>): Regex {
    val parts = mutableListOf<String>()
    for (tag in multiWordTags) {
        parts += Regex.escape(tag)
    }
    for (pat in KO_MW_TAG_PATTERNS) {
        parts += pat.pattern
    }
    parts += "#[^\\s#]+"
    return Regex(parts.joinToString("|"))
}

private fun protectMultiWordTags(text: String, tags: List<String>): String {
    var result = text
    for (tag in tags) {
        result = result.replace(tag, tag.replace(" ", MW_PLACEHOLDER))
    }
    for (pat in KO_MW_TAG_PATTERNS) {
        result = pat.replace(result) { match ->
            match.value.replace(" ", MW_PLACEHOLDER)
        }
    }
    return result
}

private fun restoreMultiWordTags(text: String): String {
    return text.replace(MW_PLACEHOLDER, " ")
}

private fun openExternalUrl(context: android.content.Context, url: String) {
    val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return
    val intent = Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching {
        context.startActivity(intent)
    }
}

/**
 * Lets LazyColumn consume drag/fling first, then swallows leftover delta so
 * the parent Column( verticalScroll ) does not move from inner-list gestures.
 */
private val ConsumeScrollNestedScrollConnection = object : NestedScrollConnection {
    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset = Offset.Zero

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset = available

    override suspend fun onPreFling(available: Velocity): Velocity = Velocity.Zero

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity = available
}

@Composable
internal fun FloatingToastPill(
    message: String,
    loading: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val pillShape = RoundedCornerShape(24.dp)
    Box(
        modifier = modifier
            .shadow(
                elevation = 10.dp,
                shape = pillShape,
                ambientColor = androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.28f),
                spotColor = androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.32f),
            )
            .clip(pillShape)
            .background(androidx.compose.ui.graphics.Color(0xE014171F))
            .border(
                BorderStroke(1.dp, androidx.compose.ui.graphics.Color.White.copy(alpha = 0.16f)),
                pillShape,
            )
            .padding(horizontal = 18.dp, vertical = 10.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (loading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(15.dp),
                    strokeWidth = 2.dp,
                    color = androidx.compose.ui.graphics.Color.White,
                )
            }
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = androidx.compose.ui.graphics.Color.White,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun RarityPickerBottomSheet(
    card: DeckCardCandidate,
    currentRarity: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val sheetShape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    val accentBlue = androidx.compose.ui.graphics.Color(0xFF8CC8FF)
    androidx.compose.material3.ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = sheetShape,
        containerColor = androidx.compose.ui.graphics.Color(0xEE14171F),
        contentColor = androidx.compose.ui.graphics.Color.White,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 10.dp, bottom = 6.dp)
                    .width(38.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(50))
                    .background(androidx.compose.ui.graphics.Color.White.copy(alpha = 0.28f)),
            )
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                card.nameKo.ifBlank { card.nameJa },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = androidx.compose.ui.graphics.Color.White,
            )
            Text(
                "레어리티 선택",
                style = MaterialTheme.typography.bodyMedium,
                color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.72f),
            )
            androidx.compose.foundation.lazy.LazyRow(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(card.selectableIllustrations) { option ->
                    val isSelected = option.rarity == currentRarity
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .width(90.dp)
                            .clickable { onSelect(option.rarity) },
                    ) {
                        val imgUrl = if (option.imageUrl.isNotEmpty()) option.imageUrl else card.imageUrl
                        val hasImageUrl = imgUrl.trim().isNotEmpty()
                        if (hasImageUrl) {
                            AsyncImage(
                                model = resolveCardImageUrl(imgUrl),
                                contentDescription = option.rarity,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(400f / 558f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .border(
                                        width = if (isSelected) 2.5.dp else 1.dp,
                                        color = if (isSelected) accentBlue else androidx.compose.ui.graphics.Color.White.copy(alpha = 0.16f),
                                        shape = RoundedCornerShape(8.dp),
                                    ),
                                contentScale = ContentScale.Crop,
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(400f / 558f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(androidx.compose.ui.graphics.Color.White.copy(alpha = 0.08f))
                                    .border(
                                        width = if (isSelected) 2.5.dp else 1.dp,
                                        color = if (isSelected) accentBlue else androidx.compose.ui.graphics.Color.White.copy(alpha = 0.16f),
                                        shape = RoundedCornerShape(8.dp),
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Image,
                                    contentDescription = null,
                                    tint = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.55f),
                                )
                            }
                        }
                        Text(
                            option.rarity,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            color = if (isSelected) accentBlue else androidx.compose.ui.graphics.Color.White,
                        )
                        if (isSelected) {
                            Icon(
                                Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = accentBlue,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}


private fun Modifier.clearFocusOnTap(focusManager: FocusManager): Modifier {
    return pointerInput(focusManager) {
        awaitEachGesture {
            awaitFirstDown(
                requireUnconsumed = false,
                pass = PointerEventPass.Final,
            )
            focusManager.clearFocus(force = true)
            waitForUpOrCancellation(pass = PointerEventPass.Final)
        }
    }
}
