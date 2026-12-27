package com.fongmi.android.tv.vpm;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.app.Application;
import android.util.Base64;

import com.fongmi.vodplus.module.ModuleEntry;
import com.fongmi.vodplus.module.ModuleEnvironment;
import com.fongmi.vodplus.module.ModuleTasks;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.Signature;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * VPM 宿主阶段1守卫：清单校验、签名校验、ABI/版本/降级拒绝、注册表快照、
 * 生命周期顺序、supports 一致性、任务失效与模块隔离。
 * 所有包均为测试现造的签名 zip（参考 sample/probe 的 module.json 形态），不依赖真实模块。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = Application.class)
public class VpmHostTest {

    private File workDir;
    private KeyPair keys;
    private KeyPair otherKeys;

    @Before
    public void setUp() throws Exception {
        workDir = Files.createTempDirectory("vpm-host").toFile();
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        keys = generator.generateKeyPair();
        otherKeys = generator.generateKeyPair();
    }

    @After
    public void tearDown() {
        VpmInstaller.deleteTree(workDir);
    }

    // ---- 清单 ----

    @Test
    public void manifestParsesAndChecksSdkRange() throws Exception {
        VpmManifest manifest = new VpmManifest(manifestJson("org.example.probe", 1, 12, true));
        assertEquals("org.example.probe", manifest.id);
        assertTrue(manifest.lifecycle);
        assertTrue(manifest.supportedSdk());
        manifest.requireCurrentSdk();
        manifest.requireProcessAbi("arm64-v8a");

        assertFalse(new VpmManifest(manifestJson("org.example.old", 1, 2, false)).supportedSdk());
        assertFalse(new VpmManifest(manifestJson("org.example.new", 1, 13, false)).supportedSdk());
        try {
            new VpmManifest(manifestJson("org.example.new", 1, 13, false)).requireCurrentSdk();
            fail("sdk 13 应被拒绝");
        } catch (IllegalArgumentException expected) {
        }
        // lifecycle 声明自 SDK 11 起生效。
        assertFalse(new VpmManifest(manifestJson("org.example.ten", 1, 10, true)).lifecycle);
        assertTrue(new VpmManifest(manifestJson("org.example.eleven", 1, 11, true)).lifecycle);
    }

    @Test
    public void manifestRejectsBadIdAndMissingDex() throws Exception {
        try {
            new VpmManifest(manifestJson("../evil", 1, 12, false));
            fail("非法 ID 应被拒绝");
        } catch (IllegalArgumentException expected) {
        }
        JSONObject json = new JSONObject(manifestJson("org.example.nodex", 1, 12, false));
        json.put("files", new JSONObject().put("assets/a.txt", "0".repeat(64)));
        try {
            new VpmManifest(json.toString());
            fail("代码模块缺少 classes.dex 应被拒绝");
        } catch (IllegalArgumentException expected) {
        }
    }

    @Test
    public void abiMustMatchProcessBitness() throws Exception {
        JSONObject json = new JSONObject(manifestJson("org.example.arm", 1, 12, false));
        json.put("abi", "arm64-v8a");
        VpmManifest manifest = new VpmManifest(json.toString());
        manifest.requireProcessAbi("arm64-v8a");
        try {
            manifest.requireProcessAbi("armeabi-v7a");
            fail("32 位进程不应接受 arm64 模块");
        } catch (IllegalArgumentException expected) {
        }
    }

    // ---- 包校验 ----

    @Test
    public void packageVerifiesSignatureAndFiles() throws Exception {
        File archive = writePackage("probe.vpm", keys, "org.example.probe", 1, false, false);
        VpmPackage pack = new VpmPackage(archive);
        assertEquals("org.example.probe", pack.manifest.id);
        assertEquals(64, pack.signer.length());
        assertEquals(64, pack.digest.length());
        File out = new File(workDir, "extracted");
        pack.extract(out);
        assertTrue(new File(out, "classes.dex").isFile());
        assertTrue(new File(out, "assets/game.html").isFile());
        assertFalse("dex 应为只读", new File(out, "classes.dex").canWrite());
    }

