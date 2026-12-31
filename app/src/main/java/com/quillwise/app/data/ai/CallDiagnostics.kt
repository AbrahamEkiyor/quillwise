package com.quillwise.app.data.ai

import okhttp3.Call
import okhttp3.EventListener
import okhttp3.OkHttpClient
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.Collections

enum class RequestPhase(val label: String) {
    DNS_LOOKUP("DNS lookup"),
    CONNECTING("connecting to server"),
    TLS_HANDSHAKE("TLS handshake"),
    SENDING_REQUEST("sending request"),
    WAITING_FOR_HEADERS("waiting for response headers"),
    WAITING_FOR_FIRST_EVENT("waiting for first response chunk"),
    STREAMING("receiving stream"),
}

/**
 * Tracks the active network stage, elapsed duration, and IP families attempted
 * for a single HTTP call. Stores no API keys, headers, URLs, full IPs, or user text.
 */
class PhaseTracker(
    private val nanoClock: () -> Long = { System.nanoTime() },
) {
    private val startedAtNanos = nanoClock()
    private val families: MutableSet<IpFamily> = Collections.synchronizedSet(LinkedHashSet())

    @Volatile
    var phase: RequestPhase = RequestPhase.DNS_LOOKUP

    @Volatile
    var lastAttemptedFamily: IpFamily? = null
        private set

    fun recordFamily(family: IpFamily?) {
        if (family != null) {
            families.add(family)
            lastAttemptedFamily = family
        }
    }

    fun attemptedFamiliesSummary(): String? {
        val snapshot = synchronized(families) { families.toList() }
        return snapshot.takeIf { it.isNotEmpty() }?.joinToString(", ") { it.label }
    }

    fun elapsedMs(): Long = ((nanoClock() - startedAtNanos) / 1_000_000L).coerceAtLeast(0L)

    fun timeoutError(provider: AiProviderType): AiError.Timeout {
        val elapsedSec = formatElapsedSeconds(elapsedMs())
        val stage = phase.label
        val familyNote = attemptedFamiliesSummary()?.let { ", tried $it" }.orEmpty()
        val message = "Timed out during $stage after $elapsedSec (${provider.label}$familyNote). Check your connection and retry."
        return AiError.Timeout(
            stage = stage,
            elapsedMs = elapsedMs(),
            customMessage = message,
        )
    }

    fun networkError(provider: AiProviderType, isUnknownHost: Boolean): AiError.NetworkError {
        val stage = if (isUnknownHost) RequestPhase.DNS_LOOKUP.label else phase.label
        val familyNote = attemptedFamiliesSummary()?.let { ", tried $it" }.orEmpty()
        val message = if (isUnknownHost) {
            "Couldn't resolve ${provider.label}'s address. Check your internet connection or DNS."
        } else {
            "Unable to reach ${provider.label} ($stage$familyNote). Check your connection and try again."
        }
        return AiError.NetworkError(
            stage = stage,
            customMessage = message,
        )
    }
}

class PhaseEventListener(
    private val tracker: PhaseTracker,
) : EventListener() {
    override fun dnsStart(call: Call, domainName: String) {
        tracker.phase = RequestPhase.DNS_LOOKUP
    }

    override fun dnsEnd(call: Call, domainName: String, inetAddressList: List<InetAddress>) {
        tracker.phase = RequestPhase.CONNECTING
    }

    override fun connectStart(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy) {
        tracker.phase = RequestPhase.CONNECTING
        tracker.recordFamily(inetSocketAddress.address?.ipFamily())
    }

    override fun secureConnectStart(call: Call) {
        tracker.phase = RequestPhase.TLS_HANDSHAKE
    }

    override fun requestHeadersStart(call: Call) {
        tracker.phase = RequestPhase.SENDING_REQUEST
    }

    override fun requestHeadersEnd(call: Call, request: okhttp3.Request) {
        tracker.phase = RequestPhase.WAITING_FOR_HEADERS
    }

    override fun requestBodyEnd(call: Call, byteCount: Long) {
        tracker.phase = RequestPhase.WAITING_FOR_HEADERS
    }

    override fun responseHeadersEnd(call: Call, response: okhttp3.Response) {
        tracker.phase = RequestPhase.WAITING_FOR_FIRST_EVENT
    }

    override fun callFailed(call: Call, ioe: IOException) {
        // Keep last active phase and attempted IP families intact for diagnostics.
    }
}

fun OkHttpClient.safeEvictIdleConnections() {
    runCatching { connectionPool.evictAll() }
}
