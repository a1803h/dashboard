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

    /** Системное свойство драйвера камеры (HAL), выставляется через root. */
    public static final class Prop {
        public final String id, name, label, defVal, hint;
        public final boolean risky;
        Prop(String id, String name, String label, String defVal, boolean risky, String hint) {
            this.id = id; this.name = name; this.label = label; this.defVal = defVal;
            this.risky = risky; this.hint = hint;
        }
    }

    // Имена найдены в библиотеках /odm/lib64/camera/plugins и /vendor/lib64 (ishtar, MIUI 14).
    // Точное действие значений не документировано — проверять по одному.
    public static final Prop[] PROPS = {
            new Prop("p_depurple", "persist.vendor.camera.miaidepurple.disable_depurple",
                    "Depurple в драйвере: выключить", "1", false, "плагин depurple"),
            new Prop("p_hdralgo", "persist.vendor.camera.capture.bypass.hdralgo",
                    "HDR-алгоритм снимка: обход", "1", false, "RAW HDR / подъём теней"),
            new Prop("p_aiie", "persist.vendor.aiie_enhance.ratio",
                    "AI-улучшение (AIIE): сила", "0", false, "0 — предположительно без улучшения"),
            new Prop("p_mfnrsharp", "persist.vendor.camera.mfnrsharpMiAlgo",
                    "Резкость после MFNR (MiAlgo)", "0", false, null),
            new Prop("p_sll", "persist.vendor.camera.sll.bypass",
                    "Ночной ArcSoft SLL: обход", "1", false, null),
            new Prop("p_snsc", "persist.vendor.camera.snsc.bypass.enable",
                    "SNSC (сцена/ночь): обход", "1", false, null),
            new Prop("p_sd", "persist.vendor.mialgo.sd.bypass",
                    "Распознавание сцены (SD): обход", "1", false, null),
            new Prop("p_engine", "persist.vendor.camera.mialgoengine.bypass",
                    "ВЕСЬ движок MIVI: обход", "1", true,
                    "ЭКСПЕРИМЕНТ: может сломать сохранение фото. Включать последним"),
    };

    /** Строки "имя=значение" для своих свойств. */
    public static List<String[]> parseProps(String text, List<String> errors) {
        List<String[]> out = new ArrayList<>();
        if (text == null) return out;
        int ln = 0;
        for (String raw : text.split("\n")) {
            ln++;
            String s = raw.trim();
            if (s.isEmpty() || s.startsWith("#")) continue;
            int e = s.indexOf('=');
            String n = e > 0 ? s.substring(0, e).trim() : "";
            String v = e > 0 ? s.substring(e + 1).trim() : "";
            if (!n.matches("[A-Za-z0-9_.\\-]+") || !v.matches("[A-Za-z0-9_.,:\\-]*")) {
                if (errors != null) errors.add("строка " + ln + ": нужно имя=значение (латиница, цифры, . _ -)");
                continue;
            }
            out.add(new String[]{n, v});
        }
        return out;
    }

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
