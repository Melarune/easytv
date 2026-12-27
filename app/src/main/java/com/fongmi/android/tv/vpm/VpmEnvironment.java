/* 每模块隔离的运行环境：data/cache/prefs 命名空间互不串扰，
 * supports() 只声明已实现并有单测覆盖的能力，不抄影视＋全表。 */
package com.fongmi.android.tv.vpm;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.SharedPreferences;
import android.util.Log;

import com.fongmi.vodplus.module.HostServices;
import com.fongmi.vodplus.module.ModuleEnvironment;
import com.fongmi.vodplus.module.ModuleSource;
import com.fongmi.vodplus.module.ModuleTasks;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Set;

final class VpmEnvironment implements ModuleEnvironment, HostServices {

    /** 已实现能力（阶段1+2）：生命周期/任务/页面 + catalog/配置/设置/字体/处理器/插槽/导航/皮肤/代理/VPN。 */
    static final Set<String> SUPPORTED = Set.of(
            "lifecycle", "lifecycle.visibility", "tasks", "network.events",
            "page.toolbar", "page.edgeToEdge",
            "catalog", "catalog.live", "catalog.loading", "history", "favorites",
            "config", "config.module", "settings", "fonts",
            "skin.exclusive", "vpn.restore", "content.handlers", "slots",
            "detail.slots", "detail.content", "detail.playback", "menus",
            "navigation", "home", "events", "dialogs", "dialogs.catalog");

    private final Context appContext;
    private final VpmRegistry.Record record;
    private final File versionDir;
    private final File dataDir;
    private final File cacheDir;
    private final String processAbi;
    private final VpmTasks tasks;
    private final Context moduleContext;

    VpmEnvironment(Context appContext, File root, VpmRegistry.Record record,
                   File versionDir, String processAbi) {
        this.appContext = appContext;
        this.record = record;
        this.versionDir = versionDir;
        this.processAbi = processAbi;
        this.dataDir = new File(new File(root, "data"), record.id());
        this.cacheDir = new File(appContext.getCacheDir(), "vpm/" + record.id());
        this.tasks = new VpmTasks(appContext);
        this.moduleContext = new ModuleContext(appContext, dataDir, cacheDir, record.id());
    }

    @Override public String moduleId() { return record.id(); }
    @Override public String abi() { return processAbi; }
    @Override public Context context() { return moduleContext; }
    @Override public File assetsDirectory() { return new File(versionDir, "assets"); }
    @Override public File nativeDirectory() { return new File(versionDir, "lib/" + processAbi); }
    @Override public File dataDirectory() {
        dataDir.mkdirs();
        return dataDir;
    }
    @Override public File archive() { return new File(versionDir, "module.vpm"); }
    @Override public HostServices host() { return this; }
    @Override public boolean supports(String capability) { return SUPPORTED.contains(capability); }
    @Override public ModuleTasks tasks() { return tasks; }

    @Override public com.fongmi.vodplus.module.catalog.CatalogHost catalog() {
        return VpmServices.catalog();
    }

    @Override public com.fongmi.vodplus.module.settings.ConfigHost config() {
        return VpmServices.config(appContext, record, versionDir);
    }

    @Override public com.fongmi.vodplus.module.settings.SettingsHost settings() {
        return VpmServices.settings();
    }

    @Override public com.fongmi.vodplus.module.font.FontHost fonts() {
        return VpmServices.fonts(appContext);
    }

    @Override public com.fongmi.vodplus.module.ProxyHost proxy() {
        return VpmProxy.host(appContext, record);
    }

    @Override public com.fongmi.vodplus.module.VpnRestore vpn() {
        return VpmVpn.restore(appContext, record);
    }

    VpmTasks taskScope() { return tasks; }
    VpmRegistry.Record record() { return record; }

    // ---- HostServices ----

    @Override
    public void log(String moduleId, String message) {
        // 只记模块 ID 与模块自报文本并截断；宿主不把订阅/令牌/播放地址写进日志。
        String text = message == null ? "" : message;
        if (text.length() > 512) text = text.substring(0, 512);
        Log.i("VPM", moduleId + " " + text);
    }

    @Override
    public String request(String method, String url, Map<String, String> headers, String body)
            throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setConnectTimeout(15_000);
        connection.setReadTimeout(30_000);
        connection.setRequestMethod(method == null || method.isEmpty() ? "GET" : method);
        if (headers != null) headers.forEach(connection::setRequestProperty);
        if (body != null && !body.isEmpty()) {
            connection.setDoOutput(true);
            try (OutputStream out = connection.getOutputStream()) {
                out.write(body.getBytes(StandardCharsets.UTF_8));
            }
        }
        int code = connection.getResponseCode();
        InputStream input = code >= 400 ? connection.getErrorStream() : connection.getInputStream();
        if (input == null) return "";
        try (InputStream in = input; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            for (int count; (count = in.read(buffer)) != -1; ) {
                if (out.size() + count > 8 * 1024 * 1024)
                    throw new java.io.IOException("响应过大");
                out.write(buffer, 0, count);
            }
            return out.toString(StandardCharsets.UTF_8.name());
        } finally {
            connection.disconnect();
        }
    }

    @Override
    public void registerSource(ModuleSource source) {
        // 阶段1仅登记，不接入站源列表（catalog 未声明）；登记表随停用清除。
        VpmHost.registerSource(record.id(), source);
    }

    @Override
    public void removeSource(String moduleId, String instanceId) {
        VpmHost.removeSource(moduleId, instanceId);
    }

    @Override
    public void showModulePage(String moduleId, String route, String instanceId) {
        VpmRegistry.Record target = VpmHost.find(moduleId);
        if (target == null || !target.enabled)
            throw new UnsupportedOperationException("模块未启用：" + moduleId);
        Intent intent = new Intent();
        intent.setClassName(appContext, "com.fongmi.android.tv.ui.activity.VpmPageActivity");
        intent.putExtra("moduleId", moduleId);
        intent.putExtra("route", route == null ? "" : route);
        intent.putExtra("instanceId", instanceId == null ? "" : instanceId);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        appContext.startActivity(intent);
    }

    /** 文件/缓存/偏好/数据库全部落到模块自己的命名空间，目录隔离防名字冲突（非安全沙箱）。 */
    private static final class ModuleContext extends ContextWrapper {
        private final File dataDir;
        private final File cacheDir;
        private final String moduleId;

        ModuleContext(Context base, File dataDir, File cacheDir, String moduleId) {
            super(base);
            this.dataDir = dataDir;
            this.cacheDir = cacheDir;
            this.moduleId = moduleId;
        }

        @Override public File getFilesDir() {
            dataDir.mkdirs();
            return dataDir;
        }

        @Override public File getCacheDir() {
            cacheDir.mkdirs();
            return cacheDir;
        }

        @Override public File getCodeCacheDir() {
            File dir = new File(cacheDir, "code");
            dir.mkdirs();
            return dir;
        }

        @Override public File getNoBackupFilesDir() {
            File dir = new File(dataDir, "no_backup");
            dir.mkdirs();
            return dir;
        }

        @Override public File getDir(String name, int mode) {
            File dir = new File(dataDir, "app_" + name);
            dir.mkdirs();
            return dir;
        }

        @Override public File getDatabasePath(String name) {
            File dir = new File(dataDir, "databases");
            dir.mkdirs();
            return new File(dir, name);
        }

        @Override public SharedPreferences getSharedPreferences(String name, int mode) {
            return getBaseContext().getSharedPreferences("vpm_" + moduleId + "_" + name, mode);
        }
    }
}
