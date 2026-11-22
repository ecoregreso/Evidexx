package com.example

import android.content.Context
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.OwnershipCameraFakes
import androidx.test.core.app.ApplicationProvider
import com.example.recorder.CallbackResourceOwner
import com.example.recorder.VideoChunkRecorder
import com.example.recorder.awaitCameraDevice
import com.example.recorder.awaitCameraSession
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class CameraOwnershipTest {
    @Test fun cancellationAfterOnOpenedClosesUndeliveredCameraAndWaitsForAcknowledgment() = runTest {
        val device = OwnershipCameraFakes.Device()
        val owner = CallbackResourceOwner<CameraDevice>({ it.close() }, { throw it })
        lateinit var callback: CameraDevice.StateCallback
        var delivered = false
        val opening = backgroundScope.launch(StandardTestDispatcher(testScheduler)) {
            awaitCameraDevice(owner, { throw it }) { callback = it }
            delivered = true
        }
        runCurrent()
        callback.onOpened(device) // Delivery is queued, but the caller has not resumed.
        opening.cancel()
        runCurrent()
        assertFalse(delivered)
        assertEquals(1, device.closeCalls)
        assertFalse(owner.isReleased)
        callback.onClosed(device)
        assertTrue(owner.isReleased)
    }

    @Test fun cancellationBeforeOpenCallbackRetainsPendingRequestAndClosesLateDevice() = runTest {
        val device = OwnershipCameraFakes.Device()
        val owner = CallbackResourceOwner<CameraDevice>({ it.close() }, { throw it })
        lateinit var callback: CameraDevice.StateCallback
        val opening = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            awaitCameraDevice(owner, { throw it }) { callback = it }
        }
        opening.cancelAndJoin()
        assertFalse(owner.isReleased)
        callback.onOpened(device)
        assertEquals(1, device.closeCalls)
        assertFalse(owner.isReleased)
        callback.onClosed(device)
        assertTrue(owner.isReleased)
    }

    @Test fun cancellationAfterOnConfiguredClosesUndeliveredSession() = runTest {
        val session = OwnershipCameraFakes.Session(OwnershipCameraFakes.Device())
        val owner = CallbackResourceOwner<CameraCaptureSession>({ it.close() }, { throw it })
        lateinit var callback: CameraCaptureSession.StateCallback
        var delivered = false
        val configuring = backgroundScope.launch(StandardTestDispatcher(testScheduler)) {
            awaitCameraSession(owner) { callback = it }
            delivered = true
        }
        runCurrent()
        callback.onConfigured(session)
        configuring.cancel()
        runCurrent()
        assertFalse(delivered)
        assertEquals(1, session.closeCalls)
        assertFalse(owner.isReleased)
        callback.onClosed(session)
        assertTrue(owner.isReleased)
    }

    @Test fun cancellationBeforeConfigurationCallbackClosesLateSession() = runTest {
        val session = OwnershipCameraFakes.Session(OwnershipCameraFakes.Device())
        val owner = CallbackResourceOwner<CameraCaptureSession>({ it.close() }, { throw it })
        lateinit var callback: CameraCaptureSession.StateCallback
        val configuring = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            awaitCameraSession(owner) { callback = it }
        }
        configuring.cancelAndJoin()
        assertFalse(owner.isReleased)
        callback.onConfigured(session)
        assertEquals(1, session.closeCalls)
        assertFalse(owner.isReleased)
        callback.onClosed(session)
        assertTrue(owner.isReleased)
    }

    @Test fun configurationFailureIsAlreadyClosedAndDoesNotRequireAnotherCallback() = runTest {
        val session = OwnershipCameraFakes.Session(OwnershipCameraFakes.Device())
        val owner = CallbackResourceOwner<CameraCaptureSession>({ it.close() }, { throw it })
        lateinit var callback: CameraCaptureSession.StateCallback
        val configuring = async(UnconfinedTestDispatcher(testScheduler)) {
            runCatching { awaitCameraSession(owner) { callback = it } }
        }
        callback.onConfigureFailed(session)
        assertTrue(configuring.await().exceptionOrNull() is IllegalStateException)
        assertTrue(owner.isReleased)
        assertEquals(0, session.closeCalls)
    }

    @Test fun rejectedOpenRequestReleasesOwnershipWithoutWaitingForAnImpossibleCallback() = runTest {
        val owner = CallbackResourceOwner<CameraDevice>({ it.close() }, { throw it })
        val error = IllegalStateException("open request rejected")
        val result = runCatching { awaitCameraDevice(owner, { throw it }) { throw error } }.exceptionOrNull()
        // Coroutine stack-trace recovery may copy an exception crossing the suspension.
        assertTrue(result is IllegalStateException)
        assertEquals(error.message, result?.message)
        assertTrue(owner.isReleased)
    }

    @Test fun closeFailureRetainsOwnershipUntilActualClosedCallback() = runTest {
        val device = OwnershipCameraFakes.Device().apply { failClose = true }
        val errors = mutableListOf<Exception>()
        val owner = CallbackResourceOwner<CameraDevice>({ it.close() }, { errors += it })
        lateinit var callback: CameraDevice.StateCallback
        val opening = async(UnconfinedTestDispatcher(testScheduler)) { awaitCameraDevice(owner, { errors += it }) { callback = it } }
        callback.onOpened(device)
        assertSame(device, opening.await())
        owner.requestClose()
        assertEquals(1, errors.size)
        assertFalse(owner.isReleased)
        callback.onClosed(device)
        assertTrue(owner.isReleased)
    }

    @Test fun openErrorOwnsAndClosesDeviceUntilClosedCallback() = runTest {
        val device = OwnershipCameraFakes.Device()
        val errors = mutableListOf<Exception>()
        val owner = CallbackResourceOwner<CameraDevice>({ it.close() }, { errors += it })
        lateinit var callback: CameraDevice.StateCallback
        val opening = async(UnconfinedTestDispatcher(testScheduler)) {
            runCatching { awaitCameraDevice(owner, { errors += it }) { callback = it } }
        }
        callback.onError(device, CameraDevice.StateCallback.ERROR_CAMERA_DEVICE)
        assertTrue(opening.await().exceptionOrNull() is IllegalStateException)
        assertEquals(1, errors.size)
        assertEquals(1, device.closeCalls)
        assertFalse(owner.isReleased)
        callback.onClosed(device)
        assertTrue(owner.isReleased)
    }

    @Test fun disconnectAfterOpenClosesDeviceAndReportsFailure() = runTest {
        val device = OwnershipCameraFakes.Device()
        val errors = mutableListOf<Exception>()
        val owner = CallbackResourceOwner<CameraDevice>({ it.close() }, { errors += it })
        lateinit var callback: CameraDevice.StateCallback
        val opening = async(UnconfinedTestDispatcher(testScheduler)) {
            awaitCameraDevice(owner, { errors += it }) { callback = it }
        }
        callback.onOpened(device)
        assertSame(device, opening.await())
        callback.onDisconnected(device)
        assertEquals(1, errors.size)
        assertEquals(1, device.closeCalls)
        assertFalse(owner.isReleased)
        callback.onClosed(device)
        assertTrue(owner.isReleased)
    }

    @Test fun closeAcknowledgmentGatesDependencyCleanupAndRecorderTermination() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val recorder = VideoChunkRecorder(context, { _, _, _ -> }, {}, {})
        val ownerField = VideoChunkRecorder::class.java.getDeclaredField("cameraOwnership").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST") val owner = ownerField.get(recorder) as CallbackResourceOwner<CameraDevice>
        val device = OwnershipCameraFakes.Device()
        lateinit var callback: CameraDevice.StateCallback
        val opening = async(UnconfinedTestDispatcher(testScheduler)) { awaitCameraDevice(owner, {}) { callback = it } }
        callback.onOpened(device)
        opening.await()
        val jobField = VideoChunkRecorder::class.java.getDeclaredField("job").apply { isAccessible = true }
        jobField.set(recorder, Job().apply { complete() })
        var dependenciesReleased = false
        val cleanup = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            owner.awaitReleased()
            dependenciesReleased = true
        }
        owner.requestClose()
        assertFalse(recorder.isTerminated)
        assertFalse(dependenciesReleased)
        assertTrue(runCatching { recorder.stop() }.exceptionOrNull()?.message!!.contains("unresolved"))
        assertTrue(runCatching { recorder.start("blocked-restart", backgroundScope) }.isFailure)
        callback.onClosed(device)
        cleanup.join()
        assertTrue(dependenciesReleased)
        assertTrue(recorder.isTerminated)
    }
}
