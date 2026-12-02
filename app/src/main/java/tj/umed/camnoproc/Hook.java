package tj.umed.camnoproc;

import android.hardware.camera2.CaptureRequest;
import android.util.Log;

import java.lang.reflect.Constructor;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XSharedPreferences;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * Перехватывает CaptureRequest.Builder.build() в com.android.camera
 * и перед сборкой запроса выставляет параметры обработки:
 * NR/EDGE (стандартные ключи), резкость Qualcomm, MFNR, SR, AI-улучшение Xiaomi и др.
 *
 * Типы vendor-тегов взяты из dumpsys media.camera Xiaomi 13 Ultra (ishtar):
 *   org.codeaurora.qcamera3.sharpness.strength            int32
 *   org.codeaurora.qcamera3.sessionParameters.enableMFNR   int32
 *   xiaomi.mfnr.enabled / superResolution.enabled /
 *   ai.asd.aiieEnable / depurple.enabled / hdr.enabled /
 *   imageQuality.forceDisableLLS                           byte
 */
public class Hook implements IXposedHookLoadPackage {

    static final String TAG = "CamNoProc";
    static final String MODULE_PKG = "tj.umed.camnoproc";
    static final String CAMERA_PKG = "com.android.camera";

    private XSharedPreferences prefs;
    private long lastPrefsCheck = 0;
    private final Map<String, CaptureRequest.Key<?>> keyCache = new HashMap<>();
    private final Set<String> failedKeys = new HashSet<>();
    private Constructor<?> keyCtor;
    private int previewLogged = 0;

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lp) {
        if (!CAMERA_PKG.equals(lp.packageName)) return;

        prefs = new XSharedPreferences(MODULE_PKG, "settings");
        boolean readable = prefs.getFile().canRead();
        log("загружен в " + lp.processName + ", настройки читаются: " + readable
                + " (" + prefs.getFile().getPath() + ")");

        try {
            keyCtor = XposedHelpers.findConstructorExact(CaptureRequest.Key.class, String.class, Class.class);
            keyCtor.setAccessible(true);
        } catch (Throwable t) {
            log("нет конструктора CaptureRequest.Key(String, Class): " + t);
        }

        XposedHelpers.findAndHookMethod(CaptureRequest.Builder.class, "build", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                try {
                    apply((CaptureRequest.Builder) param.thisObject);
                } catch (Throwable t) {
                    log("apply: " + t);
                }
            }

            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                try {
                    Object r = param.getResult();
                    if (r instanceof CaptureRequest) report((CaptureRequest) r);
                } catch (Throwable t) {
                    log("report: " + t);
                }
            }
        });
        log("хук CaptureRequest.Builder.build() установлен");
    }

    // ------------------------------------------------------------------

    private void refreshPrefs() {
        long now = System.currentTimeMillis();
        if (now - lastPrefsCheck < 1000) return;
        lastPrefsCheck = now;
        if (prefs.hasFileChanged()) {
            prefs.reload();
            Log.i(TAG, "настройки перечитаны");
        }
    }

    private boolean b(String k, boolean def) { return prefs.getBoolean(k, def); }

    private int i(String k, int def) {
        try { return Integer.parseInt(prefs.getString(k, String.valueOf(def)).trim()); }
        catch (Throwable t) { return def; }
    }

    private static boolean isStill(Integer intent) {
        // STILL_CAPTURE=2, VIDEO_SNAPSHOT=4, ZERO_SHUTTER_LAG=5, MANUAL=6
        return intent != null && (intent == 2 || intent == 4 || intent == 5 || intent == 6);
    }

    private java.util.List<Params.Custom> custom = new java.util.ArrayList<>();
    private String customSrc = null;

    private void apply(CaptureRequest.Builder bld) {
        refreshPrefs();
        if (!b("enabled", true)) return;

        Integer intent = null;
        try { intent = bld.get(CaptureRequest.CONTROL_CAPTURE_INTENT); } catch (Throwable ignore) { }
        if (b("only_still", false) && !isStill(intent)) return;

        int nr = i("nr_mode", 0);
        if (nr >= 0) setStd(bld, CaptureRequest.NOISE_REDUCTION_MODE, nr);
        int edge = i("edge_mode", 0);
        if (edge >= 0) setStd(bld, CaptureRequest.EDGE_MODE, edge);
        int cac = i("cac_mode", -1);
        if (cac >= 0) setStd(bld, CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE, cac);

        applyTag(bld, Params.SHARP);
        for (Params.Tag t : Params.TAGS) applyTag(bld, t);

        String src = prefs.getString("custom_tags", "");
        if (!src.equals(customSrc)) {
            customSrc = src;
            java.util.List<String> err = new java.util.ArrayList<>();
            custom = Params.parseCustom(src, err);
            for (String e : err) log("свои теги, " + e);
        }
        for (Params.Custom c : custom) setVendorObj(bld, c.name, c.type, c.value);
    }

    private void applyTag(CaptureRequest.Builder bld, Params.Tag t) {
        if (!b(t.id + "_on", t.defOn)) return;
        Object v;
        try {
            v = Params.parse(t.type, prefs.getString(t.id + "_val", t.defVal).trim());
        } catch (Throwable e) {
            once(t.id + "_val", e);
            return;
        }
        setVendorObj(bld, t.name, t.type, v);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void setVendorObj(CaptureRequest.Builder bld, String name, char type, Object value) {
        Class c = Params.cls(type);
        if (c == null) return;
        setVendor(bld, name, c, value);
    }

    private <T> void setStd(CaptureRequest.Builder bld, CaptureRequest.Key<T> key, T value) {
        try {
            bld.set(key, value);
        } catch (Throwable t) {
            once(key.getName(), t);
        }
    }

    @SuppressWarnings("unchecked")
    private <T> CaptureRequest.Key<T> vkey(String name, Class<T> type) {
        String id = name + "#" + type.getSimpleName();
        CaptureRequest.Key<?> k = keyCache.get(id);
        if (k == null && keyCtor != null) {
            try {
                k = (CaptureRequest.Key<?>) keyCtor.newInstance(name, type);
                keyCache.put(id, k);
            } catch (Throwable t) {
                once(id, t);
            }
        }
        return (CaptureRequest.Key<T>) k;
    }

    private <T> void setVendor(CaptureRequest.Builder bld, String name, Class<T> type, T value) {
        if (failedKeys.contains(name)) return;
        CaptureRequest.Key<T> k = vkey(name, type);
        if (k == null) return;
        try {
            bld.set(k, value);
        } catch (Throwable t) {
            failedKeys.add(name);
            log("тег " + name + " не принят: " + t);
        }
    }

    private void once(String what, Throwable t) {
        if (failedKeys.add(what)) log(what + ": " + t);
    }

    // ------------------------------------------------------------------

    private void report(CaptureRequest r) {
        if (!b("verbose", true)) return;
        Integer intent = null;
        try { intent = r.get(CaptureRequest.CONTROL_CAPTURE_INTENT); } catch (Throwable ignore) { }
        boolean still = isStill(intent);
        if (!still) {
            if (previewLogged >= 3) return;
            previewLogged++;
        }
        StringBuilder sb = new StringBuilder(still ? "STILL" : "PREVIEW");
        sb.append(" intent=").append(intent);
        sb.append(" NR=").append(safe(r, CaptureRequest.NOISE_REDUCTION_MODE));
        sb.append(" EDGE=").append(safe(r, CaptureRequest.EDGE_MODE));
        sb.append(" CAC=").append(safe(r, CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE));
        reportTag(sb, r, Params.SHARP.id, Params.SHARP.name, Params.SHARP.type);
        for (Params.Tag t : Params.TAGS) reportTag(sb, r, t.id, t.name, t.type);
        for (Params.Custom c : custom) reportTag(sb, r, c.name, c.name, c.type);
        Log.i(TAG, sb.toString());

        if (still && b("dump_full", false)) {
            StringBuilder all = new StringBuilder("FULL:");
            for (CaptureRequest.Key<?> k : r.getKeys()) {
                all.append(' ').append(k.getName()).append('=').append(safe(r, k));
                if (all.length() > 3500) { Log.i(TAG, all.toString()); all.setLength(0); all.append("FULL+:"); }
            }
            Log.i(TAG, all.toString());
        }
    }

    private void reportTag(StringBuilder sb, CaptureRequest r, String label, String name, char type) {
        Class<?> c = Params.cls(type);
        if (c == null || failedKeys.contains(name)) return;
        CaptureRequest.Key<?> k = vkey(name, c);
        if (k != null) sb.append(' ').append(label).append('=').append(safe(r, k));
    }

    private static String safe(CaptureRequest r, CaptureRequest.Key<?> k) {
        try {
            Object v = r.get(k);
            if (v instanceof int[]) return java.util.Arrays.toString((int[]) v);
            if (v instanceof byte[]) return java.util.Arrays.toString((byte[]) v);
            if (v instanceof float[]) return java.util.Arrays.toString((float[]) v);
            if (v instanceof long[]) return java.util.Arrays.toString((long[]) v);
            return String.valueOf(v);
        } catch (Throwable t) {
            return "?";
        }
    }

    static void log(String s) {
        Log.i(TAG, s);
        XposedBridge.log(TAG + ": " + s);
    }
}
