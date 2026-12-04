package dev.applog.sdk.okhttp

import dev.applog.sdk.core.NetworkLog
import dev.applog.sdk.core.NetworkLogSink
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DebugNetInterceptorTest {
    @Test fun capturesRequestParametersWithoutChangingSentBody() {
        val server = MockWebServer()
        repeat(2) { server.enqueue(MockResponse().setResponseCode(200)) }
        server.start()
        try {
            val logs = mutableListOf<NetworkLog>()
            val client = OkHttpClient.Builder()
                .addInterceptor(DebugNetInterceptor(NetworkLogSink { logs += it }))
                .build()
            val json = """{"user":"alice","password":"secret","nested":{"token":"private"}}"""
            client.newCall(Request.Builder().url(server.url("/login?password=query-secret"))
                .post(json.toRequestBody("application/json".toMediaType())).build()).execute().close()
            assertEquals(json, server.takeRequest().body.readUtf8())
            assertTrue(logs[0].url.contains("REDACTED"))
            assertFalse(logs[0].url.contains("query-secret"))
            assertTrue(logs[0].requestBodyPreview!!.contains("alice"))
            assertFalse(logs[0].requestBodyPreview!!.contains("secret"))
            assertFalse(logs[0].requestBodyPreview!!.contains("private"))

            val form = FormBody.Builder().add("user", "alice").add("password", "secret").build()
            client.newCall(Request.Builder().url(server.url("/form")).post(form).build()).execute().close()
            assertEquals("user=alice&password=secret", server.takeRequest().body.readUtf8())
            assertEquals("user=alice&password=[REDACTED]", logs[1].requestBodyPreview)
        } finally {
            server.shutdown()
        }
    }

    @Test fun previewsJsonWithoutConsumingOriginalResponse() {
        val server = MockWebServer()
        val json = """{"code":5009,"msg":"账号或密码输入错误，还可以尝试3次"}"""
        server.enqueue(MockResponse().setResponseCode(200).addHeader("Content-Type", "application/json; charset=utf-8").setBody(json))
        server.start()
        try {
            var logged: NetworkLog? = null
            val client = OkHttpClient.Builder()
                .addInterceptor(DebugNetInterceptor(NetworkLogSink { logged = it }, maxResponseBodyBytes = 8 * 1024))
                .build()
            client.newCall(Request.Builder().url(server.url("/login")).build()).execute().use { response ->
                assertEquals(200, response.code)
                assertEquals(json, response.body!!.string())
            }
            assertEquals(200, logged?.statusCode)
            assertEquals("5009", logged?.businessCode)
            assertEquals(json, logged?.responseBodyPreview)
            assertFalse(logged!!.responseBodyTruncated)
        } finally {
            server.shutdown()
        }
    }

    @Test fun extractsBusinessCodeWithoutEnablingBodyPreview() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(200).addHeader("Content-Type", "application/json").setBody("""{"code":5009,"msg":"failed"}"""))
        server.enqueue(MockResponse().setResponseCode(200).addHeader("Content-Type", "application/json").setBody("""{"code":0,"data":{}}"""))
        server.enqueue(MockResponse().setResponseCode(503).addHeader("Content-Type", "application/json").setBody("""{"message":"unavailable"}"""))
        server.start()
        try {
            val logs = mutableListOf<NetworkLog>()
            val client = OkHttpClient.Builder()
                .addInterceptor(DebugNetInterceptor(NetworkLogSink { logs += it }))
                .build()
            repeat(3) { index ->
                client.newCall(Request.Builder().url(server.url("/$index")).build()).execute().use { it.body!!.string() }
            }
            assertEquals(200, logs[0].statusCode)
            assertEquals("5009", logs[0].businessCode)
            assertNull(logs[0].responseBodyPreview)
            assertEquals("正文采集未启用", logs[0].responseBodyNote)
            assertNull(logs[1].businessCode)
            assertEquals(503, logs[2].statusCode)
            assertNull(logs[2].businessCode)
        } finally {
            server.shutdown()
        }
    }

    @Test fun skipsBinaryAndBoundsLongText() {
        val server = MockWebServer()
        server.enqueue(MockResponse().addHeader("Content-Type", "image/png").setBody("binary"))
        server.enqueue(MockResponse().addHeader("Content-Type", "text/plain").setBody("abcdefghij"))
        server.start()
        try {
            val logs = mutableListOf<NetworkLog>()
            val client = OkHttpClient.Builder()
                .addInterceptor(DebugNetInterceptor(NetworkLogSink { logs += it }, maxResponseBodyBytes = 4))
                .build()
            repeat(2) {
                client.newCall(Request.Builder().url(server.url("/$it")).build()).execute().close()
            }
            assertNull(logs[0].responseBodyPreview)
            assertEquals("非文本正文，未采集", logs[0].responseBodyNote)
            assertEquals("abcd", logs[1].responseBodyPreview)
            assertTrue(logs[1].responseBodyTruncated)
        } finally {
            server.shutdown()
        }
    }
}
