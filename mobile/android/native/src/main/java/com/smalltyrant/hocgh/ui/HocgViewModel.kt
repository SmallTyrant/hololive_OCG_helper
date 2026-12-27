package com.smalltyrant.hocgh.ui

import android.app.Application
import android.content.pm.PackageManager
import android.os.SystemClock
import java.io.File
import java.util.Locale
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.smalltyrant.hocgh.data.AppConfig
import com.smalltyrant.hocgh.data.AppPaths
import com.smalltyrant.hocgh.data.CardOcrMatcher
import com.smalltyrant.hocgh.data.DbRepository
import com.smalltyrant.hocgh.data.OcrMatchResult
import com.smalltyrant.hocgh.data.OcrScoredCandidate
import com.smalltyrant.hocgh.data.OcrZonedText
import com.smalltyrant.hocgh.data.formatIsoDateOrNull
import com.smalltyrant.hocgh.data.ImageRepository
import com.smalltyrant.hocgh.data.ReleaseApkInfo
import com.smalltyrant.hocgh.data.UpdateRepository
import com.smalltyrant.hocgh.model.AppUpdateDialogState
import com.smalltyrant.hocgh.model.DeckCardCandidate
import com.smalltyrant.hocgh.model.HocgUiState
import com.smalltyrant.hocgh.model.ImageState
import com.smalltyrant.hocgh.model.PrintRow
import com.smalltyrant.hocgh.model.SearchMode
import com.smalltyrant.hocgh.model.UpdateDialogState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

private const val DB_MISSING_TOAST = AppConfig.Messages.DB_MISSING_TOAST
private const val DB_UPDATING_TOAST = AppConfig.Messages.DB_UPDATING_TOAST
private const val DB_UPDATED_TOAST = AppConfig.Messages.DB_UPDATED_TOAST
private const val APP_UPDATE_AVAILABLE_TOAST = AppConfig.Messages.APP_UPDATE_AVAILABLE_TOAST

sealed interface AppInstallEvent {
    data class InstallApk(val apkFile: File) : AppInstallEvent
    data object RequestInstallPermission : AppInstallEvent
}
private const val BULK_IMAGE_MAX_CONCURRENCY = AppConfig.Network.BULK_IMAGE_MAX_CONCURRENCY
private const val BULK_IMAGE_RETRY_COUNT = AppConfig.Network.BULK_IMAGE_RETRY_COUNT
private const val DETAIL_PREFETCH_MAX_CONCURRENCY = AppConfig.Network.DETAIL_PREFETCH_MAX_CONCURRENCY
private const val DETAIL_PREFETCH_LIMIT = AppConfig.Network.DETAIL_PREFETCH_LIMIT

class HocgViewModel(application: Application) : AndroidViewModel(application) {

    private data class BulkImageOutcome(
        val downloaded: Int,
        val cached: Int,
        val failed: Int,
        val skipped: Int,
    )

    private val paths = AppPaths(application)
    private val dbRepository = DbRepository(paths)
    private val imageRepository = ImageRepository(paths)
    private val updateRepository = UpdateRepository()

    var state by mutableStateOf(HocgUiState(dbPath = paths.dbFile.absolutePath))
        private set

    var multiWordTags by mutableStateOf<List<String>>(emptyList())
        private set

    private val _toastEvents = MutableSharedFlow<String>(extraBufferCapacity = 32)
    val toastEvents = _toastEvents.asSharedFlow()

    private val _installEvents = MutableSharedFlow<AppInstallEvent>(extraBufferCapacity = 8)
    val installEvents = _installEvents.asSharedFlow()

    private var pendingInstallApkFile: File? = null
    private var searchJob: Job? = null
    private var detailJob: Job? = null
    private var prefetchJob: Job? = null
    private var remotePromptMarker: String? = null
    private var lastPromptedAppVersionMarker: String? = null
    private var bootstrapCompleted = false
    private var appUpdateCheckInFlight = false
    private var dbUpdateCheckInFlight = false
    private var lastAutoUpdateCheckElapsedMs = 0L

    init {
        viewModelScope.launch {
            bootstrap()
        }
    }

