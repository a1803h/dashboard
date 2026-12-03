package tj.umed.cleancam;

import android.annotation.SuppressLint;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageFormat;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CameraMetadata;
import android.hardware.camera2.CaptureFailure;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.TotalCaptureResult;
import android.hardware.camera2.params.MeteringRectangle;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.ExifInterface;
import android.media.Image;
import android.media.ImageReader;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.Range;
import android.util.Size;
import android.view.Surface;

import java.io.ByteArrayInputStream;
import java.io.OutputStream;
import java.lang.reflect.Constructor;
import java.nio.ByteBuffer;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.Locale;

/**
 * Обёртка над Camera2: одна камера, превью + JPEG, ручные параметры, настройки обработки ISP.
 * Вся работа с камерой идёт в фоновом потоке, колбэки Listener — в главном.
 */
public class CameraController {

    public interface Listener {
        void onCameraReady(String id);
        void onCameraError(String id, String msg, boolean openFailed);
        void onShutter();
        void onSaved(Uri uri, Bitmap thumb);
        void onStats(int iso, long expNs, float focusDiopters);
        void onHistogram(float[] bins);
    }

    private final Context ctx;
    private final Listener listener;
    private final CameraManager cm;
    private final SharedPreferences sp;
    private final Handler main = new Handler(Looper.getMainLooper());
    private HandlerThread thread;
    private Handler bg;

    private CameraDevice device;
    private CameraCaptureSession session;
    private ImageReader jpegReader;
    private ImageReader yuvReader;
    private boolean useYuv = true;
    public volatile boolean histogram = true;
    private long lastHisto;
    private Surface previewSurface;
    private CaptureRequest.Builder preview;

    private CameraCharacteristics chars;
    private String camId;
    private boolean front;
    private int sensorOrientation = 90;
    private Rect activeArray;
    private Range<Float> zoomRange;
    private boolean afAuto, afContinuous;
    private int[] nrModes, edgeModes, cacModes;

    // Состояние, которое меняет интерфейс
    public volatile int deviceOrientation = 0;
    private volatile float zoom = 1f;
    public volatile boolean manual = false;
    public volatile int isoManual = -1;          // -1 = авто
    public volatile long expManual = -1;         // нс, -1 = авто
    public volatile float focusManual = -1f;     // диоптрии, -1 = автофокус
    public volatile int awbMode = CaptureRequest.CONTROL_AWB_MODE_AUTO;
    public volatile int evComp = 0;

    private volatile int lastIso = 100;
    private volatile long lastExp = 10_000_000L;
    private MeteringRectangle[] touchRegions;
    private long touchUntil;
    private long lastStatsPost;
    private int pendingOrientation;

    private static Constructor<?> keyCtor;
    public static volatile String vendorStatus = "не проверено";

    public CameraController(Context ctx, Listener listener) {
        this.ctx = ctx.getApplicationContext();
        this.listener = listener;
        this.cm = (CameraManager) ctx.getSystemService(Context.CAMERA_SERVICE);
        this.sp = Prefs.get(ctx);
    }

    // ------------------------------------------------------------------ жизненный цикл

    public void start() {
        if (thread != null) return;
        thread = new HandlerThread("cleancam");
        thread.start();
        bg = new Handler(thread.getLooper());
    }

    public void stop() {
        if (thread == null) return;
        bg.post(this::closeInternal);
        thread.quitSafely();
        try { thread.join(1500); } catch (InterruptedException ignore) { }
        thread = null;
        bg = null;
    }

    public void open(final String id, final SurfaceTexture st) {
        if (bg == null) return;
        bg.post(() -> openInternal(id, st));
    }

