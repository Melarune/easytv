/* 一个已装载的模块入口实例及其生命周期状态。
 * 顺序契约（runtime.md）：首次启用 attach→onInstall→onEnable→onHostReady；
 * 冷启动 attach→onHostReady；更新 attach→onUpdate→onHostReady；
 * 停用再启用 onDisable→onEnable→onHostReady。onHostReady 每实例只派发一次。 */
package com.fongmi.android.tv.vpm;

import com.fongmi.vodplus.module.ModuleEntry;

public final class VpmLoadedModule {

    enum Reason { COLD_START, ENABLE, INSTALL, UPDATE, OPEN }

    public final VpmRegistry.Record record;
    public final ModuleEntry entry;
    final VpmEnvironment environment;
    final ClassLoader classLoader;
    private boolean attached;
    private boolean enabledNotified;
    private boolean ready;
    private boolean foreground;
    private boolean closed;

    VpmLoadedModule(VpmRegistry.Record record, ModuleEntry entry, VpmEnvironment environment) {
        this(record, entry, environment, entry.getClass().getClassLoader());
    }

    VpmLoadedModule(VpmRegistry.Record record, ModuleEntry entry, VpmEnvironment environment,
                    ClassLoader classLoader) {
        this.record = record;
        this.entry = entry;
        this.environment = environment;
        this.classLoader = classLoader;
    }

    String id() { return record.id(); }
    boolean isReady() { return ready; }
    boolean isClosed() { return closed; }

    /** 串行派发入口序列；调用方保证在宿主单线程执行器上调用。 */
    synchronized void dispatchStart(Reason reason, int previousVersionCode, boolean hostReady)
            throws Exception {
        if (closed) throw new IllegalStateException("模块实例已关闭");
        if (!attached) {
            entry.attach(environment);
            attached = true;
        }
        boolean lifecycle = record.manifest.lifecycle;
        boolean firstEnable = !record.everEnabled;
        if (firstEnable) entry.onInstall();
        if (reason == Reason.UPDATE && previousVersionCode > 0
                && previousVersionCode != record.manifest.versionCode) {
            entry.onUpdate(previousVersionCode);
        }
        if (lifecycle && (firstEnable || reason == Reason.INSTALL || reason == Reason.ENABLE)
                && !enabledNotified) {
            entry.onEnable();
            enabledNotified = true;
        }
        // 非 lifecycle 模块只在打开路由时装载，不主动派发 onHostReady；
        // lifecycle 模块在宿主就绪后派发一次，冷启动/更新/启用均不重复。
        if (lifecycle && hostReady && !ready) {
            entry.onHostReady();
            ready = true;
        }
    }

    /** 宿主就绪或模块后启用时补发 onHostReady（去重）。 */
    synchronized void dispatchHostReady() throws Exception {
        if (closed || !attached || ready || !record.manifest.lifecycle) return;
        entry.onHostReady();
        ready = true;
    }

    synchronized void dispatchForeground(boolean visible) {
        if (closed || !ready || foreground == visible) return;
        foreground = visible;
        try {
            if (visible) entry.onHostForeground();
            else entry.onHostBackground();
        } catch (RuntimeException ignored) {
            // 前后台通知失败不拖垮宿主调度。
        }
    }

    synchronized void dispatchTrimMemory(int level) {
        if (closed || !ready) return;
        try {
            entry.onTrimMemory(level);
        } catch (RuntimeException ignored) {
        }
    }

    /** 停用：先使任务作用域失效，再通知入口；实例随后关闭丢弃，再启用时重新 attach。 */
    synchronized void dispatchDisable() {
        environment.taskScope().invalidate();
        if (attached && !closed) {
            try {
                entry.onDisable();
            } catch (Exception | LinkageError ignored) {
            }
        }
        ready = false;
        foreground = false;
        enabledNotified = false;
    }

    synchronized void dispatchUninstall() {
        environment.taskScope().invalidate();
        if (attached && !closed) {
            try {
                entry.onUninstall();
            } catch (Exception | LinkageError ignored) {
            }
        }
    }

    synchronized void close() {
        if (closed) return;
        closed = true;
        environment.taskScope().invalidate();
        try {
            entry.close();
        } catch (Exception | LinkageError ignored) {
        }
    }
}
