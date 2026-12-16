package com.qq.client.net;

import java.io.ByteArrayOutputStream;

import javax.microedition.media.Manager;
import javax.microedition.media.MediaException;
import javax.microedition.media.Player;
import javax.microedition.media.control.RecordControl;

/**
 * JSR-135 (MMAPI) 录音封装。
 *
 * 按 JSR-135 的录音流程:
 *   Manager.createPlayer("capture://audio")
 *   -> Player.realize()
 *   -> Player.getControl("RecordControl")
 *   -> RecordControl.setRecordStream(OutputStream)
 *   -> RecordControl.startRecord()
 *   -> Player.start()
 *   -> RecordControl.stopRecord()
 *   -> RecordControl.commit()
 *   -> Player.close()
 *
 * 所有回调都在录音线程上,调用方负责 post 回 UI 线程。
 * KEmulator 的 MMAPI 没有 capture://audio(只支持 capture://image / video),
 * 所以这条路只能在有 JSR-135 录音实现的真机上成功。
 */
public final class VoiceRecorder implements Runnable {

    public interface Listener {
        void onStarted();

        void onTick(int seconds);

        void onDone(byte[] data, String contentType);

        void onCancelled();

        void onFailed(String message);
    }

    /** 单条语音最长 60 秒(到点自动停,按正常发送处理)。 */
    public static final int MAX_MS = 60 * 1000;
    /** 录音数据上限(和图片一样,base64 会膨胀 4/3,避免把 CLDC 堆撑爆)。 */
    public static final int MAX_BYTES = 512 * 1024;

    private final Listener listener;
    private final Object lock = new Object();
    private boolean stopRequested;
    private boolean cancelRequested;
    private boolean started;
    private boolean finished;

    public VoiceRecorder(Listener listener) {
        this.listener = listener;
    }

    public void start() {
        Thread t = new Thread(this, "J2QQ-VoiceRecorder");
        t.start();
    }

    /**
     * 手指松开时调用。cancel=true 丢弃录音(上滑取消/离开界面)。
     * 在初始化完成前就松开也算取消,不会启动录音。
     */
    public void stop(boolean cancel) {
        synchronized (lock) {
            if (finished) {
                return;
            }
            cancelRequested = cancel;
            stopRequested = true;
            lock.notifyAll();
        }
    }

    public boolean isStarted() {
        synchronized (lock) {
            return started;
        }
    }

    public void run() {
        Player player = null;
        RecordControl rc = null;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        String contentType = "";
        boolean recordStarted = false;
        boolean cancelledEarly = false;
        boolean tooLarge = false;
        String error = null;

        try {
            try {
                player = Manager.createPlayer("capture://audio");
            } catch (MediaException me) {
                // 例如 KEmulator 的 MMAPI 没有 capture://audio,只抛 Unknown content type
                throw new Exception("本机不支持录音(capture://audio)");
            }
            player.realize();
            String ct = player.getContentType();
            if (ct != null) {
                contentType = ct;
            }
            rc = (RecordControl) player.getControl("RecordControl");
            if (rc == null) {
                throw new Exception("录音不可用:没有 RecordControl");
            }
            rc.setRecordStream(out);

            synchronized (lock) {
                cancelledEarly = stopRequested;
            }
            if (!cancelledEarly) {
                rc.startRecord();
                recordStarted = true;
                player.start();
                synchronized (lock) {
                    started = true;
                }
                listener.onStarted();

                long t0 = System.currentTimeMillis();
                int lastSec = -1;
                while (true) {
                    int sec = (int) ((System.currentTimeMillis() - t0) / 1000);
                    if (sec != lastSec) {
                        lastSec = sec;
                        listener.onTick(sec);
                    }
                    if (sec >= MAX_MS / 1000) {
                        break;
                    }
                    if (out.size() >= MAX_BYTES) {
                        tooLarge = true;
                        break;
                    }
                    synchronized (lock) {
                        if (!stopRequested) {
                            try {
                                lock.wait(200);
                            } catch (InterruptedException ignored) {
                            }
                        }
                        if (stopRequested) {
                            break;
                        }
                    }
                }
            }
        } catch (Throwable t) {
            error = describe(t);
        } finally {
            if (rc != null) {
                if (recordStarted) {
                    try {
                        rc.stopRecord();
                    } catch (Throwable t) {
                        if (error == null) {
                            error = describe(t);
                        }
                    }
                    try {
                        rc.commit();
                    } catch (Throwable t) {
                        if (error == null) {
                            error = describe(t);
                        }
                    }
                }
            }
            if (player != null) {
                try {
                    player.close();
                } catch (Throwable ignored) {
                }
            }
            synchronized (lock) {
                finished = true;
            }
        }

        boolean cancelled;
        synchronized (lock) {
            cancelled = cancelledEarly || cancelRequested;
        }
        if (error != null) {
            listener.onFailed(error);
        } else if (cancelled) {
            listener.onCancelled();
        } else if (tooLarge) {
            listener.onFailed("录音过长(超过 " + (MAX_BYTES / 1024) + "KB)");
        } else {
            listener.onDone(out.toByteArray(), contentType);
        }
    }

    private static String describe(Throwable t) {
        String s = t.getMessage();
        if (s == null || s.length() == 0) {
            s = t.getClass().getName();
        }
        return s;
    }
}
