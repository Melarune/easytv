package com.fongmi.android.tv.utils;

import static android.widget.ImageView.ScaleType.CENTER_CROP;
import static android.widget.ImageView.ScaleType.FIT_CENTER;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.text.TextUtils;
import android.view.View;
import android.widget.ImageView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.bumptech.glide.Glide;
import com.bumptech.glide.RequestBuilder;
import com.bumptech.glide.load.DataSource;
import com.bumptech.glide.load.engine.GlideException;
import com.bumptech.glide.load.model.GlideUrl;
import com.bumptech.glide.load.model.LazyHeaders;
import com.bumptech.glide.request.RequestListener;
import com.bumptech.glide.request.target.Target;
import com.bumptech.glide.request.transition.Transition;
import com.fongmi.android.tv.core.ConfigHooks;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.impl.CustomTarget;
import com.fongmi.android.tv.core.AppContext;
import com.github.catvod.utils.Json;
import com.google.common.net.HttpHeaders;

import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

import jahirfiquitiva.libs.textdrawable.TextDrawable;

public class ImgUtil {

    private static final long FAILED_TTL_MS = 30_000L;
    private static final Map<String, Long> failed = new ConcurrentHashMap<>();
    private static final Map<ImageView, Target<?>> logoTargets = new WeakHashMap<>();

    public static void logo(ImageView view) {
        logo(view, ConfigHooks.configLogo());
    }

    public static void logo(ImageView view, String logo) {
        try {
            Glide.with(view).load(UrlUtil.convert(logo)).circleCrop().override(Target.SIZE_ORIGINAL, Target.SIZE_ORIGINAL).error(R.drawable.ic_logo).into(view);
        } catch (Throwable e) {
            e.printStackTrace();
        }
    }

    public static void load(String url, CustomTarget<Bitmap> target) {
        try {
            Glide.with(AppContext.current().context()).asBitmap().load(getUrl(url)).override(ResUtil.dp2px(96), ResUtil.dp2px(96)).error(R.drawable.artwork).into(target);
        } catch (Throwable e) {
            e.printStackTrace();
        }
    }

    public static void load(Context context, String url, CustomTarget<Drawable> target) {
        try {
            Glide.with(context).load(getUrl(url)).override(ResUtil.getScreenWidth(), ResUtil.getScreenHeight()).error(R.drawable.artwork).into(target);
        } catch (Throwable e) {
            e.printStackTrace();
        }
    }

    public static void load(Context context, String url, int width, int height, CustomTarget<Drawable> target) {
        try {
            Glide.with(context).load(getUrl(url)).override(width, height).error(R.drawable.artwork).into(target);
        } catch (Throwable e) {
            e.printStackTrace();
        }
    }

    public static void preload(Context context, String url) {
        if (TextUtils.isEmpty(url)) return;
        try {
            Glide.with(context).load(getUrl(url)).override(ResUtil.getScreenWidth(), ResUtil.getScreenHeight()).preload();
        } catch (Throwable e) {
            e.printStackTrace();
        }
    }

    public static void clear(ImageView view) {
        try {
            view.setImageDrawable(null);
            Glide.with(view).clear(view);
        } catch (Throwable e) {
            e.printStackTrace();
        }
    }

    public static void load(String text, String url, ImageView view) {
        load(text, url, view, true);
    }

    public static void load(String text, String url, ImageView view, boolean vod) {
        load(text, url, view, vod, 0, 0);
    }

    public static void load(String text, String url, ImageView view, int width, int height) {
        load(text, url, view, true, width, height);
    }

    public static void load(String text, String url, ImageView view, boolean vod, int width, int height) {
        load(text, url, "", view, vod, width, height);
    }

