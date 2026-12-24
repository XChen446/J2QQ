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
 * 所有共享表与预算记账都走同一把 LOCK;回调一律在锁外通知。
 */
public class ImageLoader {

    public interface Listener {
        void imageLoaded(String url, Image img);
    }

    public interface RawListener {
        void bytesLoaded(String url, byte[] data);
    }

    private static final Object LOCK = new Object();

    private static final Hashtable rawCache = new Hashtable(); // url -> byte[]
    private static final Vector rawOrder = new Vector();
    private static long rawBytes = 0;

    private static final Hashtable cache = new Hashtable();   // url -> Image
    private static final Vector cacheOrder = new Vector();
    private static final Hashtable gifFlags = new Hashtable(); // url -> Boolean(字节头是 GIF)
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
    /** 解码后像素上限:CLDC 堆里一张 RGBA 图约 4 字节/像素 */
    public static final long MAX_DECODED_PIXELS = 512L * 1024L;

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
        if (url == null) {
            return null;
        }
        synchronized (LOCK) {
            return (byte[]) rawCache.get(url);
        }
    }

    /** 已加载过的 URL 是否 GIF(GIF89a/GIF87a 魔数),给气泡角标用。 */
    public static boolean isGifUrl(String url) {
        if (url == null) {
            return false;
        }
        synchronized (LOCK) {
            return gifFlags.containsKey(url);
        }
    }

    /** 纯字节头判定,不依赖 MIDP 的 Image 解码支持。 */
    public static boolean isGifData(byte[] data) {
        if (data == null || data.length < 6) {
            return false;
        }
        return data[0] == 'G' && data[1] == 'I' && data[2] == 'F'
                && data[3] == '8' && (data[4] == '7' || data[4] == '9')
                && data[5] == 'a';
    }

    public static Image cached(String url) {
        if (url == null) {
            return null;
        }
        synchronized (LOCK) {
            return (Image) cache.get(url);
        }
    }

    public static boolean isFailed(String url) {
        if (url == null) {
            return false;
        }
        synchronized (LOCK) {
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
    }

    public static boolean isLoading(String url) {
        if (url == null) {
            return false;
        }
        synchronized (LOCK) {
            return pending.containsKey(url);
        }
    }

    /** 加载图片;已缓存则立即回调。相同 URL 的多个气泡共享结果,不会卡在"加载中"。 */
    public static void load(String url, Listener cb) {
        if (url == null || url.length() == 0) {
            return;
        }
        Image hit = null;
        boolean failNow = false;
        Vector waiting = null;
        boolean start = false;
        synchronized (LOCK) {
            hit = (Image) cache.get(url);
            if (hit == null) {
                Object f = failed.get(url);
                if (f != null) {
                    long t = f instanceof Long ? ((Long) f).longValue() : 0L;
                    if (System.currentTimeMillis() - t < FAILED_TTL_MS) {
                        failNow = true;
                    } else {
                        failed.remove(url);
                    }
                }
            }
            if (hit == null && !failNow) {
                waiting = (Vector) pending.get(url);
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
                start = true;
            }
        }
        if (hit != null) {
            if (cb != null) {
                cb.imageLoaded(url, hit);
            }
            return;
        }
        if (failNow) {
            if (cb != null) {
                cb.imageLoaded(url, null);
            }
            return;
        }
        if (!start) {
            return;
        }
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
                Image img = decodeImage(data);
                boolean gif = isGifData(data);
                Vector notify = new Vector();
                synchronized (LOCK) {
                    Object cur = pending.get(key);
                    if (cur == listeners) {
                        pending.remove(key);
                    }
                    if (gif) {
                        gifFlags.put(key, Boolean.TRUE);
                    } else {
                        gifFlags.remove(key);
                    }
                    if (img != null) {
                        putCachedImageLocked(key, img);
                        failed.remove(key);
                    } else {
                        rememberFailedLocked(key);
                    }
                    for (int i = 0; i < listeners.size(); i++) {
                        notify.addElement(listeners.elementAt(i));
                    }
                }
                for (int i = 0; i < notify.size(); i++) {
                    Listener l = (Listener) notify.elementAt(i);
                    if (l != null) {
                        l.imageLoaded(key, img);
                    }
                }
            }
        };
        (https ? MEDIA_POOL : AVATAR_POOL).submit(url, f, done);
    }

    private static void putCachedImageLocked(String url, Image img) {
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
            gifFlags.remove(victim);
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

    /** 解码/缩放失败时给共享失败冷却记账，避免页面每次重绘都重试。 */
    public static void markFailed(String url) {
        if (url == null) {
            return;
        }
        synchronized (LOCK) {
            rememberFailedLocked(url);
        }
    }

    private static void rememberFailedLocked(String url) {
        failed.put(url, new Long(System.currentTimeMillis()));
        while (failed.size() > MAX_FAILED) {
            java.util.Enumeration e = failed.keys();
            if (!e.hasMoreElements()) {
                break;
            }
            failed.remove(e.nextElement());
        }
    }

    /** 统一的有界解码入口:超过像素上限的图不返回,避免一张图撑爆 CLDC 堆。 */
    public static Image decodeImage(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return null;
        }
        long declared = declaredPixels(bytes);
        if (declared > MAX_DECODED_PIXELS) {
            return null;
        }
        try {
            Image img = Image.createImage(bytes, 0, bytes.length);
            int w = img.getWidth();
            int h = img.getHeight();
            if (w <= 0 || h <= 0 || (long) w * h > MAX_DECODED_PIXELS) {
                return null;
            }
            return img;
        } catch (Throwable e) {
            return null;
        }
    }

    /** 解码前从 JPEG/PNG/GIF 头读宽高;识别不了返回 -1,交给解码后检查。 */
    private static long declaredPixels(byte[] b) {
        try {
            if (b.length >= 24 && (b[0] & 0xFF) == 0x89 && b[1] == 'P'
                    && b[2] == 'N' && b[3] == 'G' && b[4] == 0x0D
                    && b[5] == 0x0A && b[6] == 0x1A && b[7] == 0x0A) {
                long w = ((long) (b[16] & 0xFF) << 24)
                        | ((long) (b[17] & 0xFF) << 16)
                        | ((long) (b[18] & 0xFF) << 8) | (b[19] & 0xFF);
                long h = ((long) (b[20] & 0xFF) << 24)
                        | ((long) (b[21] & 0xFF) << 16)
                        | ((long) (b[22] & 0xFF) << 8) | (b[23] & 0xFF);
                return w * h;
            }
            if (b.length >= 10 && ((b[0] == 'G' && b[1] == 'I' && b[2] == 'F'))) {
                long w = (b[6] & 0xFF) | ((long) (b[7] & 0xFF) << 8);
                long h = (b[8] & 0xFF) | ((long) (b[9] & 0xFF) << 8);
                return w * h;
            }
            if (b.length >= 4 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8) {
                int p = 2;
                while (p + 3 < b.length) {
                    if ((b[p] & 0xFF) != 0xFF) {
                        p++;
                        continue;
                    }
                    int marker = b[p + 1] & 0xFF;
                    if (marker == 0xD8 || marker == 0xD9 || marker == 0x01
                            || (marker >= 0xD0 && marker <= 0xD7)) {
                        p += 2;
                        continue;
                    }
                    int seg = ((b[p + 2] & 0xFF) << 8) | (b[p + 3] & 0xFF);
                    if (seg < 2) {
                        return -1;
                    }
                    if ((marker >= 0xC0 && marker <= 0xC3)
                            || (marker >= 0xC5 && marker <= 0xC7)
                            || (marker >= 0xC9 && marker <= 0xCB)
                            || (marker >= 0xCD && marker <= 0xCF)) {
                        if (p + 8 >= b.length) {
                            return -1;
                        }
                        long h = ((b[p + 5] & 0xFF) << 8) | (b[p + 6] & 0xFF);
                        long w = ((b[p + 7] & 0xFF) << 8) | (b[p + 8] & 0xFF);
                        return w * h;
                    }
                    p += 2 + seg;
                }
            }
        } catch (Throwable ignored) {
        }
        return -1;
    }

    /** QQ 头像地址(桥接模式使用真实 QQ 号) */
    public static String qqAvatar(long qq) {
        return "http://q1.qlogo.cn/g?b=qq&nk=" + qq + "&s=100";
    }

    /** QQ 群头像地址(QQ CDN 约定,不是 OneBot 字段) */
    public static String groupAvatar(long groupId) {
        return "https://p.qlogo.cn/gh/" + groupId + "/" + groupId + "/100";
    }

    private static void putRawCacheLocked(String url, byte[] data) {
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
        byte[] cached;
        synchronized (LOCK) {
            cached = (byte[]) rawCache.get(url);
        }
        if (cached != null) {
            if (cb != null) {
                cb.bytesLoaded(url, cached);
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
                    synchronized (LOCK) {
                        putRawCacheLocked(key, data);
                    }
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
