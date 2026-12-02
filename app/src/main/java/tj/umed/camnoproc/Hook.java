package tj.umed.camnoproc;

import android.hardware.camera2.CaptureRequest;
import android.os.Build;
import android.util.Log;

import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XSharedPreferences;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * Перехватывает CaptureRequest.Builder.build() в com.android.camera и перед сборкой
 * запроса выставляет параметры обработки — в логическую камеру И во все физические
 * (в режиме Авто 13 Ultra телемодули работают как физические камеры внутри SAT-камеры,
 * и их настройки хранятся отдельно).
 */
public class Hook implements IXposedHookLoadPackage {

    static final String TAG = "CamNoProc";
    static final String MODULE_PKG = "tj.umed.camnoproc";
    static final String CAMERA_PKG = "com.android.camera";

    private XSharedPreferences prefs;
    private long lastPrefsCheck = 0;
    private final Map<String, CaptureRequest.Key<?>> keyCache = new HashMap<>();
    private final Set<String> failed = new HashSet<>();
    private Constructor<?> keyCtor;
    private int previewLogged = 0;
    private List<Params.Custom> custom = new ArrayList<>();
    private String customSrc = null;

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lp) {
        if (!CAMERA_PKG.equals(lp.packageName)) return;

        prefs = new XSharedPreferences(MODULE_PKG, "settings");
        log("загружен в " + lp.processName + ", настройки читаются: " + prefs.getFile().canRead()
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
                    applyAll((CaptureRequest.Builder) param.thisObject);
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
        log("хук CaptureRequest.Builder.build() установлен (v0.4, логическая + физические камеры)");
    }

    // ------------------------------------------------------------------ настройки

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

    // ------------------------------------------------------------------ применение

    private void applyAll(CaptureRequest.Builder bld) {
        refreshPrefs();
        if (!b("enabled", true)) return;

        Integer intent = null;
        try { intent = bld.get(CaptureRequest.CONTROL_CAPTURE_INTENT); } catch (Throwable ignore) { }
        if (b("only_still", false) && !isStill(intent)) return;

        String src = prefs.getString("custom_tags", "");
        if (!src.equals(customSrc)) {
            customSrc = src;
            List<String> err = new ArrayList<>();
            custom = Params.parseCustom(src, err);
            for (String e : err) log("свои теги, " + e);
        }

        apply(bld, null);
        if (b("physical", true)) {
            for (String pid : physicalIds(bld)) apply(bld, pid);
        }
    }

    /** pid == null — логическая камера, иначе физическая. */
    private void apply(CaptureRequest.Builder bld, String pid) {
        int nr = i("nr_mode", 0);
        if (nr >= 0) set(bld, pid, CaptureRequest.NOISE_REDUCTION_MODE, nr);
        int edge = i("edge_mode", 0);
        if (edge >= 0) set(bld, pid, CaptureRequest.EDGE_MODE, edge);
        int cac = i("cac_mode", -1);
        if (cac >= 0) set(bld, pid, CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE, cac);

        applyTag(bld, pid, Params.SHARP);
        for (Params.Tag t : Params.TAGS) applyTag(bld, pid, t);
        for (Params.Custom c : custom) setVendorObj(bld, pid, c.name, c.type, c.value);
    }

    private void applyTag(CaptureRequest.Builder bld, String pid, Params.Tag t) {
        if (!b(t.id + "_on", t.defOn)) return;
        Object v;
        try {
            v = Params.parse(t.type, prefs.getString(t.id + "_val", t.defVal).trim());
        } catch (Throwable e) {
            once(t.id + "_val", e);
            return;
        }
        setVendorObj(bld, pid, t.name, t.type, v);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void setVendorObj(CaptureRequest.Builder bld, String pid, String name, char type, Object value) {
        Class c = Params.cls(type);
        if (c == null) return;
        CaptureRequest.Key k = vkey(name, c);
        if (k == null) return;
        set(bld, pid, k, value);
    }

    private <T> void set(CaptureRequest.Builder bld, String pid, CaptureRequest.Key<T> key, T value) {
        String id = key.getName() + (pid == null ? "" : "@" + pid);
        if (failed.contains(id)) return;
        try {
            if (pid == null) {
                bld.set(key, value);
            } else if (Build.VERSION.SDK_INT >= 28) {
                bld.setPhysicalCameraKey(key, value, pid);
            }
        } catch (Throwable t) {
            failed.add(id);
            log("не принят " + id + ": " + t);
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

    @SuppressWarnings("unchecked")
    private Set<String> physicalIds(CaptureRequest.Builder bld) {
        try {
            Object req = XposedHelpers.getObjectField(bld, "mRequest");
            Map<String, ?> map = (Map<String, ?>) XposedHelpers.getObjectField(req, "mPhysicalCameraSettings");
            if (map == null || map.size() <= 1) return Collections.emptySet();
            Object logical = XposedHelpers.getObjectField(req, "mLogicalCameraId");
            Set<String> out = new HashSet<>(map.keySet());
            out.remove(logical);
            return out;
        } catch (Throwable t) {
            once("physicalIds", t);
            return Collections.emptySet();
        }
    }

    private void once(String what, Throwable t) {
        if (failed.add(what)) log(what + ": " + t);
    }

    // ------------------------------------------------------------------ лог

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
        sb.append(" physical=").append(physicalOf(r));
        Log.i(TAG, sb.toString());
        if (still) journal(sb.toString());

        if (still && b("dump_full", false)) {
            StringBuilder all = new StringBuilder("FULL:");
            for (CaptureRequest.Key<?> k : r.getKeys()) {
                all.append(' ').append(k.getName()).append('=').append(safe(r, k));
                if (all.length() > 3500) { Log.i(TAG, all.toString()); all.setLength(0); all.append("FULL+:"); }
            }
            Log.i(TAG, all.toString());
        }
    }

    // ------------------------------------------------------------------ журнал снимков

    static final String JOURNAL = "/data/data/" + CAMERA_PKG + "/files/camnoproc_shots.log";
    private long lastJournal = 0;

    /** Пишет в файл время снимка, что реально ушло в запрос, и какие свойства драйвера стоят. */
    private void journal(String request) {
        try {
            long now = System.currentTimeMillis();
            java.io.File f = new java.io.File(JOURNAL);
            java.io.File dir = f.getParentFile();
            if (dir != null && !dir.exists()) dir.mkdirs();
            if (f.length() > 512 * 1024) f.renameTo(new java.io.File(JOURNAL + ".old"));
            StringBuilder sb = new StringBuilder();
            if (now - lastJournal > 1500) {
                sb.append("\n=== ").append(new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS",
                        java.util.Locale.US).format(new java.util.Date(now))).append(" ===\n");
                sb.append("module: enabled=").append(b("enabled", true))
                        .append(" physical=").append(b("physical", true))
                        .append(" only_still=").append(b("only_still", false))
                        .append(" nr_mode=").append(i("nr_mode", 0))
                        .append(" edge_mode=").append(i("edge_mode", 0))
                        .append(" cac_mode=").append(i("cac_mode", -1));
                sb.append(' ').append(Params.SHARP.id).append('=')
                        .append(b(Params.SHARP.id + "_on", Params.SHARP.defOn) ? prefs.getString(Params.SHARP.id + "_val", Params.SHARP.defVal) : "-");
                for (Params.Tag t : Params.TAGS)
                    sb.append(' ').append(t.id).append('=')
                            .append(b(t.id + "_on", t.defOn) ? prefs.getString(t.id + "_val", t.defVal) : "-");
                sb.append('\n');
                StringBuilder props = new StringBuilder();
                for (Params.Prop p : Params.PROPS) {
                    String v = sysprop(p.name);
                    if (v != null && !v.isEmpty()) props.append(' ').append(p.name).append('=').append(v);
                }
                sb.append("hal props:").append(props.length() == 0 ? " (нет или не читаются)" : props).append('\n');
            }
            lastJournal = now;
            sb.append("request: ").append(request).append('\n');
            java.io.FileWriter w = new java.io.FileWriter(f, true);
            w.write(sb.toString());
            w.close();
        } catch (Throwable t) {
            once("journal", t);
        }
    }

    private static String sysprop(String name) {
        try {
            Class<?> c = Class.forName("android.os.SystemProperties");
            return (String) c.getMethod("get", String.class, String.class).invoke(null, name, "");
        } catch (Throwable t) {
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private String physicalOf(CaptureRequest r) {
        try {
            Map<String, ?> map = (Map<String, ?>) XposedHelpers.getObjectField(r, "mPhysicalCameraSettings");
            return map == null ? "-" : String.valueOf(map.keySet());
        } catch (Throwable t) {
            return "?";
        }
    }

    private void reportTag(StringBuilder sb, CaptureRequest r, String label, String name, char type) {
        Class<?> c = Params.cls(type);
        if (c == null || failed.contains(name)) return;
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
