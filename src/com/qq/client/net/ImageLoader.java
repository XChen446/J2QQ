package com.qq.client.net;

import java.io.InputStream;
import java.util.Hashtable;
import java.util.Vector;

import javax.microedition.io.Connector;
import javax.microedition.io.HttpConnection;
import javax.microedition.lcdui.Image;

/**
 * 异步图片加载器(头像 / 聊天图片):
 * - 2 个媒体 worker(HTTPS) + 1 个头像 worker(HTTP),各自独立队列,互不堵死
 * - 媒体读 body 每块最多 4KB;读完后按“这块字节/耗时”判断:
 *   快就继续读,慢就把 HttpsJob 挂回队尾,worker 去处理别的
 * - 连接/TLS 握手/响应头不能暂停,阻塞就交给网络层(尽力而为)
 * - 缓存、失败记录、去重和原来一样
 */
public class ImageLoader {

    public interface Listener {
        void imageLoaded(String url, Image img);
    }

    public interface RawListener {
        void bytesLoaded(String url, byte[] data);
    }

    private static final Hashtable rawCache = new Hashtable();

    private static final Hashtable cache = new Hashtable();   // url -> Image
    private static final Hashtable failed = new Hashtable();  // url -> ""
    private static final Hashtable pending = new Hashtable(); // url -> ""

    private static final Vector mediaQueue = new Vector();
    private static final Vector avatarQueue = new Vector();
    private static final Object queueLock = new Object();
    private static boolean workersStarted;
    private static final int MEDIA_WORKERS = 2;
    private static final int AVATAR_WORKERS = 2;

    private static final int MAX_IMAGE_BYTES = 512000;
    /** 4KB 块读得比这慢(<8KB/s),就先 park;单次读块不按总时长杀 */
    private static final long SLOW_MS = 300;
    private static final long SLOW_BPS = 8192;

    private static final class Task {
        final String url;
        final Listener cb;
        HttpsJob job;

        Task(String url, Listener cb) {
            this.url = url;
            this.cb = cb;
        }
    }

    private ImageLoader() {
    }

    public static Image cached(String url) {
        return url == null ? null : (Image) cache.get(url);
    }

    public static boolean isFailed(String url) {
        return url != null && failed.containsKey(url);
    }

    public static boolean isLoading(String url) {
        return url != null && pending.containsKey(url);
    }

    /** 加载图片;已缓存则立即回调 */
    public static void load(String url, Listener cb) {
        if (url == null || url.length() == 0) {
            return;
        }
        Image img = cached(url);
        if (img != null) {
            if (cb != null) {
                cb.imageLoaded(url, img);
            }
            return;
        }
        if (failed.containsKey(url) || pending.containsKey(url)) {
            return;
        }
        pending.put(url, "");
        Task t = new Task(url, cb);
        synchronized (queueLock) {
            if (url.startsWith("https://")) {
                mediaQueue.addElement(t);
            } else {
                avatarQueue.addElement(t);
            }
            queueLock.notifyAll();
        }
        startWorkers();
    }

    private static void startWorkers() {
        synchronized (queueLock) {
            if (workersStarted) {
                return;
            }
            workersStarted = true;
            for (int i = 0; i < MEDIA_WORKERS; i++) {
                new Thread(new Runnable() {
                    public void run() {
                        mediaLoop();
                    }
                }).start();
            }
            for (int i = 0; i < AVATAR_WORKERS; i++) {
                new Thread(new Runnable() {
                    public void run() {
                        avatarLoop();
                    }
                }).start();
            }
        }
    }

    private static Task take(Vector q) {
        synchronized (queueLock) {
            while (q.size() == 0) {
                try {
                    queueLock.wait();
                } catch (InterruptedException e) {
                    return null;
                }
            }
            Task t = (Task) q.elementAt(0);
            q.removeElementAt(0);
            return t;
        }
    }

    private static void park(Task t) {
        synchronized (queueLock) {
            mediaQueue.addElement(t);
            queueLock.notifyAll();
        }
    }

    private static void mediaLoop() {
        while (true) {
            Task t = take(mediaQueue);
            if (t == null) {
                return;
            }
            runMedia(t);
        }
    }

