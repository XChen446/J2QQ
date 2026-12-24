package com.qq.client.net;

import java.io.IOException;

/** 可绑定到某一次物理连接的发送通道；重连后旧请求不能使用新输出流。 */
public interface BoundSender extends Sender, StreamSender {

    Object connectionToken();

    void sendTextAt(String text, Object token) throws IOException;

    void sendTextStreamAt(TextStream text, Object token) throws IOException;
}
