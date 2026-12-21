package com.example.splendit.data.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Whether the phone has a working internet connection right now. */
interface ConnectivityObserver {
    val online: StateFlow<Boolean>
}

/** For tests, previews and the in-memory repository. */
class FixedConnectivity(online: Boolean = true) : ConnectivityObserver {
    override val online = MutableStateFlow(online)
}

/** Follows the default network; "online" means Android has checked it reaches the internet. */
class AndroidConnectivityObserver(context: Context) : ConnectivityObserver {
    private val manager = context.getSystemService(ConnectivityManager::class.java)
    private val _online = MutableStateFlow(isOnline(manager.activeNetwork))
    override val online: StateFlow<Boolean> = _online.asStateFlow()

    init {
        manager.registerDefaultNetworkCallback(
            object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    _online.value = caps.hasInternet()
                }

                override fun onLost(network: Network) {
                    _online.value = false
                }
            }
        )
    }

    private fun isOnline(network: Network?): Boolean =
        manager.getNetworkCapabilities(network)?.hasInternet() == true

    private fun NetworkCapabilities.hasInternet() =
        hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
}
