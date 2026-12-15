package com.qq.client.tls;

/**
 * 一条可恢复的 TLS 会话(TLS 1.3 的 PSK ticket,或 TLS 1.2 的 session id / ticket)。
 * 只保存恢复握手需要的最小状态,由 TlsSessionCache 按主机名缓存。
 */
public final class TlsSession {

    String host;
    /** 0x0304 = TLS 1.3,0x0303/0x0302/0x0301 = TLS 1.2/1.1/1.0 */
    int version;
    int suite;
    /** TLS 1.2 主密钥 */
    byte[] master;
    /** TLS 1.2 服务端下发的 session id */
    byte[] sessionId;
    /** TLS 1.2 ticket(RFC 5077)或 TLS 1.3 的 ticket */
    byte[] ticket;
    /** ticket 生命周期(秒) */
    long lifetime;
    /** TLS 1.3 ticket_age_add */
    long ageAdd;
    /** 收到 ticket 的时间(毫秒) */
    long receivedAt;
    /** TLS 1.3 resumption PSK */
    byte[] psk;
    /** 服务端允许的 0-RTT 最大字节数(0 = 不允许) */
    int maxEarlyData;
}
