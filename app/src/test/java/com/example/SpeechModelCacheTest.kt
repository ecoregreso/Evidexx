package com.example

import com.example.recorder.SpeechModelCache
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
import java.security.MessageDigest

class SpeechModelCacheTest {
    private val model = "a complete model fixture".toByteArray()
    private val hash = MessageDigest.getInstance("SHA-256").digest(model).joinToString("") { "%02x".format(it) }

    @Test fun missingAndSameSizeCorruptCachesAreRepairedButValidCacheIsReused() {
        val root = Files.createTempDirectory("speech-cache").toFile()
        try {
            val cache = root.resolve("tokens.txt")
            SpeechModelCache.install(cache, model.size.toLong(), hash) { model.inputStream() }
            assertArrayEquals(model, cache.readBytes())
            SpeechModelCache.install(cache, model.size.toLong(), hash) { error("Valid cache must not be recopied") }
            cache.writeBytes(ByteArray(model.size))
            SpeechModelCache.install(cache, model.size.toLong(), hash) { model.inputStream() }
            assertArrayEquals(model, cache.readBytes())
        } finally { root.deleteRecursively() }
    }

    @Test fun corruptPackagedModelRetainsExistingCacheAndCleansPartial() {
        val root = Files.createTempDirectory("speech-cache").toFile()
        try {
            val cache = root.resolve("model.onnx").apply { writeText("old cache retained") }
            val original = cache.readBytes()
            try {
                SpeechModelCache.install(cache, model.size.toLong(), hash) { ByteArray(model.size).inputStream() }
                fail("Corrupt packaged bytes must fail")
            } catch (_: IllegalStateException) { }
            assertArrayEquals(original, cache.readBytes())
            assertFalse(root.resolve("model.onnx.partial").exists())
        } finally { root.deleteRecursively() }
    }
}
