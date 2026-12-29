package dev.horizonlab.horizon;

import java.math.BigInteger;
import java.security.MessageDigest;
import java.util.Arrays;

/**
 * Ed25519 signature verification (RFC 8032, cofactorless check), pure Java so it works on every
 * Android API level (Android only added Ed25519 to its JCA in API 33). Used to verify Horizon's
 * signed registry list and minisign author signatures.
 */
final class Ed25519 {
    private static final BigInteger P = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19));
    private static final BigInteger L = BigInteger.ONE.shiftLeft(252)
            .add(new BigInteger("27742317777372353535851937790883648493"));
    private static final BigInteger TWO = BigInteger.valueOf(2);
    private static final BigInteger D = BigInteger.valueOf(-121665)
            .multiply(BigInteger.valueOf(121666).modInverse(P)).mod(P);
    private static final BigInteger I = TWO.modPow(P.subtract(BigInteger.ONE).shiftRight(2), P);
    private static final BigInteger BX = new BigInteger(
            "15112221349535400772501151409588531511454012693041857206046113283949847762202");
    private static final BigInteger BY = new BigInteger(
            "46316835694926478169428394003475163141307993866256225615783033603165251855960");
    private static final Point BASE = new Point(BX, BY, BigInteger.ONE, BX.multiply(BY).mod(P));
    private static final Point ZERO = new Point(BigInteger.ZERO, BigInteger.ONE, BigInteger.ONE, BigInteger.ZERO);

    private Ed25519() {}

    static boolean verify(byte[] pub, byte[] message, byte[] sig) {
        if (pub == null || pub.length != 32 || sig == null || sig.length != 64 || message == null) return false;
        try {
            Point a = decompress(Arrays.copyOfRange(pub, 0, 32));
            if (a == null) return false;
            byte[] rBytes = Arrays.copyOfRange(sig, 0, 32);
            Point r = decompress(rBytes);
            if (r == null) return false;
            BigInteger s = le(Arrays.copyOfRange(sig, 32, 64));
            if (s.compareTo(L) >= 0) return false;
            MessageDigest md = MessageDigest.getInstance("SHA-512");
            md.update(rBytes);
            md.update(pub);
            md.update(message);
            BigInteger k = le(md.digest()).mod(L);
            return eq(mul(BASE, s), add(r, mul(a, k)));
        } catch (Exception e) {
            return false;
        }
    }

    private static BigInteger le(byte[] b) {
        byte[] be = new byte[b.length];
        for (int i = 0; i < b.length; i++) be[b.length - 1 - i] = b[i];
        return new BigInteger(1, be);
    }

    private static Point decompress(byte[] bytes) {
        byte[] yBytes = bytes.clone();
        boolean sign = (yBytes[31] & 0x80) != 0;
        yBytes[31] &= 0x7f;
        BigInteger y = le(yBytes);
        if (y.compareTo(P) >= 0) return null;
        BigInteger y2 = y.multiply(y).mod(P);
        BigInteger u = y2.subtract(BigInteger.ONE).mod(P);
        BigInteger v = D.multiply(y2).add(BigInteger.ONE).mod(P);
        BigInteger x2 = u.multiply(v.modInverse(P)).mod(P);
        BigInteger x = x2.modPow(P.add(BigInteger.valueOf(3)).shiftRight(3), P);
        if (!x.multiply(x).mod(P).equals(x2)) x = x.multiply(I).mod(P);
        if (!x.multiply(x).mod(P).equals(x2)) return null;
        if (x.signum() == 0 && sign) return null;
        if (x.testBit(0) != sign) x = P.subtract(x).mod(P);
        return new Point(x, y, BigInteger.ONE, x.multiply(y).mod(P));
    }

    private static final class Point {
        final BigInteger x, y, z, t;
        Point(BigInteger x, BigInteger y, BigInteger z, BigInteger t) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.t = t;
        }
    }

    private static Point add(Point p, Point q) {
        BigInteger a = p.y.subtract(p.x).multiply(q.y.subtract(q.x)).mod(P);
        BigInteger b = p.y.add(p.x).multiply(q.y.add(q.x)).mod(P);
        BigInteger c = p.t.multiply(TWO).multiply(D).multiply(q.t).mod(P);
        BigInteger d = p.z.multiply(TWO).multiply(q.z).mod(P);
        BigInteger e = b.subtract(a);
        BigInteger f = d.subtract(c);
        BigInteger g = d.add(c);
        BigInteger h = b.add(a);
        return new Point(e.multiply(f).mod(P), g.multiply(h).mod(P), f.multiply(g).mod(P), e.multiply(h).mod(P));
    }

    private static Point mul(Point p, BigInteger e) {
        Point r = ZERO;
        for (int i = e.bitLength() - 1; i >= 0; i--) {
            r = add(r, r);
            if (e.testBit(i)) r = add(r, p);
        }
        return r;
    }

    private static boolean eq(Point p, Point q) {
        BigInteger pz = p.x.multiply(q.z).mod(P);
        BigInteger qz = q.x.multiply(p.z).mod(P);
        if (!pz.equals(qz)) return false;
        BigInteger py = p.y.multiply(q.z).mod(P);
        BigInteger qy = q.y.multiply(p.z).mod(P);
        return py.equals(qy);
    }
}
