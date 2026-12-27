/* 阶段2业务服务：catalog 内容查询、独占配置、设置白名单、字体目录。
 * 全部复用宿主既有业务（SiteApi/VodConfig/History/Keep），不暴露凭据与播放地址；
 * 无适配的设置键/配置动作明确报错，不模拟成功。 */
package com.fongmi.android.tv.vpm;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.net.Uri;

import com.fongmi.android.tv.api.SiteApi;
import com.fongmi.android.tv.api.config.LiveConfig;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Class;
import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.bean.Episode;
import com.fongmi.android.tv.bean.Filter;
import com.fongmi.android.tv.bean.Flag;
import com.fongmi.android.tv.bean.Group;
import com.fongmi.android.tv.bean.History;
import com.fongmi.android.tv.bean.Keep;
import com.fongmi.android.tv.bean.Live;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.db.AppDatabase;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.vodplus.module.catalog.CatalogHost;
import com.fongmi.vodplus.module.font.FontHost;
import com.fongmi.vodplus.module.font.FontInfo;
import com.fongmi.vodplus.module.settings.ConfigHost;
import com.fongmi.vodplus.module.settings.SettingsHost;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

final class VpmServices {

    private VpmServices() {
    }

    // ---- 展示快照（只传展示字段，不传播放地址/凭据） ----

    static JSONObject card(String siteKey, Vod vod) throws Exception {
        JSONObject item = new JSONObject();
        item.put("site", siteKey);
        item.put("id", vod.getId());
        item.put("title", vod.getName());
        item.put("poster", vod.getPic());
        item.put("year", vod.getYear());
        item.put("type", vod.getTypeName());
        item.put("remarks", vod.getRemarks());
        item.put("folder", vod.isFolder());
        item.put("action", vod.getAction());
        if (!vod.getPlayer().isEmpty()) item.put("vod_player", vod.getPlayer());
        if (!vod.getMime().isEmpty()) item.put("vod_mime", vod.getMime());
        if (!vod.getExtra().isEmpty()) {
            try {
                item.put("vod_extra", new JSONObject(vod.getExtra()));
            } catch (Exception ignored) {
                item.put("vod_extra", vod.getExtra());
            }
        }
        return item;
    }

    static JSONObject detailSnapshot(String siteKey, Vod vod) throws Exception {
        JSONObject item = card(siteKey, vod);
        item.put("director", vod.getDirector());
        item.put("actors", vod.getActor());
        item.put("description", vod.getContent());
        JSONArray lines = new JSONArray();
        for (Flag flag : vod.getFlags()) {
            JSONObject line = new JSONObject();
            line.put("name", flag.getFlag());
            JSONArray episodes = new JSONArray();
            for (Episode episode : flag.getEpisodes()) episodes.put(episode.getName());
            line.put("episodes", episodes);
            lines.put(line);
        }
        item.put("lines", lines);
        return item;
    }

    private static JSONArray cards(String siteKey, List<Vod> list) throws Exception {
        JSONArray out = new JSONArray();
        for (Vod vod : list) out.put(card(siteKey, vod));
        return out;
    }

    private static Site requireSite(String key) {
        String siteKey = key == null || key.isEmpty() ? VodConfig.get().getHome().getKey() : key;
        Site site = VodConfig.get().getSite(siteKey);
        if (site.isEmpty()) throw new IllegalArgumentException("站源不存在：" + siteKey);
        return site;
    }

    // ---- Catalog ----

