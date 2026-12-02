package tj.umed.camdiag;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.pm.PackageManager;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;

import java.io.File;
import java.io.FileWriter;
import java.io.PrintWriter;
import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Снимает через Camera2 API всё, что видно обычному приложению:
 * характеристики всех камер (включая скрытые и физические),
 * vendor-ключи, доступные ключи запросов/результатов/сессии
 * и значения по умолчанию в шаблонах запросов (PREVIEW, STILL_CAPTURE...).
 */
public class CharDumper {

    public interface Logger { void log(String s); }

    private final Context ctx;
    private final File dir;
    private final Logger log;

    public CharDumper(Context ctx, File dir, Logger log) {
        this.ctx = ctx;
        this.dir = dir;
        this.log = log;
    }

    public void dumpAll() throws Exception {
        CameraManager cm = (CameraManager) ctx.getSystemService(Context.CAMERA_SERVICE);
        String[] ids = cm.getCameraIdList();
        log.log("Camera2: видимые ID = " + Arrays.toString(ids));

        Set<String> visible = new LinkedHashSet<>(Arrays.asList(ids));
        Set<String> all = new LinkedHashSet<>(visible);
        for (int i = 0; i < 128; i++) {
            String s = String.valueOf(i);
            if (all.contains(s)) continue;
            try {
                cm.getCameraCharacteristics(s);
                all.add(s);
            } catch (Throwable ignore) {
            }
        }
        log.log("Camera2: доступные по прямому запросу ID = " + all);

        PrintWriter sum = new PrintWriter(new FileWriter(new File(dir, "summary.txt")));
        sum.println("Build: " + Build.MANUFACTURER + " / " + Build.MODEL + " / " + Build.DEVICE
                + " / SDK " + Build.VERSION.SDK_INT + " / " + Build.DISPLAY);
        sum.println("Fingerprint: " + Build.FINGERPRINT);
        sum.println("Visible IDs: " + visible);
        sum.println("All probed IDs: " + all);
        sum.println();

        Set<String> physical = new LinkedHashSet<>();
        for (String id : all) {
            dumpChars(cm, id, visible.contains(id) ? "listed" : "hidden", sum, physical);
        }
        for (String pid : physical) {
            if (all.contains(pid)) continue;
            dumpChars(cm, pid, "physical-only", sum, null);
        }
        sum.close();

        if (ctx.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            for (String id : all) {
                dumpTemplates(cm, id);
            }
        } else {
            log.log("Camera2: нет разрешения CAMERA — шаблоны запросов пропущены");
        }
        log.log("Camera2: готово → " + dir.getAbsolutePath());
    }

