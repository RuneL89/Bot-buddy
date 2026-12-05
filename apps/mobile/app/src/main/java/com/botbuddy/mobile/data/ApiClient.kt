package com.botbuddy.mobile.data

import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okio.source
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

class ApiException(message: String, val code: Int) : IOException(message)

/**
 * Thin JSON client for the laptop's tailnet listener. The device token proves identity;
 * the X-BB-Device header lets the laptop mark runs started from this phone.
 * Nothing is interpreted or executed here — every call just talks to the laptop.
 */
class ApiClient(private val store: ConnectionStore) {

    private val json = "application/json".toMediaType()

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    /** OkHttp with the device auth headers, for image loaders (screenshots, previews). */
    val imageClient: OkHttpClient = client.newBuilder().addInterceptor { chain ->
        chain.proceed(
            chain.request().newBuilder()
                .header("Authorization", "Bearer ${store.token}")
                .header("X-BB-Device", store.deviceId)
                .build(),
        )
    }.build()

    fun screenshotUrl(file: String): String = "$baseUrl/screenshots/$file"

    private val baseUrl: String get() = store.baseUrl

    /** Synchronous request returning the raw body; call from Dispatchers.IO. */
    fun request(path: String, method: String = "GET", body: JSONObject? = null): String {
        val builder = Request.Builder()
            .url(store.baseUrl + path)
            .header("Authorization", "Bearer ${store.token}")
            .header("X-BB-Device", store.deviceId)
        when (method.uppercase()) {
            "GET" -> builder.get()
            "DELETE" -> builder.delete()
            else -> builder.method(method.uppercase(), (body?.toString() ?: "{}").toRequestBody(json))
        }
        client.newCall(builder.build()).execute().use { response ->
            val text = response.body?.string() ?: ""
            if (!response.isSuccessful) {
                val message = runCatching { JSONObject(text).optText("error") }.getOrNull()
                throw ApiException(message?.ifEmpty { null } ?: "HTTP ${response.code}", response.code)
            }
            return text
        }
    }

    /** Exchange a one-time pairing code for a device token (no auth yet, by design). */
    fun claim(host: String, port: Int, code: String, name: String): JSONObject {
        val payload = JSONObject().put("code", code.trim().uppercase()).put("name", name)
        val request = Request.Builder()
            .url("http://$host:$port/devices/claim")
            .post(payload.toString().toRequestBody(json))
            .build()
        client.newCall(request).execute().use { response ->
            val text = response.body?.string() ?: ""
            if (!response.isSuccessful) {
                val message = runCatching { JSONObject(text).optText("error") }.getOrNull()
                throw ApiException(message?.ifEmpty { null } ?: "HTTP ${response.code}", response.code)
            }
            return JSONObject(text)
        }
    }

    /** Multipart upload to the laptop; returns {uploadId, files:[{name,size}]}. */
    fun upload(fileName: String, bytes: ByteArray): JSONObject {
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart(
                "file",
                fileName,
                bytes.toRequestBody("application/octet-stream".toMediaType()),
            )
            .build()
        return executeUpload(body)
    }

    /**
     * F-24: the same multipart upload, but the body STREAMS from a local Uri — a 25 MB
     * camera shot is never read whole into memory. [openStream] re-opens the source on
     * the write thread (okhttp may retry); null aborts with a clean failure.
     */
    fun uploadStreaming(fileName: String, sizeBytes: Long, openStream: () -> java.io.InputStream?): JSONObject {
        val part = object : okhttp3.RequestBody() {
            override fun contentType(): okhttp3.MediaType = "application/octet-stream".toMediaType()
            override fun contentLength(): Long = sizeBytes
            override fun writeTo(sink: okio.BufferedSink) {
                val source = openStream() ?: throw IOException("could not reopen the picked file")
                source.use { input -> sink.writeAll(input.source()) }
            }
        }
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("file", fileName, part)
            .build()
        return executeUpload(body)
    }

    private fun executeUpload(body: okhttp3.RequestBody): JSONObject {
        val request = Request.Builder()
            .url(store.baseUrl + "/uploads")
            .header("Authorization", "Bearer ${store.token}")
            .header("X-BB-Device", store.deviceId)
            .post(body)
            .build()
        client.newCall(request).execute().use { response ->
            val text = response.body?.string() ?: ""
            if (!response.isSuccessful) {
                val message = runCatching { JSONObject(text).optText("error") }.getOrNull()
                throw ApiException(message?.ifEmpty { null } ?: "upload failed HTTP ${response.code}", response.code)
            }
            return JSONObject(text)
        }
    }

    /** Fetch a bot-produced file (root-bounded on the laptop). Throws with server message on refusal. */
    fun readBytes(path: String): ByteArray {
        val request = Request.Builder()
            .url(store.baseUrl + "/files/read")
            .header("Authorization", "Bearer ${store.token}")
            .header("X-BB-Device", store.deviceId)
            .post(JSONObject().put("path", path).toString().toRequestBody(json))
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                val text = response.body?.string() ?: ""
                val message = runCatching { JSONObject(text).optText("error") }.getOrNull()
                throw ApiException(message?.ifEmpty { null } ?: "HTTP ${response.code}", response.code)
            }
            return response.body?.bytes() ?: ByteArray(0)
        }
    }

    /**
     * HW-5 (R4): an authorised streaming GET without a read timeout — the Remote frame
     * stream keeps a connection open for minutes. The caller executes the [Call] itself
     * so it can [Call.cancel] it when the screen goes away (a blocked read only unblocks
     * through cancellation, not coroutine cancellation).
     */
    private val streamClient: OkHttpClient = client.newBuilder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    fun streamCall(path: String): Call = streamClient.newCall(
        Request.Builder()
            .url(store.baseUrl + path)
            .header("Authorization", "Bearer ${store.token}")
            .header("X-BB-Device", store.deviceId)
            .header("Accept", "application/x-ndjson")
            .build(),
    )

    /**
     * Stream a download straight to a file (FILE-06: the update APK is ~20 MB and must
     * never sit in memory as one byte array). [onProgress] gets 0–100 as content length
     * allows; call from Dispatchers.IO.
     */
    fun downloadToFile(path: String, destination: File, onProgress: (Int) -> Unit) {
        val request = Request.Builder()
            .url(store.baseUrl + path)
            .header("Authorization", "Bearer ${store.token}")
            .header("X-BB-Device", store.deviceId)
            .get()
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw ApiException("HTTP ${response.code}", response.code)
            val source = response.body?.byteStream() ?: throw IOException("empty body")
            val total = response.body?.contentLength() ?: -1L
            destination.outputStream().use { out ->
                val buffer = ByteArray(64 * 1024)
                var copied = 0L
                var lastPct = -1
                while (true) {
                    val read = source.read(buffer)
                    if (read == -1) break
                    out.write(buffer, 0, read)
                    copied += read
                    if (total > 0) {
                        val pct = (copied * 100 / total).toInt()
                        if (pct != lastPct) {
                            lastPct = pct
                            onProgress(pct)
                        }
                    }
                }
            }
            source.close()
        }
    }
}
