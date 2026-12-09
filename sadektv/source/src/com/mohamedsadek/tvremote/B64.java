package com.mohamedsadek.tvremote;

/** Minimal Base64 encoder so the app works on Android 5 (no java.util.Base64). */
public final class B64 {
    private static final char[] T =
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".toCharArray();

    private B64() {}

    public static String encode(byte[] d) {
        StringBuilder sb = new StringBuilder((d.length + 2) / 3 * 4);
        int i = 0;
        while (i + 2 < d.length) {
            int n = ((d[i] & 0xff) << 16) | ((d[i + 1] & 0xff) << 8) | (d[i + 2] & 0xff);
            sb.append(T[(n >> 18) & 63]).append(T[(n >> 12) & 63])
              .append(T[(n >> 6) & 63]).append(T[n & 63]);
            i += 3;
        }
        int rem = d.length - i;
        if (rem == 1) {
            int n = (d[i] & 0xff) << 16;
            sb.append(T[(n >> 18) & 63]).append(T[(n >> 12) & 63]).append("==");
        } else if (rem == 2) {
            int n = ((d[i] & 0xff) << 16) | ((d[i + 1] & 0xff) << 8);
            sb.append(T[(n >> 18) & 63]).append(T[(n >> 12) & 63])
              .append(T[(n >> 6) & 63]).append('=');
        }
        return sb.toString();
    }
}
