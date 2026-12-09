package com.reprise.app.data.sync

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Whether the default network reaches the internet, the app's `navigator.onLine`. For what the
 * screen says only: sync itself waits on WorkManager's network constraint, not on this.
 */
fun ConnectivityManager.online(): Flow<Boolean> =
    callbackFlow {
        val callback =
            object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(
                    network: Network,
                    capabilities: NetworkCapabilities,
                ) {
                    trySend(capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET))
                }

                override fun onLost(network: Network) {
                    trySend(false)
                }
            }
        val now = activeNetwork?.let(::getNetworkCapabilities)
        trySend(now?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true)
        registerDefaultNetworkCallback(callback)
        awaitClose { unregisterNetworkCallback(callback) }
    }.distinctUntilChanged()
