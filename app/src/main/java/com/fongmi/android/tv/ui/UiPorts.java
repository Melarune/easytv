package com.fongmi.android.tv.ui;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 静态块自注册端口的统一显式注册入口。
 *
 * <p>重构为断包环把多处直调改成「实现类 {@code static {}} 自注册 + 消费方 null 静默降级」，
 * 但 static 块只在类被主动使用时执行：注册类若无人早期触达，端口恒死且无日志
 * （猫源动作项/sniff、插件 panel、APK 推送进度等整类功能静默失效）。
 *
 * <p>这里在 App 启动时逐个显式调用各注册类的 {@code installPort()}，把「注册是否发生」
 * 从类加载时序里拿出来，变成编译期可查的清单。新增同类端口时必须加到这里，
 * 并同步 {@code UiPortsInstallSourceTest} 的清单。
 */
public final class UiPorts {

    private static final AtomicBoolean INSTALLED = new AtomicBoolean();

    private UiPorts() {
    }

    public static void install() {
        if (!INSTALLED.compareAndSet(false, true)) return;
        // 设置注入（GithubProxy / PermissionUtil / CrashLogSession），消除时序依赖。
        com.fongmi.android.tv.setting.Setting.installPort();
        // 本地 HTTP 服务启动端口（配置加载期 ensureServer）。
        com.fongmi.android.tv.server.Server.installPort();
        // 猫源动作项打开网页 + 内嵌网页 intent + sniff 嗅探。
        com.fongmi.android.tv.server.process.CatWebview.installPort();
        com.fongmi.android.tv.ui.web.CatWebActivity.installPort();
        com.fongmi.android.tv.api.source.CustomWebView.installPort();
        // APK 推送进度弹窗、Native SDK 插件 panel。
        com.fongmi.android.tv.ui.dialog.ApkPushProgressDialog.installPort();
        com.fongmi.android.tv.ui.dialog.PluginPanelDialog.installPort();
        // 备份恢复后 WebHome 扩展刷新。
        com.fongmi.android.tv.web.HomeWebController.installPort();
        // 冷状态清缓存的三个 owner（Exo / 歌词 / 卡拉 OK）。
        com.fongmi.android.tv.player.exo.MediaSourceFactory.installPort();
        com.fongmi.android.tv.player.lyrics.LyricsRepository.installPort();
        com.fongmi.android.tv.player.karaoke.KaraokeTrackRepository.installPort();
    }
}
