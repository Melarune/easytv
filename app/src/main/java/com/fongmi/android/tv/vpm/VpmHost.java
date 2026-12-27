/* VPM 宿主门面：注册表、装载、生命周期派发、启停与卸载的统一入口。
 * 仓库锁只保护索引；模块代码在单线程执行器上串行派发，页面创建回主线程。 */
package com.fongmi.android.tv.vpm;

import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.util.Log;

import com.fongmi.vodplus.module.ModuleEntry;
import com.fongmi.vodplus.module.ModuleSource;

import java.io.File;
import java.io.InputStream;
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
            dispatchForegroundIfNeeded();
        });
    }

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
                if (old != null) unloadInternal(old, true);
                VpmRegistry.Record record = installer.commit(prepared);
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
                registry.setEnabled(id, enabled);
                record.enabled = enabled;
                if (!enabled) {
                    VpmLoadedModule loaded = LOADED.get(id);
                    if (loaded != null) unloadInternal(loaded, true);
                    SOURCES.remove(id);
                } else if (record.manifest.lifecycle && !record.manifest.entry.isEmpty()) {
                    loadInternal(record, VpmLoadedModule.Reason.ENABLE, 0);
                }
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
                registry.remove(id);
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

    // ---- 内容源登记（阶段1不接入站源列表） ----

    static void registerSource(String moduleId, ModuleSource source) {
        SOURCES.computeIfAbsent(moduleId, key -> new ConcurrentHashMap<>())
                .put(source.instanceId, source);
    }

    static void removeSource(String moduleId, String instanceId) {
        Map<String, ModuleSource> byInstance = SOURCES.get(moduleId);
        if (byInstance != null) byInstance.remove(instanceId);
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
        VpmLoadedModule loaded = new VpmLoadedModule(record, entry, environment);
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
