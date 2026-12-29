package dev.horizonlab.horizon;

import java.util.ArrayList;
import java.util.List;

/**
 * The player model for the software 3D viewer: every visible face as a screen-space quad with its
 * 64x64 skin texture rectangle, a shade and a depth. Pure Java (the host self-test draws it into
 * an image to check the projection, UV layout and shading); Skin3DView draws the same quads with
 * Canvas on the phone. Orthographic projection, so a face is always a parallelogram and an affine
 * texture mapping is exact.
 */
final class SkinMesh {
    interface Sink {
        void face(float x0, float y0, float x1, float y1, float x2, float y2, float x3, float y3,
                  float u0, float v0, float u1, float v1, int shade, float depth);
    }

    private static final float[] LIGHT = normalize(-0.35f, 0.78f, 0.52f);

    private SkinMesh() {}

    private static float[] normalize(float x, float y, float z) {
        float l = (float) Math.sqrt(x * x + y * y + z * z);
        return new float[] {x / l, y / l, z / l};
    }

    private static final class Quad {
        float[] x = new float[4], y = new float[4]; // TL, TR, BR, BL in view pixels
        float u0, v0, u1, v1;
        int shade;
        float depth;
    }

    static void build(boolean slim, boolean cape, float yawDeg, float pitchDeg, float viewW, float viewH, Sink sink) {
        build(slim, cape, true, yawDeg, pitchDeg, viewW, viewH, sink);
    }

    /** The whole model; outer=false leaves out the hat, jacket, sleeves and trousers overlay. */
    static void build(boolean slim, boolean cape, boolean outer, float yawDeg, float pitchDeg, float viewW, float viewH, Sink sink) {
        float yaw = (float) Math.toRadians(yawDeg), pitch = (float) Math.toRadians(pitchDeg);
        float cosY = (float) Math.cos(yaw), sinY = (float) Math.sin(yaw);
        float cosP = (float) Math.cos(pitch), sinP = (float) Math.sin(pitch);
        float scale = Math.min(viewW * 0.86f / 20f, viewH * 0.88f / 36f);
        float cx = viewW * 0.5f, cy = viewH * 0.5f + 0.25f * scale;
        List<Quad> quads = new ArrayList<>(40);

        int armW = slim ? 3 : 4;
        float armX = 4f + armW / 2f;
        // Base layers
        box(quads, 0, 28, 0, 8, 8, 8, 0f, 0, 0, cosY, sinY, cosP, sinP, cx, cy, scale);
        box(quads, 0, 18, 0, 8, 12, 4, 0f, 16, 16, cosY, sinY, cosP, sinP, cx, cy, scale);
        box(quads, -armX, 18, 0, armW, 12, 4, 0f, 40, 16, cosY, sinY, cosP, sinP, cx, cy, scale);
        box(quads, armX, 18, 0, armW, 12, 4, 0f, 32, 48, cosY, sinY, cosP, sinP, cx, cy, scale);
        box(quads, -2, 6, 0, 4, 12, 4, 0f, 0, 16, cosY, sinY, cosP, sinP, cx, cy, scale);
        box(quads, 2, 6, 0, 4, 12, 4, 0f, 16, 48, cosY, sinY, cosP, sinP, cx, cy, scale);
        // Outer layers (hat, jacket, sleeves, trousers)
        if (outer) {
            box(quads, 0, 28, 0, 8, 8, 8, 0.5f, 32, 0, cosY, sinY, cosP, sinP, cx, cy, scale);
            box(quads, 0, 18, 0, 8, 12, 4, 0.25f, 16, 32, cosY, sinY, cosP, sinP, cx, cy, scale);
            box(quads, -armX, 18, 0, armW, 12, 4, 0.25f, 40, 32, cosY, sinY, cosP, sinP, cx, cy, scale);
            box(quads, armX, 18, 0, armW, 12, 4, 0.25f, 48, 48, cosY, sinY, cosP, sinP, cx, cy, scale);
            box(quads, -2, 6, 0, 4, 12, 4, 0.25f, 0, 32, cosY, sinY, cosP, sinP, cx, cy, scale);
            box(quads, 2, 6, 0, 4, 12, 4, 0.25f, 0, 48, cosY, sinY, cosP, sinP, cx, cy, scale);
        }
        if (cape) capeQuad(quads, cosY, sinY, cosP, sinP, cx, cy, scale);

        quads.sort((a, b) -> Float.compare(a.depth, b.depth));
        for (Quad q : quads) {
            sink.face(q.x[0], q.y[0], q.x[1], q.y[1], q.x[2], q.y[2], q.x[3], q.y[3],
                    q.u0, q.v0, q.u1, q.v1, q.shade, q.depth);
        }
    }

