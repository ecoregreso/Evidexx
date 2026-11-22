package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.recorder.ForensicVoiceTranscriber
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class SpeechLeaseRecoveryTest {
    @Test fun immediateRetryWaitsCancellablyWithoutRejectingOrReleasingPreviousNativeOwner() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val lease = ForensicVoiceTranscriber::class.java.getDeclaredField("modelLease").apply { isAccessible = true }.get(null) as Mutex
        val previousOwner = Any()
        lease.lock(previousOwner)
        val voice = ForensicVoiceTranscriber(context)
        try {
            voice.startTranscribing(0)
            withTimeout(5000) { while (!voice.interimCaption.value.startsWith("Waiting for previous")) delay(5) }
            val worker = ForensicVoiceTranscriber::class.java.getDeclaredField("worker").apply { isAccessible = true }.get(voice) as Deferred<*>
            delay(50)
            assertFalse("Retry must remain queued until the existing native lease is released", worker.isCompleted)
            assertTrue(voice.isTranscribing.value)
            voice.cancelTranscribing(); withTimeout(5000) { worker.join() }
            assertTrue("Cancelling the waiter must not release someone else's native lease", lease.holdsLock(previousOwner))
            assertFalse(voice.isTranscribing.value)
        } finally { voice.cancelTranscribing(); if (lease.holdsLock(previousOwner)) lease.unlock(previousOwner) }
    }
}
