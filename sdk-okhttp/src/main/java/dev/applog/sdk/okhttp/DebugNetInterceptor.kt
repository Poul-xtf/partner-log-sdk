package dev.applog.sdk.okhttp

import dev.applog.sdk.core.LogHeader
import dev.applog.sdk.core.NetworkLog
import dev.applog.sdk.core.NetworkLogSink
import dev.applog.sdk.core.RedactionPolicy
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.FormBody
import okhttp3.RequestBody
import okhttp3.Response
import okio.Buffer
import okio.BufferedSink
import okio.ForwardingSink
import okio.buffer
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/** Records one logical OkHttp call without consuming or replaying its bodies. */
class DebugNetInterceptor(
    private val sink: NetworkLogSink,
    private val redactionPolicy: RedactionPolicy = RedactionPolicy(),
    /** 0 disables body preview; JSON business-code extraction remains enabled. */
    private val maxResponseBodyBytes: Int = 0,
    private val maxRequestBodyBytes: Int = 8 * 1024,
) : Interceptor {
    init {
        require(maxResponseBodyBytes in 0..MAX_RESPONSE_BODY_BYTES)
        require(maxRequestBodyBytes in 0..MAX_RESPONSE_BODY_BYTES)
    }

    companion object {
        const val MAX_RESPONSE_BODY_BYTES = 64 * 1024
        private const val MAX_BUSINESS_CODE_BODY_BYTES = 64 * 1024
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val startedAtEpochMs = System.currentTimeMillis()
        val startedAtNanos = System.nanoTime()
        val id = UUID.randomUUID().toString()
        val originalBody = request.body
        val canCaptureJson = originalBody != null && maxRequestBodyBytes > 0 &&
            isJson(originalBody) && !originalBody.isOneShot() && !originalBody.isDuplex() &&
            request.header("Content-Encoding")?.let { !it.equals("identity", true) } != true
        val capturedBody = if (canCaptureJson) CapturingRequestBody(originalBody!!, maxRequestBodyBytes) else null
        val sentRequest = capturedBody?.let { request.newBuilder().method(request.method, it).build() } ?: request

        fun record(response: Response?, error: IOException?) {
            val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAtNanos)
            val body = response?.let(::previewBody)
            val requestBody = previewRequestBody(request, originalBody, capturedBody)
            val log = NetworkLog(
                id = id,
                startedAtEpochMs = startedAtEpochMs,
                durationMs = elapsedMs,
                method = request.method,
                url = redactUrl(request.url),
                requestHeaders = redactHeaders(request.headers),
                requestBodyPreview = requestBody.text,
                requestBodyNote = requestBody.note,
                requestBodyTruncated = requestBody.truncated,
                statusCode = response?.code,
                businessCode = response?.let { extractBusinessCode(it, body) },
                responseHeaders = response?.headers?.let(::redactHeaders).orEmpty(),
                error = error?.let { it::class.java.simpleName },
                responseBodyPreview = body?.text,
                responseBodyNote = body?.note,
                responseBodyTruncated = body?.truncated == true,
            )
            // Logging must never change the caller's network result.
            try { sink.onLog(log) } catch (_: Exception) { /* best effort */ }
        }

        return try {
            chain.proceed(sentRequest).also { record(it, null) }
        } catch (error: IOException) {
            record(null, error)
            throw error
        }
    }

    private data class BodyPreview(val text: String? = null, val note: String? = null, val truncated: Boolean = false)

    private class CapturingRequestBody(private val delegate: RequestBody, private val limit: Int) : RequestBody() {
        val captured = Buffer()
        override fun contentType() = delegate.contentType()
        override fun contentLength() = delegate.contentLength()
        override fun isOneShot() = delegate.isOneShot()
        override fun isDuplex() = delegate.isDuplex()
        override fun writeTo(sink: BufferedSink) {
            val tee = object : ForwardingSink(sink) {
                override fun write(source: Buffer, byteCount: Long) {
                    val remaining = (limit + 1L - captured.size).coerceAtLeast(0)
                    if (remaining > 0) source.copyTo(captured, 0, minOf(byteCount, remaining))
                    super.write(source, byteCount)
                }
            }.buffer()
            delegate.writeTo(tee)
            tee.flush()
        }
    }

    private fun isJson(body: RequestBody): Boolean {
        val type = body.contentType() ?: return false
        return type.type.equals("application", true) &&
            (type.subtype.equals("json", true) || type.subtype.endsWith("+json", true))
    }

    private fun previewRequestBody(request: okhttp3.Request, body: RequestBody?, capture: CapturingRequestBody?): BodyPreview {
        if (body == null) return BodyPreview(note = "无请求正文")
        if (maxRequestBodyBytes == 0) return BodyPreview(note = "请求正文采集未启用")
        if (body is FormBody) {
            val text = (0 until body.size).joinToString("&") { index ->
                val name = body.name(index)
                val value = if (redactionPolicy.isPrivateQuery(name)) RedactionPolicy.REDACTED else body.value(index)
                "$name=$value"
            }
            return if (text.length > maxRequestBodyBytes) BodyPreview(note = "请求正文超过采集上限", truncated = true)
            else BodyPreview(text = text)
        }
        if (request.header("Content-Encoding")?.let { !it.equals("identity", true) } == true)
            return BodyPreview(note = "压缩请求正文，未采集")
        if (!isJson(body)) return BodyPreview(note = "非 JSON/表单正文，未采集")
        if (body.isOneShot() || body.isDuplex()) return BodyPreview(note = "流式请求正文，未采集")
        val bytes = capture?.captured ?: return BodyPreview(note = "请求正文未发送")
        if (bytes.size > maxRequestBodyBytes) return BodyPreview(note = "请求正文超过采集上限", truncated = true)
        val contentType = body.contentType() ?: return BodyPreview(note = "未知请求正文类型")
        return try {
            val json = JSONTokener(bytes.clone().readString(contentType.charset(Charsets.UTF_8) ?: Charsets.UTF_8)).nextValue()
            if (json !is JSONObject && json !is JSONArray) return BodyPreview(note = "请求正文不是 JSON 对象或数组")
            redactJson(json)
            BodyPreview(text = json.toString())
        } catch (_: Exception) { BodyPreview(note = "请求正文不是可解析的 JSON") }
    }

    private fun redactJson(value: Any?) {
        when (value) {
            is JSONObject -> value.keys().asSequence().toList().forEach { key ->
                if (redactionPolicy.isPrivateQuery(key)) value.put(key, RedactionPolicy.REDACTED)
                else redactJson(value.opt(key))
            }
            is JSONArray -> (0 until value.length()).forEach { redactJson(value.opt(it)) }
        }
    }

    private fun extractBusinessCode(response: Response, preview: BodyPreview?): String? {
        val contentType = response.body?.contentType() ?: return null
        val subtype = contentType.subtype.lowercase()
        if (contentType.type.lowercase() != "application" ||
            (subtype != "json" && !subtype.endsWith("+json")) ||
            response.header("Content-Encoding")?.let { !it.equals("identity", true) } == true
        ) return null

        val json = if (preview?.text != null && !preview.truncated) preview.text else try {
            val bytes = response.peekBody(MAX_BUSINESS_CODE_BODY_BYTES.toLong() + 1).bytes()
            if (bytes.size > MAX_BUSINESS_CODE_BODY_BYTES) return null
            bytes.toString(contentType.charset(Charsets.UTF_8) ?: Charsets.UTF_8)
        } catch (_: Exception) { return null }

        return try {
            val raw = JSONObject(json).opt("code")
            if (raw !is Number && raw !is String) return null
            val code = raw.toString().trim()
            if (code.isEmpty() || code.toBigDecimalOrNull()?.signum() == 0) null else code.take(64)
        } catch (_: Exception) { null }
    }

    private fun previewBody(response: Response): BodyPreview {
        if (maxResponseBodyBytes == 0) return BodyPreview(note = "正文采集未启用")
        val body = response.body ?: return BodyPreview(note = "无响应正文")
        val contentType = body.contentType() ?: return BodyPreview(note = "未知正文类型，未采集")
        val type = contentType.type.lowercase()
        val subtype = contentType.subtype.lowercase()
        val isText = type == "text" || (type == "application" &&
            (subtype == "json" || subtype.endsWith("+json") || subtype == "xml" || subtype.endsWith("+xml")))
        if (!isText) return BodyPreview(note = "非文本正文，未采集")
        if (subtype == "event-stream") return BodyPreview(note = "流式正文，未采集")
        if (response.header("Content-Encoding")?.let { !it.equals("identity", true) } == true) {
            return BodyPreview(note = "压缩正文，未采集")
        }
        // peekBody copies at most limit + 1 bytes and leaves the caller's body readable.
        // Never turn a logging failure into a failed network call.
        return try {
            val bytes = response.peekBody(maxResponseBodyBytes.toLong() + 1).bytes()
            val truncated = bytes.size > maxResponseBodyBytes
            val preview = bytes.copyOf(minOf(bytes.size, maxResponseBodyBytes))
                .toString(contentType.charset(Charsets.UTF_8) ?: Charsets.UTF_8)
            BodyPreview(preview, if (truncated) "正文预览已截断" else null, truncated)
        } catch (_: Exception) {
            BodyPreview(note = "正文预览失败，原请求不受影响")
        }
    }

    private fun redactHeaders(headers: Headers): List<LogHeader> =
        (0 until headers.size).map { index ->
            val name = headers.name(index)
            LogHeader(name, redactionPolicy.header(name, headers.value(index)))
        }

    private fun redactUrl(url: HttpUrl): String {
        val builder = url.newBuilder()
        if (url.username.isNotEmpty()) builder.username(RedactionPolicy.REDACTED)
        if (url.password.isNotEmpty()) builder.password(RedactionPolicy.REDACTED)
        builder.fragment(null)
        url.queryParameterNames.forEach { name ->
            if (redactionPolicy.isPrivateQuery(name)) {
                builder.setQueryParameter(name, RedactionPolicy.REDACTED)
            }
        }
        return builder.build().toString()
    }
}