    @Test
    public void packageRejectsTamperedAndUnsignedFiles() throws Exception {
        File tampered = writePackage("tampered.vpm", keys, "org.example.probe", 1, true, false);
        try {
            new VpmPackage(tampered);
            fail("载荷被篡改应被拒绝");
        } catch (SecurityException expected) {
        }
        File unsigned = writePackage("unsigned.vpm", keys, "org.example.probe", 1, false, true);
        try {
            new VpmPackage(unsigned);
            fail("未签名文件应被拒绝");
        } catch (java.io.IOException expected) {
        }
    }

    @Test
    public void publisherTransitionProofVerifies() throws Exception {
        String newSigner = VpmPackage.hex(MessageDigest.getInstance("SHA-256")
                .digest(otherKeys.getPublic().getEncoded()));
        Signature signer = Signature.getInstance("SHA256withRSA");
        signer.initSign(keys.getPrivate());
        signer.update(("VodPlus VPM publisher v1\norg.example.probe\n" + newSigner)
                .getBytes(StandardCharsets.UTF_8));
        String previous = VpmPackage.verifyPreviousSigner("org.example.probe", newSigner,
                keys.getPublic().getEncoded(), signer.sign());
        assertEquals(VpmPackage.hex(MessageDigest.getInstance("SHA-256")
                .digest(keys.getPublic().getEncoded())), previous);
        try {
            VpmPackage.verifyPreviousSigner("org.example.other", newSigner,
                    keys.getPublic().getEncoded(), signer.sign());
            fail("迁移凭证不应跨模块复用");
        } catch (SecurityException expected) {
        }
    }

    // ---- 安装事务与注册表 ----

    @Test
    public void installCommitUpdateAndDowngradeRules() throws Exception {
        File root = new File(workDir, "root");
        VpmRegistry registry = new VpmRegistry(root);
        VpmInstaller installer = new VpmInstaller(root, registry, "arm64-v8a");

        byte[] v1 = packageBytes(keys, "org.example.probe", 1);
        VpmInstaller.Prepared prepared = installer.prepare(new ByteArrayInputStream(v1));
        assertFalse(prepared.isUpdate());
        VpmRegistry.Record record = installer.commit(prepared);
        assertTrue(record.enabled);
        assertTrue(new File(record.versionDir(root), "module.vpm").isFile());
        assertTrue(new File(record.versionDir(root), "classes.dex").isFile());

        // 注册表重读快照一致。
        VpmRegistry reloaded = new VpmRegistry(root);
        assertEquals(1, reloaded.snapshot().size());
        assertEquals(record.digest, reloaded.find("org.example.probe").digest);
        assertEquals(1, reloaded.enabledSnapshot().size());

        // 同版本同包：已安装。
        VpmInstaller.Prepared same = installer.prepare(new ByteArrayInputStream(v1));
        assertTrue(same.sameAsInstalled());
        installer.abort(same);

        // 更新到 v2（同发布者）成功，旧版本目录清理，数据保留。
        File dataFile = new File(root, "data/org.example.probe/save.txt");
        dataFile.getParentFile().mkdirs();
        Files.write(dataFile.toPath(), "save".getBytes(StandardCharsets.UTF_8));
        byte[] v2 = packageBytes(keys, "org.example.probe", 2);
        VpmRegistry.Record updated = installer.commit(
                installer.prepare(new ByteArrayInputStream(v2)));
        assertEquals(2, updated.manifest.versionCode);
        assertFalse(new File(new File(root, "versions/org.example.probe"), record.digest).exists());
        assertTrue(dataFile.isFile());

        // 降级拒绝，索引不变。
        try {
            installer.prepare(new ByteArrayInputStream(v1));
            fail("降级应被拒绝");
        } catch (IllegalArgumentException expected) {
        }
        assertEquals(2, registry.find("org.example.probe").manifest.versionCode);

        // 不同发布者更新拒绝。
        byte[] foreign = packageBytes(otherKeys, "org.example.probe", 3);
        try {
            installer.prepare(new ByteArrayInputStream(foreign));
            fail("不同发布者应被拒绝");
        } catch (SecurityException expected) {
        }
        assertEquals(2, registry.find("org.example.probe").manifest.versionCode);
    }

    @Test
    public void registrySnapshotIsImmutable() throws Exception {
        File root = new File(workDir, "root2");
        VpmRegistry registry = new VpmRegistry(root);
        VpmInstaller installer = new VpmInstaller(root, registry, "arm64-v8a");
        installer.commit(installer.prepare(new ByteArrayInputStream(
                packageBytes(keys, "org.example.probe", 1))));
        List<VpmRegistry.Record> snapshot = registry.snapshot();
        try {
            snapshot.clear();
            fail("快照应不可变");
        } catch (UnsupportedOperationException expected) {
        }
        registry.setEnabled("org.example.probe", false);
        assertEquals(0, registry.enabledSnapshot().size());
        assertEquals(1, snapshot.size());
    }

