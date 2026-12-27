/* 跨模块插槽：按启用/site/homeOnly/祖先过滤，只传展示字段；
 * list 不加载提供方，mount/open 才加载；换片/销毁关闭旧会话，空态不留高度。 */
package com.fongmi.android.tv.vpm;

import android.app.Activity;
import android.content.Intent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import com.fongmi.vodplus.module.ModulePage;
import com.fongmi.vodplus.module.detail.DetailHost;
import com.fongmi.vodplus.module.detail.DetailSlot;
import com.fongmi.vodplus.module.slot.SlotHost;
import com.fongmi.vodplus.module.slot.SlotInfo;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

public final class VpmSlots {

    private static final Pattern CUSTOM =
            Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{1,95}:[A-Za-z][A-Za-z0-9._-]{0,63}");
    private static final List<String> DISPLAY_FIELDS = List.of(
            "site", "id", "title", "poster", "year", "type", "director", "actors",
            "doubanId", "description", "slotData");

    private VpmSlots() {
    }

    public record Decl(VpmRegistry.Record owner, VpmManifest.SlotDecl slot, SlotInfo info,
                       boolean legacy) {
    }

    /** 插槽过滤（纯逻辑可单测）：启用、site 精确、homeOnly、detail.content 归属、祖先跳过。 */
    public static boolean matches(String ownerId, VpmManifest.SlotDecl slot, String siteKey,
                                  String defaultHomeId, Set<String> ancestors) {
        if (ancestors != null && ancestors.contains(ownerId)) return false;
        if (slot.homeOnly() && !ownerId.equals(defaultHomeId)) return false;
        if (!slot.site().isEmpty() && !slot.site().equals(siteKey)) return false;
        if (DetailSlot.CONTENT.equals(slot.position()) && !slot.global()) {
            return ownerId.equals(VpmHost.moduleIdOfSite(siteKey));
        }
        return true;
    }

    public static List<Decl> find(String siteKey, Set<String> ancestors, boolean includeContent) {
        List<Decl> out = new ArrayList<>();
        String defaultHome = VpmHost.defaultHomeId();
        for (VpmRegistry.Record record : VpmHost.snapshot()) {
            if (!record.enabled || record.manifest.sdk < 10
                    || record.manifest.entry.isEmpty()) continue;
            for (VpmManifest.SlotDecl slot : record.manifest.detailSlots) {
                if (!includeContent && DetailSlot.CONTENT.equals(slot.position())) continue;
                if (CUSTOM.matcher(slot.position()).matches()) {
                    if (record.manifest.sdk < 12) continue;
                } else if (siteKey == null || siteKey.isEmpty()) {
                    continue;
                }
                if (!matches(record.id(), slot, siteKey == null ? "" : siteKey,
                        defaultHome, ancestors)) continue;
                Set<String> modes = slot.presentations();
                boolean legacy = modes == null;
                if (legacy) {
                    if (CUSTOM.matcher(slot.position()).matches()) continue;
                    modes = Set.of(DetailSlot.COMMENT_ACTIONS.equals(slot.position())
                            ? SlotInfo.SHEET : SlotInfo.INLINE);
                }
                if (modes.isEmpty()) continue;
                SlotInfo info = new SlotInfo(record.id(), record.manifest.name, slot.position(),
                        slot.route(), slot.title(), slot.order(), modes);
                out.add(new Decl(record, slot, info, legacy));
            }
        }
        out.sort(Comparator.comparingInt((Decl d) -> d.info().order)
                .thenComparing(d -> d.info().moduleId).thenComparing(d -> d.info().route));
        return out;
    }

    /** 只保留展示字段并限长，禁止播放链接/凭据跨模块。 */
    public static JSONObject displaySnapshot(JSONObject media, boolean detail) throws Exception {
        JSONObject copy = new JSONObject();
        if (media != null) {
            for (String key : DISPLAY_FIELDS) {
                if (media.has(key)) copy.put(key, media.get(key));
            }
        }
        copy.put("detail", detail);
        if (copy.toString().length() > 65536)
            throw new IllegalArgumentException("插槽参数超过 65536 字符");
        return copy;
    }

    public static SlotHost session(Activity activity, VpmPageSession parent,
                                   JSONObject media, DetailHost detail) {
        return new Session(activity, parent, media, detail);
    }