    /**
     * 백그라운드에서 포그라운드(ON_RESUME)로 복귀할 때 새 앱(APK) 및 DB 업데이트를 확인합니다.
     */
    fun onAppForegrounded() {
        if (!bootstrapCompleted || state.updateRunning || state.appUpdateDownloading) {
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (now - lastAutoUpdateCheckElapsedMs < AppConfig.Network.FOREGROUND_UPDATE_COOLDOWN_MS) {
            return
        }
        lastAutoUpdateCheckElapsedMs = now
        if (state.appUpdateDialog == null) {
            checkAppUpdate(manual = false)
        }
        if (state.updateDialog == null) {
            checkRemoteUpdateOnce()
        }
    }

    fun onSearchQueryChanged(query: String) {
        state = state.copy(searchQuery = query)
        refreshList()
    }

    fun onSearchModeChanged(mode: SearchMode) {
        if (state.searchMode == mode) return
        state = state.copy(searchMode = mode)
        refreshList()
    }

    fun onSelectPrint(printId: Long) {
        if (state.selectedPrintId == printId && state.detailLoading) {
            return
        }
        showDetail(printId)
    }

    suspend fun resolveOcrText(rawText: String, allowNameFallback: Boolean): PrintRow? {
        return matchOcrText(rawText = rawText, isPhotoPick = allowNameFallback).autoMatched
    }

    suspend fun matchOcrText(rawText: String, isPhotoPick: Boolean): OcrMatchResult {
        return matchOcrZoned(OcrZonedText.fromRawText(rawText), isPhotoPick = isPhotoPick)
    }

    suspend fun matchOcrZoned(zoned: OcrZonedText, isPhotoPick: Boolean): OcrMatchResult {
        return withContext(Dispatchers.IO) {
            if (dbRepository.needsDbUpdate()) {
                return@withContext OcrMatchResult(autoMatched = null, candidates = emptyList())
            }
            val index = dbRepository.loadOcrIndex()
            if (index != null) {
                val indexedResult = index.match(zoned = zoned, isPhotoPick = isPhotoPick)
                if (indexedResult.autoMatched != null || indexedResult.candidates.isNotEmpty()) {
                    return@withContext indexedResult
                }
            }
            // 폴백 검색도 카드번호는 rawText에서, 이름 검색은 이름 영역에서만 허용
            val numberOnly = CardOcrMatcher.resolveCard(
                rawText = zoned.rawText,
                allowNameFallback = false,
                exactLookup = { q -> dbRepository.queryExact(q, limit = 10) },
                suggestLookup = { q -> dbRepository.querySuggest(q, limit = 10) },
            )
            val fallback = numberOnly ?: if (isPhotoPick && zoned.nameZoneText.isNotBlank()) {
                CardOcrMatcher.resolveCard(
                    rawText = zoned.nameZoneText,
                    allowNameFallback = true,
                    exactLookup = { q -> dbRepository.queryExact(q, limit = 10) },
                    suggestLookup = { q -> dbRepository.querySuggest(q, limit = 10) },
                )
            } else {
                null
            }
            if (fallback != null) {
                OcrMatchResult(
                    autoMatched = fallback,
                    candidates = listOf(OcrScoredCandidate(row = fallback, score = 100, isAutoLockable = true)),
                )
            } else {
                OcrMatchResult(autoMatched = null, candidates = emptyList())
            }
        }
    }

    fun onOcrCardMatched(row: PrintRow) {
        searchJob?.cancel()
        prefetchJob?.cancel()
        state = state.copy(
            searchQuery = row.cardNumber,
            searchMode = SearchMode.EXACT,
            results = listOf(row),
            persistentMessage = null,
            imageCollapsed = false,
        )
        showDetail(row.printId)
        val label = row.nameKo.ifBlank { row.nameJa }.ifBlank { row.cardNumber }
        pushToast("카드 인식: ${row.cardNumber} ($label)")
    }

    fun onOcrQueryMatched(query: String) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return
        state = state.copy(
            searchQuery = trimmed,
            searchMode = SearchMode.PARTIAL,
            persistentMessage = null,
        )
        refreshList()
        pushToast("카드 검색: $trimmed")
    }

