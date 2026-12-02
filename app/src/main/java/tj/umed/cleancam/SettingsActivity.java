package tj.umed.cleancam;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.hardware.camera2.CameraManager;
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
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;

/** Настройки обработки и интерфейса CleanCam. */
public class SettingsActivity extends Activity {

    private SharedPreferences sp;
    private LinearLayout root;
    private int pad;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        sp = Prefs.get(this);
        pad = (int) (14 * getResources().getDisplayMetrics().density);

        ScrollView sv = new ScrollView(this);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad * 2);
        sv.addView(root);

        TextView title = new TextView(this);
        title.setText("Настройки CleanCam");
        title.setTextSize(20);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);
        hint("Снимок — один кадр без алгоритмов Xiaomi MIVI (нет ELLC, MFNR, Super Resolution, AI-улучшения). "
                + "Ниже — обработка самого ISP Qualcomm.");

        header("Обработка ISP");
        mode(Prefs.NR, "Шумодав (NOISE_REDUCTION_MODE)", "0");
        mode(Prefs.EDGE, "Резкость (EDGE_MODE)", "0");
        mode(Prefs.CAC, "Коррекция хром. аберраций", "-1");
        sharpness();
        sw(Prefs.APPLY_PREVIEW, "Применять к видоискателю", true,
                "Видоискатель показывает то же, что будет на фото (шум и резкость как на снимке)");
        jpegQuality();

        header("Интерфейс");
        sw(Prefs.GRID, "Сетка 3×3", true, null);
        sw(Prefs.SOUND, "Звук затвора", true, null);
        sw(Prefs.VOL_SHUTTER, "Спуск кнопками громкости", true, null);

        header("Объективы (ID камер)");
        hint("Для Xiaomi 13 Ultra: 0 — основная, 2 — широкая, 3 — 3.2x, 4 — 5x, 1 — фронтальная. "
                + "Широкий и телеобъективы MIUI прячет от сторонних приложений — CleanCam разблокирует их через root.");
        idField(Prefs.ID_UW, "0.6x", Prefs.DEF_UW);
        idField(Prefs.ID_MAIN, "1x", Prefs.DEF_MAIN);
        idField(Prefs.ID_TELE, "3.2x", Prefs.DEF_TELE);
        idField(Prefs.ID_PERI, "5x", Prefs.DEF_PERI);
        idField(Prefs.ID_FRONT, "Фронтальная", Prefs.DEF_FRONT);

        header("Состояние");
        TextView st = new TextView(this);
        st.setTextSize(12);
        st.setText("Vendor-тег резкости: " + CameraController.vendorStatus);
        root.addView(st);

        Button reset = new Button(this);
        reset.setText("Сбросить настройки");
        reset.setOnClickListener(v -> { sp.edit().clear().apply(); recreate(); });
        root.addView(reset);

        setContentView(sv);
    }

    private void header(String t) {
        TextView h = new TextView(this);
        h.setText(t);
        h.setTypeface(Typeface.DEFAULT_BOLD);
        h.setTextSize(16);
        h.setPadding(0, pad, 0, pad / 3);
        root.addView(h);
    }

    private void hint(String t) {
        TextView h = new TextView(this);
        h.setText(t);
        h.setTextSize(12);
        h.setAlpha(0.7f);
        h.setPadding(0, 0, 0, pad / 3);
        root.addView(h);
    }

    private void sw(String key, String label, boolean def, String hint) {
        Switch s = new Switch(this);
        s.setText(label);
        s.setChecked(sp.getBoolean(key, def));
        s.setOnCheckedChangeListener((v, on) -> sp.edit().putBoolean(key, on).apply());
        root.addView(s);
        if (hint != null) hint(hint);
    }

    private void mode(String key, String label, String def) {
        TextView t = new TextView(this);
        t.setText(label);
        root.addView(t);
        Spinner s = new Spinner(this);
        s.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, Prefs.MODE_LABELS));
        String cur = sp.getString(key, def);
        for (int i = 0; i < Prefs.MODE_VALUES.length; i++) if (Prefs.MODE_VALUES[i].equals(cur)) s.setSelection(i);
        s.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                sp.edit().putString(key, Prefs.MODE_VALUES[pos]).apply();
            }
            @Override public void onNothingSelected(AdapterView<?> p) { }
        });
        root.addView(s);
    }

    private static final int SHARP_MIN = -50, SHARP_MAX = 50;

    private void sharpness() {
        Switch s = new Switch(this);
        s.setText("Резкость Qualcomm (vendor-тег)");
        s.setChecked(sp.getBoolean(Prefs.SHARP_ON, true));
        root.addView(s);
        final TextView val = new TextView(this);
        int cur = Prefs.i(sp, Prefs.SHARP_VAL, 0);
        cur = Math.max(SHARP_MIN, Math.min(SHARP_MAX, cur));
        val.setText("Значение: " + cur);
        root.addView(val);
        final SeekBar bar = new SeekBar(this);
        bar.setMax(SHARP_MAX - SHARP_MIN);
        bar.setProgress(cur - SHARP_MIN);
        bar.setEnabled(s.isChecked());
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar b, int p, boolean user) {
                int v = p + SHARP_MIN;
                val.setText("Значение: " + v);
                if (user) sp.edit().putString(Prefs.SHARP_VAL, String.valueOf(v)).apply();
            }
            @Override public void onStartTrackingTouch(SeekBar b) { }
            @Override public void onStopTrackingTouch(SeekBar b) { }
        });
        root.addView(bar);
        s.setOnCheckedChangeListener((v, on) -> {
            sp.edit().putBoolean(Prefs.SHARP_ON, on).apply();
            bar.setEnabled(on);
        });
        hint("org.codeaurora.qcamera3.sharpness.strength. Шкала Qualcomm 0…6 (MIUI в Авто ставит 1), "
                + "в Про MIUI использует -50…+50. Выключено — решает драйвер.");
    }

    private void jpegQuality() {
        final TextView val = new TextView(this);
        int cur = Prefs.i(sp, Prefs.JPEG_Q, 95);
        val.setText("Качество JPEG: " + cur);
        root.addView(val);
        SeekBar bar = new SeekBar(this);
        bar.setMax(30);
        bar.setProgress(cur - 70);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar b, int p, boolean user) {
                val.setText("Качество JPEG: " + (p + 70));
                if (user) sp.edit().putString(Prefs.JPEG_Q, String.valueOf(p + 70)).apply();
            }
            @Override public void onStartTrackingTouch(SeekBar b) { }
            @Override public void onStopTrackingTouch(SeekBar b) { }
        });
        root.addView(bar);
    }

    private void idField(String key, String label, String def) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        TextView t = new TextView(this);
        String cur = sp.getString(key, def);
        t.setText(label + ": ");
        row.addView(t, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        EditText e = new EditText(this);
        e.setInputType(InputType.TYPE_CLASS_NUMBER);
        e.setEms(3);
        e.setText(cur);
        final TextView infoV = new TextView(this);
        infoV.setTextSize(11);
        infoV.setAlpha(0.7f);
        showInfo(infoV, cur);
        e.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable s) {
                String v = s.toString().trim();
                if (!v.isEmpty()) {
                    sp.edit().putString(key, v).apply();
                    showInfo(infoV, v);
                }
            }
        });
        row.addView(e);
        root.addView(row);
        root.addView(infoV);
    }

    private void showInfo(TextView tv, String id) {
        String inf = CameraController.cameraInfo((CameraManager) getSystemService(CAMERA_SERVICE), id);
        tv.setText(inf != null ? "камера " + id + ": " + inf : "камера " + id + " не найдена");
        tv.setTextColor(inf != null ? Color.GRAY : Color.rgb(220, 70, 60));
    }
}