    private static final class Session implements SlotHost {
        private final Activity activity;
        private final VpmPageSession parent;
        private final DetailHost detail;
        private final String site;
        private final JSONObject selection;
        private final List<Mount> mounts = new ArrayList<>();
        private final List<Runnable> listeners = new ArrayList<>();
        private final AutoCloseable changeSubscription;
        private List<Decl> decls;
        private boolean closed;

        Session(Activity activity, VpmPageSession parent, JSONObject media, DetailHost detail) {
            this.activity = activity;
            this.parent = parent;
            this.detail = detail;
            this.site = media == null ? "" : media.optString("site");
            try {
                this.selection = displaySnapshot(media, detail != null);
            } catch (Exception e) {
                throw new IllegalArgumentException(e);
            }
            this.decls = find(site, parent == null ? Set.of() : parent.slotAncestors(), false);
            this.changeSubscription = VpmHost.onModulesChanged(this::refresh);
            if (parent != null) parent.registerSlotSession(this);
        }

        private boolean alive() {
            return !closed && (parent == null || !parent.isDestroyed());
        }

        private Decl resolve(SlotInfo info) {
            if (!alive()) return null;
            for (Decl decl : decls) if (decl.info() == info) return decl;
            return null;
        }

        @Override public List<SlotInfo> list(String position) {
            List<SlotInfo> out = new ArrayList<>();
            if (!alive()) return out;
            for (Decl decl : decls) {
                if (position == null || position.isEmpty()
                        || position.equals(decl.info().position)) out.add(decl.info());
            }
            return List.copyOf(out);
        }

        @Override public boolean open(SlotInfo info, String mode) {
            Decl decl = resolve(info);
            if (decl == null || !info.supports(mode)) return false;
            if (parent != null && !parent.isVisible()) return false;
            Intent intent = new Intent();
            intent.setClassName(activity, "com.fongmi.android.tv.ui.activity.VpmPageActivity");
            intent.putExtra("moduleId", info.moduleId);
            intent.putExtra("route", info.route);
            intent.putExtra("instanceId", VpmHost.instanceIdOfSite(site));
            intent.putExtra("selection", selection.toString());
            activity.startActivity(intent);
            return true;
        }

        @Override public Binding mount(SlotInfo info, ViewGroup container) {
            Decl decl = resolve(info);
            if (decl == null || !info.supports(SlotInfo.INLINE)) return () -> { };
            return bind(new Mount(info.position, decl, container));
        }

        @Override public Binding mount(String position, ViewGroup container) {
            if (!alive() || position == null || position.isEmpty()) return () -> { };
            return bind(new Mount(position, null, container));
        }

        private Binding bind(Mount mount) {
            for (Mount previous : new ArrayList<>(mounts)) {
                if (previous.container == mount.container
                        && previous.position.equals(mount.position)) previous.close();
            }
            mounts.add(mount);
            mount.rebuild();
            return mount;
        }

        @Override public Binding onChanged(Runnable listener) {
            listeners.add(listener);
            return () -> listeners.remove(listener);
        }

        private void refresh() {
            if (!alive()) return;
            List<Decl> next = find(site, parent == null ? Set.of() : parent.slotAncestors(), false);
            boolean same = next.size() == decls.size();
            if (same) {
                for (int i = 0; i < next.size(); i++) {
                    if (next.get(i).owner() != decls.get(i).owner()
                            || !next.get(i).info().route.equals(decls.get(i).info().route)) {
                        same = false;
                        break;
                    }
                }
            }
            if (same) return;
            decls = next;
            for (Mount mount : new ArrayList<>(mounts)) mount.rebuild();
            for (Runnable listener : new ArrayList<>(listeners)) listener.run();
        }

        @Override public void close() {
            if (closed) return;
            closed = true;
            try {
                changeSubscription.close();
            } catch (Exception ignored) {
            }
            for (Mount mount : new ArrayList<>(mounts)) mount.close();
            mounts.clear();
            listeners.clear();
            decls = List.of();
        }

        private final class Mount implements Binding {
            final String position;
            final Decl single;
            final ViewGroup container;
            final List<VpmPageSession> children = new ArrayList<>();
            private boolean mountClosed;

