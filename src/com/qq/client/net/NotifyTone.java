package com.qq.client.net;

import javax.microedition.media.Manager;

/**
 * 新消息提示音:用 MMAPI 的 Manager.playTone 播一小段两音提示,
 * 不依赖资源文件。默认调用方会先确认 Settings.notifySound 再调用;
 * volume 为 0..100,设备没有 JSR-135 tone 时静默失败。
 */
public final class NotifyTone {

    /** 300ms 内多条消息只响一次,避免快速消息把提示音叠成噪音。 */
    private static long lastPlayAt;

    private NotifyTone() {
    }

    public static int clampVolume(int volume) {
        if (volume < 0) {
            return 0;
        }
        if (volume > 100) {
            return 100;
        }
        return volume;
    }

    public static void play(int volume) {
        final int v = clampVolume(volume);
        if (v == 0) {
            return;
        }
        long now = System.currentTimeMillis();
        synchronized (NotifyTone.class) {
            if (now - lastPlayAt < 300L) {
                return;
            }
            lastPlayAt = now;
        }
        Thread t = new Thread(new Runnable() {
            public void run() {
                try {
                    Manager.playTone(72, 140, v); // C5
                    Thread.sleep(110);
                    Manager.playTone(76, 180, v); // E5
                } catch (Throwable ignored) {
                    // 没有 JSR-135 tone 或设备拒绝时静默,不影响消息
                }
            }
        });
        t.start();
    }
}
