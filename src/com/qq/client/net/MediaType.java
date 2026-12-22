package com.qq.client.net;

import java.io.InputStream;

import javax.microedition.io.Connector;
import javax.microedition.io.file.FileConnection;

/**
 * 媒体格式识别:优先文件魔数,其次 URL/文件名后缀。
 * 只返回能交给 MMAPI 的 content type;SILK 等未知/不支持格式返回 null。
 */
public final class MediaType {

    private MediaType() {
    }

    public static String sniffFile(String fileUrl, boolean videoHint) {
        FileConnection fc = null;
        InputStream in = null;
        try {
            fc = (FileConnection) Connector.open(fileUrl);
            if (!fc.exists() || fc.isDirectory()) {
                return null;
            }
            in = fc.openInputStream();
            byte[] head = new byte[32];
            int off = 0;
            while (off < head.length) {
                int n = in.read(head, off, head.length - off);
                if (n <= 0) {
                    break;
                }
                off += n;
            }
            String type = sniffBytes(head, off, videoHint);
            if (type != null) {
                return type;
            }
        } catch (Throwable ignored) {
        } finally {
            if (in != null) {
                try { in.close(); } catch (Throwable ignored) {}
            }
            if (fc != null) {
                try { fc.close(); } catch (Throwable ignored) {}
            }
        }
        return sniffName(fileUrl, videoHint);
    }

    public static String sniffBytes(byte[] b, int n, boolean videoHint) {
        if (b == null || n <= 0) {
            return null;
        }
        String voice = VoicePlayer.sniffContentType(shortBytes(b, n));
        if (voice != null) {
            return voice;
        }
        if (n >= 12 && b[4] == 'f' && b[5] == 't' && b[6] == 'y' && b[7] == 'p') {
            String brand = ascii(b, 8, 4);
            if (brand.startsWith("3gp") || brand.startsWith("3g2")) {
                return "video/3gpp";
            }
            if (brand.startsWith("M4A")) {
                return "audio/mp4";
            }
            return videoHint ? "video/mp4" : "video/mp4";
        }
        if (n >= 4 && (b[0] & 0xFF) == 0x1A && (b[1] & 0xFF) == 0x45
                && (b[2] & 0xFF) == 0xDF && (b[3] & 0xFF) == 0xA3) {
            return videoHint ? "video/webm" : "audio/webm";
        }
        if (n >= 12 && b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F') {
            String fourcc = ascii(b, 8, 4);
            if ("AVI ".equals(fourcc) || "AVI".equals(fourcc.substring(0, Math.min(3, fourcc.length())))) {
                return "video/x-msvideo";
            }
        }
        if (n >= 4 && b[0] == 'O' && b[1] == 'g' && b[2] == 'g' && b[3] == 'S') {
            return videoHint ? "video/ogg" : "audio/ogg";
        }
        if (n >= 4 && b[0] == 'f' && b[1] == 'L' && b[2] == 'a' && b[3] == 'C') {
            return "audio/flac";
        }
        if (n >= 4 && b[0] == 'M' && b[1] == 'T' && b[2] == 'h' && b[3] == 'd') {
            return "audio/midi";
        }
        if (n >= 2 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xF6) == 0xF0) {
            return "audio/aac";
        }
        return null;
    }

    private static byte[] shortBytes(byte[] b, int n) {
        if (n == b.length) {
            return b;
        }
        byte[] r = new byte[n];
        System.arraycopy(b, 0, r, 0, n);
        return r;
    }

    private static String ascii(byte[] b, int off, int len) {
        StringBuffer sb = new StringBuffer(len);
        for (int i = 0; i < len && off + i < b.length; i++) {
            sb.append((char) (b[off + i] & 0xFF));
        }
        return sb.toString();
    }

    public static String sniffName(String urlOrName, boolean videoHint) {
        if (urlOrName == null) {
            return null;
        }
        String s = urlOrName.toLowerCase();
        int q = s.indexOf('?');
        if (q >= 0) {
            s = s.substring(0, q);
        }
        int h = s.indexOf('#');
        if (h >= 0) {
            s = s.substring(0, h);
        }
        if (s.endsWith(".3gp") || s.endsWith(".3g2")) {
            return "video/3gpp";
        }
        if (s.endsWith(".mp4")) {
            return videoHint ? "video/mp4" : "audio/mp4";
        }
        if (s.endsWith(".webm")) {
            return videoHint ? "video/webm" : "audio/webm";
        }
        if (s.endsWith(".avi")) {
            return "video/x-msvideo";
        }
        if (s.endsWith(".mkv")) {
            return "video/x-matroska";
        }
        if (s.endsWith(".mp3")) {
            return "audio/mpeg";
        }
        if (s.endsWith(".wav")) {
            return "audio/x-wav";
        }
        if (s.endsWith(".amr")) {
            return "audio/amr";
        }
        if (s.endsWith(".aac")) {
            return "audio/aac";
        }
        if (s.endsWith(".m4a")) {
            return "audio/mp4";
        }
        if (s.endsWith(".ogg") || s.endsWith(".oga")) {
            return "audio/ogg";
        }
        if (s.endsWith(".flac")) {
            return "audio/flac";
        }
        if (s.endsWith(".mid") || s.endsWith(".midi")) {
            return "audio/midi";
        }
        return null;
    }
}
