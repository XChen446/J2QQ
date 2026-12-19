package org.bouncycastle.util;

/** 仅覆盖 Bouncy Castle Java ME BigInteger 需要的无符号整数比较。 */
public final class Integers {
    private Integers() {
    }

    public static int compareUnsigned(int x, int y) {
        int a = x + Integer.MIN_VALUE;
        int b = y + Integer.MIN_VALUE;
        return a < b ? -1 : a == b ? 0 : 1;
    }
}
