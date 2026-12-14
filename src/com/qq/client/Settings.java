package com.qq.client;

import javax.microedition.rms.RecordStore;

/**
 * 登录设置持久化(记录存储 RMS):
 * 记住服务器地址、端口、账号,可选记住密码。
 */
public class Settings {

    private static final String RS_NAME = "j2qq_settings";

    public static String server = "127.0.0.1";
    public static String port = "5933";
    public static String user = "";
    public static String pass = "";
    /** 扫码登录后网关下发的凭证,存了就免密自动登录 */
    public static String token = "";
    /** 扫码登录邀请码(服务器 provision.code 一致时校验) */
    public static String code = "";
    /** 打包时写进 MANIFEST 的地址:非空则强制优先于 RMS 里的旧值 */
    public static String forcedServer = "";
    public static String forcedPort = "";

    private Settings() {
    }

    public static void load() {
        RecordStore rs = null;
        try {
            rs = RecordStore.openRecordStore(RS_NAME, false);
            if (rs.getNumRecords() > 0) {
                byte[] d = rs.getRecord(1);
                String s = new String(d, "UTF-8");
                String[] p = splitN(s);
                if (p.length >= 4) {
                    server = p[0].length() > 0 ? p[0] : server;
                    port = p[1].length() > 0 ? p[1] : port;
                    user = p[2];
                    pass = p[3];
                }
                if (p.length >= 5) {
                    token = p[4];
                }
                if (p.length >= 6) {
                    code = p[5];
                }
                // MANIFEST 里写死的地址优先级最高,防止旧 RMS 把新地址顶掉
                if (forcedServer != null && forcedServer.length() > 0) {
                    server = forcedServer;
                }
                if (forcedPort != null && forcedPort.length() > 0) {
                    port = forcedPort;
                }
            }
        } catch (Exception e) {
            // 首次运行,没有记录
        } finally {
            if (rs != null) {
                try {
                    rs.closeRecordStore();
                } catch (Exception ignored) {
                }
            }
        }
        // 无论有没有 RMS,MANIFEST 指定的地址都强制生效
        if (forcedServer != null && forcedServer.length() > 0) {
            server = forcedServer;
        }
        if (forcedPort != null && forcedPort.length() > 0) {
            port = forcedPort;
        }
    }

    public static void save() {
        RecordStore rs = null;
        try {
            try {
                RecordStore.deleteRecordStore(RS_NAME);
            } catch (Exception ignored) {
            }
            rs = RecordStore.openRecordStore(RS_NAME, true);
            byte[] d = (server + "\n" + port + "\n" + user + "\n" + pass + "\n" + token + "\n" + code).getBytes("UTF-8");
            if (rs.getNumRecords() == 0) {
                rs.addRecord(d, 0, d.length);
            } else {
                rs.setRecord(1, d, 0, d.length);
            }
        } catch (Exception e) {
            // 存储失败不影响使用
        } finally {
            if (rs != null) {
                try {
                    rs.closeRecordStore();
                } catch (Exception ignored) {
                }
            }
        }
    }

    /** 按 \n 拆行(CLDC 无 String.split) */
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