    // ---- 生命周期 ----

    @Test
    public void lifecycleOrderFirstEnableColdStartAndReEnable() throws Exception {
        VpmRegistry.Record record = record("org.example.life", true, true);
        record.everEnabled = false;
        FakeEntry first = new FakeEntry();
        VpmLoadedModule firstModule = loaded(record, first);
        firstModule.dispatchStart(VpmLoadedModule.Reason.INSTALL, 0, true);
        assertEquals(List.of("attach", "onInstall", "onEnable", "onHostReady"), first.calls);
        firstModule.dispatchHostReady();
        assertEquals(4, first.calls.size());
        firstModule.dispatchForeground(true);
        firstModule.dispatchForeground(true);
        firstModule.dispatchForeground(false);
        assertEquals(List.of("attach", "onInstall", "onEnable", "onHostReady",
                "onHostForeground", "onHostBackground"), first.calls);
        firstModule.dispatchDisable();
        assertEquals("onDisable", first.calls.get(first.calls.size() - 1));

        record.everEnabled = true;
        FakeEntry cold = new FakeEntry();
        loaded(record, cold).dispatchStart(VpmLoadedModule.Reason.COLD_START, 0, true);
        assertEquals(List.of("attach", "onHostReady"), cold.calls);

        FakeEntry reEnable = new FakeEntry();
        loaded(record, reEnable).dispatchStart(VpmLoadedModule.Reason.ENABLE, 0, true);
        assertEquals(List.of("attach", "onEnable", "onHostReady"), reEnable.calls);
    }

    @Test
    public void nonLifecycleModuleOnlyAttachesOnOpen() throws Exception {
        VpmRegistry.Record record = record("org.example.menu", false, false);
        FakeEntry entry = new FakeEntry();
        VpmLoadedModule module = loaded(record, entry);
        module.dispatchStart(VpmLoadedModule.Reason.OPEN, 0, true);
        assertEquals(List.of("attach", "onInstall"), entry.calls);
        assertFalse(module.isReady());
        module.dispatchForeground(true);
        assertEquals(2, entry.calls.size());
    }

    // ---- supports 与隔离 ----

    @Test
    public void supportsOnlyDeclaresImplementedCapabilities() throws Exception {
        assertEquals(12, ModuleEntry.API_VERSION);
        assertEquals(3, ModuleEntry.MIN_SUPPORTED_VERSION);
        Set<String> contracts = Set.of("tasks", "network.events", "lifecycle.visibility",
                "slots", "page.toolbar", "page.edgeToEdge", "vpn.restore", "ui.bundled",
                "ui.themeColors", "skin.exclusive", "content.handlers", "content.music",
                "lifecycle", "config.module", "dialogs", "catalog", "history", "favorites",
                "settings", "config", "theme", "menus", "navigation", "home", "events",
                "fonts", "detail.slots", "player.surface", "catalog.live", "catalog.loading",
                "detail.content", "detail.playback", "dialogs.catalog");
        assertTrue(contracts.containsAll(VpmEnvironment.SUPPORTED));
        assertTrue(VpmEnvironment.SUPPORTED.containsAll(Set.of(
                "lifecycle", "catalog", "config.module", "fonts", "settings",
                "skin.exclusive", "vpn.restore", "content.handlers", "slots",
                "detail.content", "navigation", "home", "events", "dialogs")));
        assertFalse(VpmEnvironment.SUPPORTED.contains("ui.bundled"));
        assertFalse(VpmEnvironment.SUPPORTED.contains("player.surface"));
    }

    @Test
    public void environmentIsolatesDataAndPrefs() throws Exception {
        Application app = RuntimeEnvironment.getApplication();
        File root = new File(workDir, "env-root");
        VpmEnvironment first = environment(app, root, "org.example.one");
        VpmEnvironment second = environment(app, root, "org.example.two");
        assertTrue(first.supports("lifecycle"));
        assertTrue(first.supports("slots"));
        assertTrue(first.supports("catalog"));
        assertNotNull(first.tasks());
        assertEquals(new File(root, "data/org.example.one"), first.dataDirectory());
        first.context().getSharedPreferences("save", 0).edit().putString("k", "v1").commit();
        assertEquals(null, second.context().getSharedPreferences("save", 0).getString("k", null));
        assertEquals("v1", first.context().getSharedPreferences("save", 0).getString("k", null));
    }

