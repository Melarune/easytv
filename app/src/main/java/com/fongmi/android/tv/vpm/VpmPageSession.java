/* 页面会话：PageHost 宿主实现（独立页/内嵌插槽/Tab 共用），UI 与请求随销毁释放。
 * 未适配能力返回 false/NONE，不模拟成功。 */
package com.fongmi.android.tv.vpm;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.graphics.PathParser;

import com.bumptech.glide.Glide;
import com.fongmi.android.tv.theme.WebHtvAlertDialogBuilder;
import com.fongmi.vodplus.module.ExternalResult;
import com.fongmi.vodplus.module.MediaCard;
import com.fongmi.vodplus.module.ModuleEnvironment;
import com.fongmi.vodplus.module.ModulePage;
import com.fongmi.vodplus.module.PageHost;
import com.fongmi.vodplus.module.PageWidgets;
import com.fongmi.vodplus.module.VpnControl;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

public final class VpmPageSession implements PageHost {

    /** 页面容器（VpmPageActivity）提供的宿主侧动作。 */
    public interface Container {
        Activity activity();
        void openPage(String route, String instanceId);
        void back();
        boolean setToolbarActions(View actions);
        boolean systemBars(int status, int navigation, boolean darkIcons);
        void launch(Intent intent, Consumer<ExternalResult> result);
        void permissions(String[] names, Consumer<Map<String, Boolean>> result);
    }

    private final Container container;
    private final VpmLoadedModule loaded;
    private final String route;
    private final String instanceId;
    private final ExecutorService requests = Executors.newCachedThreadPool(runnable -> {
        Thread thread = new Thread(runnable, "vpm-page-request");
        thread.setDaemon(true);
        return thread;
    });
    private final Set<Future<?>> pending = ConcurrentHashMap.newKeySet();
    private final List<Consumer<Rect>> insetListeners = new ArrayList<>();
    private ModulePage page;
    private ModulePage detailPage;
    private com.fongmi.vodplus.module.detail.DetailHost detailHost;
    private com.fongmi.vodplus.module.content.ContentHost contentHost;
    private org.json.JSONObject selection = new org.json.JSONObject();
    private boolean inlineSlot;
    private java.util.Set<String> slotAncestors = java.util.Set.of();
    private final java.util.List<AutoCloseable> subscriptions = new ArrayList<>();
    private final java.util.List<com.fongmi.vodplus.module.slot.SlotHost> slotSessions = new ArrayList<>();
    private View view;
    private Rect safeInsets = new Rect();
    private volatile boolean destroyed;
    private boolean visible;

    public VpmPageSession(Container container, VpmLoadedModule loaded,
                          String route, String instanceId) {
        this.container = container;
        this.loaded = loaded;
        this.route = route == null ? "" : route;
        this.instanceId = instanceId == null ? "" : instanceId;
    }

    public String moduleId() { return loaded.id(); }
    public String route() { return route; }
    public boolean isDestroyed() { return destroyed; }
    public boolean isVisible() { return visible && !destroyed; }

    public void setSelection(org.json.JSONObject value) {
        selection = value == null ? new org.json.JSONObject() : value;
    }

    void setInlineSlot(boolean value) { inlineSlot = value; }
    void setSlotAncestors(java.util.Set<String> value) { slotAncestors = value; }
    java.util.Set<String> slotAncestors() { return slotAncestors; }

    void setDetailPage(ModulePage page,
                       com.fongmi.vodplus.module.detail.DetailHost detail) {
        this.detailPage = page;
        this.detailHost = detail;
        VpmDetail.bindDetailSession(detail, this);
    }

    public void setContentHost(com.fongmi.vodplus.module.content.ContentHost content) {
        this.contentHost = content;
    }

    void registerSlotSession(com.fongmi.vodplus.module.slot.SlotHost slots) {
        slotSessions.add(slots);
    }

