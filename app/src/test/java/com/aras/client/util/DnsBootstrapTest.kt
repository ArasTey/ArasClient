package com.aras.client.util

import okhttp3.MediaType.Companion.toMediaType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.UnknownHostException

class DnsBootstrapTest {

    private fun noDoh(): ((String) -> DnsBootstrap.DohOutcome?)? = null

    @Test
    fun dohAnswerWinsEvenWhenSystemResolverAnswersFirst() {
        val result = DnsBootstrap.resolveHostWith(
            host = "proxy.example.test",
            preferIpv6 = false,
            systemResolver = {
                Thread.sleep(10)
                listOf("10.0.0.1") // simulated poisoned/hijacked system answer
            },
            dohResolver = {
                Thread.sleep(80)
                DnsBootstrap.DohOutcome(listOf("203.0.113.5"), "test-doh")
            },
            timing = DnsBootstrap.Timing(systemGraceMs = 400, systemBudgetMs = 800),
        )
        assertEquals(DnsBootstrap.Source.DOH, result.source)
        assertEquals(listOf("203.0.113.5"), result.ips)
        assertEquals("test-doh", result.provider)
    }

    @Test
    fun systemAnswerIsUsedOnlyAfterDohGraceExpires() {
        val start = System.nanoTime()
        val result = DnsBootstrap.resolveHostWith(
            host = "proxy.example.test",
            preferIpv6 = false,
            systemResolver = {
                Thread.sleep(5)
                listOf("198.51.100.2")
            },
            dohResolver = {
                Thread.sleep(450)
                DnsBootstrap.DohOutcome(listOf("203.0.113.9"), "slow-doh")
            },
            timing = DnsBootstrap.Timing(systemGraceMs = 90, systemBudgetMs = 700),
        )
        val elapsedMs = (System.nanoTime() - start) / 1_000_000
        assertEquals(DnsBootstrap.Source.SYSTEM, result.source)
        assertEquals(listOf("198.51.100.2"), result.ips)
        assertTrue("elapsed=$elapsedMs should wait for the DoH grace window", elapsedMs >= 85)
        assertTrue("elapsed=$elapsedMs should not wait for slow DoH", elapsedMs < 400)
    }

    @Test
    fun dohFailureFallsBackToSystemWithoutWaitingForGrace() {
        val start = System.nanoTime()
        val result = DnsBootstrap.resolveHostWith(
            host = "proxy.example.test",
            preferIpv6 = false,
            systemResolver = {
                Thread.sleep(60)
                listOf("198.51.100.3")
            },
            dohResolver = {
                Thread.sleep(10)
                null
            },
            timing = DnsBootstrap.Timing(systemGraceMs = 700, systemBudgetMs = 900),
        )
        val elapsedMs = (System.nanoTime() - start) / 1_000_000
        assertEquals(DnsBootstrap.Source.SYSTEM, result.source)
        assertEquals(listOf("198.51.100.3"), result.ips)
        assertTrue("elapsed=$elapsedMs should return as soon as system answers after DoH failure", elapsedMs < 450)
    }

    @Test
    fun dohIsUsedWhenSystemResolverFails() {
        val result = DnsBootstrap.resolveHostWith(
            host = "proxy.example.test",
            preferIpv6 = false,
            systemResolver = { throw UnknownHostException("hijacked") },
            dohResolver = {
                Thread.sleep(40)
                DnsBootstrap.DohOutcome(listOf("203.0.113.10"), "test-doh")
            },
            timing = DnsBootstrap.Timing(systemGraceMs = 50, systemBudgetMs = 700),
        )
        assertEquals(DnsBootstrap.Source.DOH, result.source)
        assertEquals(listOf("203.0.113.10"), result.ips)
    }

    @Test
    fun emptySystemResultDoesNotEndDohWait() {
        val result = DnsBootstrap.resolveHostWith(
            host = "proxy.example.test",
            preferIpv6 = false,
            systemResolver = {
                Thread.sleep(5)
                emptyList()
            },
            dohResolver = {
                Thread.sleep(120)
                DnsBootstrap.DohOutcome(listOf("203.0.113.11"), "test-doh")
            },
            timing = DnsBootstrap.Timing(systemGraceMs = 40, systemBudgetMs = 700),
        )
        assertEquals(DnsBootstrap.Source.DOH, result.source)
        assertEquals(listOf("203.0.113.11"), result.ips)
    }

