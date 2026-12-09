package com.reprise.app.reminder

import android.app.Application
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.room.Room
import com.reprise.app.auth.await
import com.reprise.app.data.db.RepriseDatabase
import com.reprise.app.data.db.stop
import com.reprise.app.session.rest.mayNotify
import com.reprise.app.settings.Preferences
import com.reprise.app.tools.ToolApiFixture
import com.reprise.core.api.model.ReminderResponse
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.QueueDispatcher
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.robolectric.RuntimeEnvironment
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Instant

internal const val SERVER_REMINDER =
    """{"id":"r1","daysOfWeek":[1,3,5],"timeOfDay":"18:00","timeZone":"Europe/Istanbul","enabled":true}"""

internal const val SUBSCRIPTIONS_ROUTE = "/notifications/subscriptions"
internal const val CHROME =
    """{"id":"b1","label":"Chrome · Android","createdAt":"2026-11-03T12:00:00Z","lastSuccessAt":"2026-12-07T12:00:00Z"}"""
internal const val FIREFOX =
    """{"id":"b2","label":"Firefox · Windows","createdAt":"2026-10-12T12:00:00Z","lastSuccessAt":null}"""

internal val READ_REMINDER = ReminderResponse("r1", listOf(1, 3, 5), "18:00", "Europe/Istanbul", true)

/**
 * A [ReminderViewModel] over an in-memory database and a mock server, with the real scheduler and
 * the real notification code on Robolectric's application. The view model is built on first use, so a
 * test queues the server's answers before the screen's first read.
 */
abstract class ReminderRig : ToolApiFixture() {
    // The await helper polls through a compose rule's clock, and the screen tests draw with it.
    @get:Rule val compose = createComposeRule()
    val app: Application = RuntimeEnvironment.getApplication()
    private val db =
        Room
            .inMemoryDatabaseBuilder(app, RepriseDatabase::class.java)
            .allowMainThreadQueries()
            // Keep Room's preference reads and invalidation on the test's calling thread.
            .setQueryExecutor { it.run() }
            .build()
    val prefs = Preferences(db.prefs())
    val scheduler = ReminderScheduler(app, prefs) { Instant.parse("2026-11-26T12:00:00Z") }
    var deviceZone = "Asia/Tokyo"
    private val browserResponses = ConcurrentLinkedQueue<MockResponse>()
    private val browserRequests = LinkedBlockingQueue<RecordedRequest>()
    private val scheduleRequests = LinkedBlockingQueue<RecordedRequest>()
    private val scheduleCount = AtomicInteger()

    init {
        // Both GETs can be in flight at once. Queue their answers by route.
        server.dispatcher =
            object : QueueDispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if (request.target.orEmpty().startsWith("/api/v1$SUBSCRIPTIONS_ROUTE")) {
                        val response = browserResponses.poll() ?: MockResponse.Builder().body("[]").build()
                        browserRequests.add(request)
                        return response
                    }
                    scheduleCount.incrementAndGet()
                    scheduleRequests.add(request)
                    return super.dispatch(request)
                }
            }
    }

    override val requestCount get() = scheduleCount.get()

    val pendingBrowserRequests get() = browserRequests.size

    override fun takeRequest(): RecordedRequest? = scheduleRequests.poll(1, TimeUnit.SECONDS)

    fun replyBrowsers(response: MockResponse) {
        browserResponses.add(response)
    }

    fun replyBrowsers(
        body: String = "[]",
        status: Int = 200,
    ) = replyBrowsers(
        // OkHttp refuses a 204 that carries a body.
        MockResponse
            .Builder()
            .code(status)
            .apply { if (status != 204) body(body) }
            .build(),
    )

    fun browserRequest(
        method: String = "GET",
        path: String = SUBSCRIPTIONS_ROUTE,
    ) {
        compose.await {
            ShadowLooper.idleMainLooper()
            browserRequests.isNotEmpty()
        }
        val request = browserRequests.remove()
        assertEquals(method, request.method)
        assertEquals("/api/v1$path", request.target)
    }

    private var built = false
    val viewModel by lazy {
        built = true
        newViewModel()
    }

    fun newViewModel() =
        ReminderViewModel(
            api = ReminderApi(client, online),
            prefs = prefs,
            scheduler = scheduler,
            online = online,
            permissionGranted = { app.mayNotify() },
            postTest = { postReminderNotification(app) },
            deviceZone = { deviceZone },
        )

    @After
    fun closeRig() {
        if (built) viewModel.stop()
        db.close()
    }

    fun awaitState(condition: (ReminderState) -> Boolean) {
        try {
            compose.await {
                ShadowLooper.idleMainLooper()
                viewModel.state.value?.let(condition) == true
            }
        } catch (timeout: IllegalStateException) {
            throw AssertionError("Last reminder state: ${viewModel.state.value}. Requests: $requestCount.", timeout)
        }
    }

    fun awaitRead() = awaitState { it.read }

    fun schedule(): ReminderResponse? = runBlocking { prefs.reminderSchedule.first() }
}
