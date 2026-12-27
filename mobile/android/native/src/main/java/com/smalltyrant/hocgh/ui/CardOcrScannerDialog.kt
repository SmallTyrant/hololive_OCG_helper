package com.smalltyrant.hocgh.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import android.os.SystemClock
import android.util.Size
import android.view.MotionEvent
import android.view.ViewConfiguration
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.smalltyrant.hocgh.data.CardOcrMatcher
import com.smalltyrant.hocgh.data.AppConfig
import com.smalltyrant.hocgh.data.OcrMatchResult
import com.smalltyrant.hocgh.data.OcrObservedLine
import com.smalltyrant.hocgh.data.OcrScoredCandidate
import com.smalltyrant.hocgh.data.OcrZonedText
import com.smalltyrant.hocgh.model.PrintRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

private data class BufferedOcrFrame(
    val elapsedMs: Long,
    val zoned: OcrZonedText,
)

private fun extractZonedTextFromMlKit(
    visionText: Text?,
    imageHeightPx: Int,
    isRectified: Boolean,
): OcrZonedText {
    if (visionText == null) {
        return OcrZonedText("", "", "", "", "", hasZoneLayout = true)
    }
    val safeH = imageHeightPx.coerceAtLeast(1).toDouble()
    val lines = ArrayList<OcrObservedLine>()
    for (block in visionText.textBlocks) {
        for (line in block.lines) {
            val txt = line.text.trim()
            if (txt.isEmpty()) continue
            val box = line.boundingBox
            if (box != null) {
                lines += OcrObservedLine(
                    text = txt,
                    minY = (box.top.toDouble() / safeH).coerceIn(0.0, 1.0),
                    maxY = (box.bottom.toDouble() / safeH).coerceIn(0.0, 1.0),
                )
            } else {
                lines += OcrObservedLine(text = txt, minY = 0.5, maxY = 0.55)
            }
        }
    }
    if (lines.isEmpty()) {
        val fallback = visionText.text.orEmpty()
        return if (fallback.isBlank()) {
            OcrZonedText("", "", "", "", "", hasZoneLayout = true)
        } else {
            OcrZonedText.fromRawText(fallback)
        }
    }
    return CardOcrMatcher.partitionObservations(lines, isRectified = isRectified)
}

private data class PreparedOcrBitmap(
    val bitmap: Bitmap,
    val rectified: Boolean,
)

private suspend fun <T> com.google.android.gms.tasks.Task<T>.awaitNullable(): T? =
    suspendCancellableCoroutine { cont ->
        addOnSuccessListener { value ->
            if (cont.isActive) cont.resume(value)
        }
        addOnFailureListener {
            if (cont.isActive) cont.resume(null)
        }
        addOnCanceledListener {
            if (cont.isActive) cont.resume(null)
        }
    }

/**
 * 중앙 가이드 ROI 크롭 + 0°/180° 회전 + 경량 사각형 검출 기반 원근 보정(사다리꼴 펴기).
 */
private object CardFramePreprocessor {
    fun prepareCameraFrame(
        rawSensorBitmap: Bitmap,
        sensorRotationDegrees: Int,
        upsideDown: Boolean,
    ): PreparedOcrBitmap {
        val w = rawSensorBitmap.width
        val h = rawSensorBitmap.height
        val rotated = (sensorRotationDegrees % 180) != 0

        // 세로 가이드 프레임(가로 84%, 세로 76%)을 센서 좌표계에 매핑하여 주변 카드 간섭 제거
        val xFracStart = if (rotated) 0.12f else 0.08f
        val xFracSpan = if (rotated) 0.76f else 0.84f
        val yFracStart = if (rotated) 0.08f else 0.12f
        val yFracSpan = if (rotated) 0.84f else 0.76f

        val sx = (w * xFracStart).roundToInt().coerceIn(0, (w - 2).coerceAtLeast(0))
        val sy = (h * yFracStart).roundToInt().coerceIn(0, (h - 2).coerceAtLeast(0))
        val sw = (w * xFracSpan).roundToInt().coerceIn(2, w - sx)
        val sh = (h * yFracSpan).roundToInt().coerceIn(2, h - sy)

        val effectiveRot = ((sensorRotationDegrees + if (upsideDown) 180 else 0) % 360 + 360) % 360
        val rotMatrix = Matrix().apply {
            if (effectiveRot != 0) postRotate(effectiveRot.toFloat())
        }
        val roiBmp = Bitmap.createBitmap(rawSensorBitmap, sx, sy, sw, sh, rotMatrix, true)
        val rectified = tryRectifyCard(roiBmp)
        return if (rectified != null) {
            if (rectified !== roiBmp) roiBmp.recycle()
            PreparedOcrBitmap(bitmap = rectified, rectified = true)
        } else {
            PreparedOcrBitmap(bitmap = roiBmp, rectified = false)
        }
    }

    fun rotate180(source: Bitmap): Bitmap {
        val m = Matrix().apply { postRotate(180f) }
        return Bitmap.createBitmap(source, 0, 0, source.width, source.height, m, true)
    }

