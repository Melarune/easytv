/* JDK 17 离线核对宿主实际使用的 SDK 版本与新增接口。不会执行 VPM 入口。 */
import java.nio.file.*;
import java.io.*;
import java.util.*;
import java.util.zip.*;

public class CheckHost {
    public static void main(String[] args) throws Exception {
        Path jar = Path.of(args.length == 0 ? "app/libs/module-sdk.jar" : args[0]);
        if (!Files.isRegularFile(jar)) throw new IOException("找不到宿主 SDK " + jar);
        String prefix = "com.fongmi.vodplus.module.";
        List<String> types = List.of("ModuleEntry", "ModuleEnvironment", "ModuleTasks", "PageHost",
                "ModulePage", "VpnControl", "VpnRestore", "slot.SlotHost", "slot.SlotInfo", "detail.DetailHost");
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            for (String type : types)
                if (zip.getEntry((prefix + type).replace('.', '/') + ".class") == null)
                    throw new IOException("缺少 " + type);
        }
        var javap = java.util.spi.ToolProvider.findFirst("javap").orElseThrow();
        String baseline = Files.readString(Path.of(args.length > 1 ? args[1] : "scripts/vpm/api.txt")).replace("\r", "");
        for (String type : types) {
            StringWriter output = new StringWriter();
            PrintWriter writer = new PrintWriter(output);
            int code = javap.run(writer, writer, "-public", "-constants", "-classpath", jar.toString(), prefix + type);
            if (code != 0) throw new IOException(output.toString());
            String body = output.toString().replace("\r", "").replaceFirst("(?m)^Compiled from .*\\n", "").trim();
            if (body.isEmpty() || !baseline.contains(body)) throw new IOException(type + " 与发布契约不同，请对照 api.txt");
        }
        System.out.println("SDK 公开契约通过，已核对 " + types.size() + " 个类型。运行行为另按验收表检查。");
    }
}
