package com.qq.client.tls;

import java.util.Hashtable;

/**
 * 进程内的 TLS 会话缓存,按主机名存最近一条可恢复会话。
 * 没有持久化:J2ME 进程退出后回到完整握手也完全正确,只是多一次 RTT。
 */
public final class TlsSessionCache {

    private static final int MAX = 8;
    private static final Hashtable sessions = new Hashtable();
    private static boolean enabled = true;

    private TlsSessionCache() {
    }

    public static synchronized void setEnabled(boolean on) {
        enabled = on;
        if (!on) {
            sessions.clear();
        }
    }

    public static synchronized boolean isEnabled() {
        return enabled;
    }

    public static synchronized void clear() {
        sessions.clear();
    }

    static synchronized TlsSession get(String host) {
        if (!enabled) {
            return null;
        }
        return (TlsSession) sessions.get(host);
    }

    static synchronized void put(String host, TlsSession s) {
        if (!enabled || s == null) {
            return;
        }
        // 目前只按 host 存一条;如换主机则直接覆盖,超过上限整体清空防止无限增长
        if (sessions.size() >= MAX && !sessions.containsKey(host)) {
            sessions.clear();
        }
        sessions.put(host, s);
    }
}
