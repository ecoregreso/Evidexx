package android.hardware.camera2;

import android.hardware.camera2.params.InputConfiguration;
import android.hardware.camera2.params.OutputConfiguration;
import android.os.Handler;
import android.view.Surface;
import java.util.List;

/** Callback-driving fakes; close acknowledgment is deliberately separate from close(). */
public final class OwnershipCameraFakes {
    public static final class Device extends CameraDevice {
        public int closeCalls;
        public boolean failClose;
        @Override public void close() {
            closeCalls++;
            if (failClose) throw new IllegalStateException("injected native close failure");
        }
        @Override public String getId() { return "owned-test-camera"; }
        @Override public CaptureRequest.Builder createCaptureRequest(int template) { throw new UnsupportedOperationException(); }
        @Override public CaptureRequest.Builder createReprocessCaptureRequest(TotalCaptureResult result) { throw new UnsupportedOperationException(); }
        @Override public void createCaptureSession(List<Surface> outputs, CameraCaptureSession.StateCallback callback, Handler handler) { throw new UnsupportedOperationException(); }
        @Override public void createCaptureSessionByOutputConfigurations(List<OutputConfiguration> outputs, CameraCaptureSession.StateCallback callback, Handler handler) { throw new UnsupportedOperationException(); }
        @Override public void createConstrainedHighSpeedCaptureSession(List<Surface> outputs, CameraCaptureSession.StateCallback callback, Handler handler) { throw new UnsupportedOperationException(); }
        @Override public void createReprocessableCaptureSession(InputConfiguration input, List<Surface> outputs, CameraCaptureSession.StateCallback callback, Handler handler) { throw new UnsupportedOperationException(); }
        @Override public void createReprocessableCaptureSessionByConfigurations(InputConfiguration input, List<OutputConfiguration> outputs, CameraCaptureSession.StateCallback callback, Handler handler) { throw new UnsupportedOperationException(); }
    }

    public static final class Session extends CameraCaptureSession {
        public int closeCalls;
        private final Device device;
        public Session(Device device) { this.device = device; }
        @Override public void close() { closeCalls++; }
        @Override public CameraDevice getDevice() { return device; }
        @Override public Surface getInputSurface() { return null; }
        @Override public boolean isReprocessable() { return false; }
        @Override public void abortCaptures() { }
        @Override public void stopRepeating() { }
        @Override public void prepare(Surface surface) { }
        @Override public void finalizeOutputConfigurations(List<OutputConfiguration> outputs) { }
        @Override public int capture(CaptureRequest request, CaptureCallback callback, Handler handler) { throw new UnsupportedOperationException(); }
        @Override public int captureBurst(List<CaptureRequest> requests, CaptureCallback callback, Handler handler) { throw new UnsupportedOperationException(); }
        @Override public int setRepeatingBurst(List<CaptureRequest> requests, CaptureCallback callback, Handler handler) { throw new UnsupportedOperationException(); }
        @Override public int setRepeatingRequest(CaptureRequest request, CaptureCallback callback, Handler handler) { throw new UnsupportedOperationException(); }
    }
}
