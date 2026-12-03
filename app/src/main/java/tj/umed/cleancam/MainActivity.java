package tj.umed.cleancam;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.SurfaceTexture;
import android.graphics.drawable.GradientDrawable;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.media.MediaActionSound;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.util.Range;
import android.util.Rational;
import android.util.Size;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.OrientationEventListener;
import android.view.ScaleGestureDetector;
import android.view.TextureView;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public class MainActivity extends Activity implements CameraController.Listener, SensorEventListener {

    // ------------------------------------------------------------------ объективы

    private static final class Slot {
        final String pref, def, name;
        final float mm;
        Slot(String pref, String def, float mm, String name) { this.pref = pref; this.def = def; this.mm = mm; this.name = name; }
    }

    // Номинальные эквиваленты Xiaomi 13 Ultra
    private static final Slot[] SLOTS = {
            new Slot(Prefs.ID_UW, Prefs.DEF_UW, 12, "широкий"),
            new Slot(Prefs.ID_MAIN, Prefs.DEF_MAIN, 23, "основной"),
            new Slot(Prefs.ID_TELE, Prefs.DEF_TELE, 75, "теле"),
            new Slot(Prefs.ID_PERI, Prefs.DEF_PERI, 120, "перископ"),
    };
    private final List<Slot> avail = new ArrayList<>();
    private int slot = 1;
    private boolean front = false;
    private float rulerMm = 23f;
    private float pendingZoom = 1f;

    // ------------------------------------------------------------------ состояние

    private SharedPreferences sp;
    private CameraController cam;
    private CameraManager cm;
    private SensorManager sensors;
    private MediaActionSound sound;
    private OrientationEventListener orient;
    private ScaleGestureDetector scale;
    private final Handler main = new Handler(Looper.getMainLooper());
    private boolean permitted, manual, scaling;
    private float downX, downY;
    private Uri lastUri;
    private int lastIso;
    private long lastExp;
    private Runnable countdownTask;
    private final Set<String> unlockTried = new HashSet<>();
    private static boolean unlockedThisProcess;

    // ------------------------------------------------------------------ виды

    private FrameLayout rootFrame, sheet;
    private TextureView texture;
    private Ui.Overlay overlay;
    private Ui.Histogram histo;
    private Ui.FocalRuler ruler;
    private Ui.Shutter shutter;
    private Ui.Wheel wheel;
    private Ui.Icon timerIcon, flipIcon, slidersIcon;
    private TextView readout, infoChip, tabAuto, tabManual;
    private ImageView thumb;
    private LinearLayout manualPanel;
    private final TextView[] chips = new TextView[5];
    private int chipSel = 0;

    private int dp(float v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Window w = getWindow();
        w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON | WindowManager.LayoutParams.FLAG_FULLSCREEN);
        w.setStatusBarColor(Ui.BG);
        w.setNavigationBarColor(Ui.BG);

        sp = Prefs.get(this);
        cm = (CameraManager) getSystemService(CAMERA_SERVICE);
        sensors = (SensorManager) getSystemService(SENSOR_SERVICE);
        cam = new CameraController(this, this);
        sound = new MediaActionSound();
        sound.load(MediaActionSound.SHUTTER_CLICK);

        buildUi();

        orient = new OrientationEventListener(this) {
            @Override public void onOrientationChanged(int o) {
                if (o == ORIENTATION_UNKNOWN) return;
                int r = ((o + 45) / 90 * 90) % 360;
                if (r != cam.deviceOrientation) {
                    cam.deviceOrientation = r;
                    float t = r == 270 ? 90 : -r;
                    for (View v : new View[]{thumb, flipIcon, slidersIcon, timerIcon})
                        v.animate().rotation(t).setDuration(220).start();
                }
            }
        };

        permitted = checkSelfPermission(Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED;
        if (!permitted) requestPermissions(new String[]{Manifest.permission.CAMERA}, 1);
        if (!unlockedThisProcess) {
            unlockedThisProcess = true;
            new Thread(() -> unlockLenses(false)).start();
        }
        loadLastThumb();
    }

    // ================================================================== разметка

    private void buildUi() {
        int W = getResources().getDisplayMetrics().widthPixels;
        rootFrame = new FrameLayout(this);
        rootFrame.setBackgroundColor(Ui.BG);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        rootFrame.addView(col, new FrameLayout.LayoutParams(-1, -1));

        // ---- верхняя панель
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(10), 0, dp(10), 0);
        timerIcon = new Ui.Icon(this, Ui.Icon.TIMER);
        timerIcon.setOnClickListener(v -> cycleTimer());
        top.addView(timerIcon, new LinearLayout.LayoutParams(dp(44), dp(44)));
        infoChip = new TextView(this);
        infoChip.setTextColor(Ui.TEXT);
        infoChip.setTextSize(11);
        infoChip.setTypeface(Ui.MEDIUM);
        infoChip.setLetterSpacing(0.06f);
        infoChip.setGravity(Gravity.CENTER);
        infoChip.setPadding(dp(14), dp(7), dp(14), dp(7));
        infoChip.setBackground(capsule(Color.argb(40, 255, 255, 255), 0, 0));
        infoChip.setOnClickListener(v -> showSheet(true));
        FrameLayout chipHolder = new FrameLayout(this);
        chipHolder.addView(infoChip, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        top.addView(chipHolder, new LinearLayout.LayoutParams(0, -1, 1f));
        flipIcon = new Ui.Icon(this, Ui.Icon.FLIP);
        flipIcon.setOnClickListener(v -> toggleFront());
        top.addView(flipIcon, new LinearLayout.LayoutParams(dp(44), dp(44)));
        col.addView(top, new LinearLayout.LayoutParams(-1, dp(56)));

        // ---- видоискатель 3:4 со скруглением
        int vfW = W - dp(8);
        FrameLayout vf = new FrameLayout(this);
        vf.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(22)); }
        });
        vf.setClipToOutline(true);
        vf.setBackgroundColor(Color.BLACK);
        texture = new TextureView(this);
        texture.setSurfaceTextureListener(textureListener);
        vf.addView(texture, new FrameLayout.LayoutParams(-1, -1));
        overlay = new Ui.Overlay(this);
        vf.addView(overlay, new FrameLayout.LayoutParams(-1, -1));

        histo = new Ui.Histogram(this);
        FrameLayout.LayoutParams hl = new FrameLayout.LayoutParams(dp(78), dp(40), Gravity.TOP | Gravity.START);
        hl.setMargins(dp(12), dp(12), 0, 0);
        vf.addView(histo, hl);

        readout = new TextView(this);
        readout.setTextColor(Ui.TEXT);
        readout.setTypeface(Ui.NUM);
        readout.setTextSize(12);
        readout.setLetterSpacing(0.05f);
        readout.setPadding(dp(12), dp(5), dp(12), dp(5));
        readout.setBackground(capsule(Color.argb(120, 0, 0, 0), 0, 0));
        FrameLayout.LayoutParams rl = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
        rl.setMargins(0, dp(14), dp(12), 0);
        vf.addView(readout, rl);

        ruler = new Ui.FocalRuler(this);
        ruler.listener = this::onRuler;
        vf.addView(ruler, new FrameLayout.LayoutParams(-1, dp(84), Gravity.BOTTOM));
        LinearLayout.LayoutParams vfl = new LinearLayout.LayoutParams(vfW, vfW * 4 / 3);
        vfl.gravity = Gravity.CENTER_HORIZONTAL;
        col.addView(vf, vfl);

        // ---- ручная панель
        manualPanel = new LinearLayout(this);
        manualPanel.setOrientation(LinearLayout.VERTICAL);
        manualPanel.setVisibility(View.INVISIBLE);
        LinearLayout chipRow = new LinearLayout(this);
        chipRow.setGravity(Gravity.CENTER);
        chipRow.setPadding(dp(8), dp(8), dp(8), 0);
        String[] names = {"ISO", "ВЫДЕРЖКА", "ФОКУС", "ББ", "EV"};
        for (int i = 0; i < 5; i++) {
            final int idx = i;
            TextView t = new TextView(this);
            t.setGravity(Gravity.CENTER);
            t.setTag(names[i]);
            t.setTextSize(11);
            t.setTypeface(Ui.NUM);
            t.setOnClickListener(v -> selectChip(idx));
            chips[i] = t;
            LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(0, dp(46), 1f);
            cl.setMargins(dp(3), 0, dp(3), 0);
            chipRow.addView(t, cl);
        }
        manualPanel.addView(chipRow);
        wheel = new Ui.Wheel(this);
        wheel.listener = this::onWheel;
        manualPanel.addView(wheel, new LinearLayout.LayoutParams(-1, dp(66)));
        col.addView(manualPanel, new LinearLayout.LayoutParams(-1, 0, 1f));

        // ---- переключатель режимов
        LinearLayout modes = new LinearLayout(this);
        modes.setGravity(Gravity.CENTER);
        LinearLayout seg = new LinearLayout(this);
        seg.setPadding(dp(3), dp(3), dp(3), dp(3));
        seg.setBackground(capsule(Color.argb(30, 255, 255, 255), 0, 0));
        tabAuto = modeTab("АВТО", v -> setManual(false));
        tabManual = modeTab("РУЧНОЙ", v -> setManual(true));
        seg.addView(tabAuto);
        seg.addView(tabManual);
        modes.addView(seg);
        col.addView(modes, new LinearLayout.LayoutParams(-1, dp(44)));

        // ---- нижний ряд
        LinearLayout bottom = new LinearLayout(this);
        bottom.setGravity(Gravity.CENTER_VERTICAL);
        thumb = new ImageView(this);
        thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        thumb.setBackground(roundRect(Color.rgb(30, 30, 32), Color.argb(90, 255, 255, 255), dp(1), dp(14)));
        thumb.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(14)); }
        });
        thumb.setClipToOutline(true);
        thumb.setOnClickListener(v -> openGallery());
        shutter = new Ui.Shutter(this);
        shutter.setOnClickListener(v -> onShutterClick());
        slidersIcon = new Ui.Icon(this, Ui.Icon.SLIDERS);
        slidersIcon.setOnClickListener(v -> showSheet(true));
        bottom.addView(centered(thumb, dp(52), dp(52)), new LinearLayout.LayoutParams(0, -1, 1f));
        bottom.addView(centered(shutter, dp(84), dp(84)), new LinearLayout.LayoutParams(0, -1, 1f));
        bottom.addView(centered(slidersIcon, dp(52), dp(52)), new LinearLayout.LayoutParams(0, -1, 1f));
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-1, dp(112));
        bl.bottomMargin = dp(12);
        col.addView(bottom, bl);

        buildSheet();
        setContentView(rootFrame);

        scale = new ScaleGestureDetector(this, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScaleBegin(ScaleGestureDetector d) { scaling = true; return !front; }
            @Override public boolean onScale(ScaleGestureDetector d) {
                ruler.setValue(ruler.getValue() * d.getScaleFactor());
                onRuler(ruler.getValue(), true);
                return true;
            }
            @Override public void onScaleEnd(ScaleGestureDetector d) { onRuler(ruler.getValue(), false); }
        });
        texture.setOnTouchListener((v, e) -> {
            scale.onTouchEvent(e);
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) { scaling = false; downX = e.getX(); downY = e.getY(); }
            if (e.getActionMasked() == MotionEvent.ACTION_UP && !scaling
                    && Math.abs(e.getX() - downX) < dp(10) && Math.abs(e.getY() - downY) < dp(10)) {
                overlay.showFocus(e.getX(), e.getY());
                cam.touchFocus(e.getX() / v.getWidth(), e.getY() / v.getHeight());
            }
            return true;
        });
        updateModeTabs();
    }

    private GradientDrawable capsule(int fill, int stroke, int strokeW) {
        return roundRect(fill, stroke, strokeW, dp(100));
    }

    private GradientDrawable roundRect(int fill, int stroke, int strokeW, float radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(radius);
        if (strokeW > 0) g.setStroke(strokeW, stroke);
        return g;
    }

    private View centered(View v, int w, int h) {
        FrameLayout f = new FrameLayout(this);
        f.addView(v, new FrameLayout.LayoutParams(w, h, Gravity.CENTER));
        return f;
    }

    private TextView modeTab(String text, View.OnClickListener l) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(12);
        t.setTypeface(Ui.MEDIUM);
        t.setLetterSpacing(0.12f);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(18), dp(7), dp(18), dp(7));
        t.setOnClickListener(l);
        return t;
    }

    private void updateModeTabs() {
        for (TextView t : new TextView[]{tabAuto, tabManual}) {
            boolean on = (t == tabManual) == manual;
            t.setTextColor(on ? Color.BLACK : Ui.TEXT2);
            t.setBackground(on ? capsule(Ui.ACCENT, 0, 0) : null);
        }
        shutter.manualStyle = manual;
        shutter.invalidate();
    }

    // ================================================================== шторка настроек

    private View sheetPanel, sheetScrim;

    private void buildSheet() {
        sheet = new FrameLayout(this);
        sheet.setVisibility(View.GONE);
        sheetScrim = new View(this);
        sheetScrim.setBackgroundColor(Color.argb(140, 0, 0, 0));
        sheetScrim.setOnClickListener(v -> showSheet(false));
        sheet.addView(sheetScrim, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable pb = new GradientDrawable();
        pb.setColor(Ui.SURFACE);
        float r = dp(26);
        pb.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        panel.setBackground(pb);
        panel.setPadding(dp(20), dp(10), dp(20), dp(24));
        panel.setClickable(true);

        View handle = new View(this);
        handle.setBackground(capsule(Color.argb(80, 255, 255, 255), 0, 0));
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(dp(36), dp(4));
        hlp.gravity = Gravity.CENTER_HORIZONTAL;
        hlp.bottomMargin = dp(10);
        panel.addView(handle, hlp);

        ScrollView scroll = new ScrollView(this);
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(c);
        panel.addView(scroll);

        section(c, "ОБРАБОТКА ISP");
        String[] modeL = {"Выкл", "Мин", "Быстро", "Макс", "Драйвер"};
        String[] modeV = {"0", "3", "1", "2", "-1"};
        segRow(c, "Шумодав", modeL, modeV, Prefs.NR, "0");
        segRow(c, "Повышение резкости", modeL, modeV, Prefs.EDGE, "0");
        segRow(c, "Хром. аберрации", new String[]{"Выкл", "Быстро", "Макс", "Драйвер"},
                new String[]{"0", "1", "2", "-1"}, Prefs.CAC, "-1");
        sharpRow(c);
        toggleRow(c, "Обработка в видоискателе", Prefs.APPLY_PREVIEW, true);

        section(c, "ВИДОИСКАТЕЛЬ");
        toggleRow(c, "Сетка", Prefs.GRID, true);
        toggleRow(c, "Уровень горизонта", Prefs.LEVEL, true);
        toggleRow(c, "Гистограмма", Prefs.HISTO, true);

        section(c, "СНИМОК");
        segRow(c, "Качество JPEG", new String[]{"90", "95", "100"}, new String[]{"90", "95", "100"}, Prefs.JPEG_Q, "95");
        toggleRow(c, "Звук затвора", Prefs.SOUND, true);
        toggleRow(c, "Спуск кнопками громкости", Prefs.VOL_SHUTTER, true);

        TextView more = new TextView(this);
        more.setText("Объективы и дополнительно  →");
        more.setTextColor(Ui.ACCENT);
        more.setTypeface(Ui.MEDIUM);
        more.setTextSize(14);
        more.setPadding(0, dp(18), 0, dp(6));
        more.setOnClickListener(v -> startActivity(new Intent(this, SettingsActivity.class)));
        c.addView(more);

        int H = getResources().getDisplayMetrics().heightPixels;
        sheetPanel = panel;
        sheet.addView(panel, new FrameLayout.LayoutParams(-1, (int) (H * 0.66f), Gravity.BOTTOM));
        rootFrame.addView(sheet, new FrameLayout.LayoutParams(-1, -1));
    }

    private void showSheet(boolean show) {
        if (show) {
            sheet.setVisibility(View.VISIBLE);
            float h = sheetPanel.getHeight() > 0 ? sheetPanel.getHeight() : getResources().getDisplayMetrics().heightPixels;
            sheetPanel.setTranslationY(h);
            sheetScrim.setAlpha(0f);
            sheetPanel.animate().translationY(0).setDuration(280).setInterpolator(new DecelerateInterpolator(2f)).start();
            sheetScrim.animate().alpha(1f).setDuration(200).start();
        } else {
            sheetPanel.animate().translationY(sheetPanel.getHeight()).setDuration(220)
                    .withEndAction(() -> sheet.setVisibility(View.GONE)).start();
            sheetScrim.animate().alpha(0f).setDuration(200).start();
        }
    }

    private void section(LinearLayout c, String t) {
        TextView h = new TextView(this);
        h.setText(t);
        h.setTextColor(Ui.TEXT2);
        h.setTextSize(11);
        h.setLetterSpacing(0.14f);
        h.setTypeface(Ui.MEDIUM);
        h.setPadding(0, dp(16), 0, dp(8));
        c.addView(h);
    }

    private void segRow(LinearLayout c, String label, String[] labels, String[] values, String key, String def) {
        TextView l = new TextView(this);
        l.setText(label);
        l.setTextColor(Ui.TEXT);
        l.setTextSize(14);
        l.setPadding(0, dp(6), 0, dp(6));
        c.addView(l);
        LinearLayout seg = new LinearLayout(this);
        seg.setPadding(dp(3), dp(3), dp(3), dp(3));
        seg.setBackground(capsule(Color.argb(28, 255, 255, 255), 0, 0));
        final TextView[] cells = new TextView[labels.length];
        final Runnable paint = () -> {
            String cur = sp.getString(key, def);
            for (int i = 0; i < cells.length; i++) {
                boolean on = values[i].equals(cur);
                cells[i].setTextColor(on ? Color.BLACK : Ui.TEXT);
                cells[i].setBackground(on ? capsule(Ui.ACCENT, 0, 0) : null);
            }
        };
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            TextView t = new TextView(this);
            t.setText(labels[i]);
            t.setTextSize(12);
            t.setTypeface(Ui.MEDIUM);
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, dp(8), 0, dp(8));
            t.setOnClickListener(v -> {
                sp.edit().putString(key, values[idx]).apply();
                v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                paint.run();
                settingsChanged();
            });
            cells[i] = t;
            seg.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        }
        paint.run();
        c.addView(seg, new LinearLayout.LayoutParams(-1, -2));
    }

    private Switch styledSwitch() {
        Switch s = new Switch(this);
        s.setTextColor(Ui.TEXT);
        s.setTextSize(14);
        int[][] st = {{android.R.attr.state_checked}, {}};
        s.setThumbTintList(new ColorStateList(st, new int[]{Ui.ACCENT, Color.rgb(200, 200, 200)}));
        s.setTrackTintList(new ColorStateList(st, new int[]{Color.argb(120, 255, 181, 71), Color.argb(70, 255, 255, 255)}));
        return s;
    }

    private void toggleRow(LinearLayout c, String label, String key, boolean def) {
        Switch s = styledSwitch();
        s.setText(label);
        s.setPadding(0, dp(10), 0, dp(10));
        s.setChecked(sp.getBoolean(key, def));
        s.setOnCheckedChangeListener((v, on) -> { sp.edit().putBoolean(key, on).apply(); settingsChanged(); });
        c.addView(s, new LinearLayout.LayoutParams(-1, -2));
    }

    private void sharpRow(LinearLayout c) {
        final Switch s = styledSwitch();
        s.setPadding(0, dp(12), 0, dp(4));
        s.setChecked(sp.getBoolean(Prefs.SHARP_ON, true));
        int cur = Math.max(-50, Math.min(50, Prefs.i(sp, Prefs.SHARP_VAL, 0)));
        s.setText("Резкость Qualcomm: " + cur);
        c.addView(s, new LinearLayout.LayoutParams(-1, -2));
        final SeekBar bar = new SeekBar(this);
        bar.setMax(100);
        bar.setProgress(cur + 50);
        bar.setEnabled(s.isChecked());
        bar.setProgressTintList(ColorStateList.valueOf(Ui.ACCENT));
        bar.setThumbTintList(ColorStateList.valueOf(Ui.ACCENT));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar b, int p, boolean user) {
                s.setText("Резкость Qualcomm: " + (p - 50));
                if (user) { sp.edit().putString(Prefs.SHARP_VAL, String.valueOf(p - 50)).apply(); settingsChanged(); }
            }
            @Override public void onStartTrackingTouch(SeekBar b) { }
            @Override public void onStopTrackingTouch(SeekBar b) { }
        });
        s.setOnCheckedChangeListener((v, on) -> {
            sp.edit().putBoolean(Prefs.SHARP_ON, on).apply();
            bar.setEnabled(on);
            settingsChanged();
        });
        c.addView(bar, new LinearLayout.LayoutParams(-1, dp(36)));
        TextView h = new TextView(this);
        h.setText("0…6 — шкала Qualcomm (MIUI в Авто ставит 1). Выкл — решает драйвер.");
        h.setTextColor(Ui.TEXT2);
        h.setTextSize(11);
        c.addView(h);
    }

    private void settingsChanged() {
        applyPrefsToUi();
        cam.refresh();
    }

    private void applyPrefsToUi() {
        overlay.grid = sp.getBoolean(Prefs.GRID, true);
        overlay.level = sp.getBoolean(Prefs.LEVEL, true);
        overlay.invalidate();
        boolean h = sp.getBoolean(Prefs.HISTO, true);
        histo.setVisibility(h ? View.VISIBLE : View.GONE);
        cam.histogram = h;
        int nr = Prefs.i(sp, Prefs.NR, 0), edge = Prefs.i(sp, Prefs.EDGE, 0);
        infoChip.setText("ШУМ " + modeWord(nr) + "  ·  РЕЗКОСТЬ " + modeWord(edge));
        int t = Prefs.i(sp, Prefs.TIMER, 0);
        timerIcon.badge = t > 0 ? String.valueOf(t) : null;
        timerIcon.active = t > 0;
        timerIcon.invalidate();
    }

    private static String modeWord(int v) {
        switch (v) {
            case 0: return "ВЫКЛ";
            case 1: return "БЫСТР";
            case 2: return "МАКС";
            case 3: return "МИН";
            case 4: return "ZSL";
            default: return "ДРАЙВ";
        }
    }

    // ================================================================== объективы и зум

    private void rebuildLenses() {
        avail.clear();
        for (Slot s : SLOTS) if (CameraController.cameraInfo(cm, sp.getString(s.pref, s.def).trim()) != null) avail.add(s);
        if (avail.isEmpty()) avail.add(SLOTS[1]);
        float[] marks = new float[avail.size()];
        for (int i = 0; i < marks.length; i++) marks[i] = avail.get(i).mm;
        ruler.setMarks(marks, marks[marks.length - 1] * 2f);
        if (slot >= avail.size()) slot = 0;
        for (int i = 0; i < avail.size(); i++) if (avail.get(i) == SLOTS[1] && rulerMm == 23f) slot = i;
        ruler.setValue(rulerMm);
        rulerMm = ruler.getValue();
        slot = lensFor(rulerMm);
    }

    private int lensFor(float mm) {
        int best = 0;
        for (int i = 0; i < avail.size(); i++) if (mm >= avail.get(i).mm * 0.98f) best = i;
        return best;
    }

    private void onRuler(float mm, boolean dragging) {
        if (front || avail.isEmpty()) return;
        rulerMm = mm;
        int target = lensFor(mm);
        Slot cur = avail.get(slot);
        if (target == slot || mm > cur.mm) cam.setZoom(mm / cur.mm);
        if (!dragging && target != slot) {
            slot = target;
            pendingZoom = mm / avail.get(target).mm;
            texture.animate().alpha(0.25f).setDuration(120).start();
            openCurrent();
        }
        ruler.sub = String.format(Locale.US, "×%.1f", mm / 23f);
        updateReadout();
    }

    private String currentId() {
        if (front) return sp.getString(Prefs.ID_FRONT, Prefs.DEF_FRONT).trim();
        Slot s = avail.isEmpty() ? SLOTS[1] : avail.get(Math.min(slot, avail.size() - 1));
        return sp.getString(s.pref, s.def).trim();
    }

    private void openCurrent() {
        if (permitted && texture.isAvailable()) cam.open(currentId(), texture.getSurfaceTexture());
    }

    private void toggleFront() {
        front = !front;
        flipIcon.animate().rotationBy(180).setDuration(300).start();
        texture.animate().alpha(0f).setDuration(120).start();
        ruler.setVisibility(front ? View.INVISIBLE : View.VISIBLE);
        pendingZoom = front || avail.isEmpty() ? 1f : rulerMm / avail.get(slot).mm;
        openCurrent();
        updateReadout();
    }

    // ================================================================== ручной режим

    private final List<Integer> isoVals = new ArrayList<>();
    private final List<Long> expVals = new ArrayList<>();
    private final List<Float> focusVals = new ArrayList<>();
    private static final int[] WB_MODES = {CaptureRequest.CONTROL_AWB_MODE_AUTO, CaptureRequest.CONTROL_AWB_MODE_INCANDESCENT,
            CaptureRequest.CONTROL_AWB_MODE_FLUORESCENT, CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT,
            CaptureRequest.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT, CaptureRequest.CONTROL_AWB_MODE_SHADE};
    private static final String[] WB_LABELS = {"AUTO", "2800K", "4000K", "5500K", "6500K", "7500K"};
    private int evMin, evMax;
    private float evStep = 1f / 3f;

    private void buildManualRanges() {
        CameraCharacteristics c = cam.characteristics();
        isoVals.clear();
        expVals.clear();
        focusVals.clear();
        if (c == null) return;
        Range<Integer> ir = c.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE);
        Range<Long> er = c.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE);
        int[] isoSteps = {50, 64, 80, 100, 125, 160, 200, 250, 320, 400, 500, 640, 800, 1000, 1250, 1600, 2000, 2500, 3200, 4000, 5000, 6400};
        for (int v : isoSteps) if (ir == null || ir.contains(v)) isoVals.add(v);
        long[] den = {8000, 4000, 2000, 1000, 500, 250, 125, 60, 30, 15, 8, 4, 2, 1};
        for (long d : den) {
            long ns = 1_000_000_000L / d;
            if (er == null || er.contains(ns)) expVals.add(ns);
        }
        Float mf = c.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE);
        if (mf != null && mf > 0) for (int i = 0; i <= 30; i++) focusVals.add(mf * (float) Math.pow(i / 30.0, 1.6));
        Range<Integer> evr = c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE);
        Rational st = c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP);
        evMin = evr != null ? evr.getLower() : 0;
        evMax = evr != null ? evr.getUpper() : 0;
        evStep = st != null ? st.floatValue() : 1f / 3f;
        cam.evComp = Math.max(evMin, Math.min(evMax, cam.evComp));
    }

    private static String expLabel(long ns) {
        if (ns <= 0) return "—";
        if (ns >= 400_000_000L) return String.format(Locale.US, "%.1f\"", ns / 1e9).replace(".0\"", "\"");
        return "1/" + Math.round(1e9 / ns);
    }

    private static String focusLabel(float d) {
        if (d <= 0.02f) return "∞";
        float m = 1f / d;
        return m >= 10 ? Math.round(m) + "м" : m >= 1 ? String.format(Locale.US, "%.1fм", m) : Math.round(m * 100) + "см";
    }

    private String evLabel(int idx) {
        float v = idx * evStep;
        return Math.abs(v) < 0.01f ? "0" : String.format(Locale.US, "%+.1f", v);
    }

    private void selectChip(int i) {
        chipSel = i;
        String[] items;
        int sel = 0;
        switch (i) {
            case 0:
                items = new String[isoVals.size() + 1];
                items[0] = "AUTO";
                for (int k = 0; k < isoVals.size(); k++) {
                    items[k + 1] = String.valueOf(isoVals.get(k));
                    if (isoVals.get(k) == cam.isoManual) sel = k + 1;
                }
                break;
            case 1:
                items = new String[expVals.size() + 1];
                items[0] = "AUTO";
                for (int k = 0; k < expVals.size(); k++) {
                    items[k + 1] = expLabel(expVals.get(k));
                    if (expVals.get(k) == cam.expManual) sel = k + 1;
                }
                break;
            case 2:
                items = new String[focusVals.size() + 1];
                items[0] = "AF";
                for (int k = 0; k < focusVals.size(); k++) {
                    items[k + 1] = focusLabel(focusVals.get(k));
                    if (cam.focusManual >= 0 && Math.abs(focusVals.get(k) - cam.focusManual) < 1e-4) sel = k + 1;
                }
                break;
            case 3:
                items = WB_LABELS;
                for (int k = 0; k < WB_MODES.length; k++) if (WB_MODES[k] == cam.awbMode) sel = k;
                break;
            default:
                items = new String[Math.max(1, evMax - evMin + 1)];
                for (int k = 0; k < items.length; k++) items[k] = evLabel(evMin + k);
                sel = cam.evComp - evMin;
        }
        wheel.setItems(items, sel);
        updateChips();
    }

    private void onWheel(int idx) {
        switch (chipSel) {
            case 0: cam.isoManual = idx == 0 ? -1 : isoVals.get(idx - 1); break;
            case 1: cam.expManual = idx == 0 ? -1 : expVals.get(idx - 1); break;
            case 2: cam.focusManual = idx == 0 ? -1 : focusVals.get(idx - 1); break;
            case 3: cam.awbMode = WB_MODES[Math.min(idx, WB_MODES.length - 1)]; break;
            default: cam.evComp = evMin + idx;
        }
        cam.refresh();
        updateChips();
        updateReadout();
    }

    private void updateChips() {
        int wi = 0;
        for (int k = 0; k < WB_MODES.length; k++) if (WB_MODES[k] == cam.awbMode) wi = k;
        String[] v = {
                cam.isoManual > 0 ? String.valueOf(cam.isoManual) : "A",
                cam.expManual > 0 ? expLabel(cam.expManual) : "A",
                cam.focusManual >= 0 ? focusLabel(cam.focusManual) : "AF",
                WB_LABELS[wi],
                evLabel(cam.evComp)};
        boolean[] set = {cam.isoManual > 0, cam.expManual > 0, cam.focusManual >= 0,
                cam.awbMode != CaptureRequest.CONTROL_AWB_MODE_AUTO, cam.evComp != 0};
        for (int i = 0; i < 5; i++) {
            SpannableStringBuilder sb = new SpannableStringBuilder();
            sb.append(String.valueOf(chips[i].getTag()));
            sb.setSpan(new ForegroundColorSpan(Ui.TEXT2), 0, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            sb.append("\n");
            int st = sb.length();
            sb.append(v[i]);
            sb.setSpan(new ForegroundColorSpan(set[i] ? Ui.ACCENT : Ui.TEXT), st, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            chips[i].setText(sb);
            chips[i].setBackground(i == chipSel
                    ? roundRect(Color.argb(40, 255, 255, 255), Ui.ACCENT, dp(1), dp(14))
                    : roundRect(Color.argb(22, 255, 255, 255), 0, 0, dp(14)));
        }
    }

    private void setManual(boolean m) {
        if (manual == m) return;
        manual = m;
        cam.manual = m;
        manualPanel.setVisibility(m ? View.VISIBLE : View.INVISIBLE);
        if (m) {
            manualPanel.setAlpha(0f);
            manualPanel.setTranslationY(dp(16));
            manualPanel.animate().alpha(1f).translationY(0).setDuration(220).start();
            selectChip(chipSel);
        }
        updateModeTabs();
        cam.refresh();
        updateReadout();
    }

    // ================================================================== строка экспозиции

    private void updateReadout() {
        SpannableStringBuilder sb = new SpannableStringBuilder();
        boolean isoM = manual && cam.isoManual > 0, expM = manual && cam.expManual > 0;
        appendPart(sb, "ISO " + (isoM ? cam.isoManual : lastIso), isoM);
        sb.append("   ");
        appendPart(sb, expLabel(expM ? cam.expManual : lastExp), expM);
        sb.append("   ");
        appendPart(sb, front ? "ФРОНТ" : Math.round(rulerMm) + "мм", false);
        if (manual && cam.evComp != 0) {
            sb.append("   ");
            appendPart(sb, evLabel(cam.evComp) + "EV", true);
        }
        readout.setText(sb);
    }

    private void appendPart(SpannableStringBuilder sb, String s, boolean accent) {
        int st = sb.length();
        sb.append(s);
        if (accent) sb.setSpan(new ForegroundColorSpan(Ui.ACCENT), st, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    // ================================================================== спуск и таймер

    private void cycleTimer() {
        int t = Prefs.i(sp, Prefs.TIMER, 0);
        t = t == 0 ? 3 : t == 3 ? 10 : 0;
        sp.edit().putString(Prefs.TIMER, String.valueOf(t)).apply();
        timerIcon.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        applyPrefsToUi();
    }

    private void cancelCountdown() {
        if (countdownTask == null) return;
        main.removeCallbacks(countdownTask);
        countdownTask = null;
        overlay.setCountdown(null);
        shutter.setProgress(-1);
    }

    private void onShutterClick() {
        shutter.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
        if (countdownTask != null) { cancelCountdown(); return; }   // повторное нажатие отменяет таймер
        final int t = Prefs.i(sp, Prefs.TIMER, 0);
        if (t <= 0) { cam.takePicture(); return; }
        final long start = System.currentTimeMillis();
        countdownTask = new Runnable() {
            @Override public void run() {
                long el = System.currentTimeMillis() - start;
                int left = (int) Math.ceil((t * 1000 - el) / 1000.0);
                if (left <= 0) {
                    cancelCountdown();
                    cam.takePicture();
                    return;
                }
                overlay.setCountdown(String.valueOf(left));
                shutter.setProgress(el / (t * 1000f));
                main.postDelayed(this, 50);
            }
        };
        main.post(countdownTask);
    }

    // ================================================================== жизненный цикл

    private final TextureView.SurfaceTextureListener textureListener = new TextureView.SurfaceTextureListener() {
        @Override public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) { if (permitted) cam.open(currentId(), st); }
        @Override public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) { }
        @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture st) { return true; }
        @Override public void onSurfaceTextureUpdated(SurfaceTexture st) { }
    };

    @Override protected void onResume() {
        super.onResume();
        cam.start();
        orient.enable();
        Sensor g = sensors.getDefaultSensor(Sensor.TYPE_GRAVITY);
        if (g == null) g = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        if (g != null) sensors.registerListener(this, g, SensorManager.SENSOR_DELAY_UI);
        rebuildLenses();
        applyPrefsToUi();
        updateReadout();
        openCurrent();
    }

    @Override protected void onPause() {
        cancelCountdown();
        sensors.unregisterListener(this);
        orient.disable();
        cam.stop();
        super.onPause();
    }

    @Override protected void onDestroy() {
        sound.release();
        super.onDestroy();
    }

    @Override public void onBackPressed() {
        if (sheet.getVisibility() == View.VISIBLE) showSheet(false);
        else super.onBackPressed();
    }

    @Override public void onRequestPermissionsResult(int rc, String[] perms, int[] res) {
        permitted = res.length > 0 && res[0] == android.content.pm.PackageManager.PERMISSION_GRANTED;
        if (permitted) openCurrent();
        else Toast.makeText(this, "Без доступа к камере работать не получится", Toast.LENGTH_LONG).show();
    }

    @Override public boolean onKeyDown(int code, KeyEvent e) {
        if ((code == KeyEvent.KEYCODE_VOLUME_DOWN || code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_CAMERA)
                && sp.getBoolean(Prefs.VOL_SHUTTER, true)) {
            if (e.getRepeatCount() == 0) onShutterClick();
            return true;
        }
        return super.onKeyDown(code, e);
    }

    // ---- уровень горизонта
    @Override public void onSensorChanged(SensorEvent e) {
        float x = e.values[0], y = e.values[1], z = e.values[2];
        double angle = Math.toDegrees(Math.atan2(x, y));
        double rel = angle - Math.round(angle / 90.0) * 90.0;
        overlay.setRoll((float) -rel, Math.abs(z) < 7.5f);
    }

    @Override public void onAccuracyChanged(Sensor s, int a) { }

    // ================================================================== колбэки камеры

    @Override public void onCameraReady(String id) {
        texture.animate().alpha(1f).setDuration(180).start();
        buildManualRanges();
        if (pendingZoom != 1f) {
            cam.setZoom(pendingZoom);
            pendingZoom = 1f;
        } else if (!front && !avail.isEmpty()) {
            cam.setZoom(rulerMm / avail.get(slot).mm);
        }
        if (manual) selectChip(chipSel);
        updateReadout();
    }

    @Override public void onCameraError(String id, String msg, boolean openFailed) {
        if (openFailed && id != null && !unlockTried.contains(id)) {
            unlockTried.add(id);
            Toast.makeText(this, "Объектив закрыт MIUI — разблокирую через root…", Toast.LENGTH_SHORT).show();
            new Thread(() -> {
                String r = unlockLenses(true);
                main.postDelayed(() -> {
                    if (r.startsWith("нет root")) Toast.makeText(this, r, Toast.LENGTH_LONG).show();
                    if (!isFinishing()) openCurrent();
                }, 2500);
            }).start();
            return;
        }
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
        texture.animate().alpha(1f).setDuration(120).start();
        if (openFailed && (front || avail.get(slot) != SLOTS[1])) {
            front = false;
            ruler.setVisibility(View.VISIBLE);
            for (int i = 0; i < avail.size(); i++) if (avail.get(i) == SLOTS[1]) slot = i;
            rulerMm = 23f;
            ruler.setValue(23f);
            openCurrent();
        }
    }

    @Override public void onShutter() {
        if (sp.getBoolean(Prefs.SOUND, true)) sound.play(MediaActionSound.SHUTTER_CLICK);
        texture.animate().alpha(0.15f).setDuration(50)
                .withEndAction(() -> texture.animate().alpha(1f).setDuration(160).start()).start();
        long exp = manual && cam.expManual > 0 ? cam.expManual : 0;
        if (exp >= 400_000_000L) {
            final long start = System.currentTimeMillis();
            final float total = exp / 1e6f;
            main.post(new Runnable() {
                @Override public void run() {
                    float p = (System.currentTimeMillis() - start) / total;
                    if (p >= 1f) { shutter.setProgress(-1); return; }
                    shutter.setProgress(p);
                    main.postDelayed(this, 30);
                }
            });
        }
    }

    @Override public void onSaved(Uri uri, Bitmap bm) {
        lastUri = uri;
        if (bm != null) {
            thumb.setImageBitmap(bm);
            thumb.setScaleX(0.6f);
            thumb.setScaleY(0.6f);
            thumb.animate().scaleX(1f).scaleY(1f).setDuration(260).setInterpolator(new DecelerateInterpolator(2f)).start();
        }
    }

    @Override public void onStats(int iso, long exp, float focus) {
        lastIso = iso;
        lastExp = exp;
        updateReadout();
    }

    @Override public void onHistogram(float[] bins) {
        histo.setBins(bins);
    }

    // ================================================================== галерея, root

    private void openGallery() {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW);
            if (lastUri != null) i.setDataAndType(lastUri, "image/jpeg");
            else i.setDataAndType(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "image/*");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(i);
        } catch (Throwable t) {
            Toast.makeText(this, "Не удалось открыть галерею", Toast.LENGTH_SHORT).show();
        }
    }

    private void loadLastThumb() {
        new Thread(() -> {
            try (Cursor c = getContentResolver().query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    new String[]{MediaStore.Images.Media._ID},
                    MediaStore.Images.Media.RELATIVE_PATH + " LIKE ?", new String[]{"DCIM/CleanCam%"},
                    MediaStore.Images.Media.DATE_ADDED + " DESC")) {
                if (c != null && c.moveToFirst()) {
                    Uri u = Uri.withAppendedPath(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, String.valueOf(c.getLong(0)));
                    Bitmap bm = getContentResolver().loadThumbnail(u, new Size(200, 200), null);
                    main.post(() -> {
                        if (lastUri == null) {
                            lastUri = u;
                            thumb.setImageBitmap(bm);
                        }
                    });
                }
            } catch (Throwable ignore) {
            }
        }).start();
    }

    /** MIUI прячет широкий и телеобъективы от сторонних приложений — добавляем CleanCam в белый список. */
    String unlockLenses(boolean restartCameraServer) {
        String sh = "P=" + getPackageName() + "; "
                + "add(){ cur=$(getprop $1); case \",$cur,\" in *\",$P,\"*) echo \"$1: уже\";; *) "
                + "if [ -z \"$cur\" ]; then nv=$P; else nv=\"$cur,$P\"; fi; "
                + "resetprop $1 \"$nv\" 2>/dev/null || setprop $1 \"$nv\"; echo \"$1: добавлено\";; esac; }; "
                + "add vendor.camera.aux.packagelist; add persist.vendor.camera.privapp.list; "
                + (restartCameraServer ? "for p in $(pidof cameraserver); do kill $p; done; " : "")
                + "echo OK";
        try {
            Process p = new ProcessBuilder("su", "-c", sh).redirectErrorStream(true).start();
            p.getOutputStream().close();
            BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()));
            StringBuilder out = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) out.append(line).append('\n');
            p.waitFor();
            return out.toString().contains("OK") ? out.toString() : "нет root-доступа: широкий и телеобъективы могут быть недоступны";
        } catch (Throwable t) {
            return "нет root-доступа: широкий и телеобъективы могут быть недоступны";
        }
    }
}
