package com.aras.client.util

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class BoundedInputTest {

    @Test
    fun `readBytes accepts a stream at or below the limit`() {
        val bytes = ByteArray(64) { it.toByte() }

        assertArrayEquals(bytes, BoundedInput.readBytes(ByteArrayInputStream(bytes), 64))
        assertArrayEquals(bytes, BoundedInput.readBytes(ByteArrayInputStream(bytes), 65))
    }

    @Test
    fun `readBytes rejects a stream one byte over the limit`() {
        val bytes = ByteArray(65) { it.toByte() }

        assertNull(BoundedInput.readBytes(ByteArrayInputStream(bytes), 64))
    }

    @Test
    fun `readText decodes utf8 and rejects oversized text`() {
        val text = "سلام config"
        val bytes = text.toByteArray(Charsets.UTF_8)

        assertEquals(text, BoundedInput.readText(ByteArrayInputStream(bytes), bytes.size))
        assertNull(BoundedInput.readText(ByteArrayInputStream(bytes), bytes.size - 1))
    }

    @Test
    fun `copyTo writes everything within the limit and reports true`() {
        val source = ByteArray(4096) { (it % 251).toByte() }
        val output = ByteArrayOutputStream()

        assertTrue(BoundedInput.copyTo(ByteArrayInputStream(source), output, source.size.toLong()))
        assertArrayEquals(source, output.toByteArray())
    }

    @Test
    fun `copyTo stops at the limit and reports false`() {
        val source = ByteArray(100) { 7 }
        val output = ByteArrayOutputStream()

        assertFalse(BoundedInput.copyTo(ByteArrayInputStream(source), output, 99))
        assertTrue(output.size() <= 99)
    }
}
