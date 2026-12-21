package com.qq.client;

import javax.microedition.rms.RecordStore;

/**
 * 上游配置:协议端的 ws:// 地址与 access_token。
 *
 * 和旧版的区别:以前存服务器地址/端口/账号/密码/扫码凭证五件套(私有行协议的东西),
 * 现在只剩两个字段 —— 手机端自己就是 OneBot 应用端,它需要的全部上下文
 * 就是"连到哪个协议端、用什么 token"。
 */
public class Settings {

    private static final String RS_NAME = "j2qq_upstream";

    /** 协议端地址,形如 ws://192.168.1.10:3001 */
    public static String upstreamUrl = "";
    /** OneBot access_token,可空 */
    public static String token = "";
    /** 挂起时是否保持连接(默认保持,和旧行为一致) */
    public static boolean keepAlive = true;
    /** 新消息提示音:默认关闭,避免在静音/会议场景突然出声 */
    public static boolean notifySound = false;
    /** 提示音音量 0..100;默认 60,仅在 notifySound 开启时生效 */
    public static int notifyVolume = 60;

    /** 打包时写进 MANIFEST 的 J2QQ-OneBot:地址,非空则优先级最高(零配置) */
    public static String forcedUrl = "";
    /** 打包时写进 MANIFEST 的 J2QQ-Token */
    public static String forcedToken = "";

    private Settings() {
    }

    public static void load() {
        // 旧 RMS 只有前三列;缺列时使用安全默认值(提示音关闭/音量 60)
        notifySound = false;
        notifyVolume = 60;
        RecordStore rs = null;
        try {
            rs = RecordStore.openRecordStore(RS_NAME, false);
            if (rs.getNumRecords() > 0) {
                byte[] d = rs.getRecord(1);
                String s = new String(d, "UTF-8");
                String[] p = splitN(s);
                if (p.length >= 1 && p[0].length() > 0) {
                    upstreamUrl = p[0];
                }
                if (p.length >= 2) {
                    token = p[1];
                }
                if (p.length >= 3) {
                    keepAlive = !"0".equals(p[2]);
                }
                if (p.length >= 4) {
                    notifySound = "1".equals(p[3]);
                }
                if (p.length >= 5) {
                    try {
                        int v = Integer.parseInt(p[4]);
                        if (v < 0) {
                            v = 0;
                        } else if (v > 100) {
                            v = 100;
                        }
                        notifyVolume = v;
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
        } catch (Throwable t) {
            // 首次运行没有记录
        } finally {
            close(rs);
        }
        // MANIFEST 里写死的地址优先级最高,防止旧 RMS 把新地址顶掉
        if (forcedUrl != null && forcedUrl.length() > 0) {
            upstreamUrl = forcedUrl;
            token = forcedToken == null ? "" : forcedToken;
        }
    }

    public static void save() {
        RecordStore rs = null;
        try {
            try {
                RecordStore.deleteRecordStore(RS_NAME);
            } catch (Throwable ignored) {
            }
            rs = RecordStore.openRecordStore(RS_NAME, true);
            byte[] d = (upstreamUrl + "\n" + token + "\n"
                    + (keepAlive ? "1" : "0") + "\n"
                    + (notifySound ? "1" : "0") + "\n"
                    + notifyVolume).getBytes("UTF-8");
            rs.addRecord(d, 0, d.length);
        } catch (Throwable t) {
            // 存不下不影响本次使用
        } finally {
            close(rs);
        }
    }

    private static void close(RecordStore rs) {
        if (rs != null) {
            try {
                rs.closeRecordStore();
            } catch (Throwable ignored) {
            }
        }
    }

    /** 按 \n 拆行(CLDC 没有 String.split) */
    private static String[] splitN(String s) {
        java.util.Vector v = new java.util.Vector();
        int start = 0;
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) == '\n') {
                v.addElement(s.substring(start, i));
                start = i + 1;
            }
        }
        v.addElement(s.substring(start));
        String[] r = new String[v.size()];
        for (int i = 0; i < r.length; i++) {
            r[i] = (String) v.elementAt(i);
        }
        return r;
    }
}
