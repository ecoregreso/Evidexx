package com.example.crypto

import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

object Sha256Util {
    fun hashBytes(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val hash = digest.digest(bytes)
        return hash.joinToString("") { "%02x".format(it) }
    }

    fun hashString(input: String): String {
        return hashBytes(input.toByteArray(Charsets.UTF_8))
    }

    fun hashFile(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        com.example.security.EvidenceFiles.open(file).use { fis ->
            val buffer = ByteArray(8192)
            var bytesRead: Int
            while (fis.read(buffer).also { bytesRead = it } != -1) {
                digest.update(buffer, 0, bytesRead)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * Chaining formula: H(prevHash : chunkIndex : byteLength : chunkContentHash)
     */
    fun computeChainedHash(
        prevHash: String,
        chunkIndex: Int,
        byteLength: Long,
        chunkContentHash: String
    ): String {
        val payload = "$prevHash:$chunkIndex:$byteLength:$chunkContentHash"
        return hashString(payload)
    }

    val GENESIS_SEED = "EVIDDEX_FORENSIC_GENESIS_ROOT_V1"
    val GENESIS_HASH: String = hashString(GENESIS_SEED)
}
