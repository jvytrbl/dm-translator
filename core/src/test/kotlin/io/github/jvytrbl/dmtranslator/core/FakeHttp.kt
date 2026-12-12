package io.github.jvytrbl.dmtranslator.core

import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import java.io.IOException

/** Captures requests and replays canned responses; no real network is touched. */
class FakeHttp : Interceptor {
    class Captured(val request: Request, val body: String)

    val captured = mutableListOf<Captured>()
    private val queue = ArrayDeque<(Request) -> Response>()

    fun enqueue(code: Int, body: String, headers: Map<String, String> = emptyMap()) {
        queue.addLast { req ->
            val b = Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(code).message("x")
                .body(body.toResponseBody("application/json".toMediaType()))
            headers.forEach { (k, v) -> b.header(k, v) }
            b.build()
        }
    }

    fun enqueueFailure(e: IOException) {
        queue.addLast { throw e }
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val req = chain.request()
        val buf = Buffer()
        req.body?.writeTo(buf)
        captured += Captured(req, buf.readUtf8())
        return queue.removeFirst()(req)
    }

    fun client(): OkHttpClient = OkHttpClient.Builder().addInterceptor(this).build()
}
