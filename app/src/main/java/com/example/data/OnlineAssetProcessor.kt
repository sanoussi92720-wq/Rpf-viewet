package com.example.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

sealed class OnlineProcessState {
    data object Idle : OnlineProcessState()
    data class Uploading(val progress: Float) : OnlineProcessState()
    data object ProcessingRemote : OnlineProcessState()
    data class Downloading(val progress: Float) : OnlineProcessState()
    data class Completed(val yftFile: File, val ytdFile: File?) : OnlineProcessState()
    data class Failed(val message: String) : OnlineProcessState()
}

/**
 * Optional server-side processing client used ONLY when the user explicitly triggers
 * online processing for encrypted/unsupported archives with a configured server endpoint.
 */
class OnlineAssetProcessor {
    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .build()

    suspend fun processPackage(
        serverUrl: String,
        sourceFile: File,
        modelName: String,
        destCacheDir: File,
        onState: (OnlineProcessState) -> Unit
    ) = withContext(Dispatchers.IO) {
        if (serverUrl.isBlank() || (!serverUrl.startsWith("https://") && !serverUrl.startsWith("http://"))) {
            onState(
                OnlineProcessState.Failed(
                    "No valid Online Processing Server URL configured in Settings."
                )
            )
            return@withContext
        }

        try {
            onState(OnlineProcessState.Uploading(0f))
            val cleanBase = serverUrl.trimEnd('/')
            val body = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart("modelName", modelName)
                .addFormDataPart(
                    "archive",
                    sourceFile.name,
                    ProgressFileRequestBody(sourceFile) { frac ->
                        onState(OnlineProcessState.Uploading(frac))
                    }
                )
                .build()

            val req = Request.Builder()
                .url("$cleanBase/api/v1/convert-vehicle")
                .post(body)
                .build()

            onState(OnlineProcessState.ProcessingRemote)
            val response = client.newCall(req).execute()
            if (!response.isSuccessful) {
                onState(OnlineProcessState.Failed("Server returned HTTP ${response.code}: ${response.message}"))
                return@withContext
            }

            val jsonStr = response.body?.string().orEmpty()
            val json = JSONObject(jsonStr)
            val yftUrl = json.optString("yftUrl", "")
            val ytdUrl = json.optString("ytdUrl", "")
            if (yftUrl.isBlank()) {
                onState(OnlineProcessState.Failed("Server response did not include a converted YFT download URL"))
                return@withContext
            }

            destCacheDir.mkdirs()
            val yftOut = File(destCacheDir, "$modelName.yft")
            downloadFile(yftUrl, yftOut) { frac -> onState(OnlineProcessState.Downloading(frac)) }

            val ytdOut = if (ytdUrl.isNotBlank()) {
                File(destCacheDir, "$modelName.ytd").also { out ->
                    downloadFile(ytdUrl, out) { frac -> onState(OnlineProcessState.Downloading(frac)) }
                }
            } else null

            onState(OnlineProcessState.Completed(yftOut, ytdOut))
        } catch (e: Exception) {
            onState(OnlineProcessState.Failed(e.message ?: "Online processing request failed"))
        }
    }

    private fun downloadFile(url: String, dest: File, onProgress: (Float) -> Unit) {
        val req = Request.Builder().url(url).get().build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("Download failed: HTTP ${resp.code}")
            val body = resp.body ?: throw IllegalStateException("Empty download body")
            val total = body.contentLength()
            body.byteStream().use { input ->
                FileOutputStream(dest).use { output ->
                    val buf = ByteArray(16384)
                    var readTotal = 0L
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        output.write(buf, 0, read)
                        readTotal += read
                        if (total > 0) onProgress((readTotal.toFloat() / total).coerceIn(0f, 1f))
                    }
                }
            }
        }
    }

    private class ProgressFileRequestBody(
        private val file: File,
        private val onProgress: (Float) -> Unit
    ) : RequestBody() {
        override fun contentType() = "application/octet-stream".toMediaType()
        override fun contentLength() = file.length()
        override fun writeTo(sink: BufferedSink) {
            val total = file.length().coerceAtLeast(1L)
            val buf = ByteArray(16384)
            var uploaded = 0L
            FileInputStream(file).use { fis ->
                while (true) {
                    val read = fis.read(buf)
                    if (read <= 0) break
                    sink.write(buf, 0, read)
                    uploaded += read
                    onProgress((uploaded.toFloat() / total).coerceIn(0f, 1f))
                }
            }
        }
    }
}
