/* VPM 安装事务：复制限流 → 验签/清单/SDK/ABI → 信任确认（UI 层）→ staging 原子切换。
 * 任一步失败都保留旧版及其配置；新包先在同文件系统 staging 完成解包再 rename。 */
package com.fongmi.android.tv.vpm;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.UUID;

public final class VpmInstaller {

    /** 已验签、等待用户信任确认的待安装包。 */
    public static final class Prepared {
        public final VpmPackage pack;
        final File tempFile;
        public final VpmRegistry.Record existing;

        Prepared(VpmPackage pack, File tempFile, VpmRegistry.Record existing) {
            this.pack = pack;
            this.tempFile = tempFile;
            this.existing = existing;
        }

        public boolean isUpdate() { return existing != null; }

        public boolean sameAsInstalled() {
            return existing != null && existing.digest.equals(pack.digest);
        }
    }

    private final File root;
    private final VpmRegistry registry;
    private final String processAbi;

    VpmInstaller(File root, VpmRegistry registry, String processAbi) {
        this.root = root;
        this.registry = registry;
        this.processAbi = processAbi;
    }

    /**
     * 从文件选择器输入流复制到私有临时目录（限 512 MiB），封存同一副本后验签。
     * 覆盖安装在此核对旧发布者与降级；首次安装的信任确认由 UI 在 commit 前完成。
     */
    Prepared prepare(InputStream input) throws Exception {
        File tmpDir = new File(root, "tmp");
        if (!tmpDir.mkdirs() && !tmpDir.isDirectory()) throw new IOException("模块临时目录不可写");
        File temp = new File(tmpDir, UUID.randomUUID() + ".vpm");
        try {
            copyLimited(input, temp);
            temp.setReadOnly();
            VpmPackage pack = new VpmPackage(temp);
            pack.manifest.requireCurrentSdk();
            pack.manifest.requireProcessAbi(processAbi);
            VpmRegistry.Record existing = registry.find(pack.manifest.id);
            if (existing != null) {
                boolean sameSigner = existing.signer.equals(pack.signer);
                boolean transition = existing.signer.equals(pack.previousSigner);
                if (!sameSigner && !transition)
                    throw new SecurityException("更新包发布者与已安装版本不一致，已拒绝");
                if (pack.manifest.versionCode < existing.manifest.versionCode)
                    throw new IllegalArgumentException("不允许降级安装（已装 "
                            + existing.manifest.version + "，新包 " + pack.manifest.version + "）");
            }
            return new Prepared(pack, temp, existing);
        } catch (Exception e) {
            deleteQuietly(temp);
            throw e;
        }
    }

    /**
     * 原子切换到新版本目录并更新索引。旧版本目录在索引切换成功后清理；
     * 失败时删除 staging，旧版与配置原样保留。
     */
    VpmRegistry.Record commit(Prepared prepared) throws Exception {
        VpmPackage pack = prepared.pack;
        VpmRegistry.Record existing = prepared.existing;
        File idDir = new File(new File(root, "versions"), pack.manifest.id);
        if (!idDir.mkdirs() && !idDir.isDirectory()) throw new IOException("模块目录不可写");
        File target = new File(idDir, pack.digest);
        File staging = new File(idDir, ".staging-" + UUID.randomUUID());
        try {
            if (!new File(target, "module.vpm").isFile()) {
                pack.extract(staging);
                copyFile(prepared.tempFile, new File(staging, "module.vpm"));
                new File(staging, "module.vpm").setReadOnly();
                if (target.exists()) deleteTree(target);
                if (!staging.renameTo(target)) throw new IOException("模块版本切换失败");
            }
            VpmRegistry.Record record = new VpmRegistry.Record(
                    pack.manifest, pack.signer, pack.digest);
            record.enabled = existing == null || existing.enabled;
            record.everEnabled = existing != null && existing.everEnabled;
            record.installedAt = System.currentTimeMillis();
            registry.upsert(record);
            // 索引已指向新版，清理同 ID 的旧版本目录（正在运行的旧实例由宿主先停用）。
            File[] siblings = idDir.listFiles();
            if (siblings != null) {
                for (File sibling : siblings) {
                    if (!sibling.getName().equals(pack.digest)) deleteTree(sibling);
                }
            }
            return record;
        } catch (Exception e) {
            deleteTree(staging);
            throw e;
        } finally {
            deleteQuietly(prepared.tempFile);
        }
    }

    void abort(Prepared prepared) {
        if (prepared != null) deleteQuietly(prepared.tempFile);
    }

    private void copyLimited(InputStream input, File target) throws IOException {
        long total = 0;
        try (InputStream in = input; FileOutputStream out = new FileOutputStream(target)) {
            byte[] buffer = new byte[32768];
            for (int count; (count = in.read(buffer)) != -1; ) {
                total += count;
                if (total > VpmPackage.MAX_ARCHIVE_BYTES)
                    throw new IOException("模块包超过 512 MiB 上限");
                out.write(buffer, 0, count);
            }
            out.getFD().sync();
        }
    }

    private void copyFile(File source, File target) throws IOException {
        try (InputStream in = new FileInputStream(source);
             FileOutputStream out = new FileOutputStream(target)) {
            byte[] buffer = new byte[32768];
            for (int count; (count = in.read(buffer)) != -1; ) out.write(buffer, 0, count);
            out.getFD().sync();
        }
    }

    static void deleteTree(File file) {
        if (file == null || !file.exists()) return;
        // 只读动态代码文件删除前恢复可写，避免部分 ROM 拒绝删除。
        file.setWritable(true);
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) for (File child : children) deleteTree(child);
        }
        file.delete();
    }

    private void deleteQuietly(File file) {
        if (file != null) {
            file.setWritable(true);
            file.delete();
        }
    }
}