    /** 主线程创建页面视图；返回 null 表示模块未提供该路由。 */
    public View createView(Bundle savedState) {
        if (contentHost != null) {
            page = loaded.entry.onContentOpen(contentHost);
        } else if (detailPage != null) {
            page = detailPage;
        } else {
            var provider = loaded.entry.pages();
            if (provider == null) return null;
            page = provider.create(route, instanceId);
        }
        if (page == null) return null;
        VpmHost.registerSession(this);
        view = page.createView(this, savedState);
        if (view == null) {
            destroy();
            return null;
        }
        return view;
    }

    public ModulePage page() { return page; }

    /** 压栈时移出容器的原视图，弹栈时直接复用，避免重建丢失页面状态。 */
    public View detachView() { return view; }

    public void setVisible(boolean show) {
        if (destroyed || page == null || visible == show) return;
        visible = show;
        try {
            if (show) page.onVisible();
            else page.onHidden();
        } catch (RuntimeException ignored) {
        }
    }

    public boolean handleBack() {
        if (destroyed || page == null) return false;
        try {
            return page.onBack();
        } catch (RuntimeException e) {
            return false;
        }
    }

    public void saveState(Bundle state) {
        if (destroyed || page == null) return;
        try {
            page.saveState(state);
        } catch (RuntimeException ignored) {
        }
    }

    /** 停用/卸载/换版时宿主主动失效：撤视图并关闭容器页。 */
    void invalidateFromHost() {
        if (destroyed) return;
        destroy();
        container.back();
    }

    public void destroy() {
        if (destroyed) return;
        destroyed = true;
        VpmHost.unregisterSession(this);
        for (Future<?> future : pending) future.cancel(true);
        pending.clear();
        requests.shutdownNow();
        synchronized (insetListeners) {
            insetListeners.clear();
        }
        for (AutoCloseable subscription : subscriptions) {
            try {
                subscription.close();
            } catch (Exception ignored) {
            }
        }
        subscriptions.clear();
        for (var slots : slotSessions) {
            try {
                slots.close();
            } catch (Exception ignored) {
            }
        }
        slotSessions.clear();
        if (page != null) {
            try {
                if (visible) page.onHidden();
            } catch (RuntimeException ignored) {
            }
            visible = false;
            try {
                page.destroy();
            } catch (RuntimeException ignored) {
            }
            page = null;
            if (contentHost != null) {
                try {
                    loaded.entry.onContentClose(contentHost);
                } catch (RuntimeException ignored) {
                }
                contentHost = null;
            }
        }
    }

    /** 容器报告安全区变化（像素）；普通页由容器传零，避免重复留白。 */
    public void reportSafeInsets(Rect insets) {
        safeInsets = new Rect(insets);
        List<Consumer<Rect>> copy;
        synchronized (insetListeners) {
            copy = new ArrayList<>(insetListeners);
        }
        for (Consumer<Rect> listener : copy) {
            try {
                listener.accept(new Rect(safeInsets));
            } catch (RuntimeException ignored) {
            }
        }
    }

    // ---- PageHost ----

    @Override public Context context() { return container.activity(); }
    @Override public ModuleEnvironment environment() { return loaded.environment; }
    @Override public String instanceId() { return instanceId; }
    @Override public Rect safeInsets() { return new Rect(safeInsets); }

    @Override
    public AutoCloseable onSafeInsetsChanged(Consumer<Rect> listener) {
        synchronized (insetListeners) {
            insetListeners.add(listener);
        }
        listener.accept(new Rect(safeInsets));
        return () -> {
            synchronized (insetListeners) {
                insetListeners.remove(listener);
            }
        };
    }

    @Override public boolean setToolbarActions(View actions) {
        return !destroyed && container.setToolbarActions(actions);
    }

    @Override public void openPage(String route, String instanceId) {
        if (!destroyed) container.openPage(route, instanceId);
    }

    @Override public void openSheet(String route, String instanceId) {
        // 阶段1无底部面板容器，降级为整页打开同一路由（不声明 compactSheets 能力）。
        openPage(route, instanceId);
    }

    @Override public void back() {
        if (!destroyed) container.back();
    }

