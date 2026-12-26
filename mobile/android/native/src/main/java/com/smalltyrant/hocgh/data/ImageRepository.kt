package com.smalltyrant.hocgh.data

import com.smalltyrant.hocgh.model.ImageState
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.time.Duration

class ImageRepository(private val paths: AppPaths) {
    private val http = OkHttpClient.Builder()
        .callTimeout(Duration.ofSeconds(AppConfig.Network.IMAGE_TIMEOUT_SECONDS))
        .build()
    private val offlineImageMessage = AppConfig.Messages.OFFLINE_IMAGE_MESSAGE

    private val lock = Any()
    private val downloading = mutableSetOf<String>()

    fun resolveLocalOrRemote(cardNumber: String, imageUrl: String, variant: String = ""): ImageState {
        if (cardNumber.isBlank()) {
            return ImageState.Placeholder("이미지 없음")
        }
        val local = paths.localImageFile(cardNumber, variant)
        if (local.exists()) {
            if (local.length() > 0L) {
                return ImageState.Local(local)
            }
            local.delete()
        }
        val resolved = paths.resolveImageUrl(imageUrl)
        if (resolved.isBlank()) {
            return ImageState.Placeholder("이미지 URL 없음")
        }

        if (!paths.hasNetworkConnection()) {
            return ImageState.Error(offlineImageMessage)
        }
        return ImageState.Remote(resolved)
    }

    fun downloadIfNeeded(cardNumber: String, imageUrl: String, variant: String = ""): ImageState {
        if (cardNumber.isBlank()) {
            return ImageState.Placeholder("이미지 없음")
        }

        val local = paths.localImageFile(cardNumber, variant)
        if (local.exists()) {
            if (local.length() > 0L) {
                return ImageState.Local(local)
            }
            local.delete()
        }

        val resolved = paths.resolveImageUrl(imageUrl)
        if (resolved.isBlank()) {
            return ImageState.Placeholder("이미지 URL 없음")
        }

        val shouldDownload = synchronized(lock) {
            val downloadKey = "$cardNumber|$variant"
            if (downloading.contains(downloadKey)) {
                false
            } else {
                downloading += downloadKey
                true
            }
        }

        if (!shouldDownload) {
            return ImageState.Remote(resolved)
        }

        return try {
            download(resolved, local)
            ImageState.Local(local)
        } catch (ex: Throwable) {
            if (!paths.hasNetworkConnection()) {
                ImageState.Error(offlineImageMessage)
            } else {
                val detail = ex.message?.takeIf { it.startsWith("HTTP ") || it.startsWith("non-image") }
                ImageState.Error(if (detail != null) "이미지 로딩 실패 ($detail)" else "이미지 로딩 실패")
            }
        } finally {
            synchronized(lock) {
                downloading -= "$cardNumber|$variant"
            }
        }
    }

    private fun download(url: String, destination: File) {
        destination.parentFile?.mkdirs()
        val temp = File(destination.parentFile, "${destination.name}.tmp")
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "hOCG_H/1.1")
            .build()

        try {
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("HTTP ${response.code}")
                }
                val contentType = response.header("Content-Type")?.lowercase().orEmpty()
                if (contentType.isNotEmpty() && !contentType.startsWith("image/")) {
                    throw IOException("non-image ($contentType)")
                }
                val body = response.body ?: throw IOException("empty body")
                temp.outputStream().use { output ->
                    body.byteStream().use { input ->
                        input.copyTo(output)
                    }
                }
                if (temp.length() <= 0L) {
                    throw IOException("empty image")
                }
            }

            if (destination.exists()) {
                destination.delete()
            }
            if (!temp.renameTo(destination)) {
                temp.inputStream().use { input ->
                    destination.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
            }
        } finally {
            if (temp.exists()) {
                temp.delete()
            }
        }
    }
}
