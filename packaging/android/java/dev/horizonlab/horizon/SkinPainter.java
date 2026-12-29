package dev.horizonlab.horizon;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LightingColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;

/**
 * Draws the quads SkinMesh builds: for each visible face, clip to the (slightly grown) quad and
 * draw the 64x64 skin bitmap through the affine matrix that maps its UV rectangle onto the quad,
 * shaded by the face's light. Nearest-neighbour sampling keeps the pixel-art crisp, and the grown
 * clip hides the hairline gaps plain clipping leaves between faces.
 */
final class SkinPainter {
    private static final LightingColorFilter[] FILTERS = new LightingColorFilter[32];
    private static final Matrix MATRIX = new Matrix();
    private static final Path PATH = new Path();
    private static final Paint PAINT = new Paint();
    private static final float[] SRC3 = new float[6];
    private static final float[] DST3 = new float[6];

    static {
        PAINT.setFilterBitmap(false);
        PAINT.setAntiAlias(false);
        PAINT.setDither(false);
    }

    private SkinPainter() {}

    static void draw(Canvas canvas, Bitmap skin, Bitmap cape, boolean slim, float yaw, float pitch, float w, float h) {
        draw(canvas, skin, cape, slim, yaw, pitch, w, h, true);
    }

    /** Draws the model; outer=false hides the hat, jacket, sleeves and trousers overlay. */
    static void draw(Canvas canvas, Bitmap skin, Bitmap cape, boolean slim, float yaw, float pitch, float w, float h,
                     boolean outer) {
        if (skin == null || skin.isRecycled()) return;
        SkinMesh.build(slim, cape != null && cape.isRecycled() == false, outer, yaw, pitch, w, h,
                sink(canvas, skin, cape));
    }

    /** One piece of the model alone, framed to fill the view (editor thumbnails). */
    static void drawPart(Canvas canvas, Bitmap skin, boolean slim, String part, float yaw, float pitch, float w, float h) {
        if (skin == null || skin.isRecycled()) return;
        SkinMesh.buildPart(slim, part, yaw, pitch, w, h, sink(canvas, skin, null));
    }

    private static SkinMesh.Sink sink(final Canvas canvas, final Bitmap skin, final Bitmap cape) {
        return (x0, y0, x1, y1, x2, y2, x3, y3, u0, v0, u1, v1, shade, depth) -> {
            boolean capeFace = cape != null && v0 == 1f;
            Bitmap tex = capeFace ? cape : skin;
            if (tex == null || tex.isRecycled()) return;
            float cx = (x0 + x1 + x2 + x3) * 0.25f, cy = (y0 + y1 + y2 + y3) * 0.25f;
            PATH.reset();
            grow(PATH, x0, y0, cx, cy, true);
            grow(PATH, x1, y1, cx, cy, false);
            grow(PATH, x2, y2, cx, cy, false);
            grow(PATH, x3, y3, cx, cy, false);
            PATH.close();
            canvas.save();
            canvas.clipPath(PATH);
            SRC3[0] = u0; SRC3[1] = v0; SRC3[2] = u1; SRC3[3] = v0; SRC3[4] = u0; SRC3[5] = v1;
            DST3[0] = x0; DST3[1] = y0; DST3[2] = x1; DST3[3] = y1; DST3[4] = x3; DST3[5] = y3;
            MATRIX.setPolyToPoly(SRC3, 0, DST3, 0, 3);
            canvas.concat(MATRIX);
            PAINT.setColorFilter(filter(shade));
            canvas.drawBitmap(tex, 0, 0, PAINT);
            canvas.restore();
        };
    }

    private static void grow(Path path, float x, float y, float cx, float cy, boolean first) {
        float dx = x - cx, dy = y - cy;
        float len = (float) Math.sqrt(dx * dx + dy * dy);
        if (len > 0.001f) {
            x += dx / len * 0.8f;
            y += dy / len * 0.8f;
        }
        if (first) path.moveTo(x, y);
        else path.lineTo(x, y);
    }

    private static LightingColorFilter filter(int shade) {
        int bucket = Math.max(0, Math.min(31, shade >> 3));
        LightingColorFilter f = FILTERS[bucket];
        if (f == null) {
            int v = Math.min(255, bucket * 8 + 4);
            f = new LightingColorFilter(0xFF000000 | (v << 16) | (v << 8) | v, 0);
            FILTERS[bucket] = f;
        }
        return f;
    }

    /** A small rendered preview (used for list rows, cached by the caller). */
    static Bitmap preview(Bitmap skin, Bitmap cape, boolean slim, int w, int h, float yaw, float pitch) {
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        draw(new Canvas(b), skin, cape, slim, yaw, pitch, w, h);
        return b;
    }

    /** A rendered preview of one piece only, for the editor's piece cards. */
    static Bitmap partPreview(Bitmap skin, boolean slim, String part, int w, int h, float yaw, float pitch) {
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        drawPart(new Canvas(b), skin, slim, part, yaw, pitch, w, h);
        return b;
    }

    /**
     * The shoes piece as a crisp 16x16 texture icon (the bottom 4 rows of the right leg and
     * trousers layers, then the left leg's): the piece has no box of its own in the mesh.
     */
    static Bitmap shoesIcon(Bitmap skin, int w, int h) {
        int[] out = new int[w * h];
        int[][] strips = {{0, 28}, {0, 44}, {16, 60}, {0, 60}};
        int[] src = new int[64 * 64];
        if (skin != null) skin.getPixels(src, 0, 64, 0, 0, 64, 64);
        for (int y = 0; y < h; y++) {
            int sy = y * 16 / h;
            int[] strip = strips[Math.min(3, sy / 4)];
            int v = strip[1] + (sy & 3);
            for (int x = 0; x < w; x++) {
                int sx = x * 16 / w;
                out[y * w + x] = src[v * 64 + strip[0] + sx];
            }
        }
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        b.setPixels(out, 0, w, 0, 0, w, h);
        return b;
    }

    /** A cape's 10x16 picture (the back face of its 64x32 texture) scaled to w x h, pixel-crisp. */
    static Bitmap capeIcon(Bitmap cape, int w, int h) {
        if (cape == null) return null;
        int cw = cape.getWidth(), ch = cape.getHeight();
        int[] src = new int[cw * ch];
        cape.getPixels(src, 0, cw, 0, 0, cw, ch);
        int[] out = new int[w * h];
        for (int y = 0; y < h; y++) {
            int sy = Math.min(ch - 1, 1 + y * 16 / h);
            for (int x = 0; x < w; x++) {
                int sx = Math.min(cw - 1, 1 + x * 10 / w);
                out[y * w + x] = src[sy * cw + sx];
            }
        }
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        b.setPixels(out, 0, w, 0, 0, w, h);
        return b;
    }
}