    static CatalogHost catalog() {
        return new CatalogHost() {
            @Override public String currentSite() { return VodConfig.get().getHome().getKey(); }

            @Override public JSONArray sites() throws Exception {
                JSONArray out = new JSONArray();
                for (Site site : VodConfig.get().getSites()) {
                    if (site.isHide()) continue;
                    JSONObject item = new JSONObject();
                    item.put("id", site.getKey());
                    item.put("name", site.getName());
                    item.put("searchable", site.isSearchable());
                    item.put("changeable", site.isChangeable());
                    out.put(item);
                }
                return out;
            }

            @Override public JSONObject home(String site) throws Exception {
                Site target = requireSite(site);
                Result result = SiteApi.homeContent(target);
                JSONObject out = new JSONObject();
                out.put("site", target.getKey());
                JSONArray types = new JSONArray();
                for (Class type : result.getTypes()) {
                    JSONObject item = new JSONObject();
                    item.put("id", type.getTypeId());
                    item.put("name", type.getTypeName());
                    JSONArray filters = new JSONArray();
                    List<Filter> declared = result.getFilters().getOrDefault(type.getTypeId(), List.of());
                    for (Filter filter : declared) {
                        JSONObject entry = new JSONObject();
                        entry.put("key", filter.getKey());
                        entry.put("name", filter.getName());
                        entry.put("init", filter.getInit());
                        JSONArray values = new JSONArray();
                        for (com.fongmi.android.tv.bean.Value value : filter.getValue()) {
                            values.put(new JSONObject().put("name", value.getN()).put("value", value.getV()));
                        }
                        entry.put("values", values);
                        filters.put(entry);
                    }
                    item.put("filters", filters);
                    types.put(item);
                }
                out.put("types", types);
                out.put("list", cards(target.getKey(), result.getList()));
                out.put("pageCount", result.getPageCount() == null ? 0 : result.getPageCount());
                return out;
            }

            @Override public JSONObject category(String site, String typeId, int page,
                                                 Map<String, String> filters) throws Exception {
                Site target = requireSite(site);
                Result result = SiteApi.categoryContent(target.getKey(), typeId,
                        String.valueOf(Math.max(1, page)), true,
                        new HashMap<>(filters == null ? Map.of() : filters));
                JSONObject out = new JSONObject();
                out.put("site", target.getKey());
                out.put("list", cards(target.getKey(), result.getList()));
                out.put("pageCount", result.getPageCount() == null ? 0 : result.getPageCount());
                return out;
            }

            @Override public JSONObject search(String site, String keyword, int page) throws Exception {
                Site target = requireSite(site);
                if (!target.isSearchable()) throw new IllegalStateException("该站源不可搜索");
                if (keyword == null || keyword.isBlank()) throw new IllegalArgumentException("关键词为空");
                Result result = SiteApi.searchContent(target, keyword, false,
                        String.valueOf(Math.max(1, page)));
                JSONObject out = new JSONObject();
                out.put("site", target.getKey());
                out.put("list", cards(target.getKey(), result.getList()));
                out.put("pageCount", result.getPageCount() == null ? 0 : result.getPageCount());
                return out;
            }

            @Override public JSONObject detail(String site, String mediaId) throws Exception {
                Site target = requireSite(site);
                Result result = SiteApi.detailContent(target.getKey(), mediaId);
                if (result.getList().isEmpty()) throw new IllegalStateException("详情为空");
                return detailSnapshot(target.getKey(), result.getVod());
            }

            @Override public JSONObject recommend(String site, String mediaId, int page) throws Exception {
                // 宿主无通用站源推荐接口；返回空列表而非模拟数据。
                JSONObject out = new JSONObject();
                out.put("site", requireSite(site).getKey());
                out.put("list", new JSONArray());
                out.put("pageCount", 0);
                return out;
            }

            @Override public JSONArray history(int limit) throws Exception {
                JSONArray out = new JSONArray();
                if (Setting.isIncognito()) return out;
                for (History item : History.get()) {
                    if (out.length() >= Math.max(1, limit)) break;
                    String[] parts = item.getKey().split(AppDatabase.SYMBOL, 2);
                    JSONObject entry = new JSONObject();
                    entry.put("key", item.getKey());
                    entry.put("site", parts.length > 0 ? parts[0] : "");
                    entry.put("id", parts.length > 1 ? parts[1] : "");
                    entry.put("title", item.getVodName());
                    entry.put("poster", item.getVodPic());
                    entry.put("position", item.getPosition());
                    entry.put("duration", item.getDuration());
                    out.put(entry);
                }
                return out;
            }

            @Override public JSONArray favorites(int limit) throws Exception {
                JSONArray out = new JSONArray();
                for (Keep item : Keep.getVod()) {
                    if (out.length() >= Math.max(1, limit)) break;
                    JSONObject entry = new JSONObject();
                    entry.put("key", item.getKey());
                    entry.put("site", item.getSiteKey());
                    entry.put("id", item.getVodId());
                    entry.put("title", item.getVodName());
                    entry.put("poster", item.getVodPic());
                    out.put(entry);
                }
                return out;
            }

            @Override public void removeHistory(String key) {
                if (Setting.isIncognito()) return;
                History item = History.find(key);
                if (item != null) item.delete();
            }

            @Override public boolean isFavorite(String site, String mediaId) {
                return Keep.find(site + AppDatabase.SYMBOL + mediaId) != null;
            }

            @Override public void addFavorite(String site, String mediaId, String title, String poster) {
                Keep keep = new Keep();
                keep.setKey(site + AppDatabase.SYMBOL + mediaId);
                keep.setSiteName(VodConfig.get().getSite(site).getName());
                keep.setVodName(title == null ? "" : title);
                keep.setVodPic(poster == null ? "" : poster);
                keep.setCreateTime(System.currentTimeMillis());
                keep.save(VodConfig.get().getConfig().getId());
                VpmHost.emitEvent("favorites");
            }

            @Override public void deleteFavorite(String site, String mediaId) {
                Keep item = Keep.find(site + AppDatabase.SYMBOL + mediaId);
                if (item != null) item.delete();
                VpmHost.emitEvent("favorites");
            }

            @Override public void removeFavorite(String key) {
                Keep item = Keep.find(key);
                if (item != null) item.delete();
                VpmHost.emitEvent("favorites");
            }

            @Override public JSONArray liveGroups() throws Exception {
                JSONArray out = new JSONArray();
                Live live = LiveConfig.get().getHome();
                if (live == null) return out;
                for (Group group : live.getGroups()) {
                    if (group.isHidden()) continue;
                    JSONObject item = new JSONObject();
                    item.put("name", group.getName());
                    JSONArray channels = new JSONArray();
                    group.getChannel().forEach(channel -> channels.put(channel.getName()));
                    item.put("channels", channels);
                    out.put(item);
                }
                return out;
            }

            @Override public JSONArray programs(String group, String channel) {
                return new JSONArray();
            }

            @Override public JSONArray liveLines() throws Exception {
                JSONArray out = new JSONArray();
                for (Live live : LiveConfig.get().getLives()) out.put(live.getName());
                return out;
            }
        };
    }