    fun tryRectifyCard(source: Bitmap): Bitmap? {
        val srcW = source.width
        val srcH = source.height
        if (srcW < 180 || srcH < 220) return null

        val smallW = 160
        val smallH = ((srcH.toFloat() / srcW.toFloat()) * smallW).roundToInt().coerceIn(110, 260)
        val small = Bitmap.createScaledBitmap(source, smallW, smallH, true)
        val pixels = IntArray(smallW * smallH)
        small.getPixels(pixels, 0, smallW, 0, 0, smallW, smallH)
        if (small !== source) small.recycle()

        val luma = IntArray(smallW * smallH) { idx ->
            val p = pixels[idx]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            (r * 77 + g * 150 + b * 29) shr 8
        }

        val edgeThreshold = 26
        val leftPts = ArrayList<Pair<Float, Float>>(9)
        val rightPts = ArrayList<Pair<Float, Float>>(9)
        val topPts = ArrayList<Pair<Float, Float>>(9)
        val bottomPts = ArrayList<Pair<Float, Float>>(9)

        // 좌/우 카드 테두리 스캔 (세로 중앙 22%~78%)
        for (k in 0..8) {
            val y = (smallH * (0.22f + 0.07f * k)).roundToInt().coerceIn(2, smallH - 3)
            val rowOff = y * smallW
            val maxX = (smallW * 0.42f).roundToInt()
            for (x in 3..maxX) {
                if (abs(luma[rowOff + x + 1] - luma[rowOff + x - 1]) >= edgeThreshold) {
                    leftPts += Pair(x.toFloat(), y.toFloat())
                    break
                }
            }
            val minRightX = (smallW * 0.58f).roundToInt()
            for (x in (smallW - 4) downTo minRightX) {
                if (abs(luma[rowOff + x + 1] - luma[rowOff + x - 1]) >= edgeThreshold) {
                    rightPts += Pair(x.toFloat(), y.toFloat())
                    break
                }
            }
        }

        // 상/하 카드 테두리 스캔 (가로 중앙 22%~78%)
        for (k in 0..8) {
            val x = (smallW * (0.22f + 0.07f * k)).roundToInt().coerceIn(2, smallW - 3)
            val maxY = (smallH * 0.42f).roundToInt()
            for (y in 3..maxY) {
                if (abs(luma[(y + 1) * smallW + x] - luma[(y - 1) * smallW + x]) >= edgeThreshold) {
                    topPts += Pair(x.toFloat(), y.toFloat())
                    break
                }
            }
            val minBottomY = (smallH * 0.58f).roundToInt()
            for (y in (smallH - 4) downTo minBottomY) {
                if (abs(luma[(y + 1) * smallW + x] - luma[(y - 1) * smallW + x]) >= edgeThreshold) {
                    bottomPts += Pair(x.toFloat(), y.toFloat())
                    break
                }
            }
        }

        if (leftPts.size < 5 || rightPts.size < 5 || topPts.size < 5 || bottomPts.size < 5) {
            return null
        }

        // 좌/우 직선: x = a*y + b, 상/하 직선: y = c*x + d (이상치 제거 적합)
        val leftLine = fitRobustLine(leftPts.map { Pair(it.second, it.first) }) ?: return null
        val rightLine = fitRobustLine(rightPts.map { Pair(it.second, it.first) }) ?: return null
        val topLine = fitRobustLine(topPts) ?: return null
        val bottomLine = fitRobustLine(bottomPts) ?: return null

        val tl = intersectVerticalHorizontal(leftLine, topLine) ?: return null
        val tr = intersectVerticalHorizontal(rightLine, topLine) ?: return null
        val br = intersectVerticalHorizontal(rightLine, bottomLine) ?: return null
        val bl = intersectVerticalHorizontal(leftLine, bottomLine) ?: return null

        val marginX = smallW * 0.08f
        val marginY = smallH * 0.08f
        for (pt in listOf(tl, tr, br, bl)) {
            if (pt.first < -marginX || pt.first > smallW + marginX || pt.second < -marginY || pt.second > smallH + marginY) {
                return null
            }
        }

        val topW = hypot((tr.first - tl.first).toDouble(), (tr.second - tl.second).toDouble()).toFloat()
        val botW = hypot((br.first - bl.first).toDouble(), (br.second - bl.second).toDouble()).toFloat()
        val leftH = hypot((bl.first - tl.first).toDouble(), (bl.second - tl.second).toDouble()).toFloat()
        val rightH = hypot((br.first - tr.first).toDouble(), (br.second - tr.second).toDouble()).toFloat()
        if (topW < smallW * 0.30f || botW < smallW * 0.30f || leftH < smallH * 0.30f || rightH < smallH * 0.30f) {
            return null
        }

        val avgW = (topW + botW) * 0.5f
        val avgH = (leftH + rightH) * 0.5f
        val aspect = avgW / avgH
        if (aspect < 0.45f || aspect > 0.95f) return null

        // 이미 반듯하게 정면으로 꽉 찬 카드라면 불필요한 리샘플링을 피함
        val hasPerspectiveOrTilt =
            abs(topW - botW) > smallW * 0.04f ||
                abs(leftH - rightH) > smallH * 0.04f ||
                abs(tl.second - tr.second) > smallH * 0.03f ||
                abs(tl.first - bl.first) > smallW * 0.03f ||
                (avgW * avgH) < (smallW * smallH * 0.78f)
        if (!hasPerspectiveOrTilt) return null

        val scaleX = srcW.toFloat() / smallW.toFloat()
        val scaleY = srcH.toFloat() / smallH.toFloat()
        val srcPts = floatArrayOf(
            tl.first * scaleX, tl.second * scaleY,
            tr.first * scaleX, tr.second * scaleY,
            br.first * scaleX, br.second * scaleY,
            bl.first * scaleX, bl.second * scaleY,
        )
        val outW = 630
        val outH = 880
        val dstPts = floatArrayOf(
            0f, 0f,
            outW.toFloat(), 0f,
            outW.toFloat(), outH.toFloat(),
            0f, outH.toFloat(),
        )

        val polyMatrix = Matrix()
        if (!polyMatrix.setPolyToPoly(srcPts, 0, dstPts, 0, 4)) return null

        val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val contrast = 1.12f
        val translate = (-0.5f * contrast + 0.5f) * 255f
        val cm = ColorMatrix(
            floatArrayOf(
                contrast, 0f, 0f, 0f, translate,
                0f, contrast, 0f, 0f, translate,
                0f, 0f, contrast, 0f, translate,
                0f, 0f, 0f, 1f, 0f,
            ),
        )
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(cm)
        }
        canvas.drawBitmap(source, polyMatrix, paint)
        return out
    }

    // y = slope * x + intercept (1차 적합 후 잔차 상위 이상치 25% 제거 재적합)
    private fun fitRobustLine(points: List<Pair<Float, Float>>): Pair<Float, Float>? {
        val first = fitLeastSquares(points) ?: return null
        val residuals = points.map { pt ->
            val pred = first.first * pt.first + first.second
            Pair(pt, abs(pt.second - pred))
        }.sortedBy { it.second }
        val keepCount = (residuals.size * 3 / 4).coerceAtLeast(4)
        val inliers = residuals.take(keepCount)
        if (inliers.last().second > 12f) return null
        return fitLeastSquares(inliers.map { it.first })
    }

    private fun fitLeastSquares(points: List<Pair<Float, Float>>): Pair<Float, Float>? {
        if (points.size < 2) return null
        var sumX = 0.0
        var sumY = 0.0
        var sumXX = 0.0
        var sumXY = 0.0
        for ((x, y) in points) {
            sumX += x
            sumY += y
            sumXX += x * x
            sumXY += x * y
        }
        val n = points.size.toDouble()
        val denom = n * sumXX - sumX * sumX
        if (abs(denom) < 1e-6) return null
        val slope = (n * sumXY - sumX * sumY) / denom
        val intercept = (sumY - slope * sumX) / n
        if (abs(slope) > 0.65) return null
        return Pair(slope.toFloat(), intercept.toFloat())
    }

    // vertical: x = a*y + b, horizontal: y = c*x + d
    private fun intersectVerticalHorizontal(
        vertical: Pair<Float, Float>,
        horizontal: Pair<Float, Float>,
    ): Pair<Float, Float>? {
        val (a, b) = vertical
        val (c, d) = horizontal
        val denom = 1f - a * c
        if (abs(denom) < 1e-4f) return null
        val y = (c * b + d) / denom
        val x = a * y + b
        return Pair(x, y)
    }
}

