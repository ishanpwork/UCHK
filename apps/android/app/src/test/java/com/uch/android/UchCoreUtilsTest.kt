package com.uch.android

import com.uch.android.core.UchCoreUtils
import com.uch.android.ime.GlideWordEngine
import com.uch.android.ime.KeyPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class UchCoreUtilsTest {
    private fun simulateGlide(word: String): List<KeyPoint> {
        val out = mutableListOf<KeyPoint>()
        val pts = word.mapNotNull { GlideWordEngine.KEY_COORDS[it] }
        for (i in 0 until pts.size - 1) {
            val a = pts[i]
            val b = pts[i + 1]
            for (s in 0..5) {
                val t = s / 5f
                out.add(KeyPoint(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t))
            }
        }
        return out
    }

    @Test
    fun decodesGlideSwipesAndAutoCorrects() {
        val engine = GlideWordEngine(
            listOf(
                "the" to 10000,
                "hello" to 9600,
                "help" to 8500,
                "swipe" to 9400,
                "keyboard" to 9300,
                "thanks" to 9500,
                "good" to 9800,
                "hero" to 7000,
                "god" to 4000,
                "hai" to 9750,
                "kya" to 9708,
                "bhai" to 9450,
                "nahi" to 9680,
                "hair" to 5000,
            )
        )
        val glideHello = engine.decodeGlide(simulateGlide("hello"), limit = 3)
        assertEquals("hello", glideHello.firstOrNull())

        val glideSwipe = engine.decodeGlide(simulateGlide("swipe"), limit = 3)
        assertEquals("swipe", glideSwipe.firstOrNull())

        val glideKeyboard = engine.decodeGlide(simulateGlide("keyboard"), limit = 3)
        assertEquals("keyboard", glideKeyboard.firstOrNull())

        val glideBhai = engine.decodeGlide(simulateGlide("bhai"), limit = 3)
        assertEquals("bhai", glideBhai.firstOrNull())

        assertEquals(null, engine.maybeAutoCorrectOnSpace("hai")) // Hinglish word preserved
        assertEquals("hai", engine.suggestNextWord("kya").firstOrNull())
        assertEquals("the", engine.maybeAutoCorrectOnSpace("teh"))
        assertEquals("don't", engine.maybeAutoCorrectOnSpace("dont"))
        assertTrue(engine.suggestForTyping("hel").contains("hello"))
    }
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