    // ---- 独占配置（config.module） ----

    static final String CONFIG_URL_PREFIX = "vpm://";

    static String moduleConfigUrl(String moduleId) {
        return CONFIG_URL_PREFIX + moduleId + "/vod";
    }

    static String moduleIdOfConfigUrl(String url) {
        if (url == null || !url.startsWith(CONFIG_URL_PREFIX)) return "";
        String rest = url.substring(CONFIG_URL_PREFIX.length());
        int slash = rest.indexOf('/');
        return slash > 0 ? rest.substring(0, slash) : "";
    }

    private static SharedPreferences configPrefs(Context context) {
        return context.getSharedPreferences("vpm_host_config", Context.MODE_PRIVATE);
    }

    /** VodConfig 加载 vpm:// 配置时取回模块保存的 JSON（无则抛错保留原配置）。 */
    static String moduleConfigJson(Context context, String url) {
        String moduleId = moduleIdOfConfigUrl(url);
        String json = configPrefs(context).getString("json_" + moduleId, "");
        if (json.isEmpty()) throw new IllegalStateException("模块配置不存在：" + moduleId);
        return json;
    }

    static ConfigHost config(Context context, VpmRegistry.Record record, File versionDir) {
        return new ConfigHost() {
            @Override public JSONObject snapshot() throws Exception {
                JSONObject out = new JSONObject();
                Config current = VodConfig.get().getConfig();
                JSONObject vod = new JSONObject();
                vod.put("url", current == null ? "" : current.getUrl());
                vod.put("name", current == null ? "" : current.getName());
                vod.put("home", VodConfig.get().getHome().getKey());
                JSONArray history = new JSONArray();
                for (Config item : Config.getAll(0)) {
                    history.put(new JSONObject().put("url", item.getUrl()).put("name", item.getName()));
                }
                vod.put("history", history);
                out.put("vod", vod);
                JSONArray sites = new JSONArray();
                for (Site site : VodConfig.get().getSites()) {
                    sites.put(new JSONObject().put("key", site.getKey()).put("name", site.getName()));
                }
                out.put("sites", sites);
                JSONArray parses = new JSONArray();
                VodConfig.get().getParses().forEach(parse -> parses.put(parse.getName()));
                out.put("parses", parses);
                return out;
            }

            @Override public JSONObject execute(String action, JSONObject arguments) throws Exception {
                JSONObject args = arguments == null ? new JSONObject() : arguments;
                switch (action == null ? "" : action) {
                    case "selectSite" -> {
                        Site site = VodConfig.get().getSite(args.optString("key"));
                        if (site.isEmpty() || !site.isChangeable())
                            return new JSONObject().put("ok", false);
                        VodConfig.get().setHome(site);
                        VpmHost.emitEvent("site");
                        return new JSONObject().put("ok", true);
                    }
                    case "selectParse" -> {
                        var parse = VodConfig.get().getParse(args.optString("name"));
                        if (parse.getName().isEmpty()) return new JSONObject().put("ok", false);
                        VodConfig.get().setParse(parse);
                        return new JSONObject().put("ok", true);
                    }
                    case "saveConfig", "selectConfig" -> {
                        String url = args.optString("url");
                        if (url.isEmpty()) return new JSONObject().put("ok", false);
                        Config config = Config.find(url, args.optString("name"), args.optInt("type", 0)).save();
                        if (args.optBoolean("activate", action.equals("selectConfig")) && config.getType() == 0) {
                            VodConfig.load(config, new com.fongmi.android.tv.impl.Callback() {});
                        }
                        return new JSONObject().put("ok", true);
                    }
                    case "deleteConfig" -> {
                        String url = args.optString("url");
                        if (url.isEmpty() || url.equals(VodConfig.get().getConfig().getUrl()))
                            return new JSONObject().put("ok", false);
                        Config.delete(url, args.optInt("type", 0));
                        return new JSONObject().put("ok", true);
                    }
                    default -> throw new UnsupportedOperationException("未适配的配置动作：" + action);
                }
            }

            @Override public void activateAsset(String path, String name) throws Exception {
                if (!record.manifest.files.containsKey(path))
                    throw new IllegalArgumentException("配置资源不在签名清单中");
                File file = new File(versionDir, path);
                String json = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
                activateJson(new JSONObject(json), name);
            }

            @Override public void activateJson(JSONObject config, String name) throws Exception {
                String json = config.toString();
                if (json.length() > 512 * 1024) throw new IllegalArgumentException("模块配置超过 512 KB");
                new JSONObject(json);
                SharedPreferences prefs = configPrefs(context);
                String url = moduleConfigUrl(record.id());
                Config current = VodConfig.get().getConfig();
                // 只在首次接管时记录前值，重复激活不覆盖用户原选择。
                if (current != null && !url.equals(current.getUrl())) {
                    prefs.edit()
                            .putString("prev_url_" + record.id(), current.getUrl())
                            .putString("prev_name_" + record.id(), current.getName())
                            .putString("json_" + record.id(), json)
                            .apply();
                } else {
                    prefs.edit().putString("json_" + record.id(), json).apply();
                }
                Config target = Config.find(url, name == null || name.isEmpty()
                        ? record.manifest.name : name, 0).save();
                VodConfig.load(target, new com.fongmi.android.tv.impl.Callback() {});
                VpmHost.emitEvent("config");
            }

            @Override public void restorePrevious() {
                restorePreviousConfig(context, record.id());
            }
        };
    }

