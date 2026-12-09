package com.reprise.app.data.sync

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import app.cash.turbine.test
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowNetworkCapabilities

@RunWith(RobolectricTestRunner::class)
class OnlineTest {
    private val manager =
        RuntimeEnvironment.getApplication().getSystemService(ConnectivityManager::class.java)

    private fun capabilities(internet: Boolean): NetworkCapabilities =
        ShadowNetworkCapabilities.newInstance().also {
            if (internet) shadowOf(it).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }

    @Test
    fun should_followTheDefaultNetwork_when_itComesAndGoes() =
        runTest {
            // Given: the phone starts on a network that reaches the internet
            val network = manager.activeNetwork!!
            shadowOf(manager).setNetworkCapabilities(network, capabilities(internet = true))

            manager.online().test {
                // Then
                assertEquals(true, awaitItem())

                // When: the gym's signal drops
                shadowOf(manager).networkCallbacks.forEach { it.onLost(network) }
                assertEquals(false, awaitItem())

                // When: it returns
                shadowOf(manager).networkCallbacks.forEach {
                    it.onCapabilitiesChanged(network, capabilities(internet = true))
                }
                assertEquals(true, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }

            // Then: nothing keeps listening once the screen stops collecting
            assertTrue(shadowOf(manager).networkCallbacks.isEmpty())
        }

    @Test
    fun should_beOffline_when_theNetworkCannotReachTheInternet() =
        runTest {
            // Given
            shadowOf(manager).setNetworkCapabilities(manager.activeNetwork!!, capabilities(internet = false))

            // When / Then
            manager.online().test {
                assertEquals(false, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }
}
