package dev.applog.sdk.core

import android.content.Context
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.Bundle
import java.io.Closeable
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject

/** Same-device debug transport. Pairing is initiated from the target app's visible debug UI. */
class PartnerLink(context: Context) : Closeable {
    private val appContext = context.applicationContext
    private val enabled = appContext.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
    private val providerUri = Uri.parse("content://dev.applog.partner.channel")
    private val executor = ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, ArrayBlockingQueue(100))

    /** Safe to invoke on an OkHttp thread: bounded queue, and all IPC happens on a worker. */
    val sink = NetworkLogSink { log ->
        if (enabled) {
            try {
                executor.execute {
                    val payload = encode(log)
                    if (payload.length <= 64 * 1024) {
                        call("send_log", Bundle().apply {
                            putString("payload", payload)
                        })
                    }
                }
            } catch (_: RuntimeException) { /* full queue or closed; never affect HTTP */ }
        }
    }

    private fun call(method: String, extras: Bundle): Bundle? = try {
        extras.putString("packageName", appContext.packageName)
        appContext.contentResolver.call(providerUri, method, null, extras)
    } catch (_: Exception) { null }

    private fun encode(log: NetworkLog): String {
        val previewLimit = 32 * 1024
        val preview = log.responseBodyPreview?.take(previewLimit)
        val previewTruncated = log.responseBodyTruncated ||
            (log.responseBodyPreview?.length ?: 0) > previewLimit
        fun headers(items: List<LogHeader>): JSONArray = JSONArray().apply {
            items.take(40).forEach { header ->
                put(JSONObject().put("name", header.name.take(128)).put("value", header.value.take(2048)))
            }
        }
        return JSONObject()
            .put("version", 1)
            .put("id", log.id)
            .put("method", log.method.take(16))
            .put("url", log.url.take(8192))
            .put("statusCode", log.statusCode)
            .put("businessCode", log.businessCode)
            .put("error", log.error?.take(512))
            .put("durationMs", log.durationMs)
            .put("startedAtEpochMs", log.startedAtEpochMs)
            .put("requestHeaders", headers(log.requestHeaders))
            .put("requestBodyPreview", log.requestBodyPreview?.take(8 * 1024))
            .put("requestBodyNote", log.requestBodyNote?.take(512))
            .put("requestBodyTruncated", log.requestBodyTruncated || (log.requestBodyPreview?.length ?: 0) > 8 * 1024)
            .put("responseHeaders", headers(log.responseHeaders))
            .put("responseBodyPreview", preview)
            .put("responseBodyNote", (log.responseBodyNote ?: if (previewTruncated) "正文预览已截断" else null)?.take(512))
            .put("responseBodyTruncated", previewTruncated)
            .toString()
    }

    override fun close() { executor.shutdownNow() }
}
