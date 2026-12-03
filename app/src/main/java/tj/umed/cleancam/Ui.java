package tj.umed.cleancam;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

/** Рисованные элементы интерфейса CleanCam. Без ресурсов — всё на Canvas. */
public final class Ui {

    // ------------------------------------------------------------------ палитра

    public static final int BG = Color.rgb(10, 10, 11);
    public static final int SURFACE = Color.argb(235, 24, 24, 26);
    public static final int TEXT = Color.rgb(242, 242, 242);
    public static final int TEXT2 = Color.rgb(138, 138, 142);
    public static final int ACCENT = Color.rgb(255, 181, 71);
    public static final int SCRIM = Color.argb(110, 0, 0, 0);

    public static final Typeface NUM = Typeface.create("sans-serif-condensed", Typeface.BOLD);
    public static final Typeface MEDIUM = Typeface.create("sans-serif-medium", Typeface.NORMAL);

    static float dp(Context c, float v) { return v * c.getResources().getDisplayMetrics().density; }

    // ------------------------------------------------------------------ иконки

    public static class Icon extends View {
        public static final int FLIP = 0, SLIDERS = 1, TIMER = 2, GEAR = 3, CLOSE = 4;
        private final int type;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint t = new Paint(Paint.ANTI_ALIAS_FLAG);
        public String badge;
        public boolean active;

        public Icon(Context c, int type) {
            super(c);
            this.type = type;
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            p.setStrokeWidth(dp(c, 1.8f));
            t.setTypeface(NUM);
            t.setTextAlign(Paint.Align.CENTER);
            t.setTextSize(dp(c, 10));
            setClickable(true);
        }

