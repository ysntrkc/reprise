package com.reprise.app.data.sync

import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AfterPullTest {
    private val rig = SyncRig()
    private var calls = 0

    @After
    fun tearDown() = rig.close()

    @Test
    fun should_runTheHookOnce_when_aPullSucceeds() =
        runTest {
            // Given
            rig.page()
            rig.afterPull = { calls++ }

            // When
            rig.engine.run()

            // Then
            assertEquals(1, calls)
        }

    @Test
    fun should_skipTheHook_when_thePullFails() =
        runTest {
            // Given
            rig.failPull(500)
            rig.afterPull = { calls++ }

            // When
            try {
                rig.engine.run()
                fail("expected the pull to fail")
            } catch (_: Exception) {
            }

            // Then
            assertEquals(0, calls)
        }

    @Test
    fun should_keepTheRunsSuccess_when_theHookFails() =
        runTest {
            // Given: the units read fails, the sync itself did not
            rig.page()
            rig.afterPull = { error("profile unreachable") }

            // When
            val outcome = rig.engine.run()

            // Then
            assertEquals(0, outcome!!.pulled)
            assertNull(
                rig.db
                    .meta()
                    .get(SYNC_META_KEY)!!
                    .lastSyncError,
            )
        }
}
