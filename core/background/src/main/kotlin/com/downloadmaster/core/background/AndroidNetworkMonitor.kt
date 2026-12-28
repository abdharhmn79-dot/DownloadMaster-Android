package com.downloadmaster.core.background

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.downloadmaster.core.engine.NetworkMonitor
import com.downloadmaster.core.engine.NetworkState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class AndroidNetworkMonitor(context: Context) : NetworkMonitor {
    private val manager = context.getSystemService(ConnectivityManager::class.java)
    private val mutableState = MutableStateFlow(
        read(manager.activeNetwork?.let { manager.getNetworkCapabilities(it) }),
    )
    override val state: StateFlow<NetworkState> = mutableState.asStateFlow()

    init {
        manager.registerDefaultNetworkCallback(
            object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                    mutableState.value = read(capabilities)
                }

                override fun onLost(network: Network) {
                    mutableState.value = NetworkState(connected = false, unmetered = false)
                }
            },
        )
    }

    private fun read(capabilities: NetworkCapabilities?) = NetworkState(
        connected = capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true,
        unmetered = capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true,
    )
}
