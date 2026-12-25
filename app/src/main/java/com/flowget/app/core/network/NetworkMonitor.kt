package com.flowget.app.core.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class NetworkType { WIFI, CELLULAR, ETHERNET, NONE }

class NetworkMonitor(context: Context) {
    private val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val _state = MutableStateFlow(readCurrent())
    val state: StateFlow<NetworkType> = _state.asStateFlow()

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { _state.value = readCurrent() }
        override fun onLost(network: Network) { _state.value = readCurrent() }
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) { _state.value = readCurrent() }
    }

    init {
        try {
            val req = NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build()
            cm.registerNetworkCallback(req, callback)
        } catch (_: Throwable) { }
    }

    private fun readCurrent(): NetworkType {
        return try {
            val network = cm.activeNetwork ?: return NetworkType.NONE
            val caps = cm.getNetworkCapabilities(network) ?: return NetworkType.NONE
            when {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> NetworkType.WIFI
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> NetworkType.CELLULAR
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> NetworkType.ETHERNET
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) -> NetworkType.WIFI
                else -> NetworkType.NONE
            }
        } catch (_: Throwable) { NetworkType.NONE }
    }

    fun refresh(): NetworkType {
        val current = readCurrent()
        _state.value = current
        return current
    }

    fun isConnected(): Boolean = _state.value != NetworkType.NONE
    fun isWifi(): Boolean = _state.value == NetworkType.WIFI || _state.value == NetworkType.ETHERNET
}
