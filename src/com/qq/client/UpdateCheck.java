package com.qq.client;

import java.io.UnsupportedEncodingException;

import com.qq.client.net.HttpFetch;
import com.qq.client.net.Json;

/**
 * 启动时在后台查一次 GitHub 最新 release。
 *
 * 只更新一份静态结果(有没有新版本、最新版本号、release 页地址)，不弹窗、不打断:
 * 「我的」标签和「关于」行自己来读它画小红点，点「关于」才跳 release 页。
 * 查不到(离线、被墙、限流)就静默，下次启动再试。
 */
public final class UpdateCheck {

    private static final String API_URL =
            "https://api.github.com/repos/XChen446/J2QQ/releases/latest";
    private static final String TAG_URL =
            "https://github.com/XChen446/J2QQ/releases/tag/v";
    /** releases/latest 的 JSON 带 body 和 assets，几 KB;16KB 足够 */
    private static final int MAX_BYTES = 16384;

    private static boolean started = false;
    private static boolean available = false;
    private static String latest = "";
    private static String releaseUrl = "";

    private UpdateCheck() {
    }

    /** 启动时调一次;重复调用无副作用。 */
    public static void start(final Session session) {
        synchronized (UpdateCheck.class) {
            if (started) {
                return;
            }
            started = true;
        }
        Thread t = new Thread(new Runnable() {
            public void run() {
                check(session);
            }
        });
        t.start();
    }

    private static void check(Session session) {
        byte[] raw = HttpFetch.httpsGet(API_URL, MAX_BYTES);
        if (raw == null) {
            return;
        }
        String text;
        try {
            text = new String(raw, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            return;
        }
        String[] hit = parseLatest(text, BuildInfo.VERSION);
        if (hit == null) {
            return;
        }
        synchronized (UpdateCheck.class) {
            available = true;
            latest = hit[0];
            releaseUrl = hit[1];
        }
        if (session != null) {
            session.postEvent(Session.EVT_UPDATE, null);
        }
    }

    public static synchronized boolean hasUpdate() {
        return available;
    }

    /** 最新版本号，不带 v;没有新版本时是空串 */
    public static synchronized String latest() {
        return latest;
    }

    public static synchronized String releaseUrl() {
        return releaseUrl;
    }

    /**
     * 解析 releases/latest 的响应:有新版本返回 {版本号, 页面地址},否则 null。
     * 纯逻辑，离线可测。
     */
    public static String[] parseLatest(String json, String current) {
        Object root = Json.parse(json);
        String v = stripV(Json.str(root, "tag_name"));
        if (v == null || !isNewer(v, current)) {
            return null;
        }
        String url = Json.str(root, "html_url");
        if (url == null || url.length() == 0) {
            url = TAG_URL + v;
        }
        return new String[] { v, url };
    }

    /** "v2.0.1" / "2.0.1" -> "2.0.1";不是版本号返回 null */
    public static String stripV(String tag) {
        if (tag == null) {
            return null;
        }
        String s = tag.trim();
        if (s.length() > 0 && (s.charAt(0) == 'v' || s.charAt(0) == 'V')) {
            s = s.substring(1);
        }
        int[] parts = parseVersion(s);
        return parts == null ? null : s;
    }

    /** a 比 b 新?逐段按数字比，缺的段当 0(2.1 与 2.1.0 相等)。 */
    public static boolean isNewer(String a, String b) {
        int[] x = parseVersion(a);
        int[] y = parseVersion(b);
        if (x == null || y == null) {
            return false;
        }
        int n = x.length > y.length ? x.length : y.length;
        for (int i = 0; i < n; i++) {
            int xi = i < x.length ? x[i] : 0;
            int yi = i < y.length ? y[i] : 0;
            if (xi != yi) {
                return xi > yi;
            }
        }
        return false;
    }

    private static int[] parseVersion(String s) {
        if (s == null || s.length() == 0) {
            return null;
        }
        int dots = 0;
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) == '.') {
                dots++;
            }
        }
        int[] out = new int[dots + 1];
        int idx = 0;
        int val = 0;
        boolean digit = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '.') {
                if (!digit) {
                    return null;
                }
                out[idx++] = val;
                val = 0;
                digit = false;
            } else if (c >= '0' && c <= '9') {
                val = val * 10 + (c - '0');
                if (val > 999999) {
                    return null;
                }
                digit = true;
            } else {
                return null;
            }
        }
        if (!digit) {
            return null;
        }
        out[idx] = val;
        return out;
    }
}
