package dev.horizonlab.horizon;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.view.MotionEvent;
import android.view.View;

/**
 * 64x64 skin texture pixel painter for the studio's "Paint" tab: draws the texture crisp over a
 * checker for transparent pixels, turns touches into pixel strokes (brush 1, 2 or 4, eraser) and
 * asks the studio to snapshot an undo step before a stroke changes anything.
 */
final class SkinPaintView extends View {
    interface Listener {
        void onStrokeStart();

        void onPaint(int index, int color);

        void onStrokeEnd(boolean changed);
    }

    private static final int S = 64, BLOCKS = 16;

    private int[] px;
    private final Bitmap bmp = Bitmap.createBitmap(S, S, Bitmap.Config.ARGB_8888);
    private final Paint bmpPaint = new Paint();
    private final Paint checkerPaint = new Paint();
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Rect src = new Rect(0, 0, S, S), dst = new Rect();
    private Listener listener;
    private int color = 0xFF6B4BFF;
    private boolean eraser;
    private int brush = 1;
    private float originX, originY, cell;
    private int lastX = -1, lastY = -1;
    private boolean strokeChanged, active;

    SkinPaintView(Context c) {
        super(c);
        bmpPaint.setFilterBitmap(false);
        bmpPaint.setAntiAlias(false);
        bmpPaint.setDither(false);
        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setStrokeWidth(Math.max(1f, getResources().getDisplayMetrics().density));
        borderPaint.setColor(0x40FFFFFF);
    }

    void setListener(Listener l) {
        listener = l;
    }

    void setColor(int argb) {
        color = argb;
    }

    void setEraser(boolean on) {
        eraser = on;
    }

    boolean isEraser() {
        return eraser;
    }

    void setBrush(int pixels) {
        brush = Math.max(1, Math.min(8, pixels));
    }

    int brush() {
        return brush;
    }

    /** Points the painter at the composed pixel buffer (it edits that array in place). */
    void setPixels(int[] pixels) {
        px = pixels;
        if (px != null) bmp.setPixels(px, 0, S, 0, 0, S, S);
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        super.onSizeChanged(w, h, oldW, oldH);
        int side = Math.min(w, h);
        cell = side / (float) S;
        originX = (w - side) * 0.5f;
        originY = (h - side) * 0.5f;
        dst.set(Math.round(originX), Math.round(originY), Math.round(originX + side), Math.round(originY + side));
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (px == null) return false;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (!insideSquare(e.getX(), e.getY())) return false;
                active = true;
                strokeChanged = false;
                lastX = lastY = -1;
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                paintAt(e.getX(), e.getY());
                return true;
            case MotionEvent.ACTION_MOVE:
                if (!active) return false;
                paintAt(e.getX(), e.getY());
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (active) {
                    active = false;
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                    if (listener != null) listener.onStrokeEnd(strokeChanged);
                }
                lastX = lastY = -1;
                return true;
        }
        return super.onTouchEvent(e);
    }

    private boolean insideSquare(float x, float y) {
        int side = Math.min(getWidth(), getHeight());
        return side > 0 && x >= originX && x <= originX + side && y >= originY && y <= originY + side;
    }

    private void paintAt(float x, float y) {
        if (cell <= 0f) return;
        int cx = (int) Math.floor((x - originX) / cell);
        int cy = (int) Math.floor((y - originY) / cell);
        if (cx < 0 || cy < 0 || cx >= S || cy >= S) {
            lastX = lastY = -1;
            return;
        }
        if (lastX >= 0 && lastY >= 0) line(lastX, lastY, cx, cy);
        else dab(cx, cy);
        lastX = cx;
        lastY = cy;
        invalidate();
    }

    /** Bresenham between touch samples so a fast drag leaves no gaps. */
    private void line(int x0, int y0, int x1, int y1) {
        int dx = Math.abs(x1 - x0), sx = x0 < x1 ? 1 : -1;
        int dy = -Math.abs(y1 - y0), sy = y0 < y1 ? 1 : -1;
        int err = dx + dy;
        for (;;) {
            dab(x0, y0);
            if (x0 == x1 && y0 == y1) break;
            int e2 = 2 * err;
            if (e2 >= dy) {
                err += dy;
                x0 += sx;
            }
            if (e2 <= dx) {
                err += dx;
                y0 += sy;
            }
        }
    }

    private void dab(int cx, int cy) {
        int value = eraser ? 0x00000000 : color;
        int b = brush;
        int x0 = cx - (b - 1) / 2, y0 = cy - (b - 1) / 2;
        for (int oy = 0; oy < b; oy++) {
            int py = y0 + oy;
            if (py < 0 || py >= S) continue;
            for (int ox = 0; ox < b; ox++) {
                int pxx = x0 + ox;
                if (pxx < 0 || pxx >= S) continue;
                int index = py * S + pxx;
                if (px[index] == value) continue;
                if (!strokeChanged) {
                    strokeChanged = true;
                    if (listener != null) listener.onStrokeStart();
                }
                px[index] = value;
                bmp.setPixel(pxx, py, value);
                if (listener != null) listener.onPaint(index, value);
            }
        }
    }

    @Override
    protected void onDraw(Canvas c) {
        int side = Math.min(getWidth(), getHeight());
        if (side <= 0) return;
        float x0 = originX, y0 = originY;
        c.save();
        c.clipRect(x0, y0, x0 + side, y0 + side);
        float cs = side / (float) BLOCKS;
        for (int by = 0; by < BLOCKS; by++) {
            for (int bx = 0; bx < BLOCKS; bx++) {
                checkerPaint.setColor(((bx + by) & 1) == 0 ? 0xFF211D38 : 0xFF2A2545);
                c.drawRect(x0 + bx * cs, y0 + by * cs, x0 + (bx + 1) * cs, y0 + (by + 1) * cs, checkerPaint);
            }
        }
        if (px != null) c.drawBitmap(bmp, src, dst, bmpPaint);
        c.restore();
        c.drawRect(x0 + 0.5f, y0 + 0.5f, x0 + side - 0.5f, y0 + side - 0.5f, borderPaint);
    }
}
