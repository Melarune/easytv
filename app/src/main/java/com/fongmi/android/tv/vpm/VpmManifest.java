/* VPM 扩展模块清单：身份以签名清单为准，文件名仅用于分发。
 * 阶段1只解析宿主已接入的字段；handlers/skin/font 等未接入声明不做校验也不生效，
 * 避免把未实现能力误报为可用（见 VpmEnvironment.supports）。 */
package com.fongmi.android.tv.vpm;

import android.os.Build;

import com.fongmi.vodplus.module.ModuleEntry;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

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
