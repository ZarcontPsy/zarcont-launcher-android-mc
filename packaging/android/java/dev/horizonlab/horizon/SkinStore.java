package dev.horizonlab.horizon;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Saved skins (Mi biblioteca), recently seen skins, and the skin/cape files the game reads:
 * home/horizon-skin.png + horizon-skin.txt (live, the game reloads it every second) and
 * home/horizon-cape.png (read at start through HORIZON_OFFLINE_CAPE).
 */
final class SkinStore {
    final Coll library;
    final Coll recent;
    final File filesDir;

    SkinStore(File filesDir, File cacheDir) {
        this.filesDir = filesDir;
        library = new Coll(new File(filesDir, "skins"), 80);
        recent = new Coll(new File(cacheDir, "recent-skins"), 24);
    }

    static final class Saved {
        String id, name, source;
        boolean slim;
        long added;

        String toJson() {
            return "{\"id\":" + Json.quote(id) + ",\"name\":" + Json.quote(name == null ? "" : name)
                    + ",\"source\":" + Json.quote(source == null ? "" : source) + ",\"slim\":" + slim
                    + ",\"added\":" + added + "}";
        }

        static Saved from(Object o) {
            Map<String, Object> m = Json.obj(o);
            if (m == null) return null;
            Saved s = new Saved();
            s.id = Json.str(m, "id", "");
            s.name = Json.str(m, "name", "Skin");
            s.source = Json.str(m, "source", "");
            s.slim = Json.bool(m, "slim", false);
            s.added = Json.num(m, "added", 0);
            return s.id.isEmpty() ? null : s;
        }
    }

    /** One folder of skins (index.json + <id>.png), contents addressed by SHA-256 so saving twice keeps one. */
    static final class Coll {
        final File dir;
        final int max;

        Coll(File dir, int max) {
            this.dir = dir;
            this.max = max;
        }

        synchronized List<Saved> list() {
            List<Saved> out = new ArrayList<>();
            File idx = new File(dir, "index.json");
            if (!idx.isFile()) return out;
            try {
                List<Object> arr = Json.arr(Json.parse(new String(Files.readAllBytes(idx.toPath()), StandardCharsets.UTF_8)));
                if (arr != null) {
                    for (Object o : arr) {
                        Saved s = Saved.from(o);
                        if (s != null && new File(dir, s.id + ".png").isFile()) out.add(s);
                    }
                }
            } catch (Exception e) {
                out.clear();
            }
            return out;
        }

        private void writeIndex(List<Saved> all) {
            StringBuilder b = new StringBuilder("[");
            for (int i = 0; i < all.size(); i++) {
                if (i > 0) b.append(',');
                b.append(all.get(i).toJson());
            }
            b.append(']');
            try {
                ContentStore.writeAtomic(new File(dir, "index.json"), b.toString().getBytes(StandardCharsets.UTF_8));
            } catch (Exception ignored) {
            }
        }

        synchronized Saved put(int[] px, boolean slim, String name, String source) {
            if (!dir.isDirectory()) dir.mkdirs();
            byte[] png = encodePng(px);
            String id = ContentOps.sha256Hex(png).substring(0, 16);
            try {
                ContentStore.writeAtomic(new File(dir, id + ".png"), png);
            } catch (Exception e) {
                return null;
            }
            List<Saved> all = list();
            for (int i = all.size() - 1; i >= 0; i--) if (all.get(i).id.equals(id)) all.remove(i);
            Saved s = new Saved();
            s.id = id;
            String n = name == null ? "" : name.trim();
            s.name = n.isEmpty() ? "Skin" : (n.length() > 48 ? n.substring(0, 48) : n);
            s.source = source == null ? "" : source;
            s.slim = slim;
            s.added = System.currentTimeMillis();
            all.add(0, s);
            while (all.size() > max) {
                Saved old = all.remove(all.size() - 1);
                new File(dir, old.id + ".png").delete();
            }
            writeIndex(all);
            return s;
        }

        synchronized void remove(String id) {
            List<Saved> all = list();
            for (int i = all.size() - 1; i >= 0; i--) {
                if (all.get(i).id.equals(id)) all.remove(i);
            }
            new File(dir, id + ".png").delete();
            writeIndex(all);
        }

        synchronized byte[] png(String id) {
            if (id == null || !id.matches("[0-9a-f]{16}")) return null;
            File f = new File(dir, id + ".png");
            if (!f.isFile()) return null;
            try {
                return Files.readAllBytes(f.toPath());
            } catch (Exception e) {
                return null;
            }
        }

        synchronized SkinModel load(String id, boolean slim) {
            byte[] png = png(id);
            return png == null ? null : modelFromPng(png, slim);
        }
    }

