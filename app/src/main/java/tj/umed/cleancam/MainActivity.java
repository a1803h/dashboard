package tj.umed.cleancam;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.SurfaceTexture;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.media.MediaActionSound;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.Range;
import android.util.Rational;
import android.util.Size;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.OrientationEventListener;
import android.view.ScaleGestureDetector;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public class MainActivity extends Activity implements CameraController.Listener {

    // ------------------------------------------------------------------ объективы

    private static final String[] LENS_KEYS = {"uw", "main", "tele", "peri"};
    private static final String[] LENS_LABELS = {"0.6", "1", "3.2", "5"};
    private static final float[] LENS_BASE = {0.6f, 1f, 3.2f, 5f};
    private static final String[] LENS_PREF = {Prefs.ID_UW, Prefs.ID_MAIN, Prefs.ID_TELE, Prefs.ID_PERI};
    private static final String[] LENS_DEF = {Prefs.DEF_UW, Prefs.DEF_MAIN, Prefs.DEF_TELE, Prefs.DEF_PERI};

    private int lens = 1;           // индекс в LENS_*
    private boolean frontActive = false;

    // ------------------------------------------------------------------ интерфейс

    private SharedPreferences sp;
    private CameraController cam;
    private CameraManager cm;
    private TextureView texture;
    private Widgets.Overlay overlay;
    private Widgets.Shutter shutter;
    private ImageView thumb;
    private TextView info, tabPro, tabPhoto, switchBtn;
    private final TextView[] pills = new TextView[4];
    private LinearLayout pillRow, proPanel;
    private final TextView[] proItems = new TextView[5];
    private SeekBar proSeek;
    private TextView proAuto;
    private int proSel = -1;
    private Uri lastUri;
    private MediaActionSound sound;
    private OrientationEventListener orient;
    private ScaleGestureDetector scaleDetector;
    private boolean scaling;
    private float downX, downY;
    private boolean pro = false;
    private boolean permitted = false;
    private final Set<String> unlockTried = new HashSet<>();
    private static boolean unlockedThisProcess = false;
    private final Handler main = new Handler(Looper.getMainLooper());

    private int lastIso;
    private long lastExp;
    private float lastFocus = -1;

    private int dp(float v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Window w = getWindow();
        w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON | WindowManager.LayoutParams.FLAG_FULLSCREEN);
        w.setNavigationBarColor(Color.BLACK);
        w.setStatusBarColor(Color.BLACK);

        sp = Prefs.get(this);
        cm = (CameraManager) getSystemService(CAMERA_SERVICE);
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
                    rotateIcons(r);
                }
            }
        };

        permitted = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
        if (!permitted) requestPermissions(new String[]{Manifest.permission.CAMERA}, 1);

        if (!unlockedThisProcess) {
            unlockedThisProcess = true;
            new Thread(() -> unlockLenses(false)).start();
        }
        loadLastThumb();
    }

    private void buildUi() {
        int W = getResources().getDisplayMetrics().widthPixels;

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.BLACK);

        // Верхняя панель
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(16), 0, dp(8), 0);
        info = new TextView(this);
        info.setTextColor(Color.rgb(170, 170, 170));
        info.setTextSize(12);
        top.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView gear = new TextView(this);
        gear.setText("⚙");
        gear.setTextSize(24);
        gear.setTextColor(Color.WHITE);
        gear.setPadding(dp(12), dp(4), dp(12), dp(4));
        gear.setOnClickListener(v -> startActivity(new Intent(this, SettingsActivity.class)));
        top.addView(gear);
        root.addView(top, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52)));

        // Превью 3:4
        FrameLayout pf = new FrameLayout(this);
        texture = new TextureView(this);
        texture.setSurfaceTextureListener(textureListener);
        pf.addView(texture, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        overlay = new Widgets.Overlay(this);
        pf.addView(overlay, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        pillRow = new LinearLayout(this);
        pillRow.setOrientation(LinearLayout.HORIZONTAL);
        pillRow.setGravity(Gravity.CENTER);
        GradientDrawable rowBg = new GradientDrawable();
        rowBg.setColor(Color.argb(90, 0, 0, 0));
        rowBg.setCornerRadius(dp(24));
        pillRow.setBackground(rowBg);
        pillRow.setPadding(dp(4), dp(4), dp(4), dp(4));
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            TextView p = new TextView(this);
            p.setGravity(Gravity.CENTER);
            p.setTextSize(12);
            p.setTypeface(Typeface.DEFAULT_BOLD);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(40), dp(40));
            lp.setMargins(dp(3), 0, dp(3), 0);
            p.setOnClickListener(v -> selectLens(idx));
            pills[i] = p;
            pillRow.addView(p, lp);
        }
        FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        plp.bottomMargin = dp(16);
        pf.addView(pillRow, plp);
        root.addView(pf, new LinearLayout.LayoutParams(W, W * 4 / 3));

        // Нижняя часть
        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.VERTICAL);
        bottom.setGravity(Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM);
        bottom.setPadding(0, dp(4), 0, dp(20));

        buildProPanel(bottom);

        LinearLayout tabs = new LinearLayout(this);
        tabs.setGravity(Gravity.CENTER);
        tabPro = tab("ПРО", v -> setPro(true));
        tabPhoto = tab("ФОТО", v -> setPro(false));
        tabs.addView(tabPro);
        tabs.addView(tabPhoto);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.bottomMargin = dp(14);
        bottom.addView(tabs, tlp);

        LinearLayout ctrl = new LinearLayout(this);
        ctrl.setOrientation(LinearLayout.HORIZONTAL);
        ctrl.setGravity(Gravity.CENTER_VERTICAL);

        thumb = new ImageView(this);
        thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GradientDrawable tb = new GradientDrawable();
        tb.setShape(GradientDrawable.OVAL);
        tb.setColor(Color.rgb(40, 40, 40));
        tb.setStroke(dp(1.5f), Color.WHITE);
        thumb.setBackground(tb);
        thumb.setPadding(dp(1.5f), dp(1.5f), dp(1.5f), dp(1.5f));
        thumb.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) { o.setOval(0, 0, v.getWidth(), v.getHeight()); }
        });
        thumb.setClipToOutline(true);
        thumb.setOnClickListener(v -> openGallery());

        shutter = new Widgets.Shutter(this);
        shutter.setOnClickListener(v -> cam.takePicture());

        switchBtn = new TextView(this);
        switchBtn.setText("⟳");
        switchBtn.setTextSize(24);
        switchBtn.setTextColor(Color.WHITE);
        switchBtn.setGravity(Gravity.CENTER);
        GradientDrawable sb = new GradientDrawable();
        sb.setShape(GradientDrawable.OVAL);
        sb.setColor(Color.argb(60, 255, 255, 255));
        switchBtn.setBackground(sb);
        switchBtn.setOnClickListener(v -> toggleFront());

        ctrl.addView(centered(thumb, dp(48)), new LinearLayout.LayoutParams(0, dp(80), 1f));
        ctrl.addView(centered(shutter, dp(78)), new LinearLayout.LayoutParams(0, dp(80), 1f));
        ctrl.addView(centered(switchBtn, dp(48)), new LinearLayout.LayoutParams(0, dp(80), 1f));
        bottom.addView(ctrl, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(80)));

        root.addView(bottom, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);

        scaleDetector = new ScaleGestureDetector(this, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScaleBegin(ScaleGestureDetector d) { scaling = true; return true; }
            @Override public boolean onScale(ScaleGestureDetector d) {
                cam.setZoom(cam.getZoom() * d.getScaleFactor());
                updatePills();
                return true;
            }
        });
        texture.setOnTouchListener((v, e) -> {
            scaleDetector.onTouchEvent(e);
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    scaling = false;
                    downX = e.getX(); downY = e.getY();
                    break;
                case MotionEvent.ACTION_UP:
                    if (!scaling && Math.abs(e.getX() - downX) < dp(10) && Math.abs(e.getY() - downY) < dp(10)) {
                        overlay.showFocus(e.getX(), e.getY());
                        cam.touchFocus(e.getX() / v.getWidth(), e.getY() / v.getHeight());
                    }
                    break;
            }
            return true;
        });
        updateTabs();
    }

    private View centered(View v, int size) {
        FrameLayout f = new FrameLayout(this);
        f.addView(v, new FrameLayout.LayoutParams(size, size, Gravity.CENTER));
        return f;
    }

    private TextView tab(String text, View.OnClickListener l) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(14);
        t.setPadding(dp(16), dp(6), dp(16), dp(6));
        t.setOnClickListener(l);
        return t;
    }

    // ------------------------------------------------------------------ режим Про

    private static final int[] ISO_STEPS = {50, 64, 80, 100, 125, 160, 200, 250, 320, 400, 500, 640, 800,
            1000, 1250, 1600, 2000, 2500, 3200, 4000, 5000, 6400};
    private static final long[] EXP_DEN = {8000, 4000, 2000, 1000, 500, 250, 125, 60, 30, 15, 8, 4, 2, 1};
    private static final int[] WB_MODES = {CaptureRequest.CONTROL_AWB_MODE_AUTO, CaptureRequest.CONTROL_AWB_MODE_INCANDESCENT,
            CaptureRequest.CONTROL_AWB_MODE_FLUORESCENT, CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT,
            CaptureRequest.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT};
    private static final String[] WB_LABELS = {"A", "Лампа", "Флуор.", "Солнце", "Облачно"};

    private List<Integer> isoList = new ArrayList<>();
    private List<Long> expList = new ArrayList<>();

    private void buildProPanel(LinearLayout parent) {
        proPanel = new LinearLayout(this);
        proPanel.setOrientation(LinearLayout.VERTICAL);
        proPanel.setVisibility(View.GONE);

        LinearLayout seekRow = new LinearLayout(this);
        seekRow.setGravity(Gravity.CENTER_VERTICAL);
        seekRow.setPadding(dp(12), 0, dp(12), 0);
        proSeek = new SeekBar(this);
        proSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean user) { if (user) onProSeek(p); }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) { }
        });
        seekRow.addView(proSeek, new LinearLayout.LayoutParams(0, dp(40), 1f));
        proAuto = new TextView(this);
        proAuto.setText("A");
        proAuto.setTextSize(16);
        proAuto.setTypeface(Typeface.DEFAULT_BOLD);
        proAuto.setTextColor(Color.rgb(255, 196, 0));
        proAuto.setPadding(dp(12), dp(6), dp(12), dp(6));
        proAuto.setOnClickListener(v -> proToAuto());
        seekRow.addView(proAuto);
        seekRow.setVisibility(View.INVISIBLE);
        proPanel.addView(seekRow);

        LinearLayout items = new LinearLayout(this);
        items.setGravity(Gravity.CENTER);
        String[] names = {"ISO", "S", "F", "WB", "EV"};
        for (int i = 0; i < 5; i++) {
            final int idx = i;
            TextView t = new TextView(this);
            t.setGravity(Gravity.CENTER);
            t.setTextSize(12);
            t.setTextColor(Color.WHITE);
            t.setTag(names[i]);
            t.setOnClickListener(v -> {
                proSel = proSel == idx ? -1 : idx;
                seekRow.setVisibility(proSel >= 0 ? View.VISIBLE : View.INVISIBLE);
                setupSeek();
                updateProLabels();
            });
            proItems[i] = t;
            items.addView(t, new LinearLayout.LayoutParams(0, dp(44), 1f));
        }
        proPanel.addView(items);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        parent.addView(proPanel, lp);
    }

    private void prepareProRanges() {
        CameraCharacteristics c = cam.characteristics();
        isoList.clear();
        expList.clear();
        if (c == null) return;
        Range<Integer> ir = c.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE);
        Range<Long> er = c.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE);
        for (int iso : ISO_STEPS) if (ir == null || ir.contains(iso)) isoList.add(iso);
        for (long d : EXP_DEN) {
            long ns = 1_000_000_000L / d;
            if (er == null || er.contains(ns)) expList.add(ns);
        }
    }

    private void setupSeek() {
        CameraCharacteristics c = cam.characteristics();
        if (proSel < 0 || c == null) return;
        switch (proSel) {
            case 0: proSeek.setMax(Math.max(0, isoList.size() - 1));
                proSeek.setProgress(Math.max(0, isoList.indexOf(cam.isoManual > 0 ? cam.isoManual : nearestIso(lastIso))));
                break;
            case 1: proSeek.setMax(Math.max(0, expList.size() - 1));
                proSeek.setProgress(Math.max(0, nearestExpIdx(cam.expManual > 0 ? cam.expManual : lastExp)));
                break;
            case 2: proSeek.setMax(100);
                Float mf = c.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE);
                float cur = cam.focusManual >= 0 ? cam.focusManual : Math.max(0, lastFocus);
                proSeek.setProgress(mf != null && mf > 0 ? (int) (cur / mf * 100) : 0);
                break;
            case 3: proSeek.setMax(WB_MODES.length - 1);
                int wi = 0;
                for (int i = 0; i < WB_MODES.length; i++) if (WB_MODES[i] == cam.awbMode) wi = i;
                proSeek.setProgress(wi);
                break;
            case 4: Range<Integer> r = c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE);
                if (r == null) r = new Range<>(0, 0);
                proSeek.setMax(r.getUpper() - r.getLower());
                proSeek.setProgress(cam.evComp - r.getLower());
                break;
        }
    }

    private void onProSeek(int p) {
        CameraCharacteristics c = cam.characteristics();
        if (c == null) return;
        switch (proSel) {
            case 0: if (p < isoList.size()) cam.isoManual = isoList.get(p); break;
            case 1: if (p < expList.size()) cam.expManual = expList.get(p); break;
            case 2: Float mf = c.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE);
                if (mf != null && mf > 0) cam.focusManual = mf * p / 100f;
                break;
            case 3: cam.awbMode = WB_MODES[Math.min(p, WB_MODES.length - 1)]; break;
            case 4: Range<Integer> r = c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE);
                if (r != null) cam.evComp = r.getLower() + p;
                break;
        }
        cam.refresh();
        updateProLabels();
    }

    private void proToAuto() {
        switch (proSel) {
            case 0: cam.isoManual = -1; break;
            case 1: cam.expManual = -1; break;
            case 2: cam.focusManual = -1; break;
            case 3: cam.awbMode = CaptureRequest.CONTROL_AWB_MODE_AUTO; break;
            case 4: cam.evComp = 0; break;
        }
        cam.refresh();
        setupSeek();
        updateProLabels();
    }

    private void resetPro() {
        cam.isoManual = -1;
        cam.expManual = -1;
        cam.focusManual = -1;
        cam.awbMode = CaptureRequest.CONTROL_AWB_MODE_AUTO;
        cam.evComp = 0;
    }

    private int nearestIso(int iso) {
        int best = isoList.isEmpty() ? 100 : isoList.get(0);
        for (int v : isoList) if (Math.abs(v - iso) < Math.abs(best - iso)) best = v;
        return best;
    }

    private int nearestExpIdx(long ns) {
        int bi = 0;
        for (int i = 0; i < expList.size(); i++)
            if (Math.abs(Math.log(expList.get(i)) - Math.log(Math.max(1, ns))) < Math.abs(Math.log(expList.get(bi)) - Math.log(Math.max(1, ns)))) bi = i;
        return bi;
    }

    private static String expLabel(long ns) {
        if (ns <= 0) return "—";
        if (ns >= 500_000_000L) return String.format(Locale.US, "%.1f\"", ns / 1e9);
        return "1/" + Math.round(1e9 / ns);
    }

    private void updateProLabels() {
        if (!pro) return;
        CameraCharacteristics c = cam.characteristics();
        String[] v = new String[5];
        v[0] = cam.isoManual > 0 ? String.valueOf(cam.isoManual) : "A " + lastIso;
        v[1] = cam.expManual > 0 ? expLabel(cam.expManual) : "A " + expLabel(lastExp);
        float fd = cam.focusManual >= 0 ? cam.focusManual : lastFocus;
        String fs = fd <= 0.01f ? "∞" : String.format(Locale.US, "%.2fм", 1f / fd);
        v[2] = cam.focusManual >= 0 ? fs : "A " + (lastFocus >= 0 ? fs : "");
        int wi = 0;
        for (int i = 0; i < WB_MODES.length; i++) if (WB_MODES[i] == cam.awbMode) wi = i;
        v[3] = WB_LABELS[wi];
        Rational step = c != null ? c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP) : null;
        float ev = step != null ? cam.evComp * step.floatValue() : cam.evComp;
        v[4] = (ev > 0 ? "+" : "") + String.format(Locale.US, "%.1f", ev);
        for (int i = 0; i < 5; i++) {
            proItems[i].setText(proItems[i].getTag() + "\n" + v[i]);
            proItems[i].setTextColor(i == proSel ? Color.rgb(255, 196, 0) : Color.WHITE);
        }
    }

    private void setPro(boolean p) {
        if (pro == p) return;
        pro = p;
        cam.manual = p;
        proSel = -1;
        proPanel.setVisibility(p ? View.VISIBLE : View.GONE);
        ((View) proSeek.getParent()).setVisibility(View.INVISIBLE);
        cam.refresh();
        updateTabs();
        updateProLabels();
    }

    private void updateTabs() {
        tabPro.setTextColor(pro ? Color.rgb(255, 196, 0) : Color.rgb(200, 200, 200));
        tabPhoto.setTextColor(!pro ? Color.rgb(255, 196, 0) : Color.rgb(200, 200, 200));
        tabPro.setTypeface(pro ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        tabPhoto.setTypeface(!pro ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
    }

    // ------------------------------------------------------------------ объективы

    private String idFor(int i) {
        return sp.getString(LENS_PREF[i], LENS_DEF[i]).trim();
    }

    private String currentId() {
        return frontActive ? sp.getString(Prefs.ID_FRONT, Prefs.DEF_FRONT).trim() : idFor(lens);
    }

    private void selectLens(int i) {
        if (i == lens && !frontActive) return;
        lens = i;
        frontActive = false;
        reopen();
    }

    private void toggleFront() {
        frontActive = !frontActive;
        reopen();
    }

    private void reopen() {
        resetPro();
        updatePills();
        if (permitted && texture.isAvailable()) cam.open(currentId(), texture.getSurfaceTexture());
    }

    private void updatePills() {
        pillRow.setVisibility(frontActive ? View.INVISIBLE : View.VISIBLE);
        for (int i = 0; i < 4; i++) {
            TextView p = pills[i];
            boolean exists = CameraController.cameraInfo(cm, idFor(i)) != null;
            p.setVisibility(exists ? View.VISIBLE : View.GONE);
            boolean active = i == lens;
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(active ? Color.argb(160, 0, 0, 0) : Color.argb(60, 0, 0, 0));
            p.setBackground(g);
            if (active) {
                float z = LENS_BASE[i] * cam.getZoom();
                p.setText(trimZoom(z) + "x");
                p.setTextColor(Color.rgb(255, 196, 0));
            } else {
                p.setText(LENS_LABELS[i]);
                p.setTextColor(Color.WHITE);
            }
        }
    }

    private static String trimZoom(float z) {
        String s = String.format(Locale.US, "%.1f", z);
        return s.endsWith(".0") ? s.substring(0, s.length() - 2) : s;
    }

    private void updateInfo() {
        int nr = Prefs.i(sp, Prefs.NR, 0), edge = Prefs.i(sp, Prefs.EDGE, 0);
        String sh = sp.getBoolean(Prefs.SHARP_ON, true) ? sp.getString(Prefs.SHARP_VAL, "0") : "драйв.";
        info.setText("Шумодав " + Prefs.shortMode(nr) + " · Резкость " + Prefs.shortMode(edge) + " · Ш " + sh
                + " · кам " + currentId());
        overlay.showGrid = sp.getBoolean(Prefs.GRID, true);
        overlay.invalidate();
    }

    private void rotateIcons(int r) {
        float target = r == 270 ? 90 : -r;
        thumb.animate().rotation(target).setDuration(200).start();
        switchBtn.animate().rotation(target).setDuration(200).start();
        for (TextView p : pills) p.animate().rotation(target).setDuration(200).start();
    }

    // ------------------------------------------------------------------ жизненный цикл

    private final TextureView.SurfaceTextureListener textureListener = new TextureView.SurfaceTextureListener() {
        @Override public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) {
            if (permitted) cam.open(currentId(), st);
        }
        @Override public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) { }
        @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture st) { return true; }
        @Override public void onSurfaceTextureUpdated(SurfaceTexture st) { }
    };

    @Override protected void onResume() {
        super.onResume();
        cam.start();
        orient.enable();
        updatePills();
        updateInfo();
        if (permitted && texture.isAvailable()) cam.open(currentId(), texture.getSurfaceTexture());
    }

    @Override protected void onPause() {
        orient.disable();
        cam.stop();
        super.onPause();
    }

    @Override protected void onDestroy() {
        sound.release();
        super.onDestroy();
    }

    @Override public void onRequestPermissionsResult(int rc, String[] perms, int[] res) {
        permitted = res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED;
        if (permitted && texture.isAvailable()) cam.open(currentId(), texture.getSurfaceTexture());
        else if (!permitted) Toast.makeText(this, "Без доступа к камере работать не получится", Toast.LENGTH_LONG).show();
    }

    @Override public boolean onKeyDown(int code, KeyEvent e) {
        if ((code == KeyEvent.KEYCODE_VOLUME_DOWN || code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_CAMERA)
                && sp.getBoolean(Prefs.VOL_SHUTTER, true)) {
            if (e.getRepeatCount() == 0) cam.takePicture();
            return true;
        }
        return super.onKeyDown(code, e);
    }

    // ------------------------------------------------------------------ колбэки камеры

    @Override public void onCameraReady(String id) {
        prepareProRanges();
        updatePills();
        updateInfo();
        updateProLabels();
    }

    @Override public void onCameraError(String id, String msg, boolean openFailed) {
        if (openFailed && id != null && !unlockTried.contains(id)) {
            unlockTried.add(id);
            Toast.makeText(this, "Камера " + id + " закрыта MIUI, разблокирую через root…", Toast.LENGTH_SHORT).show();
            new Thread(() -> {
                String r = unlockLenses(true);
                main.postDelayed(() -> {
                    if (r.contains("нет root")) Toast.makeText(this, r, Toast.LENGTH_LONG).show();
                    if (!isFinishing() && texture.isAvailable()) cam.open(currentId(), texture.getSurfaceTexture());
                }, 2500);
            }).start();
            return;
        }
        Toast.makeText(this, "CleanCam: " + msg, Toast.LENGTH_LONG).show();
        if (openFailed && (frontActive || lens != 1)) {
            frontActive = false;
            lens = 1;
            reopen();
        }
    }

    @Override public void onShutter() {
        if (sp.getBoolean(Prefs.SOUND, true)) sound.play(MediaActionSound.SHUTTER_CLICK);
        texture.animate().alpha(0.2f).setDuration(60).withEndAction(() -> texture.animate().alpha(1f).setDuration(120).start()).start();
    }

    @Override public void onSaved(Uri uri, Bitmap bm) {
        lastUri = uri;
        if (bm != null) thumb.setImageBitmap(bm);
    }

    @Override public void onStats(int iso, long exp, float focus) {
        lastIso = iso;
        lastExp = exp;
        lastFocus = focus;
        if (pro) updateProLabels();
    }

    // ------------------------------------------------------------------ галерея, root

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
                    main.post(() -> { if (lastUri == null) { lastUri = u; thumb.setImageBitmap(bm); } });
                }
            } catch (Throwable ignore) { }
        }).start();
    }

    /**
     * MIUI прячет широкий модуль и телевики от сторонних приложений. Добавляем CleanCam
     * в белые списки Xiaomi (vendor.camera.aux.packagelist) через root.
     */
    String unlockLenses(boolean restartCameraServer) {
        String pkg = getPackageName();
        String sh = "P=" + pkg + "; "
                + "add(){ cur=$(getprop $1); case \",$cur,\" in *\",$P,\"*) echo \"$1: уже\";; *) "
                + "if [ -z \"$cur\" ]; then nv=$P; else nv=\"$cur,$P\"; fi; "
                + "resetprop $1 \"$nv\" 2>/dev/null || setprop $1 \"$nv\"; echo \"$1: добавлено\";; esac; }; "
                + "add vendor.camera.aux.packagelist; add persist.vendor.camera.privapp.list; "
                + (restartCameraServer ? "for p in $(pidof cameraserver); do kill $p; done; echo restarted; " : "")
                + "echo OK";
        try {
            Process p = new ProcessBuilder("su", "-c", sh).redirectErrorStream(true).start();
            p.getOutputStream().close();
            BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()));
            StringBuilder out = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) out.append(line).append('\n');
            p.waitFor();
            String s = out.toString();
            return s.contains("OK") ? s : "нет root-доступа: широкий и телеобъективы могут быть недоступны";
        } catch (Throwable t) {
            return "нет root-доступа: широкий и телеобъективы могут быть недоступны";
        }
    }
}
