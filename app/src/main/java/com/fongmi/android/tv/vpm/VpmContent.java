/* 内容处理器分发：清单规则精确匹配后才加载模块，生成独立 ContentHost；
 * 未匹配返回 false 交回原详情流程。进度按模块/处理器/配置/站源/条目隔离。 */
package com.fongmi.android.tv.vpm;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import com.fongmi.android.tv.api.SiteApi;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Episode;
import com.fongmi.android.tv.bean.Flag;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.ui.activity.VideoActivity;
import com.fongmi.vodplus.module.content.ContentHost;
import com.fongmi.vodplus.module.content.MusicHost;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;

public final class VpmContent {

    private VpmContent() {
    }

    /** 详情页入口：vod_player/标签/MIME/后缀命中处理器则打开模块页并返回 true。 */
    public static boolean dispatch(Activity activity, String siteKey, Vod vod) {
        if (activity == null || vod == null) return false;
        Site site = VodConfig.get().getSite(siteKey);
        String labels = site.getName() + " " + vod.getTypeName() + " " + vod.getTag();
        String url = "";
        if (!vod.getFlags().isEmpty() && !vod.getFlags().get(0).getEpisodes().isEmpty())
            url = vod.getFlags().get(0).getEpisodes().get(0).getUrl();
        VpmContentRule rule = VpmContentRule.match(
                VpmHost.handlerRules(), vod.getPlayer(), labels, url, vod.getMime());
        if (rule == null) return false;
        open(activity, rule, siteKey, vod);
        return true;
    }

    /** 皮肤/模块卡片入口（openContent）：保留 vod_player/vod_extra。 */
    public static boolean dispatchCard(Activity activity, JSONObject item) {
        if (item == null) return false;
        String siteKey = item.optString("site");
        Site site = VodConfig.get().getSite(siteKey);
        VpmContentRule rule = VpmContentRule.match(VpmHost.handlerRules(),
                item.optString("vod_player"), site.getName() + " " + item.optString("type"),
                "", item.optString("vod_mime"));
        if (rule == null) return false;
        Vod vod = new Vod();
        vod.setId(item.optString("id"));
        vod.setName(item.optString("title"));
        vod.setPic(item.optString("poster"));
        vod.setPlayer(item.optString("vod_player"));
        open(activity, rule, siteKey, vod, item);
        return true;
    }

    private static void open(Activity activity, VpmContentRule rule, String siteKey, Vod vod) {
        open(activity, rule, siteKey, vod, null);
    }

    private static void open(Activity activity, VpmContentRule rule, String siteKey,
                             Vod vod, JSONObject card) {
        Intent intent = new Intent();
        intent.setClassName(activity, "com.fongmi.android.tv.ui.activity.VpmPageActivity");
        intent.putExtra("moduleId", rule.module());
        intent.putExtra("route", rule.route());
        intent.putExtra("instanceId", vod.getId());
        intent.putExtra("contentHandler", rule.id());
        intent.putExtra("contentSite", siteKey == null ? "" : siteKey);
        intent.putExtra("contentId", vod.getId());
        intent.putExtra("contentTitle", vod.getName());
        intent.putExtra("contentPoster", vod.getPic());
        intent.putExtra("contentPlayer", vod.getPlayer());
        intent.putExtra("contentExtra", vod.getExtra());
        intent.putExtra("contentMime", vod.getMime());
        if (card != null) intent.putExtra("contentCard", card.toString());
        activity.startActivity(intent);
    }

    /** 由 VpmPageActivity 的 Intent 重建 ContentHost（独立会话）。 */
    public static ContentHost fromIntent(Context context, Intent intent, Runnable openOriginal) {
        String handlerId = intent.getStringExtra("contentHandler");
        if (handlerId == null || handlerId.isEmpty()) return null;
        String moduleId = intent.getStringExtra("moduleId");
        return new Session(context, moduleId, handlerId,
                intent.getStringExtra("route"),
                intent.getStringExtra("contentSite"),
                intent.getStringExtra("contentId"),
                intent.getStringExtra("contentTitle"),
                intent.getStringExtra("contentPoster"),
                intent.getStringExtra("contentPlayer"),
                intent.getStringExtra("contentExtra"),
                intent.getStringExtra("contentMime"),
                intent.getStringExtra("contentCard"),
                openOriginal);
    }

    private static final class Session implements ContentHost {
        private final Context context;
        private final String moduleId;
        private final String handlerId;
        private final String route;
        private final String site;
        private final String id;
        private final String title;
        private final String poster;
        private final String player;
        private final String extra;
        private final String mime;
        private final String card;
        private final Runnable openOriginal;
        private volatile JSONObject detailCache;

        Session(Context context, String moduleId, String handlerId, String route, String site,
                String id, String title, String poster, String player, String extra,
                String mime, String card, Runnable openOriginal) {
            this.context = context.getApplicationContext();
            this.moduleId = moduleId == null ? "" : moduleId;
            this.handlerId = handlerId;
            this.route = route == null ? "" : route;
            this.site = site == null ? "" : site;
            this.id = id == null ? "" : id;
            this.title = title == null ? "" : title;
            this.poster = poster == null ? "" : poster;
            this.player = player == null ? "" : player;
            this.extra = extra == null ? "" : extra;
            this.mime = mime == null ? "" : mime;
            this.card = card == null ? "" : card;
            this.openOriginal = openOriginal;
        }

