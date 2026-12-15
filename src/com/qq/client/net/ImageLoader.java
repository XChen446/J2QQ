package com.qq.client.net;

import java.io.InputStream;
import java.util.Hashtable;
import java.util.Vector;

import javax.microedition.io.Connector;
import javax.microedition.io.HttpConnection;
import javax.microedition.lcdui.Image;

/**
 * 异步图片加载器(头像 / 聊天图片):
 * 单后台线程顺序下载,内存缓存,失败记录避免重复请求。
 * 下载完成回调在后台线程执行,调用方只需 repaint。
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
    private static final Vector queue = new Vector();         // url
    private static final Vector queueCb = new Vector();       // Listener
    private static Thread worker;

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
        synchronized (queue) {
            queue.addElement(url);
            queueCb.addElement(cb);
        }
        if (worker == null) {
            worker = new Thread(new Runnable() {
                public void run() {
                    loop();
                }
            });
            worker.start();
        }
    }

    /** QQ 头像地址(桥接模式使用真实 QQ 号) */
    public static String qqAvatar(long qq) {
        return "http://q1.qlogo.cn/g?b=qq&nk=" + qq + "&s=100";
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

    private static void loop() {
        while (true) {
            String url = null;
            Listener cb = null;
            synchronized (queue) {
                if (queue.size() > 0) {
                    url = (String) queue.elementAt(0);
                    cb = (Listener) queueCb.elementAt(0);
                    queue.removeElementAt(0);
                    queueCb.removeElementAt(0);
                }
            }
            if (url == null) {
                try {
                    Thread.sleep(150);
                } catch (InterruptedException e) {
                    return;
                }
                continue;
            }
            Image img = fetch(url);
            pending.remove(url);
            if (img != null) {
                cache.put(url, img);
            } else {
                failed.put(url, "");
            }
            if (cb != null) {
                cb.imageLoaded(url, img);
            }
        }
    }

    private static Image fetch(String url) {
        if (url.startsWith("https://")) {
            byte[] data = HttpFetch.httpsGet(url, 512000);
            if (data == null || data.length == 0) {
                return null;
            }
            try {
                return Image.createImage(data, 0, data.length);
            } catch (Throwable t) {
                return null;
            }
        }
        return fetch1(url);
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
