package app.halo

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class WledDevice(val name: String, val host: String, val leds: Int)

object Wled {
    /** Name and LED count of the controller at [host], or null if it doesn't answer as WLED. */
    suspend fun info(host: String): WledDevice? = withContext(Dispatchers.IO) {
        runCatching {
            val c = URL("http://$host/json/info").openConnection() as HttpURLConnection
            c.connectTimeout = 2000
            c.readTimeout = 2000
            val json = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
            WledDevice(json.optString("name", "WLED"), host, json.getJSONObject("leds").getInt("count"))
        }.getOrNull()
    }

    /** Controllers announced on the network (mDNS _wled._tcp), as they are found. */
    fun discover(context: Context): Flow<WledDevice> = callbackFlow {
        val nsd = context.getSystemService(NsdManager::class.java)
        val scope = this
        val listener = object : NsdManager.DiscoveryListener {
            @Suppress("DEPRECATION") // the replacement needs Android 14
            override fun onServiceFound(service: NsdServiceInfo) {
                nsd.resolveService(service, object : NsdManager.ResolveListener {
                    override fun onServiceResolved(resolved: NsdServiceInfo) {
                        val host = resolved.host?.hostAddress ?: return
                        scope.launch(Dispatchers.IO) { Wled.info(host)?.let { trySend(it) } }
                    }
                    override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {}
                })
            }
            override fun onServiceLost(service: NsdServiceInfo) {}
            override fun onDiscoveryStarted(type: String) {}
            override fun onDiscoveryStopped(type: String) {}
            override fun onStartDiscoveryFailed(type: String, code: Int) { close() }
            override fun onStopDiscoveryFailed(type: String, code: Int) {}
        }
        nsd.discoverServices("_wled._tcp", NsdManager.PROTOCOL_DNS_SD, listener)
        awaitClose { runCatching { nsd.stopServiceDiscovery(listener) } }
    }
}
