package com.quillwise.app.data.ai

import okhttp3.Dns
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.CompletionService
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

enum class IpFamily(val label: String) {
    IPV4("IPv4"),
    IPV6("IPv6"),
}

fun InetAddress.ipFamily(): IpFamily? = when (this) {
    is Inet4Address -> IpFamily.IPV4
    is Inet6Address -> IpFamily.IPV6
    else -> null
}

/**
 * RFC 8305-inspired dual-stack DNS resolver for OkHttp 4.12.
 *
 * When a mobile carrier returns both IPv6 and IPv4 addresses and IPv6 silently
 * drops TCP SYNs, standard OkHttp 4.12 stalls for the entire connectTimeout on
 * each dead IPv6 address. This resolver briefly races one IPv6 and one IPv4
 * TCP handshake, caches the winning family per host, interleaves fallbacks,
 * and allows callers to flip priority immediately after a connect failure.
 */
class SmartDualStackDns(
    private val systemLookup: (String) -> List<InetAddress> = Dns.SYSTEM::lookup,
    private val probeConnect: (InetAddress, Int, Int) -> Boolean = ::defaultTcpProbe,
    private val nanoClock: () -> Long = { System.nanoTime() },
    private val probePort: Int = 443,
    private val probeTimeoutMs: Int = 2_500,
    private val ipv6HeadStartMs: Long = 150L,
    private val cacheTtlNanos: Long = TimeUnit.MINUTES.toNanos(10),
) : Dns {

    private data class CachedPreference(
        val family: IpFamily,
        val expiresAtNanos: Long,
    )

    private val preferenceCache = ConcurrentHashMap<String, CachedPreference>()

    override fun lookup(hostname: String): List<InetAddress> {
        val addresses = systemLookup(hostname)
        if (addresses.size <= 1) return addresses

        val ipv4 = addresses.filterIsInstance<Inet4Address>()
        val ipv6 = addresses.filterIsInstance<Inet6Address>()
        if (ipv4.isEmpty() || ipv6.isEmpty()) {
            // Single-family network (IPv4-only or IPv6-only NAT64/DNS64): zero probe overhead.
            return addresses
        }
        if (addresses.any { it.isLoopbackAddress || it.isLinkLocalAddress }) {
            return addresses
        }

        val key = hostname.lowercase()
        val cached = preferenceCache[key]
        val now = nanoClock()
        if (cached != null && now < cached.expiresAtNanos) {
            return interleave(
                primary = if (cached.family == IpFamily.IPV4) ipv4 else ipv6,
                secondary = if (cached.family == IpFamily.IPV4) ipv6 else ipv4,
            )
        }

        val winner = raceFamilies(ipv6.first(), ipv4.first())
        return if (winner != null) {
            preferenceCache[key] = CachedPreference(winner, nanoClock() + cacheTtlNanos)
            interleave(
                primary = if (winner == IpFamily.IPV4) ipv4 else ipv6,
                secondary = if (winner == IpFamily.IPV4) ipv6 else ipv4,
            )
        } else {
            // If neither probe responded quickly, interleave IPv4 first so a subsequent
            // carrier recovery tries both families without stalling on multiple dead IPv6 IPs.
            interleave(primary = ipv4, secondary = ipv6)
        }
    }

    /**
     * Deprioritizes [failedFamily] for [hostname] and flips preference to the
     * alternate IP family for the next connection attempt.
     */
    fun markFamilyFailed(hostname: String, failedFamily: IpFamily?) {
        val key = hostname.lowercase()
        val current = failedFamily ?: preferenceCache[key]?.family
        val alternate = when (current) {
            IpFamily.IPV6 -> IpFamily.IPV4
            IpFamily.IPV4 -> IpFamily.IPV6
            null -> IpFamily.IPV4
        }
        preferenceCache[key] = CachedPreference(alternate, nanoClock() + cacheTtlNanos)
    }

    fun preferredFamilyFor(hostname: String): IpFamily? {
        val entry = preferenceCache[hostname.lowercase()] ?: return null
        return if (nanoClock() < entry.expiresAtNanos) entry.family else null
    }

    fun clearCache() {
        preferenceCache.clear()
    }

    private fun raceFamilies(ipv6Candidate: InetAddress, ipv4Candidate: InetAddress): IpFamily? {
        val service: CompletionService<IpFamily?> = ExecutorCompletionService(probeExecutor)
        val ipv6Future = service.submit {
            if (probeConnect(ipv6Candidate, probePort, probeTimeoutMs)) IpFamily.IPV6 else null
        }

        // Give IPv6 a brief RFC 8305 head start.
        val headStartResult = runCatching {
            service.poll(ipv6HeadStartMs, TimeUnit.MILLISECONDS)?.get()
        }.getOrNull()
        if (headStartResult != null) {
            return headStartResult
        }

        val ipv4Future = service.submit {
            if (probeConnect(ipv4Candidate, probePort, probeTimeoutMs)) IpFamily.IPV4 else null
        }

        val pendingCount = if (ipv6Future.isDone) 1 else 2
        val deadlineNanos = nanoClock() + TimeUnit.MILLISECONDS.toNanos(probeTimeoutMs.toLong() + 300L)
        for (i in 0 until pendingCount) {
            val remainingNanos = deadlineNanos - nanoClock()
            if (remainingNanos <= 0L) break
            val winner = runCatching {
                service.poll(remainingNanos, TimeUnit.NANOSECONDS)?.get()
            }.getOrNull()
            if (winner != null) {
                if (winner == IpFamily.IPV6) ipv4Future.cancel(true) else ipv6Future.cancel(true)
                return winner
            }
        }
        ipv6Future.cancel(true)
        ipv4Future.cancel(true)
        return null
    }

    companion object {
        private val probeExecutor = Executors.newCachedThreadPool { runnable ->
            Thread(runnable, "quillwise-dns-probe").apply { isDaemon = true }
        }

        internal fun interleave(
            primary: List<InetAddress>,
            secondary: List<InetAddress>,
        ): List<InetAddress> {
            val result = ArrayList<InetAddress>(primary.size + secondary.size)
            val max = maxOf(primary.size, secondary.size)
            for (i in 0 until max) {
                if (i < primary.size) result.add(primary[i])
                if (i < secondary.size) result.add(secondary[i])
            }
            return result
        }

        fun defaultTcpProbe(address: InetAddress, port: Int, timeoutMs: Int): Boolean {
            return runCatching {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(address, port), timeoutMs)
                    true
                }
            }.getOrDefault(false)
        }
    }
}
