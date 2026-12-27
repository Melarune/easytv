package com.fongmi.android.tv.chaquo;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * PLUGIN-05 已删除 Python 运行时，{@code com.fongmi.chaquo.Loader} 只剩兼容壳：
 * 构造不再启动 CPython（旧的 check-then-act 并发崩溃随之消失，快照基准里同样
 * 是壳），{@code spider(api)} 明确抛错让调用方走 SpiderNull/错误降级。
 * 这里锁住「不启动、明确失败」，防止半套启动逻辑被塞回来。
 */
public class PythonStartIdempotenceSourceTest {

    @Test
    public void constructorDoesNotStartPython() throws Exception {
        String source = readSource();
        assertFalse("the shell must not start CPython", source.contains("Python.start("));
        assertFalse(source.contains("Python.isStarted()"));
        assertFalse(source.contains("startPythonOnce"));
    }

    @Test
    public void spiderEntryPointFailsExplicitly() throws Exception {
        String source = readSource();
        assertTrue(source.contains("public Spider spider(String api)"));
        assertTrue("callers must get a named failure, not a silent null spider",
                source.contains("throw new IllegalStateException(\"Python runtime not packaged (PLUGIN-05)\")"));
    }

    private static String readSource() throws Exception {
        Path moduleRelative = Path.of("src", "main", "java", "com", "fongmi", "chaquo", "Loader.java");
        for (Path candidate : new Path[]{Path.of("..", "chaquo").resolve(moduleRelative),
                Path.of("chaquo").resolve(moduleRelative)}) {
            if (Files.exists(candidate)) {
                String text = Files.readString(candidate, StandardCharsets.UTF_8);
                return text.replaceAll("(?s)/\\*.*?\\*/", " ").replaceAll("(?m)//.*$", " ");
            }
        }
        throw new java.nio.file.NoSuchFileException("chaquo Loader.java not found from " + Path.of("").toAbsolutePath());
    }
}
