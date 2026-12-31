package com.quillwise.app.data.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicInteger

class SmartDualStackDnsTest {

    private fun ipv4(a: Int, b: Int, c: Int, d: Int): Inet4Address =
        InetAddress.getByAddress(byteArrayOf(a.toByte(), b.toByte(), c.toByte(), d.toByte())) as Inet4Address

    private fun ipv6(lastByte: Int): Inet6Address =
        InetAddress.getByAddress(
            byteArrayOf(0x20, 0x01, 0x0d, 0xb8.toByte(), 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, lastByte.toByte())
        ) as Inet6Address

    @Test
    fun `selects IPv4 first and caches it when IPv6 probe fails`() {
        val v6 = ipv6(1)
        val v4 = ipv4(142, 250, 190, 10)
        val probeCalls = AtomicInteger(0)
        val dns = SmartDualStackDns(
            systemLookup = { listOf(v6, v4) },
            probeConnect = { addr, _, _ ->
                probeCalls.incrementAndGet()
                addr is Inet4Address
            },
            ipv6HeadStartMs = 20L,
        )

        val first = dns.lookup("generativelanguage.googleapis.com")
        assertEquals(listOf(v4, v6), first)
        assertEquals(IpFamily.IPV4, dns.preferredFamilyFor("generativelanguage.googleapis.com"))
        val callsAfterFirst = probeCalls.get()
        assertEquals(2, callsAfterFirst)

        // Second lookup should use the cache without probing again.
        val second = dns.lookup("generativelanguage.googleapis.com")
        assertEquals(listOf(v4, v6), second)
        assertEquals(callsAfterFirst, probeCalls.get())
    }

    @Test
    fun `selects IPv6 first when IPv6 probe succeeds within head start`() {
        val v6 = ipv6(2)
        val v4 = ipv4(142, 250, 190, 11)
        val probeCalls = AtomicInteger(0)
        val dns = SmartDualStackDns(
            systemLookup = { listOf(v4, v6) },
            probeConnect = { addr, _, _ ->
                probeCalls.incrementAndGet()
                addr is Inet6Address
            },
            ipv6HeadStartMs = 50L,
        )

        val result = dns.lookup("api.anthropic.com")
        assertEquals(listOf(v6, v4), result)
        assertEquals(IpFamily.IPV6, dns.preferredFamilyFor("api.anthropic.com"))
        assertEquals(1, probeCalls.get())
    }

    @Test
    fun `selects IPv6 first when IPv4 fails`() {
        val v6 = ipv6(3)
        val v4 = ipv4(142, 250, 190, 12)
        val dns = SmartDualStackDns(
            systemLookup = { listOf(v4, v6) },
            probeConnect = { addr, _, _ -> addr is Inet6Address },
            ipv6HeadStartMs = 10L,
        )

        val result = dns.lookup("api.openai.com")
        assertEquals(listOf(v6, v4), result)
        assertEquals(IpFamily.IPV6, dns.preferredFamilyFor("api.openai.com"))
    }

    @Test
    fun `skips probing on IPv6-only NAT64 DNS64 network`() {
        val v6a = ipv6(10)
        val v6b = ipv6(11)
        val probeCalls = AtomicInteger(0)
        val dns = SmartDualStackDns(
            systemLookup = { listOf(v6a, v6b) },
            probeConnect = { _, _, _ ->
                probeCalls.incrementAndGet()
                false
            },
        )

        assertEquals(listOf(v6a, v6b), dns.lookup("api.groq.com"))
        assertEquals(0, probeCalls.get())
    }

    @Test
    fun `skips probing on IPv4-only network`() {
        val v4a = ipv4(104, 18, 0, 1)
        val v4b = ipv4(104, 18, 0, 2)
        val probeCalls = AtomicInteger(0)
        val dns = SmartDualStackDns(
            systemLookup = { listOf(v4a, v4b) },
            probeConnect = { _, _, _ ->
                probeCalls.incrementAndGet()
                false
            },
        )

        assertEquals(listOf(v4a, v4b), dns.lookup("api.groq.com"))
        assertEquals(0, probeCalls.get())
    }

    @Test
    fun `interleave alternates primary and secondary addresses`() {
        val v4a = ipv4(1, 1, 1, 1)
        val v4b = ipv4(1, 1, 1, 2)
        val v4c = ipv4(1, 1, 1, 3)
        val v6a = ipv6(1)
        val v6b = ipv6(2)

        assertEquals(
            listOf(v4a, v6a, v4b, v6b, v4c),
            SmartDualStackDns.interleave(primary = listOf(v4a, v4b, v4c), secondary = listOf(v6a, v6b)),
        )
    }

    @Test
    fun `markFamilyFailed immediately flips cached preference and reorders lookup`() {
        val v6 = ipv6(20)
        val v4 = ipv4(142, 250, 190, 20)
        val probeCalls = AtomicInteger(0)
        val dns = SmartDualStackDns(
            systemLookup = { listOf(v6, v4) },
            probeConnect = { addr, _, _ ->
                probeCalls.incrementAndGet()
                addr is Inet6Address
            },
            ipv6HeadStartMs = 50L,
        )

        assertEquals(listOf(v6, v4), dns.lookup("generativelanguage.googleapis.com"))
        assertEquals(IpFamily.IPV6, dns.preferredFamilyFor("generativelanguage.googleapis.com"))

        dns.markFamilyFailed("generativelanguage.googleapis.com", IpFamily.IPV6)
        assertEquals(IpFamily.IPV4, dns.preferredFamilyFor("generativelanguage.googleapis.com"))

        val afterFlip = dns.lookup("generativelanguage.googleapis.com")
        assertEquals(listOf(v4, v6), afterFlip)
        // Still served from updated cache without extra probing.
        assertEquals(1, probeCalls.get())

        dns.clearCache()
        assertNull(dns.preferredFamilyFor("generativelanguage.googleapis.com"))
    }

    @Test
    fun `phase tracker records attempted IP families without leaking sensitive info`() {
        var now = 0L
        val tracker = PhaseTracker(nanoClock = { now })
        tracker.phase = RequestPhase.CONNECTING
        tracker.recordFamily(IpFamily.IPV6)
        tracker.recordFamily(IpFamily.IPV4)
        tracker.recordFamily(IpFamily.IPV6) // deduplicated, order preserved
        now = 6_200_000_000L

        val timeout = tracker.timeoutError(AiProviderType.GEMINI)
        assertEquals(RequestPhase.CONNECTING.label, timeout.stage)
        assertTrue(timeout.userMessage.contains("tried IPv6, IPv4"))
        assertTrue(timeout.userMessage.contains("connecting to server"))
        assertFalse(timeout.userMessage.contains("142.250"))
        assertFalse(timeout.userMessage.contains("2001:"))
    }

    @Test
    fun `network reachability checker extracts host and port cleanly`() {
        assertEquals(
            "generativelanguage.googleapis.com",
            NetworkReachabilityChecker.extractHost("https://generativelanguage.googleapis.com/v1/interactions"),
        )
        assertEquals(
            443,
            NetworkReachabilityChecker.extractPort("https://generativelanguage.googleapis.com/v1/interactions"),
        )
        assertEquals(
            "gateway.example.com",
            NetworkReachabilityChecker.extractHost("https://gateway.example.com:8443/v1"),
        )
        assertEquals(
            8443,
            NetworkReachabilityChecker.extractPort("https://gateway.example.com:8443/v1"),
        )
        assertNull(NetworkReachabilityChecker.extractHost("   "))
    }
}