    @Override public void openDetail(String site, String id, String title, String poster) {
        if (destroyed) return;
        com.fongmi.android.tv.ui.activity.VideoActivity.start(
                container.activity(), site, id, title, poster);
    }

    @Override public void openContent(org.json.JSONObject item) {
        if (destroyed || item == null) return;
        if (!VpmContent.dispatchCard(container.activity(), item)) {
            openDetail(item.optString("site"), item.optString("id"),
                    item.optString("title"), item.optString("poster"));
        }
    }

    @Override public com.fongmi.vodplus.module.content.ContentHost content() {
        return contentHost;
    }

    @Override public org.json.JSONObject selection() {
        try {
            return new org.json.JSONObject(selection.toString());
        } catch (Exception e) {
            return new org.json.JSONObject();
        }
    }

    @Override public boolean isInlineSlot() { return inlineSlot; }

    @Override public com.fongmi.vodplus.module.slot.SlotHost slots(org.json.JSONObject media) {
        return VpmSlots.session(container.activity(), this, media, detailHost);
    }

    @Override public void play(String url, String title) {
        if (destroyed || url == null || url.isEmpty()) return;
        com.fongmi.android.tv.ui.activity.VideoActivity.start(container.activity(), url);
    }

    @Override public void openMedia(com.fongmi.vodplus.module.media.ModuleMedia media) {
        if (destroyed || media == null || media.lines.isEmpty()) {
            throw new IllegalArgumentException("整剧推送为空");
        }
        // 以首线路首集直链进入宿主播放；动态取址由模块 resolve 后再 play。
        var episode = media.lines.get(0).episodes.isEmpty()
                ? null : media.lines.get(0).episodes.get(0);
        if (episode == null || episode.dynamic || episode.resource.isEmpty())
            throw new UnsupportedOperationException("动态取址整剧推送未适配");
        play(episode.resource, media.title);
    }

    @Override public AutoCloseable listen(String event, Runnable callback) {
        AutoCloseable subscription = VpmHost.listenEvent(event, () -> {
            if (!destroyed) callback.run();
        });
        subscriptions.add(subscription);
        return subscription;
    }

    @Override public com.fongmi.vodplus.module.navigation.NavigationHost navigation() {
        return VpmNavigation.host(container.activity(), loaded.record);
    }

    @Override public boolean showDialog(String name) {
        if (destroyed || !visible) return false;
        return VpmNavigation.showDialog(container.activity(), this, name);
    }

    @Override public boolean showCategories(org.json.JSONArray types, int current,
                                            IntConsumer selected) {
        if (destroyed || types == null || types.length() == 0) return false;
        String[] names = new String[types.length()];
        for (int i = 0; i < types.length(); i++)
            names[i] = types.optJSONObject(i) == null ? "" : types.optJSONObject(i).optString("name");
        choose("分类", names, selected);
        return true;
    }

    @Override public boolean showFilters(org.json.JSONArray filters,
                                         Map<String, String> active,
                                         java.util.function.BiConsumer<String, String> selected) {
        if (destroyed || filters == null || filters.length() == 0) return false;
        String[] names = new String[filters.length()];
        for (int i = 0; i < filters.length(); i++)
            names[i] = filters.optJSONObject(i) == null ? "" : filters.optJSONObject(i).optString("name");
        choose("筛选", names, index -> {
            org.json.JSONObject filter = filters.optJSONObject(index);
            if (filter == null) return;
            org.json.JSONArray values = filter.optJSONArray("values");
            if (values == null || values.length() == 0) return;
            String[] labels = new String[values.length()];
            for (int i = 0; i < values.length(); i++)
                labels[i] = values.optJSONObject(i) == null ? "" : values.optJSONObject(i).optString("name");
            choose(filter.optString("name"), labels, valueIndex -> {
                org.json.JSONObject value = values.optJSONObject(valueIndex);
                selected.accept(filter.optString("key"),
                        value == null ? "" : value.optString("value"));
            });
        });
        return true;
    }

    @Override public void requestDesktopShortcut() {
        VpmNavigation.requestShortcut(container.activity(), loaded.record);
    }