    // ---- 任务 ----

    @Test
    public void tasksRunCancelAndInvalidate() throws Exception {
        VpmTasks tasks = new VpmTasks(RuntimeEnvironment.getApplication());
        CountDownLatch ran = new CountDownLatch(1);
        tasks.execute(ran::countDown);
        assertTrue(ran.await(5, TimeUnit.SECONDS));

        AtomicInteger counter = new AtomicInteger();
        ModuleTasks.Handle periodic = tasks.scheduleAtFixedRate(
                counter::incrementAndGet, 0, 20, TimeUnit.MILLISECONDS);
        long deadline = System.currentTimeMillis() + 5000;
        while (counter.get() < 2 && System.currentTimeMillis() < deadline) Thread.sleep(10);
        assertTrue(counter.get() >= 2);
        periodic.cancel();
        int stopped = counter.get();
        Thread.sleep(80);
        assertEquals(stopped, counter.get());

        tasks.invalidate();
        assertFalse(tasks.isActive());
        CountDownLatch dropped = new CountDownLatch(1);
        tasks.execute(dropped::countDown);
        assertFalse(dropped.await(200, TimeUnit.MILLISECONDS));
    }


    // ---- 阶段2：处理器 / 站源 / 代理 / VPN ----

    @Test
    public void handlerMatchPriorityAndConflict() {
        var pdf = new VpmContentRule("org.example.pdf", "pdfreader", "reader",
                Set.of("pdf"), Set.of("PDF"), Set.of("pdf"), Set.of("application/pdf"), false);
        var music = new VpmContentRule("org.example.music", "nowplaying", "player",
                Set.of("music"), Set.of(), Set.of(), Set.of(), true);
        var otherMusic = new VpmContentRule("org.example.other", "tunes", "player",
                Set.of("audio"), Set.of(), Set.of(), Set.of(), false);
        List<VpmContentRule> rules = List.of(pdf, music);
        assertEquals(pdf, VpmContentRule.match(rules, "org.example.pdf:pdfreader", "", "", ""));
        assertEquals(pdf, VpmContentRule.match(rules, "pdfreader", "", "", ""));
        assertEquals(music, VpmContentRule.match(rules, "mp3", "", "", ""));
        assertEquals(pdf, VpmContentRule.match(rules, "", "手册[PDF]", "", ""));
        assertEquals(pdf, VpmContentRule.match(rules, "", "", "https://x/a.pdf?y=1", ""));
        assertEquals(pdf, VpmContentRule.match(rules, "", "", "", "application/pdf; charset=binary"));
        // 精确指定不存在的模块不回退别名，未匹配交回原流程。
        assertEquals(null, VpmContentRule.match(rules, "org.example.missing:pdfreader", "", "", ""));
        assertEquals(null, VpmContentRule.match(rules, "unknown", "", "", ""));
        assertEquals("music", VpmContentRule.conflict(List.of(music), List.of(otherMusic)));
        assertEquals("", VpmContentRule.conflict(List.of(pdf), List.of(music)));
    }

    @Test
    public void manifestParsesHandlersSlotsAndSkin() throws Exception {
        JSONObject json = new JSONObject(manifestJson("org.example.skin", 1, 12, true));
        json.put("homeRoute", "home");
        json.put("handlers", new org.json.JSONArray().put(new JSONObject()
                .put("id", "pdfreader").put("route", "reader")
                .put("types", new org.json.JSONArray().put("pdf"))));
        json.put("detailSlots", new org.json.JSONArray().put(new JSONObject()
                .put("position", "detail.content").put("route", "cinema")
                .put("global", true).put("homeOnly", true)));
        VpmManifest manifest = new VpmManifest(json.toString());
        assertTrue(manifest.skinExclusive);
        assertEquals(1, manifest.handlers.size());
        assertEquals(1, manifest.detailSlots.size());
        assertTrue(manifest.detailSlots.get(0).global());
        assertTrue(manifest.detailSlots.get(0).homeOnly());
    }

