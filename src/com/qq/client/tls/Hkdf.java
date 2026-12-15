package com.qq.client.tls;

/**
 * HKDF(RFC 5869)+ TLS 1.3 的 HKDF-Expand-Label(RFC 8446 §7.1)。
 */
public final class Hkdf {

    private Hkdf() {
    }

    public static byte[] extract(byte[] salt, byte[] ikm) {
        return Hmac.sha256(salt, ikm);
    }

    public static byte[] expand(byte[] prk, byte[] info, int len) {
        byte[] out = new byte[len];
        int pos = 0;
        byte[] t = new byte[0];
        for (int i = 1; pos < len; i++) {
            byte[] inp = new byte[t.length + info.length + 1];
            System.arraycopy(t, 0, inp, 0, t.length);
            System.arraycopy(info, 0, inp, t.length, info.length);
            inp[inp.length - 1] = (byte) i;
            t = Hmac.sha256(prk, inp);
            int n = Math.min(t.length, len - pos);
            System.arraycopy(t, 0, out, pos, n);
            pos += n;
        }
        return out;
    }

    /** HKDF-Expand-Label: HkdfLabel = uint16 length | opaque label<7..255> | opaque context<0..255> */
    public static byte[] expandLabel(byte[] secret, String label, byte[] context, int length) {
        byte[] labelBytes = ("tls13 " + label).getBytes();
        int ctxLen = context == null ? 0 : context.length;
        byte[] info = new byte[2 + 1 + labelBytes.length + 1 + ctxLen];
        int o = 0;
        info[o++] = (byte) (length >> 8);
        info[o++] = (byte) length;
        info[o++] = (byte) labelBytes.length;
        System.arraycopy(labelBytes, 0, info, o, labelBytes.length);
        o += labelBytes.length;
        info[o++] = (byte) ctxLen;
        if (ctxLen > 0) {
            System.arraycopy(context, 0, info, o, ctxLen);
        }
        return expand(secret, info, length);
    }

    /** TLS 1.3 Finished 的 finished_key */
    public static byte[] finishedKey(byte[] baseKey) {
        return expandLabel(baseKey, "finished", new byte[0], 32);
    }
}
