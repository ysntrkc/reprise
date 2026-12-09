package com.reprise.app.share

import com.reprise.app.data.api.ApiClient
import com.reprise.app.data.api.MemoryTokenStore
import com.reprise.app.data.db.OutboxRepository
import com.reprise.app.data.db.inMemoryDb
import com.reprise.app.data.db.stop
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import java.util.concurrent.LinkedBlockingQueue

/** Record the real API requests without binding a socket in Robolectric. */
internal class ShareRig {
    val online = MutableStateFlow(true)
    val db = inMemoryDb()
    val outbox = OutboxRepository(db)
    val requests = LinkedBlockingQueue<Request>()
    private val answers = LinkedBlockingQueue<Pair<Int, String>>()
    private val baseUrl = "https://reprise.test/api/v1"
    private val http =
        OkHttpClient
            .Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                requests.add(request)
                val (code, body) = checkNotNull(answers.poll()) { "No share response queued" }
                Response
                    .Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .message("Share test response")
                    .code(code)
                    .body(body.toResponseBody())
                    .build()
            }.build()
    val api = ShareApi(ApiClient(baseUrl, MemoryTokenStore(), http), online)
    val viewModel = ShareViewModel("routine", api, baseUrl, online, outbox)
    val token = "a".repeat(43)
    val link = "https://reprise.test/share/$token"

    fun reply(
        body: String = "",
        code: Int = 200,
    ) {
        answers.add(code to body)
    }

    fun request() = requests.remove()

    fun close() {
        viewModel.stop()
        db.close()
    }
}

internal fun Request.bodyText(): String = Buffer().also { body?.writeTo(it) }.readUtf8()