    fun onToggleImagePanel() {
        state = state.copy(imageCollapsed = !state.imageCollapsed)
    }

    private fun downloadImageWithFallback(
        cardNumber: String,
        primaryImageUrl: String,
        rarity: String,
        fallbackPrintImageUrl: String,
    ): ImageState {
        val primary = imageRepository.downloadIfNeeded(cardNumber, primaryImageUrl, rarity)
        if (primary is ImageState.Local || primary is ImageState.Remote) {
            return primary
        }
        val resolvedFallback = paths.resolveImageUrl(fallbackPrintImageUrl)
        val resolvedPrimary = paths.resolveImageUrl(primaryImageUrl)
        if (resolvedFallback.isNotEmpty() && resolvedFallback != resolvedPrimary) {
            val fallback = imageRepository.downloadIfNeeded(cardNumber, fallbackPrintImageUrl, "")
            if (fallback is ImageState.Local || fallback is ImageState.Remote) {
                return fallback
            }
        } else if (rarity.isNotBlank()) {
            val baseLocal = paths.localImageFile(cardNumber, "")
            if (baseLocal.exists() && baseLocal.length() > 0L) {
                return ImageState.Local(baseLocal)
            }
        }
        return primary
    }

    fun onSelectIllustration(rarity: String, imageUrl: String) {
        val printId = state.selectedPrintId ?: return
        val cardNumber = state.selectedCardNumber.trim()
        if (cardNumber.isEmpty()) return
        val fallbackImageUrl = state.selectedFallbackImageUrl

        detailJob?.cancel()
        detailJob = viewModelScope.launch {
            state = state.copy(selectedRarity = rarity, imageState = ImageState.Loading)
            val loadedImageState = withContext(Dispatchers.IO) {
                downloadImageWithFallback(
                    cardNumber = cardNumber,
                    primaryImageUrl = imageUrl,
                    rarity = rarity,
                    fallbackPrintImageUrl = fallbackImageUrl,
                )
            }
            if (state.selectedPrintId == printId && state.selectedRarity == rarity) {
                state = state.copy(imageState = loadedImageState)
            }
        }
    }

    fun onUpdateDialogDismiss() {
        state = state.copy(updateDialog = null)
    }

    fun onUpdateDialogConfirm() {
        state = state.copy(updateDialog = null)
        onManualUpdate()
    }

    fun onAppUpdateDialogDismiss() {
        state = state.copy(appUpdateDialog = null)
    }

    fun onCheckAppUpdateManual() {
        if (state.appUpdateDownloading) return
        checkAppUpdate(manual = true)
    }

    fun onAppUpdateDialogConfirm() {
        if (state.appUpdateDownloading) return
        val dialog = state.appUpdateDialog ?: return
        state = state.copy(
            appUpdateDialog = null,
            appUpdateDownloading = true,
            appUpdateProgressPercent = 0,
            appUpdateProgressText = "GitHub에서 최신 APK 다운로드 준비 중...",
        )

        viewModelScope.launch {
            val apkInfo = ReleaseApkInfo(
                tag = AppConfig.Release.APP_RELEASE_TAG,
                assetName = AppConfig.Release.APP_APK_ASSET_NAME,
                assetUrl = dialog.downloadUrl,
                assetUpdatedAt = "",
                versionName = dialog.remoteVersionName,
                versionCode = dialog.remoteVersionCode,
                apkSha256 = dialog.apkSha256,
            )

            runCatching {
                withContext(Dispatchers.IO) {
                    updateRepository.downloadApk(
                        apkInfo = apkInfo,
                        targetApkFile = paths.downloadedApkFile(),
                    ) { downloaded, total ->
                        val percent = if (total > 0L) {
                            ((downloaded * 100L) / total).toInt().coerceIn(0, 100)
                        } else {
                            0
                        }
                        val dlMb = String.format(Locale.US, "%.1f", downloaded / (1024.0 * 1024.0))
                        val progressLabel = if (total > 0L) {
                            val totalMb = String.format(Locale.US, "%.1f", total / (1024.0 * 1024.0))
                            "${percent}% (${dlMb} MB / ${totalMb} MB)"
                        } else {
                            "${dlMb} MB 다운로드됨"
                        }
                        viewModelScope.launch {
                            if (state.appUpdateDownloading) {
                                state = state.copy(
                                    appUpdateProgressPercent = percent,
                                    appUpdateProgressText = progressLabel,
                                )
                            }
                        }
                    }
                }
            }.onSuccess { apkFile ->
                pendingInstallApkFile = apkFile
                state = state.copy(
                    appUpdateDownloading = false,
                    appUpdateProgressPercent = 100,
                    appUpdateProgressText = "",
                    updateStatus = "",
                    updateStatusError = false,
                )
                triggerApkInstallOrRequestPermission(apkFile)
            }.onFailure { ex ->
                val msg = "APK 다운로드 실패: ${ex.message ?: ex.javaClass.simpleName}"
                state = state.copy(
                    appUpdateDownloading = false,
                    appUpdateProgressPercent = 0,
                    appUpdateProgressText = "",
                    appUpdateDialog = dialog,
                    updateStatus = msg,
                    updateStatusError = true,
                )
                pushToast(msg)
            }
        }
    }

