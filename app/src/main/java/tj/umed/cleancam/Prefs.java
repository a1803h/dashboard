package tj.umed.cleancam;

import android.content.Context;
import android.content.SharedPreferences;

/** Ключи и значения по умолчанию настроек CleanCam. */
public final class Prefs {

    public static SharedPreferences get(Context c) {
        return c.getSharedPreferences("settings", Context.MODE_PRIVATE);
    }

    public static int i(SharedPreferences sp, String key, int def) {
        try { return Integer.parseInt(sp.getString(key, String.valueOf(def)).trim()); }
        catch (Throwable t) { return def; }
    }

    // Обработка ISP (Qualcomm)
    public static final String NR = "nr_mode";          // -1 = как в драйвере
    public static final String EDGE = "edge_mode";
    public static final String CAC = "cac_mode";
    public static final String SHARP_ON = "sharp_on";
    public static final String SHARP_VAL = "sharp_val";
    public static final String APPLY_PREVIEW = "apply_preview";
    public static final String JPEG_Q = "jpeg_q";

    // Интерфейс
    public static final String GRID = "grid";
    public static final String SOUND = "sound";
    public static final String VOL_SHUTTER = "vol_shutter";
    public static final String LEVEL = "level";
    public static final String HISTO = "histo";
    public static final String TIMER = "timer";

    // ID камер Xiaomi 13 Ultra (ishtar): 0 — основная (логическая), 2 — широкая,
    // 3 — 3.2x, 4 — 5x, 1 — фронтальная. Можно поменять в настройках.
    public static final String ID_UW = "id_uw", ID_MAIN = "id_main", ID_TELE = "id_tele",
            ID_PERI = "id_peri", ID_FRONT = "id_front";
    public static final String DEF_UW = "2", DEF_MAIN = "0", DEF_TELE = "3", DEF_PERI = "4", DEF_FRONT = "1";

    public static final String[] MODE_LABELS = {"OFF — выключено", "FAST", "HIGH_QUALITY", "MINIMAL", "ZERO_SHUTTER_LAG", "Как в драйвере"};
    public static final String[] MODE_VALUES = {"0", "1", "2", "3", "4", "-1"};
    public static final String[] MODE_SHORT = {"OFF", "FAST", "HQ", "MIN", "ZSL"};

    public static String shortMode(int v) {
        return v >= 0 && v < MODE_SHORT.length ? MODE_SHORT[v] : "драйв.";
    }

    private Prefs() { }
}
