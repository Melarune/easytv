/* VPM 宿主门面：注册表、装载、生命周期派发、启停与卸载的统一入口。
 * 仓库锁只保护索引；模块代码在单线程执行器上串行派发，页面创建回主线程。 */
package com.fongmi.android.tv.vpm;

import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.util.Log;

import com.fongmi.vodplus.module.ModuleEntry;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.vodplus.module.ModuleSource;
import com.fongmi.vodplus.module.SourceRequest;
import com.github.catvod.crawler.Spider;
import com.github.catvod.crawler.SpiderNull;

import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

public final class VpmHost {

    public interface Callback<T> {
        void onSuccess(T value);
        void onFailure(Throwable error);
    }

    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "vpm-host");
        thread.setDaemon(true);
        return thread;
    });
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Map<String, VpmLoadedModule> LOADED = new ConcurrentHashMap<>();
    private static final Map<String, Map<String, ModuleSource>> SOURCES = new ConcurrentHashMap<>();
    private static final Set<VpmPageSession> SESSIONS = ConcurrentHashMap.newKeySet();
    private static final Map<String, Spider> SPIDERS = new ConcurrentHashMap<>();
    private static final Map<String, Set<Runnable>> EVENT_LISTENERS = new ConcurrentHashMap<>();
    private static final Set<Runnable> CHANGE_LISTENERS = ConcurrentHashMap.newKeySet();

    private static volatile Context appContext;
    private static volatile VpmRegistry registry;
    private static volatile VpmInstaller installer;
    private static volatile boolean hostReady;
    private static volatile int visibleActivities;
    private static volatile boolean foreground;

    private VpmHost() {
    }

    /** App 启动时调用：只主动装载启用且声明 lifecycle 的模块，菜单型模块打开路由才加载。 */
    public static synchronized void init(Context context) {
        if (appContext != null) return;
        appContext = context.getApplicationContext();
        File root = new File(appContext.getFilesDir(), "vpm");
        registry = new VpmRegistry(root);
        installer = new VpmInstaller(root, registry, processAbi());
        WORKER.execute(() -> {
            registry.load();
            hostReady = true;
            for (VpmRegistry.Record record : registry.enabledSnapshot()) {
                if (!record.manifest.lifecycle || record.manifest.entry.isEmpty()) continue;
                try {
                    loadInternal(record, VpmLoadedModule.Reason.COLD_START, 0);
                } catch (Throwable e) {
                    Log.w("VPM", "lifecycle load failed id=" + record.id()
                            + " error=" + e.getClass().getSimpleName());
                }
            }
            refreshModuleSites();
            dispatchForegroundIfNeeded();
        });
    }

    public static boolean isForeground() { return foreground; }

    public static boolean isInitialized() {
        return appContext != null;
    }

    public static List<VpmRegistry.Record> snapshot() {
        return registry == null ? List.of() : registry.snapshot();
    }

    public static VpmRegistry.Record find(String id) {
        return registry == null ? null : registry.find(id);
    }

    public static int count() {
        return registry == null ? 0 : registry.count();
    }

    public static String processAbi() {
        String[] abis = Process.is64Bit() ? Build.SUPPORTED_64_BIT_ABIS : Build.SUPPORTED_32_BIT_ABIS;
        if (abis != null && abis.length > 0) return abis[0];
        return Build.SUPPORTED_ABIS.length > 0 ? Build.SUPPORTED_ABIS[0] : "any";
    }

    // ---- 安装 ----

    public static void prepareInstall(InputStream input, Callback<VpmInstaller.Prepared> callback) {
        WORKER.execute(() -> {
            try {
                VpmInstaller.Prepared prepared = installer.prepare(input);
                MAIN.post(() -> callback.onSuccess(prepared));
            } catch (Throwable e) {
                MAIN.post(() -> callback.onFailure(e));
            }
        });
    }

    public static void abortInstall(VpmInstaller.Prepared prepared) {
        WORKER.execute(() -> installer.abort(prepared));
    }

    /**
     * 提交已确认信任的安装。覆盖更新先停用旧实例并失效其页面会话；
     * 含原生库/浏览器且旧实例在运行的模块拒绝热更新（需重启），旧版保留。
     */
    public static void commitInstall(VpmInstaller.Prepared prepared,
                                     Callback<VpmRegistry.Record> callback) {
        WORKER.execute(() -> {
            try {
                VpmRegistry.Record existing = prepared.existing;
                int previousVersion = existing == null ? 0 : existing.manifest.versionCode;
                VpmLoadedModule old = LOADED.get(prepared.pack.manifest.id);
                if (old != null && existing != null
                        && (existing.manifest.kindContains("native")
                        || existing.manifest.kindContains("browser"))) {
                    installer.abort(prepared);
                    throw new IllegalStateException("该模块含原生库且正在运行，更新需完整退出应用后重试");
                }
                checkHandlerConflict(prepared.pack.manifest, prepared.existing != null
                        && prepared.existing.enabled);
                if (old != null) unloadInternal(old, true);
                VpmRegistry.Record record = installer.commit(prepared);
                if (!record.enabled) {
                    // 新装完整皮肤与已有皮肤互斥时保持停用，用户在管理页确认切换。
                } else if (record.manifest.skinExclusive && existing == null
                        && enabledSkinExcluding(record.id()) != null) {
                    registry.setEnabled(record.id(), false);
                    record.enabled = false;
                }
                refreshModuleSites();
                emitEvent("modules");
                if (record.enabled && record.manifest.lifecycle
                        && !record.manifest.entry.isEmpty()) {
                    loadInternal(record,
                            existing == null ? VpmLoadedModule.Reason.INSTALL
                                    : VpmLoadedModule.Reason.UPDATE,
                            previousVersion);
                }
                MAIN.post(() -> callback.onSuccess(record));
            } catch (Throwable e) {
                MAIN.post(() -> callback.onFailure(e));
            }
        });
    }

    // ---- 启停 / 卸载 ----

    public static void setEnabled(String id, boolean enabled, Callback<Boolean> callback) {
        WORKER.execute(() -> {
            try {
                VpmRegistry.Record record = registry.find(id);
                if (record == null) throw new IllegalArgumentException("模块不存在");
                if (enabled) checkHandlerConflict(record.manifest, true);
                if (enabled && record.manifest.skinExclusive) {
                    VpmRegistry.Record other = enabledSkinExcluding(id);
                    if (other != null) {
                        // 互斥切换：停用旧皮肤，默认首页随之转移（用户显式启用即确认）。
                        registry.setEnabled(other.id(), false);
                        other.enabled = false;
                        VpmLoadedModule oldLoaded = LOADED.get(other.id());
                        if (oldLoaded != null) unloadInternal(oldLoaded, true);
                        SOURCES.remove(other.id());
                        if (other.id().equals(defaultHomeId())) setDefaultHomeId(id);
                    }
                }
                registry.setEnabled(id, enabled);
                record.enabled = enabled;
                if (!enabled) {
                    VpmLoadedModule loaded = LOADED.get(id);
                    if (loaded != null) unloadInternal(loaded, true);
                    SOURCES.remove(id);
                    SPIDERS.keySet().removeIf(key -> key.startsWith("vpm:" + id + ":"));
                    if (id.equals(defaultHomeId())) setDefaultHomeId("");
                    VpmVpn.Service.stop(appContext, id);
                    VpmProxy.disconnect(id);
                    VpmServices.restorePreviousConfig(appContext, id);
                } else if (record.manifest.lifecycle && !record.manifest.entry.isEmpty()) {
                    loadInternal(record, VpmLoadedModule.Reason.ENABLE, 0);
                }
                refreshModuleSites();
                emitEvent("modules");
                MAIN.post(() -> callback.onSuccess(enabled));
            } catch (Throwable e) {
                MAIN.post(() -> callback.onFailure(e));
            }
        });
    }

    /** 卸载：先停用并撤销页面会话，再删版本目录；数据按用户选择保留或删除。 */
    public static void uninstall(String id, boolean deleteData, Callback<Boolean> callback) {
        WORKER.execute(() -> {
            try {
                VpmRegistry.Record record = registry.find(id);
                if (record == null) throw new IllegalArgumentException("模块不存在");
                VpmLoadedModule loaded = LOADED.get(id);
                if (loaded == null && !record.manifest.entry.isEmpty() && record.enabled) {
                    // onUninstall 不能依赖已停用实例驻留；未装载时尝试装载一次再通知，失败不阻断卸载。
                    try {
                        loaded = loadInternal(record, VpmLoadedModule.Reason.OPEN, 0);
                    } catch (Throwable ignored) {
                        loaded = null;
                    }
                }
                invalidateSessions(id);
                if (loaded != null) {
                    loaded.dispatchUninstall();
                    LOADED.remove(id);
                    loaded.close();
                }
                SOURCES.remove(id);
                SPIDERS.keySet().removeIf(key -> key.startsWith("vpm:" + id + ":"));
                if (id.equals(defaultHomeId())) setDefaultHomeId("");
                VpmVpn.Service.stop(appContext, id);
                VpmProxy.disconnect(id);
                VpmServices.restorePreviousConfig(appContext, id);
                registry.remove(id);
                refreshModuleSites();
                emitEvent("modules");
                VpmInstaller.deleteTree(new File(
                        new File(registry.root(), "versions"), id));
                if (deleteData) deleteModuleData(id);
                MAIN.post(() -> callback.onSuccess(true));
            } catch (Throwable e) {
                MAIN.post(() -> callback.onFailure(e));
            }
        });
    }

    private static void deleteModuleData(String id) {
        VpmInstaller.deleteTree(new File(new File(registry.root(), "data"), id));
        VpmInstaller.deleteTree(new File(appContext.getCacheDir(), "vpm/" + id));
        File prefsDir = new File(appContext.getApplicationInfo().dataDir, "shared_prefs");
        File[] prefs = prefsDir.listFiles((dir, name) ->
                name.startsWith("vpm_" + id + "_") && name.endsWith(".xml"));
        if (prefs != null) {
            for (File pref : prefs) {
                String name = pref.getName().substring(0, pref.getName().length() - 4);
                appContext.getSharedPreferences(name, Context.MODE_PRIVATE)
                        .edit().clear().commit();
                appContext.deleteSharedPreferences(name);
            }
        }
    }

    // ---- 页面装载 ----

    /** 打开独立页面前装载入口（菜单型模块在此才加载）；回调在主线程。 */
    public static void loadForPage(String id, Callback<VpmLoadedModule> callback) {
        WORKER.execute(() -> {
            try {
                VpmRegistry.Record record = registry.find(id);
                if (record == null) throw new IllegalArgumentException("模块不存在");
                if (!record.enabled) throw new IllegalStateException("模块已停用");
                if (record.manifest.entry.isEmpty())
                    throw new IllegalStateException("该模块没有可打开的页面");
                VpmLoadedModule loaded = loadInternal(record, VpmLoadedModule.Reason.OPEN, 0);
                MAIN.post(() -> callback.onSuccess(loaded));
            } catch (Throwable e) {
                MAIN.post(() -> callback.onFailure(e));
            }
        });
    }

    static void registerSession(VpmPageSession session) {
        SESSIONS.add(session);
    }

    static void unregisterSession(VpmPageSession session) {
        SESSIONS.remove(session);
    }

    private static void invalidateSessions(String moduleId) {
        for (VpmPageSession session : SESSIONS) {
            if (session.moduleId().equals(moduleId)) {
                MAIN.post(session::invalidateFromHost);
            }
        }
    }

    // ---- 前后台 / 内存 ----

    public static void onActivityStarted() {
        visibleActivities++;
        if (visibleActivities == 1) {
            foreground = true;
            WORKER.execute(VpmHost::dispatchForegroundIfNeeded);
        }
    }

    public static void onActivityStopped() {
        visibleActivities = Math.max(0, visibleActivities - 1);
        if (visibleActivities == 0 && foreground) {
            foreground = false;
            WORKER.execute(() -> {
                for (VpmLoadedModule loaded : LOADED.values()) loaded.dispatchForeground(false);
            });
        }
    }

    public static void onTrimMemory(int level) {
        if (appContext == null) return;
        WORKER.execute(() -> {
            for (VpmLoadedModule loaded : LOADED.values()) loaded.dispatchTrimMemory(level);
        });
    }

    private static void dispatchForegroundIfNeeded() {
        if (!foreground) return;
        for (VpmLoadedModule loaded : LOADED.values()) loaded.dispatchForeground(true);
    }

    // ---- 内容源（阶段2：映射进站源列表） ----

    /** 模块站源键：vpm:<moduleId>:<instanceId>，与配置站源命名空间隔离。 */
    public static String sourceKey(String moduleId, String instanceId) {
        return "vpm:" + moduleId + ":" + (instanceId == null ? "" : instanceId);
    }

    public static boolean isModuleSite(String key) {
        return key != null && key.startsWith("vpm:");
    }

    public static String moduleIdOfSite(String key) {
        if (!isModuleSite(key)) return "";
        String rest = key.substring(4);
        int colon = rest.indexOf(':');
        return colon > 0 ? rest.substring(0, colon) : "";
    }

    public static String instanceIdOfSite(String key) {
        if (!isModuleSite(key)) return "";
        String rest = key.substring(4);
        int colon = rest.indexOf(':');
        return colon >= 0 ? rest.substring(colon + 1) : "";
    }

    static void registerSource(String moduleId, ModuleSource source) {
        if (source == null || source.instanceId == null) return;
        SOURCES.computeIfAbsent(moduleId, key -> new ConcurrentHashMap<>())
                .put(source.instanceId, source);
        SPIDERS.remove(sourceKey(moduleId, source.instanceId));
        refreshModuleSites();
        emitEvent("site");
    }

    static void removeSource(String moduleId, String instanceId) {
        Map<String, ModuleSource> byInstance = SOURCES.get(moduleId);
        if (byInstance != null) byInstance.remove(instanceId);
        SPIDERS.remove(sourceKey(moduleId, instanceId));
        refreshModuleSites();
        emitEvent("site");
    }

    /** 当前启用模块注册的站源（映射为 type=3 Spider 站点，可搜索/详情/播放）。 */
    public static List<Site> moduleSites() {
        List<Site> out = new ArrayList<>();
        for (Map.Entry<String, Map<String, ModuleSource>> entry : SOURCES.entrySet()) {
            VpmRegistry.Record record = find(entry.getKey());
            if (record == null || !record.enabled) continue;
            for (ModuleSource source : entry.getValue().values()) {
                Site site = new Site();
                site.setKey(sourceKey(entry.getKey(), source.instanceId));
                site.setName(source.name == null || source.name.isEmpty()
                        ? record.manifest.name : source.name);
                site.setApi(source.api == null ? "" : source.api);
                site.setExt(source.extension == null ? "" : source.extension);
                site.setType(3);
                site.setSearchable(1);
                site.setChangeable(1);
                out.add(site);
            }
        }
        out.sort(java.util.Comparator.comparing(Site::getKey));
        return out;
    }

    public static void refreshModuleSitesPublic() {
        refreshModuleSites();
    }

    public static String moduleConfigJson(String url) {
        return VpmServices.moduleConfigJson(appContext, url);
    }

    static void refreshModuleSites() {
        try {
            VodConfig.get().refreshModuleSites(moduleSites());
        } catch (Throwable ignored) {
            // 配置尚未初始化时静默，initSite 后会再次刷新。
        }
    }

    /**
     * 模块站源的 Spider：优先 entry.engine()，其次模块 dex 内的 csp_ 类
     * （com.github.catvod.spider.<api 后缀>，与 JarLoader 同约定）。
     * 模块未装载时先装载入口（站源被选中即实际使用）。
     */
    public static Spider spiderFor(Site site) {
        String key = site.getKey();
        Spider cached = SPIDERS.get(key);
        if (cached != null) return cached;
        String moduleId = moduleIdOfSite(key);
        VpmRegistry.Record record = find(moduleId);
        if (record == null || !record.enabled) return new SpiderNull();
        try {
            VpmLoadedModule loaded = LOADED.get(moduleId);
            if (loaded == null) {
                // Spider 调用在工作线程；装载需串行，同步等待宿主执行器。
                java.util.concurrent.Future<VpmLoadedModule> future = WORKER.submit(
                        () -> loadInternal(record, VpmLoadedModule.Reason.OPEN, 0));
                loaded = future.get(30, java.util.concurrent.TimeUnit.SECONDS);
            }
            Spider spider = null;
            var engine = loaded.entry.engine();
            if (engine != null) {
                SourceRequest request = new SourceRequest(key, site.getApi(), site.getExt(), "", "");
                if (engine.supports(request)) spider = engine.create(request);
            }
            if (spider == null && site.getApi().startsWith("csp_")) {
                String className = "com.github.catvod.spider." + site.getApi().substring(4);
                spider = (Spider) loaded.classLoader.loadClass(className)
                        .getDeclaredConstructor().newInstance();
            }
            if (spider == null) return new SpiderNull();
            spider.siteKey = key;
            spider.init(appContext, site.getExt());
            SPIDERS.put(key, spider);
            return spider;
        } catch (Throwable e) {
            Log.w("VPM", "spider failed id=" + moduleId + " error=" + e.getClass().getSimpleName());
            return new SpiderNull();
        }
    }

    // ---- 处理器冲突 / 皮肤互斥 ----

    static VpmRegistry.Record enabledSkinExcluding(String moduleId) {
        for (VpmRegistry.Record record : snapshot()) {
            if (record.enabled && record.manifest.skinExclusive
                    && !record.id().equals(moduleId)) return record;
        }
        return null;
    }

    /** 内置类型独占：与已启用模块冲突时拒绝启用/冲突更新。 */
    static void checkHandlerConflict(VpmManifest manifest, boolean willBeEnabled) {
        if (!willBeEnabled || manifest.handlers.isEmpty()) return;
        for (VpmRegistry.Record record : snapshot()) {
            if (!record.enabled || record.id().equals(manifest.id)) continue;
            String conflict = VpmContentRule.conflict(manifest.handlers, record.manifest.handlers);
            if (!conflict.isEmpty()) throw new IllegalStateException(
                    "内容类型 " + conflict + " 已被模块 " + record.manifest.name + " 占用");
        }
    }

    /** 已启用模块的全部处理器规则（清单预解析，不加载代码）。 */
    public static List<VpmContentRule> handlerRules() {
        List<VpmContentRule> out = new ArrayList<>();
        for (VpmRegistry.Record record : snapshot()) {
            if (record.enabled) out.addAll(record.manifest.handlers);
        }
        return out;
    }

    // ---- 默认首页 / 事件 ----

    private static android.content.SharedPreferences hostPrefs() {
        return appContext.getSharedPreferences("vpm_host", Context.MODE_PRIVATE);
    }

    public static boolean tabEnabled(String moduleId) {
        return appContext != null && hostPrefs().getBoolean("tab_" + moduleId, false);
    }

    public static void setTabEnabled(String moduleId, boolean enabled) {
        if (appContext == null) return;
        hostPrefs().edit().putBoolean("tab_" + moduleId, enabled).apply();
        emitEvent("navigation");
        emitEvent("modules");
    }

    /** 已启用且用户勾选 Tab 的模块（路由取 desktopRoute/homeRoute）。 */
    public static java.util.List<VpmRegistry.Record> tabModules() {
        java.util.List<VpmRegistry.Record> out = new ArrayList<>();
        for (VpmRegistry.Record record : snapshot()) {
            if (record.enabled && tabEnabled(record.id())
                    && (!record.manifest.desktopRoute.isEmpty()
                    || !record.manifest.homeRoute.isEmpty())) out.add(record);
        }
        return out;
    }

    public static void requestDesktopShortcut(android.app.Activity activity,
                                              VpmRegistry.Record record) {
        VpmNavigation.requestShortcut(activity, record);
    }

    public static String defaultHomeId() {
        return appContext == null ? "" : hostPrefs().getString("default_home", "");
    }

    public static void setDefaultHomeId(String moduleId) {
        if (appContext == null) return;
        hostPrefs().edit().putString("default_home", moduleId == null ? "" : moduleId).apply();
        // 桌面长按「原始首页」：临时跳过皮肤，不清除默认选择；取消默认后移除。
        try {
            if (moduleId == null || moduleId.isEmpty()) {
                androidx.core.content.pm.ShortcutManagerCompat.removeDynamicShortcuts(
                        appContext, java.util.List.of("vpm-original-home"));
            } else {
                Intent intent = new Intent();
                intent.setClassName(appContext, "com.fongmi.android.tv.ui.activity.HomeActivity");
                intent.setAction(Intent.ACTION_VIEW);
                intent.putExtra("vpmRestoreOriginal", true);
                var info = new androidx.core.content.pm.ShortcutInfoCompat.Builder(
                        appContext, "vpm-original-home")
                        .setIcon(androidx.core.graphics.drawable.IconCompat.createWithResource(
                                appContext, com.fongmi.android.tv.R.mipmap.ic_launcher))
                        .setIntent(intent)
                        .setShortLabel(appContext.getString(
                                com.fongmi.android.tv.R.string.vpm_restore_home))
                        .build();
                androidx.core.content.pm.ShortcutManagerCompat.setDynamicShortcuts(
                        appContext, java.util.List.of(info));
            }
        } catch (RuntimeException ignored) {
        }
        emitEvent("home");
        emitEvent("navigation");
    }

    /** 默认首页模块（启用且声明 homeRoute）；无效时返回 null 回退官方首页。 */
    public static VpmRegistry.Record defaultHome() {
        String id = defaultHomeId();
        if (id.isEmpty()) return null;
        VpmRegistry.Record record = find(id);
        return record != null && record.enabled && !record.manifest.homeRoute.isEmpty()
                ? record : null;
    }

    public static void emitEvent(String event) {
        Set<Runnable> listeners = EVENT_LISTENERS.get(event);
        if (listeners != null) {
            for (Runnable listener : listeners) MAIN.post(listener);
        }
        if ("modules".equals(event)) {
            for (Runnable listener : CHANGE_LISTENERS) MAIN.post(listener);
        }
    }

    static AutoCloseable listenEvent(String event, Runnable callback) {
        EVENT_LISTENERS.computeIfAbsent(event, key -> ConcurrentHashMap.newKeySet()).add(callback);
        return () -> {
            Set<Runnable> listeners = EVENT_LISTENERS.get(event);
            if (listeners != null) listeners.remove(callback);
        };
    }

    public static AutoCloseable onModulesChanged(Runnable callback) {
        CHANGE_LISTENERS.add(callback);
        return () -> CHANGE_LISTENERS.remove(callback);
    }

    public static File rootDir() {
        return registry == null ? new File(appContext.getFilesDir(), "vpm") : registry.root();
    }

    static Context appContext() {
        return appContext;
    }

    /** 同步装载（工作线程调用）：详情插槽/处理器打开前确保入口可用。 */
    static VpmLoadedModule loadSync(String moduleId) throws Exception {
        VpmLoadedModule loaded = LOADED.get(moduleId);
        if (loaded != null && !loaded.isClosed()) return loaded;
        VpmRegistry.Record record = find(moduleId);
        if (record == null || !record.enabled) throw new IllegalStateException("模块未启用");
        return WORKER.submit(() -> loadInternal(record, VpmLoadedModule.Reason.OPEN, 0))
                .get(30, java.util.concurrent.TimeUnit.SECONDS);
    }

    // ---- 内部装载 ----

    private static VpmLoadedModule loadInternal(VpmRegistry.Record record,
                                                VpmLoadedModule.Reason reason,
                                                int previousVersion) throws Exception {
        VpmLoadedModule existing = LOADED.get(record.id());
        if (existing != null && existing.record.digest.equals(record.digest)
                && !existing.isClosed()) {
            existing.dispatchStart(reason, previousVersion, hostReady);
            registry.markEverEnabled(record.id());
            dispatchForegroundIfNeeded();
            return existing;
        }
        if (existing != null) unloadInternal(existing, true);
        File versionDir = record.versionDir(registry.root());
        File archive = new File(versionDir, "module.vpm");
        if (!archive.isFile()) throw new IllegalStateException("模块文件缺失，请重新安装");
        archive.setReadOnly();
        File codeCache = new File(appContext.getCodeCacheDir(), "vpm/" + record.id());
        codeCache.mkdirs();
        File nativeDir = new File(versionDir, "lib/" + processAbi());
        VpmClassLoader loader = new VpmClassLoader(
                archive.getPath(), codeCache.getPath(),
                nativeDir.isDirectory() ? nativeDir.getPath() : null,
                ModuleEntry.class.getClassLoader());
        ModuleEntry entry = (ModuleEntry) loader.loadClass(record.manifest.entry)
                .getDeclaredConstructor().newInstance();
        VpmEnvironment environment = new VpmEnvironment(
                appContext, registry.root(), record, versionDir, processAbi());
        VpmLoadedModule loaded = new VpmLoadedModule(record, entry, environment, loader);
        try {
            loaded.dispatchStart(reason, previousVersion, hostReady);
        } catch (Throwable e) {
            loaded.close();
            // 装载失败的 lifecycle 模块自动停用，避免每次启动反复崩溃式重试。
            if (record.manifest.lifecycle) {
                registry.setEnabled(record.id(), false);
                record.enabled = false;
            }
            if (e instanceof Exception exception) throw exception;
            throw new IllegalStateException("模块装载失败：" + e.getClass().getSimpleName(), e);
        }
        LOADED.put(record.id(), loaded);
        registry.markEverEnabled(record.id());
        dispatchForegroundIfNeeded();
        return loaded;
    }

    private static void unloadInternal(VpmLoadedModule loaded, boolean notifyDisable) {
        invalidateSessions(loaded.id());
        LOADED.remove(loaded.id());
        if (notifyDisable) loaded.dispatchDisable();
        loaded.close();
    }

    static void postMain(Runnable runnable) {
        MAIN.post(runnable);
    }

    static ExecutorService worker() {
        return WORKER;
    }

    /** 测试/诊断用：当前已装载模块 ID 集合。 */
    static Set<String> loadedIds() {
        return Set.copyOf(LOADED.keySet());
    }

    public static void runOnWorker(Runnable runnable, Consumer<Throwable> failure) {
        WORKER.execute(() -> {
            try {
                runnable.run();
            } catch (Throwable e) {
                MAIN.post(() -> failure.accept(e));
            }
        });
    }
}
