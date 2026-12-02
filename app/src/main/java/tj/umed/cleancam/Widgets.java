package tj.umed.cleancam;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.view.View;

/** Простые рисованные элементы интерфейса в стиле MIUI. */
public final class Widgets {

    /** Сетка 3×3 и кольцо фокуса поверх превью. */
    public static class Overlay extends View {
        private final Paint grid = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        public boolean showGrid = true;
        private float fx = -1, fy = -1;
        private long focusAt;

        public Overlay(Context c) {
            super(c);
            grid.setColor(Color.argb(90, 255, 255, 255));
            grid.setStrokeWidth(1.5f);
            ring.setColor(Color.WHITE);
            ring.setStyle(Paint.Style.STROKE);
            ring.setStrokeWidth(3f);
        }

        public void showFocus(float x, float y) {
            fx = x; fy = y;
            focusAt = System.currentTimeMillis();
            invalidate();
            postDelayed(this::invalidate, 1600);
        }

        @Override protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            if (showGrid) {
                for (int i = 1; i < 3; i++) {
                    c.drawLine(w * i / 3f, 0, w * i / 3f, h, grid);
                    c.drawLine(0, h * i / 3f, w, h * i / 3f, grid);
                }
            }
            long dt = System.currentTimeMillis() - focusAt;
            if (fx >= 0 && dt < 1500) {
                float r = w / 9f * (dt < 200 ? 1.3f - dt / 200f * 0.3f : 1f);
                ring.setAlpha(dt > 1000 ? (int) (255 * (1500 - dt) / 500f) : 255);
                c.drawCircle(fx, fy, r, ring);
                if (dt < 200) postInvalidateOnAnimation();
            }
        }
    }

    /** Кнопка спуска: белое кольцо и белый круг, как в MIUI. */
    public static class Shutter extends View {
        private final Paint ringP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private boolean pressed;
        public boolean proStyle;

        public Shutter(Context c) {
            super(c);
            ringP.setColor(Color.WHITE);
            ringP.setStyle(Paint.Style.STROKE);
            fill.setColor(Color.WHITE);
            setClickable(true);
        }

        @Override public void setPressed(boolean p) {
            super.setPressed(p);
            pressed = p;
            invalidate();
        }

        @Override protected void onDraw(Canvas c) {
            float cx = getWidth() / 2f, cy = getHeight() / 2f, r = Math.min(cx, cy) - 4;
            ringP.setStrokeWidth(r * 0.08f);
            c.drawCircle(cx, cy, r - r * 0.04f, ringP);
            fill.setColor(proStyle ? Color.rgb(255, 196, 0) : Color.WHITE);
            c.drawCircle(cx, cy, r * (pressed ? 0.70f : 0.80f), fill);
        }
    }

    private Widgets() { }
}
