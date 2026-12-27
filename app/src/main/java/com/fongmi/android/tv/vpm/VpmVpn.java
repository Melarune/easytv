/* VPN 宿主：系统授权只在页面主动 start 时申请；恢复只限用户 allowRestore 且上次
 * 成功建立 TUN 的同发布者模块，首次不静默、撤销/主动断开后不抢占。 */
package com.fongmi.android.tv.vpm;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.VpnService;
import android.os.Build;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;

import com.fongmi.vodplus.module.VpnControl;
import com.fongmi.vodplus.module.VpnHost;
import com.fongmi.vodplus.module.VpnRestore;
import com.fongmi.vodplus.module.VpnSession;

import java.io.IOException;
import java.net.DatagramSocket;
import java.net.Socket;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

public final class VpmVpn {

    private VpmVpn() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("vpm_vpn_restore", Context.MODE_PRIVATE);
    }

    static void allow(Context context, String id, String signer, boolean value) {
        prefs(context).edit().putString("allow." + id, value ? signer : "").apply();
    }

    static boolean allowed(Context context, String id, String signer) {
        return signer != null && !signer.isEmpty()
                && signer.equals(prefs(context).getString("allow." + id, ""));
    }

    static void connected(Context context, String id, String signer) {
        prefs(context).edit().putString("connected", id + "/" + signer).apply();
    }

    static void clearConnected(Context context, String id) {
        if (prefs(context).getString("connected", "").startsWith(id + "/"))
            prefs(context).edit().remove("connected").apply();
    }

    /** 恢复状态机（纯判定，可单测）：许可/上次成功/前台/授权/占用依次检查。 */
    static VpnRestore.Result check(boolean allowed, boolean lastConnected, boolean foreground,
                                   boolean authorized, boolean busy) {
        if (!allowed || !lastConnected) return VpnRestore.Result.DISABLED;
        if (!foreground) return VpnRestore.Result.NOT_FOREGROUND;
        if (!authorized) return VpnRestore.Result.NOT_AUTHORIZED;
        if (busy) return VpnRestore.Result.BUSY;
        return VpnRestore.Result.ACCEPTED;
    }

    static VpnRestore restore(Context context, VpmRegistry.Record record) {
        return new VpnRestore() {
            private boolean current() {
                VpmRegistry.Record now = VpmHost.find(record.id());
                return now != null && now.enabled && now.manifest.lifecycle
                        && now.signer.equals(record.signer);
            }

            @Override public boolean isAuthorized() {
                try {
                    return current() && VpnService.prepare(context) == null;
                } catch (RuntimeException e) {
                    return false;
                }
            }

            @Override public boolean isRunning() {
                return Service.isRunning(record.id());
            }

            @Override public boolean isAllowed() {
                return current() && allowed(context, record.id(), record.signer);
            }

            @Override public Result restore(Bundle options) {
                if (!current() || record.manifest.sdk < 12
                        || !record.manifest.kindContains("vpn")) return Result.DISABLED;
                if (Service.isRunning(record.id())) return Result.BUSY;
                boolean last = (record.id() + "/" + record.signer)
                        .equals(prefs(context).getString("connected", ""));
                boolean busy = false;
                ConnectivityManager manager =
                        context.getSystemService(ConnectivityManager.class);
                if (manager != null) {
                    for (Network net : manager.getAllNetworks()) {
                        NetworkCapabilities caps = manager.getNetworkCapabilities(net);
                        if (caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                            busy = true;
                            break;
                        }
                    }
                }
                Result result = check(isAllowed(), last, VpmHost.isForeground(),
                        isAuthorized(), busy);
                if (result == Result.NOT_AUTHORIZED) clearConnected(context, record.id());
                if (result != Result.ACCEPTED) return result;
                try {
                    Service.start(context, record.id(),
                            options == null ? new Bundle() : new Bundle(options), true);
                    return Result.ACCEPTED;
                } catch (RuntimeException e) {
                    return Result.UNAVAILABLE;
                }
            }

            @Override public void stop() {
                if (current()) Service.stop(context, record.id());
            }
        };
    }

    /** 页面 VPN 控制：start 先走系统授权（launch），取消回调 false 不启动。 */
    static VpnControl control(VpmPageSession session, VpmRegistry.Record record) {
        return new VpnControl() {
            @Override public void start(Bundle options, Consumer<Boolean> accepted) {
                if (session.isDestroyed() || !record.manifest.kindContains("vpn")) {
                    accepted.accept(false);
                    return;
                }
                Bundle arguments = options == null ? new Bundle() : new Bundle(options);
                Intent consent = VpnService.prepare(session.context());
                if (consent == null) {
                    connect(arguments, accepted);
                    return;
                }
                session.launch(consent, result -> {
                    if (result.resultCode == Activity.RESULT_OK) connect(arguments, accepted);
                    else accepted.accept(false);
                });
            }

            private void connect(Bundle options, Consumer<Boolean> accepted) {
                try {
                    Service.start(session.context(), record.id(), options, false);
                    accepted.accept(true);
                } catch (RuntimeException e) {
                    accepted.accept(false);
                }
            }

            @Override public boolean allowRestore(boolean allow) {
                if (!session.isVisible() || record.manifest.sdk < 12) return false;
                VpmVpn.allow(session.context(), record.id(), record.signer, allow);
                return true;
            }

            @Override public void stop() {
                Service.stop(session.context(), record.id());
            }

            @Override public boolean isRunning() {
                return Service.isRunning(record.id());
            }
        };
    }

    /** 宿主 VpnService：单会话，前台通知带断开动作，TUN 由宿主兜底关闭。 */
    public static final class Service extends VpnService {
        static final String ACTION_STOP = "com.fongmi.android.tv.vpm.VPN_STOP";
        private static volatile Service running;
        private volatile Connection connection;

        Builder newBuilder() {
            return new Builder();
        }

        static void start(Context context, String id, Bundle options, boolean restore) {
            if (prepare(context) != null)
                throw new IllegalStateException("尚未取得系统 VPN 授权");
            Intent intent = new Intent(context, Service.class)
                    .putExtra("module", id).putExtra("options", options)
                    .putExtra("restore", restore);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                context.startForegroundService(intent);
            else context.startService(intent);
        }

        static boolean isRunning(String id) {
            Service service = running;
            Connection active = service == null ? null : service.connection;
            return active != null && active.id.equals(id) && !active.closed;
        }

        static void stop(Context context, String id) {
            clearConnected(context, id);
            Service service = running;
            if (service != null && service.connection != null
                    && service.connection.id.equals(id)) {
                service.disconnect(true);
            }
        }

        @Override public void onCreate() {
            super.onCreate();
            running = this;
        }

        @Override public int onStartCommand(Intent intent, int flags, int startId) {
            if (intent == null || ACTION_STOP.equals(intent.getAction())) {
                userDisconnected();
                return START_NOT_STICKY;
            }
            boolean restoring = intent.getBooleanExtra("restore", false);
            if (restoring && connection != null) return START_NOT_STICKY;
            try {
                startForeground(0x5650, notification("正在连接"),
                        Build.VERSION.SDK_INT >= 34
                                ? ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED : 0);
                if (prepare(this) != null) throw new IllegalStateException("系统 VPN 授权已撤销");
                String id = intent.getStringExtra("module");
                VpmRegistry.Record record = VpmHost.find(id);
                if (record == null || !record.enabled || !record.manifest.kindContains("vpn"))
                    throw new IllegalStateException("VPN 模块未启用");
                if (connection != null) connection.close(false);
                connection = new Connection(this, record);
                Bundle options = intent.getBundleExtra("options");
                connection.start(options == null ? new Bundle() : options);
            } catch (Exception e) {
                disconnect(false);
            }
            return START_NOT_STICKY;
        }

        private Notification notification(String text) {
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && manager != null) {
                manager.createNotificationChannel(new NotificationChannel(
                        "vpm_vpn", "扩展模块 VPN", NotificationManager.IMPORTANCE_LOW));
            }
            Intent stop = new Intent(this, Service.class).setAction(ACTION_STOP);
            PendingIntent pending = PendingIntent.getService(this, 0, stop,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? new Notification.Builder(this, "vpm_vpn") : new Notification.Builder(this);
            return builder.setContentTitle("扩展模块 VPN").setContentText(text)
                    .setSmallIcon(android.R.drawable.stat_sys_warning)
                    .addAction(android.R.drawable.ic_menu_close_clear_cancel, "断开", pending)
                    .setOngoing(true).build();
        }

        void status(String text) {
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) manager.notify(0x5650, notification(text));
        }

        void disconnect(boolean byUser) {
            if (connection != null) connection.close(byUser);
            connection = null;
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
        }

        private void userDisconnected() {
            if (connection != null) clearConnected(this, connection.id);
            disconnect(true);
        }

        @Override public void onRevoke() {
            userDisconnected();
        }

        @Override public void onDestroy() {
            if (connection != null) connection.close(false);
            connection = null;
            if (running == this) running = null;
            super.onDestroy();
        }
    }

    private static final class Connection implements VpnHost {
        final String id;
        private final Service service;
        private final VpmRegistry.Record record;
        private final ExecutorService worker = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "vpm-vpn");
            thread.setDaemon(true);
            return thread;
        });
        private VpnSession session;
        private ParcelFileDescriptor tun;
        volatile boolean closed;

        Connection(Service service, VpmRegistry.Record record) {
            this.service = service;
            this.record = record;
            this.id = record.id();
        }

        void start(Bundle options) {
            worker.execute(() -> {
                try {
                    VpmLoadedModule loaded = VpmHost.loadSync(id);
                    session = loaded.entry.createVpn();
                    if (session == null) throw new IllegalStateException("模块未提供 VPN 会话");
                    session.start(this, options);
                } catch (Throwable e) {
                    if (!closed) service.disconnect(false);
                }
            });
        }

        synchronized void close(boolean byUser) {
            if (closed) return;
            closed = true;
            worker.execute(() -> {
                if (tun != null) {
                    try {
                        tun.close();
                    } catch (IOException ignored) {
                    }
                    tun = null;
                }
                if (session != null) {
                    try {
                        if (byUser) session.onDisconnected();
                    } catch (Exception ignored) {
                    }
                    try {
                        session.close();
                    } catch (Exception ignored) {
                    }
                    session = null;
                }
                worker.shutdown();
            });
        }

        @Override public VpnService.Builder builder() {
            return service.newBuilder();
        }

        @Override public ParcelFileDescriptor establish(VpnService.Builder builder) throws Exception {
            ParcelFileDescriptor descriptor = builder.establish();
            if (descriptor == null) throw new IllegalStateException("TUN 建立失败");
            tun = descriptor;
            // 实际建立 TUN 后才记住，恢复资格以此为准。
            connected(service, id, record.signer);
            return descriptor;
        }

        @Override public boolean protect(int socket) {
            return service.protect(socket);
        }

        @Override public boolean protect(Socket socket) {
            return service.protect(socket);
        }

        @Override public boolean protect(DatagramSocket socket) {
            return service.protect(socket);
        }

        @Override public boolean setUnderlyingNetworks(Network[] networks) {
            return service.setUnderlyingNetworks(networks);
        }

        @Override public void status(String text) {
            service.status(text == null ? "" : text);
        }

        @Override public void stop() {
            service.disconnect(false);
        }
    }
}