@SuppressLint("ClickableViewAccessibility")
@OptIn(ExperimentalGetImage::class)
@Composable
fun CardOcrScannerDialog(
    onMatchOcrZoned: suspend (zoned: OcrZonedText, isPhotoPick: Boolean) -> OcrMatchResult,
    onCardRecognized: (PrintRow) -> Unit,
    onSearchQueryRecognized: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED,
        )
    }
    var torchEnabled by remember { mutableStateOf(false) }
    var opponentMode by remember { mutableStateOf(false) }
    val opponentModeRef = remember { AtomicBoolean(false) }
    val autoFlipToggle = remember { AtomicBoolean(false) }
    var boundCamera by remember { mutableStateOf<Camera?>(null) }
    var previewViewRef by remember { mutableStateOf<PreviewView?>(null) }

    var focusRingPoint by remember { mutableStateOf<Offset?>(null) }
    var focusTriggerToken by remember { mutableIntStateOf(0) }

    var statusText by remember {
        mutableStateOf("내 카드·상대 카드(180°) 자동 인식 · 각도 보정 지원")
    }
    var liveCandidates by remember { mutableStateOf<List<OcrScoredCandidate>>(emptyList()) }
    val uprightFrames = remember { ArrayList<BufferedOcrFrame>(4) }
    val invertedFrames = remember { ArrayList<BufferedOcrFrame>(4) }
    var streakPrintId by remember { mutableLongStateOf(-1L) }
    var streakCount by remember { mutableIntStateOf(0) }
    var sharedNameStreakKey by remember { mutableStateOf("") }
    var sharedNameStreakCount by remember { mutableIntStateOf(0) }

    var busyProcessing by remember { mutableStateOf(false) }
    var lastAnalyzeTimeMs by remember { mutableLongStateOf(0L) }
    val matchedOnce = remember { AtomicBoolean(false) }

    fun resetRecognitionBuffers() {
        uprightFrames.clear()
        invertedFrames.clear()
        streakPrintId = -1L
        streakCount = 0
        sharedNameStreakKey = ""
        sharedNameStreakCount = 0
    }

    fun appendAndMergeFrames(zoned: OcrZonedText, upsideDown: Boolean): Pair<OcrZonedText, Int> {
        val now = SystemClock.elapsedRealtime()
        val windowMs = 1400L
        val buffer = if (upsideDown) invertedFrames else uprightFrames
        buffer.removeAll { now - it.elapsedMs > windowMs }
        buffer.add(BufferedOcrFrame(elapsedMs = now, zoned = zoned))
        while (buffer.size > 4) {
            buffer.removeAt(0)
        }
        return Pair(CardOcrMatcher.mergeZonedFrames(buffer.map { it.zoned }), buffer.size)
    }

    fun pickStrongerMatch(a: OcrMatchResult, b: OcrMatchResult): OcrMatchResult {
        if (a.autoMatched != null) return a
        if (b.autoMatched != null) return b
        val aTop = a.candidates.firstOrNull()
        val bTop = b.candidates.firstOrNull()
        if ((bTop?.isAutoLockable == true) && (aTop?.isAutoLockable != true)) return b
        if ((aTop?.isAutoLockable == true) && (bTop?.isAutoLockable != true)) return a
        val aScore = aTop?.score ?: -1
        val bScore = bTop?.score ?: -1
        return if (bScore > aScore) b else a
    }

    val recognizer = remember {
        TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
    }
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { recognizer.close() }
            runCatching { analysisExecutor.shutdown() }
        }
    }

    LaunchedEffect(focusTriggerToken) {
        if (focusTriggerToken > 0) {
            delay(AppConfig.Network.OCR_FOCUS_RING_MS)
            focusRingPoint = null
        }
    }

    fun triggerFocusAt(x: Float, y: Float, showRingInView: Boolean = true) {
        val cam = boundCamera ?: return
        val pv = previewViewRef ?: return
        if (pv.width <= 0 || pv.height <= 0) return
        val clampedX = x.coerceIn(0f, pv.width.toFloat())
        val clampedY = y.coerceIn(0f, pv.height.toFloat())
        val point = pv.meteringPointFactory.createPoint(clampedX, clampedY)
        val action = FocusMeteringAction.Builder(
            point,
            FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE,
        )
            .setAutoCancelDuration(3, TimeUnit.SECONDS)
            .build()
        cam.cameraControl.startFocusAndMetering(action)
        if (showRingInView) {
            focusRingPoint = Offset(clampedX, clampedY)
            focusTriggerToken += 1
        }
    }

    fun triggerCenterFocus() {
        val pv = previewViewRef ?: return
        if (pv.width <= 0 || pv.height <= 0) return
        triggerFocusAt(pv.width / 2f, pv.height / 2f, showRingInView = true)
        resetRecognitionBuffers()
        statusText = "초점을 맞췄습니다 · 카드를 프레임에 맞춰주세요"
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasCameraPermission = granted
        if (!granted) {
            statusText = "카메라 권한이 거부되었습니다. 좌측 '사진 불러오기'로 인식할 수 있습니다."
        }
    }

    LaunchedEffect(Unit) {
        if (!hasCameraPermission) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    fun sharedJapaneseNameOrNull(candidates: List<OcrScoredCandidate>): String? {
        if (candidates.isEmpty()) return null
        val firstName = candidates[0].row.nameJa.trim()
        val firstNorm = CardOcrMatcher.normalizeOcrKey(firstName)
        if (firstNorm.length < 3) return null
        val allSame = candidates.all { CardOcrMatcher.normalizeOcrKey(it.row.nameJa) == firstNorm }
        return if (allSame) firstName else null
    }

    fun recognizeGalleryUri(uri: Uri) {
        if (busyProcessing || matchedOnce.get()) return
        busyProcessing = true
        statusText = "선택한 사진에서 카드 인식 중..."
        scope.launch {
            try {
                // 1) 정방향 원본 4영역 인식
                val input0 = withContext(Dispatchers.IO) { InputImage.fromFilePath(context, uri) }
                val vt0 = recognizer.process(input0).awaitNullable()
                val effH0 = if (input0.rotationDegrees % 180 != 0) input0.width else input0.height
                val zoned0 = extractZonedTextFromMlKit(vt0, imageHeightPx = effH0, isRectified = false)
                var bestResult = withContext(Dispatchers.IO) { onMatchOcrZoned(zoned0, true) }

                // 2) 미확정 시 기울어진 카드 원근 보정(0°) 및 상대 카드(180°) 4영역 재시도
                if (bestResult.autoMatched == null) {
                    val decoded = withContext(Dispatchers.IO) {
                        context.contentResolver.openInputStream(uri)?.use { stream ->
                            BitmapFactory.decodeStream(stream)
                        }
                    }
                    if (decoded != null) {
                        try {
                            val rect0 = withContext(Dispatchers.Default) {
                                CardFramePreprocessor.tryRectifyCard(decoded)
                            }
                            if (rect0 != null) {
                                try {
                                    val vt = recognizer.process(InputImage.fromBitmap(rect0, 0)).awaitNullable()
                                    val z = extractZonedTextFromMlKit(vt, imageHeightPx = rect0.height, isRectified = true)
                                    if (!z.isBlank) {
                                        val res = withContext(Dispatchers.IO) { onMatchOcrZoned(z, true) }
                                        bestResult = pickStrongerMatch(bestResult, res)
                                    }
                                } finally {
                                    if (rect0 !== decoded) rect0.recycle()
                                }
                            }

                            if (bestResult.autoMatched == null) {
                                val rot180 = withContext(Dispatchers.Default) {
                                    CardFramePreprocessor.rotate180(decoded)
                                }
                                try {
                                    val vt180 = recognizer.process(InputImage.fromBitmap(rot180, 0)).awaitNullable()
                                    val z180 = extractZonedTextFromMlKit(vt180, imageHeightPx = rot180.height, isRectified = false)
                                    if (!z180.isBlank) {
                                        val res180 = withContext(Dispatchers.IO) { onMatchOcrZoned(z180, true) }
                                        bestResult = pickStrongerMatch(bestResult, res180)
                                    }
                                    if (bestResult.autoMatched == null) {
                                        val rect180 = withContext(Dispatchers.Default) {
                                            CardFramePreprocessor.tryRectifyCard(rot180)
                                        }
                                        if (rect180 != null) {
                                            try {
                                                val vtr180 = recognizer.process(InputImage.fromBitmap(rect180, 0)).awaitNullable()
                                                val zr180 = extractZonedTextFromMlKit(vtr180, imageHeightPx = rect180.height, isRectified = true)
                                                if (!zr180.isBlank) {
                                                    val resR180 = withContext(Dispatchers.IO) { onMatchOcrZoned(zr180, true) }
                                                    bestResult = pickStrongerMatch(bestResult, resR180)
                                                }
                                            } finally {
                                                if (rect180 !== rot180) rect180.recycle()
                                            }
                                        }
                                    }
                                } finally {
                                    if (rot180 !== decoded) rot180.recycle()
                                }
                            }
                        } finally {
                            decoded.recycle()
                        }
                    }
                }

                busyProcessing = false
                val direct = bestResult.autoMatched
                if (direct != null && matchedOnce.compareAndSet(false, true)) {
                    onCardRecognized(direct)
                    return@launch
                }
                if (bestResult.candidates.isNotEmpty()) {
                    val top = bestResult.candidates[0]
                    val sharedName = sharedJapaneseNameOrNull(bestResult.candidates)
                    if (sharedName != null && bestResult.candidates.size > 1 && matchedOnce.compareAndSet(false, true)) {
                        onSearchQueryRecognized(sharedName)
                    } else if (top.isAutoLockable && matchedOnce.compareAndSet(false, true)) {
                        onCardRecognized(top.row)
                    } else {
                        liveCandidates = bestResult.candidates
                        statusText = "정확히 일치하지 않아 후보만 표시했습니다. 아래 후보를 선택하거나 선명한 사진을 선택해 주세요."
                    }
                } else {
                    statusText = "카드를 인식하지 못했습니다. 일본어 카드명이나 카드번호가 선명한 사진을 선택해 주세요."
                }
            } catch (_: Throwable) {
                busyProcessing = false
                statusText = "사진 OCR 분석에 실패했습니다."
            }
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            recognizeGalleryUri(uri)
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnClickOutside = false,
        ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black),
        ) {
            if (hasCameraPermission) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        val touchSlop = ViewConfiguration.get(ctx).scaledTouchSlop
                        var downX = 0f
                        var downY = 0f

                        val previewView = PreviewView(ctx).apply {
                            scaleType = PreviewView.ScaleType.FILL_CENTER
                        }
                        previewViewRef = previewView

                        previewView.setOnTouchListener { view, event ->
                            when (event.actionMasked) {
                                MotionEvent.ACTION_DOWN -> {
                                    downX = event.x
                                    downY = event.y
                                }
                                MotionEvent.ACTION_UP -> {
                                    val moved = hypot((event.x - downX).toDouble(), (event.y - downY).toDouble())
                                    if (moved <= touchSlop) {
                                        triggerFocusAt(event.x, event.y, showRingInView = true)
                                        resetRecognitionBuffers()
                                        view.performClick()
                                    }
                                }
                            }
                            true
                        }

                        val cameraProviderFuture = ProcessCameraProvider.getInstance(ctx)
                        cameraProviderFuture.addListener(
                            {
                                runCatching {
                                    val cameraProvider = cameraProviderFuture.get()
                                    val preview = Preview.Builder().build().also {
                                        it.surfaceProvider = previewView.surfaceProvider
                                    }
                                    val resolutionSelector = ResolutionSelector.Builder()
                                        .setResolutionStrategy(
                                            ResolutionStrategy(
                                                Size(1920, 1080),
                                                ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                                            ),
                                        )
                                        .build()
                                    val analyzer = ImageAnalysis.Builder()
                                        .setResolutionSelector(resolutionSelector)
                                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                                        .build()
                                        .also { analysis ->
                                            analysis.setAnalyzer(analysisExecutor) { imageProxy ->
                                                val now = SystemClock.elapsedRealtime()
                                                if (matchedOnce.get() || busyProcessing || now - lastAnalyzeTimeMs < 220L) {
                                                    imageProxy.close()
                                                    return@setAnalyzer
                                                }
                                                lastAnalyzeTimeMs = now
                                                val upsideDown = if (opponentModeRef.get()) {
                                                    true
                                                } else {
                                                    autoFlipToggle.getAndSet(!autoFlipToggle.get())
                                                }
                                                val sensorRot = imageProxy.imageInfo.rotationDegrees
                                                val prepared = runCatching {
                                                    val rawBmp = imageProxy.toBitmap()
                                                    try {
                                                        CardFramePreprocessor.prepareCameraFrame(
                                                            rawSensorBitmap = rawBmp,
                                                            sensorRotationDegrees = sensorRot,
                                                            upsideDown = upsideDown,
                                                        )
                                                    } finally {
                                                        rawBmp.recycle()
                                                    }
                                                }.getOrNull()
                                                imageProxy.close()
                                                if (prepared == null) {
                                                    return@setAnalyzer
                                                }
                                                val preparedHeight = prepared.bitmap.height
                                                val inputImage = InputImage.fromBitmap(prepared.bitmap, 0)
                                                recognizer.process(inputImage)
                                                    .addOnSuccessListener { visionText ->
                                                        val zoned = extractZonedTextFromMlKit(
                                                            visionText = visionText,
                                                            imageHeightPx = preparedHeight,
                                                            isRectified = prepared.rectified,
                                                        )
                                                        if (!zoned.isBlank && !matchedOnce.get()) {
                                                            scope.launch {
                                                                val singleResult = withContext(Dispatchers.IO) {
                                                                    onMatchOcrZoned(zoned, false)
                                                                }
                                                                if (matchedOnce.get()) return@launch

                                                                var matchResult = singleResult
                                                                if (matchResult.autoMatched == null) {
                                                                    val (mergedZoned, frameCount) = appendAndMergeFrames(zoned, upsideDown)
                                                                    if (frameCount >= 2) {
                                                                        val mergedResult = withContext(Dispatchers.IO) {
                                                                            onMatchOcrZoned(mergedZoned, false)
                                                                        }
                                                                        if (matchedOnce.get()) return@launch
                                                                        matchResult = pickStrongerMatch(singleResult, mergedResult)
                                                                    }
                                                                }

                                                                val auto = matchResult.autoMatched
                                                                if (auto != null) {
                                                                    if (matchedOnce.compareAndSet(false, true)) {
                                                                        onCardRecognized(auto)
                                                                    }
                                                                    return@launch
                                                                }

                                                                if (matchResult.candidates.isNotEmpty()) {
                                                                    liveCandidates = matchResult.candidates
                                                                    val top = matchResult.candidates[0]
                                                                    val second = matchResult.candidates.getOrNull(1)?.score ?: 0
                                                                    val margin = top.score - second
                                                                    if (top.isAutoLockable && top.score >= 76 && margin >= 20) {
                                                                        sharedNameStreakKey = ""
                                                                        sharedNameStreakCount = 0
                                                                        if (streakPrintId == top.row.printId) {
                                                                            streakCount += 1
                                                                        } else {
                                                                            streakPrintId = top.row.printId
                                                                            streakCount = 1
                                                                        }
                                                                        if (streakCount >= 2 && matchedOnce.compareAndSet(false, true)) {
                                                                            onCardRecognized(top.row)
                                                                            return@launch
                                                                        }
                                                                    } else {
                                                                        streakPrintId = -1L
                                                                        streakCount = 0
                                                                        val sharedName = sharedJapaneseNameOrNull(matchResult.candidates)
                                                                        if (sharedName != null && top.score >= 56) {
                                                                            val normKey = CardOcrMatcher.normalizeOcrKey(sharedName)
                                                                            if (sharedNameStreakKey == normKey) {
                                                                                sharedNameStreakCount += 1
                                                                            } else {
                                                                                sharedNameStreakKey = normKey
                                                                                sharedNameStreakCount = 1
                                                                            }
                                                                            if (sharedNameStreakCount >= 2 && matchedOnce.compareAndSet(false, true)) {
                                                                                onSearchQueryRecognized(sharedName)
                                                                                return@launch
                                                                            }
                                                                        } else {
                                                                            sharedNameStreakKey = ""
                                                                            sharedNameStreakCount = 0
                                                                        }
                                                                    }
                                                                    val topLabel = top.row.nameKo.ifBlank { top.row.nameJa }
                                                                    val modeTag = if (upsideDown) " [180°]" else if (prepared.rectified) " [보정]" else ""
                                                                    statusText = if (top.isAutoLockable) {
                                                                        "인식 중$modeTag: ${top.row.cardNumber} $topLabel"
                                                                    } else {
                                                                        "후보 확인$modeTag: ${top.row.cardNumber} $topLabel"
                                                                    }
                                                                }
                                                            }
                                                        }
                                                    }
                                                    .addOnCompleteListener {
                                                        if (!prepared.bitmap.isRecycled) {
                                                            prepared.bitmap.recycle()
                                                        }
                                                    }
                                            }
                                        }
                                    cameraProvider.unbindAll()
                                    val cam = cameraProvider.bindToLifecycle(
                                        lifecycleOwner,
                                        CameraSelector.DEFAULT_BACK_CAMERA,
                                        preview,
                                        analyzer,
                                    )
                                    boundCamera = cam
                                    // 슬리브/호일 카드의 조명 반사(과노출)를 줄이기 위해 노출 보정을 한 단계 낮춤
                                    val expState = cam.cameraInfo.exposureState
                                    if (expState.isExposureCompensationSupported) {
                                        val idx = (-1).coerceIn(
                                            expState.exposureCompensationRange.lower,
                                            expState.exposureCompensationRange.upper,
                                        )
                                        cam.cameraControl.setExposureCompensationIndex(idx)
                                    }
                                }.onFailure {
                                    statusText = "카메라를 시작하지 못했습니다. 좌측 '사진 불러오기'를 이용해 주세요."
                                }
                            },
                            ContextCompat.getMainExecutor(ctx),
                        )
                        previewView
                    },
                )

                // 탭 초점 인디케이터 링
                focusRingPoint?.let { pt ->
                    val ringHalfPx = with(density) { 28.dp.roundToPx() }
                    Box(
                        modifier = Modifier
                            .offset {
                                IntOffset(
                                    x = pt.x.roundToInt() - ringHalfPx,
                                    y = pt.y.roundToInt() - ringHalfPx,
                                )
                            }
                            .size(56.dp)
                            .border(2.dp, Color(0xFF7DD3FC), RoundedCornerShape(14.dp)),
                    )
                }
            }

            // 전체 오버레이: 상단 바 -> 가변 높이 카드 프레임 -> 후보/상태 -> 하단 2버튼(좌: 사진 불러오기 / 우: 초점) + 넉넉한 하단 마진
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // 1. 상단 리퀴드 글라스 컨트롤 바
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp, bottom = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = Color.Black.copy(alpha = 0.50f),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.28f)),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.DocumentScanner,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = "카드 OCR 스캔",
                                color = Color.White,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (hasCameraPermission) {
                            Surface(
                                onClick = {
                                    val next = !opponentMode
                                    opponentMode = next
                                    opponentModeRef.set(next)
                                    autoFlipToggle.set(false)
                                    resetRecognitionBuffers()
                                    statusText = if (next) {
                                        "상대 카드(180°) 고정 모드 · 카드를 프레임에 맞춰주세요"
                                    } else {
                                        "자동(0°/180°) 모드 · 내 카드와 상대 카드 모두 인식합니다"
                                    }
                                },
                                shape = RoundedCornerShape(20.dp),
                                color = Color.Black.copy(alpha = 0.56f),
                                border = BorderStroke(
                                    1.dp,
                                    if (opponentMode) Color(0xFF7DD3FC).copy(alpha = 0.85f) else Color.White.copy(alpha = 0.28f),
                                ),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.SwapVert,
                                        contentDescription = if (opponentMode) "상대 카드 180도 모드 해제" else "상대 카드 180도 모드 켜기",
                                        tint = if (opponentMode) Color(0xFF7DD3FC) else Color.White,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Text(
                                        text = if (opponentMode) "180°" else "자동",
                                        color = if (opponentMode) Color(0xFF7DD3FC) else Color.White,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }

                            IconButton(
                                onClick = {
                                    val next = !torchEnabled
                                    torchEnabled = next
                                    boundCamera?.cameraControl?.enableTorch(next)
                                },
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(Color.Black.copy(alpha = 0.50f))
                                    .border(1.dp, Color.White.copy(alpha = 0.28f), CircleShape),
                            ) {
                                Icon(
                                    imageVector = if (torchEnabled) Icons.Default.FlashOn else Icons.Default.FlashOff,
                                    contentDescription = "플래시 전환",
                                    tint = if (torchEnabled) Color(0xFFFFE082) else Color.White,
                                )
                            }
                        }
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.50f))
                                .border(1.dp, Color.White.copy(alpha = 0.28f), CircleShape),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "닫기",
                                tint = Color.White,
                            )
                        }
                    }
                }

                // 2. 가변 높이 카드 가이드 프레임 영역
                BoxWithConstraints(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    if (hasCameraPermission) {
                        val maxCardWidth = maxWidth * 0.78f
                        val maxCardHeight = maxHeight * 0.94f
                        val fittedWidth = minOf(maxCardWidth, maxCardHeight * (63f / 88f))
                        val fittedHeight = fittedWidth * (88f / 63f)

                        Box(
                            modifier = Modifier
                                .size(width = fittedWidth, height = fittedHeight)
                                .clip(RoundedCornerShape(22.dp))
                                .border(
                                    width = 2.dp,
                                    brush = Brush.linearGradient(
                                        colors = listOf(
                                            Color.White.copy(alpha = 0.90f),
                                            Color(0xFF7DD3FC).copy(alpha = 0.78f),
                                            Color.White.copy(alpha = 0.55f),
                                        ),
                                    ),
                                    shape = RoundedCornerShape(22.dp),
                                ),
                        ) {
                            // 4영역(이름 / 이미지[제외] / 스킬명·텍스트 / 하단) 가이드 오버레이
                            Column(modifier = Modifier.fillMaxSize()) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .weight(0.25f)
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                    contentAlignment = Alignment.TopEnd,
                                ) {
                                    Text(
                                        text = "이름 영역",
                                        color = Color(0xFF7DD3FC).copy(alpha = 0.85f),
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(Color.Black.copy(alpha = 0.35f))
                                            .padding(horizontal = 6.dp, vertical = 2.dp),
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(1.dp)
                                        .background(Color.White.copy(alpha = 0.22f)),
                                )
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .weight(0.20f)
                                        .background(Color.Black.copy(alpha = 0.08f))
                                        .padding(horizontal = 10.dp, vertical = 4.dp),
                                    contentAlignment = Alignment.TopEnd,
                                ) {
                                    Text(
                                        text = "이미지 (제외)",
                                        color = Color.White.copy(alpha = 0.55f),
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(Color.Black.copy(alpha = 0.28f))
                                            .padding(horizontal = 6.dp, vertical = 2.dp),
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(1.dp)
                                        .background(Color.White.copy(alpha = 0.22f)),
                                )
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .weight(0.55f)
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                    contentAlignment = Alignment.TopEnd,
                                ) {
                                    Text(
                                        text = "스킬명 · 텍스트",
                                        color = Color(0xFF7DD3FC).copy(alpha = 0.85f),
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(Color.Black.copy(alpha = 0.35f))
                                            .padding(horizontal = 6.dp, vertical = 2.dp),
                                    )
                                }
                            }
                            Text(
                                text = "영역에 맞춰 비추세요 · 180° 상대 카드/각도 보정 지원",
                                color = Color.White.copy(alpha = 0.92f),
                                style = MaterialTheme.typography.labelSmall,
                                textAlign = TextAlign.Center,
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .padding(10.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color.Black.copy(alpha = 0.55f))
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                    } else {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Icon(
                                imageVector = Icons.Default.DocumentScanner,
                                contentDescription = null,
                                tint = Color.White.copy(alpha = 0.85f),
                                modifier = Modifier.size(52.dp),
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                text = "카메라 권한이 필요합니다",
                                color = Color.White,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "카메라 권한 없이도 아래 '사진 불러오기' 버튼으로 앨범의 카드 이미지를 인식할 수 있습니다.",
                                color = Color.White.copy(alpha = 0.78f),
                                style = MaterialTheme.typography.bodySmall,
                                textAlign = TextAlign.Center,
                            )
                            Spacer(modifier = Modifier.height(14.dp))
                            Surface(
                                onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                                shape = RoundedCornerShape(22.dp),
                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.88f),
                                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.35f)),
                            ) {
                                Text(
                                    text = "카메라 권한 요청",
                                    color = Color.White,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                                )
                            }
                        }
                    }
                }

                // 3. 실시간 인식 후보 빠른 선택 칩
                if (liveCandidates.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .padding(top = 8.dp)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        liveCandidates.forEach { cand ->
                            val displayName = cand.row.nameKo.ifBlank { cand.row.nameJa }
                            Surface(
                                onClick = {
                                    if (matchedOnce.compareAndSet(false, true)) {
                                        onCardRecognized(cand.row)
                                    }
                                },
                                shape = RoundedCornerShape(18.dp),
                                color = Color(0xFF0F172A).copy(alpha = 0.82f),
                                border = BorderStroke(1.dp, Color(0xFF7DD3FC).copy(alpha = 0.65f)),
                            ) {
                                Text(
                                    text = "${cand.row.cardNumber} · $displayName",
                                    color = Color.White,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                )
                            }
                        }
                    }
                }

                // 4. 상태 표시 필 (앱 공통 하단 토스트 필 디자인 통일)
                FloatingToastPill(
                    message = statusText,
                    loading = busyProcessing,
                    modifier = Modifier.padding(top = 8.dp),
                )

                // 5. 하단 컨트롤 바: 좌측 '사진 불러오기', 우측 '초점 조절' + 충분한 하단·좌우 마진
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 8.dp, end = 8.dp, top = 12.dp, bottom = 76.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        modifier = Modifier.weight(1f),
                        onClick = {
                            photoPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                            )
                        },
                        shape = RoundedCornerShape(28.dp),
                        color = Color.Black.copy(alpha = 0.62f),
                        border = BorderStroke(
                            1.dp,
                            Brush.linearGradient(
                                colors = listOf(
                                    Color.White.copy(alpha = 0.52f),
                                    Color.White.copy(alpha = 0.18f),
                                ),
                            ),
                        ),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Default.PhotoLibrary,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(19.dp),
                            )
                            Spacer(modifier = Modifier.size(7.dp))
                            Text(
                                text = "사진 불러오기",
                                color = Color.White,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    if (hasCameraPermission) {
                        Surface(
                            modifier = Modifier.weight(1f),
                            onClick = { triggerCenterFocus() },
                            shape = RoundedCornerShape(28.dp),
                            color = Color.Black.copy(alpha = 0.62f),
                            border = BorderStroke(
                                1.dp,
                                Brush.linearGradient(
                                    colors = listOf(
                                        Color(0xFF7DD3FC).copy(alpha = 0.72f),
                                        Color.White.copy(alpha = 0.20f),
                                    ),
                                ),
                            ),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CenterFocusStrong,
                                    contentDescription = "초점 조절",
                                    tint = Color(0xFF7DD3FC),
                                    modifier = Modifier.size(19.dp),
                                )
                                Spacer(modifier = Modifier.size(7.dp))
                                Text(
                                    text = "초점 조절",
                                    color = Color.White,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
