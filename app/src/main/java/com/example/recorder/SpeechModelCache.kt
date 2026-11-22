package com.example.recorder

import java.io.File
import java.io.InputStream
import java.security.MessageDigest

/** Only speech cache files are replaced; recording files and device keys are never involved. */
internal object SpeechModelCache {
    private fun valid(file: File, bytes: Long, sha256: String): Boolean {
        if (!file.isFile || file.length() != bytes) return false
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(65536)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) } == sha256
    }

    @Synchronized fun install(file: File, bytes: Long, sha256: String, source: () -> InputStream) {
        if (valid(file, bytes, sha256)) return
        file.parentFile?.mkdirs()
        val temporary = File(file.parentFile, "${file.name}.partial")
        try {
            source().use { input -> temporary.outputStream().use { output -> input.copyTo(output); output.fd.sync() } }
            check(valid(temporary, bytes, sha256)) { "Packaged speech model ${file.name} is missing or corrupt. Restore the model bytes before building." }
            // Android's same-directory rename replaces the cache atomically. Keep the old file if it fails.
            check(temporary.renameTo(file)) { "Could not install speech model ${file.name}." }
        } finally { temporary.delete() }
    }
}