    /** 仅当当前仍是该模块配置时恢复前值；用户已手动切换则不抢占。 */
    static void restorePreviousConfig(Context context, String moduleId) {
        Config current = VodConfig.get().getConfig();
        if (current == null || !moduleConfigUrl(moduleId).equals(current.getUrl())) return;
        SharedPreferences prefs = configPrefs(context);
        String prevUrl = prefs.getString("prev_url_" + moduleId, "");
        if (prevUrl.isEmpty()) return;
        Config previous = Config.find(prevUrl, prefs.getString("prev_name_" + moduleId, ""), 0).save();
        VodConfig.load(previous, new com.fongmi.android.tv.impl.Callback() {});
        VpmHost.emitEvent("config");
    }

    // ---- 设置白名单 ----

    static SettingsHost settings() {
        return new SettingsHost() {
            @Override public JSONArray list() throws Exception {
                JSONArray out = new JSONArray();
                out.put(entry("setting.Incognito", "boolean", Setting.isIncognito()));
                out.put(entry("setting.SiteColumn", "int", Setting.getSiteColumn()));
                out.put(entry("setting.Language", "int", Setting.getLanguage()));
                out.put(entry("setting.UiScale", "int", Setting.getUiScale()));
                out.put(entry("setting.WebHomeExtension", "boolean", Setting.isWebHomeExtension()));
                out.put(entry("setting.CompactEpisodeTitle", "boolean", Setting.isCompactEpisodeTitle()));
                return out;
            }

            private JSONObject entry(String key, String type, Object value) throws Exception {
                return new JSONObject().put("key", key).put("type", type).put("value", value);
            }

            @Override public JSONObject update(JSONObject values) throws Exception {
                JSONObject result = new JSONObject();
                var keys = values.keys();
                while (keys.hasNext()) {
                    String key = keys.next();
                    boolean ok = switch (key) {
                        case "setting.Incognito" -> { Setting.putIncognito(values.optBoolean(key)); yield true; }
                        case "setting.SiteColumn" -> { Setting.putSiteColumn(values.optInt(key)); yield true; }
                        case "setting.Language" -> { Setting.putLanguage(values.optInt(key)); yield true; }
                        case "setting.UiScale" -> { Setting.putUiScale(values.optInt(key)); yield true; }
                        case "setting.WebHomeExtension" -> { Setting.putWebHomeExtension(values.optBoolean(key)); yield true; }
                        case "setting.CompactEpisodeTitle" -> { Setting.putCompactEpisodeTitle(values.optBoolean(key)); yield true; }
                        default -> false;
                    };
                    result.put(key, ok);
                }
                VpmHost.emitEvent("settings");
                return result;
            }

            @Override public JSONObject theme() throws Exception {
                return new JSONObject().put("supported", false);
            }

            @Override public void applyTheme(JSONObject theme) {
                throw new UnsupportedOperationException("宿主未适配模块主题切换");
            }

            @Override public void resetTheme() {
            }
        };
    }

