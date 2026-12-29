package com.fongmi.android.tv.service;

import android.text.TextUtils;

import com.fongmi.android.tv.bean.TmdbConfig;
import com.fongmi.android.tv.bean.TmdbItem;
import com.fongmi.android.tv.bean.TmdbSourceDetail;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.utils.TmdbImageSelector;
import com.fongmi.android.tv.utils.TmdbLanguagePolicy;
import com.fongmi.android.tv.utils.TmdbProxy;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.Locale;

/**
 * TV 首页/详情页的 TMDB 视觉素材解析：原画横版剧照、中文标题 PNG logo、TMDB 简介。
 *
 * <p>站点内嵌的 TMDB 详情与按标题异步匹配的结果都可以走这里；匹配不到时返回空字段，
 * 由调用方回退到「模糊竖版海报 + 右上卡片」与站点文案。</p>
 */
public final class TmdbHeroArtwork {

    public static final class Info {
        public String backdropUrl = "";
        public String logoUrl = "";
        public String overview = "";
        public double rating = 0.0;

        public boolean isEmpty() {
            return TextUtils.isEmpty(backdropUrl) && TextUtils.isEmpty(logoUrl)
                    && TextUtils.isEmpty(overview) && rating <= 0.0;
        }
    }

    private TmdbHeroArtwork() {
    }

    public static Info fromEmbedded(TmdbSourceDetail detail, TmdbConfig config) {
        Info info = new Info();
        if (detail == null) return info;
        info.backdropUrl = originalBackdrop(detail.backdropPath(), config);
        info.logoUrl = logoUrl(detail.images(), config);
        info.overview = cleanOverview(detail.overview());
        info.rating = detail.voteAverage();
        return info;
    }

    /** 按标题异步匹配并补全详情（原画剧照、标题 logo、中文简介）。 */
    public static Info resolve(TmdbService service, TmdbConfig config, String name, Vod vod) {
        Info info = new Info();
        if (service == null || config == null || TextUtils.isEmpty(name)) return info;
        TmdbItem match = new TmdbMatcher(service, config).searchAndMatch(name, vod);
        if (match == null) return info;
        info.backdropUrl = originalUrl(match.getBackdropUrl());
        info.overview = cleanOverview(match.getOverview());
        info.rating = match.getDoubanRating() > 0 ? match.getDoubanRating()
                : match.getTmdbRating() > 0 ? match.getTmdbRating() : match.getRating();
        try {
            JsonObject detail = service.detail(match, config, false);
            if (detail != null) {
                String backdropPath = string(detail, "backdrop_path");
                if (TextUtils.isEmpty(backdropPath)) backdropPath = bestBackdropPath(detail);
                String backdrop = originalBackdrop(backdropPath, config);
                if (!TextUtils.isEmpty(backdrop)) info.backdropUrl = backdrop;
                JsonObject images = detail.has("images") && detail.get("images").isJsonObject()
                        ? detail.getAsJsonObject("images") : null;
                String logo = logoUrl(images, config);
                if (!TextUtils.isEmpty(logo)) info.logoUrl = logo;
                String overview = cleanOverview(string(detail, "overview"));
                if (!TextUtils.isEmpty(overview)) info.overview = overview;
                double vote = number(detail, "vote_average");
                if (vote > 0 && info.rating <= 0) info.rating = vote;
            }
        } catch (Throwable ignored) {
            // 详情补全失败时保留搜索结果的剧照/简介，不影响首页/详情页降级。
        }
        return info;
    }

    public static String originalBackdrop(String path, TmdbConfig config) {
        if (TextUtils.isEmpty(path) || config == null) return "";
        String url = TmdbProxy.imageUrl(config.getBackdropBase(), path);
        return originalUrl(url);
    }

    public static String originalUrl(String url) {
        if (TextUtils.isEmpty(url)) return "";
        return TmdbImageSelector.originalUrl(url);
    }

    public static String logoUrl(TmdbSourceDetail detail, TmdbConfig config) {
        return detail == null ? "" : logoUrl(detail.images(), config);
    }