            Mount(String position, Decl single, ViewGroup container) {
                this.position = position;
                this.single = single;
                this.container = container;
            }

            void rebuild() {
                clearChildren();
                if (mountClosed || !alive()) return;
                LinearLayout column = new LinearLayout(activity);
                column.setOrientation(LinearLayout.VERTICAL);
                container.addView(column, new ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                boolean any = false;
                for (Decl decl : decls) {
                    if (!decl.info().position.equals(position)
                            || !decl.info().supports(SlotInfo.INLINE)) continue;
                    if (single != null && decl != single) continue;
                    any = true;
                    FrameLayout frame = new FrameLayout(activity);
                    frame.setVisibility(View.GONE);
                    column.addView(frame, new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT));
                    loadInto(decl, frame);
                }
                // 空态不留高度。
                column.setVisibility(any ? View.VISIBLE : View.GONE);
            }

            private void loadInto(Decl decl, FrameLayout frame) {
                VpmHost.runOnWorker(() -> {
                    VpmLoadedModule loaded;
                    try {
                        loaded = VpmHost.loadSync(decl.owner().id());
                    } catch (Exception e) {
                        return;
                    }
                    VpmHost.postMain(() -> {
                        if (mountClosed || closed || !alive()) return;
                        try {
                            ModulePage page;
                            VpmPageSession child = new VpmPageSession(
                                    new InlineContainer(activity, decl.owner().id()), loaded, decl.info().route,
                                    VpmHost.instanceIdOfSite(site));
                            child.setSelection(selection);
                            child.setInlineSlot(true);
                            Set<String> ancestors = new LinkedHashSet<>(
                                    parent == null ? Set.of() : parent.slotAncestors());
                            ancestors.add(parent == null ? "" : parent.moduleId());
                            child.setSlotAncestors(ancestors);
                            if (decl.legacy()) {
                                var provider = loaded.entry.detail();
                                if (provider == null || detail == null) return;
                                page = provider.create(decl.info().route, detail);
                                if (page == null) return;
                                child.setDetailPage(page, detail);
                            }
                            View view = child.createView(null);
                            if (view == null) {
                                child.destroy();
                                return;
                            }
                            children.add(child);
                            frame.addView(view, new FrameLayout.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.WRAP_CONTENT));
                            frame.setVisibility(View.VISIBLE);
                            child.setVisible(parent == null || parent.isVisible());
                        } catch (RuntimeException | LinkageError ignored) {
                            frame.setVisibility(View.GONE);
                        }
                    });
                }, error -> { });
            }

            private void clearChildren() {
                for (VpmPageSession child : children) child.destroy();
                children.clear();
                container.removeAllViews();
            }

            @Override public void close() {
                if (mountClosed) return;
                mountClosed = true;
                clearChildren();
                mounts.remove(this);
            }
        }
    }

    /** 内嵌容器：openPage 转独立页，back 无操作，工具栏/系统栏不可用。 */
    static final class InlineContainer implements VpmPageSession.Container {
        private final Activity activity;
        private final String moduleId;

        InlineContainer(Activity activity, String moduleId) {
            this.activity = activity;
            this.moduleId = moduleId;
        }

        @Override public Activity activity() { return activity; }

        @Override public void openPage(String route, String instanceId) {
            Intent intent = new Intent();
            intent.setClassName(activity, "com.fongmi.android.tv.ui.activity.VpmPageActivity");
            intent.putExtra("moduleId", moduleId);
            intent.putExtra("route", route == null ? "" : route);
            intent.putExtra("instanceId", instanceId == null ? "" : instanceId);
            activity.startActivity(intent);
        }

        @Override public void back() { }
        @Override public boolean setToolbarActions(View actions) { return false; }
        @Override public boolean systemBars(int s, int n, boolean d) { return false; }

        @Override public void launch(Intent intent,
                                     java.util.function.Consumer<com.fongmi.vodplus.module.ExternalResult> result) {
            result.accept(new com.fongmi.vodplus.module.ExternalResult(Activity.RESULT_CANCELED, null));
        }

        @Override public void permissions(String[] names,
                                          java.util.function.Consumer<java.util.Map<String, Boolean>> result) {
            java.util.Map<String, Boolean> granted = new java.util.HashMap<>();
            for (String name : names) granted.put(name, false);
            result.accept(granted);
        }
    }
}
