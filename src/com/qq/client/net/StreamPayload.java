package com.qq.client.net;

import java.io.IOException;

/**
 * WS 流式发送的原始字节源。
 *
 * 只暴露长度和按块读取,不提供"一次性拿全部字节"的方法;调用方(OneBotWs)
 * 按帧长度把内容流出去,不把整段载荷放进堆。文件源/内存源都实现这个接口。
 */
public interface StreamPayload {
    /** 原始字节总长度 */
    long length() throws IOException;

    /** 读下一块;返回 -1 表示结束 */
    int read(byte[] b, int off, int len) throws IOException;

    /** 释放源持有的文件/连接等资源;实现必须可重复调用 */
    void close() throws IOException;
}