    // ------------------------------------------------------------------ PNG helpers

    static Bitmap bitmap(int[] px, int w, int h) {
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        b.setPixels(px, 0, w, 0, 0, w, h);
        return b;
    }

    static byte[] encodePng(int[] px64) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(4096);
        bitmap(px64, 64, 64).compress(Bitmap.CompressFormat.PNG, 100, out);
        return out.toByteArray();
    }

    /** Decodes a 64x64 or 64x32 PNG into a model (null when it is not a skin). */
    static SkinModel modelFromPng(byte[] png, boolean slim) {
        if (png == null) return null;
        Bitmap b = BitmapFactory.decodeByteArray(png, 0, png.length);
        if (b == null) return null;
        int w = b.getWidth(), h = b.getHeight();
        if (w != 64 || (h != 64 && h != 32)) return null;
        int[] px = new int[w * h];
        b.getPixels(px, 0, w, 0, 0, w, h);
        b.recycle();
        return SkinModel.fromPixels(px, w, h, slim);
    }

    /** Any 64x64 / 64x32 / HD PNG the player picks, normalized to a 64x64 or 64x32 PNG (null if not a skin). */
    static byte[] normalizeSkin(byte[] bytes) {
        byte[] png = ProfileActivity.normalizeSkin(bytes);
        if (png == null) return null;
        Bitmap b = BitmapFactory.decodeByteArray(png, 0, png.length);
        if (b == null) return null;
        int w = b.getWidth(), h = b.getHeight();
        int[] px = new int[w * h];
        b.getPixels(px, 0, w, 0, 0, w, h);
        SkinModel m = SkinModel.fromPixels(px, w, h, false);
        return m == null ? null : encodePng(m.px);
    }

    // ------------------------------------------------------------------ capes

    /** Any cape image to the 64x32 PNG the game expects in horizon-cape.png (64x64: its top half; other sizes: scaled). */
    static byte[] normalizeCape(byte[] bytes) {
        if (bytes == null) return null;
        Bitmap src = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
        if (src == null) return null;
        int w = src.getWidth(), h = src.getHeight();
        if (w <= 0 || h <= 0) return null;
        Bitmap out = Bitmap.createBitmap(64, 32, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        Paint p = new Paint();
        p.setFilterBitmap(false);
        if (w == 64 && (h == 32 || h == 64)) {
            c.drawBitmap(src, 0, 0, p);
        } else {
            c.drawBitmap(src, new Rect(0, 0, w, h), new Rect(0, 0, 64, 32), p);
        }
        src.recycle();
        ByteArrayOutputStream bo = new ByteArrayOutputStream(2048);
        out.compress(Bitmap.CompressFormat.PNG, 100, bo);
        out.recycle();
        return bo.toByteArray();
    }

    /** The 64x64 bitmap SkinPainter samples capes from (the 64x32 picture in its top half). */
    static Bitmap capeBitmap(byte[] png) {
        if (png == null) return null;
        Bitmap src = BitmapFactory.decodeByteArray(png, 0, png.length);
        if (src == null) return null;
        Bitmap out = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        Paint p = new Paint();
        p.setFilterBitmap(false);
        c.drawBitmap(src, 0, 0, p);
        src.recycle();
        return out;
    }

    static byte[] readBytes(File f) {
        try {
            return f != null && f.isFile() ? Files.readAllBytes(f.toPath()) : null;
        } catch (Exception e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ files the game reads

    static void applySkin(File home, int[] px64, boolean slim) {
        try {
            ContentStore.writeAtomic(new File(home, "horizon-skin.png"), encodePng(px64));
            ContentStore.writeAtomic(new File(home, "horizon-skin.txt"),
                    ("model:" + (slim ? "slim" : "classic") + "\n").getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {
        }
    }

    static void setCape(File home, byte[] capePng32, String name) {
        File cape = new File(home, "horizon-cape.png");
        File note = new File(home, "horizon-cape.txt");
        try {
            if (capePng32 == null) {
                cape.delete();
                note.delete();
            } else {
                ContentStore.writeAtomic(cape, capePng32);
                ContentStore.writeAtomic(note, ("name:" + (name == null ? "" : name) + "\n").getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception ignored) {
        }
    }

    static boolean hasCape(File home) {
        return new File(home, "horizon-cape.png").isFile();
    }

    static String activeCapeName(File home) {
        byte[] b = readBytes(new File(home, "horizon-cape.txt"));
        if (b == null) return "";
        for (String l : new String(b, StandardCharsets.UTF_8).split("\n")) {
            if (l.startsWith("name:")) return l.substring(5).trim();
        }
        return "";
    }
}
