package com.qq.client.net;

import java.io.IOException;
import java.util.Hashtable;
import java.util.Vector;

import javax.microedition.lcdui.Image;

/**
 * 异步图片加载器(头像 / 聊天图片 / 收藏表情缩略图)。
 *
 * 调度全部交给 StepPool:
 * - 媒体(HTTPS):2 worker,慢则 park,最多 4 个 parked 连接
 * - 头像(HTTP):2 worker,慢则 park,最多 2 个 parked 连接
 * - loadRaw(保存媒体):1 worker,独立池,最多 2 个 parked 连接
 *
 * cache/pending/failed 语义不变;每个 URL 只保留一个 pending 任务。
 */
public class ImageLoader {

    public interface Listener {
        void imageLoaded(String url, Image img);
    }

    public interface RawListener {
        void bytesLoaded(String url, byte[] data);
    }

    private static final Hashtable rawCache = new Hashtable(); // url -> byte[]
    private static final Vector rawOrder = new Vector();
    private static long rawBytes = 0;

    private static final Hashtable cache = new Hashtable();   // url -> Image
    private static final Vector cacheOrder = new Vector();
    private static final Hashtable failed = new Hashtable();  // url -> Long(失败时间)
    private static final Hashtable pending = new Hashtable(); // url -> Vector(Listener)

    private static final int MAX_IMAGE_CACHE = 64;
    private static final long MAX_IMAGE_CACHE_BYTES = 2 * 1024 * 1024;
    private static long imageCacheBytes = 0;
    private static final int MAX_FAILED = 200;
    private static final long FAILED_TTL_MS = 30000L;
    private static final int MAX_RAW_CACHE_BYTES = 2 * 1024 * 1024;

    private static final int MAX_IMAGE_BYTES = 512000;
    private static final int MAX_RAW_BYTES = 5242880;

    private static final StepPool MEDIA_POOL =
            new StepPool(2, 300, 8192, 4);
    private static final StepPool AVATAR_POOL =
            new StepPool(2, 300, 8192, 2);
    private static final StepPool RAW_POOL =
            new StepPool(1, 300, 8192, 2);

    private ImageLoader() {
    }

    /** 已下载的原始字节(全屏看图解码原图用);没下过返回 null */
    public static byte[] cachedRaw(String url) {
        return url == null ? null : (byte[]) rawCache.get(url);
    }

    public static Image cached(String url) {
        return url == null ? null : (Image) cache.get(url);
    }

    public static boolean isFailed(String url) {
        if (url == null) {
            return false;
        }
        Object f = failed.get(url);
        if (f == null) {
            return false;
        }
        long t = f instanceof Long ? ((Long) f).longValue() : 0L;
        if (System.currentTimeMillis() - t >= FAILED_TTL_MS) {
            failed.remove(url);
            return false;
        }
        return true;
    }

    public static boolean isLoading(String url) {
        return url != null && pending.containsKey(url);
    }