    public static void load(String text, String url, String fallbackUrl, ImageView view, boolean vod, int width, int height) {
        view.setScaleType(vod ? CENTER_CROP : FIT_CENTER);
        String fallback = TextUtils.equals(url, fallbackUrl) ? "" : fallbackUrl;
        if (!vod) view.setVisibility(TextUtils.isEmpty(url) && TextUtils.isEmpty(fallback) ? View.GONE : View.VISIBLE);
        if (TextUtils.isEmpty(url) || isFailed(url)) {
            if (!TextUtils.isEmpty(fallback) && !isFailed(fallback)) load(text, fallback, view, vod, width, height);
            else showTextDrawable(text, view, vod);
        } else try {
            RequestBuilder<Drawable> builder = Glide.with(view).load(getUrl(url));
            if (!TextUtils.isEmpty(fallback) && !isFailed(fallback)) {
                builder.listener(getFallbackListener(text, url, fallback, view, vod, width, height));
            } else {
                builder.listener(getListener(text, url, view, vod));
            }
            if (width > 0 && height > 0) builder.override(width, height);
            if (vod) builder.centerCrop().into(view);
            else builder.fitCenter().into(view);
        } catch (Throwable e) {
            e.printStackTrace();
            showTextDrawable(text, view, vod);
        }
    }

    public static Object getUrl(String url) {
        String param = null;
        url = UrlUtil.convert(url);
        if (url.startsWith("data:")) return url;
        boolean hasReferer = false;
        LazyHeaders.Builder builder = new LazyHeaders.Builder();
        if (url.contains("@Headers=")) hasReferer |= addHeader(builder, param = url.split("@Headers=")[1].split("@")[0]);
        if (url.contains("@Cookie=")) builder.addHeader(HttpHeaders.COOKIE, param = url.split("@Cookie=")[1].split("@")[0]);
        if (url.contains("@Referer=")) {
            builder.addHeader(HttpHeaders.REFERER, param = url.split("@Referer=")[1].split("@")[0]);
            hasReferer = true;
        }
        if (url.contains("@User-Agent=")) builder.addHeader(HttpHeaders.USER_AGENT, param = url.split("@User-Agent=")[1].split("@")[0]);
        url = param == null ? url : url.split("@")[0];
        String referer = ImageHeaderPolicy.doubanImageReferer(url, hasReferer);
        if (!TextUtils.isEmpty(referer)) builder.addHeader(HttpHeaders.REFERER, referer);
        return TextUtils.isEmpty(url) ? null : new GlideUrl(url, builder.build());
    }

    private static boolean addHeader(LazyHeaders.Builder builder, String header) {
        boolean hasReferer = false;
        Map<String, String> map = Json.toMap(Json.parse(header));
        for (Map.Entry<String, String> entry : map.entrySet()) {
            String key = UrlUtil.fixHeader(entry.getKey());
            if (ImageHeaderPolicy.isReferer(key)) hasReferer = true;
            builder.addHeader(key, entry.getValue());
        }
        return hasReferer;
    }

    private static Drawable getTextDrawable(String text, boolean vod) {
        TextDrawable.Builder builder = new TextDrawable.Builder();
        text = TextUtils.isEmpty(text) ? "！" : text.substring(0, 1);
        if (vod) builder.buildRect(text, ColorGenerator.get400(text));
        return builder.buildRoundRect(text, ColorGenerator.get400(text), ResUtil.dp2px(4));
    }

    private static void showTextDrawable(String text, ImageView view, boolean vod) {
        showTextDrawable(text, view, vod, true);
    }

    private static void showTextDrawable(String text, ImageView view, boolean vod, boolean clear) {
        try {
            if (clear) Glide.with(view).clear(view);
        } catch (Throwable e) {
            e.printStackTrace();
        }
        view.setImageDrawable(getTextDrawable(text, vod));
    }

    private static boolean isFailed(String url) {
        if (TextUtils.isEmpty(url)) return true;
        Long at = failed.get(url);
        if (at == null) return false;
        if (System.currentTimeMillis() - at > FAILED_TTL_MS) {
            failed.remove(url, at);
            return false;
        }
        return true;
    }

    private static void markFailed(String url) {
        if (!TextUtils.isEmpty(url)) failed.put(url, System.currentTimeMillis());
    }

    private static void clearFailed(String url) {
        if (!TextUtils.isEmpty(url)) failed.remove(url);
    }

