package tj.umed.camnoproc;

import java.util.ArrayList;
import java.util.List;

/** Общие для UI и хука описания параметров. */
public final class Params {

    /** Vendor-тег: переключатель "<id>_on" и значение "<id>_val" в настройках. */
    public static final class Tag {
        public final String id, name, label, hint;
        public final char type;          // 'b' byte, 'i' int32, 'f' float, 'l' int64
        public final boolean defOn;
        public final String defVal;

        Tag(String id, String name, char type, String label, boolean defOn, String defVal, String hint) {
            this.id = id; this.name = name; this.type = type; this.label = label;
            this.defOn = defOn; this.defVal = defVal; this.hint = hint;
        }
    }

    // Типы проверены по dumpsys media.camera Xiaomi 13 Ultra (ishtar), MIUI 14
    public static final Tag SHARP = new Tag("sharp", "org.codeaurora.qcamera3.sharpness.strength", 'i',
            "Резкость Qualcomm", true, "0",
            "В Авто MIUI ставит 1 (шкала Qualcomm 0…6), 0 = минимум этой шкалы. "
            + "В Про ползунок шлёт свою шкалу (-50…+50)");

    public static final Tag[] TAGS = {
            new Tag("mfnr", "xiaomi.mfnr.enabled", 'b',
                    "MFNR Xiaomi (многокадровый шумодав)", true, "0", "0 = выкл, 1 = вкл"),
            new Tag("qcmfnr", "org.codeaurora.qcamera3.sessionParameters.enableMFNR", 'i',
                    "MFNR Qualcomm (параметр сессии)", true, "0",
                    "0 = выкл. Если камера начнёт глючить — снимите переключатель"),
            new Tag("sr", "xiaomi.superResolution.enabled", 'b',
                    "Super Resolution (зум)", true, "0", "0 = выкл"),
            new Tag("aiie", "xiaomi.ai.asd.aiieEnable", 'b',
                    "AI-улучшение изображения (AIIE)", true, "0", "0 = выкл"),
            new Tag("depurple", "xiaomi.depurple.enabled", 'b',
                    "Подавление фиолетовой каймы", false, "0", "0 = выкл"),
            new Tag("hdr", "xiaomi.hdr.enabled", 'b',
                    "HDR", false, "0", "0 = выкл"),
            new Tag("supernight", "xiaomi.supernight.enabled", 'b',
                    "Авто-ночной режим SuperNight", false, "0", "0 = запретить (в темноте MIUI включает его сама)"),
            new Tag("mivinight", "xiaomi.mivi.supernight.mode", 'b',
                    "  …режим MIVI SuperNight", false, "0", "0 = выкл. Включайте вместе с предыдущим"),
            new Tag("lls", "xiaomi.imageQuality.forceDisableLLS", 'b',
                    "Запрет ночного режима LLS (ArcSoft)", false, "1", "1 = запретить"),
    };

    /** Стандартные режимы Camera2: значение -1 = не трогать. */
    public static final String[] MODE_LABELS = {"OFF (0)", "FAST (1)", "HIGH_QUALITY (2)", "MINIMAL (3)", "Не трогать (как в MIUI)"};
    public static final String[] MODE_VALUES = {"0", "1", "2", "3", "-1"};

    /** Строка пользовательского тега: "имя:тип=значение", тип b/i/f/l. */
    public static final class Custom {
        public final String name; public final char type; public final Object value;
        Custom(String n, char t, Object v) { name = n; type = t; value = v; }
    }

    public static List<Custom> parseCustom(String text, List<String> errors) {
        List<Custom> out = new ArrayList<>();
        if (text == null) return out;
        int ln = 0;
        for (String raw : text.split("\n")) {
            ln++;
            String s = raw.trim();
            if (s.isEmpty() || s.startsWith("#")) continue;
            try {
                int c = s.indexOf(':'), e = s.indexOf('=');
                if (c <= 0 || e <= c + 1) throw new IllegalArgumentException("формат имя:тип=значение");
                String name = s.substring(0, c).trim();
                char t = Character.toLowerCase(s.substring(c + 1, e).trim().charAt(0));
                Object v = parse(t, s.substring(e + 1).trim());
                out.add(new Custom(name, t, v));
            } catch (Throwable x) {
                if (errors != null) errors.add("строка " + ln + ": " + x.getMessage());
            }
        }
        return out;
    }

    public static Object parse(char t, String v) {
        switch (t) {
            case 'b': return (byte) Integer.parseInt(v);
            case 'i': return Integer.parseInt(v);
            case 'f': return Float.parseFloat(v);
            case 'l': return Long.parseLong(v);
            default: throw new IllegalArgumentException("тип '" + t + "' (нужно b, i, f или l)");
        }
    }

    public static Class<?> cls(char t) {
        switch (t) {
            case 'b': return Byte.class;
            case 'i': return Integer.class;
            case 'f': return Float.class;
            case 'l': return Long.class;
            default: return null;
        }
    }

    private Params() { }
}