    @Test
    public void moduleSiteKeyRoundTrip() {
        String key = VpmHost.sourceKey("org.example.emby", "account-1");
        assertEquals("vpm:org.example.emby:account-1", key);
        assertTrue(VpmHost.isModuleSite(key));
        assertEquals("org.example.emby", VpmHost.moduleIdOfSite(key));
        assertEquals("account-1", VpmHost.instanceIdOfSite(key));
        assertFalse(VpmHost.isModuleSite("normal-site"));
    }

    @Test
    public void proxyHostsScopeAndExclusions() {
        assertEquals(List.of("*"), VpmProxy.hostsOf(Map.of(), Set.of()));
        assertEquals(List.of("a.example", "b.example"),
                VpmProxy.hostsOf(Map.of("vod", "a.example,b.example"), Set.of()));
        assertEquals(List.of("a.example"),
                VpmProxy.hostsOf(Map.of("vod", "a.example,b.example"), Set.of("b.example")));
    }

    @Test
    public void vpnRestoreStateMachine() {
        assertEquals(com.fongmi.vodplus.module.VpnRestore.Result.DISABLED,
                VpmVpn.check(false, true, true, true, false));
        assertEquals(com.fongmi.vodplus.module.VpnRestore.Result.DISABLED,
                VpmVpn.check(true, false, true, true, false));
        assertEquals(com.fongmi.vodplus.module.VpnRestore.Result.NOT_FOREGROUND,
                VpmVpn.check(true, true, false, true, false));
        assertEquals(com.fongmi.vodplus.module.VpnRestore.Result.NOT_AUTHORIZED,
                VpmVpn.check(true, true, true, false, false));
        assertEquals(com.fongmi.vodplus.module.VpnRestore.Result.BUSY,
                VpmVpn.check(true, true, true, true, true));
        assertEquals(com.fongmi.vodplus.module.VpnRestore.Result.ACCEPTED,
                VpmVpn.check(true, true, true, true, false));
    }

    @Test
    public void moduleConfigUrlParsing() {
        assertEquals("vpm://org.example.books/vod", VpmServices.moduleConfigUrl("org.example.books"));
        assertEquals("org.example.books",
                VpmServices.moduleIdOfConfigUrl("vpm://org.example.books/vod"));
        assertEquals("", VpmServices.moduleIdOfConfigUrl("https://example.com/vod.json"));
    }


    @Test
    public void slotFilteringRules() {
        var content = new VpmManifest.SlotDecl("detail.content", "详情", "cinema", 10,
                "", false, false, null);
        var globalContent = new VpmManifest.SlotDecl("detail.content", "详情", "cinema", 10,
                "", true, true, null);
        var comment = new VpmManifest.SlotDecl("comment.actions", "影评", "reviews", 30,
                "site-a", false, false, null);
        // detail.content 默认只限本模块站源，global 才跨源。
        assertTrue(VpmSlots.matches("org.example.skin", content,
                "vpm:org.example.skin:acc", "", Set.of()));
        assertFalse(VpmSlots.matches("org.example.skin", content, "site-a", "", Set.of()));
        assertTrue(VpmSlots.matches("org.example.skin", globalContent,
                "site-a", "org.example.skin", Set.of()));
        // homeOnly 仅默认首页期间。
        assertFalse(VpmSlots.matches("org.example.skin", globalContent,
                "site-a", "org.example.other", Set.of()));
        // site 精确匹配与祖先跳过。
        assertTrue(VpmSlots.matches("org.example.reviews", comment, "site-a", "", Set.of()));
        assertFalse(VpmSlots.matches("org.example.reviews", comment, "site-b", "", Set.of()));
        assertFalse(VpmSlots.matches("org.example.reviews", comment,
                "site-a", "", Set.of("org.example.reviews")));
    }

    @Test
    public void slotSnapshotOnlyDisplayFields() throws Exception {
        JSONObject media = new JSONObject()
                .put("site", "s").put("id", "1").put("title", "片")
                .put("url", "https://secret.example/play.m3u8")
                .put("token", "secret");
        JSONObject snapshot = VpmSlots.displaySnapshot(media, true);
        assertEquals("片", snapshot.getString("title"));
        assertFalse(snapshot.has("url"));
        assertFalse(snapshot.has("token"));
        assertTrue(snapshot.getBoolean("detail"));
    }

    // ---- 夹具 ----

