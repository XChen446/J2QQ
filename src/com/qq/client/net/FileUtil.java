package com.qq.client.net;

import java.io.InputStream;
import java.io.OutputStream;
import java.util.Enumeration;
import java.util.Vector;

import javax.microedition.io.Connector;
import javax.microedition.io.file.FileConnection;

/** 手机文件读写(JSR-75):相册浏览、保存图片/视频 */
public final class FileUtil {

    /** 常见相册/存储目录(按顺序尝试) */
    public static final String[] SHORTCUTS = {
            "file:///C:/Data/Images/",
            "file:///E:/Images/",
            "file:///C:/Images/",
            "file:///C:/DCIM/",
            "file:///E:/DCIM/",
            "file:///C:/Data/Others/",
            "file:///C:/"
    };

    private FileUtil() {
    }

    public static boolean exists(String url) {
        FileConnection fc = null;
        try {
            fc = (FileConnection) Connector.open(url);
            return fc.exists();
        } catch (Exception e) {
            return false;
        } finally {
            close(fc);
        }
    }

    private static void close(FileConnection fc) {
        if (fc != null) {
            try {
                fc.close();
            } catch (Exception ignored) {
            }
        }
    }

    /** 录像临时文件候选目录(按顺序尝试) */
    private static final String[] TEMP_DIRS = {
            "file:///C:/Data/Others/",
            "file:///E:/Data/Others/",
            "file:///C:/",
            "file:///E:/",
            // 部分运行时(如 KEmulator)对盘符大小写敏感
            "file:///c:/Data/Others/",
            "file:///e:/Data/Others/",
            "file:///c:/",
            "file:///e:/"
    };

    /** 在可写目录创建唯一临时文件;成功返回 URL,失败 null */
    public static String createTempFile(String prefix, String ext) {
        String name = prefix + System.currentTimeMillis() + "." + ext;
        for (int i = 0; i < TEMP_DIRS.length; i++) {
            String dir = TEMP_DIRS[i];
            FileConnection d = null;
            FileConnection fc = null;
            try {
                d = (FileConnection) Connector.open(dir);
                if (!d.exists()) {
                    d.mkdir();
                }
                d.close();
                d = null;
                String url = dir + name;
                fc = (FileConnection) Connector.open(url);
                if (!fc.exists()) {
                    fc.create();
                }
                fc.close();
                return url;
            } catch (Exception e) {
                close(fc);
                close(d);
            }
        }
        return null;
    }

    /** 删除文件(忽略错误) */
    public static void deleteQuietly(String url) {
        if (url == null || url.length() == 0) {
            return;
        }
        FileConnection fc = null;
        try {
            fc = (FileConnection) Connector.open(url);
            if (fc.exists() && !fc.isDirectory()) {
                fc.delete();
            }
        } catch (Exception ignored) {
        } finally {
            close(fc);
        }
    }

    public static boolean isImage(String name) {
        String n = name.toLowerCase();
        return n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png")
                || n.endsWith(".gif") || n.endsWith(".bmp");
    }

    public static boolean isVideo(String name) {
        String n = name.toLowerCase();
        return n.endsWith(".mp4") || n.endsWith(".3gp") || n.endsWith(".avi")
                || n.endsWith(".mkv") || n.endsWith(".rm");
    }

    /** 列出目录:返回 String[]{名称, URL, "1"=目录/"0"=文件} */
    public static Vector list(String dirUrl) {
        Vector out = new Vector();
        FileConnection fc = null;
        try {
            fc = (FileConnection) Connector.open(dirUrl);
            if (!fc.exists() || !fc.isDirectory()) {
                return out;
            }
            Enumeration en = fc.list(null, false);
            while (en != null && en.hasMoreElements()) {
                String name = (String) en.nextElement();
                if (name == null || name.length() == 0 || ".".equals(name) || "..".equals(name)) {
                    continue;
                }
                String url = dirUrl + (dirUrl.endsWith("/") ? "" : "/") + name;
                boolean dir = false;
                FileConnection sub = null;
                try {
                    sub = (FileConnection) Connector.open(url);
                    dir = sub.isDirectory();
                } catch (Exception e) {
                    dir = false;
                } finally {
                    close(sub);
                }
                // 目前只做图片发送;视频没有发送链路,不列出来避免选了之后失败。
                if (dir || isImage(name)) {
                    out.addElement(new String[] { name, url, dir ? "1" : "0" });
                }
            }
        } catch (Exception e) {
            // 无权限或目录不存在
        } finally {
            close(fc);
        }
        for (int i = 0; i < out.size(); i++) {
            for (int j = i + 1; j < out.size(); j++) {
                String[] a = (String[]) out.elementAt(i);
                String[] b = (String[]) out.elementAt(j);
                boolean swap;
                if (!a[2].equals(b[2])) {
                    swap = a[2].equals("0");
                } else {
                    swap = a[0].compareTo(b[0]) > 0;
                }
                if (swap) {
                    out.setElementAt(b, i);
                    out.setElementAt(a, j);
                }
            }
        }
        return out;
    }