        @Override public String handler() { return handlerId; }
        @Override public String route() { return route; }
        @Override public String type() { return VpmContentRule.key(player); }
        @Override public String site() { return site; }
        @Override public String id() { return id; }
        @Override public String title() { return title; }
        @Override public String poster() { return poster; }

        @Override public JSONObject item() {
            try {
                JSONObject item = card.isEmpty() ? new JSONObject() : new JSONObject(card);
                item.put("vod_id", id);
                item.put("vod_name", title);
                item.put("vod_pic", poster);
                if (!player.isEmpty()) item.put("vod_player", player);
                if (!mime.isEmpty()) item.put("vod_mime", mime);
                if (!extra.isEmpty()) {
                    try {
                        item.put("vod_extra", new JSONObject(extra));
                    } catch (Exception ignored) {
                        item.put("vod_extra", extra);
                    }
                }
                return item;
            } catch (Exception e) {
                return new JSONObject();
            }
        }

        @Override public JSONObject queue(int offset, int limit) throws Exception {
            JSONObject detail = detail();
            JSONArray lines = detail.optJSONArray("lines");
            JSONArray items = new JSONArray();
            int total = 0;
            int index = -1;
            if (lines != null && lines.length() > 0) {
                JSONArray episodes = lines.getJSONObject(0).optJSONArray("episodes");
                if (episodes != null) {
                    total = episodes.length();
                    int from = Math.max(0, offset);
                    int to = Math.min(total, from + Math.min(100, Math.max(0, limit)));
                    for (int i = from; i < to; i++) items.put(episodes.get(i));
                    for (int i = 0; i < total; i++) {
                        if (id.equals(episodes.getJSONObject(i).optString("url"))) index = i;
                    }
                }
            }
            return new JSONObject().put("items", items).put("index", index).put("total", total);
        }

        @Override public JSONObject detail() throws Exception {
            if (detailCache != null) return detailCache;
            Result result = SiteApi.detailContent(site, id);
            Vod vod = result.getVod();
            JSONObject out = VpmServices.detailSnapshot(site, vod);
            JSONArray lines = new JSONArray();
            for (Flag flag : vod.getFlags()) {
                JSONObject line = new JSONObject();
                line.put("name", flag.getFlag());
                JSONArray episodes = new JSONArray();
                for (Episode episode : flag.getEpisodes()) {
                    episodes.put(new JSONObject()
                            .put("name", episode.getName()).put("url", episode.getUrl()));
                }
                line.put("episodes", episodes);
                lines.put(line);
            }
            out.put("lines", lines);
            detailCache = out;
            return out;
        }

        @Override public JSONObject resolve(String flag, String episode) throws Exception {
            Result result = SiteApi.playerContent(site, flag, episode);
            JSONObject out = new JSONObject();
            out.put("url", result.getRealUrl());
            JSONObject headers = new JSONObject();
            result.getHeader().forEach((key, value) -> {
                try {
                    headers.put(key, value);
                } catch (Exception ignored) {
                }
            });
            out.put("headers", headers);
            out.put("parse", result.getParse() == null ? 0 : result.getParse());
            out.put("jx", result.getJx() == null ? 0 : result.getJx());
            return out;
        }

        private SharedPreferences prefs() {
            return context.getSharedPreferences("vpm_content_progress", Context.MODE_PRIVATE);
        }

        private String progressKey() {
            VpmRegistry.Record record = VpmHost.find(moduleId);
            String signer = record == null ? "" : record.signer;
            int cid = VodConfig.get().getConfig() == null ? 0 : VodConfig.get().getConfig().getId();
            return signer + "|" + handlerId + "|" + cid + "|" + site + "|" + id;
        }

        @Override public long progress() {
            return prefs().getLong(progressKey(), 0);
        }

        @Override public void saveProgress(long position) {
            if (Setting.isIncognito()) return;
            prefs().edit().putLong(progressKey(), Math.max(0, position)).apply();
        }

        @Override public MusicHost music() {
            return VpmMusic.host();
        }

        @Override public void openOriginal() {
            if (openOriginal != null) openOriginal.run();
        }
    }

    /** openOriginal 回退：进原详情且本次不再匹配处理器（VideoActivity 带跳过标记）。 */
    public static void openOriginalDetail(Activity activity, String site, String id,
                                          String title, String poster) {
        Intent intent = new Intent();
        intent.setClassName(activity, "com.fongmi.android.tv.ui.activity.VideoActivity");
        intent.putExtra("key", site);
        intent.putExtra("id", id);
        intent.putExtra("name", title);
        intent.putExtra("pic", poster);
        intent.putExtra("vpmSkipHandler", true);
        activity.startActivity(intent);
    }
}
