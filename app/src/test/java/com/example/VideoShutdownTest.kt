package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.recorder.VideoChunkRecorder
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class VideoShutdownTest {
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun timeoutRetainsOwnershipUntilNonCooperativeCaptureActuallyFinishes() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val capture = VideoChunkRecorder(context, { _, _, _ -> }, {}, {})
        val release = CompletableDeferred<Unit>()
        val unfinished = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { withContext(NonCancellable) { release.await() } }
        val field = VideoChunkRecorder::class.java.getDeclaredField("job").apply { isAccessible = true }
        field.set(capture, unfinished)
        try {
            try { capture.stop(); fail("Expected shutdown failure") } catch (e: IllegalStateException) { assertTrue(e.message!!.contains("unresolved")) }
            assertEquals(45_000, testScheduler.currentTime)
            assertSame(unfinished, field.get(capture))
            assertFalse(unfinished.isCompleted)
            assertFalse(capture.isTerminated)
            try { capture.start("other-session", backgroundScope); fail("Restart must be refused") }
            catch (e: IllegalStateException) { assertTrue(e.message!!.contains("Previous video")) }
            try { capture.stop(); fail("Same shutdown outcome") } catch (_: IllegalStateException) { }
            assertEquals(45_000, testScheduler.currentTime)
            release.complete(Unit); unfinished.join()
            assertTrue(capture.isTerminated)
        } finally { release.complete(Unit); unfinished.cancel() }
    }
}
