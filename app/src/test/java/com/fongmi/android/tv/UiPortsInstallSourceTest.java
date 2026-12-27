package com.fongmi.android.tv;

import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 静态块自注册端口的回归锁：注册类无人早期加载时端口恒死（猫源动作/sniff、
 * 插件 panel、APK 推送进度等整类静默失效）。契约是 App 启动显式调用
 * {@code UiPorts.install()}，且 UiPorts 逐个注册全部端口实现类。
 * 新增同类端口时同步更新这里的清单。
 */
public class UiPortsInstallSourceTest {

    private static final String[] REGISTRARS = {
            "Setting.installPort()",
            "Server.installPort()",
            "CatWebview.installPort()",
            "CatWebActivity.installPort()",
            "CustomWebView.installPort()",
            "ApkPushProgressDialog.installPort()",
            "PluginPanelDialog.installPort()",
            "HomeWebController.installPort()",
            "MediaSourceFactory.installPort()",
            "LyricsRepository.installPort()",
            "KaraokeTrackRepository.installPort()",
    };

    @Test
    public void appInstallsUiPortsAtStartup() throws Exception {
        String app = readSource("App.java");
        assertTrue("App.attachBaseContext 必须显式注册 UiPorts",
                app.contains("UiPorts.install()"));
    }

    @Test
    public void uiPortsRegistersEveryPort() throws Exception {
        String uiPorts = readSource("ui", "UiPorts.java");
        for (String registrar : REGISTRARS) {
            assertTrue("UiPorts 缺少注册: " + registrar, uiPorts.contains(registrar));
        }
    }

    private static String readSource(String... parts) throws Exception {
        Path relative = Path.of("src", "main", "java", "com", "fongmi", "android", "tv");
        for (String part : parts) relative = relative.resolve(part);
        Path path = Files.exists(relative) ? relative : Path.of("app").resolve(relative);
        return Files.readString(path, StandardCharsets.UTF_8).replace("\r\n", "\n");
    }
}