    @Test
    fun bothResolversFailingReturnsNone() {
        val result = DnsBootstrap.resolveHostWith(
            host = "proxy.example.test",
            preferIpv6 = false,
            systemResolver = { throw UnknownHostException("nope") },
            dohResolver = { null },
            timing = DnsBootstrap.Timing(systemGraceMs = 50, systemBudgetMs = 300),
        )
        assertEquals(DnsBootstrap.Source.NONE, result.source)
        assertTrue(result.ips.isEmpty())
    }

    @Test
    fun failureDetailIncludesDohAndSystemReasons() {
        val result = DnsBootstrap.resolveHostWith(
            host = "proxy.example.test",
            preferIpv6 = false,
            systemResolver = { throw UnknownHostException("hijacked resolver") },
            dohResolver = {
                DnsBootstrap.DohOutcome(
                    emptyList(),
                    "",
                    detail = "cloudflare-dns.com: IOException: DOH HTTP status 503",
                )
            },
            timing = DnsBootstrap.Timing(systemGraceMs = 50, systemBudgetMs = 300),
        )
        assertEquals(DnsBootstrap.Source.NONE, result.source)
        assertTrue(result.detail.contains("DOH HTTP status 503"))
        assertTrue(result.detail.contains("UnknownHostException: hijacked resolver"))
    }

    @Test
    fun budgetExhaustionDetailNamesTheHangingResolverAndDohFailure() {
        val result = DnsBootstrap.resolveHostWith(
            host = "proxy.example.test",
            preferIpv6 = false,
            systemResolver = {
                Thread.sleep(1000)
                listOf("198.51.100.66")
            },
            dohResolver = {
                DnsBootstrap.DohOutcome(
                    emptyList(),
                    "",
                    detail = "dns.google: IOException: connection timed out",
                )
            },
            timing = DnsBootstrap.Timing(systemGraceMs = 20, systemBudgetMs = 120),
        )
        assertEquals(DnsBootstrap.Source.NONE, result.source)
        assertTrue(result.detail.contains("dns.google: IOException: connection timed out"))
        assertTrue(result.detail.contains("system: no answer within 120 ms"))
    }

    @Test
    fun hangingSystemResolverIsBoundedByBudget() {
        val start = System.nanoTime()
        val result = DnsBootstrap.resolveHostWith(
            host = "proxy.example.test",
            preferIpv6 = false,
            systemResolver = {
                Thread.sleep(2000)
                listOf("198.51.100.4")
            },
            dohResolver = { null },
            timing = DnsBootstrap.Timing(systemGraceMs = 50, systemBudgetMs = 200),
        )
        val elapsedMs = (System.nanoTime() - start) / 1_000_000
        assertEquals(DnsBootstrap.Source.NONE, result.source)
        assertTrue(result.ips.isEmpty())
        assertTrue("elapsed=$elapsedMs should be bounded by the 200ms system budget", elapsedMs < 1200)
    }

    @Test
    fun systemResolverPathStillWorksWithoutDoh() {
        val result = DnsBootstrap.resolveHostWith(
            host = "proxy.example.test",
            preferIpv6 = false,
            systemResolver = { listOf("198.51.100.5") },
            dohResolver = noDoh(),
            timing = DnsBootstrap.Timing(systemGraceMs = 50, systemBudgetMs = 500),
        )
        assertEquals(DnsBootstrap.Source.SYSTEM, result.source)
        assertEquals(listOf("198.51.100.5"), result.ips)
    }

    @Test
    fun orderAddressesDeduplicatesAndPutsPreferredFamilyFirst() {
        val addresses = listOf("198.51.100.1", "2001:db8::1", "198.51.100.1", "2001:db8::2", "  ", "")
        assertEquals(
            listOf("198.51.100.1", "2001:db8::1", "2001:db8::2"),
            DnsBootstrap.orderAddresses(addresses, preferIpv6 = false),
        )
        assertEquals(
            listOf("2001:db8::1", "2001:db8::2", "198.51.100.1"),
            DnsBootstrap.orderAddresses(addresses, preferIpv6 = true),
        )
    }

    @Test
    fun ipLiteralsAreDetectedAndNeverResolved() {
        assertTrue(DnsBootstrap.isIpLiteral("1.1.1.1"))
        assertTrue(DnsBootstrap.isIpLiteral("2001:db8::1"))
        assertTrue(DnsBootstrap.isIpLiteral("::1"))
        assertFalse(DnsBootstrap.isIpLiteral("example.com"))
        assertFalse(DnsBootstrap.isIpLiteral("1.1.1"))
        assertFalse(DnsBootstrap.isIpLiteral("999.1.1.1"))
        assertFalse(DnsBootstrap.isIpLiteral("proxy.example.test"))

        val literal = DnsBootstrap.resolveHost("1.1.1.1", preferIpv6 = false)
        assertEquals(DnsBootstrap.Source.LITERAL, literal.source)
        assertTrue(literal.ips.isEmpty())

        val v6 = DnsBootstrap.resolveHost("[2606:4700:4700::1111]", preferIpv6 = false)
        assertEquals(DnsBootstrap.Source.LITERAL, v6.source)

        val invalid = DnsBootstrap.resolveHost("bad host name", preferIpv6 = false)
        assertEquals(DnsBootstrap.Source.NONE, invalid.source)
    }