    /** 从 TMDB images.logos 中挑选中文（其次无字、再英文）透明 PNG 标题图，优先原画档位。 */
    public static String logoUrl(JsonObject images, TmdbConfig config) {
        if (images == null || config == null) return "";
        JsonArray logos = array(images, "logos");
        if (logos == null || logos.size() == 0) return "";
        String desired = desiredLanguage(config);
        String bestPath = "";
        int bestTier = -1;
        double bestVote = -1;
        long bestPixels = -1;
        for (JsonElement element : logos) {
            if (!element.isJsonObject()) continue;
            JsonObject object = element.getAsJsonObject();
            String path = string(object, "file_path");
            if (isSvg(path) || !isPng(path)) continue;
            String iso = string(object, "iso_639_1").toLowerCase(Locale.ROOT);
            int tier;
            if (TextUtils.isEmpty(iso)) tier = 2;
            else if (iso.equals(desired) || iso.startsWith(desired + "-")) tier = 3;
            else if (iso.equals("en")) tier = 1;
            else tier = 0;
            if (tier == 0) continue;
            double vote = number(object, "vote_average");
            long pixels = Math.max(0, integer(object, "width")) * (long) Math.max(0, integer(object, "height"));
            boolean better = tier > bestTier
                    || (tier == bestTier && vote > bestVote)
                    || (tier == bestTier && vote == bestVote && pixels > bestPixels);
            if (better) {
                bestPath = path;
                bestTier = tier;
                bestVote = vote;
                bestPixels = pixels;
            }
        }
        if (TextUtils.isEmpty(bestPath)) return "";
        String url = TmdbProxy.imageUrl(config.getImageBase(), bestPath);
        return originalUrl(url);
    }

    public static String cleanOverview(String value) {
        if (value == null) return "";
        String text = value.replace('\u00A0', ' ').trim();
        int start = 0;
        int end = text.length();
        while (start < end && (Character.isWhitespace(text.charAt(start)) || text.charAt(start) == '\u3000')) start++;
        while (end > start && (Character.isWhitespace(text.charAt(end - 1)) || text.charAt(end - 1) == '\u3000')) end--;
        return text.substring(start, end);
    }

    private static String desiredLanguage(TmdbConfig config) {
        String language = TmdbLanguagePolicy.requestLanguage(config);
        if (TextUtils.isEmpty(language)) language = "zh";
        int dash = language.indexOf('-');
        if (dash > 0) language = language.substring(0, dash);
        return language.toLowerCase(Locale.ROOT);
    }

    private static String bestBackdropPath(JsonObject detail) {
        JsonObject images = detail.has("images") && detail.get("images").isJsonObject()
                ? detail.getAsJsonObject("images") : null;
        if (images == null) return "";
        JsonArray backdrops = array(images, "backdrops");
        if (backdrops == null) return "";
        String best = "";
        long bestPixels = -1;
        for (JsonElement element : backdrops) {
            if (!element.isJsonObject()) continue;
            JsonObject object = element.getAsJsonObject();
            int width = integer(object, "width");
            int height = integer(object, "height");
            if (width > 0 && height > 0 && width < height) continue;
            String path = string(object, "file_path");
            if (TextUtils.isEmpty(path)) continue;
            long pixels = Math.max(0, width) * (long) Math.max(0, height);
            if (pixels > bestPixels) {
                bestPixels = pixels;
                best = path;
            }
        }
        return best;
    }

    private static boolean isPng(String path) {
        return !TextUtils.isEmpty(path) && path.toLowerCase(Locale.ROOT).endsWith(".png");
    }

    private static boolean isSvg(String path) {
        return !TextUtils.isEmpty(path) && path.toLowerCase(Locale.ROOT).endsWith(".svg");
    }

    private static JsonArray array(JsonObject object, String key) {
        if (object == null || !object.has(key) || object.get(key).isJsonNull()) return null;
        JsonElement value = object.get(key);
        return value.isJsonArray() ? value.getAsJsonArray() : null;
    }

    private static String string(JsonObject object, String key) {
        try {
            if (object == null || !object.has(key) || object.get(key).isJsonNull()) return "";
            JsonElement value = object.get(key);
            return value.isJsonPrimitive() ? value.getAsString() : "";
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static int integer(JsonObject object, String key) {
        try {
            if (object == null || !object.has(key) || object.get(key).isJsonNull()) return 0;
            return object.get(key).getAsInt();
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private static double number(JsonObject object, String key) {
        try {
            if (object == null || !object.has(key) || object.get(key).isJsonNull()) return 0;
            return object.get(key).getAsDouble();
        } catch (Throwable ignored) {
            return 0;
        }
    }
}
