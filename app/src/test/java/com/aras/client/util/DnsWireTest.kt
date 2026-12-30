package com.aras.client.util

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class DnsWireTest {

    private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    @Test
    fun buildQueryA_usesIdZeroRdAndWireQuestion() {
        val query = DnsWire.buildQuery("Example.COM.", DnsWire.TYPE_A)
        // ID=0, flags=RD, QDCOUNT=1, AN/NS/AR=0, example.com., A, IN
        assertEquals(
            "000001000001000000000000" +
                "076578616d706c6503636f6d00" +
                "00010001",
            hex(query)
        )
    }

    @Test
    fun buildQueryAAAA_encodesType28AndPunycodesUnicodeHost() {
        val query = DnsWire.buildQuery("例子.测试", DnsWire.TYPE_AAAA)
        val questionStart = 12
        val expectedName = DnsTestMessages.name("xn--fsqu00a.xn--0zwm56d")
        assertArrayEquals(expectedName, query.copyOfRange(questionStart, questionStart + expectedName.size))
        assertEquals(28, ((query[query.size - 4].toInt() and 0xFF) shl 8) or (query[query.size - 3].toInt() and 0xFF))
        assertEquals(1, ((query[query.size - 2].toInt() and 0xFF) shl 8) or (query[query.size - 1].toInt() and 0xFF))
    }

    @Test
    fun parseResponse_acceptsMatchingARecord() {
        val msg = DnsTestMessages.response(
            answers = listOf(DnsTestMessages.aRecord("203.0.113.7", ttl = 60)),
        )
        val answer = DnsWire.parseAddressResponse(msg, "example.com", DnsWire.TYPE_A)
        assertEquals(listOf("203.0.113.7"), answer.addresses)
        assertEquals(60L, answer.ttlSeconds)
    }

    @Test
    fun parseResponse_acceptsCompressedOwnerNamesAndMinimumTtl() {
        val msg = DnsTestMessages.response(
            answers = listOf(
                DnsTestMessages.rrWithPointerName(
                    DnsTestMessages.QUESTION_NAME_OFFSET,
                    DnsWire.TYPE_A,
                    ttl = 300,
                    rdata = byteArrayOf(198.toByte(), 51, 100, 5),
                ),
                DnsTestMessages.rrWithPointerName(
                    DnsTestMessages.QUESTION_NAME_OFFSET,
                    DnsWire.TYPE_A,
                    ttl = 45,
                    rdata = byteArrayOf(198.toByte(), 51, 100, 6),
                ),
            ),
        )
        val answer = DnsWire.parseAddressResponse(msg, "EXAMPLE.com.", DnsWire.TYPE_A)
        assertEquals(listOf("198.51.100.5", "198.51.100.6"), answer.addresses)
        assertEquals(45L, answer.ttlSeconds)
    }

    @Test
    fun parseResponse_acceptsMatchingAAAARecord() {
        val v6 = ByteArray(16).also {
            it[0] = 0x20; it[1] = 0x01; it[2] = 0x0d; it[3] = 0xb8.toByte()
            it[15] = 0x07
        }
        val msg = DnsTestMessages.response(
            questions = listOf(DnsTestMessages.question("example.com", DnsWire.TYPE_AAAA)),
            answers = listOf(DnsTestMessages.aaaaRecord(v6, ttl = 120)),
        )
        val answer = DnsWire.parseAddressResponse(msg, "example.com", DnsWire.TYPE_AAAA)
        assertEquals(listOf("2001:db8:0:0:0:0:0:7"), answer.addresses)
        assertEquals(120L, answer.ttlSeconds)
    }

    @Test
    fun parseResponse_followsCnameChainWithinAnswerSection() {
        val msg = DnsTestMessages.response(
            answers = listOf(
                DnsTestMessages.cnameRecord("example.com", "edge.example.net", ttl = 30),
                DnsTestMessages.aRecord("192.0.2.10", ttl = 90, name = "edge.example.net"),
                // Unrelated owner record must be ignored, not returned.
                DnsTestMessages.aRecord("192.0.2.99", ttl = 90, name = "other.example.net"),
            ),
        )
        val answer = DnsWire.parseAddressResponse(msg, "example.com", DnsWire.TYPE_A)
        assertEquals(listOf("192.0.2.10"), answer.addresses)
        assertEquals(90L, answer.ttlSeconds)
    }

    @Test
    fun parseResponse_acceptsAddressRecordListedBeforeCname() {
        val msg = DnsTestMessages.response(
            answers = listOf(
                DnsTestMessages.aRecord("192.0.2.51", ttl = 45, name = "edge.example.net"),
                DnsTestMessages.cnameRecord("example.com", "edge.example.net", ttl = 30),
            ),
        )
        val answer = DnsWire.parseAddressResponse(msg, "example.com", DnsWire.TYPE_A)
        assertEquals(listOf("192.0.2.51"), answer.addresses)
        assertEquals(45L, answer.ttlSeconds)
    }

    @Test
    fun parseResponse_rejectsCnameLoop() {
        val msg = DnsTestMessages.response(
            answers = listOf(
                DnsTestMessages.cnameRecord("example.com", "edge.example.net"),
                DnsTestMessages.cnameRecord("edge.example.net", "example.com"),
                DnsTestMessages.aRecord("192.0.2.52", name = "example.com"),
            ),
        )
        val error = assertThrows(DnsWire.InvalidMessageException::class.java) {
            DnsWire.parseAddressResponse(msg, "example.com", DnsWire.TYPE_A)
        }
        assertTrue(error.message!!.contains("loop"))
    }

    @Test
    fun parseResponse_rejectsWrongAnswerOwnerName() {
        // The core's existing parser accepts any A record in the answer section; the
        // bootstrap parser must not.
        val msg = DnsTestMessages.response(
            answers = listOf(DnsTestMessages.aRecord("198.51.100.99", name = "different.example")),
        )
        val error = assertThrows(DnsWire.InvalidMessageException::class.java) {
            DnsWire.parseAddressResponse(msg, "example.com", DnsWire.TYPE_A)
        }
        assertTrue(error.message!!.contains("no matching"))
    }

    @Test
    fun parseResponse_rejectsWrongQuestionName() {
        val msg = DnsTestMessages.response(
            questions = listOf(DnsTestMessages.question("different.example", DnsWire.TYPE_A)),
            answers = listOf(DnsTestMessages.aRecord("203.0.113.7", name = "different.example")),
        )
        val error = assertThrows(DnsWire.InvalidMessageException::class.java) {
            DnsWire.parseAddressResponse(msg, "example.com", DnsWire.TYPE_A)
        }
        assertTrue(error.message!!.contains("does not match"))
    }

    @Test
    fun parseResponse_rejectsWrongQuestionType() {
        val msg = DnsTestMessages.response(
            questions = listOf(DnsTestMessages.question("example.com", DnsWire.TYPE_AAAA)),
            answers = listOf(DnsTestMessages.aRecord("203.0.113.7")),
        )
        assertThrows(DnsWire.InvalidMessageException::class.java) {
            DnsWire.parseAddressResponse(msg, "example.com", DnsWire.TYPE_A)
        }
    }

    @Test
    fun parseResponse_rejectsMissingQuestion() {
        val msg = DnsTestMessages.response(
            questions = emptyList(),
            answers = listOf(DnsTestMessages.aRecord("203.0.113.7")),
        )
        assertThrows(DnsWire.InvalidMessageException::class.java) {
            DnsWire.parseAddressResponse(msg, "example.com", DnsWire.TYPE_A)
        }
    }

    @Test
    fun parseResponse_rejectsNonZeroId() {
        val msg = DnsTestMessages.response(
            id = 0x1234,
            answers = listOf(DnsTestMessages.aRecord("203.0.113.7")),
        )
        val error = assertThrows(DnsWire.InvalidMessageException::class.java) {
            DnsWire.parseAddressResponse(msg, "example.com", DnsWire.TYPE_A)
        }
        assertTrue(error.message!!.contains("ID"))
    }

    @Test
    fun parseResponse_rejectsQueryEchoQrZero() {
        val msg = DnsTestMessages.response(
            flags = 0x0100,
            answers = listOf(DnsTestMessages.aRecord("203.0.113.7")),
        )
        assertThrows(DnsWire.InvalidMessageException::class.java) {
            DnsWire.parseAddressResponse(msg, "example.com", DnsWire.TYPE_A)
        }
    }

    @Test
    fun parseResponse_rejectsTruncatedFlag() {
        val msg = DnsTestMessages.response(
            flags = 0x8380,
            answers = listOf(DnsTestMessages.aRecord("203.0.113.7")),
        )
        assertThrows(DnsWire.InvalidMessageException::class.java) {
            DnsWire.parseAddressResponse(msg, "example.com", DnsWire.TYPE_A)
        }
    }

    @Test
    fun parseResponse_rejectsErrorRcodes() {
        for (rcode in listOf(1, 2, 3, 5)) {
            val msg = DnsTestMessages.response(
                flags = 0x8180 or rcode,
                answers = emptyList(),
            )
            assertThrows(DnsWire.InvalidMessageException::class.java) {
                DnsWire.parseAddressResponse(msg, "example.com", DnsWire.TYPE_A)
            }
        }
    }

    @Test
    fun parseResponse_rejectsUnicastInvalidAddresses() {
        val zero = DnsTestMessages.response(
            answers = listOf(DnsTestMessages.aRecord("0.0.0.0")),
        )
        assertThrows(DnsWire.InvalidMessageException::class.java) {
            DnsWire.parseAddressResponse(zero, "example.com", DnsWire.TYPE_A)
        }
        val loopback = DnsTestMessages.response(
            answers = listOf(DnsTestMessages.aRecord("127.0.0.1")),
        )
        assertThrows(DnsWire.InvalidMessageException::class.java) {
            DnsWire.parseAddressResponse(loopback, "example.com", DnsWire.TYPE_A)
        }
    }

    @Test
    fun parseResponse_rejectsWrongRdataLength() {
        val msg = DnsTestMessages.response(
            answers = listOf(
                DnsTestMessages.rr(
                    "example.com",
                    DnsWire.TYPE_A,
                    60,
                    ByteArray(16) { 1 },
                )
            ),
        )
        assertThrows(DnsWire.InvalidMessageException::class.java) {
            DnsWire.parseAddressResponse(msg, "example.com", DnsWire.TYPE_A)
        }
    }

    @Test
    fun parseResponse_rejectsTruncatedMessageWithoutHanging() {
        val full = DnsTestMessages.response(
            answers = listOf(DnsTestMessages.aRecord("203.0.113.7")),
        )
        for (cut in 1 until full.size) {
            assertThrows(DnsWire.InvalidMessageException::class.java) {
                DnsWire.parseAddressResponse(full.copyOf(cut), "example.com", DnsWire.TYPE_A)
            }
        }
    }

    @Test
    fun parseResponse_rejectsCompressionPointerLoop() {
        // Answer owner points back to itself (offset 12 + question length), creating a loop.
        val question = DnsTestMessages.question("example.com", DnsWire.TYPE_A)
        val answerOffset = 12 + question.size
        val out = java.io.ByteArrayOutputStream()
        out.write(
            DnsTestMessages.response(
                questions = listOf(question),
                overrideAnswerCount = 1,
            )
        )
        // Owner name: pointer to itself.
        out.write(0xC0 or ((answerOffset ushr 8) and 0x3F))
        out.write(answerOffset and 0xFF)
        // type A, class IN, ttl 60, rdlen 4, 203.0.113.7
        out.write(byteArrayOf(0, 1, 0, 1, 0, 0, 0, 60, 0, 4, 203.toByte(), 0, 113, 7))
        val error = assertThrows(DnsWire.InvalidMessageException::class.java) {
            DnsWire.parseAddressResponse(out.toByteArray(), "example.com", DnsWire.TYPE_A)
        }
        assertTrue(error.message!!.contains("loop"))
    }

    @Test
    fun parseResponse_keepsLargeTtlAsUnsignedLong() {
        val msg = DnsTestMessages.response(
            answers = listOf(
                DnsTestMessages.rr(
                    "example.com",
                    DnsWire.TYPE_A,
                    0xFFFFFFFFL,
                    byteArrayOf(203.toByte(), 0, 113, 7),
                )
            ),
        )
        val answer = DnsWire.parseAddressResponse(msg, "example.com", DnsWire.TYPE_A)
        assertEquals(4294967295L, answer.ttlSeconds)
    }
}
