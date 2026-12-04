package dev.applog.sample

import android.app.Activity
import android.os.Bundle
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import dev.applog.sdk.core.NetworkLogSink
import dev.applog.sdk.core.PartnerLink
import dev.applog.sdk.okhttp.DebugNetInterceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.ServerSocket
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private lateinit var output: TextView
    private val partnerLink by lazy { PartnerLink(this) }

    private val client by lazy {
        OkHttpClient.Builder()
            .addInterceptor(DebugNetInterceptor(NetworkLogSink { log ->
                partnerLink.sink.onLog(log)
                runOnUiThread {
                    output.append("${log.method} ${log.url}\nstatus=${log.statusCode} business=${log.businessCode} error=${log.error} duration=${log.durationMs}ms\nbody=${log.responseBodyPreview ?: log.responseBodyNote}\n\n")
                }
            }, maxResponseBodyBytes = 8 * 1024))
            .build()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        output = TextView(this).apply { textSize = 14f; setPadding(24, 24, 24, 24) }
        val button = Button(this).apply {
            text = "Send test request"
            setOnClickListener { sendTestRequest() }
        }
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(button, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = 100 })
            addView(ScrollView(this@MainActivity).apply { addView(output) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        setContentView(layout)
    }

    override fun onDestroy() {
        partnerLink.close()
        super.onDestroy()
    }

    private fun sendTestRequest() {
        thread {
            try {
                ServerSocket(0).use { server ->
                    server.soTimeout = 10_000
                    thread {
                        try {
                            server.accept().use { socket ->
                                val reader = socket.getInputStream().bufferedReader()
                                while (!reader.readLine().isNullOrEmpty()) { }
                                val body = """{"code":5009,"msg":"账号或密码输入错误，还可以尝试3次"}""".toByteArray(Charsets.UTF_8)
                                socket.getOutputStream().apply {
                                    write("HTTP/1.1 200 OK\r\nContent-Type: application/json; charset=utf-8\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
                                    write(body)
                                    flush()
                                }
                            }
                        } catch (_: Exception) { }
                    }
                    val requestJson = """{"user":"demo","password":"sample-only"}"""
                    client.newCall(Request.Builder().url("http://127.0.0.1:${server.localPort}/login?source=sample")
                        .post(requestJson.toRequestBody("application/json".toMediaType())).build()).execute().use { }
                }
            } catch (error: Exception) {
                runOnUiThread { output.append("Call failed: ${error::class.java.simpleName}\n") }
            }
        }
    }
}