    /** 取消/请求被新焦点顶掉不属于资源损坏：不能记入失败集合，也不能触发占位图。 */
    public static boolean isCancelled(Throwable error) {
        int depth = 0;
        while (error != null && depth++ < 10) {
            if (error instanceof java.util.concurrent.CancellationException) return true;
            String cls = error.getClass().getName();
            if (cls.contains("StreamResetException") || cls.contains("Canceled")) return true;
            String message = error.getMessage();
            if (message != null) {
                String upper = message.toUpperCase(Locale.ROOT);
                if (upper.contains("CANCELED") || upper.contains("CANCELLED")
                        || upper.contains("STREAM WAS RESET") || upper.contains("CANCEL")) return true;
            }
            error = error.getCause();
        }
        return false;
    }

    /**
     * 全屏背景/海报等大图专用加载：不做文字占位，失败回调交给调用方降级（如首页方案1、详情海报铺底），
     * 取消请求时静默忽略，自动线路可切换到下一张同档位图片。
     */
    public static void loadCrisp(String url, ImageView view, @Nullable Runnable onSuccess, @Nullable Runnable onFail) {
        loadCrispInternal(url, view, true, onSuccess, onFail, 0);
    }

    private static void loadCrispInternal(String url, ImageView view, boolean crop, @Nullable Runnable onSuccess, @Nullable Runnable onFail, int retry) {
        if (view == null) return;
        if (TextUtils.isEmpty(url)) {
            if (onFail != null) onFail.run();
            return;
        }
        view.setScaleType(crop ? CENTER_CROP : FIT_CENTER);
        try {
            RequestBuilder<Drawable> builder = Glide.with(view).load(getUrl(url));
            if (crop) builder.centerCrop();
            builder.listener(new RequestListener<>() {
                @Override
                public boolean onLoadFailed(@Nullable GlideException e, Object model, @NonNull Target<Drawable> target, boolean isFirstResource) {
                    if (isCancelled(e)) return true;
                    TmdbProxy.RouteSelector.failure(TmdbProxy.RouteSelector.Kind.IMAGE, TmdbProxy.routeForImageUrl(url));
                    String autoFallback = retry < 2 ? TmdbProxy.nextAutoImageUrl(url) : "";
                    if (!TextUtils.isEmpty(autoFallback) && !TextUtils.equals(autoFallback, url)) {
                        loadCrispInternal(autoFallback, view, crop, onSuccess, onFail, retry + 1);
                    } else if (onFail != null) {
                        onFail.run();
                    }
                    return true;
                }

                @Override
                public boolean onResourceReady(Drawable resource, Object model, Target<Drawable> target, DataSource dataSource, boolean isFirstResource) {
                    clearFailed(url);
                    TmdbProxy.RouteSelector.success(TmdbProxy.RouteSelector.Kind.IMAGE, TmdbProxy.routeForImageUrl(url), 0);
                    if (onSuccess != null) onSuccess.run();
                    return false;
                }
            });
            builder.into(view);
        } catch (Throwable e) {
            if (onFail != null) onFail.run();
        }
    }

    /**
     * TMDB 标题 PNG 专用加载：按原比例解码并以透明位图设置到 ImageView，不裁剪、不拉伸、不做文字占位。
     * 由调用方在失败时回退为剧名文本。
     */
    public static void loadLogo(String url, ImageView view, @Nullable Runnable onSuccess, @Nullable Runnable onFail) {
        loadLogoInternal(url, view, onSuccess, onFail, 0);
    }

