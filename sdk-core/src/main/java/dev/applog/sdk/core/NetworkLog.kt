package dev.applog.sdk.core

/** One logical HTTP call. Body preview is opt-in and limited in size. */
data class NetworkLog(
    val id: String,
    val startedAtEpochMs: Long,
    val durationMs: Long,
    val method: String,
    val url: String,
    val requestHeaders: List<LogHeader>,
    val statusCode: Int?,
    val responseHeaders: List<LogHeader>,
    val error: String?,
    val responseBodyPreview: String? = null,
    val responseBodyNote: String? = null,
    val responseBodyTruncated: Boolean = false,
    val businessCode: String? = null,
    val requestBodyPreview: String? = null,
    val requestBodyNote: String? = null,
    val requestBodyTruncated: Boolean = false,
)

data class LogHeader(val name: String, val value: String)

fun interface NetworkLogSink {
    fun onLog(log: NetworkLog)
}
