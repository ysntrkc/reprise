package com.reprise.app.tools

import androidx.lifecycle.ViewModelStore
import com.reprise.app.data.api.ApiClient
import com.reprise.app.data.api.MemoryTokenStore
import com.reprise.app.data.api.StoredTokens
import com.reprise.app.data.db.inMemoryDb
import com.reprise.app.settings.Preferences
import com.reprise.app.settings.Units
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
class AccountDeletionViewModelTest {
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun should_clearTheCancellationError_when_theDeletionScheduleIsCleared() =
        runTest {
            // Given
            Dispatchers.setMain(StandardTestDispatcher(testScheduler))
            val db = inMemoryDb()
            val store = ViewModelStore()
            val api = ApiClient("https://gym.example/api/v1", MemoryTokenStore(), OkHttpClient())
            val offline = MutableStateFlow(false)
            val units = Units(api, Preferences(db.prefs()), offline)
            val model = AccountDeletionViewModel(AccountApi(api, offline), units).also { store.put("deletion", it) }
            val schedule = "2026-12-25T12:00:00Z"

            try {
                units.changeDeletionSchedule { schedule }
                model.cancel()
                runCurrent()
                assertEquals("Cancelling deletion needs a connection", model.cancelError)

                // When
                units.clearDeletionSchedule()
                runCurrent()
                units.changeDeletionSchedule { schedule }
                runCurrent()

                // Then
                assertEquals(schedule, model.scheduledFor.value)
                assertEquals(null, model.cancelError)
            } finally {
                store.clear()
                db.close()
                Dispatchers.resetMain()
            }
        }

    @Test
    fun should_keepTheLocalSchedule_when_anOlderProfileReadCompletes() =
        runTest {
            // Given
            Dispatchers.setMain(StandardTestDispatcher(testScheduler))
            val db = inMemoryDb()
            val store = ViewModelStore()
            val profileStarted = CompletableDeferred<Unit>()
            val finishProfile = CountDownLatch(1)
            val expected = "2026-12-25T12:00:00Z"
            val http =
                OkHttpClient
                    .Builder()
                    .addInterceptor { chain ->
                        val req = chain.request()
                        val body =
                            when (req.method) {
                                "GET" -> {
                                    profileStarted.complete(Unit)
                                    check(finishProfile.await(10, TimeUnit.SECONDS))
                                    """{"deletionScheduledFor":null}"""
                                }

                                "POST" -> {
                                    """{"deletionScheduledFor":"$expected"}"""
                                }

                                else -> {
                                    ""
                                }
                            }
                        Response
                            .Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(if (req.method == "DELETE") 204 else 200)
                            .message("OK")
                            .body(body.toResponseBody())
                            .build()
                    }.build()
            val api = ApiClient("https://gym.example/api/v1", MemoryTokenStore(StoredTokens("t", "r")), http)
            val online = MutableStateFlow(true)
            val units = Units(api, Preferences(db.prefs()), online)
            val model = AccountDeletionViewModel(AccountApi(api, online), units).also { store.put("deletion", it) }

            try {
                // When
                val refresh = async { units.refresh() }
                profileStarted.await()
                model.request("fixture")
                model.scheduledFor.first { it == expected }
                finishProfile.countDown()
                refresh.await()

                // Then
                assertEquals(expected, model.scheduledFor.value)
                model.cancel()
                model.scheduledFor.first { it == null }
                assertEquals(null, units.deletionScheduledFor.value)
            } finally {
                finishProfile.countDown()
                store.clear()
                db.close()
                Dispatchers.resetMain()
            }
        }
}