    /**
     * One piece of the model alone (base + outer part of the same group, no cape), framed to fill
     * the view: the editor's piece thumbnails. The shoes piece is a texture crop, not a box.
     */
    static void buildPart(boolean slim, String part, float yawDeg, float pitchDeg, float viewW, float viewH, Sink sink) {
        float yaw = (float) Math.toRadians(yawDeg), pitch = (float) Math.toRadians(pitchDeg);
        float cosY = (float) Math.cos(yaw), sinY = (float) Math.sin(yaw);
        float cosP = (float) Math.cos(pitch), sinP = (float) Math.sin(pitch);
        List<Quad> quads = new ArrayList<>(12);
        int armW = slim ? 3 : 4;
        float armX = 4f + armW / 2f;
        float z = 0f, one = 1f;
        if ("head".equals(part)) {
            box(quads, 0, 28, 0, 8, 8, 8, 0f, 0, 0, cosY, sinY, cosP, sinP, z, z, one);
        } else if ("hat".equals(part)) {
            box(quads, 0, 28, 0, 8, 8, 8, 0.5f, 32, 0, cosY, sinY, cosP, sinP, z, z, one);
        } else if ("body".equals(part)) {
            box(quads, 0, 18, 0, 8, 12, 4, 0f, 16, 16, cosY, sinY, cosP, sinP, z, z, one);
        } else if ("jacket".equals(part)) {
            box(quads, 0, 18, 0, 8, 12, 4, 0.25f, 16, 32, cosY, sinY, cosP, sinP, z, z, one);
        } else if ("arm_r".equals(part)) {
            box(quads, -armX, 18, 0, armW, 12, 4, 0f, 40, 16, cosY, sinY, cosP, sinP, z, z, one);
            box(quads, -armX, 18, 0, armW, 12, 4, 0.25f, 40, 32, cosY, sinY, cosP, sinP, z, z, one);
        } else if ("arm_l".equals(part)) {
            box(quads, armX, 18, 0, armW, 12, 4, 0f, 32, 48, cosY, sinY, cosP, sinP, z, z, one);
            box(quads, armX, 18, 0, armW, 12, 4, 0.25f, 48, 48, cosY, sinY, cosP, sinP, z, z, one);
        } else if ("leg_r".equals(part)) {
            box(quads, -2, 6, 0, 4, 12, 4, 0f, 0, 16, cosY, sinY, cosP, sinP, z, z, one);
            box(quads, -2, 6, 0, 4, 12, 4, 0.25f, 0, 32, cosY, sinY, cosP, sinP, z, z, one);
        } else if ("leg_l".equals(part)) {
            box(quads, 2, 6, 0, 4, 12, 4, 0f, 16, 48, cosY, sinY, cosP, sinP, z, z, one);
            box(quads, 2, 6, 0, 4, 12, 4, 0.25f, 0, 48, cosY, sinY, cosP, sinP, z, z, one);
        } else {
            return;
        }
        if (quads.isEmpty()) return;
        float minX = Float.MAX_VALUE, maxX = -Float.MAX_VALUE;
        float minY = Float.MAX_VALUE, maxY = -Float.MAX_VALUE;
        for (Quad q : quads) {
            for (int i = 0; i < 4; i++) {
                minX = Math.min(minX, q.x[i]);
                maxX = Math.max(maxX, q.x[i]);
                minY = Math.min(minY, q.y[i]);
                maxY = Math.max(maxY, q.y[i]);
            }
        }
        float bw = Math.max(0.001f, maxX - minX), bh = Math.max(0.001f, maxY - minY);
        float scale = Math.min(viewW * 0.82f / bw, viewH * 0.82f / bh);
        float tx = viewW * 0.5f - (minX + maxX) * 0.5f * scale;
        float ty = viewH * 0.5f - (minY + maxY) * 0.5f * scale;
        quads.sort((a, b) -> Float.compare(a.depth, b.depth));
        for (Quad q : quads) {
            float[] xs = new float[4], ys = new float[4];
            for (int i = 0; i < 4; i++) {
                xs[i] = q.x[i] * scale + tx;
                ys[i] = q.y[i] * scale + ty;
            }
            sink.face(xs[0], ys[0], xs[1], ys[1], xs[2], ys[2], xs[3], ys[3],
                    q.u0, q.v0, q.u1, q.v1, q.shade, q.depth);
        }
    }

