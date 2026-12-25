package com.videoplayer.legacy;

import android.content.Context;
import android.graphics.Bitmap;
import android.media.MediaMetadataRetriever;
import android.net.Uri;

/**
 * 经典版缩略图/时长探测：单独成类，只在 Android 2.3.3（API 10，MediaMetadataRetriever 起点）以上
 * 由调用方 guard 后才会加载，老系统类加载时就碰不到这个类。
 */
public class LegacyThumbs {

    public static class Info {
        public Bitmap thumb;
        public long durationMs;
    }

    public static Info load(Context ctx, String key, boolean isUri) {
        Info info = new Info();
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
        return info;
    }

    private static Bitmap scale(Bitmap src, int targetW) {
        if (src.getWidth() <= targetW) return src;
        int h = Math.max(1, src.getHeight() * targetW / src.getWidth());
        Bitmap s = Bitmap.createScaledBitmap(src, targetW, h, true);
        if (s != src) src.recycle();
        return s;
    }
}
