package com.reprise.app.tools

import androidx.lifecycle.ViewModelStore
import com.reprise.app.stats.StatsCache
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AccountToolsViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val store = ViewModelStore()
    private val cache = StatsCache()
    private val online = MutableStateFlow(true)

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() {
        store.clear()
        Dispatchers.resetMain()
    }

    private fun model(
        load: suspend () -> List<String>,
        delete: suspend (String) -> Unit = {},
    ): AccountToolsViewModel<String, String> =
        AccountToolsViewModel<String, String>(online, cache, TOKENS, load, delete).also {
            store.put("model", it)
        }

    @Test
    fun should_keepTheListInMemory_when_reopenedOfflineAndReconnected() =
        runTest(dispatcher) {
            // Given
            val opened = model({ listOf("first") })
            runCurrent()
            assertEquals(listOf("first"), opened.items)
            online.value = false
            store.clear()

            // When
            val reopened = model({ listOf("updated") })
            runCurrent()

            // Then
            assertEquals(listOf("first"), reopened.items)
            online.value = true
            runCurrent()
            assertEquals(listOf("updated"), reopened.items)
        }

    @Test
    fun should_dropAResultStillInFlight_when_leavingTheScreen() =
        runTest(dispatcher) {
            // Given
            val opened = model({ emptyList() })
            val reply = CompletableDeferred<String>()
            runCurrent()
            opened.create { reply.await() }
            runCurrent()
            assertTrue(opened.busy)

            // When
            opened.leave()
            reply.complete("one-time-fixture")
            runCurrent()

            // Then
            assertNull(opened.created)
        }

    @Test
    fun should_discardOneTimeState_when_theDestinationIsPopped() =
        runTest(dispatcher) {
            // Given
            val opened = model({ listOf("safe summary") })
            runCurrent()
            opened.create { "one-time-fixture" }
            runCurrent()
            assertTrue(opened.created != null)

            // When
            store.clear()

            // Then
            assertNull(opened.created)
            assertEquals(listOf("safe summary"), cache.get<List<String>>(TOKENS)?.value)
        }

    @Test
    fun should_discardAnOldAccountsResponse_when_theSessionEnds() =
        runTest(dispatcher) {
            // Given
            val reply = CompletableDeferred<List<String>>()
            val opened = model({ reply.await() })
            runCurrent()

            // When
            cache.dropAll()
            reply.complete(listOf("old account"))
            runCurrent()

            // Then
            assertNull(opened.items)
            assertNull(cache.get<List<String>>(TOKENS))
        }
}