    private void dumpChars(CameraManager cm, String id, String kind, PrintWriter sum, Set<String> physicalOut) {
        try {
            CameraCharacteristics cc = cm.getCameraCharacteristics(id);
            PrintWriter w = new PrintWriter(new FileWriter(new File(dir, "chars_" + safe(id) + ".txt")));
            w.println("# camera " + id + " (" + kind + ")");

            TreeMap<String, String> sorted = new TreeMap<>();
            int vendorKeys = 0;
            for (CameraCharacteristics.Key<?> k : cc.getKeys()) {
                String v;
                try {
                    v = fmt(cc.get(k));
                } catch (Throwable t) {
                    v = "<error " + t + ">";
                }
                sorted.put(k.getName(), v);
                if (!k.getName().startsWith("android.")) vendorKeys++;
            }
            w.println("\n## Characteristics (" + sorted.size() + ", vendor=" + vendorKeys + ")");
            for (String n : sorted.keySet()) w.println(n + " = " + sorted.get(n));

            w.println("\n## AvailableCaptureRequestKeys");
            for (CaptureRequest.Key<?> k : cc.getAvailableCaptureRequestKeys()) w.println(k.getName());
            w.println("\n## AvailableCaptureResultKeys");
            for (Object k : cc.getAvailableCaptureResultKeys()) w.println(keyName(k));

            List<String> phys = new ArrayList<>();
            if (Build.VERSION.SDK_INT >= 28) {
                w.println("\n## AvailableSessionKeys");
                List<CaptureRequest.Key<?>> sk = cc.getAvailableSessionKeys();
                if (sk != null) for (CaptureRequest.Key<?> k : sk) w.println(k.getName());
                w.println("\n## AvailablePhysicalCameraRequestKeys");
                List<CaptureRequest.Key<?>> pk = cc.getAvailablePhysicalCameraRequestKeys();
                if (pk != null) for (CaptureRequest.Key<?> k : pk) w.println(k.getName());
                phys.addAll(cc.getPhysicalCameraIds());
                w.println("\n## PhysicalCameraIds = " + phys);
                if (physicalOut != null) physicalOut.addAll(phys);
            }
            w.close();

            sum.println("[" + id + "] " + kind
                    + " facing=" + cc.get(CameraCharacteristics.LENS_FACING)
                    + " hwLevel=" + cc.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)
                    + " focal=" + fmt(cc.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS))
                    + " NR=" + fmt(cc.get(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES))
                    + " EDGE=" + fmt(cc.get(CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES))
                    + " caps=" + fmt(cc.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES))
                    + " physical=" + phys
                    + " keys=" + sorted.size() + " vendorKeys=" + vendorKeys);
            log.log("Camera2: [" + id + "] " + kind + ", ключей " + sorted.size() + " (vendor " + vendorKeys + ")");
        } catch (Throwable t) {
            sum.println("[" + id + "] " + kind + " ERROR " + t);
            log.log("Camera2: [" + id + "] ошибка " + t);
        }
    }

    @SuppressLint("MissingPermission")
    private void dumpTemplates(CameraManager cm, String id) {
        HandlerThread ht = new HandlerThread("cam-" + id);
        ht.start();
        Handler h = new Handler(ht.getLooper());
        final CameraDevice[] dev = new CameraDevice[1];
        final String[] err = new String[1];
        final CountDownLatch latch = new CountDownLatch(1);
        try {
            cm.openCamera(id, new CameraDevice.StateCallback() {
                @Override public void onOpened(CameraDevice d) { dev[0] = d; latch.countDown(); }
                @Override public void onDisconnected(CameraDevice d) { d.close(); err[0] = "disconnected"; latch.countDown(); }
                @Override public void onError(CameraDevice d, int e) { d.close(); err[0] = "error " + e; latch.countDown(); }
            }, h);
            latch.await(6, TimeUnit.SECONDS);
            if (dev[0] == null) {
                log.log("Camera2: [" + id + "] открыть не удалось: " + err[0]);
                return;
            }
            PrintWriter w = new PrintWriter(new FileWriter(new File(dir, "templates_" + safe(id) + ".txt")));
            int[] t = {1, 2, 3, 4, 5, 6};
            String[] tn = {"PREVIEW", "STILL_CAPTURE", "RECORD", "VIDEO_SNAPSHOT", "ZERO_SHUTTER_LAG", "MANUAL"};
            for (int i = 0; i < t.length; i++) {
                w.println("\n## TEMPLATE_" + tn[i]);
                try {
                    CaptureRequest r = dev[0].createCaptureRequest(t[i]).build();
                    TreeMap<String, String> m = new TreeMap<>();
                    for (CaptureRequest.Key<?> k : r.getKeys()) {
                        String v;
                        try { v = fmt(r.get(k)); } catch (Throwable e) { v = "<error " + e + ">"; }
                        m.put(k.getName(), v);
                    }
                    for (String n : m.keySet()) w.println(n + " = " + m.get(n));
                } catch (Throwable e) {
                    w.println("<unsupported: " + e + ">");
                }
            }
            w.close();
            log.log("Camera2: [" + id + "] шаблоны запросов сохранены");
        } catch (Throwable e) {
            log.log("Camera2: [" + id + "] шаблоны: " + e);
        } finally {
            if (dev[0] != null) try { dev[0].close(); } catch (Throwable ignore) { }
            ht.quitSafely();
        }
    }

    private static String keyName(Object k) {
        try {
            return (String) k.getClass().getMethod("getName").invoke(k);
        } catch (Throwable t) {
            return String.valueOf(k);
        }
    }

    private static String safe(String s) {
        return s.replaceAll("[^A-Za-z0-9_.-]", "_");
    }

    static String fmt(Object o) {
        if (o == null) return "null";
        if (o.getClass().isArray()) {
            int n = Array.getLength(o);
            int lim = Math.min(n, 4096);
            StringBuilder sb = new StringBuilder("[");
            for (int i = 0; i < lim; i++) {
                if (i > 0) sb.append(", ");
                sb.append(fmt(Array.get(o, i)));
            }
            if (n > lim) sb.append(", ...(").append(n).append(")");
            return sb.append("]").toString();
        }
        return String.valueOf(o).replace("\n", " | ");
    }
}
