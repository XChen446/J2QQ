package com.qq.client.net;

import java.io.IOException;
import java.util.Vector;

/**
 * 协作式分步下载池(CLDC 版本,无 java.util.concurrent)。
 *
 * - 固定 workers 个线程,共用一个 FIFO 队列
 * - 每个 Task 第一次被拿到时才 open() 连接;之后 step() 每次读一块
 * - 某次 step() 耗时 >= slowMs 且速度 < slowBps 时,把任务挂回队尾(park),
 *   worker 去处理别的;socket 保持打开,内核继续缓冲
 * - maxParked 限制同时挂起的连接数:超过时淘汰最老的 parked 连接(关闭并把
 *   job 清空,之后重新 open),保证不会无限攒半死连接
 *
 * 池参数全部由调用方给:workers / slowMs / slowBps / maxParked。
 */
public final class StepPool {

    public interface Factory {
        StepJob open() throws IOException;
    }

    public interface Callback {
        /** data=null 表示失败;回调在 worker 线程执行 */
        void done(String key, byte[] data);
    }

    private static final class Task {
        final String key;
        final Factory factory;
        final Callback cb;
        StepJob job;

        Task(String key, Factory factory, Callback cb) {
            this.key = key;
            this.factory = factory;
            this.cb = cb;
        }
    }

    private final int workers;
    private final long slowMs;
    private final long slowBps;
    private final int maxParked;
    private final boolean parkEnabled;
    private final Vector queue = new Vector();
    private final Object lock = new Object();
    private boolean started;
    private int parked;

    public StepPool(int workers, long slowMs, long slowBps, int maxParked) {
        this.workers = workers < 1 ? 1 : workers;
        this.slowMs = slowMs;
        this.slowBps = slowBps;
        this.maxParked = maxParked < 0 ? 0 : maxParked;
        this.parkEnabled = slowMs > 0 && slowBps > 0 && this.maxParked > 0;
    }

    public void submit(String key, Factory factory, Callback cb) {
        Task t = new Task(key, factory, cb);
        synchronized (lock) {
            queue.addElement(t);
            startLocked();
            lock.notifyAll();
        }
    }

    private void startLocked() {
        if (started) {
            return;
        }
        started = true;
        for (int i = 0; i < workers; i++) {
            new Thread(new Runnable() {
                public void run() {
                    loop();
                }
            }).start();
        }
    }

    private void loop() {
        while (true) {
            Task t = take();
            if (t == null) {
                return;
            }
            run(t);
        }
    }

    private Task take() {
        synchronized (lock) {
            while (queue.size() == 0) {
                try {
                    lock.wait();
                } catch (InterruptedException e) {
                    return null;
                }
            }
            Task t = (Task) queue.elementAt(0);
            queue.removeElementAt(0);
            if (t.job != null && parked > 0) {
                parked--;
            }
            return t;
        }
    }

    private void run(Task t) {
        try {
            if (t.job == null) {
                t.job = t.factory.open();
            }
            while (!t.job.isDone()) {
                long t0 = System.currentTimeMillis();
                int n = t.job.step();
                long dt = System.currentTimeMillis() - t0;
                if (t.job.isDone()) {
                    break;
                }
                if (parkEnabled && dt >= slowMs) {
                    long bps = n <= 0 ? 0 : (long) n * 1000L / dt;
                    if (bps < slowBps) {
                        if (park(t)) {
                            return;
                        }
                    }
                }
            }
            byte[] data = t.job.result();
            closeJob(t);
            deliver(t.key, t.cb, data);
        } catch (Throwable e) {
            closeJob(t);
            deliver(t.key, t.cb, null);
        }
    }

    /**
     * 挂回队尾;返回 true 表示已挂起(调用方直接返回)。
     * 超过 maxParked 时淘汰最老的 parked 连接(保留 Task,下次重新 open)。
     */
    private boolean park(Task t) {
        synchronized (lock) {
            while (parked >= maxParked) {
                Task victim = null;
                for (int i = 0; i < queue.size(); i++) {
                    Task q = (Task) queue.elementAt(i);
                    if (q.job != null) {
                        victim = q;
                        break;
                    }
                }
                if (victim == null) {
                    return false;
                }
                try {
                    victim.job.close();
                } catch (Throwable ignored) {
                }
                victim.job = null;
                parked--;
            }
            queue.addElement(t);
            parked++;
            lock.notifyAll();
            return true;
        }
    }

    private static void closeJob(Task t) {
        if (t.job != null) {
            try {
                t.job.close();
            } catch (Throwable ignored) {
            }
            t.job = null;
        }
    }

    private static void deliver(String key, Callback cb, byte[] data) {
        if (cb == null) {
            return;
        }
        try {
            cb.done(key, data);
        } catch (Throwable ignored) {
        }
    }
}