    @Override public Context moduleViewContext() {
        return VpmNavigation.moduleViewContext(container.activity(), loaded);
    }

    @Override public Map<String, Integer> themeColors() {
        return loaded.record.manifest.inheritHostTheme
                ? VpmNavigation.themeColors(container.activity()) : Map.of();
    }

    @Override public void message(String text) {
        if (destroyed || text == null || text.isEmpty()) return;
        Toast.makeText(container.activity(), text, Toast.LENGTH_SHORT).show();
    }

    @Override public void image(String url, ImageView target) {
        if (destroyed || target == null) return;
        Glide.with(container.activity()).load(url).into(target);
    }

    @Override public void style(View view) {
        android.graphics.Typeface typeface = VpmServices.currentTypeface(container.activity());
        if (typeface != null) applyTypeface(view, typeface);
    }

    private void applyTypeface(View view, android.graphics.Typeface typeface) {
        if (view instanceof TextView text && !"font:local".equals(view.getTag())) {
            text.setTypeface(typeface, text.getTypeface() == null
                    ? android.graphics.Typeface.NORMAL : text.getTypeface().getStyle());
        }
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) applyTypeface(group.getChildAt(i), typeface);
        }
    }

    @Override public PageWidgets widgets() { return new Widgets(); }

    @Override
    public VpnControl vpn() {
        return VpmVpn.control(this, loaded.record);
    }

    @Override public void launch(Intent intent, Consumer<ExternalResult> result) {
        if (destroyed) return;
        container.launch(intent, value -> {
            if (!destroyed) result.accept(value);
        });
    }

    @Override public void permissions(String[] names, Consumer<Map<String, Boolean>> result) {
        if (destroyed) return;
        container.permissions(names, value -> {
            if (!destroyed) result.accept(value);
        });
    }

    @Override
    public void dialog(String title, View content, String action, Runnable confirm) {
        if (destroyed) return;
        WebHtvAlertDialogBuilder builder = new WebHtvAlertDialogBuilder(container.activity());
        builder.setTitle(title);
        builder.setView(content);
        if (confirm == null) {
            builder.setPositiveButton("关闭", null);
        } else {
            builder.setPositiveButton(action == null || action.isEmpty() ? "确定" : action,
                    (dialog, which) -> confirm.run());
            builder.setNegativeButton("取消", null);
        }
        builder.show();
    }

    @Override
    public void choose(String title, String[] items, IntConsumer result) {
        if (destroyed) return;
        new WebHtvAlertDialogBuilder(container.activity())
                .setTitle(title)
                .setItems(items, (dialog, which) -> result.accept(which))
                .show();
    }

    @Override
    public boolean systemBars(int status, int navigation, boolean darkIcons) {
        return !destroyed && visible && container.systemBars(status, navigation, darkIcons);
    }

    @Override
    public <T> void request(Callable<T> action, Consumer<T> success,
                            Consumer<Throwable> failure) {
        if (destroyed) return;
        Future<?>[] holder = new Future<?>[1];
        holder[0] = requests.submit(() -> {
            try {
                T value = action.call();
                VpmHost.postMain(() -> {
                    pending.remove(holder[0]);
                    if (!destroyed) success.accept(value);
                });
            } catch (Throwable e) {
                VpmHost.postMain(() -> {
                    pending.remove(holder[0]);
                    if (!destroyed) failure.accept(e);
                });
            }
        });
        pending.add(holder[0]);
        if (destroyed) holder[0].cancel(true);
    }

    /** 最小宿主控件集：颜色取宿主主题属性，不复制影视＋主题色表。 */
    private final class Widgets implements PageWidgets {
        private Context ctx() { return container.activity(); }

        private int themeColor(int attr, int fallback) {
            TypedValue value = new TypedValue();
            return ctx().getTheme().resolveAttribute(attr, value, true) ? value.data : fallback;
        }

        @Override public TextView text(String value, Text style) {
            TextView view = new TextView(ctx());
            view.setText(value);
            float size = switch (style) {
                case TITLE -> 22f;
                case HEADING -> 18f;
                case BODY -> 16f;
                case SECONDARY -> 14f;
                case CAPTION -> 12f;
            };
            view.setTextSize(size);
            view.setTextColor(themeColor(android.R.attr.textColorPrimary, Color.WHITE));
            return view;
        }

        @Override public TextView chip(String value, Runnable click) {
            TextView view = text(value, Text.BODY);
            int pad = dp(12);
            view.setPadding(pad, dp(6), pad, dp(6));
            view.setFocusable(true);
            if (click != null) view.setOnClickListener(v -> click.run());
            return view;
        }

        @Override public ImageView icon(Icon icon, String description, Runnable click) {
            ImageView view = new ImageView(ctx());
            view.setContentDescription(description);
            view.setFocusable(true);
            if (click != null) view.setOnClickListener(v -> click.run());
            return view;
        }

        @Override public EditText search(String hint) {
            EditText view = new EditText(ctx());
            view.setHint(hint);
            view.setSingleLine(true);
            return view;
        }

        @Override public void surface(View view) { }

        @Override public Drawable vector(String pathData, int sizeDp) {
            Path path = PathParser.createPathFromPathData(pathData);
            int size = dp(sizeDp);
            int color = themeColor(android.R.attr.textColorPrimary, Color.WHITE);
            return new Drawable() {
                @Override public void draw(android.graphics.Canvas canvas) {
                    android.graphics.Paint paint = new android.graphics.Paint(
                            android.graphics.Paint.ANTI_ALIAS_FLAG);
                    paint.setColor(color);
                    paint.setStyle(android.graphics.Paint.Style.FILL);
                    canvas.save();
                    canvas.scale(size / 24f, size / 24f);
                    canvas.drawPath(path, paint);
                    canvas.restore();
                }
                @Override public void setAlpha(int alpha) { }
                @Override public void setColorFilter(android.graphics.ColorFilter filter) { }
                @Override public int getOpacity() {
                    return android.graphics.PixelFormat.TRANSLUCENT;
                }
                @Override public int getIntrinsicWidth() { return size; }
                @Override public int getIntrinsicHeight() { return size; }
            };
        }

        @Override public View categories(List<String> labels, int current, IntConsumer selected) {
            LinearLayout row = new LinearLayout(ctx());
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int i = 0; i < labels.size(); i++) {
                int index = i;
                TextView chip = chip(labels.get(i), () -> selected.accept(index));
                if (i == current) chip.setTypeface(chip.getTypeface(), android.graphics.Typeface.BOLD);
                row.addView(chip);
            }
            return row;
        }

        @Override public void mediaSurface(View view) { }

        @Override public void floatingAction(TextView view) {
            view.setFocusable(true);
            view.setGravity(Gravity.CENTER);
        }

        @Override public MediaCard mediaCard(int widthDp, int heightDp) {
            FrameLayout root = new FrameLayout(ctx());
            ImageView poster = new ImageView(ctx());
            poster.setScaleType(ImageView.ScaleType.CENTER_CROP);
            TextView title = text("", Text.CAPTION);
            title.setGravity(Gravity.BOTTOM);
            root.addView(poster, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            root.addView(title, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM));
            root.setLayoutParams(new ViewGroup.LayoutParams(dp(widthDp), dp(heightDp)));
            root.setFocusable(true);
            return new MediaCard() {
                @Override public View view() { return root; }
                @Override public void bind(String name, String imageUrl, String badge,
                                           int progress, Runnable click) {
                    title.setText(badge == null || badge.isEmpty()
                            ? name : name + "\n" + badge);
                    if (imageUrl != null && !imageUrl.isEmpty()) image(imageUrl, poster);
                    root.setOnClickListener(click == null ? null : v -> click.run());
                }
                @Override public void recycle() {
                    title.setText("");
                    poster.setImageDrawable(null);
                }
            };
        }

        private int dp(int value) {
            return Math.round(value * ctx().getResources().getDisplayMetrics().density);
        }
    }
}
