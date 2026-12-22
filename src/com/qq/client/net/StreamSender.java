package com.qq.client.net;

import java.io.IOException;

/**
 * 能发送流式文本帧的 WS 通道。
 *
 * 和 Sender 分开,是为了让普通小请求仍只依赖 sendText(String);
 * Api 只有在调用 callStream 时才要求传输层实现这个接口。
 */
public interface StreamSender {
    void sendTextStream(TextStream text) throws IOException;
}