    fun onInstallPermissionResult() {
        val file = pendingInstallApkFile ?: return
        if (!file.exists() || file.length() <= 0L) {
            pendingInstallApkFile = null
            pushToast("다운로드한 APK 파일을 찾을 수 없습니다. 다시 업데이트를 시도해 주세요.")
            return
        }
        if (getApplication<Application>().packageManager.canRequestPackageInstalls()) {
            pendingInstallApkFile = null
            _installEvents.tryEmit(AppInstallEvent.InstallApk(file))
        } else {
            pushToast("출처를 알 수 없는 앱 설치 권한이 허용되지 않아 업데이트 설치를 진행할 수 없습니다.")
        }
    }

    private fun triggerApkInstallOrRequestPermission(apkFile: File) {
        if (getApplication<Application>().packageManager.canRequestPackageInstalls()) {
            pendingInstallApkFile = null
            _installEvents.tryEmit(AppInstallEvent.InstallApk(apkFile))
        } else {
            pushToast("자동 업데이트 설치를 위해 '출처를 알 수 없는 앱 설치' 권한을 허용해 주세요.")
            _installEvents.tryEmit(AppInstallEvent.RequestInstallPermission)
        }
    }

    fun onManualUpdate() {
        if (state.updateRunning) {
            return
        }
        viewModelScope.launch {
            if (state.dbPath.isBlank()) {
                state = state.copy(updateStatus = "DB 경로가 비어 있습니다.", updateStatusError = true)
                pushToast("DB 경로가 비어 있습니다.")
                return@launch
            }

            state = state.copy(
                updateRunning = true,
                updateStatus = "DB 갱신 중...",
                updateStatusError = false,
            )
            pushToast(DB_UPDATING_TOAST)

            try {
                withContext(Dispatchers.IO) {
                    updateRepository.downloadLatestDb(paths.dbFile)
                }
                state = state.copy(
                    updateStatus = "",
                    updateStatusError = false,
                    persistentMessage = null,
                )
                pushToast(DB_UPDATED_TOAST)
                multiWordTags = withContext(Dispatchers.IO) {
                    dbRepository.loadMultiWordTags()
                }
                viewModelScope.launch(Dispatchers.IO) {
                    dbRepository.loadOcrIndex()
                }
                refreshList()
            } catch (ex: Throwable) {
                val message = "DB 갱신 실패: ${ex.message ?: ex.javaClass.simpleName}"
                state = state.copy(updateStatus = message, updateStatusError = true)
                pushToast(message)

                val stillMissing = withContext(Dispatchers.IO) {
                    dbRepository.needsDbUpdate()
                }
                if (stillMissing) {
                    applyMissingDbState()
                }
            } finally {
                state = state.copy(updateRunning = false)
                bootstrapCompleted = true
                lastAutoUpdateCheckElapsedMs = SystemClock.elapsedRealtime()
            }
        }
    }

