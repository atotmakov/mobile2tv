package app.mobile2tv

import android.app.Application
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager

/** Owned by the relay session, independent of the activity and its window. Main thread only. */
internal class CastPower(app: Application) {
    private val wifi = app.getSystemService(WifiManager::class.java)
    private val connectivity = app.getSystemService(ConnectivityManager::class.java)
    private val power = app.getSystemService(PowerManager::class.java)
    private var lock: WifiManager.WifiLock? = null
    private var request: ConnectivityManager.NetworkCallback? = null
    val wifiHeld get() = lock?.isHeld == true
    val requested get() = request != null

    @Suppress("DEPRECATION")
    fun acquire(): String {
        if (!wifiHeld) {
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF
            try {
                lock = wifi?.createWifiLock(mode, "Mobile2TV:relay")?.apply {
                    setReferenceCounted(false)
                    acquire()
                }
            } catch (_: RuntimeException) {
                // Some devices restrict power controls. The relay still works without them.
            }
        }
        if (!requested) {
            // Keep Wi-Fi requested even when mobile data becomes the default. The original
            // Network remains the only route for the TV and source, regardless of callbacks.
            val callback = object : ConnectivityManager.NetworkCallback() {}
            val wifiOnly = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()
            try {
                connectivity.requestNetwork(wifiOnly, callback)
                request = callback
            } catch (_: RuntimeException) {
                // A denied request must not prevent casting or discard a successful lock.
            }
        }
        return when {
            !wifiHeld -> "Wi-Fi lock unavailable"
            !requested -> "Wi-Fi lock held, network request unavailable"
            else -> "Wi-Fi lock held"
        }
    }

    fun release() {
        request?.let { runCatching { connectivity.unregisterNetworkCallback(it) } }
        request = null
        lock?.let { runCatching { if (it.isHeld) it.release() } }
        lock = null
    }

    fun lossMessage(position: String?): String {
        val reason = when (runCatching { wifi?.wifiState }.getOrNull()) {
            WifiManager.WIFI_STATE_DISABLED, WifiManager.WIFI_STATE_DISABLING -> "Wi-Fi was turned off."
            WifiManager.WIFI_STATE_ENABLED -> "Wi-Fi is still on, but the casting network was lost."
            else -> "The phone lost the casting network."
        }
        val saver = if (power.isPowerSaveMode) " Battery Saver is on." else ""
        val time = position?.let { " Last TV position was $it." }.orEmpty()
        return "$reason$saver$time Connect to the TV’s network and tap Find TVs."
    }
}
