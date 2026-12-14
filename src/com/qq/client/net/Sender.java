package com.qq.client.net;

import java.io.IOException;

/**
 * 一条能发文本的通道。
 *
 * 存在的理由不是"抽象一下显得干净",而是为了让 onebot 层能在桌面 JDK 上自测:
 * Api 关心的只是"把一段 JSON 发出去",它不需要知道对方是
 * javax.microedition.io.SocketConnection 还是一个记录字符串的假实现。
 *
 * 真实实现是 OneBotWs;自测里用的是 test/ApiSelfTest 的 FakeSender。
 */
public interface Sender {

    void sendText(String text) throws IOException;
}
