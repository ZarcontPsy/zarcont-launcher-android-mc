package dev.horizonlab.horizon;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Icons and skin previews for the content hub, built for low-end phones: one background thread
 * for decoding, an in-memory LRU (a fraction of the heap), a 24 MB disk cache, small requests
 * (registry/modrinth icons; skin rows use our own 3D renders) and downsampled decodes. Only the
 * image hosts the hub uses are fetched, over HTTPS.
 */
final class ImageCache {
    private static final long DISK_MAX = 24L * 1024 * 1024;
    private static ImageCache instance;

    private final LruCache<String, Bitmap> mem;
    private final File dir;
    private final ExecutorService pool;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Set<String> inFlight = Collections.synchronizedSet(new HashSet<String>());
    private final Set<String> failed = Collections.synchronizedSet(new HashSet<String>());
    private final java.util.Map<String, java.util.List<java.lang.ref.WeakReference<ImageView>>> waiting = new java.util.HashMap<>();
    private boolean trimmed;

    static synchronized ImageCache get(Context c) {
        if (instance == null) instance = new ImageCache(c.getApplicationContext());
        return instance;
    }

    private ImageCache(Context c) {
        long max = Runtime.getRuntime().maxMemory();
        int kb = (int) Math.min(6L * 1024, Math.max(2L * 1024, max / 1024 / 16));
        mem = new LruCache<String, Bitmap>(kb) {
            @Override
            protected int sizeOf(String key, Bitmap value) {
                return Math.max(1, value.getByteCount() / 1024);
            }
        };
        dir = new File(c.getCacheDir(), "content-images");
        pool = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "horizon-images");
            t.setDaemon(true);
            return t;
        });
    }

    static boolean allowedHost(String url) {
        return HorizonRegistry.allowedIconUrl(url) || Modrinth.allowedIconUrl(url);
    }

    /** Loads url into view (targetPx square-ish), reusing the view only while its tag still matches. */
    void load(final String url, final ImageView view, final int targetPx) {
        if (url == null || url.isEmpty() || !allowedHost(url)) {
            view.setTag(null);
            view.setImageDrawable(null);
            return;
        }
        view.setTag(url);
        Bitmap cached = mem.get(url);
        if (cached != null) {
            view.setImageBitmap(cached);
            return;
        }
        view.setImageDrawable(null);
        if (failed.contains(url)) return;
        if (!inFlight.add(url)) {
            // Another row asked for the same image first: be told when it arrives.
            synchronized (waiting) {
                java.util.List<java.lang.ref.WeakReference<ImageView>> list = waiting.get(url);
                if (list == null) {
                    list = new java.util.ArrayList<>();
                    waiting.put(url, list);
                }
                list.add(new java.lang.ref.WeakReference<>(view));
            }
            return;
        }
        pool.execute(() -> {
            Bitmap loaded = null;
            try {
                loaded = loadSync(url, targetPx);
            } catch (Throwable ignored) {
            }
            inFlight.remove(url);
            final Bitmap result = loaded;
            java.util.List<java.lang.ref.WeakReference<ImageView>> also;
            synchronized (waiting) {
                also = waiting.remove(url);
            }
            if (result == null) {
                failed.add(url);
                return;
            }
            mem.put(url, result);
            main.post(() -> {
                if (url.equals(view.getTag())) view.setImageBitmap(result);
                if (also != null) {
                    for (java.lang.ref.WeakReference<ImageView> ref : also) {
                        ImageView v = ref.get();
                        if (v != null && url.equals(v.getTag())) v.setImageBitmap(result);
                    }
                }
            });
        });
    }

    private Bitmap loadSync(String url, int targetPx) throws IOException {
        if (!dir.isDirectory()) dir.mkdirs();
        trimOnce();
        String key = ContentOps.sha256Hex(url.getBytes(StandardCharsets.UTF_8));
        File file = new File(dir, key + ".img");
        if (!file.isFile() || file.length() == 0) {
            byte[] data = Net.getBytes(url, 3 << 20);
            File tmp = new File(dir, key + ".part");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(data);
                out.flush();
            }
            if (!tmp.renameTo(file)) {
                tmp.delete();
                throw new IOException("cache rename");
            }
        }
        file.setLastModified(System.currentTimeMillis());
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getPath(), bounds);
        int w = bounds.outWidth, h = bounds.outHeight;
        if (w <= 0 || h <= 0) {
            file.delete();
            throw new IOException("bad image");
        }
        int sample = 1;
        while (w / (sample * 2) >= targetPx && h / (sample * 2) >= targetPx) sample *= 2;
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inSampleSize = sample;
        o.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Bitmap b = BitmapFactory.decodeFile(file.getPath(), o);
        if (b == null) {
            file.delete();
            throw new IOException("decode failed");
        }
        if (b.getWidth() > targetPx * 2 || b.getHeight() > targetPx * 2) {
            float scale = Math.min(targetPx * 2f / b.getWidth(), targetPx * 2f / b.getHeight());
            b = Bitmap.createScaledBitmap(b, Math.max(1, Math.round(b.getWidth() * scale)),
                    Math.max(1, Math.round(b.getHeight() * scale)), true);
        }
        return b;
    }

    private void trimOnce() {
        synchronized (this) {
            if (trimmed) return;
            trimmed = true;
        }
        File[] files = dir.listFiles();
        if (files == null) return;
        long total = 0;
        for (File f : files) total += f.length();
        if (total <= DISK_MAX) return;
        java.util.Arrays.sort(files, (x, y) -> Long.compare(x.lastModified(), y.lastModified()));
        for (File f : files) {
            if (total <= DISK_MAX * 3 / 4) break;
            total -= f.length();
            f.delete();
        }
    }
}