    /** 读文件全部字节;超过 maxLen 返回 null */
    public static byte[] read(String url, int maxLen) {
        FileConnection fc = null;
        InputStream in = null;
        try {
            fc = (FileConnection) Connector.open(url);
            if (!fc.exists() || fc.isDirectory()) {
                return null;
            }
            long sz = fc.fileSize();
            if (sz <= 0 || sz > maxLen) {
                return null;
            }
            byte[] buf = new byte[(int) sz];
            in = fc.openInputStream();
            int off = 0;
            while (off < buf.length) {
                int r = in.read(buf, off, buf.length - off);
                if (r <= 0) {
                    break;
                }
                off += r;
            }
            if (off == 0) {
                return null;
            }
            if (off < buf.length) {
                byte[] t = new byte[off];
                System.arraycopy(buf, 0, t, 0, off);
                return t;
            }
            return buf;
        } catch (Exception e) {
            return null;
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (Exception ignored) {
                }
            }
            close(fc);
        }
    }

    /** 把本地临时媒体流式复制到持久目录(视频 Videos / 音频 Music);成功返回保存路径 */
    public static String copyToSaved(String sourceUrl, String ext, boolean video) {
        if (sourceUrl == null) {
            return null;
        }
        String[] dirs = video
                ? new String[] { "file:///C:/Videos/", "file:///E:/Videos/", "file:///C:/Data/Videos/", "file:///C:/",
                        "file:///c:/Videos/", "file:///e:/Videos/", "file:///c:/" }
                : new String[] { "file:///C:/Music/", "file:///E:/Music/", "file:///C:/Data/Music/", "file:///C:/",
                        "file:///c:/Music/", "file:///e:/Music/", "file:///c:/" };
        for (int i = 0; i < dirs.length; i++) {
            String saved = copyToDir(sourceUrl, dirs[i], ext);
            if (saved != null) {
                return saved;
            }
        }
        return null;
    }

    private static String copyToDir(String sourceUrl, String dir, String ext) {
        FileConnection src = null;
        InputStream in = null;
        FileConnection dst = null;
        OutputStream out = null;
        try {
            src = (FileConnection) Connector.open(sourceUrl);
            if (!src.exists() || src.isDirectory()) {
                return null;
            }
            FileConnection d = (FileConnection) Connector.open(dir);
            if (!d.exists()) {
                d.mkdir();
            }
            d.close();
            String name = "j2qq_" + System.currentTimeMillis() + "." + ext;
            String url = dir + name;
            dst = (FileConnection) Connector.open(url);
            if (!dst.exists()) {
                dst.create();
            }
            in = src.openInputStream();
            out = dst.openOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf, 0, buf.length)) > 0) {
                out.write(buf, 0, n);
            }
            out.flush();
            return url;
        } catch (Exception e) {
            return null;
        } finally {
            if (in != null) {
                try { in.close(); } catch (Exception ignored) {}
            }
            if (out != null) {
                try { out.close(); } catch (Exception ignored) {}
            }
            close(src);
            close(dst);
        }
    }

    /** 保存图片到手机;成功返回 URL,失败 null */
    public static String saveImage(byte[] data, String ext) {
        String[] dirs = { "file:///C:/Images/", "file:///E:/Images/", "file:///C:/Data/Images/" };
        for (int i = 0; i < dirs.length; i++) {
            String saved = saveTo(dirs[i], data, ext);
            if (saved != null) {
                return saved;
            }
        }
        return saveTo("file:///C:/", data, ext);
    }

    private static String saveTo(String dir, byte[] data, String ext) {
        FileConnection fc = null;
        OutputStream out = null;
        try {
            FileConnection d = (FileConnection) Connector.open(dir);
            if (!d.exists()) {
                d.mkdir();
            }
            d.close();
            String name = "j2qq_" + System.currentTimeMillis() + "." + ext;
            String url = dir + name;
            fc = (FileConnection) Connector.open(url);
            if (!fc.exists()) {
                fc.create();
            }
            out = fc.openOutputStream();
            out.write(data);
            out.flush();
            return url;
        } catch (Exception e) {
            return null;
        } finally {
            if (out != null) {
                try {
                    out.close();
                } catch (Exception ignored) {
                }
            }
            close(fc);
        }
    }
}