    @Test
    fun validateHttpResponseAcceptsOnlySuccessfulDnsMessage() {
        val message = DnsTestMessages.response(answers = listOf(DnsTestMessages.aRecord("203.0.113.7")))
        // 2xx + application/dns-message (+ optional parameters) is the only accepted shape.
        assertEquals(
            message.size,
            DnsBootstrap.validateHttpResponse(200, "application/dns-message", message).size,
        )
        assertEquals(
            message.size,
            DnsBootstrap.validateHttpResponse(200, "Application/DNS-Message; charset=binary", message).size,
        )

        assertThrows(IOException::class.java) {
            DnsBootstrap.validateHttpResponse(503, "application/dns-message", message)
        }
        assertThrows(IOException::class.java) {
            DnsBootstrap.validateHttpResponse(302, "application/dns-message", message)
        }
        assertThrows(IOException::class.java) {
            DnsBootstrap.validateHttpResponse(200, "text/html", "<html>login</html>".toByteArray())
        }
        assertThrows(IOException::class.java) {
            DnsBootstrap.validateHttpResponse(200, null, message)
        }
        assertThrows(IOException::class.java) {
            DnsBootstrap.validateHttpResponse(200, "application/dns-message", ByteArray(0))
        }
        assertThrows(IOException::class.java) {
            DnsBootstrap.validateHttpResponse(200, "application/dns-message", null)
        }
        val tooBig = ByteArray(DnsWire.MAX_MESSAGE_BYTES + 1)
        assertThrows(IOException::class.java) {
            DnsBootstrap.validateHttpResponse(200, "application/dns-message", tooBig)
        }
    }

    @Test
    fun queryProviderAcceptsOnlyValidatedARecordsAndAAAARecords() {
        val provider = DnsBootstrap.DEFAULT_PROVIDERS.first()
        val v6 = ByteArray(16).also {
            it[0] = 0x20; it[1] = 0x01; it[2] = 0x0d; it[3] = 0xb8.toByte()
            it[15] = 0x07
        }
        val transport = object : DnsBootstrap.DohTransport {
            override fun post(provider: DnsBootstrap.DohProvider, body: ByteArray): ByteArray {
                // The query type sits right before QCLASS IN in our one-question query.
                val type = ((body[body.size - 4].toInt() and 0xFF) shl 8) or (body[body.size - 3].toInt() and 0xFF)
                return if (type == DnsWire.TYPE_A) {
                    DnsTestMessages.response(
                        questions = listOf(DnsTestMessages.question("proxy.example.test", DnsWire.TYPE_A)),
                        answers = listOf(DnsTestMessages.aRecord("203.0.113.7", name = "proxy.example.test")),
                    )
                } else {
                    DnsTestMessages.response(
                        questions = listOf(DnsTestMessages.question("proxy.example.test", DnsWire.TYPE_AAAA)),
                        answers = listOf(DnsTestMessages.aaaaRecord(v6, name = "proxy.example.test")),
                    )
                }
            }
        }
        val answer = DnsBootstrap.queryProvider(provider, "proxy.example.test", transport)
        assertEquals(setOf("203.0.113.7", "2001:db8:0:0:0:0:0:7"), answer.ips.toSet())
        assertEquals(60L, answer.ttlSeconds)
    }