        @Override public void setPressed(boolean pr) {
            super.setPressed(pr);
            animate().scaleX(pr ? 0.88f : 1f).scaleY(pr ? 0.88f : 1f).setDuration(90).start();
        }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), cx = w / 2, cy = h / 2, s = Math.min(w, h) * 0.30f;
            p.setColor(active ? ACCENT : TEXT);
            Path path = new Path();
            switch (type) {
                case FLIP: {
                    RectF r = new RectF(cx - s, cy - s, cx + s, cy + s);
                    c.drawArc(r, 200, 140, false, p);
                    c.drawArc(r, 20, 140, false, p);
                    float a = s * 0.35f;
                    // наконечники стрелок
                    path.moveTo(cx + s * 0.94f - a, cy - s * 0.34f - a * 0.2f);
                    path.lineTo(cx + s * 0.94f, cy - s * 0.34f);
                    path.lineTo(cx + s * 0.94f + a * 0.2f, cy - s * 0.34f - a);
                    path.moveTo(cx - s * 0.94f + a, cy + s * 0.34f + a * 0.2f);
                    path.lineTo(cx - s * 0.94f, cy + s * 0.34f);
                    path.lineTo(cx - s * 0.94f - a * 0.2f, cy + s * 0.34f + a);
                    c.drawPath(path, p);
                    break;
                }
                case SLIDERS: {
                    float[] knob = {0.35f, -0.4f, 0.1f};
                    for (int i = 0; i < 3; i++) {
                        float y = cy + (i - 1) * s * 0.75f;
                        c.drawLine(cx - s, y, cx + s, y, p);
                        Paint f = new Paint(Paint.ANTI_ALIAS_FLAG);
                        f.setColor(p.getColor());
                        c.drawCircle(cx + knob[i] * s, y, s * 0.22f, f);
                    }
                    break;
                }
                case TIMER: {
                    c.drawCircle(cx, cy + s * 0.1f, s * 0.9f, p);
                    c.drawLine(cx, cy + s * 0.1f, cx, cy - s * 0.4f, p);
                    c.drawLine(cx - s * 0.3f, cy - s * 1.05f, cx + s * 0.3f, cy - s * 1.05f, p);
                    if (badge != null) {
                        t.setColor(ACCENT);
                        c.drawText(badge, cx + s * 1.15f, cy + s * 1.25f, t);
                    }
                    break;
                }
                case GEAR: {
                    c.drawCircle(cx, cy, s * 0.38f, p);
                    for (int i = 0; i < 8; i++) {
                        double a = Math.PI / 4 * i;
                        c.drawLine(cx + (float) Math.cos(a) * s * 0.7f, cy + (float) Math.sin(a) * s * 0.7f,
                                cx + (float) Math.cos(a) * s, cy + (float) Math.sin(a) * s, p);
                    }
                    c.drawCircle(cx, cy, s * 0.7f, p);
                    break;
                }
                case CLOSE: {
                    c.drawLine(cx - s * 0.6f, cy - s * 0.6f, cx + s * 0.6f, cy + s * 0.6f, p);
                    c.drawLine(cx + s * 0.6f, cy - s * 0.6f, cx - s * 0.6f, cy + s * 0.6f, p);
                    break;
                }
            }
        }
    }

    // ------------------------------------------------------------------ спуск

    public static class Shutter extends View {
        private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint arc = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float press = 0f;
        private float progress = -1f;
        public boolean manualStyle;

        public Shutter(Context c) {
            super(c);
            ring.setStyle(Paint.Style.STROKE);
            ring.setColor(TEXT);
            arc.setStyle(Paint.Style.STROKE);
            arc.setStrokeCap(Paint.Cap.ROUND);
            arc.setColor(ACCENT);
            setClickable(true);
        }

        @Override public void setPressed(boolean pr) {
            super.setPressed(pr);
            ValueAnimator a = ValueAnimator.ofFloat(press, pr ? 1f : 0f);
            a.setDuration(pr ? 80 : 180);
            a.addUpdateListener(x -> { press = (float) x.getAnimatedValue(); invalidate(); });
            a.start();
        }

        /** Прогресс таймера / длинной выдержки 0..1, -1 = скрыть. */
        public void setProgress(float p) { progress = p; invalidate(); }

        @Override protected void onDraw(Canvas c) {
            float cx = getWidth() / 2f, cy = getHeight() / 2f, r = Math.min(cx, cy);
            float sw = r * 0.06f;
            ring.setStrokeWidth(sw);
            ring.setAlpha(200 + (int) (55 * press));
            c.drawCircle(cx, cy, r - sw, ring);
            fill.setColor(manualStyle ? ACCENT : TEXT);
            c.drawCircle(cx, cy, r * (0.78f - 0.10f * press), fill);
            if (progress >= 0) {
                arc.setStrokeWidth(sw * 1.4f);
                RectF o = new RectF(cx - r + sw, cy - r + sw, cx + r - sw, cy + r - sw);
                c.drawArc(o, -90, 360 * progress, false, arc);
            }
        }
    }

    // ------------------------------------------------------------------ линейка фокусных

    public interface RulerListener { void onRuler(float mm, boolean dragging); }

    /** Логарифмическая шкала фокусных расстояний, значение — под центральной риской. */
    public static class FocalRuler extends View {
        private float minMm = 12, maxMm = 240, value = 23;
        private float[] marks = {12, 23, 75, 120};
        private final Paint tick = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint label = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint big = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint small = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint notch = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint shade = new Paint();
        private final float pxPerLn;
        private float downX, downVal;
        private boolean dragging, moved;
        private int lastMark = -1;
        private ValueAnimator anim;
        public RulerListener listener;
        public String sub = "";

        public FocalRuler(Context c) {
            super(c);
            pxPerLn = dp(c, 120);
            tick.setStrokeCap(Paint.Cap.ROUND);
            label.setTypeface(NUM);
            label.setTextAlign(Paint.Align.CENTER);
            label.setTextSize(dp(c, 11));
            big.setTypeface(NUM);
            big.setTextAlign(Paint.Align.CENTER);
            big.setTextSize(dp(c, 20));
            big.setColor(TEXT);
            small.setTypeface(MEDIUM);
            small.setTextAlign(Paint.Align.CENTER);
            small.setTextSize(dp(c, 10));
            small.setColor(TEXT2);
            notch.setColor(ACCENT);
        }

        public void setMarks(float[] m, float max) {
            marks = m;
            minMm = m[0];
            maxMm = max;
            invalidate();
        }

        public void setValue(float mm) {
            value = Math.max(minMm, Math.min(maxMm, mm));
            invalidate();
        }

        public float getValue() { return value; }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            shade.setShader(new LinearGradient(0, 0, 0, h, Color.TRANSPARENT, Color.argb(150, 0, 0, 0), Shader.TileMode.CLAMP));
        }

        private float x(float mm) {
            return getWidth() / 2f + (float) (Math.log(mm) - Math.log(value)) * pxPerLn;
        }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), cx = w / 2f;
            c.drawRect(0, 0, w, h, shade);
            float base = h - dp(getContext(), 14);
            // мелкие деления
            for (int mm = (int) Math.ceil(minMm); mm <= maxMm; ) {
                float xx = x(mm);
                int step = mm < 30 ? 1 : mm < 100 ? 5 : 10;
                if (xx > -10 && xx < w + 10) {
                    float fade = 1f - Math.min(1f, Math.abs(xx - cx) / (w / 2f));
                    boolean ten = mm % (step * 5) == 0;
                    tick.setColor(Color.argb((int) (60 + 140 * fade), 255, 255, 255));
                    tick.setStrokeWidth(dp(getContext(), 1.2f));
                    c.drawLine(xx, base, xx, base - dp(getContext(), ten ? 9 : 5), tick);
                }
                mm += step;
            }
            // объективы
            for (float m : marks) {
                float xx = x(m);
                if (xx < -40 || xx > w + 40) continue;
                boolean near = Math.abs(Math.log(m) - Math.log(value)) < 0.03;
                tick.setColor(near ? ACCENT : TEXT);
                tick.setStrokeWidth(dp(getContext(), 2f));
                c.drawLine(xx, base, xx, base - dp(getContext(), 14), tick);
                label.setColor(near ? ACCENT : TEXT);
                c.drawText(trim(m), xx, base - dp(getContext(), 19), label);
            }
            // центральная риска и значение
            Path tri = new Path();
            float s = dp(getContext(), 5);
            tri.moveTo(cx - s, h);
            tri.lineTo(cx + s, h);
            tri.lineTo(cx, h - s * 1.4f);
            tri.close();
            c.drawPath(tri, notch);
            String v = trim(value);
            c.drawText(v, cx, dp(getContext(), 22), big);
            c.drawText("мм" + (sub.isEmpty() ? "" : "  ·  " + sub), cx, dp(getContext(), 35), small);
        }

        static String trim(float mm) {
            return mm >= 30 ? String.valueOf(Math.round(mm)) : String.valueOf(Math.round(mm));
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if (anim != null) anim.cancel();
                    downX = e.getX();
                    downVal = value;
                    dragging = true;
                    moved = false;
                    getParent().requestDisallowInterceptTouchEvent(true);
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dx = e.getX() - downX;
                    if (Math.abs(dx) > dp(getContext(), 4)) moved = true;
                    if (!moved) return true;
                    setValue((float) Math.exp(Math.log(downVal) - dx / pxPerLn));
                    tickOnMarks();
                    if (listener != null) listener.onRuler(value, true);
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL: {
                    dragging = false;
                    float target = value;
                    if (!moved) {
                        // касание: перейти к ближайшему объективу по месту касания
                        float tapMm = (float) Math.exp(Math.log(value) + (e.getX() - getWidth() / 2f) / pxPerLn);
                        target = nearestMark(tapMm, 10f);
                    } else {
                        float nm = nearestMark(value, 0.07f);
                        if (nm > 0) target = nm;
                    }
                    animateTo(target > 0 ? target : value);
                    return true;
                }
            }
            return super.onTouchEvent(e);
        }

        private float nearestMark(float mm, float maxLnDist) {
            float best = -1;
            double bd = maxLnDist;
            for (float m : marks) {
                double d = Math.abs(Math.log(m) - Math.log(mm));
                if (d < bd) { bd = d; best = m; }
            }
            return best;
        }

        private void tickOnMarks() {
            int idx = -1;
            for (int i = 0; i < marks.length; i++)
                if (Math.abs(Math.log(marks[i]) - Math.log(value)) < 0.02) idx = i;
            if (idx >= 0 && idx != lastMark) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            lastMark = idx;
        }

        public void animateTo(float mm) {
            if (anim != null) anim.cancel();
            anim = ValueAnimator.ofFloat(value, mm);
            anim.setDuration(220);
            anim.setInterpolator(new DecelerateInterpolator());
            anim.addUpdateListener(a -> { setValue((float) a.getAnimatedValue()); if (listener != null) listener.onRuler(value, true); });
            anim.addListener(new android.animation.AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(android.animation.Animator a) {
                    tickOnMarks();
                    if (listener != null) listener.onRuler(value, false);
                }
            });
            anim.start();
        }

        public boolean isDragging() { return dragging; }
    }

    // ------------------------------------------------------------------ колесо значений

    public interface WheelListener { void onWheel(int index); }

    /** Горизонтальный «диск» с делениями. Значение — под центральной риской. */
    public static class Wheel extends View {
        private String[] items = {"AUTO"};
        private float offset = 0;     // позиция в индексах (дробная)
        private final float spacing;
        private final Paint tick = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint lbl = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint center = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float downX, downOffset;
        private VelocityTracker vt;
        private ValueAnimator anim;
        private int lastIdx = 0;
        public WheelListener listener;

        public Wheel(Context c) {
            super(c);
            spacing = dp(c, 58);
            tick.setStrokeCap(Paint.Cap.ROUND);
            lbl.setTypeface(NUM);
            lbl.setTextAlign(Paint.Align.CENTER);
            lbl.setTextSize(dp(c, 13));
            center.setColor(ACCENT);
            center.setStrokeWidth(dp(c, 2.2f));
            center.setStrokeCap(Paint.Cap.ROUND);
        }

        public void setItems(String[] it, int sel) {
            if (anim != null) anim.cancel();
            items = it;
            offset = Math.max(0, Math.min(it.length - 1, sel));
            lastIdx = Math.round(offset);
            invalidate();
        }

        public int index() { return Math.round(offset); }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), cx = w / 2f;
            float base = h * 0.62f;
            for (int i = 0; i < items.length; i++) {
                for (int k = 0; k < 5; k++) {
                    if (k > 0 && i == items.length - 1) break;
                    float xx = cx + (i + k / 5f - offset) * spacing;
                    if (xx < -spacing || xx > w + spacing) continue;
                    float fade = 1f - Math.min(1f, Math.abs(xx - cx) / (w / 2f));
                    tick.setColor(Color.argb((int) (40 + 170 * fade), 255, 255, 255));
                    tick.setStrokeWidth(dp(getContext(), k == 0 ? 1.6f : 1f));
                    c.drawLine(xx, base, xx, base - dp(getContext(), k == 0 ? 12 : 6), tick);
                    if (k == 0) {
                        boolean sel = i == Math.round(offset);
                        lbl.setColor(sel ? ACCENT : Color.argb((int) (60 + 195 * fade), 255, 255, 255));
                        lbl.setTextSize(dp(getContext(), sel ? 15 : 12));
                        c.drawText(items[i], xx, base + dp(getContext(), 20), lbl);
                    }
                }
            }
            c.drawLine(cx, base - dp(getContext(), 18), cx, base + dp(getContext(), 2), center);
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            if (vt == null) vt = VelocityTracker.obtain();
            vt.addMovement(e);
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if (anim != null) anim.cancel();
                    downX = e.getX();
                    downOffset = offset;
                    getParent().requestDisallowInterceptTouchEvent(true);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    setOffset(downOffset - (e.getX() - downX) / spacing);
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL: {
                    vt.computeCurrentVelocity(1000);
                    float v = vt.getXVelocity();
                    vt.recycle();
                    vt = null;
                    float proj = offset - v * 0.18f / spacing;
                    if (Math.abs(e.getX() - downX) < dp(getContext(), 4)) {
                        proj = offset + (e.getX() - getWidth() / 2f) / spacing;   // касание по делению
                    }
                    int target = Math.max(0, Math.min(items.length - 1, Math.round(proj)));
                    snap(target);
                    return true;
                }
            }
            return super.onTouchEvent(e);
        }

        private void setOffset(float o) {
            offset = Math.max(-0.4f, Math.min(items.length - 0.6f, o));
            int idx = Math.max(0, Math.min(items.length - 1, Math.round(offset)));
            if (idx != lastIdx) {
                lastIdx = idx;
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                if (listener != null) listener.onWheel(idx);
            }
            invalidate();
        }

        private void snap(int target) {
            anim = ValueAnimator.ofFloat(offset, target);
            anim.setDuration(Math.min(450, 120 + (long) (Math.abs(offset - target) * 60)));
            anim.setInterpolator(new DecelerateInterpolator(1.6f));
            anim.addUpdateListener(a -> setOffset((float) a.getAnimatedValue()));
            anim.start();
        }
    }

    // ------------------------------------------------------------------ гистограмма

    public static class Histogram extends View {
        private float[] bins;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint clip = new Paint(Paint.ANTI_ALIAS_FLAG);

        public Histogram(Context c) {
            super(c);
            fill.setColor(Color.argb(200, 255, 255, 255));
            bg.setColor(Color.argb(110, 0, 0, 0));
            clip.setColor(Color.rgb(255, 90, 79));
        }

        public void setBins(float[] b) { bins = b; invalidate(); }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), r = dp(getContext(), 8);
            c.drawRoundRect(0, 0, w, h, r, r, bg);
            if (bins == null) return;
            float max = 0;
            for (float v : bins) max = Math.max(max, v);
            if (max <= 0) return;
            float pad = dp(getContext(), 5), iw = w - pad * 2, ih = h - pad * 2;
            Path p = new Path();
            p.moveTo(pad, pad + ih);
            for (int i = 0; i < bins.length; i++) {
                float x = pad + iw * i / (bins.length - 1f);
                float y = pad + ih - ih * (float) Math.sqrt(bins[i] / max);
                p.lineTo(x, y);
            }
            p.lineTo(pad + iw, pad + ih);
            p.close();
            c.drawPath(p, fill);
            float total = 0;
            for (float v : bins) total += v;
            if (bins[bins.length - 1] / total > 0.02f) c.drawRect(w - pad - dp(getContext(), 2), pad, w - pad, pad + ih, clip);
            if (bins[0] / total > 0.02f) c.drawRect(pad, pad, pad + dp(getContext(), 2), pad + ih, clip);
        }
    }

    // ------------------------------------------------------------------ слой видоискателя

    /** Сетка, уровень, скобки фокуса, обратный отсчёт. */
    public static class Overlay extends View {
        public boolean grid = true, level = true;
        private float roll = 0;
        private boolean levelValid;
        private float fx = -1, fy = -1;
        private long focusAt;
        private String countdown;
        private final Paint gp = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint lp = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fp = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint cd = new Paint(Paint.ANTI_ALIAS_FLAG);

        public Overlay(Context c) {
            super(c);
            gp.setColor(Color.argb(70, 255, 255, 255));
            gp.setStrokeWidth(dp(c, 0.8f));
            lp.setStrokeWidth(dp(c, 1.6f));
            lp.setStrokeCap(Paint.Cap.ROUND);
            fp.setStyle(Paint.Style.STROKE);
            fp.setStrokeWidth(dp(c, 1.8f));
            fp.setStrokeCap(Paint.Cap.ROUND);
            cd.setTypeface(NUM);
            cd.setTextAlign(Paint.Align.CENTER);
            cd.setColor(TEXT);
            cd.setTextSize(dp(c, 96));
            cd.setShadowLayer(dp(c, 8), 0, 0, Color.argb(160, 0, 0, 0));
        }

        public void setRoll(float deg, boolean valid) {
            if (Math.abs(deg - roll) < 0.15f && valid == levelValid) return;
            roll = deg;
            levelValid = valid;
            invalidate();
        }

        public void showFocus(float x, float y) {
            fx = x; fy = y;
            focusAt = System.currentTimeMillis();
            invalidate();
        }

        public void setCountdown(String s) { countdown = s; invalidate(); }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            if (grid) {
                for (int i = 1; i < 3; i++) {
                    c.drawLine(w * i / 3f, 0, w * i / 3f, h, gp);
                    c.drawLine(0, h * i / 3f, w, h * i / 3f, gp);
                }
            }
            if (level && levelValid) {
                float cx = w / 2f, cy = h / 2f, len = w * 0.16f, gap = w * 0.035f;
                boolean ok = Math.abs(roll) < 1.0f;
                lp.setColor(ok ? ACCENT : Color.argb(210, 255, 255, 255));
                c.save();
                c.rotate(ok ? 0 : -roll, cx, cy);
                c.drawLine(cx - len, cy, cx - gap, cy, lp);
                c.drawLine(cx + gap, cy, cx + len, cy, lp);
                c.restore();
                lp.setColor(Color.argb(120, 255, 255, 255));
                c.drawLine(cx - len * 1.25f, cy, cx - len * 1.1f, cy, lp);
                c.drawLine(cx + len * 1.1f, cy, cx + len * 1.25f, cy, lp);
            }
            long dt = System.currentTimeMillis() - focusAt;
            if (fx >= 0 && dt < 1800) {
                float k = dt < 220 ? 1.35f - 0.35f * dt / 220f : 1f;
                float s = w / 10f * k, a = s * 0.38f;
                int alpha = dt > 1300 ? (int) (255 * (1800 - dt) / 500f) : 255;
                fp.setColor(ACCENT);
                fp.setAlpha(alpha);
                float l = fx - s, r = fx + s, t = fy - s, b = fy + s;
                c.drawLine(l, t, l + a, t, fp); c.drawLine(l, t, l, t + a, fp);
                c.drawLine(r, t, r - a, t, fp); c.drawLine(r, t, r, t + a, fp);
                c.drawLine(l, b, l + a, b, fp); c.drawLine(l, b, l, b - a, fp);
                c.drawLine(r, b, r - a, b, fp); c.drawLine(r, b, r, b - a, fp);
                c.drawCircle(fx, fy, dp(getContext(), 1.6f), fp);
                postInvalidateOnAnimation();
            }
            if (countdown != null) c.drawText(countdown, w / 2f, h / 2f + cd.getTextSize() / 3f, cd);
        }
    }

    private Ui() { }
}