    private static void runMedia(Task t) {
        try {
            if (t.job == null) {
                t.job = new HttpsJob(t.url, MAX_IMAGE_BYTES);
            }
            while (!t.job.isDone()) {
                long t0 = System.currentTimeMillis();
                int n = t.job.step();
                long dt = System.currentTimeMillis() - t0;
                if (t.job.isDone()) {
                    break;
                }
                if (dt >= SLOW_MS) {
                    long bps = n <= 0 ? 0 : (long) n * 1000L / dt;
                    if (bps < SLOW_BPS) {
                        // 保留 socket/TLS/已收字节,稍后回到队尾再读
                        park(t);
                        return;
                    }
                }
            }
            byte[] bytes = t.job.result();
            Image img = decode(bytes);
            closeJob(t);
            finish(t, img);
        } catch (Throwable e) {
            closeJob(t);
            finish(t, null);
        }
    }

    private static void closeJob(Task t) {
        if (t.job != null) {
            t.job.close();
            t.job = null;
        }
    }

    private static Image decode(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return null;
        }
        try {
            return Image.createImage(bytes, 0, bytes.length);
        } catch (Throwable e) {
            return null;
        }
    }

    private static void avatarLoop() {
        while (true) {
            Task t = take(avatarQueue);
            if (t == null) {
                return;
            }
            Image img = fetch1(t.url);
            finish(t, img);
        }
    }

    private static void finish(Task t, Image img) {
        pending.remove(t.url);
        if (img != null) {
            cache.put(t.url, img);
        } else {
            failed.put(t.url, "");
        }
        if (t.cb != null) {
            t.cb.imageLoaded(t.url, img);
        }
    }

    /** QQ 头像地址(桥接模式使用真实 QQ 号) */
    public static String qqAvatar(long qq) {
        return "http://q1.qlogo.cn/g?b=qq&nk=" + qq + "&s=100";
    }

    /** QQ 群头像地址(QQ CDN 约定,不是 OneBot 字段) */
    public static String groupAvatar(long groupId) {
        return "https://p.qlogo.cn/gh/" + groupId + "/" + groupId + "/100";
    }

    /** 下载原始字节(保存图片/视频到手机时用) */
    public static void loadRaw(final String url, final RawListener cb) {
        if (url == null || url.length() == 0) {
            return;
        }
        Object cached = rawCache.get(url);
        if (cached != null) {
            if (cb != null) {
                cb.bytesLoaded(url, (byte[]) cached);
            }
            return;
        }
        Thread t = new Thread(new Runnable() {
            public void run() {
                byte[] b = fetchBytes(url);
                if (b != null) {
                    rawCache.put(url, b);
                }
                if (cb != null) {
                    cb.bytesLoaded(url, b);
                }
            }
        });
        t.start();
    }

    private static byte[] fetchBytes(String url) {
        if (url.startsWith("https://")) {
            // https 走自带的 TLS(和 WebSocket 同一套 TlsConnection)
            return HttpFetch.httpsGet(url, 5242880);
        }
        return fetchBytes1(url);
    }

    private static byte[] fetchBytes1(String url) {
        HttpConnection c = null;
        try {
            c = (HttpConnection) Connector.open(url);
            c.setRequestMethod(HttpConnection.GET);
            if (c.getResponseCode() != HttpConnection.HTTP_OK) {
                return null;
            }
            long len = c.getLength();
            int cap = (len > 0 && len < 5242880L) ? (int) len : 5242880;
            byte[] buf = new byte[cap];
            InputStream in = c.openInputStream();
            int off = 0;
            while (off < buf.length) {
                int r = in.read(buf, off, buf.length - off);
                if (r <= 0) {
                    break;
                }
                off += r;
            }
            in.close();
            if (off == 0) {
                return null;
            }
            if (off < buf.length) {
                byte[] t = new byte[off];
                System.arraycopy(buf, 0, t, 0, off);
                return t;
            }
            return buf;
        } catch (Throwable e) {
            return null;
        } finally {
            if (c != null) {
                try {
                    c.close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    private static Image fetch1(String url) {
        HttpConnection c = null;
        try {
            c = (HttpConnection) Connector.open(url);
            c.setRequestMethod(HttpConnection.GET);
            if (c.getResponseCode() != HttpConnection.HTTP_OK) {
                return null;
            }
            long len = c.getLength();
            int cap = (len > 0 && len < 512000L) ? (int) len : 512000;
            byte[] buf = new byte[cap];
            InputStream in = c.openInputStream();
            int off = 0;
            while (off < buf.length) {
                int r = in.read(buf, off, buf.length - off);
                if (r <= 0) {
                    break;
                }
                off += r;
            }
            in.close();
            if (off == 0) {
                return null;
            }
            return Image.createImage(buf, 0, off);
        } catch (Throwable e) {
            return null;
        } finally {
            if (c != null) {
                try {
                    c.close();
                } catch (Exception ignored) {
                }
            }
        }
    }
}