    @SuppressLint("MissingPermission")
    private void openInternal(String id, SurfaceTexture st) {
        closeInternal();
        try {
            chars = cm.getCameraCharacteristics(id);
            camId = id;
            Integer facing = chars.get(CameraCharacteristics.LENS_FACING);
            front = facing != null && facing == CameraCharacteristics.LENS_FACING_FRONT;
            Integer so = chars.get(CameraCharacteristics.SENSOR_ORIENTATION);
            sensorOrientation = so != null ? so : 90;
            activeArray = chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);
            zoomRange = Build.VERSION.SDK_INT >= 30 ? chars.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE) : null;
            zoom = 1f;
            int[] af = chars.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES);
            afAuto = contains(af, CaptureRequest.CONTROL_AF_MODE_AUTO);
            afContinuous = contains(af, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
            nrModes = chars.get(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES);
            edgeModes = chars.get(CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES);
            cacModes = chars.get(CameraCharacteristics.COLOR_CORRECTION_AVAILABLE_ABERRATION_MODES);

            StreamConfigurationMap map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            Size jpegSize = pick43(map.getOutputSizes(ImageFormat.JPEG), Long.MAX_VALUE);
            Size previewSize = pick43(map.getOutputSizes(SurfaceTexture.class), 1920L * 1440L);
            st.setDefaultBufferSize(previewSize.getWidth(), previewSize.getHeight());
            previewSurface = new Surface(st);
            jpegReader = ImageReader.newInstance(jpegSize.getWidth(), jpegSize.getHeight(), ImageFormat.JPEG, 3);
            jpegReader.setOnImageAvailableListener(this::onJpeg, bg);
            useYuv = true;
            try {
                Size ys = pick43(map.getOutputSizes(ImageFormat.YUV_420_888), 320L * 240L);
                yuvReader = ImageReader.newInstance(ys.getWidth(), ys.getHeight(), ImageFormat.YUV_420_888, 2);
                yuvReader.setOnImageAvailableListener(this::onYuv, bg);
            } catch (Throwable t) {
                yuvReader = null;
            }

            cm.openCamera(id, stateCallback, bg);
        } catch (Throwable t) {
            fail(id, "не удалось открыть камеру " + id + ": " + t.getMessage(), true);
        }
    }

    private final CameraDevice.StateCallback stateCallback = new CameraDevice.StateCallback() {
        @Override public void onOpened(CameraDevice d) {
            device = d;
            createSession();
        }
        @Override public void onDisconnected(CameraDevice d) {
            d.close();
            if (device == d) device = null;
            fail(camId, "камера занята другим приложением", true);
        }
        @Override public void onError(CameraDevice d, int error) {
            d.close();
            if (device == d) device = null;
            fail(camId, "ошибка камеры " + error, true);
        }
    };

    @SuppressWarnings("deprecation")
    private void createSession() {
        try {
            java.util.List<Surface> outs = new java.util.ArrayList<>(Arrays.asList(previewSurface, jpegReader.getSurface()));
            if (useYuv && yuvReader != null) outs.add(yuvReader.getSurface());
            device.createCaptureSession(outs,
                    new CameraCaptureSession.StateCallback() {
                        @Override public void onConfigured(CameraCaptureSession s) {
                            session = s;
                            updatePreview();
                            final String id = camId;
                            main.post(() -> listener.onCameraReady(id));
                        }
                        @Override public void onConfigureFailed(CameraCaptureSession s) {
                            if (useYuv && yuvReader != null) {
                                useYuv = false;          // без потока гистограммы
                                createSession();
                                return;
                            }
                            fail(camId, "не удалось настроить сессию камеры", true);
                        }
                    }, bg);
        } catch (Throwable t) {
            fail(camId, "сессия: " + t.getMessage(), true);
        }
    }

    private void closeInternal() {
        try { if (session != null) session.close(); } catch (Throwable ignore) { }
        session = null;
        try { if (device != null) device.close(); } catch (Throwable ignore) { }
        device = null;
        try { if (jpegReader != null) jpegReader.close(); } catch (Throwable ignore) { }
        jpegReader = null;
        try { if (yuvReader != null) yuvReader.close(); } catch (Throwable ignore) { }
        yuvReader = null;
        if (previewSurface != null) previewSurface.release();
        previewSurface = null;
        preview = null;
        touchRegions = null;
    }

    private void fail(String id, String msg, boolean openFailed) {
        main.post(() -> listener.onCameraError(id, msg, openFailed));
    }

    // ------------------------------------------------------------------ параметры

    public CameraCharacteristics characteristics() { return chars; }
    public boolean isFront() { return front; }
    public float getZoom() { return zoom; }

    public Range<Float> zoomRange() {
        return zoomRange != null ? zoomRange : new Range<>(1f, 1f);
    }

    public void setZoom(float z) {
        Range<Float> r = zoomRange();
        zoom = Math.max(r.getLower(), Math.min(r.getUpper(), z));
        refresh();
    }

    public void refresh() {
        if (bg != null) bg.post(this::updatePreview);
    }

    private void updatePreview() {
        if (session == null || device == null) return;
        try {
            if (preview == null) {
                preview = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                preview.addTarget(previewSurface);
                if (useYuv && yuvReader != null) preview.addTarget(yuvReader.getSurface());
            }
            applyCommon(preview, false);
            session.setRepeatingRequest(preview.build(), previewCallback, bg);
        } catch (Throwable t) {
            fail(camId, "превью: " + t.getMessage(), false);
        }
    }

    private void applyCommon(CaptureRequest.Builder b, boolean still) {
        b.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO);
        boolean touch = touchRegions != null && System.currentTimeMillis() < touchUntil;

        // Фокус
        Float minFocus = chars.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE);
        if (manual && focusManual >= 0 && minFocus != null && minFocus > 0) {
            b.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF);
            b.set(CaptureRequest.LENS_FOCUS_DISTANCE, focusManual);
        } else if (touch && afAuto) {
            b.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_AUTO);
            b.set(CaptureRequest.CONTROL_AF_REGIONS, touchRegions);
        } else if (afContinuous) {
            b.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
        }

        // Экспозиция
        if (manual && (isoManual > 0 || expManual > 0)) {
            int iso = isoManual > 0 ? isoManual : lastIso;
            long exp = expManual > 0 ? expManual : lastExp;
            if (!still && exp > 100_000_000L) {
                // длинная выдержка: в превью укорачиваем и поднимаем ISO, чтобы не тормозило
                Range<Integer> ir = chars.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE);
                double k = exp / 100_000_000.0;
                iso = (int) Math.min(ir != null ? ir.getUpper() : 3200, iso * k);
                exp = 100_000_000L;
            }
            b.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF);
            b.set(CaptureRequest.SENSOR_SENSITIVITY, iso);
            b.set(CaptureRequest.SENSOR_EXPOSURE_TIME, exp);
            b.set(CaptureRequest.SENSOR_FRAME_DURATION, exp);
        } else {
            b.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON);
            Range<Integer> er = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE);
            int ev = er != null ? Math.max(er.getLower(), Math.min(er.getUpper(), evComp)) : 0;
            b.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, manual ? ev : 0);
            if (touch) b.set(CaptureRequest.CONTROL_AE_REGIONS, touchRegions);
        }

        // Баланс белого
        b.set(CaptureRequest.CONTROL_AWB_MODE, manual ? awbMode : CaptureRequest.CONTROL_AWB_MODE_AUTO);

        // Зум
        if (Build.VERSION.SDK_INT >= 30 && zoomRange != null) {
            b.set(CaptureRequest.CONTROL_ZOOM_RATIO, zoom);
        } else if (activeArray != null && zoom > 1f) {
            int w = (int) (activeArray.width() / zoom), h = (int) (activeArray.height() / zoom);
            int x = (activeArray.width() - w) / 2, y = (activeArray.height() - h) / 2;
            b.set(CaptureRequest.SCALER_CROP_REGION, new Rect(x, y, x + w, y + h));
        }

        // Обработка
        if (still || sp.getBoolean(Prefs.APPLY_PREVIEW, true)) applyProcessing(b);

        if (still) {
            b.set(CaptureRequest.JPEG_ORIENTATION, jpegOrientation());
            b.set(CaptureRequest.JPEG_QUALITY, (byte) Math.max(50, Math.min(100, Prefs.i(sp, Prefs.JPEG_Q, 95))));
        }
    }

    private void applyProcessing(CaptureRequest.Builder b) {
        int nr = Prefs.i(sp, Prefs.NR, 0);
        if (nr >= 0 && contains(nrModes, nr)) b.set(CaptureRequest.NOISE_REDUCTION_MODE, nr);
        int edge = Prefs.i(sp, Prefs.EDGE, 0);
        if (edge >= 0 && contains(edgeModes, edge)) b.set(CaptureRequest.EDGE_MODE, edge);
        int cac = Prefs.i(sp, Prefs.CAC, -1);
        if (cac >= 0 && contains(cacModes, cac)) b.set(CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE, cac);
        if (sp.getBoolean(Prefs.SHARP_ON, true)) {
            CaptureRequest.Key<Integer> k = vendorKey("org.codeaurora.qcamera3.sharpness.strength");
            if (k != null) {
                try {
                    b.set(k, Prefs.i(sp, Prefs.SHARP_VAL, 0));
                    vendorStatus = "работает";
                } catch (Throwable t) {
                    vendorStatus = "тег не принят: " + t.getMessage();
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static CaptureRequest.Key<Integer> vendorKey(String name) {
        try {
            if (keyCtor == null) {
                keyCtor = CaptureRequest.Key.class.getDeclaredConstructor(String.class, Class.class);
                keyCtor.setAccessible(true);
            }
            return (CaptureRequest.Key<Integer>) keyCtor.newInstance(name, Integer.class);
        } catch (Throwable t) {
            vendorStatus = "Android не дал создать vendor-тег: " + t;
            return null;
        }
    }

    private int jpegOrientation() {
        int dev = deviceOrientation;
        if (front) dev = -dev;
        return (sensorOrientation + dev + 360) % 360;
    }

    private final CameraCaptureSession.CaptureCallback previewCallback = new CameraCaptureSession.CaptureCallback() {
        @Override
        public void onCaptureCompleted(CameraCaptureSession s, CaptureRequest req, TotalCaptureResult res) {
            Integer ae = res.get(TotalCaptureResult.CONTROL_AE_MODE);
            Integer iso = res.get(TotalCaptureResult.SENSOR_SENSITIVITY);
            Long exp = res.get(TotalCaptureResult.SENSOR_EXPOSURE_TIME);
            Float fd = res.get(TotalCaptureResult.LENS_FOCUS_DISTANCE);
            if (ae != null && ae != CaptureRequest.CONTROL_AE_MODE_OFF) {
                if (iso != null) lastIso = iso;
                if (exp != null) lastExp = exp;
            }
            long now = System.currentTimeMillis();
            if (now - lastStatsPost > 300) {
                lastStatsPost = now;
                final int fi = iso != null ? iso : 0;
                final long fe = exp != null ? exp : 0;
                final float ff = fd != null ? fd : -1f;
                main.post(() -> listener.onStats(fi, fe, ff));
            }
        }
    };

    // ------------------------------------------------------------------ фокус касанием

    /** nx, ny — координаты касания в долях вида превью (портрет). */
    public void touchFocus(final float nx, final float ny) {
        if (bg == null) return;
        bg.post(() -> {
            if (activeArray == null || session == null) return;
            float sx, sy;
            if (sensorOrientation == 270) { sx = 1f - ny; sy = 1f - nx; }
            else { sx = ny; sy = 1f - nx; }
            float vw = activeArray.width() / Math.max(1f, zoom), vh = activeArray.height() / Math.max(1f, zoom);
            float ox = (activeArray.width() - vw) / 2f, oy = (activeArray.height() - vh) / 2f;
            int cx = (int) (ox + sx * vw), cy = (int) (oy + sy * vh);
            int half = (int) (Math.min(vw, vh) / 10f);
            int l = clamp(cx - half, 0, activeArray.width() - 1), t = clamp(cy - half, 0, activeArray.height() - 1);
            int r = clamp(cx + half, l + 1, activeArray.width()), btm = clamp(cy + half, t + 1, activeArray.height());
            touchRegions = new MeteringRectangle[]{new MeteringRectangle(new Rect(l, t, r, btm), MeteringRectangle.METERING_WEIGHT_MAX)};
            touchUntil = System.currentTimeMillis() + 6000;
            try {
                if (afAuto && !(manual && focusManual >= 0)) {
                    CaptureRequest.Builder b = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                    b.addTarget(previewSurface);
                    applyCommon(b, false);
                    b.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_START);
                    session.capture(b.build(), previewCallback, bg);
                }
            } catch (Throwable ignore) { }
            updatePreview();
            bg.postDelayed(this::touchTimeout, 6100);
        });
    }

    private void touchTimeout() {
        if (touchRegions == null || System.currentTimeMillis() < touchUntil) return;
        touchRegions = null;
        try {
            if (session != null && device != null) {
                CaptureRequest.Builder b = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                b.addTarget(previewSurface);
                applyCommon(b, false);
                b.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_CANCEL);
                session.capture(b.build(), previewCallback, bg);
            }
        } catch (Throwable ignore) { }
        updatePreview();
    }

    // ------------------------------------------------------------------ снимок

    public void takePicture() {
        if (bg == null) return;
        bg.post(() -> {
            if (session == null || device == null || jpegReader == null) return;
            try {
                CaptureRequest.Builder b = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE);
                b.addTarget(jpegReader.getSurface());
                applyCommon(b, true);
                pendingOrientation = jpegOrientation();
                session.capture(b.build(), new CameraCaptureSession.CaptureCallback() {
                    @Override public void onCaptureStarted(CameraCaptureSession s, CaptureRequest r, long ts, long fn) {
                        main.post(listener::onShutter);
                    }
                    @Override public void onCaptureFailed(CameraCaptureSession s, CaptureRequest r, CaptureFailure f) {
                        fail(camId, "снимок не удался (причина " + f.getReason() + ")", false);
                    }
                }, bg);
            } catch (Throwable t) {
                fail(camId, "снимок: " + t.getMessage(), false);
            }
        });
    }

    private void onYuv(ImageReader reader) {
        try (Image img = reader.acquireLatestImage()) {
            if (img == null) return;
            long now = System.currentTimeMillis();
            if (!histogram || now - lastHisto < 150) return;
            lastHisto = now;
            Image.Plane y = img.getPlanes()[0];
            ByteBuffer buf = y.getBuffer();
            int rs = y.getRowStride(), ps = y.getPixelStride(), w = img.getWidth(), h = img.getHeight();
            float[] bins = new float[64];
            for (int row = 0; row < h; row += 3) {
                int base = row * rs;
                for (int col = 0; col < w; col += 3) {
                    int idx = base + col * ps;
                    if (idx >= buf.limit()) break;
                    bins[(buf.get(idx) & 0xFF) >> 2]++;
                }
            }
            main.post(() -> listener.onHistogram(bins));
        } catch (Throwable ignore) {
        }
    }

    private void onJpeg(ImageReader reader) {
        byte[] bytes;
        try (Image img = reader.acquireNextImage()) {
            if (img == null) return;
            ByteBuffer buf = img.getPlanes()[0].getBuffer();
            bytes = new byte[buf.remaining()];
            buf.get(bytes);
        } catch (Throwable t) {
            fail(camId, "чтение JPEG: " + t.getMessage(), false);
            return;
        }
        save(bytes);
    }

    private void save(byte[] jpeg) {
        String name = "IMG_" + new SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(new Date()) + ".jpg";
        ContentResolver cr = ctx.getContentResolver();
        ContentValues v = new ContentValues();
        v.put(MediaStore.Images.Media.DISPLAY_NAME, name);
        v.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
        v.put(MediaStore.Images.Media.RELATIVE_PATH, "DCIM/CleanCam");
        v.put(MediaStore.Images.Media.DATE_TAKEN, System.currentTimeMillis());
        v.put(MediaStore.Images.Media.IS_PENDING, 1);
        Uri uri = null;
        try {
            uri = cr.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
            if (uri == null) throw new IllegalStateException("MediaStore вернул null");
            try (OutputStream os = cr.openOutputStream(uri)) {
                os.write(jpeg);
            }
            ContentValues done = new ContentValues();
            done.put(MediaStore.Images.Media.IS_PENDING, 0);
            cr.update(uri, done, null, null);
        } catch (Throwable t) {
            if (uri != null) try { cr.delete(uri, null, null); } catch (Throwable ignore) { }
            fail(camId, "сохранение: " + t.getMessage(), false);
            return;
        }
        Bitmap thumb = thumbnail(jpeg);
        final Uri fu = uri;
        main.post(() -> listener.onSaved(fu, thumb));
    }

    private Bitmap thumbnail(byte[] jpeg) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inSampleSize = 16;
            Bitmap bm = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, o);
            int rot;
            try {
                ExifInterface ex = new ExifInterface(new ByteArrayInputStream(jpeg));
                switch (ex.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    case ExifInterface.ORIENTATION_ROTATE_90: rot = 90; break;
                    case ExifInterface.ORIENTATION_ROTATE_180: rot = 180; break;
                    case ExifInterface.ORIENTATION_ROTATE_270: rot = 270; break;
                    default: rot = 0;
                }
            } catch (Throwable t) {
                rot = 0;
            }
            if (rot != 0 && bm != null) {
                Matrix m = new Matrix();
                m.postRotate(rot);
                bm = Bitmap.createBitmap(bm, 0, 0, bm.getWidth(), bm.getHeight(), m, true);
            }
            return bm;
        } catch (Throwable t) {
            return null;
        }
    }

    // ------------------------------------------------------------------ утилиты

    private static Size pick43(Size[] sizes, long maxArea) {
        Size best = null, any = null;
        if (sizes == null) return new Size(1440, 1080);
        for (Size s : sizes) {
            long a = (long) s.getWidth() * s.getHeight();
            if (any == null || a > (long) any.getWidth() * any.getHeight()) any = s;
            if (s.getWidth() * 3 != s.getHeight() * 4 || a > maxArea) continue;
            if (best == null || a > (long) best.getWidth() * best.getHeight()) best = s;
        }
        return best != null ? best : any;
    }

    private static boolean contains(int[] arr, int v) {
        if (arr == null) return false;
        for (int x : arr) if (x == v) return true;
        return false;
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    /** Эквивалентное фокусное расстояние (35 мм) по характеристикам камеры, 0 если неизвестно. */
    public static float equivalentMm(CameraManager cm, String id) {
        try {
            CameraCharacteristics c = cm.getCameraCharacteristics(id);
            float[] f = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS);
            android.util.SizeF ps = c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE);
            if (f == null || f.length == 0 || ps == null) return 0;
            double diag = Math.hypot(ps.getWidth(), ps.getHeight());
            return (float) (f[0] * 43.27 / diag);
        } catch (Throwable t) {
            return 0;
        }
    }

    public String id() { return camId; }

    public static String cameraInfo(CameraManager cm, String id) {
        try {
            CameraCharacteristics c = cm.getCameraCharacteristics(id);
            float[] f = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS);
            Integer facing = c.get(CameraCharacteristics.LENS_FACING);
            return (facing != null && facing == CameraMetadata.LENS_FACING_FRONT ? "фронт" : "тыл")
                    + (f != null && f.length > 0 ? ", " + f[0] + " мм" : "");
        } catch (Throwable t) {
            return null;
        }
    }
}