    @Test
    fun queryProviderRejectsHtmlMismatchedAndErrorRcodeBodies() {
        val provider = DnsBootstrap.DEFAULT_PROVIDERS.first()
        val transports = listOf(
            // HTTP-level body that is not DNS wire data at all.
            object : DnsBootstrap.DohTransport {
                override fun post(provider: DnsBootstrap.DohProvider, body: ByteArray) =
                    "<html>blocked</html>".toByteArray()
            },
            // Answer for a different question/owner than the one asked.
            object : DnsBootstrap.DohTransport {
                override fun post(provider: DnsBootstrap.DohProvider, body: ByteArray): ByteArray {
                    val type = ((body[body.size - 4].toInt() and 0xFF) shl 8) or (body[body.size - 3].toInt() and 0xFF)
                    return DnsTestMessages.response(
                        questions = listOf(DnsTestMessages.question("other.example.test", type)),
                        answers = listOf(DnsTestMessages.aRecord("198.51.100.99", name = "other.example.test")),
                    )
                }
            },
            // Valid DNS message but SERVFAIL RCODE.
            object : DnsBootstrap.DohTransport {
                override fun post(provider: DnsBootstrap.DohProvider, body: ByteArray): ByteArray {
                    val type = ((body[body.size - 4].toInt() and 0xFF) shl 8) or (body[body.size - 3].toInt() and 0xFF)
                    return DnsTestMessages.response(
                        flags = 0x8182,
                        questions = listOf(DnsTestMessages.question("proxy.example.test", type)),
                    )
                }
            },
            // Both families answer NODATA (question matches, no answers).
            object : DnsBootstrap.DohTransport {
                override fun post(provider: DnsBootstrap.DohProvider, body: ByteArray): ByteArray {
                    val type = ((body[body.size - 4].toInt() and 0xFF) shl 8) or (body[body.size - 3].toInt() and 0xFF)
                    return DnsTestMessages.response(
                        questions = listOf(DnsTestMessages.question("proxy.example.test", type)),
                    )
                }
            },
        )
        for (transport in transports) {
            val answer = DnsBootstrap.queryProvider(provider, "proxy.example.test", transport)
            assertTrue("unexpected addresses ${answer.ips}", answer.ips.isEmpty())
            assertTrue("failure should carry a diagnostic detail", answer.detail.isNotBlank())
        }
    }

    @Test
    fun fixedDnsClientMapsOnlyConfiguredHostsAndForbidsRedirects() {
        val client = DnsBootstrap.createDohClient(DnsBootstrap.DEFAULT_PROVIDERS, 1000)
        val addresses = client.dns.lookup("cloudflare-dns.com")
        assertEquals(
            listOf("1.1.1.1", "1.0.0.1", "2606:4700:4700::1111", "2606:4700:4700::1001")
                .map { InetAddress.getByName(it).address.toList() },
            addresses.map { it.address.toList() },
        )
        assertEquals(
            listOf("8.8.8.8", "8.8.4.4", "2001:4860:4860::8888", "2001:4860:4860::8844")
                .map { InetAddress.getByName(it).address.toList() },
            client.dns.lookup("DNS.GOOGLE").map { it.address.toList() },
        )
        // The client must never be able to resolve a provider host through system DNS.
        assertThrows(UnknownHostException::class.java) {
            client.dns.lookup("example.com")
        }
        assertNotNull(client)
        assertFalse(client.followRedirects)
        assertFalse(client.followSslRedirects)
        // OkHttp offers h2 first via ALPN; HTTP/1.1 remains as its mandatory fallback entry.
        assertEquals(listOf(okhttp3.Protocol.HTTP_2, okhttp3.Protocol.HTTP_1_1), client.protocols)
    }

    @Test
    fun dohAnswerIsCachedForItsTtlUntilExplicitInvalidation() {
        DnsBootstrap.clearCache()
        try {
            val provider = DnsBootstrap.DEFAULT_PROVIDERS.first()
            val calls = java.util.concurrent.atomic.AtomicInteger(0)
            // Every provider queries A and AAAA concurrently; hold all six exchanges at
            // the barrier so the snapshot after the first resolve cannot race a straggler.
            val allProvidersStarted = java.util.concurrent.CyclicBarrier(
                DnsBootstrap.DEFAULT_PROVIDERS.size * 2,
            )
            val transport = object : DnsBootstrap.DohTransport {
                override fun post(provider: DnsBootstrap.DohProvider, body: ByteArray): ByteArray {
                    calls.incrementAndGet()
                    allProvidersStarted.await(5, java.util.concurrent.TimeUnit.SECONDS)
                    val type = ((body[body.size - 4].toInt() and 0xFF) shl 8) or (body[body.size - 3].toInt() and 0xFF)
                    return if (type == DnsWire.TYPE_A) {
                        DnsTestMessages.response(
                            questions = listOf(DnsTestMessages.question("cache-test.example.test", DnsWire.TYPE_A)),
                            answers = listOf(DnsTestMessages.aRecord("203.0.113.20", ttl = 60, name = "cache-test.example.test")),
                        )
                    } else {
                        DnsTestMessages.response(
                            questions = listOf(DnsTestMessages.question("cache-test.example.test", DnsWire.TYPE_AAAA)),
                        )
                    }
                }
            }
            val timings = DnsBootstrap.Timing(systemGraceMs = 300, systemBudgetMs = 500)
            val first = DnsBootstrap.resolveHostWithTransport(
                host = "cache-test.example.test",
                preferIpv6 = false,
                transport = transport,
                systemResolver = { listOf("10.9.9.9") },
                timing = timings,
            )
            assertEquals(DnsBootstrap.Source.DOH, first.source)
            assertEquals(listOf("203.0.113.20"), first.ips)
            val callsAfterFirst = calls.get()
            assertTrue(callsAfterFirst >= 2)

            val second = DnsBootstrap.resolveHostWithTransport(
                host = "cache-test.example.test",
                preferIpv6 = false,
                transport = transport,
                systemResolver = { listOf("10.9.9.10") },
                timing = timings,
            )
            assertEquals(DnsBootstrap.Source.DOH, second.source)
            assertEquals(listOf("203.0.113.20"), second.ips)
            assertEquals("cached answer must not repeat the DoH exchange", callsAfterFirst, calls.get())

            DnsBootstrap.clearCache()
            val third = DnsBootstrap.resolveHostWithTransport(
                host = "cache-test.example.test",
                preferIpv6 = false,
                transport = transport,
                systemResolver = { listOf("10.9.9.11") },
                timing = timings,
            )
            assertEquals(DnsBootstrap.Source.DOH, third.source)
            assertTrue("cleared cache must resolve again", calls.get() > callsAfterFirst)
            assertNotNull(provider)
        } finally {
            DnsBootstrap.clearCache()
        }
    }

