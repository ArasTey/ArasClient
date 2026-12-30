package com.aras.client.util

import android.util.Log
import com.aras.client.core.TestSettings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.MockedStatic
import org.mockito.Mockito.mockStatic
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ZipUtilTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var mockLog: MockedStatic<Log>

    @Before
    fun setUp() {
        mockLog = mockStatic(Log::class.java)
        TestSettings.install()
    }

    @After
    fun tearDown() {
        mockLog.close()
    }

    private fun createZip(file: File, entries: List<Pair<String, ByteArray>>): File {
        ZipOutputStream(file.outputStream()).use { zos ->
            entries.forEach { (name, bytes) ->
                zos.putNextEntry(ZipEntry(name))
                if (bytes.isNotEmpty()) zos.write(bytes)
                zos.closeEntry()
            }
        }
        return file
    }

    @Test
    fun `zip then unzip restores every top-level file`() {
        val source = tempFolder.newFolder("source")
        File(source, "b.json").writeText("{\"b\":2}")
        File(source, "a.txt").writeText("alpha")
        val archive = File(tempFolder.root, "backup.zip")

        assertTrue(ZipUtil.zipFromFolder(source.absolutePath, archive.absolutePath))

        val restored = File(tempFolder.root, "restored")
        assertTrue(ZipUtil.unzipToFolder(archive, restored.absolutePath))
        assertEquals("alpha", File(restored, "a.txt").readText())
        assertEquals("{\"b\":2}", File(restored, "b.json").readText())
    }

    @Test
    fun `unzip creates nested directories and their parent folders`() {
        val archive = createZip(
            File(tempFolder.root, "nested.zip"),
            listOf(
                "dir/" to ByteArray(0),
                "dir/inner/value.txt" to "nested".toByteArray(),
                "other/deep/file.txt" to "deep".toByteArray(),
            )
        )
        val dest = File(tempFolder.root, "dest")

        assertTrue(ZipUtil.unzipToFolder(archive, dest.absolutePath))
        assertTrue(File(dest, "dir").isDirectory)
        assertEquals("nested", File(dest, "dir/inner/value.txt").readText())
        assertEquals("deep", File(dest, "other/deep/file.txt").readText())
    }

    @Test
    fun `unzip refuses entries that escape the destination folder`() {
        val dest = File(tempFolder.root, "safe/dest")
        val escaped = File(tempFolder.root, "safe/escaped.txt")
        listOf("../escaped.txt", "a/../../escaped.txt", "/tmp/aras-absolute-escape.txt").forEach { name ->
            val archive = createZip(
                File(tempFolder.root, "evil_${name.hashCode()}.zip"),
                listOf(name to "owned".toByteArray())
            )

            assertFalse("entry $name must be rejected", ZipUtil.unzipToFolder(archive, dest.absolutePath))
            assertFalse(escaped.exists())
            assertFalse(File("/tmp/aras-absolute-escape.txt").exists())
        }
    }

    @Test
    fun `zipFromFolder refuses an empty or missing folder without leaving an archive`() {
        val output = File(tempFolder.root, "empty.zip")
        val empty = tempFolder.newFolder("empty")

        assertFalse(ZipUtil.zipFromFolder(empty.absolutePath, output.absolutePath))
        assertFalse(output.exists())
        assertFalse(ZipUtil.zipFromFolder(File(empty, "missing").absolutePath, output.absolutePath))
        assertFalse(output.exists())
    }

    @Test
    fun `zipFromFolder leaves a non-file output path untouched when it fails`() {
        val source = tempFolder.newFolder("source")
        File(source, "a.txt").writeText("alpha")
        val outputDir = tempFolder.newFolder("output-dir")
        val sentinel = File(outputDir, "keep.txt").apply { writeText("keep") }

        assertFalse(ZipUtil.zipFromFolder(source.absolutePath, outputDir.absolutePath))
        assertTrue(outputDir.isDirectory)
        assertEquals("keep", sentinel.readText())
    }

    @Test
    fun `unzip refuses an archive with too many entries`() {
        val archive = File(tempFolder.root, "many.zip")
        ZipOutputStream(archive.outputStream()).use { zos ->
            repeat(10_001) { index ->
                zos.putNextEntry(ZipEntry("f$index"))
                zos.closeEntry()
            }
        }

        assertFalse(ZipUtil.unzipToFolder(archive, File(tempFolder.root, "dest").absolutePath))
    }
}