    private static void loadLogoInternal(String url, ImageView view, @Nullable Runnable onSuccess, @Nullable Runnable onFail, int retry) {
        if (view == null) return;
        cancelLogo(view);
        if (TextUtils.isEmpty(url) || isFailed(url)) {
            if (onFail != null) onFail.run();
            return;
        }
        try {
            final Target<Bitmap> target = new com.bumptech.glide.request.target.CustomTarget<Bitmap>() {
                @Override
                public void onResourceReady(@NonNull Bitmap resource, @Nullable Transition<? super Bitmap> transition) {
                    if (!isCurrentLogo(view, this)) return;
                    clearFailed(url);
                    TmdbProxy.RouteSelector.success(TmdbProxy.RouteSelector.Kind.IMAGE, TmdbProxy.routeForImageUrl(url), 0);
                    view.setImageBitmap(resource);
                    if (onSuccess != null) onSuccess.run();
                }

                @Override
                public void onLoadCleared(@Nullable Drawable placeholder) {
                }

                @Override
                public void onLoadFailed(@Nullable Drawable errorDrawable) {
                    if (!isCurrentLogo(view, this)) return;
                    TmdbProxy.RouteSelector.failure(TmdbProxy.RouteSelector.Kind.IMAGE, TmdbProxy.routeForImageUrl(url));
                    String autoFallback = retry < 2 ? TmdbProxy.nextAutoImageUrl(url) : "";
                    if (!TextUtils.isEmpty(autoFallback) && !TextUtils.equals(autoFallback, url)) {
                        loadLogoInternal(autoFallback, view, onSuccess, onFail, retry + 1);
                    } else if (onFail != null) {
                        onFail.run();
                    }
                }
            };
            synchronized (logoTargets) {
                logoTargets.put(view, target);
            }
            // 按原图解码：标题 PNG 长宽比差异很大，按固定框居中裁切会放大到超宽位图，
            // 在部分设备上超出可绘制纹理尺寸导致整张图不显示；缩放交给 ImageView 的 fitStart。
            Glide.with(view).asBitmap().load(getUrl(url)).into(target);
        } catch (Throwable e) {
            if (onFail != null) onFail.run();
        }
    }

    public static void cancelLogo(ImageView view) {
        if (view == null) return;
        Target<?> target;
        synchronized (logoTargets) {
            target = logoTargets.remove(view);
        }
        if (target != null) {
            try {
                Glide.with(view).clear(target);
            } catch (Throwable ignored) {
            }
        }
    }

    private static boolean isCurrentLogo(ImageView view, Target<?> target) {
        synchronized (logoTargets) {
            return logoTargets.get(view) == target;
        }
    }

    private static RequestListener<Drawable> getFallbackListener(String text, String url, String fallback, ImageView view, boolean vod, int width, int height) {
        return new RequestListener<>() {
            @Override
            public boolean onLoadFailed(@Nullable GlideException e, Object model, @NonNull Target<Drawable> target, boolean isFirstResource) {
                if (isCancelled(e)) return true;
                markFailed(url);
                TmdbProxy.RouteSelector.failure(TmdbProxy.RouteSelector.Kind.IMAGE, TmdbProxy.routeForImageUrl(url));
                String autoFallback = TmdbProxy.nextAutoImageUrl(url);
                if (!TextUtils.isEmpty(autoFallback) && !isFailed(autoFallback)) load(text, autoFallback, view, vod, width, height);
                else if (!TextUtils.isEmpty(fallback) && !isFailed(fallback)) load(text, fallback, view, vod, width, height);
                else showTextDrawable(text, view, vod, false);
                return true;
            }

            @Override
            public boolean onResourceReady(Drawable resource, Object model, Target<Drawable> target, DataSource dataSource, boolean isFirstResource) {
                clearFailed(url);
                TmdbProxy.RouteSelector.success(TmdbProxy.RouteSelector.Kind.IMAGE, TmdbProxy.routeForImageUrl(url), 0);
                return false;
            }
        };
    }

    private static RequestListener<Drawable> getListener(String text, String url, ImageView view, boolean vod) {
        return new RequestListener<>() {
            @Override
            public boolean onLoadFailed(@Nullable GlideException e, Object model, @NonNull Target<Drawable> target, boolean isFirstResource) {
                if (isCancelled(e)) return true;
                markFailed(url);
                TmdbProxy.RouteSelector.failure(TmdbProxy.RouteSelector.Kind.IMAGE, TmdbProxy.routeForImageUrl(url));
                String autoFallback = TmdbProxy.nextAutoImageUrl(url);
                if (!TextUtils.isEmpty(autoFallback) && !isFailed(autoFallback)) {
                    load(text, autoFallback, view, vod, 0, 0);
                } else {
                    showTextDrawable(text, view, vod, false);
                }
                return true;
            }

            @Override
            public boolean onResourceReady(Drawable resource, Object model, Target<Drawable> target, DataSource dataSource, boolean isFirstResource) {
                clearFailed(url);
                TmdbProxy.RouteSelector.success(TmdbProxy.RouteSelector.Kind.IMAGE, TmdbProxy.routeForImageUrl(url), 0);
                return false;
            }
        };
    }
}
