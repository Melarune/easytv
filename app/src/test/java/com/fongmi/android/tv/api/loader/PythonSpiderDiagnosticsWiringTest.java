package com.fongmi.android.tv.api.loader;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * PLUGIN-05 已删除 Python 运行时，{@code com.fongmi.chaquo.Spider} 只剩兼容壳：
 * 所有内容方法返回 null/false、{@code init/destroy} 为空操作，调用方据此走
 * SpiderNull/错误降级路径。旧测试锁的「依赖下载失败双通道日志」随运行时一并
 * 删除（快照基准里同样是壳），这里改锁壳契约本身，防止有人把半套 Python
 * 桥接塞回来却不带运行时。
 */
public class PythonSpiderDiagnosticsWiringTest {

    private static String source() throws Exception {
        Path root = Files.exists(Path.of("chaquo")) ? Path.of("") : Path.of("..");
        String text = Files.readString(root.resolve(
                "chaquo/src/main/java/com/fongmi/chaquo/Spider.java"), StandardCharsets.UTF_8);
        return text.replaceAll("(?s)/\\*.*?\\*/", " ").replaceAll("(?m)//.*$", " ");
    }

    @Test
    public void spiderShellDegradesToNullResults() throws Exception {
        String source = source();
        assertTrue(source.contains("extends com.github.catvod.crawler.Spider"));
        for (String method : new String[]{"homeContent", "categoryContent", "detailContent",
                "searchContent", "playerContent", "liveContent", "proxy", "action"}) {
            assertTrue(method + " must stay a null-returning shell", source.contains(method));
        }
        assertTrue(source.contains("public boolean manualVideoCheck()"));
        assertTrue(source.contains("return false;"));
    }

    @Test
    public void spiderShellDoesNotReachForTheRemovedRuntime() throws Exception {
        String source = source();
        assertFalse("no dependency download without the runtime", source.contains("download("));
        assertFalse(source.contains("printStackTrace"));
        assertFalse(source.contains("Python."));
        assertFalse(source.contains("PyObject"));
    }
}