    fun onBulkImageDownload() {
        if (state.updateRunning) {
            return
        }
        viewModelScope.launch {
            if (state.dbPath.isBlank()) {
                state = state.copy(updateStatus = "DB 경로가 비어 있습니다.", updateStatusError = true)
                pushToast("DB 경로가 비어 있습니다.")
                return@launch
            }

            state = state.copy(
                updateRunning = true,
                updateStatus = "이미지 일괄 다운로드 준비 중...",
                updateStatusError = false,
            )
            pushToast("이미지 일괄 다운로드 시작")

            try {
                val targets = withContext(Dispatchers.IO) {
                    dbRepository.listImageTargets()
                }
                if (targets.isEmpty()) {
                    val message = "다운로드할 이미지가 없습니다."
                    state = state.copy(updateStatus = message, updateStatusError = false)
                    pushToast(message)
                    return@launch
                }

                var downloaded = 0
                var alreadyCached = 0
                var failed = 0
                var skipped = 0
                var completed = 0

                state = state.copy(updateStatus = "이미지 다운로드 중... (0/${targets.size})")
                val semaphore = Semaphore(BULK_IMAGE_MAX_CONCURRENCY)
                coroutineScope {
                    val jobs = targets.map { target ->
                        async(Dispatchers.IO) {
                            semaphore.withPermit {
                                downloadBulkImageTarget(target)
                            }
                        }
                    }

                    var lastProgressUpdateMs = SystemClock.elapsedRealtime()
                    jobs.forEach { job ->
                        val outcome = job.await()
                        completed += 1
                        downloaded += outcome.downloaded
                        alreadyCached += outcome.cached
                        failed += outcome.failed
                        skipped += outcome.skipped
                        val now = SystemClock.elapsedRealtime()
                        if (completed == targets.size || completed % 5 == 0 || now - lastProgressUpdateMs >= 150L) {
                            lastProgressUpdateMs = now
                            state = state.copy(updateStatus = "이미지 다운로드 중... (${completed}/${targets.size})")
                        }
                    }
                }

                val message = "이미지 다운로드 완료: 신규 ${downloaded}건 / 기존 ${alreadyCached}건 / 실패 ${failed}건 / 건너뜀 ${skipped}건"
                state = state.copy(
                    updateStatus = message,
                    updateStatusError = failed > 0,
                )
                pushToast(message)
                state.selectedPrintId?.let { selected ->
                    showDetail(selected)
                }
            } catch (ex: Throwable) {
                val message = "이미지 다운로드 실패: ${ex.message ?: ex.javaClass.simpleName}"
                state = state.copy(updateStatus = message, updateStatusError = true)
                pushToast(message)
            } finally {
                state = state.copy(updateRunning = false)
            }
        }
    }

    private suspend fun bootstrap() {
        withContext(Dispatchers.IO) {
            paths.copyBundledDbIfMissing()
        }

        val missing = withContext(Dispatchers.IO) { dbRepository.needsDbUpdate() }

        if (missing) {
            lastAutoUpdateCheckElapsedMs = SystemClock.elapsedRealtime()
            checkAppUpdateOnce()
            // DB 파일이 없거나 스키마가 유효하지 않으면 자동으로 다운로드 시작.
            // 사용자가 수동으로 메뉴를 찾아야 하는 불편함 제거.
            state = state.copy(updateStatus = "DB를 다운로드하는 중입니다...")
            onManualUpdate()
            // onManualUpdate() 내부에서 refreshList() 호출하므로 이후 로직 불필요.
            return
        }

        multiWordTags = withContext(Dispatchers.IO) {
            dbRepository.loadMultiWordTags()
        }
        viewModelScope.launch(Dispatchers.IO) {
            dbRepository.loadOcrIndex()
        }

        refreshList()
        bootstrapCompleted = true
        lastAutoUpdateCheckElapsedMs = SystemClock.elapsedRealtime()
        checkAppUpdateOnce()
        checkRemoteUpdateOnce()
    }

