/* VPM 包校验与私有目录解包：验清单原始字节签名、逐文件 SHA-256，
 * 拒绝路径越界、重复条目、未签名文件与不完整包。逻辑对齐技能包 sample 的 ModulePackage。 */
package com.fongmi.android.tv.vpm;

import android.util.Base64;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

public final class VpmPackage {

    /** 压缩包上限 512 MiB，解包后上限 1 GiB（协议约定）。 */
    public static final long MAX_ARCHIVE_BYTES = 512L * 1024 * 1024;
    private static final long MAX_EXTRACTED_BYTES = 1024L * 1024 * 1024;

    public final VpmManifest manifest;
    /** 发布者公钥 SHA-256 指纹（hex）。 */
    public final String signer;
    /** publisherTransition 凭证验出的旧发布者指纹，无迁移时为 null。 */
    public final String previousSigner;
    /** 整个 .vpm 文件的 SHA-256，用作版本目录名。 */
    public final String digest;
    private final File archive;

    public VpmPackage(File archive) throws Exception {
        this.archive = archive;
        if (!archive.isFile() || archive.length() > MAX_ARCHIVE_BYTES)
            throw new IOException("模块包不可读或体积超过限制");
        digest = hash(archive);
        try (ZipFile zip = new ZipFile(archive)) {
            byte[] descriptor = read(zip, "manifest.json", 1024 * 1024);
            manifest = new VpmManifest(new String(descriptor, StandardCharsets.UTF_8));
            byte[] publicKey = Base64.decode(read(zip, "signer.pub", 16384), Base64.DEFAULT);
            Signature verifier = Signature.getInstance("SHA256withRSA");
            verifier.initVerify(KeyFactory.getInstance("RSA")
                    .generatePublic(new X509EncodedKeySpec(publicKey)));
            verifier.update(descriptor);
            if (!verifier.verify(Base64.decode(read(zip, "signature.sig", 16384), Base64.DEFAULT)))
                throw new SecurityException("模块签名无效");
            signer = hex(MessageDigest.getInstance("SHA-256").digest(publicKey));
            previousSigner = verifyPublisherTransition(manifest, signer);
            Set<String> seen = new HashSet<>();
            long total = 0;
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry item = entries.nextElement();
                String path = item.getName();
                if (item.isDirectory()) continue;
                checkPath(path);
                if (!seen.add(path)) throw new IOException("重复模块文件：" + path);
                if (Set.of("manifest.json", "signer.pub", "signature.sig").contains(path)) continue;
                if (!manifest.files.containsKey(path)) throw new IOException("未签名模块文件：" + path);
                try (InputStream input = zip.getInputStream(item)) {
                    MessageDigest hash = MessageDigest.getInstance("SHA-256");
                    byte[] buffer = new byte[32768];
                    for (int count; (count = input.read(buffer)) != -1; ) {
                        if ((total += count) > MAX_EXTRACTED_BYTES)
                            throw new IOException("模块解包体积超过限制");
                        hash.update(buffer, 0, count);
                    }
                    if (!hex(hash.digest()).equals(manifest.files.get(path)))
                        throw new SecurityException("模块文件校验失败：" + path);
                }
            }
            if (!seen.containsAll(manifest.files.keySet())) throw new IOException("模块文件不完整");
        }
    }

    private static String verifyPublisherTransition(VpmManifest manifest, String signer) throws Exception {
        if (!manifest.json.has("publisherTransition")) return null;
        org.json.JSONObject proof = manifest.json.getJSONObject("publisherTransition");
        return verifyPreviousSigner(manifest.id, signer,
                Base64.decode(proof.getString("publicKey"), Base64.DEFAULT),
                Base64.decode(proof.getString("signature"), Base64.DEFAULT));
    }

    /** 旧发布者对「模块 ID + 新指纹」的单向授权签名，凭证只对该模块与新公钥有效。 */
    static String verifyPreviousSigner(String id, String signer, byte[] previous, byte[] signature)
            throws Exception {
        Signature verifier = Signature.getInstance("SHA256withRSA");
        verifier.initVerify(KeyFactory.getInstance("RSA")
                .generatePublic(new X509EncodedKeySpec(previous)));
        String binding = "VodPlus VPM publisher v1\n" + id + "\n" + signer;
        verifier.update(binding.getBytes(StandardCharsets.UTF_8));
        if (!verifier.verify(signature)) throw new SecurityException("模块发布者迁移凭证无效");
        return hex(MessageDigest.getInstance("SHA-256").digest(previous));
    }

    /** 仅预览已验签的本地图标，不在安装确认前访问外部图标地址。 */
    public byte[] previewIcon() {
        String icon = manifest.icon;
        if (!icon.startsWith("assets/") || !manifest.files.containsKey(icon)) return null;
        try (ZipFile zip = new ZipFile(archive)) {
            return read(zip, icon, 2 * 1024 * 1024);
        } catch (IOException ignored) {
            return null;
        }
    }

    /** 解出签名清单内的全部载荷；动态代码文件写入即标只读（只读动态代码策略）。 */
    public void extract(File directory) throws Exception {
        if (!directory.mkdirs() && !directory.isDirectory()) throw new IOException("无法建立模块目录");
        String root = directory.getCanonicalPath();
        try (ZipFile zip = new ZipFile(archive)) {
            for (String path : manifest.files.keySet()) {
                File file = new File(directory, path).getCanonicalFile();
                if (!file.getPath().startsWith(root + File.separator))
                    throw new IOException("模块路径越界");
                File parent = file.getParentFile();
                if (!parent.mkdirs() && !parent.isDirectory()) throw new IOException("模块目录不可写");
                try (InputStream input = zip.getInputStream(zip.getEntry(path));
                     FileOutputStream output = new FileOutputStream(file)) {
                    if (isDynamicCode(path)) file.setReadOnly();
                    byte[] buffer = new byte[32768];
                    for (int count; (count = input.read(buffer)) != -1; )
                        output.write(buffer, 0, count);
                }
                if (isDynamicCode(path)) file.setReadOnly();
            }
        }
    }

    static boolean isDynamicCode(String path) {
        String lower = path.toLowerCase(Locale.ROOT);
        return lower.endsWith(".dex") || lower.endsWith(".so")
                || lower.endsWith(".jar") || lower.endsWith(".apk");
    }

    static void checkPath(String path) throws IOException {
        if (path.isEmpty() || path.startsWith("/") || path.contains("\\")
                || path.indexOf(':') >= 0 || path.indexOf('\0') >= 0)
            throw new IOException("模块路径无效");
        for (String part : path.split("/", -1))
            if (part.isEmpty() || part.equals("..") || part.equals("."))
                throw new IOException("模块路径越界");
    }

    private static byte[] read(ZipFile zip, String name, int limit) throws IOException {
        ZipEntry item = zip.getEntry(name);
        if (item == null || item.getSize() > limit) throw new IOException("模块缺少 " + name);
        try (InputStream input = zip.getInputStream(item);
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            for (int count; (count = input.read(buffer)) != -1; ) {
                if (output.size() + count > limit) throw new IOException("模块元信息过大");
                output.write(buffer, 0, count);
            }
            return output.toByteArray();
        }
    }

    public static String hash(File file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream input = new FileInputStream(file)) {
            byte[] buffer = new byte[32768];
            for (int count; (count = input.read(buffer)) != -1; ) digest.update(buffer, 0, count);
        }
        return hex(digest.digest());
    }

    static String hex(byte[] bytes) {
        StringBuilder result = new StringBuilder();
        for (byte value : bytes) result.append(String.format(Locale.ROOT, "%02x", value & 255));
        return result.toString();
    }
}
