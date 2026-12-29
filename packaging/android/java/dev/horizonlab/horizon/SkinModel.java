package dev.horizonlab.horizon;

/**
 * A 64x64 Minecraft skin in memory and the mixer's part operations (pure Java, so the host
 * self-test exercises it). Pixels are ARGB; a 64x32 legacy skin is widened to 64x64 the way
 * vanilla does (its left limbs mirrored from the right ones).
 */
final class SkinModel {
    static final int S = 64;

    final int[] px = new int[S * S];
    boolean slim;
    String name = "";

    SkinModel() {}

    static SkinModel fromPixels(int[] src, int w, int h, boolean slim) {
        SkinModel m = new SkinModel();
        m.slim = slim;
        if (w == 64 && h == 64) {
            System.arraycopy(src, 0, m.px, 0, S * S);
        } else if (w == 64 && h == 32) {
            for (int y = 0; y < 32; y++) System.arraycopy(src, y * 64, m.px, y * 64, 64);
            mirrorLimb(m.px, 0, 16, 16, 48);
            mirrorLimb(m.px, 40, 16, 32, 48);
        } else {
            return null;
        }
        return m;
    }

    SkinModel copy() {
        SkinModel m = new SkinModel();
        System.arraycopy(px, 0, m.px, 0, S * S);
        m.slim = slim;
        m.name = name;
        return m;
    }

    /** The mixer's parts, in the order the editor shows them. */
    static final String[] PARTS = {"head", "hat", "body", "jacket", "arm_r", "arm_l", "leg_r", "leg_l", "shoes"};

    static int[][] rects(String part) {
        if ("head".equals(part)) return new int[][] {{0, 0, 32, 16}};
        if ("hat".equals(part)) return new int[][] {{32, 0, 32, 16}};
        if ("body".equals(part)) return new int[][] {{16, 16, 24, 16}};
        if ("jacket".equals(part)) return new int[][] {{16, 32, 24, 16}};
        if ("leg_r".equals(part)) return new int[][] {{0, 16, 16, 16}, {0, 32, 16, 16}};
        if ("leg_l".equals(part)) return new int[][] {{16, 48, 16, 16}, {0, 48, 16, 16}};
        if ("shoes".equals(part)) {
            return new int[][] {
                {0, 28, 16, 4}, {8, 16, 4, 4},     // right leg base: bottom rows of the sides + sole
                {16, 60, 16, 4}, {24, 48, 4, 4},   // left leg base
                {0, 44, 16, 4}, {8, 32, 4, 4},     // right trouser layer
                {0, 60, 16, 4}, {8, 48, 4, 4},     // left trouser layer
            };
        }
        return new int[0][];
    }

    /** Copies one part from src into this skin, converting the arms when the models differ. */
    void copyPart(SkinModel src, String part) {
        if ("arm_r".equals(part)) {
            copyArmBlock(px, src.px, 40, 16, src.slim, slim);
            copyArmBlock(px, src.px, 40, 32, src.slim, slim);
            return;
        }
        if ("arm_l".equals(part)) {
            copyArmBlock(px, src.px, 32, 48, src.slim, slim);
            copyArmBlock(px, src.px, 48, 48, src.slim, slim);
            return;
        }
        for (int[] r : rects(part)) copyRect(src.px, px, r[0], r[1], r[2], r[3], r[0], r[1]);
    }

    /** A copy of this skin with the other arm width (arms converted, everything else kept). */
    SkinModel withModel(boolean targetSlim) {
        if (targetSlim == slim) return copy();
        SkinModel m = copy();
        m.slim = targetSlim;
        copyArmBlock(m.px, px, 40, 16, slim, targetSlim);
        copyArmBlock(m.px, px, 40, 32, slim, targetSlim);
        copyArmBlock(m.px, px, 32, 48, slim, targetSlim);
        copyArmBlock(m.px, px, 48, 48, slim, targetSlim);
        return m;
    }

    static void copyRect(int[] src, int[] dst, int sx, int sy, int w, int h, int dx, int dy) {
        for (int r = 0; r < h; r++) {
            System.arraycopy(src, (sy + r) * S + sx, dst, (dy + r) * S + dx, w);
        }
    }

    private static void copyResizeCols(int[] src, int[] dst, int sx, int sy, int sw, int h, int dx, int dy, int dw) {
        for (int r = 0; r < h; r++) {
            for (int c = 0; c < dw; c++) {
                int sc = Math.min(c, sw - 1);
                dst[(dy + r) * S + dx + c] = src[(sy + r) * S + sx + sc];
            }
        }
    }

    /** One 16x16 arm block (base or sleeve): classic 4-px and slim 3-px width layouts. */
    private static void copyArmBlock(int[] dst, int[] src, int bx, int by, boolean srcSlim, boolean dstSlim) {
        if (srcSlim == dstSlim) {
            copyRect(src, dst, bx, by, 16, 16, bx, by);
            return;
        }
        for (int y = 0; y < 16; y++) {
            for (int x = 0; x < 16; x++) dst[(by + y) * S + bx + x] = 0;
        }
        int sw = srcSlim ? 3 : 4, dw = dstSlim ? 3 : 4;
        copyRect(src, dst, bx, by + 4, 4, 12, bx, by + 4);                              // outer side
        copyRect(src, dst, bx + 4 + sw, by + 4, 4, 12, bx + 4 + dw, by + 4);            // inner side
        copyResizeCols(src, dst, bx + 4, by + 4, sw, 12, bx + 4, by + 4, dw);           // front
        copyResizeCols(src, dst, bx + 8 + sw, by + 4, sw, 12, bx + 8 + dw, by + 4, dw); // back
        copyResizeCols(src, dst, bx + 4, by, sw, 4, bx + 4, by, dw);                    // top
        copyResizeCols(src, dst, bx + 4 + sw, by, sw, 4, bx + 4 + dw, by, dw);          // bottom
    }

    /** Legacy 64x32: the left limb is the right one mirrored across the body's centre plane. */
    private static void mirrorLimb(int[] px, int sbx, int sby, int dbx, int dby) {
        for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) px[(dby + y) * S + dbx + x] = 0;
        faceMirror(px, sbx + 0, sby + 4, 4, 12, dbx + 8, dby + 4);
        faceMirror(px, sbx + 4, sby + 4, 4, 12, dbx + 4, dby + 4);
        faceMirror(px, sbx + 8, sby + 4, 4, 12, dbx + 0, dby + 4);
        faceMirror(px, sbx + 12, sby + 4, 4, 12, dbx + 12, dby + 4);
        faceMirror(px, sbx + 4, sby + 0, 4, 4, dbx + 4, dby + 0);
        faceMirror(px, sbx + 8, sby + 0, 4, 4, dbx + 8, dby + 0);
    }

    private static void faceMirror(int[] px, int sx, int sy, int w, int h, int dx, int dy) {
        for (int r = 0; r < h; r++) {
            for (int c = 0; c < w; c++) {
                px[(dy + r) * S + dx + c] = px[(sy + r) * S + sx + (w - 1 - c)];
            }
        }
    }
}
