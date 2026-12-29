package dev.horizonlab.horizon;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.view.MotionEvent;
import android.view.View;

/**
 * Rotatable 3D skin preview: drag sideways to turn, up and down to tilt, tap to reset the view.
 * Redraws only while touched (or when the skin, layers or view change). A soft accent glow and
 * floor shadow behind the model give the piece some depth without a per-frame cost.
 */
final class Skin3DView extends View {
    interface OnResetListener {
        void onViewReset();
    }

    static final float DEFAULT_YAW = -24f, DEFAULT_PITCH = 8f, BACK_YAW = 180f, BACK_PITCH = 6f;

    private Bitmap skin, cape;
    private boolean slim;
    private boolean outer = true, capeVisible = true;
    private float yaw = DEFAULT_YAW, pitch = DEFAULT_PITCH;
    private float downX, downY, lastX, lastY;
    private boolean moved;
    private OnResetListener resetListener;
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int shaderW, shaderH;

    Skin3DView(Context c) {
        super(c);
    }

    void setSkin(Bitmap skin, boolean slim, Bitmap cape) {
        this.skin = skin;
        this.slim = slim;
        this.cape = cape;
        invalidate();
    }

    void setCape(Bitmap cape) {
        this.cape = cape;
        invalidate();
    }

    void setOuterVisible(boolean visible) {
        if (outer != visible) {
            outer = visible;
            invalidate();
        }
    }

    boolean isOuterVisible() {
        return outer;
    }

    void setCapeVisible(boolean visible) {
        if (capeVisible != visible) {
            capeVisible = visible;
            invalidate();
        }
    }

    boolean isCapeVisible() {
        return capeVisible;
    }

    void setView(float yaw, float pitch) {
        this.yaw = yaw;
        this.pitch = pitch;
        invalidate();
    }

    void showBack() {
        setView(BACK_YAW, BACK_PITCH);
    }

    void resetView() {
        yaw = DEFAULT_YAW;
        pitch = DEFAULT_PITCH;
        invalidate();
        if (resetListener != null) resetListener.onViewReset();
    }

    void setOnResetListener(OnResetListener listener) {
        resetListener = listener;
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = lastX = e.getX();
                downY = lastY = e.getY();
                moved = false;
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                return true;
            case MotionEvent.ACTION_MOVE:
                float x = e.getX(), y = e.getY();
                float dx = x - lastX, dy = y - lastY;
                lastX = x;
                lastY = y;
                if (Math.abs(x - downX) + Math.abs(y - downY) > 6) moved = true;
                yaw += dx * 0.55f;
                pitch = Math.max(-55f, Math.min(55f, pitch + dy * 0.35f));
                invalidate();
                return true;
            case MotionEvent.ACTION_UP:
                if (!moved) performClick();
                return true;
            case MotionEvent.ACTION_CANCEL:
                return true;
        }
        return super.onTouchEvent(e);
    }

    @Override
    public boolean performClick() {
        super.performClick();
        resetView();
        return true;
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        super.onSizeChanged(w, h, oldW, oldH);
        shaderW = 0;
    }

    private void buildShaders(int w, int h) {
        shaderW = w;
        shaderH = h;
        float cx = w * 0.5f, cy = h * 0.47f;
        float radius = Math.max(1f, Math.min(w, h) * 0.52f);
        glowPaint.setShader(new RadialGradient(cx, cy, radius,
                new int[] {0x306B4BFF, 0x166B4BFF, 0x006B4BFF},
                new float[] {0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        float sr = Math.max(1f, w * 0.25f);
        shadowPaint.setShader(new RadialGradient(0f, 0f, sr,
                new int[] {0x90000000, 0x38000000, 0x00000000},
                new float[] {0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        if (shaderW != w || shaderH != h) buildShaders(w, h);
        c.drawRect(0f, 0f, w, h, glowPaint);
        float scale = Math.min(w * 0.86f / 20f, h * 0.88f / 36f);
        float feetY = h * 0.5f + 16.5f * scale + 0.25f * scale;
        c.save();
        c.translate(w * 0.5f, feetY);
        c.scale(1f, 0.28f);
        c.drawCircle(0f, 0f, Math.max(1f, w * 0.25f), shadowPaint);
        c.restore();
        if (skin != null) SkinPainter.draw(c, skin, capeVisible ? cape : null, slim, yaw, pitch, w, h, outer);
    }
}
