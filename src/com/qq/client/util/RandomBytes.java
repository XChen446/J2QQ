package com.qq.client.util;

import java.util.Random;

/** CLDC 1.1 has nextInt(), but no Random.nextBytes(byte[]). */
public final class RandomBytes {
    private RandomBytes() {
    }

    /** Match the byte order and number of draws of the desktop implementation. */
    public static void fill(Random random, byte[] bytes) {
        int i = 0;
        while (i < bytes.length) {
            int bits = random.nextInt();
            for (int n = 0; n < 4 && i < bytes.length; n++) {
                bytes[i++] = (byte) bits;
                bits >>>= 8;
            }
        }
    }
}
