package com.fongmi.android.tv.utils;

import android.graphics.Bitmap;

import androidx.annotation.NonNull;

import com.bumptech.glide.load.engine.bitmap_recycle.BitmapPool;
import com.bumptech.glide.load.resource.bitmap.BitmapTransformation;

import java.security.MessageDigest;

/**
 * TV 首页 Hero 海报降级：把卡片海报下采样后做可分离盒式模糊并压暗，
 * 作为氛围背景使用，避免竖版/低分辨率海报被全屏放大后失真。
 */
public class HeroPosterBlurTransformation extends BitmapTransformation {

    private static final String ID = "com.fongmi.android.tv.utils.HeroPosterBlurTransformation.v1";
    private static final int SAMPLE_SIZE = 96;
    private static final int BLUR_RADIUS = 14;
    private static final float DIM = 0.72f;

    @Override
    protected Bitmap transform(@NonNull BitmapPool pool, @NonNull Bitmap toTransform, int outWidth, int outHeight) {
        int width = toTransform.getWidth();
        int height = toTransform.getHeight();
        if (width <= 0 || height <= 0) return toTransform;
        float scale = (float) SAMPLE_SIZE / Math.max(width, height);
        int w = Math.max(1, Math.round(width * scale));
        int h = Math.max(1, Math.round(height * scale));
        Bitmap small = Bitmap.createScaledBitmap(toTransform, w, h, true);
        Bitmap blurred = blur(small);
        if (blurred != small) small.recycle();
        return blurred;
    }

    private static Bitmap blur(Bitmap src) {
        int w = src.getWidth();
        int h = src.getHeight();
        int r = Math.min(BLUR_RADIUS, Math.max(1, Math.min(w, h) / 3));
        int[] pixels = new int[w * h];
        int[] temp = new int[w * h];
        src.getPixels(pixels, 0, w, 0, 0, w, h);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int a = 0, red = 0, green = 0, blue = 0, count = 0;
                for (int dx = -r; dx <= r; dx++) {
                    int sx = Math.min(w - 1, Math.max(0, x + dx));
                    int p = pixels[y * w + sx];
                    a += p >>> 24;
                    red += p & 0xff;
                    green += (p >> 8) & 0xff;
                    blue += (p >> 16) & 0xff;
                    count++;
                }
                temp[y * w + x] = clamp(a / count) << 24 | clamp(blue / count) << 16
                        | clamp(green / count) << 8 | clamp(red / count);
            }
        }
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int a = 0, red = 0, green = 0, blue = 0, count = 0;
                for (int dy = -r; dy <= r; dy++) {
                    int sy = Math.min(h - 1, Math.max(0, y + dy));
                    int p = temp[sy * w + x];
                    a += p >>> 24;
                    red += p & 0xff;
                    green += (p >> 8) & 0xff;
                    blue += (p >> 16) & 0xff;
                    count++;
                }
                pixels[y * w + x] = clamp(a / count) << 24
                        | clamp((int) (blue / count * DIM)) << 16
                        | clamp((int) (green / count * DIM)) << 8
                        | clamp((int) (red / count * DIM));
            }
        }
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        out.setPixels(pixels, 0, w, 0, 0, w, h);
        return out;
    }

    private static int clamp(int value) {
        return Math.max(0, Math.min(255, value));
    }

    @Override
    public void updateDiskCacheKey(@NonNull MessageDigest messageDigest) {
        messageDigest.update(ID.getBytes(CHARSET));
    }
}