    private fun dohClient(body: okhttp3.ResponseBody): okhttp3.OkHttpClient =
        okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
            okhttp3.Response.Builder()
                .request(chain.request())
                .protocol(okhttp3.Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .header("Content-Type", "application/dns-message")
                .body(body)
                .build()
        }.build()

    private fun streamingBody(buffer: okio.Buffer, declaredLength: Long) = object : okhttp3.ResponseBody() {
        override fun contentType() = "application/dns-message".toMediaType()
        override fun contentLength(): Long = declaredLength
        override fun source(): okio.BufferedSource = buffer
    }

    @Test
    fun okHttpDohTransportReadsAValidatedDnsMessage() {
        val message = DnsTestMessages.response(answers = listOf(DnsTestMessages.aRecord("203.0.113.7")))
        val body = streamingBody(okio.Buffer().write(message), message.size.toLong())
        val transport = DnsBootstrap.OkHttpDohTransport(dohClient(body))

        val answer = transport.post(DnsBootstrap.DEFAULT_PROVIDERS.first(), byteArrayOf(0, 0))

        assertEquals(message.size, answer.size)
    }

    @Test
    fun okHttpDohTransportStopsReadingAnOversizedStreamingBodyAtTheWireLimit() {
        val payload = okio.Buffer().write(ByteArray(DnsWire.MAX_MESSAGE_BYTES * 3))
        val body = streamingBody(payload, declaredLength = -1L)
        val transport = DnsBootstrap.OkHttpDohTransport(dohClient(body))

        assertThrows(IOException::class.java) {
            transport.post(DnsBootstrap.DEFAULT_PROVIDERS.first(), byteArrayOf(0, 0))
        }
        assertTrue(
            "reply must be cut off at the wire limit instead of buffered whole",
            payload.size >= DnsWire.MAX_MESSAGE_BYTES * 3L - DnsWire.MAX_MESSAGE_BYTES - 1L,
        )
    }

    @Test
    fun okHttpDohTransportRefusesADeclaredOversizedBodyWithoutReadingIt() {
        val payload = okio.Buffer().write(ByteArray(DnsWire.MAX_MESSAGE_BYTES * 2))
        val before = payload.size
        val body = streamingBody(payload, declaredLength = before)
        val transport = DnsBootstrap.OkHttpDohTransport(dohClient(body))

        assertThrows(IOException::class.java) {
            transport.post(DnsBootstrap.DEFAULT_PROVIDERS.first(), byteArrayOf(0, 0))
        }
        assertEquals(before, payload.size)
    }

    @Test
    fun ipLiteralAndHostnameNormalizationHelpers() {
        assertEquals("proxy.example.test", DnsWire.normalizeName(" Proxy.Example.Test. "))
        val a = InetAddress.getByAddress(byteArrayOf(0, 0, 0, 0))
        assertFalse(DnsWire.isUsableUnicast(a))
        val ok = InetAddress.getByAddress(byteArrayOf(203.toByte(), 0, 113, 7))
        assertTrue(DnsWire.isUsableUnicast(ok))
        assertNull(null as String?)
    }
}
