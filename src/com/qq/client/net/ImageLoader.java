package com.qq.client.net;

import java.io.IOException;
import java.util.Hashtable;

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

    private static final Hashtable rawCache = new Hashtable();

    private static final Hashtable cache = new Hashtable();   // url -> Image
    private static final Hashtable failed = new Hashtable();  // url -> ""
    private static final Hashtable pending = new Hashtable(); // url -> ""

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
        final String u = url;
        final Listener listener = cb;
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
                    cache.put(key, img);
                } else {
                    failed.put(key, "");
                }
                if (listener != null) {
                    listener.imageLoaded(key, img);
                }
            }
        };
        (https ? MEDIA_POOL : AVATAR_POOL).submit(url, f, done);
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
                    rawCache.put(key, data);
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
