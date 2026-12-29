package dev.horizonlab.horizon;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * Minisign signature verification (the format the Horizon registry uses for its author keys):
 * "Ed" signs the file as is, "ED" signs BLAKE2b-512 of the file; the trusted comment is bound by
 * a second signature over signature || trusted comment.
 */
final class Minisign {
    private Minisign() {}

    static boolean verify(String keyBase64, String signatureText, byte[] data) {
        if (keyBase64 == null || signatureText == null || data == null) return false;
        try {
            byte[] key = Base64.getDecoder().decode(keyBase64.trim());
            if (key.length != 42 || key[0] != 'E' || key[1] != 'd') return false;
            Parsed sig = parse(signatureText);
            if (sig == null) return false;
            if (!sameKeyId(key, sig.keyId)) return false;
            byte[] pub = new byte[32];
            System.arraycopy(key, 10, pub, 0, 32);
            byte[] message;
            if (sig.alg[0] == 'E' && sig.alg[1] == 'D') {
                message = Blake2b.hash512(data);
            } else if (sig.alg[0] == 'E' && sig.alg[1] == 'd') {
                message = data;
            } else {
                return false;
            }
            return Ed25519.verify(pub, message, sig.sig) && global(pub, sig);
        } catch (Exception e) {
            return false;
        }
    }

    static boolean verify(String keyBase64, String signatureText, File file) {
        if (keyBase64 == null || signatureText == null || file == null) return false;
        try {
            byte[] key = Base64.getDecoder().decode(keyBase64.trim());
            if (key.length != 42 || key[0] != 'E' || key[1] != 'd') return false;
            Parsed sig = parse(signatureText);
            if (sig == null || !sameKeyId(key, sig.keyId)) return false;
            byte[] pub = new byte[32];
            System.arraycopy(key, 10, pub, 0, 32);
            if (sig.alg[0] == 'E' && sig.alg[1] == 'D') {
                Blake2b b = new Blake2b(64);
                byte[] buf = new byte[1 << 16];
                try (InputStream in = new FileInputStream(file)) {
                    int n;
                    while ((n = in.read(buf)) > 0) b.update(buf, 0, n);
                }
                return Ed25519.verify(pub, b.digest(), sig.sig) && global(pub, sig);
            }
            if (sig.alg[0] == 'E' && sig.alg[1] == 'd') {
                long len = file.length();
                if (len > (32L << 20)) return false;
                byte[] data = new byte[(int) len];
                try (InputStream in = new FileInputStream(file)) {
                    int off = 0;
                    while (off < data.length) {
                        int n = in.read(data, off, data.length - off);
                        if (n < 0) return false;
                        off += n;
                    }
                }
                return Ed25519.verify(pub, data, sig.sig) && global(pub, sig);
            }
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean sameKeyId(byte[] key, byte[] keyId) {
        for (int i = 0; i < 8; i++) if (key[2 + i] != keyId[i]) return false;
        return true;
    }

    private static boolean global(byte[] pub, Parsed sig) {
        if (sig.globalSig == null || sig.trusted == null) return false;
        byte[] msg = new byte[64 + sig.trusted.length];
        System.arraycopy(sig.sig, 0, msg, 0, 64);
        System.arraycopy(sig.trusted, 0, msg, 64, sig.trusted.length);
        return Ed25519.verify(pub, msg, sig.globalSig);
    }

    private static final class Parsed {
        byte[] alg, keyId, sig, globalSig, trusted;
    }

    private static Parsed parse(String text) {
        String[] lines = text.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
        Parsed p = new Parsed();
        String sigB64 = null, globalB64 = null, trusted = null;
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (line.startsWith("untrusted comment:")) {
                if (i + 1 < lines.length) sigB64 = lines[i + 1].trim();
            } else if (line.startsWith("trusted comment:")) {
                trusted = line.substring("trusted comment:".length()).trim();
                if (i + 1 < lines.length) globalB64 = lines[i + 1].trim();
            }
        }
        if (sigB64 == null || sigB64.isEmpty()) return null;
        byte[] raw = Base64.getDecoder().decode(sigB64);
        if (raw.length != 74) return null;
        p.alg = new byte[] {raw[0], raw[1]};
        p.keyId = new byte[8];
        System.arraycopy(raw, 2, p.keyId, 0, 8);
        p.sig = new byte[64];
        System.arraycopy(raw, 10, p.sig, 0, 64);
        if (trusted != null) p.trusted = trusted.getBytes(StandardCharsets.UTF_8);
        if (globalB64 != null && !globalB64.isEmpty()) {
            byte[] g = Base64.getDecoder().decode(globalB64);
            if (g.length == 64) p.globalSig = g;
        }
        return p;
    }
}
