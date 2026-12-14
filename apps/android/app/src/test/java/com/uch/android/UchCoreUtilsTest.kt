package com.uch.android

import com.uch.android.core.UchCoreUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class UchCoreUtilsTest {
    @Test
    fun detectsSpoofedPdfExtension() {
        val bytes = "%PDF-1.7\n".toByteArray()
        val info = UchCoreUtils.detectMimeFromBytes(bytes, "photo.png")
        assertEquals("application/pdf", info.detectedMime)
        assertTrue(info.extensionMismatch)
    }

    @Test
    fun flagsSecretsWithMaskedPreview() {
        val fake = "AKIA1234567890ABCDEF"
        val res = UchCoreUtils.detectSensitiveContent("token=$fake")
        assertTrue(res.hasSensitiveContent)
        assertFalse(res.findings.first().maskedPreview == fake)
    }

    @Test
    fun neutralizesFormulaInjectionInCsv() {
        val csv = UchCoreUtils.convertTable("user\tcalc\nAlice\t=CMD()", toJson = false)
        assertTrue(csv.contains("'=CMD()"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsZipPathTraversal() {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("../../evil.txt"))
            zos.write("pwn".toByteArray())
            zos.closeEntry()
        }
        UchCoreUtils.inspectSafeZip(baos.toByteArray())
    }
}
