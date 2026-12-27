package com.smalltyrant.hocgh.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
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
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.smalltyrant.hocgh.data.AppConfig
import com.smalltyrant.hocgh.data.CardOcrMatcher
import com.smalltyrant.hocgh.data.OcrMatchResult
import com.smalltyrant.hocgh.data.OcrScoredCandidate
import com.smalltyrant.hocgh.model.PrintRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume
import kotlin.math.hypot
import kotlin.math.roundToInt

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

@SuppressLint("ClickableViewAccessibility")
@OptIn(ExperimentalGetImage::class)
@Composable
fun CardOcrScannerDialog(
    onMatchOcrText: suspend (rawText: String, isPhotoPick: Boolean) -> OcrMatchResult,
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
    var boundCamera by remember { mutableStateOf<Camera?>(null) }
    var previewViewRef by remember { mutableStateOf<PreviewView?>(null) }

    var focusRingPoint by remember { mutableStateOf<Offset?>(null) }
    var focusTriggerToken by remember { mutableIntStateOf(0) }

    var statusText by remember {
        mutableStateOf("일본어 카드명·스킬명 또는 영문 카드번호를 비추면 바로 검색으로 이동합니다")
    }
    var liveCandidates by remember { mutableStateOf<List<OcrScoredCandidate>>(emptyList()) }
    var streakPrintId by remember { mutableLongStateOf(-1L) }
    var streakCount by remember { mutableIntStateOf(0) }
    var sharedNameStreakKey by remember { mutableStateOf("") }
    var sharedNameStreakCount by remember { mutableIntStateOf(0) }

    var busyProcessing by remember { mutableStateOf(false) }
    var lastAnalyzeTimeMs by remember { mutableLongStateOf(0L) }
    val inFlightAnalyzing = remember { AtomicBoolean(false) }
    val frameCounter = remember { AtomicInteger(0) }
    val stickyUpsideDownFrames = remember { AtomicInteger(0) }
    val matchedOnce = remember { AtomicBoolean(false) }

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
                val input0 = withContext(Dispatchers.IO) { InputImage.fromFilePath(context, uri) }
                val raw0 = recognizer.process(input0).awaitNullable()?.text.orEmpty()
                var result = withContext(Dispatchers.IO) { onMatchOcrText(raw0, true) }

                // 정방향 미매칭 시 거꾸로 찍힌 상대 카드(180°) 1회 폴백
                if (result.autoMatched == null && result.candidates.isEmpty()) {
                    val decoded = withContext(Dispatchers.IO) {
                        context.contentResolver.openInputStream(uri)?.use { stream ->
                            BitmapFactory.decodeStream(stream)
                        }
                    }
                    if (decoded != null) {
                        try {
                            val rot180 = withContext(Dispatchers.Default) {
                                Bitmap.createBitmap(
                                    decoded,
                                    0,
                                    0,
                                    decoded.width,
                                    decoded.height,
                                    Matrix().apply { postRotate(180f) },
                                    true,
                                )
                            }
                            try {
                                val raw180 = recognizer.process(InputImage.fromBitmap(rot180, 0)).awaitNullable()?.text.orEmpty()
                                if (raw180.isNotBlank()) {
                                    result = withContext(Dispatchers.IO) { onMatchOcrText(raw180, true) }
                                }
                            } finally {
                                if (rot180 !== decoded) rot180.recycle()
                            }
                        } finally {
                            decoded.recycle()
                        }
                    }
                }

                busyProcessing = false
                val direct = result.autoMatched
                if (direct != null && matchedOnce.compareAndSet(false, true)) {
                    onCardRecognized(direct)
                    return@launch
                }
                if (result.candidates.isNotEmpty()) {
                    val sharedName = sharedJapaneseNameOrNull(result.candidates)
                    if (sharedName != null && result.candidates.size > 1 && matchedOnce.compareAndSet(false, true)) {
                        onSearchQueryRecognized(sharedName)
                    } else if (result.candidates[0].isAutoLockable && matchedOnce.compareAndSet(false, true)) {
                        onCardRecognized(result.candidates[0].row)
                    } else {
                        liveCandidates = result.candidates
                        statusText = "아래 후보에서 카드를 선택하거나 더 선명한 사진을 선택해 주세요."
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
                                                if (matchedOnce.get() ||
                                                    busyProcessing ||
                                                    now - lastAnalyzeTimeMs < 150L ||
                                                    !inFlightAnalyzing.compareAndSet(false, true)
                                                ) {
                                                    imageProxy.close()
                                                    return@setAnalyzer
                                                }
                                                val mediaImage = imageProxy.image
                                                if (mediaImage == null) {
                                                    inFlightAnalyzing.set(false)
                                                    imageProxy.close()
                                                    return@setAnalyzer
                                                }
                                                lastAnalyzeTimeMs = now

                                                // 기본 정방향(0°) 고속 스캔 + 4프레임마다 1회(또는 후보 발견 시 연속) 180° 상대 카드 제로카피 스캔
                                                val sticky = stickyUpsideDownFrames.get()
                                                val upsideDown = if (sticky > 0) {
                                                    stickyUpsideDownFrames.decrementAndGet()
                                                    true
                                                } else {
                                                    (frameCounter.incrementAndGet() % 4) == 0
                                                }
                                                val effectiveRot = (imageProxy.imageInfo.rotationDegrees + if (upsideDown) 180 else 0) % 360
                                                val inputImage = InputImage.fromMediaImage(mediaImage, effectiveRot)

                                                recognizer.process(inputImage)
                                                    .addOnSuccessListener { visionText ->
                                                        val raw = visionText.text.orEmpty()
                                                        if (raw.isNotBlank() && !matchedOnce.get()) {
                                                            scope.launch {
                                                                val matchResult = withContext(Dispatchers.IO) {
                                                                    onMatchOcrText(raw, false)
                                                                }
                                                                if (matchedOnce.get()) return@launch

                                                                val auto = matchResult.autoMatched
                                                                if (auto != null) {
                                                                    if (matchedOnce.compareAndSet(false, true)) {
                                                                        onCardRecognized(auto)
                                                                    }
                                                                    return@launch
                                                                }

                                                                if (matchResult.candidates.isNotEmpty()) {
                                                                    if (upsideDown) {
                                                                        stickyUpsideDownFrames.set(3)
                                                                    }
                                                                    liveCandidates = matchResult.candidates
                                                                    val top = matchResult.candidates[0]
                                                                    val second = matchResult.candidates.getOrNull(1)?.score ?: 0
                                                                    val margin = top.score - second
                                                                    if (top.isAutoLockable && top.score >= 70 && margin >= 16) {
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
                                                                    statusText = "인식 중: ${top.row.cardNumber} $topLabel"
                                                                }
                                                            }
                                                        }
                                                    }
                                                    .addOnCompleteListener {
                                                        inFlightAnalyzing.set(false)
                                                        imageProxy.close()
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

            // 전체 오버레이 (이전 깔끔한 디자인 복원)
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

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (hasCameraPermission) {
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

                // 2. 가변 높이 카드 가이드 프레임 영역 (영역 구분선·라벨 없는 이전 깔끔한 프레임)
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
                            Text(
                                text = "일본어 카드명·스킬명·카드번호 자동 인식 (화면 탭 초점)",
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

                // 5. 하단 컨트롤 바: 좌측 '사진 불러오기', 우측 '초점 조절'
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
