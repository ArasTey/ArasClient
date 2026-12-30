package com.aras.client.util

import com.aras.client.AppConfig
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

object ZipUtil {
    /** Cap for a backup archive file, whether picked locally or downloaded. */
    const val MAX_ARCHIVE_BYTES = 64L * 1024 * 1024
    private const val BUFFER_SIZE = 4096
    private const val MAX_ENTRY_COUNT = 10_000
    private const val MAX_TOTAL_BYTES = 256L * 1024 * 1024

    /**
     * Zip the contents of a folder.
     *
     * @param folderPath The path to the folder to zip.
     * @param outputZipFilePath The path to the output zip file.
     * @return True if the operation is successful, false otherwise.
     * @throws IOException If an I/O error occurs.
     */
    @Throws(IOException::class)
    fun zipFromFolder(folderPath: String, outputZipFilePath: String): Boolean {
        if (folderPath.isEmpty() || outputZipFilePath.isEmpty()) return false
        val directory = File(folderPath)
        val files = directory.listFiles()
            ?.filter { it.isFile }
            ?.sortedBy { it.name }
            .orEmpty()
        if (!directory.isDirectory || files.isEmpty()) return false

        val output = File(outputZipFilePath)
        try {
            ZipOutputStream(BufferedOutputStream(output.outputStream())).use { zos ->
                val buffer = ByteArray(BUFFER_SIZE)
                files.forEach { file ->
                    zos.putNextEntry(ZipEntry(file.name))
                    FileInputStream(file).use { input ->
                        while (true) {
                            val len = input.read(buffer)
                            if (len <= 0) break
                            zos.write(buffer, 0, len)
                        }
                    }
                    zos.closeEntry()
                }
            }
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to zip folder", e)
            if (output.isFile) output.delete()
            return false
        }
        return true
    }

    /**
     * Unzip the contents of a zip file to a folder.
     *
     * @param zipFile The zip file to unzip.
     * @param destDirectory The destination directory.
     * @return True if the operation is successful, false otherwise.
     * @throws IOException If an I/O error occurs.
     */
    @Throws(IOException::class)
    fun unzipToFolder(zipFile: File, destDirectory: String): Boolean {
        val destRoot = File(destDirectory).canonicalFile
        if (!destRoot.exists() && !destRoot.mkdirs()) return false
        try {
            ZipFile(zipFile).use { zip ->
                var entryCount = 0
                var totalBytes = 0L
                for (entry in zip.entries()) {
                    if (++entryCount > MAX_ENTRY_COUNT) {
                        LogUtil.w(AppConfig.TAG, "Refusing archive with too many entries")
                        return false
                    }
                    val name = entry.name
                    if (name.isBlank() || name.startsWith("/") || name.startsWith("\\")) {
                        LogUtil.w(AppConfig.TAG, "Refusing archive entry with an absolute or empty name: $name")
                        return false
                    }
                    val target = File(destRoot, name).canonicalFile
                    if (!target.isUnder(destRoot)) {
                        LogUtil.w(AppConfig.TAG, "Refusing archive entry outside destination: $name")
                        return false
                    }
                    if (entry.isDirectory) {
                        if (!target.exists() && !target.mkdirs()) return false
                    } else {
                        val parent = target.parentFile
                        if (parent != null && !parent.exists() && !parent.mkdirs()) return false
                        zip.getInputStream(entry).use { input ->
                            totalBytes += extractFile(input, target, MAX_TOTAL_BYTES - totalBytes)
                        }
                    }
                }
            }
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to unzip file", e)
            return false
        }
        return true
    }

    private fun File.isUnder(root: File): Boolean {
        val rootPath = root.path
        return path == rootPath || path.startsWith(rootPath + File.separator)
    }

    /**
     * Extract a file from an input stream.
     *
     * @param inputStream The input stream to read from.
     * @param target The destination file.
     * @param limit The maximum number of bytes allowed for this entry.
     * @return The number of bytes written.
     * @throws IOException If an I/O error occurs or the entry exceeds [limit].
     */
    @Throws(IOException::class)
    private fun extractFile(inputStream: InputStream, target: File, limit: Long): Long {
        var written = 0L
        BufferedOutputStream(target.outputStream()).use { bos ->
            val bytesIn = ByteArray(BUFFER_SIZE)
            while (true) {
                val read = inputStream.read(bytesIn)
                if (read == -1) break
                written += read
                if (written > limit) throw IOException("Archive exceeds the extracted size limit")
                bos.write(bytesIn, 0, read)
            }
        }
        return written
    }
}
