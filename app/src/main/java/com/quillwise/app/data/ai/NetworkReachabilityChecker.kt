package com.quillwise.app.data.ai

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URI

data class FamilyProbeResult(
    val status: String,
    val latencyMs: Long? = null,
    val reachable: Boolean = false,
)

data class NetworkCheckReport(
    val hostLabel: String,
    val transportLabel: String,
    val isValidated: Boolean,
    val isDataSaverOn: Boolean,
    val ipv4Result: FamilyProbeResult,
    val ipv6Result: FamilyProbeResult,
    val checkedAtEpochMs: Long = System.currentTimeMillis(),
)

/**
 * Performs a zero-quota local connectivity diagnostic without sending API keys,
 * user text, or HTTP requests. Inspects active network transport, Data Saver,
 * and separate IPv4 vs IPv6 TCP-443 reachability for the selected provider host.
 */
class NetworkReachabilityChecker(
    private val context: Context,
    private val resolver: (String) -> List<InetAddress> = { host -> InetAddress.getAllByName(host).toList() },
    private val tcpProbe: (InetAddress, Int, Int) -> FamilyProbeResult = ::defaultFamilyProbe,
) {
    suspend fun check(baseUrl: String): NetworkCheckReport = withContext(Dispatchers.IO) {
        val host = extractHost(baseUrl) ?: "generativelanguage.googleapis.com"
        val port = extractPort(baseUrl)
        val (transport, validated, dataSaverOn) = readAndroidNetworkState()

        val addresses = runCatching { resolver(host) }.getOrDefault(emptyList())
        val ipv4 = addresses.filterIsInstance<Inet4Address>().firstOrNull()
        val ipv6 = addresses.filterIsInstance<Inet6Address>().firstOrNull()

        val v4Result = if (addresses.isEmpty()) {
            FamilyProbeResult(status = "DNS failed", reachable = false)
        } else if (ipv4 == null) {
            FamilyProbeResult(status = "Not offered", reachable = false)
        } else {
            tcpProbe(ipv4, port, PROBE_TIMEOUT_MS)
        }

        val v6Result = if (addresses.isEmpty()) {
            FamilyProbeResult(status = "DNS failed", reachable = false)
        } else if (ipv6 == null) {
            FamilyProbeResult(status = "Not offered", reachable = false)
        } else {
            tcpProbe(ipv6, port, PROBE_TIMEOUT_MS)
        }

        NetworkCheckReport(
            hostLabel = host,
            transportLabel = transport,
            isValidated = validated,
            isDataSaverOn = dataSaverOn,
            ipv4Result = v4Result,
            ipv6Result = v6Result,
            checkedAtEpochMs = System.currentTimeMillis(),
        )
    }

    private fun readAndroidNetworkState(): Triple<String, Boolean, Boolean> {
        val cm = context.getSystemService(ConnectivityManager::class.java)
            ?: return Triple("Unknown", false, false)
        val activeNetwork = cm.activeNetwork
        val caps = activeNetwork?.let { cm.getNetworkCapabilities(it) }
        val transport = when {
            caps == null -> "Offline"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile data"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            else -> "Other"
        }
        val validated = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        val dataSaver = cm.restrictBackgroundStatus == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED
        return Triple(transport, validated, dataSaver)
    }

    companion object {
        private const val PROBE_TIMEOUT_MS = 4_000

        internal fun extractHost(baseUrl: String): String? = runCatching {
            val trimmed = baseUrl.trim()
            if (trimmed.isEmpty()) return null
            URI(trimmed).host?.takeIf { it.isNotBlank() }
        }.getOrNull()

        internal fun extractPort(baseUrl: String): Int = runCatching {
            val port = URI(baseUrl.trim()).port
            if (port > 0) port else 443
        }.getOrDefault(443)

        fun defaultFamilyProbe(address: InetAddress, port: Int, timeoutMs: Int): FamilyProbeResult {
            val start = System.nanoTime()
            return try {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(address, port), timeoutMs)
                }
                val elapsedMs = ((System.nanoTime() - start) / 1_000_000L).coerceAtLeast(1L)
                FamilyProbeResult(
                    status = "OK · ${formatElapsedSeconds(elapsedMs)}",
                    latencyMs = elapsedMs,
                    reachable = true,
                )
            } catch (_: SocketTimeoutException) {
                FamilyProbeResult(status = "Timed out", reachable = false)
            } catch (_: Exception) {
                FamilyProbeResult(status = "Unreachable", reachable = false)
            }
        }
    }
}
