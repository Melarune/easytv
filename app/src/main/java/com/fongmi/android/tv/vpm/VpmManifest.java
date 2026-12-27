/* VPM 扩展模块清单：身份以签名清单为准，文件名仅用于分发。
 * 阶段2解析 handlers/detailSlots/menus/fonts/homeRoute/skin 等声明并校验，
 * 未接入能力仍不写 supports（见 VpmEnvironment）。 */
package com.fongmi.android.tv.vpm;

import android.os.Build;

import com.fongmi.vodplus.module.ModuleEntry;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class VpmManifest {

    public final String id;
    public final String name;
    public final String version;
    public final String abi;
    public final String entry;
    public final String kind;
    public final String icon;
    public final String description;
    public final String developer;
    public final String website;
    public final String desktopRoute;
    public final int versionCode;
    public final int sdk;
    public final int minSdk;
    public final boolean lifecycle;
    public final boolean inheritHostTheme;
    public final String homeRoute;
    public final String navigation;
    public final boolean manageDetailSlots;
    public final boolean skinExclusive;
    public final boolean skinBundled;
    public final List<VpmContentRule> handlers;
    public final List<SlotDecl> detailSlots;
    public final List<MenuDecl> menus;
    public final List<FontDecl> fonts;
    public final List<String> categories;

    /** detailSlots 一条声明；presentations 为 null 表示旧清单（宿主按位置默认）。 */
    public record SlotDecl(String position, String title, String route, int order,
                           String site, boolean global, boolean homeOnly,
                           Set<String> presentations) {
    }

    public record MenuDecl(String position, String title, String route) {
    }

    public record FontDecl(String id, String name, String regular, String medium, String bold) {
    }
    public final Map<String, String> files = new LinkedHashMap<>();
    public final JSONObject json;

    public VpmManifest(String content) throws Exception {
        json = new JSONObject(content);
        id = json.getString("id");
        if (!id.matches("[a-zA-Z0-9][a-zA-Z0-9._-]{1,95}"))
            throw new IllegalArgumentException("模块 ID 无效");
        name = json.getString("name").trim();
        description = text("description");
        developer = text("developer");
        website = website(text("website"));
        icon = json.optString("icon", "").trim();
        version = json.getString("version").trim();
        versionCode = json.getInt("versionCode");
        abi = json.getString("abi").trim();
        entry = json.optString("entry", "").trim();
        desktopRoute = entry.isEmpty() ? "" : text("desktopRoute");
        kind = json.optString("kind", "engine").trim();
        inheritHostTheme = Boolean.TRUE.equals(json.opt("inheritHostTheme"));
        sdk = json.getInt("sdk");
        minSdk = json.getInt("minSdk");
        if (minSdk > Build.VERSION.SDK_INT)
            throw new IllegalArgumentException("模块所需 Android 版本高于当前系统");
        if (versionCode < 1 || name.isEmpty() || name.length() > 160 || version.isEmpty())
            throw new IllegalArgumentException("模块版本或名称无效");
        if (!Arrays.asList("any", "arm64-v8a", "armeabi-v7a", "x86", "x86_64").contains(abi))
            throw new IllegalArgumentException("模块架构无效");
        if (!entry.isEmpty() && !entry.matches("[a-zA-Z_$][a-zA-Z0-9_$.]+"))
            throw new IllegalArgumentException("模块入口无效");
        if (entry.isEmpty() && !kindContains("native") && !(sdk >= 10 && kindContains("font")))
            throw new IllegalArgumentException("代码模块缺少入口");
        JSONObject inventory = json.getJSONObject("files");
        Iterator<String> keys = inventory.keys();
        while (keys.hasNext()) {
            String path = keys.next();
            VpmPackage.checkPath(path);
            String hash = inventory.getString(path);
            if (!hash.matches("[0-9a-f]{64}")
                    || Arrays.asList("manifest.json", "signer.pub", "signature.sig").contains(path))
                throw new IllegalArgumentException("模块文件清单无效");
            files.put(path, hash);
        }
        if (files.isEmpty()) throw new IllegalArgumentException("模块文件清单为空");
        if (!entry.isEmpty() && !files.containsKey("classes.dex"))
            throw new IllegalArgumentException("代码模块缺少 classes.dex");
        // 与示例宿主一致：lifecycle 声明自 SDK 11 起生效，旧清单同名字段不触发主动加载。
        lifecycle = sdk >= 11 && !entry.isEmpty() && json.optBoolean("lifecycle", false);
        homeRoute = entry.isEmpty() ? "" : text("homeRoute");
        navigation = text("navigation");
        manageDetailSlots = json.optBoolean("manageDetailSlots", false);
        JSONObject skin = json.optJSONObject("skin");
        String runtime = json.optString("runtime", "shared");
        boolean skinEnabled = skin != null && skin.optBoolean("enabled", true);
        // SDK10+ 非空 homeRoute 即占用完整皮肤名额；skin.enabled 显式声明同理。
        skinExclusive = !entry.isEmpty() && sdk >= 10 && (!homeRoute.isEmpty() || skinEnabled);
        if (skinEnabled && homeRoute.isEmpty())
            throw new IllegalArgumentException("完整皮肤必须提供 homeRoute 和模块入口");
        skinBundled = "bundled".equals(skin == null ? runtime : skin.optString("runtime", runtime));
        if (skinBundled && !files.containsKey("assets/runtime-resources.apk"))
            throw new IllegalArgumentException("独立运行库缺少已链接的资源");
        categories = stringList(json.optJSONArray("categories"), 16);
        handlers = parseHandlers();
        detailSlots = parseSlots();
        menus = parseMenus();
        fonts = parseFonts();
    }

    private String text(String key) {
        return json.opt(key) instanceof String value ? value.trim() : "";
    }

    private String website(String value) {
        if (value.isEmpty()) return "";
        String lower = value.toLowerCase(java.util.Locale.ROOT);
        return (lower.startsWith("https://") || lower.startsWith("http://")) && value.length() <= 512
                ? value : "";
    }

    public boolean kindContains(String token) {
        for (String part : kind.split(",")) if (part.trim().equals(token)) return true;
        return false;
    }


    private List<VpmContentRule> parseHandlers() throws Exception {
        if (sdk < 11 || !json.has("handlers")) return List.of();
        JSONArray declarations = json.getJSONArray("handlers");
        if (entry.isEmpty() || declarations.length() > 64)
            throw new IllegalArgumentException("处理器声明无效");
        List<VpmContentRule> out = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        for (int i = 0; i < declarations.length(); i++) {
            JSONObject item = declarations.getJSONObject(i);
            String handlerId = item.getString("id").trim();
            String route = item.optString("route", handlerId).trim();
            if (!handlerId.matches("[a-zA-Z0-9._-]{1,96}")
                    || !ids.add(handlerId.toLowerCase(Locale.ROOT))
                    || route.isEmpty() || route.length() > 160)
                throw new IllegalArgumentException("处理器 ID 重复或路由无效");
            Set<String> types = handlerValues(item, "types");
            Set<String> tags = handlerValues(item, "tags");
            for (String tag : tags)
                if (VpmContentRule.BUILTIN.contains(VpmContentRule.key(tag)))
                    types.add(VpmContentRule.key(tag));
            String engine = item.optString("engine", "custom");
            if (!engine.equals("custom") && !engine.equals("music"))
                throw new IllegalArgumentException("未知处理器模式");
            var rule = new VpmContentRule(id, handlerId, route, types, tags,
                    handlerValues(item, "extensions"), handlerValues(item, "mimeTypes"),
                    engine.equals("music"));
            if (!VpmContentRule.conflict(out, List.of(rule)).isEmpty())
                throw new IllegalArgumentException("同一模块重复声明内置类型");
            out.add(rule);
        }
        return List.copyOf(out);
    }

    private static Set<String> handlerValues(JSONObject item, String field) throws Exception {
        Set<String> out = new HashSet<>();
        if (!item.has(field)) return out;
        JSONArray array = item.getJSONArray(field);
        if (array.length() > 128) throw new IllegalArgumentException("处理器匹配项过多");
        for (int i = 0; i < array.length(); i++) {
            String value = array.getString(i).trim().toLowerCase(Locale.ROOT);
            if (field.equals("types")) value = VpmContentRule.key(value);
            if (field.equals("tags") && value.startsWith("[") && value.endsWith("]"))
                value = value.substring(1, value.length() - 1);
            if (field.equals("extensions") && value.startsWith(".")) value = value.substring(1);
            if (value.isEmpty() || value.length() > 160 || value.contains(":"))
                throw new IllegalArgumentException("处理器匹配项无效");
            out.add(value);
        }
        return out;
    }

    private List<SlotDecl> parseSlots() {
        if (sdk < 10) return List.of();
        JSONArray items = json.optJSONArray("detailSlots");
        if (items == null) return List.of();
        List<SlotDecl> out = new ArrayList<>();
        for (int i = 0; i < Math.min(32, items.length()); i++) {
            JSONObject slot = items.optJSONObject(i);
            if (slot == null) continue;
            String position = slot.optString("position").trim();
            String route = slot.optString("route").trim();
            if (position.isEmpty() || route.isEmpty()) continue;
            Set<String> modes = null;
            JSONArray presentations = slot.optJSONArray("presentations");
            if (presentations != null && sdk >= 12) {
                modes = new java.util.LinkedHashSet<>();
                for (int m = 0; m < Math.min(presentations.length(), 3); m++) {
                    String mode = presentations.optString(m);
                    if (Set.of("sheet", "inline", "page").contains(mode)) modes.add(mode);
                }
            }
            out.add(new SlotDecl(position, slot.optString("title", name), route,
                    slot.optInt("order", 100), slot.optString("site").trim(),
                    slot.optBoolean("global", false), slot.optBoolean("homeOnly", false), modes));
        }
        return List.copyOf(out);
    }

    private List<MenuDecl> parseMenus() {
        if (sdk < 10) return List.of();
        JSONArray items = json.optJSONArray("menus");
        if (items == null) return List.of();
        List<MenuDecl> out = new ArrayList<>();
        for (int i = 0; i < Math.min(32, items.length()); i++) {
            JSONObject menu = items.optJSONObject(i);
            if (menu == null) continue;
            String position = menu.optString("position").trim();
            String route = menu.optString("route").trim();
            if (!Set.of("vod", "search", "history", "favorites").contains(position)
                    || route.isEmpty()) continue;
            out.add(new MenuDecl(position, menu.optString("title", name), route));
        }
        return List.copyOf(out);
    }

    private List<FontDecl> parseFonts() throws Exception {
        if (sdk < 10) return List.of();
        JSONArray items = json.optJSONArray("fonts");
        if (kindContains("font") && entry.isEmpty() && (items == null || items.length() == 0))
            throw new IllegalArgumentException("字体包缺少 fonts");
        if (items == null) return List.of();
        List<FontDecl> out = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.getJSONObject(i);
            String face = item.getString("id");
            if (!face.matches("[a-zA-Z0-9._-]{1,80}") || !ids.add(face))
                throw new IllegalArgumentException("字体 ID 无效或重复");
            for (String style : new String[]{"regular", "medium", "bold"}) {
                if (!style.equals("regular") && !item.has(style)) continue;
                String path = item.getString(style);
                if (!path.startsWith("assets/") || !path.matches("(?i).+[.](ttf|otf|ttc)")
                        || !files.containsKey(path))
                    throw new IllegalArgumentException("字体文件无效：" + path);
            }
            out.add(new FontDecl(face, item.optString("name", face), item.getString("regular"),
                    item.optString("medium", ""), item.optString("bold", "")));
        }
        return List.copyOf(out);
    }

    private static List<String> stringList(JSONArray array, int max) {
        if (array == null) return List.of();
        List<String> out = new ArrayList<>();
        for (int i = 0; i < Math.min(max, array.length()); i++) {
            String value = array.optString(i).trim();
            if (!value.isEmpty()) out.add(value);
        }
        return List.copyOf(out);
    }

    /** 紧凑面板路由声明；阶段1面板降级为整页打开，仅保留声明读取。 */
    public boolean compactSheet(String route) {
        JSONArray routes = json.optJSONArray("compactSheets");
        if (routes == null || route == null || route.isEmpty()) return false;
        for (int i = 0; i < routes.length(); i++) if (route.equals(routes.opt(i))) return true;
        return false;
    }

    public boolean supportedSdk() {
        return sdk >= ModuleEntry.MIN_SUPPORTED_VERSION && sdk <= ModuleEntry.API_VERSION;
    }

    public void requireCurrentSdk() {
        if (!supportedSdk()) throw new IllegalArgumentException("模块需要 SDK " + sdk
                + "，当前宿主支持 SDK " + ModuleEntry.MIN_SUPPORTED_VERSION
                + " 至 " + ModuleEntry.API_VERSION);
    }

    /** ABI 只接受 any 或与当前进程位数匹配的架构（32 位进程不能载入 64 位原生库）。 */
    public void requireProcessAbi(String processAbi) {
        if (!"any".equals(abi) && !abi.equals(processAbi))
            throw new IllegalArgumentException("模块架构 " + abi + " 与当前进程 " + processAbi + " 不匹配");
    }
}
