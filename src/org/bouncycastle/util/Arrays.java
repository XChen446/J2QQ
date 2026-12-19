package org.bouncycastle.util;

/** 仅覆盖 Bouncy Castle Java ME BigInteger 需要的两个数组操作。 */
public final class Arrays {
    private Arrays() {
    }

    public static void fill(int[] a, int v) {
        for (int i = 0; i < a.length; i++) {
            a[i] = v;
        }
    }

    public static int[] clone(int[] a) {
        int[] r = new int[a.length];
        System.arraycopy(a, 0, r, 0, a.length);
        return r;
    }
}
