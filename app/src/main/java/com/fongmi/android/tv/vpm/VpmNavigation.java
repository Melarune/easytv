/* 导航/入口/宿主弹窗白名单：entries 列宿主功能与已启用模块入口；
 * showDialog 只适配站源/配置/历史等有真实宿主流程的面板，其余返回 false。 */
package com.fongmi.android.tv.vpm;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.res.AssetManager;
import android.content.res.Resources;
import android.view.ContextThemeWrapper;

import androidx.core.content.pm.ShortcutInfoCompat;
import androidx.core.content.pm.ShortcutManagerCompat;
import androidx.core.graphics.drawable.IconCompat;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.config.LiveConfig;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.api.config.WallConfig;
import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.vodplus.module.HostDialog;
import com.fongmi.vodplus.module.navigation.NavigationEntry;
import com.fongmi.vodplus.module.navigation.NavigationHost;

import java.io.File;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class VpmNavigation {

    private VpmNavigation() {
    }

    static NavigationHost host(Activity activity, VpmRegistry.Record self) {
        return new NavigationHost() {
            @Override public List<NavigationEntry> entries() {
                List<NavigationEntry> out = new ArrayList<>();
                out.add(entry("host.home", "首页", ""));
                out.add(entry("host.vod", "点播", ""));
                out.add(entry("host.live", "直播", ""));
                out.add(entry("host.search", "搜索", ""));
                out.add(entry("host.history", "历史", ""));
                out.add(entry("host.favorites", "收藏", ""));
                out.add(entry("host.settings", "设置", ""));
                out.add(entry("host.modules", "扩展模块", ""));
                out.add(entry("host.files", "文件", ""));
                for (VpmRegistry.Record record : VpmHost.snapshot()) {
                    if (!record.enabled || record.manifest.entry.isEmpty()) continue;
                    String route = !record.manifest.desktopRoute.isEmpty()
                            ? record.manifest.desktopRoute : record.manifest.homeRoute;
                    if (route.isEmpty()) continue;
                    out.add(new NavigationEntry("module:" + record.id() + ":" + route,
                            record.manifest.name, record.id(), "",
                            record.id().equals(VpmHost.defaultHomeId())));
                }
                return out;
            }

            private NavigationEntry entry(String id, String title, String moduleId) {
                return new NavigationEntry(id, title, moduleId, "", false);
            }

            @Override public void open(String id) {
                openEntry(activity, id);
            }

            @Override public void openLive(String group, String channel) {
                Intent intent = new Intent();
                intent.setClassName(activity, "com.fongmi.android.tv.ui.activity.LiveActivity");
                activity.startActivity(intent);
            }

            @Override public void showAll() {
                // 恢复官方首页（本次任务跳过默认皮肤），保留默认选择。
                Intent intent = new Intent();
                intent.setClassName(activity, "com.fongmi.android.tv.ui.activity.HomeActivity");
                intent.putExtra("vpmRestoreOriginal", true);
                intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP);
                activity.startActivity(intent);
            }

            @Override public boolean isDefaultHome() {
                return self.id().equals(VpmHost.defaultHomeId());
            }

            @Override public void setDefaultHome(boolean enabled) {
                if (enabled && self.manifest.homeRoute.isEmpty()) return;
                VpmHost.setDefaultHomeId(enabled ? self.id() : "");
            }
        };
    }

    static void openEntry(Activity activity, String id) {
        if (id == null) return;
        if (id.startsWith("module:")) {
            String rest = id.substring(7);
            int colon = rest.lastIndexOf(':');
            if (colon <= 0) return;
            Intent intent = new Intent();
            intent.setClassName(activity, "com.fongmi.android.tv.ui.activity.VpmPageActivity");
            intent.putExtra("moduleId", rest.substring(0, colon));
            intent.putExtra("route", rest.substring(colon + 1));
            intent.putExtra("instanceId", "");
            activity.startActivity(intent);
            return;
        }
        String target = switch (id) {
            case "host.home", "host.vod" -> "com.fongmi.android.tv.ui.activity.HomeActivity";
            case "host.live" -> "com.fongmi.android.tv.ui.activity.LiveActivity";
            case "host.search" -> "com.fongmi.android.tv.ui.activity.SearchActivity";
            case "host.history" -> com.fongmi.android.tv.device.DeviceModePolicy.current().isTv()
                    ? "com.fongmi.android.tv.ui.activity.HistoryActivityTv"
                    : "com.fongmi.android.tv.ui.activity.HistoryActivity";
            case "host.favorites" -> "com.fongmi.android.tv.ui.activity.CollectActivity";
            case "host.settings" -> "com.fongmi.android.tv.ui.activity.SettingActivity";
            case "host.modules" -> "com.fongmi.android.tv.ui.activity.VpmManagerActivity";
            case "host.files" -> "com.fongmi.android.tv.ui.activity.FileActivity";
            default -> "";
        };
        if (target.isEmpty()) return;
        Intent intent = new Intent();
        intent.setClassName(activity, target);
        if ("host.home".equals(id) || "host.vod".equals(id))
            intent.putExtra("vpmRestoreOriginal", true);
        activity.startActivity(intent);
    }

    /** 宿主弹窗白名单：站源/配置用真实切换流程，其余未适配返回 false。 */
    static boolean showDialog(Activity activity, VpmPageSession session, String name) {
        if (name == null) return false;
        switch (name) {
            case HostDialog.VOD_SITES -> {
                List<Site> sites = VodConfig.get().getSites().stream()
                        .filter(site -> !site.isHide() && site.isChangeable()).toList();
                if (sites.isEmpty()) return false;
                session.choose("站源", sites.stream().map(Site::getName).toArray(String[]::new),
                        index -> {
                            VodConfig.get().setHome(sites.get(index));
                            VpmHost.emitEvent("site");
                        });
                return true;
            }
            case HostDialog.VOD_CONFIG, HostDialog.LIVE_CONFIG, HostDialog.WALL_CONFIG -> {
                int type = HostDialog.VOD_CONFIG.equals(name) ? 0
                        : HostDialog.LIVE_CONFIG.equals(name) ? 1 : 2;
                List<Config> configs = Config.getAll(type);
                if (configs.isEmpty()) return false;
                session.choose("配置", configs.stream()
                                .map(config -> config.getName().isEmpty()
                                        ? config.getUrl() : config.getName())
                                .toArray(String[]::new),
                        index -> {
                            com.fongmi.android.tv.impl.Callback callback =
                                    new com.fongmi.android.tv.impl.Callback() {};
                            if (type == 0) VodConfig.load(configs.get(index), callback);
                            else if (type == 1) LiveConfig.load(configs.get(index), callback);
                            else WallConfig.load(configs.get(index), callback);
                            VpmHost.emitEvent("config");
                        });
                return true;
            }
            case HostDialog.VOD_HISTORY -> {
                openEntry(activity, "host.history");
                return true;
            }
            case HostDialog.OPEN_LINK -> {
                openEntry(activity, "host.search");
                return true;
            }
            default -> {
                return false;
            }
        }
    }

    /** 桌面快捷方式：指向模块 desktopRoute（无则 homeRoute），停用后打开会被拒。 */
    static void requestShortcut(Activity activity, VpmRegistry.Record record) {
        String route = !record.manifest.desktopRoute.isEmpty()
                ? record.manifest.desktopRoute : record.manifest.homeRoute;
        if (route.isEmpty()) throw new UnsupportedOperationException("模块未声明桌面入口");
        Intent intent = new Intent();
        intent.setClassName(activity, "com.fongmi.android.tv.ui.activity.VpmPageActivity");
        intent.setAction(Intent.ACTION_VIEW);
        intent.putExtra("moduleId", record.id());
        intent.putExtra("route", route);
        intent.putExtra("instanceId", "");
        ShortcutInfoCompat info = new ShortcutInfoCompat.Builder(activity, "vpm-" + record.id())
                .setIcon(IconCompat.createWithResource(activity, R.mipmap.ic_launcher))
                .setIntent(intent)
                .setShortLabel(record.manifest.name)
                .build();
        PendingIntent pending = PendingIntent.getBroadcast(activity, 0,
                new Intent(), PendingIntent.FLAG_IMMUTABLE);
        ShortcutManagerCompat.requestPinShortcut(activity, info, pending.getIntentSender());
    }

    /** 独立运行库资源 Context：加载 assets/runtime-resources.apk 的资源表。 */
    static Context moduleViewContext(Activity activity, VpmLoadedModule loaded) {
        if (!loaded.record.manifest.skinBundled) return activity;
        try {
            File apk = new File(loaded.record.versionDir(VpmHost.rootDir()),
                    "assets/runtime-resources.apk");
            if (!apk.isFile()) return activity;
            AssetManager assets = AssetManager.class.getDeclaredConstructor().newInstance();
            Method addAssetPath = AssetManager.class.getMethod("addAssetPath", String.class);
            addAssetPath.invoke(assets, apk.getAbsolutePath());
            Resources resources = new Resources(assets,
                    activity.getResources().getDisplayMetrics(),
                    activity.getResources().getConfiguration());
            return new ContextThemeWrapper(activity, activity.getTheme()) {
                @Override public Resources getResources() { return resources; }
                @Override public AssetManager getAssets() { return assets; }
                @Override public ClassLoader getClassLoader() { return loaded.classLoader; }
            };
        } catch (Exception e) {
            return activity;
        }
    }

    static Map<String, Integer> themeColors(Activity activity) {
        Map<String, Integer> out = new LinkedHashMap<>();
        android.util.TypedValue value = new android.util.TypedValue();
        int[][] attrs = {
                {android.R.attr.colorPrimary, 0},
                {android.R.attr.colorBackground, 1},
                {android.R.attr.textColorPrimary, 2},
        };
        String[] names = {"primary", "background", "onBackground"};
        for (int i = 0; i < attrs.length; i++) {
            if (activity.getTheme().resolveAttribute(attrs[i][0], value, true))
                out.put(names[i], value.data);
        }
        return out;
    }
}
