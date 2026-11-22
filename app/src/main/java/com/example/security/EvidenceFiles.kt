package com.example.security

import android.media.MediaDataSource
import com.example.crypto.Sha256Util
import java.io.*
import java.security.MessageDigest

/** File paths and seal hashes retain their original meaning: all hashes cover the original media bytes. */
object EvidenceFiles {
    private val magic="EVDGCM01".toByteArray(Charsets.US_ASCII)
    private const val MAX_SEGMENT=70*1024*1024
    fun encrypted(file:File):Boolean = file.inputStream().use { it.readNBytesCompat(8).contentEquals(magic) }
    private fun InputStream.readNBytesCompat(n:Int):ByteArray { val b=ByteArray(n);var p=0;while(p<n){val c=read(b,p,n-p);if(c<0)break;p+=c};return b.copyOf(p) }
    fun bytes(file:File):ByteArray {
        require(file.length()<=MAX_SEGMENT) { "Media segment exceeds supported size." }
        val data=file.readBytes()
        return if(data.size>=8 && data.copyOfRange(0,8).contentEquals(magic)) DeviceCipher.decrypt(data.copyOfRange(8,data.size),magic) else data
    }
    fun open(file:File):InputStream {
        val input=BufferedInputStream(FileInputStream(file));input.mark(8)
        val prefix=input.readNBytesCompat(8);input.reset()
        if(!prefix.contentEquals(magic)) return input
        input.skip(8)
        val iv=input.readNBytesCompat(12)
        return try { require(iv.size==12); javax.crypto.CipherInputStream(input,DeviceCipher.decryptionCipher(iv,magic)) }
        catch(e:Exception) { input.close();throw e }
    }

    fun length(file:File):Long {
        if(!file.isFile) return 0
        return if(encrypted(file)) (file.length() - 36).coerceAtLeast(0) else file.length()
    }
    @Synchronized fun protect(file:File) {
        if(encrypted(file)) return
        val temporary=File(file.parentFile,file.name+".protecting")
        try {
            val digest=MessageDigest.getInstance("SHA-256")
            val cipher=DeviceCipher.encryptionCipher(magic)
            temporary.outputStream().use { output ->
                output.write(magic);output.write(cipher.iv)
                file.inputStream().use { input ->
                    val buffer=ByteArray(65536)
                    while(true) { val n=input.read(buffer);if(n<0)break;digest.update(buffer,0,n);cipher.update(buffer,0,n)?.let(output::write) }
                }
                output.write(cipher.doFinal());output.fd.sync()
            }
            val expected=digest.digest().joinToString("") { "%02x".format(it) }
            check(expected==Sha256Util.hashFile(temporary)) { "Encryption preservation check failed." }
            check(temporary.renameTo(file)) { "Could not commit encrypted media." }
        } finally { temporary.delete() }
    }
    fun dataSource(file:File):MediaDataSource = object:MediaDataSource() {
        private val data=bytes(file)
        override fun readAt(position:Long,buffer:ByteArray,offset:Int,size:Int):Int {
            if(position<0) return -1
            if(position>=data.size) return -1
            val count=minOf(size,data.size-position.toInt());data.copyInto(buffer,offset,position.toInt(),position.toInt()+count);return count
        }
        override fun getSize()=data.size.toLong()
        override fun close() { data.fill(0) }
    }
    suspend fun <T> withUploadFile(file:File, cache:File, block:suspend (File)->T):T {
        if(!encrypted(file)) return block(file)
        cache.mkdirs();val temporary=File.createTempFile("upload_",".media",cache)
        return try { open(file).use { input->temporary.outputStream().use { input.copyTo(it) } };block(temporary) }
        finally { temporary.delete() }
    }
}
