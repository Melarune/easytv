/* 模块共享任务作用域：属于本次启用周期，停用/卸载/换版时整体失效，
 * 旧句柄取消后不再产生结果。并发与待执行量有上限，防模块无限排队。 */
package com.fongmi.android.tv.vpm;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;

import com.fongmi.vodplus.module.ModuleTasks;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

final class VpmTasks implements ModuleTasks {

    private static final int MAX_PENDING = 128;
    private static final ScheduledExecutorService POOL =
            Executors.newScheduledThreadPool(4, runnable -> {
                Thread thread = new Thread(runnable, "vpm-tasks");
                thread.setDaemon(true);
                return thread;
            });

    private final Context appContext;
    private final AtomicBoolean active = new AtomicBoolean(true);
    private final Set<Future<?>> futures = ConcurrentHashMap.newKeySet();
    private final Set<ConnectivityManager.NetworkCallback> callbacks = ConcurrentHashMap.newKeySet();

    VpmTasks(Context appContext) {
        this.appContext = appContext;
    }

    @Override
    public boolean isActive() {
        return active.get();
    }

    @Override
    public Handle schedule(Runnable action, long delay, TimeUnit unit) {
        return submit(() -> POOL.schedule(guard(action), Math.max(0, delay), unit));
    }

    @Override
    public Handle scheduleAtFixedRate(Runnable action, long initialDelay, long period, TimeUnit unit) {
        if (period <= 0) throw new IllegalArgumentException("周期必须为正");
        // fixedDelay 保证同一任务不重叠、错过的周期合并，与协议约定一致。
        return submit(() -> POOL.scheduleWithFixedDelay(
                guard(action), Math.max(0, initialDelay), period, unit));
    }

    @Override
    public Handle onNetworkChanged(Consumer<Boolean> listener) {
        if (!active.get()) return cancelled();
        ConnectivityManager manager = appContext == null ? null
                : (ConnectivityManager) appContext.getSystemService(Context.CONNECTIVITY_SERVICE);
        if (manager == null) {
            POOL.execute(() -> {
                if (active.get()) listener.accept(false);
            });
            return cancelled();
        }
        ConnectivityManager.NetworkCallback callback = new ConnectivityManager.NetworkCallback() {
            @Override public void onAvailable(Network network) { report(true); }
            @Override public void onLost(Network network) { report(hasDefaultNetwork(manager)); }
            private void report(boolean available) {
                if (active.get()) POOL.execute(() -> {
                    if (active.get()) listener.accept(available);
                });
            }
        };
        callbacks.add(callback);
        try {
            manager.registerNetworkCallback(new NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(), callback);
        } catch (RuntimeException e) {
            callbacks.remove(callback);
            throw e;
        }
        // 首次订阅先报告当前有无默认网络。
        POOL.execute(() -> {
            if (active.get()) listener.accept(hasDefaultNetwork(manager));
        });
        AtomicBoolean closed = new AtomicBoolean();
        return () -> {
            if (!closed.compareAndSet(false, true)) return;
            callbacks.remove(callback);
            try {
                manager.unregisterNetworkCallback(callback);
            } catch (RuntimeException ignored) {
            }
        };
    }

    @Override
    public void cancelAll() {
        for (Future<?> future : futures) future.cancel(false);
        futures.clear();
        ConnectivityManager manager = appContext == null ? null
                : (ConnectivityManager) appContext.getSystemService(Context.CONNECTIVITY_SERVICE);
        for (ConnectivityManager.NetworkCallback callback : callbacks) {
            if (manager != null) {
                try {
                    manager.unregisterNetworkCallback(callback);
                } catch (RuntimeException ignored) {
                }
            }
        }
        callbacks.clear();
    }

    /** 停用/卸载/换版：作用域失效，之后提交的任务直接丢弃。 */
    void invalidate() {
        active.set(false);
        cancelAll();
    }

    private Runnable guard(Runnable action) {
        return () -> {
            if (active.get()) action.run();
        };
    }

    private interface Submission {
        Future<?> submit();
    }

    private Handle submit(Submission submission) {
        if (!active.get()) return cancelled();
        futures.removeIf(Future::isDone);
        if (futures.size() >= MAX_PENDING)
            throw new IllegalStateException("模块待执行任务过多");
        Future<?> future = submission.submit();
        futures.add(future);
        if (!active.get()) future.cancel(false);
        return () -> {
            future.cancel(false);
            futures.remove(future);
        };
    }

    private Handle cancelled() {
        return () -> { };
    }

    private boolean hasDefaultNetwork(ConnectivityManager manager) {
        try {
            Network network = manager.getActiveNetwork();
            if (network == null) return false;
            NetworkCapabilities caps = manager.getNetworkCapabilities(network);
            return caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        } catch (RuntimeException e) {
            return false;
        }
    }
}