    /** 加载图片;已缓存则立即回调。相同 URL 的多个气泡共享结果,不会卡在"加载中"。 */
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
        Object fail = failed.get(url);
        if (fail != null) {
            long t = fail instanceof Long ? ((Long) fail).longValue() : 0L;
            if (System.currentTimeMillis() - t < FAILED_TTL_MS) {
                if (cb != null) {
                    cb.imageLoaded(url, null);
                }
                return;
            }
            failed.remove(url);
        }
        Vector waiting = (Vector) pending.get(url);
        if (waiting != null) {
            if (cb != null) {
                waiting.addElement(cb);
            }
            return;
        }
        waiting = new Vector();
        if (cb != null) {
            waiting.addElement(cb);
        }
        pending.put(url, waiting);
        final Vector listeners = waiting;
        final String u = url;
        final boolean https = u.startsWith("https://");
        StepPool.Factory f = new StepPool.Factory() {
            public StepJob open() throws IOException {
                return https ? new HttpsJob(u, MAX_IMAGE_BYTES)
                        : new HttpJob(u, MAX_IMAGE_BYTES);
            }
        };
        StepPool.Callback done = new StepPool.Callback() {
            public void done(String key, byte[] data) {
                Image img = decode(data);
                pending.remove(key);
                if (img != null) {
                    putCachedImage(key, img);
                    failed.remove(key);
                } else {
                    rememberFailed(key);
                }
                for (int i = 0; i < listeners.size(); i++) {
                    Listener l = (Listener) listeners.elementAt(i);
                    if (l != null) {
                        l.imageLoaded(key, img);
                    }
                }
            }
        };
        (https ? MEDIA_POOL : AVATAR_POOL).submit(url, f, done);
    }

    private static void putCachedImage(String url, Image img) {
        Object old = cache.remove(url);
        if (old != null) {
            imageCacheBytes -= pixelBytes((Image) old);
            cacheOrder.removeElement(url);
        }
        cache.put(url, img);
        cacheOrder.addElement(url);
        imageCacheBytes += pixelBytes(img);
        while (cacheOrder.size() > 0 && (cacheOrder.size() > MAX_IMAGE_CACHE
                || imageCacheBytes > MAX_IMAGE_CACHE_BYTES)) {
            String victim = (String) cacheOrder.elementAt(0);
            cacheOrder.removeElementAt(0);
            Object gone = cache.remove(victim);
            if (gone != null) {
                imageCacheBytes -= pixelBytes((Image) gone);
            }
        }
        if (imageCacheBytes < 0) {
            imageCacheBytes = 0;
        }
    }

    private static long pixelBytes(Image img) {
        return (long) img.getWidth() * img.getHeight() * 4L;
    }

    private static void rememberFailed(String url) {
        failed.put(url, new Long(System.currentTimeMillis()));
        while (failed.size() > MAX_FAILED) {
            java.util.Enumeration e = failed.keys();
            if (!e.hasMoreElements()) {
                break;
            }
            failed.remove(e.nextElement());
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

    /** QQ 头像地址(桥接模式使用真实 QQ 号) */
    public static String qqAvatar(long qq) {
        return "http://q1.qlogo.cn/g?b=qq&nk=" + qq + "&s=100";
    }

    /** QQ 群头像地址(QQ CDN 约定,不是 OneBot 字段) */
    public static String groupAvatar(long groupId) {
        return "https://p.qlogo.cn/gh/" + groupId + "/" + groupId + "/100";
    }

    private static void putRawCache(String url, byte[] data) {
        Object old = rawCache.remove(url);
        if (old != null) {
            rawBytes -= ((byte[]) old).length;
            rawOrder.removeElement(url);
            if (rawBytes < 0) {
                rawBytes = 0;
            }
        }
        if (data.length > MAX_RAW_CACHE_BYTES) {
            return; // 单个超大文件不缓存,调用方仍拿到本次数据
        }
        while (rawOrder.size() > 0 && rawBytes + data.length > MAX_RAW_CACHE_BYTES) {
            String victim = (String) rawOrder.elementAt(0);
            rawOrder.removeElementAt(0);
            Object d = rawCache.remove(victim);
            if (d != null) {
                rawBytes -= ((byte[]) d).length;
            }
        }
        if (rawBytes < 0) {
            rawBytes = 0;
        }
        rawCache.put(url, data);
        rawOrder.addElement(url);
        rawBytes += data.length;
    }

    /** 下载原始字节(保存图片/视频到手机、全屏看图时用) */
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
        final String u = url;
        final RawListener listener = cb;
        final boolean https = u.startsWith("https://");
        StepPool.Factory f = new StepPool.Factory() {
            public StepJob open() throws IOException {
                return https ? new HttpsJob(u, MAX_RAW_BYTES)
                        : new HttpJob(u, MAX_RAW_BYTES);
            }
        };
        StepPool.Callback done = new StepPool.Callback() {
            public void done(String key, byte[] data) {
                if (data != null && data.length > 0) {
                    putRawCache(key, data);
                } else {
                    data = null;
                }
                if (listener != null) {
                    listener.bytesLoaded(key, data);
                }
            }
        };
        RAW_POOL.submit(url, f, done);
    }
}
