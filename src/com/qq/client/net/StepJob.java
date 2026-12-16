package com.qq.client.net;

import java.io.IOException;

/**
 * 可分步推进的下载任务。实现类自己保存连接/解析状态;
 * step() 每次最多读一块(通常 4KB),返回本次新增字节数。
 *
 * 阻塞 I/O 的限制:step() 里的 read 仍可能卡住;这是调用方接受的取舍。
 */
public interface StepJob {

    int step() throws IOException;

    boolean isDone();

    byte[] result();

    void close();
}
