/* VPM 注册表：签名清单索引 + 启用状态的持久化快照。
 * 锁只保护索引读写，执行模块代码前必须释放（调用方在锁外派发生命周期）。 */
package com.fongmi.android.tv.vpm;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class VpmRegistry {

    /** 一条已安装记录；manifest 为安装时验签过的清单原文重建对象。 */
    public static final class Record {
        public final VpmManifest manifest;
        public final String signer;
        public final String digest;
        public boolean enabled;
        /** onInstall 是否已派发过（首次有效启用后置位，卸载删数据时清除）。 */
        public boolean everEnabled;
        public long installedAt;

        Record(VpmManifest manifest, String signer, String digest) {
            this.manifest = manifest;
            this.signer = signer;
            this.digest = digest;
        }

        public String id() { return manifest.id; }

        /** 版本目录：versions/<id>/<digest>，同摘要目录不可变，切换即换指针。 */
        public File versionDir(File root) {
            return new File(new File(new File(root, "versions"), id()), digest);
        }
    }

    private final File root;
    private final File indexFile;
    private final Map<String, Record> records = new LinkedHashMap<>();
    private boolean loaded;

    public VpmRegistry(File root) {
        this.root = root;
        this.indexFile = new File(root, "registry.json");
    }

    public File root() { return root; }

    public synchronized void load() {
        if (loaded) return;
        loaded = true;
        records.clear();
        if (!indexFile.isFile()) return;
        try {
            JSONObject json = new JSONObject(readText(indexFile));
            JSONArray items = json.optJSONArray("modules");
            if (items == null) return;
            for (int i = 0; i < items.length(); i++) {
                JSONObject item = items.getJSONObject(i);
                try {
                    Record record = new Record(
                            new VpmManifest(item.getString("manifest")),
                            item.getString("signer"),
                            item.getString("digest"));
                    record.enabled = item.optBoolean("enabled", true);
                    record.everEnabled = item.optBoolean("everEnabled", false);
                    record.installedAt = item.optLong("installedAt", 0);
                    // 索引指向的版本目录丢失时不展示幽灵条目。
                    if (new File(record.versionDir(root), "module.vpm").isFile())
                        records.put(record.id(), record);
                } catch (Exception ignored) {
                    // 单条损坏只跳过该模块，不拖垮整个索引。
                }
            }
        } catch (Exception ignored) {
            records.clear();
        }
    }

    /** 不可变快照，按名称排序；调用方拿快照后不再持有锁。 */
    public synchronized List<Record> snapshot() {
        load();
        List<Record> out = new ArrayList<>(records.values());
        out.sort(Comparator.comparing((Record r) -> r.manifest.name)
                .thenComparing(Record::id));
        return List.copyOf(out);
    }

    public synchronized List<Record> enabledSnapshot() {
        List<Record> out = new ArrayList<>();
        for (Record record : snapshot()) if (record.enabled) out.add(record);
        return List.copyOf(out);
    }

    public synchronized Record find(String id) {
        load();
        return id == null ? null : records.get(id);
    }

    public synchronized int count() {
        load();
        return records.size();
    }

    public synchronized void upsert(Record record) throws Exception {
        load();
        records.put(record.id(), record);
        save();
    }

    public synchronized Record remove(String id) throws Exception {
        load();
        Record removed = records.remove(id);
        if (removed != null) save();
        return removed;
    }

    public synchronized void setEnabled(String id, boolean enabled) throws Exception {
        Record record = find(id);
        if (record == null) return;
        record.enabled = enabled;
        save();
    }

    public synchronized void markEverEnabled(String id) throws Exception {
        Record record = find(id);
        if (record == null || record.everEnabled) return;
        record.everEnabled = true;
        save();
    }

    private static String readText(File file) throws Exception {
        try (java.io.FileInputStream in = new java.io.FileInputStream(file);
             java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            for (int count; (count = in.read(buffer)) != -1; ) out.write(buffer, 0, count);
            return out.toString(StandardCharsets.UTF_8.name());
        }
    }

    /** 原子落盘：先写临时文件再 rename，崩溃不留半截索引。 */
    private void save() throws Exception {
        if (!root.mkdirs() && !root.isDirectory()) throw new java.io.IOException("模块目录不可写");
        JSONArray items = new JSONArray();
        for (Record record : records.values()) {
            JSONObject item = new JSONObject();
            item.put("manifest", record.manifest.json.toString());
            item.put("signer", record.signer);
            item.put("digest", record.digest);
            item.put("enabled", record.enabled);
            item.put("everEnabled", record.everEnabled);
            item.put("installedAt", record.installedAt);
            items.put(item);
        }
        JSONObject json = new JSONObject();
        json.put("modules", items);
        File tmp = new File(root, "registry.json.tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(json.toString().getBytes(StandardCharsets.UTF_8));
            out.getFD().sync();
        }
        if (!tmp.renameTo(indexFile)) {
            // rename 跨文件系统失败时的兜底：复制后删临时文件。
            try (java.io.FileInputStream in = new java.io.FileInputStream(tmp);
                 FileOutputStream out = new FileOutputStream(indexFile)) {
                byte[] buffer = new byte[8192];
                for (int count; (count = in.read(buffer)) != -1; ) out.write(buffer, 0, count);
            }
            tmp.delete();
        }
    }
}
