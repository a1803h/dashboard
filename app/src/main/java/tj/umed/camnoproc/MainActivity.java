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
import android.widget.SeekBar;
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

        sw("physical", "Применять и к физическим камерам (Авто: 3.2x/5x)", true,
                "В Авто телемодули — физические камеры внутри мультикамеры, у них свои настройки");

        header("Аппаратный ISP (Qualcomm IPE)");
        mode("nr_mode", "Шумодав (NOISE_REDUCTION_MODE)", "0");
        mode("edge_mode", "Резкость (EDGE_MODE)", "0");
        mode("cac_mode", "Коррекция хром. аберраций (ABERRATION_MODE)", "-1");
        sharpness();

        header("Алгоритмы Xiaomi MIVI");
        TextView th = new TextView(this);
        th.setText("Переключатель = менять тег, иначе MIUI решает сама. Значение можно править.");
        th.setTextSize(11);
        th.setAlpha(0.7f);
        root.addView(th);
        for (Params.Tag t : Params.TAGS) tagRow(t);

        header("Свои теги");
        customTags();

        header("Драйвер камеры (root)");
        propsSection();

        header("Диагностика");
        sw("verbose", "Писать в logcat (тег CamNoProc)", true, "Каждый снимок: итоговые NR/EDGE/MFNR/SR...");
        sw("dump_full", "Полный дамп ключей снимка", false, "Длинный лог, только для отладки");

        Button restart = new Button(this);
        restart.setText("Перезапустить Камеру (root)");
        restart.setOnClickListener(v -> restartCamera());
        root.addView(restart);

        Button jr = new Button(this);
        jr.setText("Журнал снимков (какие настройки были на каждом фото)");
        jr.setOnClickListener(v -> showJournal());
        root.addView(jr);

        Button reset = new Button(this);
        reset.setText("Сбросить настройки по умолчанию");
        reset.setOnClickListener(v -> resetDefaults());
        root.addView(reset);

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

    private void mode(String key, String label, String def) {
        TextView t = new TextView(this);
        t.setText(label);
        root.addView(t);
        Spinner sp1 = new Spinner(this);
        sp1.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, Params.MODE_LABELS));
        String cur = sp.getString(key, def);
        for (int i = 0; i < Params.MODE_VALUES.length; i++) if (Params.MODE_VALUES[i].equals(cur)) sp1.setSelection(i);
        sp1.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                sp.edit().putString(key, Params.MODE_VALUES[pos]).apply();
            }
            @Override public void onNothingSelected(AdapterView<?> p) { }
        });
        root.addView(sp1);
    }

    private static final int SHARP_MIN = -50, SHARP_MAX = 50;

    private void sharpness() {
        final Params.Tag t = Params.SHARP;
        Switch s = new Switch(this);
        s.setText(t.label + " (переопределять)");
        s.setChecked(sp.getBoolean(t.id + "_on", t.defOn));
        root.addView(s);

        final TextView val = new TextView(this);
        int cur;
        try { cur = Integer.parseInt(sp.getString(t.id + "_val", t.defVal).trim()); } catch (Throwable e) { cur = 0; }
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
                if (user) sp.edit().putString(t.id + "_val", String.valueOf(v)).apply();
            }
            @Override public void onStartTrackingTouch(SeekBar b) { }
            @Override public void onStopTrackingTouch(SeekBar b) { }
        });
        root.addView(bar);

        s.setOnCheckedChangeListener((v, on) -> {
            sp.edit().putBoolean(t.id + "_on", on).apply();
            bar.setEnabled(on);
        });
        hint(t.hint + ". Выключите переключатель, чтобы работал ползунок в самой Камере.");
    }

    private void tagRow(Params.Tag t) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        Switch s = new Switch(this);
        s.setText(t.label);
        s.setChecked(sp.getBoolean(t.id + "_on", t.defOn));
        row.addView(s, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        EditText e = new EditText(this);
        e.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_SIGNED);
        e.setEms(3);
        e.setText(sp.getString(t.id + "_val", t.defVal));
        e.setEnabled(s.isChecked());
        e.addTextChangedListener(new SimpleWatcher() {
            @Override public void afterTextChanged(Editable x) {
                try {
                    Params.parse(t.type, x.toString().trim());
                    sp.edit().putString(t.id + "_val", x.toString().trim()).apply();
                    e.setError(null);
                } catch (Throwable err) {
                    e.setError("число");
                }
            }
        });
        s.setOnCheckedChangeListener((v, on) -> {
            sp.edit().putBoolean(t.id + "_on", on).apply();
            e.setEnabled(on);
        });
        row.addView(e);
        root.addView(row);
        hint(t.name + " — " + t.hint);
    }

    private void customTags() {
        hint("По одному на строку: имя:тип=значение (тип b=byte, i=int32, f=float, l=int64). "
                + "Строки с # игнорируются. Пример:\n# xiaomi.depurple.enabled:b=0");
        final EditText e = new EditText(this);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        e.setTypeface(Typeface.MONOSPACE);
        e.setTextSize(12);
        e.setMinLines(3);
        e.setText(sp.getString("custom_tags", ""));
        final TextView err = new TextView(this);
        err.setTextColor(Color.rgb(220, 70, 60));
        err.setTextSize(11);
        e.addTextChangedListener(new SimpleWatcher() {
            @Override public void afterTextChanged(Editable x) {
                java.util.List<String> errs = new java.util.ArrayList<>();
                Params.parseCustom(x.toString(), errs);
                err.setText(errs.isEmpty() ? "" : android.text.TextUtils.join("\n", errs));
                sp.edit().putString("custom_tags", x.toString()).apply();
            }
        });
        root.addView(e);
        root.addView(err);
    }

    private void hint(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(11);
        t.setAlpha(0.7f);
        t.setPadding(0, 0, 0, pad / 3);
        root.addView(t);
    }

    private abstract static class SimpleWatcher implements TextWatcher {
        @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
        @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
    }

    // ------------------------------------------------------------ свойства HAL

    private TextView propStatus;

    private void propsSection() {
        hint("Свойства читает сам драйвер камеры — работают там, куда LSPosed не достаёт "
                + "(ELLC, HDR, AIIE внутри HAL). Применяются кнопкой ниже, сохраняются после перезагрузки. "
                + "Включайте по одному и сравнивайте снимки.");
        for (Params.Prop p : Params.PROPS) propRow(p);

        TextView t = new TextView(this);
        t.setText("Свои свойства (имя=значение, по одному на строку):");
        root.addView(t);
        final EditText e = new EditText(this);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        e.setTypeface(Typeface.MONOSPACE);
        e.setTextSize(12);
        e.setMinLines(2);
        e.setText(sp.getString("custom_props", ""));
        final TextView err = new TextView(this);
        err.setTextColor(Color.rgb(220, 70, 60));
        err.setTextSize(11);
        e.addTextChangedListener(new SimpleWatcher() {
            @Override public void afterTextChanged(Editable x) {
                java.util.List<String> errs = new java.util.ArrayList<>();
                Params.parseProps(x.toString(), errs);
                err.setText(errs.isEmpty() ? "" : android.text.TextUtils.join("\n", errs));
                sp.edit().putString("custom_props", x.toString()).apply();
            }
        });
        root.addView(e);
        root.addView(err);

        Button apply = new Button(this);
        apply.setText("Применить свойства и перезапустить драйвер");
        apply.setOnClickListener(v -> runProps(false));
        root.addView(apply);

        Button clear = new Button(this);
        clear.setText("Удалить все свойства (как было в MIUI)");
        clear.setOnClickListener(v -> runProps(true));
        root.addView(clear);

        propStatus = new TextView(this);
        propStatus.setTypeface(Typeface.MONOSPACE);
        propStatus.setTextSize(10);
        root.addView(propStatus);
        refreshPropStatus();
    }

    private void propRow(Params.Prop p) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        Switch s = new Switch(this);
        s.setText(p.label);
        if (p.risky) s.setTextColor(Color.rgb(230, 140, 40));
        s.setChecked(sp.getBoolean(p.id + "_on", false));
        row.addView(s, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        EditText e = new EditText(this);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        e.setEms(3);
        e.setText(sp.getString(p.id + "_val", p.defVal));
        e.setEnabled(s.isChecked());
        e.addTextChangedListener(new SimpleWatcher() {
            @Override public void afterTextChanged(Editable x) {
                String v = x.toString().trim();
                if (v.matches("[A-Za-z0-9_.,:\\-]*")) {
                    sp.edit().putString(p.id + "_val", v).apply();
                    e.setError(null);
                } else {
                    e.setError("латиница/цифры");
                }
            }
        });
        s.setOnCheckedChangeListener((v, on) -> {
            sp.edit().putBoolean(p.id + "_on", on).apply();
            e.setEnabled(on);
        });
        row.addView(e);
        root.addView(row);
        hint(p.name + (p.hint != null ? " — " + p.hint : ""));
    }

    private static String q(String s) {
        return "'" + s.replace("'", "") + "'";
    }

    private void runProps(boolean clearAll) {
        StringBuilder sh = new StringBuilder();
        sh.append("sp(){ if command -v resetprop >/dev/null 2>&1; then resetprop -n -p \"$1\" \"$2\"; else setprop \"$1\" \"$2\"; fi; }; ");
        sh.append("dp(){ if command -v resetprop >/dev/null 2>&1; then resetprop -p -d \"$1\"; else setprop \"$1\" ''; fi; }; ");

        java.util.Set<String> prevCustom = new java.util.HashSet<>(
                java.util.Arrays.asList(sp.getString("custom_props_applied", "").split(",")));
        prevCustom.remove("");
        java.util.List<String[]> custom = Params.parseProps(sp.getString("custom_props", ""), null);
        java.util.Set<String> nowCustom = new java.util.HashSet<>();

        for (Params.Prop p : Params.PROPS) {
            boolean on = !clearAll && sp.getBoolean(p.id + "_on", false);
            String v = sp.getString(p.id + "_val", p.defVal).trim();
            if (on && v.matches("[A-Za-z0-9_.,:\\-]+")) sh.append("sp ").append(q(p.name)).append(' ').append(q(v)).append("; ");
            else sh.append("dp ").append(q(p.name)).append("; ");
        }
        for (String[] kv : custom) {
            if (clearAll) sh.append("dp ").append(q(kv[0])).append("; ");
            else { sh.append("sp ").append(q(kv[0])).append(' ').append(q(kv[1])).append("; "); nowCustom.add(kv[0]); }
        }
        for (String n : prevCustom) {
            if (!nowCustom.contains(n) && n.matches("[A-Za-z0-9_.\\-]+")) sh.append("dp ").append(q(n)).append("; ");
        }
        sh.append("am force-stop com.android.camera; ");
        sh.append("for p in $(pidof vendor.qti.camera.provider-service_64 vendor.qti.camera.provider@2.7-service_64 camerahalserver); do kill $p; done; ");
        sh.append("sleep 2; echo OK");

        final String cmd = sh.toString();
        final String applied = android.text.TextUtils.join(",", nowCustom);
        propStatus.setText("Применяю…");
        new Thread(() -> {
            String out = su(cmd);
            boolean ok = out.contains("OK");
            if (ok) sp.edit().putString("custom_props_applied", applied).apply();
            runOnUiThread(() -> {
                Toast.makeText(this, ok ? "Готово: драйвер перезапущен, откройте Камеру" : "Ошибка root: " + out,
                        Toast.LENGTH_LONG).show();
                refreshPropStatus();
            });
        }).start();
    }

    private void refreshPropStatus() {
        StringBuilder sh = new StringBuilder();
        for (Params.Prop p : Params.PROPS) sh.append("echo ").append(q(p.name)).append("=$(getprop ").append(q(p.name)).append("); ");
        for (String[] kv : Params.parseProps(sp.getString("custom_props", ""), null))
            sh.append("echo ").append(q(kv[0])).append("=$(getprop ").append(q(kv[0])).append("); ");
        final String cmd = sh.toString();
        new Thread(() -> {
            String out = su(cmd);
            runOnUiThread(() -> propStatus.setText("Сейчас в системе:\n" + out.replace("persist.vendor.", "…")));
        }).start();
    }

    private static String su(String cmd) {
        try {
            Process p = new ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start();
            p.getOutputStream().close();
            java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(p.getInputStream()));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) sb.append(line).append('\n');
            p.waitFor();
            return sb.toString().trim();
        } catch (Throwable t) {
            return "нет root: " + t.getMessage();
        }
    }

    private void showJournal() {
        new Thread(() -> {
            String out = su("tail -n 120 " + Hook.JOURNAL + " 2>/dev/null || echo 'Журнал пуст: сделайте снимок с включённым модулем'");
            runOnUiThread(() -> {
                ScrollView sv = new ScrollView(this);
                TextView t = new TextView(this);
                t.setTypeface(Typeface.MONOSPACE);
                t.setTextSize(10);
                t.setTextIsSelectable(true);
                t.setPadding(pad, pad, pad, pad);
                t.setText(out.isEmpty() ? "Журнал пуст" : out);
                sv.addView(t);
                sv.post(() -> sv.fullScroll(ScrollView.FOCUS_DOWN));
                new android.app.AlertDialog.Builder(this)
                        .setTitle("Журнал снимков")
                        .setView(sv)
                        .setPositiveButton("OK", null)
                        .setNeutralButton("Очистить", (d, w) -> new Thread(() -> su("rm -f " + Hook.JOURNAL + "*")).start())
                        .show();
            });
        }).start();
    }

    private void resetDefaults() {
        sp.edit().clear().apply();
        recreate();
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