    private static void box(List<Quad> out, float cx, float cy, float cz, float w, float h, float d, float inflate,
                            int u, int v, float cosY, float sinY, float cosP, float sinP, float vx, float vy, float scale) {
        float hw = w / 2f + inflate, hh = h / 2f + inflate, hd = d / 2f + inflate;
        float x0 = cx - hw, x1 = cx + hw, y0 = cy - hh, y1 = cy + hh, z0 = cz - hd, z1 = cz + hd;
        // UV rectangles per face (standard skin layout)
        float uTop = u + d, vTop = v;
        float uBot = u + d + w, vBot = v;
        float uRight = u, vSide = v + d;
        float uFront = u + d;
        float uLeft = u + d + w;
        float uBack = u + d + w + d;
        // Front (+z)
        add(out, 0, 0, 1,
                x0, y1, z1, x1, y1, z1, x1, y0, z1, x0, y0, z1,
                uFront, vSide, uFront + w, vSide + h, cosY, sinY, cosP, sinP, vx, vy, scale);
        // Back (-z)
        add(out, 0, 0, -1,
                x1, y1, z0, x0, y1, z0, x0, y0, z0, x1, y0, z0,
                uBack, vSide, uBack + w, vSide + h, cosY, sinY, cosP, sinP, vx, vy, scale);
        // Right (-x)
        add(out, -1, 0, 0,
                x0, y1, z1, x0, y1, z0, x0, y0, z0, x0, y0, z1,
                uRight, vSide, uRight + d, vSide + h, cosY, sinY, cosP, sinP, vx, vy, scale);
        // Left (+x)
        add(out, 1, 0, 0,
                x1, y1, z0, x1, y1, z1, x1, y0, z1, x1, y0, z0,
                uLeft, vSide, uLeft + d, vSide + h, cosY, sinY, cosP, sinP, vx, vy, scale);
        // Top (+y): texture row 0 is the back edge
        add(out, 0, 1, 0,
                x0, y1, z0, x1, y1, z0, x1, y1, z1, x0, y1, z1,
                uTop, vTop, uTop + w, vTop + d, cosY, sinY, cosP, sinP, vx, vy, scale);
        // Bottom (-y), rotated 180 degrees from the top
        add(out, 0, -1, 0,
                x0, y0, z1, x1, y0, z1, x1, y0, z0, x0, y0, z0,
                uBot, vBot, uBot + w, vBot + d, cosY, sinY, cosP, sinP, vx, vy, scale);
    }

    private static void capeQuad(List<Quad> out, float cosY, float sinY, float cosP, float sinP, float vx, float vy, float scale) {
        float z = -2.55f, y1 = 24f, y0 = 8f, x0 = -5f, x1 = 5f;
        // The outward back of the cape faces -z; the inside faces +z.
        add(out, 0, 0, -1,
                x1, y1, z, x0, y1, z, x0, y0, z, x1, y0, z,
                1, 1, 11, 17, cosY, sinY, cosP, sinP, vx, vy, scale);
        add(out, 0, 0, 1,
                x0, y1, z, x1, y1, z, x1, y0, z, x0, y0, z,
                12, 1, 22, 17, cosY, sinY, cosP, sinP, vx, vy, scale);
    }

    private static void add(List<Quad> out, float nx, float ny, float nz,
                            float ax, float ay, float az, float bx, float by, float bz,
                            float cx2, float cy2, float cz2, float dx, float dy, float dz,
                            float u0, float v0, float u1, float v1,
                            float cosY, float sinY, float cosP, float sinP, float vx, float vy, float scale) {
        // Rotate the normal (yaw around Y, then pitch around X); visible when it faces the camera (+z)
        float nx1 = nx * cosY + nz * sinY;
        float nz1 = -nx * sinY + nz * cosY;
        float ny2 = ny * cosP - nz1 * sinP;
        float nz2 = ny * sinP + nz1 * cosP;
        if (nz2 <= 0.0001f) return;
        float light = Math.max(0f, nx * LIGHT[0] + ny * LIGHT[1] + nz * LIGHT[2]);
        int shade = Math.round((0.58f + 0.42f * light) * 255f);
        if (shade > 255) shade = 255;
        Quad q = new Quad();
        float[][] p = {{ax, ay, az}, {bx, by, bz}, {cx2, cy2, cz2}, {dx, dy, dz}};
        float depth = 0;
        for (int i = 0; i < 4; i++) {
            float x = p[i][0], y = p[i][1] - 16f, z = p[i][2];
            float x1 = x * cosY + z * sinY;
            float z1 = -x * sinY + z * cosY;
            float y2 = y * cosP - z1 * sinP;
            float z2 = y * sinP + z1 * cosP;
            q.x[i] = vx + x1 * scale;
            q.y[i] = vy - y2 * scale;
            depth += z2;
        }
        q.depth = depth / 4f;
        q.u0 = u0;
        q.v0 = v0;
        q.u1 = u1;
        q.v1 = v1;
        q.shade = shade;
        out.add(q);
    }
}