    private fun refreshList() {
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            val query = state.searchQuery.trim()
            if (query.isEmpty()) {
                prefetchJob?.cancel()
                state = state.copy(
                    results = emptyList(),
                    selectedPrintId = null,
                    selectedCardNumber = "",
                    selectedImageUrl = "",
                    selectedFallbackImageUrl = "",
                    selectedRarity = "",
                    selectedIllustrations = emptyList(),
                    detailKoText = "",
                    detailJaText = "",
                    detailLoading = false,
                    imageState = ImageState.Placeholder("카드를 검색 후 선택하면 이미지가 표시됩니다."),
                )
                return@launch
            }

            delay(AppConfig.Network.SEARCH_DEBOUNCE_MS)

            val needsUpdate = withContext(Dispatchers.IO) {
                dbRepository.needsDbUpdate()
            }
            if (needsUpdate) {
                prefetchJob?.cancel()
                applyMissingDbState()
                state = state.copy(
                    results = emptyList(),
                    selectedPrintId = null,
                    selectedCardNumber = "",
                    selectedImageUrl = "",
                    selectedFallbackImageUrl = "",
                    selectedRarity = "",
                    selectedIllustrations = emptyList(),
                    detailKoText = "",
                    detailJaText = "",
                    detailLoading = false,
                    imageState = ImageState.Placeholder("카드를 검색 후 선택하면 이미지가 표시됩니다."),
                )
                return@launch
            }

            val rows = withContext(Dispatchers.IO) {
                when (state.searchMode) {
                    SearchMode.PARTIAL -> dbRepository.querySuggest(query)
                    SearchMode.EXACT -> dbRepository.queryExact(query)
                }
            }

            // 검색 시에는 목록만 노출하고, 상세는 사용자가 목록에서 직접 카드를 선택할 때 표시합니다.
            detailJob?.cancel()
            state = state.copy(
                results = rows,
                persistentMessage = null,
                selectedPrintId = null,
                selectedCardNumber = "",
                selectedImageUrl = "",
                selectedFallbackImageUrl = "",
                selectedRarity = "",
                selectedIllustrations = emptyList(),
                detailKoText = "",
                detailJaText = "",
                detailLoading = false,
                imageState = ImageState.Placeholder("카드를 검색 후 선택하면 이미지가 표시됩니다."),
            )

            if (rows.isEmpty()) {
                prefetchJob?.cancel()
            } else {
                prefetchCardDetails(rows = rows, excludingPrintId = null)
            }
        }
    }

    private fun showDetail(printId: Long) {
        detailJob?.cancel()
        detailJob = viewModelScope.launch {
            state = state.copy(
                selectedPrintId = printId,
                selectedCardNumber = "",
                selectedImageUrl = "",
                selectedFallbackImageUrl = "",
                selectedRarity = "",
                selectedIllustrations = emptyList(),
                detailKoText = "",
                detailJaText = "",
                detailLoading = true,
            )

            val snapshot = withContext(Dispatchers.IO) {
                dbRepository.loadCardSnapshot(printId)
            }

            if (state.selectedPrintId != printId) {
                return@launch
            }

            if (snapshot == null) {
                state = state.copy(
                    detailKoText = "[ERROR] 상세 로드 실패",
                    detailJaText = "",
                    detailLoading = false,
                    selectedCardNumber = "",
                    selectedImageUrl = "",
                    selectedFallbackImageUrl = "",
                    selectedRarity = "",
                    selectedIllustrations = emptyList(),
                    imageState = ImageState.Error("이미지 로딩 실패"),
                )
                return@launch
            }

            val fallbackPrintImageUrl = snapshot.brief.imageUrl
            val defaultIllustration = snapshot.brief.illustrations.firstOrNull()
            val selectedRarity = defaultIllustration?.rarity.orEmpty()
            val selectedImageUrl = defaultIllustration?.imageUrl?.takeIf { it.isNotBlank() } ?: fallbackPrintImageUrl

            state = state.copy(
                selectedCardNumber = snapshot.brief.cardNumber,
                selectedImageUrl = selectedImageUrl,
                selectedFallbackImageUrl = fallbackPrintImageUrl,
                selectedRarity = selectedRarity,
                selectedIllustrations = snapshot.brief.illustrations,
                detailKoText = snapshot.detail.koText,
                detailJaText = snapshot.detail.jaText,
                detailLoading = false,
                imageState = if (snapshot.brief.cardNumber.isBlank()) {
                    ImageState.Placeholder("이미지 없음")
                } else {
                    ImageState.Loading
                },
            )

            if (snapshot.brief.cardNumber.isBlank()) {
                return@launch
            }

            val loadedImageState = withContext(Dispatchers.IO) {
                downloadImageWithFallback(
                    cardNumber = snapshot.brief.cardNumber,
                    primaryImageUrl = selectedImageUrl,
                    rarity = selectedRarity,
                    fallbackPrintImageUrl = fallbackPrintImageUrl,
                )
            }

            if (state.selectedPrintId == printId) {
                state = state.copy(imageState = loadedImageState)
            }
        }
    }

    private fun prefetchCardDetails(rows: List<com.smalltyrant.hocgh.model.PrintRow>, excludingPrintId: Long?) {
        prefetchJob?.cancel()

        val targets = rows
            .asSequence()
            .map { it.printId }
            .filter { printId -> excludingPrintId == null || printId != excludingPrintId }
            .distinct()
            .take(DETAIL_PREFETCH_LIMIT)
            .toList()

        if (targets.isEmpty()) {
            return
        }

        prefetchJob = viewModelScope.launch(Dispatchers.IO) {
            val semaphore = Semaphore(DETAIL_PREFETCH_MAX_CONCURRENCY)
            coroutineScope {
                targets.map { printId ->
                    async {
                        semaphore.withPermit {
                            dbRepository.loadCardSnapshot(printId)
                        }
                    }
                }.awaitAll()
            }
        }
    }

    private fun checkAppUpdateOnce() {
        checkAppUpdate(manual = false)
    }

    private fun isNewerVersionName(remote: String, local: String): Boolean {
        val rParts = remote.trim().removePrefix("v").split('.').map { it.toIntOrNull() ?: 0 }
        val lParts = local.trim().removePrefix("v").split('.').map { it.toIntOrNull() ?: 0 }
        val maxLen = maxOf(rParts.size, lParts.size)
        for (i in 0 until maxLen) {
            val r = rParts.getOrElse(i) { 0 }
            val l = lParts.getOrElse(i) { 0 }
            if (r != l) return r > l
        }
        return false
    }

    private fun checkAppUpdate(manual: Boolean) {
        if (!manual && appUpdateCheckInFlight) {
            return
        }
        viewModelScope.launch {
            if (!manual) {
                appUpdateCheckInFlight = true
            }
            try {
                val application = getApplication<Application>()
                val localPackageInfo = runCatching {
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                        application.packageManager.getPackageInfo(
                            application.packageName,
                            PackageManager.PackageInfoFlags.of(0),
                        )
                    } else {
                        @Suppress("DEPRECATION")
                        application.packageManager.getPackageInfo(application.packageName, 0)
                    }
                }.getOrNull() ?: return@launch

                val localCode = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                    localPackageInfo.longVersionCode
                } else {
                    @Suppress("DEPRECATION")
                    localPackageInfo.versionCode.toLong()
                }
                val localName = localPackageInfo.versionName.orEmpty()

                val remoteInfo = withContext(Dispatchers.IO) {
                    runCatching { updateRepository.fetchLatestApkInfo() }
                }.getOrElse {
                    if (manual) {
                        pushToast("앱 업데이트 확인 실패: 네트워크 연결을 확인해 주세요.")
                    }
                    return@launch
                }

                val hasNewerUpdate = remoteInfo.versionCode > localCode ||
                    (remoteInfo.versionCode == localCode && isNewerVersionName(remoteInfo.versionName, localName))

                if (!hasNewerUpdate) {
                    if (manual) {
                        pushToast("현재 최신 버전입니다 (v${localName})")
                    }
                    return@launch
                }

                val versionMarker = "${remoteInfo.versionCode}:${remoteInfo.versionName}"
                if (!manual && lastPromptedAppVersionMarker == versionMarker) {
                    return@launch
                }

                lastPromptedAppVersionMarker = versionMarker
                state = state.copy(
                    appUpdateDialog = AppUpdateDialogState(
                        localVersionName = localName,
                        localVersionCode = localCode,
                        remoteVersionName = remoteInfo.versionName,
                        remoteVersionCode = remoteInfo.versionCode,
                        downloadUrl = remoteInfo.assetUrl,
                        apkSha256 = remoteInfo.apkSha256,
                    ),
                )
                pushToast(APP_UPDATE_AVAILABLE_TOAST)
            } finally {
                if (!manual) {
                    appUpdateCheckInFlight = false
                }
            }
        }
    }

    private fun checkRemoteUpdateOnce() {
        if (dbUpdateCheckInFlight) {
            return
        }
        viewModelScope.launch {
            dbUpdateCheckInFlight = true
            try {
                val dbPath = state.dbPath.trim()
                if (dbPath.isEmpty()) {
                    return@launch
                }

                val localDateDeferred = async(Dispatchers.IO) { dbRepository.localDbDate() }
                val localDigestDeferred = async(Dispatchers.IO) { dbRepository.localDbDigest() }
                val remoteInfo = withContext(Dispatchers.IO) {
                    runCatching { updateRepository.getLatestReleaseDbInfo() }.getOrNull()
                } ?: return@launch

                val remoteDate = formatIsoDateOrNull(
                    remoteInfo.assetUpdatedAt.ifEmpty {
                        remoteInfo.publishedAt.ifEmpty { remoteInfo.createdAt }
                    },
                ) ?: return@launch
                val remoteDigest = remoteInfo.assetDigest.ifBlank { null }
                val localDate = localDateDeferred.await()
                val localDigest = localDigestDeferred.await()
                val remoteMarker = remoteDigest ?: remoteInfo.assetUpdatedAt.ifEmpty { remoteDate }

                val needsPrompt = if (!remoteDigest.isNullOrBlank()) {
                    remoteDigest != localDigest
                } else {
                    remoteDate != localDate
                }

                if (!needsPrompt) {
                    return@launch
                }
                if (remotePromptMarker == remoteMarker) {
                    return@launch
                }

                remotePromptMarker = remoteMarker
                state = state.copy(
                    updateDialog = UpdateDialogState(
                        localDate = localDate,
                        remoteDate = remoteDate,
                        localDigest = localDigest,
                        remoteDigest = remoteDigest,
                    ),
                )
            } finally {
                dbUpdateCheckInFlight = false
            }
        }
    }

    private fun applyMissingDbState() {
        state = state.copy(persistentMessage = DB_MISSING_TOAST)
        pushToast(DB_MISSING_TOAST)
    }

    private suspend fun downloadBulkImageTarget(target: DbRepository.ImageTarget): BulkImageOutcome {
        val localFile = paths.localImageFile(target.cardNumber)
        val existedBefore = localFile.exists()

        var imageState = imageRepository.downloadIfNeeded(target.cardNumber, target.imageUrl)
        var retryCount = 0
        while (imageState is ImageState.Error && retryCount < BULK_IMAGE_RETRY_COUNT) {
            retryCount += 1
            delay(AppConfig.Network.SEARCH_DEBOUNCE_MS)
            imageState = imageRepository.downloadIfNeeded(target.cardNumber, target.imageUrl)
        }

        return when (imageState) {
            is ImageState.Local -> {
                if (existedBefore) {
                    BulkImageOutcome(downloaded = 0, cached = 1, failed = 0, skipped = 0)
                } else {
                    BulkImageOutcome(downloaded = 1, cached = 0, failed = 0, skipped = 0)
                }
            }
            is ImageState.Error -> BulkImageOutcome(downloaded = 0, cached = 0, failed = 1, skipped = 0)
            else -> BulkImageOutcome(downloaded = 0, cached = 0, failed = 0, skipped = 1)
        }
    }

    fun getDbRepository(): DbRepository = dbRepository

    suspend fun searchDeckCards(query: String, limit: Int = 5000): List<DeckCardCandidate> {
        return withContext(Dispatchers.IO) {
            dbRepository.listDeckCards(query, limit).map { candidate ->
                candidate.copy(
                    imageUrl = paths.resolveImageUrl(candidate.imageUrl),
                    illustrations = candidate.illustrations.map { option ->
                        option.copy(imageUrl = paths.resolveImageUrl(option.imageUrl))
                    },
                )
            }
        }
    }

    private fun pushToast(message: String) {
        _toastEvents.tryEmit(message)
    }
}
