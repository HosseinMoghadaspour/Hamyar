package ir.hamyar.assistant;

import android.Manifest;
import android.content.Context;
import android.graphics.ImageFormat;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Size;
import android.view.Surface;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Takes a single JPEG photo with Camera2 (no preview activity) so the assistant can "look"
 * at something when the user says «این چیه؟». Requires CAMERA permission.
 */
public final class CameraCapture {

    private CameraCapture() {
    }

    public static File captureJpeg(Context context) throws Exception {
        if (!Ui.has(context, Manifest.permission.CAMERA)) {
            throw new SecurityException("CAMERA permission required");
        }
        final Context app = context.getApplicationContext();
        final CameraManager cm = (CameraManager) app.getSystemService(Context.CAMERA_SERVICE);
        if (cm == null) {
            throw new Exception("camera service unavailable");
        }
        String cameraId = null;
        String[] ids = cm.getCameraIdList();
        for (String id : ids) {
            try {
                CameraCharacteristics ch = cm.getCameraCharacteristics(id);
                Integer facing = ch.get(CameraCharacteristics.LENS_FACING);
                if (facing != null && facing == CameraCharacteristics.LENS_FACING_BACK) {
                    cameraId = id;
                    break;
                }
            } catch (Exception ignored) {
            }
            if (cameraId == null) {
                cameraId = id;
            }
        }
        if (cameraId == null) {
            throw new Exception("no camera found");
        }

        Size chosen = new Size(1280, 960);
        try {
            CameraCharacteristics chars = cm.getCameraCharacteristics(cameraId);
            StreamConfigurationMap map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            Size[] sizes = map == null ? null : map.getOutputSizes(ImageFormat.JPEG);
            if (sizes != null && sizes.length > 0) {
                Size best = null;
                long bestScore = Long.MAX_VALUE;
                for (Size s : sizes) {
                    long w = s.getWidth();
                    long h = s.getHeight();
                    // Prefer landscape-ish sizes around 1280 wide and under 2MP for speed on old phones.
                    long score = Math.abs(w - 1280) * 1000 + (w > 1600 ? 100000 : 0) + Math.abs(w - h) / 4;
                    if (score < bestScore) {
                        bestScore = score;
                        best = s;
                    }
                }
                if (best != null) {
                    chosen = best;
                }
            }
        } catch (Exception ignored) {
        }

        final HandlerThread thread = new HandlerThread("hamyar-camera");
        thread.start();
        final Handler handler = new Handler(thread.getLooper());
        final ImageReader reader = ImageReader.newInstance(chosen.getWidth(), chosen.getHeight(), ImageFormat.JPEG, 2);
        final CountDownLatch latch = new CountDownLatch(1);
        final File out = new File(app.getCacheDir(), "vision_photo.jpg");
        //noinspection ResultOfMethodCallIgnored
        out.delete();
        final Throwable[] error = new Throwable[1];
        final CameraDevice[] deviceRef = new CameraDevice[1];
        final CameraCaptureSession[] sessionRef = new CameraCaptureSession[1];

        reader.setOnImageAvailableListener(new ImageReader.OnImageAvailableListener() {
            @Override
            public void onImageAvailable(ImageReader ir) {
                Image image = null;
                try {
                    image = ir.acquireNextImage();
                    if (image != null) {
                        ByteBuffer buffer = image.getPlanes()[0].getBuffer();
                        byte[] bytes = new byte[buffer.remaining()];
                        buffer.get(bytes);
                        FileOutputStream fos = new FileOutputStream(out);
                        try {
                            fos.write(bytes);
                            fos.flush();
                        } finally {
                            fos.close();
                        }
                    }
                } catch (Throwable t) {
                    error[0] = t;
                } finally {
                    if (image != null) {
                        try {
                            image.close();
                        } catch (Exception ignored) {
                        }
                    }
                    latch.countDown();
                }
            }
        }, handler);

        CameraDevice.StateCallback stateCallback = new CameraDevice.StateCallback() {
            @Override
            public void onOpened(final CameraDevice camera) {
                deviceRef[0] = camera;
                try {
                    final Surface surface = reader.getSurface();
                    List<Surface> surfaces = Collections.singletonList(surface);
                    camera.createCaptureSession(surfaces, new CameraCaptureSession.StateCallback() {
                        @Override
                        public void onConfigured(CameraCaptureSession session) {
                            sessionRef[0] = session;
                            try {
                                CaptureRequest.Builder b = camera.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE);
                                b.addTarget(surface);
                                b.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO);
                                try {
                                    b.set(CaptureRequest.CONTROL_AF_MODE,
                                            CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
                                } catch (Exception ignored) {
                                }
                                session.capture(b.build(), null, handler);
                            } catch (Throwable t) {
                                error[0] = t;
                                latch.countDown();
                            }
                        }

                        @Override
                        public void onConfigureFailed(CameraCaptureSession session) {
                            error[0] = new Exception("camera configure failed");
                            latch.countDown();
                        }
                    }, handler);
                } catch (Throwable t) {
                    error[0] = t;
                    latch.countDown();
                }
            }

            @Override
            public void onDisconnected(CameraDevice camera) {
                error[0] = new Exception("camera disconnected");
                latch.countDown();
            }

            @Override
            public void onError(CameraDevice camera, int code) {
                error[0] = new Exception("camera error " + code);
                latch.countDown();
            }
        };

        try {
            cm.openCamera(cameraId, stateCallback, handler);
        } catch (SecurityException e) {
            thread.quitSafely();
            throw e;
        } catch (Throwable t) {
            thread.quitSafely();
            throw new Exception(t.getMessage() == null ? "camera open failed" : t.getMessage());
        }

        boolean done = false;
        try {
            done = latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }

        try {
            if (sessionRef[0] != null) {
                sessionRef[0].close();
            }
        } catch (Exception ignored) {
        }
        try {
            if (deviceRef[0] != null) {
                deviceRef[0].close();
            }
        } catch (Exception ignored) {
        }
        try {
            reader.close();
        } catch (Exception ignored) {
        }
        try {
            thread.quitSafely();
        } catch (Exception ignored) {
        }

        if (!done || !out.exists() || out.length() == 0) {
            String msg = error[0] == null ? "زمان عکس گرفتن تمام شد" : String.valueOf(error[0].getMessage());
            throw new Exception(msg);
        }
        return out;
    }
}