    private VpmRegistry.Record record(String id, boolean lifecycle, boolean everEnabled)
            throws Exception {
        VpmRegistry.Record record = new VpmRegistry.Record(
                new VpmManifest(manifestJson(id, 1, 12, lifecycle)), "0".repeat(64), "1".repeat(64));
        record.enabled = true;
        record.everEnabled = everEnabled;
        return record;
    }

    private VpmLoadedModule loaded(VpmRegistry.Record record, FakeEntry entry) {
        VpmEnvironment bound = new VpmEnvironment(RuntimeEnvironment.getApplication(),
                new File(workDir, "life-root"), record,
                new File(workDir, "version"), "arm64-v8a");
        return new VpmLoadedModule(record, entry, bound);
    }

    private VpmEnvironment environment(Application app, File root, String id) {
        try {
            VpmRegistry.Record record = record(id, false, true);
            return new VpmEnvironment(app, root, record, new File(workDir, "version"), "arm64-v8a");
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    private String manifestJson(String id, int versionCode, int sdk, boolean lifecycle)
            throws Exception {
        JSONObject files = new JSONObject();
        files.put("classes.dex", sha256("dex-bytes".getBytes(StandardCharsets.UTF_8)));
        files.put("assets/game.html", sha256("<html/>".getBytes(StandardCharsets.UTF_8)));
        JSONObject json = new JSONObject();
        json.put("id", id);
        json.put("name", "Probe");
        json.put("description", "test module");
        json.put("developer", "tester");
        json.put("version", "1." + versionCode);
        json.put("versionCode", versionCode);
        json.put("sdk", sdk);
        json.put("minSdk", 26);
        json.put("abi", "any");
        json.put("kind", "ui");
        json.put("lifecycle", lifecycle);
        json.put("entry", "org.example.probe.ProbeEntry");
        json.put("desktopRoute", "game");
        json.put("files", files);
        return json.toString();
    }

    private byte[] packageBytes(KeyPair signer, String id, int versionCode) throws Exception {
        return buildPackage(signer, id, versionCode, false, false);
    }

    private File writePackage(String name, KeyPair signer, String id, int versionCode,
                              boolean tamper, boolean unsigned) throws Exception {
        File file = new File(workDir, name);
        Files.write(file.toPath(), buildPackage(signer, id, versionCode, tamper, unsigned));
        return file;
    }

    private byte[] buildPackage(KeyPair signer, String id, int versionCode,
                                boolean tamper, boolean unsigned) throws Exception {
        byte[] manifest = manifestJson(id, versionCode, 12, false)
                .getBytes(StandardCharsets.UTF_8);
        Signature signature = Signature.getInstance("SHA256withRSA");
        signature.initSign(signer.getPrivate());
        signature.update(manifest);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            put(zip, "manifest.json", manifest);
            put(zip, "signer.pub", Base64.encodeToString(
                    signer.getPublic().getEncoded(), Base64.NO_WRAP)
                    .getBytes(StandardCharsets.UTF_8));
            put(zip, "signature.sig", Base64.encodeToString(
                    signature.sign(), Base64.NO_WRAP).getBytes(StandardCharsets.UTF_8));
            put(zip, "classes.dex", (tamper ? "evil-bytes" : "dex-bytes")
                    .getBytes(StandardCharsets.UTF_8));
            put(zip, "assets/game.html", "<html/>".getBytes(StandardCharsets.UTF_8));
            if (unsigned) put(zip, "assets/extra.txt", "x".getBytes(StandardCharsets.UTF_8));
        }
        return bytes.toByteArray();
    }

    private void put(ZipOutputStream zip, String name, byte[] content) throws Exception {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content);
        zip.closeEntry();
    }

    private String sha256(byte[] content) throws Exception {
        return VpmPackage.hex(MessageDigest.getInstance("SHA-256").digest(content));
    }

    private static final class FakeEntry implements ModuleEntry {
        final List<String> calls = new ArrayList<>();

        @Override public void attach(ModuleEnvironment environment) { calls.add("attach"); }
        @Override public void onInstall() { calls.add("onInstall"); }
        @Override public void onEnable() { calls.add("onEnable"); }
        @Override public void onHostReady() { calls.add("onHostReady"); }
        @Override public void onHostForeground() { calls.add("onHostForeground"); }
        @Override public void onHostBackground() { calls.add("onHostBackground"); }
        @Override public void onDisable() { calls.add("onDisable"); }
    }
}
