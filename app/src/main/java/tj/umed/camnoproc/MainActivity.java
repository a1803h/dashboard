package tj.umed.camnoproc;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity {

    private SharedPreferences sp;
    private boolean worldReadable;
    private LinearLayout root;
    private int pad;

    @SuppressWarnings("deprecation")
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        try {
            // LSPosed (xposedsharedprefs) разрешает MODE_WORLD_READABLE только активному модулю
            sp = getSharedPreferences("settings", Context.MODE_WORLD_READABLE);
            worldReadable = true;
        } catch (Throwable t) {
            sp = getSharedPreferences("settings", Context.MODE_PRIVATE);
            worldReadable = false;
        }

        pad = (int) (12 * getResources().getDisplayMetrics().density);
        ScrollView sv = new ScrollView(this);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);
        sv.addView(root);

        TextView title = new TextView(this);
        title.setText("CamNoProc " + version());
        title.setTextSize(20);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        TextView st = new TextView(this);
        st.setText(worldReadable
                ? "✓ Модуль активен в LSPosed — камера увидит настройки"
                : "✗ Модуль НЕ активен: включите его в LSPosed (область: Камера) и перезапустите это приложение");
        st.setTextColor(worldReadable ? Color.rgb(60, 170, 80) : Color.rgb(220, 70, 60));
        st.setPadding(0, pad / 2, 0, pad / 2);
        root.addView(st);

        sw("enabled", "Модуль включён", true, null);
        sw("only_still", "Только для снимков (превью не трогать)", false,
                "Выкл. = менять и превью тоже. ZSL-снимки собираются из кадров превью, поэтому по умолчанию выкл.");

        header("Аппаратный ISP (Qualcomm IPE)");
        mode("nr_mode", "Шумодав (NOISE_REDUCTION_MODE)");
        mode("edge_mode", "Резкость (EDGE_MODE)");
        sw("sharp_override", "Переопределить резкость Qualcomm", true,
                "org.codeaurora.qcamera3.sharpness.strength (MIUI ставит -50)");
        num("sharp_value", "Значение резкости", "0");
        sw("aberration_off", "Выключить коррекцию хроматических аберраций", false, null);

        header("Алгоритмы Xiaomi MIVI");
        sw("mfnr_off", "Выключить MFNR (многокадровый шумодав)", true, "xiaomi.mfnr.enabled = 0");
        sw("mfnr_session", "  …и MFNR Qualcomm (параметр сессии)", true,
                "sessionParameters.enableMFNR = 0. Если камера начнёт глючить — выключите");
        sw("sr_off", "Выключить Super Resolution (зум)", true, "xiaomi.superResolution.enabled = 0");
        sw("aiie_off", "Выключить AI-улучшение (AIIE)", true, "xiaomi.ai.asd.aiieEnable = 0");
        sw("depurple_off", "Выключить подавление фиолетовой каймы", false, "xiaomi.depurple.enabled = 0");
        sw("hdr_off", "Выключить HDR", false, "xiaomi.hdr.enabled = 0");
        sw("lls_off", "Запретить ночной режим LLS (ArcSoft)", false, "xiaomi.imageQuality.forceDisableLLS = 1");

        header("Диагностика");
        sw("verbose", "Писать в logcat (тег CamNoProc)", true, "Каждый снимок: итоговые NR/EDGE/MFNR/SR...");
        sw("dump_full", "Полный дамп ключей снимка", false, "Длинный лог, только для отладки");

        Button restart = new Button(this);
        restart.setText("Перезапустить Камеру (root)");
        restart.setOnClickListener(v -> restartCamera());
        root.addView(restart);

        TextView note = new TextView(this);
        note.setText("\nНастройки применяются в течение ~1 с без перезапуска, но после включения "
                + "модуля в LSPosed Камеру нужно перезапустить.\n\nПроверка: CamDiag → съёмка → в архиве "
                + "capture/logcat_all.txt строки CamNoProc и NR/EDGE в dumpsys.");
        note.setTextSize(12);
        root.addView(note);

        setContentView(sv);
    }

    private String version() {
        try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; }
        catch (Throwable t) { return ""; }
    }

    private void header(String text) {
        TextView h = new TextView(this);
        h.setText(text);
        h.setTypeface(Typeface.DEFAULT_BOLD);
        h.setTextSize(16);
        h.setPadding(0, pad, 0, pad / 3);
        root.addView(h);
    }

    private void sw(String key, String label, boolean def, String hint) {
        Switch s = new Switch(this);
        s.setText(label);
        s.setChecked(sp.getBoolean(key, def));
        s.setOnCheckedChangeListener((v, on) -> sp.edit().putBoolean(key, on).apply());
        root.addView(s);
        if (hint != null) {
            TextView t = new TextView(this);
            t.setText(hint);
            t.setTextSize(11);
            t.setAlpha(0.7f);
            t.setPadding(0, 0, 0, pad / 3);
            root.addView(t);
        }
    }

    private static final String[] MODE_LABELS = {"OFF (0)", "FAST (1)", "HIGH_QUALITY (2)", "MINIMAL (3)", "Не трогать (как в MIUI)"};
    private static final String[] MODE_VALUES = {"0", "1", "2", "3", "-1"};

    private void mode(String key, String label) {
        TextView t = new TextView(this);
        t.setText(label);
        root.addView(t);
        Spinner sp1 = new Spinner(this);
        sp1.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, MODE_LABELS));
        String cur = sp.getString(key, "0");
        for (int i = 0; i < MODE_VALUES.length; i++) if (MODE_VALUES[i].equals(cur)) sp1.setSelection(i);
        sp1.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                sp.edit().putString(key, MODE_VALUES[pos]).apply();
            }
            @Override public void onNothingSelected(AdapterView<?> p) { }
        });
        root.addView(sp1);
    }

    private void num(String key, String label, String def) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        TextView t = new TextView(this);
        t.setText(label + ": ");
        row.addView(t);
        EditText e = new EditText(this);
        e.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_SIGNED);
        e.setEms(5);
        e.setText(sp.getString(key, def));
        e.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable s) {
                try {
                    Integer.parseInt(s.toString().trim());
                    sp.edit().putString(key, s.toString().trim()).apply();
                } catch (NumberFormatException ignore) { }
            }
        });
        row.addView(e);
        root.addView(row);
    }

    private void restartCamera() {
        new Thread(() -> {
            boolean ok;
            try {
                Process p = new ProcessBuilder("su", "-c", "am force-stop com.android.camera").start();
                p.getOutputStream().close();
                ok = p.waitFor() == 0;
            } catch (Throwable t) {
                ok = false;
            }
            final boolean fok = ok;
            runOnUiThread(() -> Toast.makeText(this,
                    fok ? "Камера остановлена — откройте её заново" : "Нет root-доступа", Toast.LENGTH_SHORT).show());
        }).start();
    }
}
