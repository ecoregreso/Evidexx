package com.example

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.crypto.*
import com.example.data.local.EvidenceDatabase
import com.example.data.model.Incident
import com.example.recorder.*
import com.example.telemetry.TelemetryManager
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class CaptureRecoveryTest {
    @Test fun orphanCompletedMediaIsRecoveredAndIncompleteTailRetained():Unit = runBlocking {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val id="recovery-test-${UUID.randomUUID()}";val directory=File(context.filesDir,"vault/$id").apply { mkdirs() }
        val db=Room.inMemoryDatabaseBuilder(context,EvidenceDatabase::class.java).build()
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
        try {
            val size=16000*2
            val wav=ByteBuffer.allocate(44+size).order(ByteOrder.LITTLE_ENDIAN).apply { put("RIFF".toByteArray());putInt(36+size);put("WAVEfmt ".toByteArray());putInt(16);putShort(1);putShort(1);putInt(16000);putInt(32000);putShort(2);putShort(16);put("data".toByteArray());putInt(size) }.array()
            File(directory,"audio_chunk_0.wav").writeBytes(wav)
            val incomplete=File(directory,"audio_chunk_1.wav").apply { writeBytes(ByteArray(256)) }
            val dao=db.evidenceDao()
            dao.insertIncident(Incident(id,"RECOVERY","Recovery test",1,"AUDIO",0,0,0,Sha256Util.GENESIS_HASH,Sha256Util.GENESIS_HASH,"",false))
            val voice=object:VoiceTranscriber {
                override val isTranscribing=MutableStateFlow(false)
                override val interimCaption=MutableStateFlow("")
                override val recentTranscripts=MutableStateFlow(emptyList<LiveTranscriptLine>())
                override fun clearTranscripts() {}
                override fun startTranscribing(startTimeMs:Long) { isTranscribing.value=true }
                override fun stopTranscribing() { isTranscribing.value=false }
            }
            val engine=ForensicRecorderEngine(context,TelemetryManager(context),db,scope,Dispatchers.Default,voiceFactory={voice})
            withTimeout(60000) { engine.recoverAndSeal(id).join() }
            assertTrue(engine.status.value.errorMessage,engine.status.value.isSealed)
            assertTrue(incomplete.isFile);assertEquals(256L,incomplete.length())
            assertEquals(1,dao.getChunksForIncident(id).size)
            assertTrue(dao.getIncidentById(id)!!.transcript.contains("incomplete segment"))
            assertTrue(LedgerVerifier(dao).verifyIncident(dao.getBlockForIncident(id)!!) is IntegrityResult.Valid)
        } finally { scope.cancel();db.close();directory.deleteRecursively() }
    }
}