    // ---- 字体 ----

    static FontHost fonts(Context context) {
        File dir = new File(context.getFilesDir(), "vpm/fonts");
        SharedPreferences prefs = context.getSharedPreferences("vpm_host_fonts", Context.MODE_PRIVATE);
        return new FontHost() {
            @Override public List<FontInfo> list() {
                List<FontInfo> out = new ArrayList<>();
                for (VpmRegistry.Record record : VpmHost.snapshot()) {
                    if (!record.enabled) continue;
                    for (VpmManifest.FontDecl font : record.manifest.fonts) {
                        out.add(new FontInfo(record.id() + ":" + font.id(), font.name(),
                                record.manifest.name, false));
                    }
                }
                String[] imported = prefs.getString("imported", "").split("\n");
                for (String line : imported) {
                    if (line.isBlank()) continue;
                    String[] parts = line.split("\t", 2);
                    out.add(new FontInfo("user:" + parts[0],
                            parts.length > 1 ? parts[1] : parts[0], "导入", true));
                }
                return out;
            }

            @Override public String current() {
                return prefs.getString("current", "");
            }

            @Override public FontInfo importFont(Uri uri, String name) throws Exception {
                dir.mkdirs();
                String id = "f" + System.currentTimeMillis();
                File target = new File(dir, id + ".ttf");
                try (InputStream in = context.getContentResolver().openInputStream(uri);
                     FileOutputStream out = new FileOutputStream(target)) {
                    if (in == null) throw new IllegalArgumentException("无法读取字体文件");
                    byte[] buffer = new byte[8192];
                    long total = 0;
                    for (int count; (count = in.read(buffer)) != -1; ) {
                        total += count;
                        if (total > 32L * 1024 * 1024) throw new IllegalArgumentException("字体文件过大");
                        out.write(buffer, 0, count);
                    }
                }
                Typeface.createFromFile(target);
                String label = name == null || name.isEmpty() ? id : name;
                prefs.edit().putString("imported",
                        prefs.getString("imported", "") + id + "\t" + label + "\n").apply();
                return new FontInfo("user:" + id, label, "导入", true);
            }

            @Override public Typeface preview(String id) throws Exception {
                File file = fontFile(id);
                if (file == null || !file.isFile()) throw new IllegalArgumentException("字体不存在");
                return Typeface.createFromFile(file);
            }

            @Override public void apply(String id) {
                prefs.edit().putString("current", id == null ? "" : id).apply();
                VpmHost.emitEvent("font");
            }

            @Override public void reset() {
                prefs.edit().remove("current").apply();
                VpmHost.emitEvent("font");
            }

            @Override public void remove(String id) {
                if (id == null || !id.startsWith("user:")) return;
                String raw = id.substring(5);
                new File(dir, raw + ".ttf").delete();
                StringBuilder kept = new StringBuilder();
                for (String line : prefs.getString("imported", "").split("\n")) {
                    if (!line.startsWith(raw + "\t") && !line.isBlank()) kept.append(line).append('\n');
                }
                prefs.edit().putString("imported", kept.toString()).apply();
                if (id.equals(current())) reset();
            }

            private File fontFile(String id) {
                if (id == null) return null;
                if (id.startsWith("user:")) return new File(dir, id.substring(5) + ".ttf");
                int colon = id.indexOf(':');
                if (colon <= 0) return null;
                VpmRegistry.Record record = VpmHost.find(id.substring(0, colon));
                if (record == null || !record.enabled) return null;
                for (VpmManifest.FontDecl font : record.manifest.fonts) {
                    if (font.id().equals(id.substring(colon + 1))) {
                        return new File(record.versionDir(VpmHost.rootDir()), font.regular());
                    }
                }
                return null;
            }
        };
    }

    /** 当前应用字体（页面 style 时套用；无选择返回 null 保持宿主字体）。 */
    static Typeface currentTypeface(Context context) {
        try {
            String current = fonts(context).current();
            return current.isEmpty() ? null : fonts(context).preview(current);
        } catch (Exception e) {
            return null;
        }
    }
}
