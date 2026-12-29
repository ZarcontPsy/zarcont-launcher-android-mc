package dev.horizonlab.horizon;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.zip.GZIPInputStream;

/** HTTPS client for the content hub: java.net only (no OkHttp), gzip, size caps and timeouts. */
final class Net {
    static final String UA = "horizon-android-launcher/0.4.9.13 (Android)";
    private static final int CONNECT_TIMEOUT = 12000;
    private static final int READ_TIMEOUT = 30000;

    private Net() {}

    static final class HttpError extends IOException {
        final int status;

        HttpError(int status, String url) {
            super("HTTP " + status + " (" + url + ")");
            this.status = status;
        }
    }

    interface Progress {
        void onProgress(long done, long total);

        boolean cancelled();
    }

    static HttpURLConnection open(String url) throws IOException {
        if (url == null || !url.startsWith("https://")) throw new IOException("not an https address");
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setInstanceFollowRedirects(true);
        c.setConnectTimeout(CONNECT_TIMEOUT);
        c.setReadTimeout(READ_TIMEOUT);
        c.setRequestProperty("User-Agent", UA);
        c.setRequestProperty("Accept-Encoding", "gzip");
        c.setRequestProperty("Accept", "*/*");
        return c;
    }

    static byte[] getBytes(String url, int maxBytes) throws IOException {
        HttpURLConnection c = open(url);
        try {
            int status = c.getResponseCode();
            if (status != 200) throw new HttpError(status, url);
            InputStream in = c.getInputStream();
            if ("gzip".equalsIgnoreCase(c.getContentEncoding())) in = new GZIPInputStream(in);
            try {
                ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(maxBytes, 65536));
                byte[] buf = new byte[1 << 15];
                int n, total = 0;
                while ((n = in.read(buf)) > 0) {
                    total += n;
                    if (total > maxBytes) throw new IOException("response too large");
                    out.write(buf, 0, n);
                }
                return out.toByteArray();
            } finally {
                in.close();
            }
        } finally {
            c.disconnect();
        }
    }

    static String getText(String url, int maxBytes) throws IOException {
        return new String(getBytes(url, maxBytes), StandardCharsets.UTF_8);
    }

    /** Streams url into part; returns the bytes written. Never keeps the whole file in memory. */
    static long download(String url, File part, long maxBytes, Progress p) throws IOException {
        HttpURLConnection c = open(url);
        try {
            int status = c.getResponseCode();
            if (status != 200) throw new HttpError(status, url);
            long total = c.getContentLengthLong();
            if (total > maxBytes) throw new IOException("file too large");
            InputStream in = c.getInputStream();
            if ("gzip".equalsIgnoreCase(c.getContentEncoding())) in = new GZIPInputStream(in);
            try (OutputStream out = new FileOutputStream(part)) {
                byte[] buf = new byte[1 << 16];
                long done = 0, last = 0;
                int n;
                while ((n = in.read(buf)) > 0) {
                    done += n;
                    if (done > maxBytes) throw new IOException("file too large");
                    out.write(buf, 0, n);
                    if (p != null) {
                        if (p.cancelled()) throw new IOException("cancelled");
                        long now = System.currentTimeMillis();
                        if (now - last > 150) {
                            last = now;
                            p.onProgress(done, total);
                        }
                    }
                }
                out.flush();
                if (p != null) p.onProgress(done, total > 0 ? total : done);
                return done;
            } finally {
                in.close();
            }
        } finally {
            c.disconnect();
        }
    }
}
