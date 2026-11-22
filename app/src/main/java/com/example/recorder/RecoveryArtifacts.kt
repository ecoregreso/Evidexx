package com.example.recorder

import com.example.crypto.Sha256Util
import com.example.data.model.EvidenceChunk
import com.example.data.model.Incident
import com.example.security.EvidenceFiles
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** An interrupted writer's original PCM remains immutable. A separate WAV has explicit provenance. */
object RecoveryArtifacts {
    const val PREFIX="RECOVERY_ARTIFACT_V1:"
    const val TRANSFORM="pcm16-mono-44100-wav-v1"
    fun entries(transcript: String) = transcript.lineSequence().filter { it.startsWith(PREFIX) }.map { JSONObject(it.removePrefix(PREFIX)) }.toList()
    fun wavFromInterrupted(original: ByteArray): ByteArray {
        require(original.size>44 && (original.size-44)%2==0 && original.take(44).all { it==0.toByte() }) { "Unsupported partial media; original retained for export." }
        val bytes=original.copyOf();val header=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray());header.putInt(bytes.size-8);header.put("WAVEfmt ".toByteArray());header.putInt(16);header.putShort(1);header.putShort(1);header.putInt(44100);header.putInt(88200);header.putShort(2);header.putShort(16);header.put("data".toByteArray());header.putInt(bytes.size-44)
        return bytes
    }
    fun salvage(original: File,index: Int,protect: (File)->Unit = EvidenceFiles::protect): Pair<File,String> {
        val originalBytes=EvidenceFiles.bytes(original);val sourceHash=Sha256Util.hashBytes(originalBytes)
        val derivedBytes=wavFromInterrupted(originalBytes);val derivedHash=Sha256Util.hashBytes(derivedBytes)
        val file=File(original.parentFile,"recovered_audio_chunk_$index.wav")
        if(file.exists()) check(Sha256Util.hashFile(file)==derivedHash) { "Existing recovery derivative differs; all original files retained." }
        else { val temporary=File(file.parentFile,file.name+".partial");try { temporary.outputStream().use { it.write(derivedBytes);it.fd.sync() };protect(temporary);check(temporary.renameTo(file)) } finally { temporary.delete() } }
        check(Sha256Util.hashFile(original)==sourceHash) { "Original bytes changed during recovery; sealing blocked." }
        protect(original)
        check(Sha256Util.hashFile(original)==sourceHash) { "Original bytes changed during protection; sealing blocked." }
        return file to PREFIX+JSONObject().put("sourceFile",original.name).put("sourceHash",sourceHash).put("sourceBytes",originalBytes.size)
            .put("derivedFile",file.name).put("derivedHash",derivedHash).put("transform",TRANSFORM).toString()
    }
    fun coverageWarnings(incident: Incident,chunks: List<EvidenceChunk>): List<String> {
        val rows=entries(incident.transcript)
        return if(chunks.any { File(it.filePath).name.startsWith("recovered_audio_chunk_") && rows.none { r -> r.getString("derivedHash")==it.chunkContentHash } })
            listOf("A retained recovery original is outside this existing seal's provenance coverage. The sealed derivative is checked; the original cannot be retroactively authenticated.") else emptyList()
    }
    fun validate(incident: Incident,chunks: List<EvidenceChunk>) {
        entries(incident.transcript).forEach { row ->
            require(row.getString("transform")==TRANSFORM && row.getString("sourceFile").matches(Regex("audio_chunk_[0-9]+\\.wav")) && row.getString("derivedFile").matches(Regex("recovered_audio_chunk_[0-9]+\\.wav")))
            val chunk=checkNotNull(chunks.firstOrNull { File(it.filePath).name==row.getString("derivedFile") || it.chunkContentHash==row.getString("derivedHash") }) { "Recovery derivative is missing." }
            val source=File(File(chunk.filePath).parentFile,row.getString("sourceFile"))
            check(EvidenceFiles.length(source)==row.getLong("sourceBytes") && Sha256Util.hashFile(source)==row.getString("sourceHash")) { "Recovery original hash mismatch." }
            check(Sha256Util.hashBytes(wavFromInterrupted(EvidenceFiles.bytes(source)))==row.getString("derivedHash") && chunk.chunkContentHash==row.getString("derivedHash")) { "Recovery transformation provenance mismatch." }
        }
    }
}
