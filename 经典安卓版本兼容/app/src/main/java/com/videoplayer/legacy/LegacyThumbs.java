package com.videoplayer.legacy;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.FileWriter;
import java.security.MessageDigest;

/**
 * 经典版缩略图/时长：内存由调用方缓存，这里再做磁盘缓存（cacheDir/thumbs/<md5>.jpg + .meta），
 * 第二次启动直接读文件，不再每次都用 MediaMetadataRetriever 截帧。
 * 仅 Android 2.3.3（API 10）+ 调用（MediaMetadataRetriever 起点），老系统不会加载该类。
 */
public class LegacyThumbs {

    public static class Info {
        public Bitmap thumb;
        public long durationMs;
    }

    public static Info load(Context ctx, String key, boolean isUri) {
        Info info = new Info();
        File dir = new File(ctx.getCacheDir(), "thumbs");
        String hash = md5(key);
        File jpg = new File(dir, hash + ".jpg");
        File meta = new File(dir, hash + ".meta");

        // 磁盘缓存命中：直接返回（第二次启动秒出）
        if (meta.exists()) {
            try {
                BufferedReader r = new BufferedReader(new FileReader(meta));
                String line = r.readLine();
                r.close();
                if (line != null) info.durationMs = Long.parseLong(line.trim());
            } catch (Exception e) {
            }
            if (jpg.exists()) {
                try {
                    info.thumb = BitmapFactory.decodeFile(jpg.getAbsolutePath());
                } catch (Throwable t) {
                }
            }
            return info;
        }

        // 未命中：截帧 + 时长，成功才落盘（失败不缓存，下次还能重试）
        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try {
            if (isUri) {
                retriever.setDataSource(ctx, Uri.parse(key));
            } else {
                retriever.setDataSource(key);
            }
            try {
                String d = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
                if (d != null) info.durationMs = Long.parseLong(d);
            } catch (Exception e) {
            }
            Bitmap b = retriever.getFrameAtTime(-1, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
            if (b == null) b = retriever.getFrameAtTime(0);
            if (b != null) info.thumb = scale(b, 240);
        } catch (Throwable t) {
        } finally {
            try {
                retriever.release();
            } catch (Throwable t) {
            }
        }
        if (info.thumb != null || info.durationMs > 0) {
            try {
                if (!dir.exists()) dir.mkdirs();
                if (info.thumb != null) {
                    FileOutputStream out = new FileOutputStream(jpg);
                    info.thumb.compress(Bitmap.CompressFormat.JPEG, 85, out);
                    out.close();
                }
                FileWriter w = new FileWriter(meta);
                w.write("" + info.durationMs);
                w.close();
            } catch (Exception e) {
            }
        }
        return info;
    }

    private static String md5(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] d = md.digest(s.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < d.length; i++) {
                String h = Integer.toHexString((d[i] & 0xFF) | 0x100).substring(1);
                sb.append(h);
            }
            return sb.toString();
        } catch (Exception e) {
            return "" + s.hashCode();
        }
    }

    private static Bitmap scale(Bitmap src, int targetW) {
        if (src.getWidth() <= targetW) return src;
        int h = Math.max(1, src.getHeight() * targetW / src.getWidth());
        Bitmap s = Bitmap.createScaledBitmap(src, targetW, h, true);
        if (s != src) src.recycle();
        return s;
    }
}
