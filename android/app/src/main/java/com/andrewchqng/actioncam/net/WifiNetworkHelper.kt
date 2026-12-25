package com.andrewchqng.actioncam.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import javax.net.SocketFactory

object WifiNetworkHelper {
    /**
     * Returns a SocketFactory bound to the active Wi-Fi Network so Android
     * still routes 192.168.1.1 over the camera AP when the AP has no internet.
     */
    fun getWifiSocketFactory(context: Context): Pair<SocketFactory, Boolean> {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return SocketFactory.getDefault() to false
        val wifiNetwork: Network? = cm.allNetworks.firstOrNull { net ->
            val caps = cm.getNetworkCapabilities(net)
            caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
        }
        return if (wifiNetwork != null) {
            wifiNetwork.socketFactory to true
        } else {
            SocketFactory.getDefault() to false
        }
    }
}
