/* 详情插槽挂载：绑定影片与播放会话，按过滤规则挂载 detail.content 与内嵌位置；
 * 换片销毁旧会话，空态 GONE 不留高度，comment.actions 生成入口按钮。 */
package com.fongmi.android.tv.vpm;

import android.app.Activity;
import android.content.Intent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import com.fongmi.android.tv.bean.Vod;
import com.fongmi.vodplus.module.ModulePage;
import com.fongmi.vodplus.module.detail.DetailHost;
import com.fongmi.vodplus.module.detail.DetailSlot;
import com.fongmi.vodplus.module.slot.SlotInfo;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

public final class VpmDetail {

    /** 宿主播放会话映射（无会话时 playback 返回空对象，动作不执行）。 */
    public interface Actions {
        JSONObject playback();
        void selectEpisode(int line, int episode);
        void control(String action, long value);
    }

    private VpmDetail() {
    }

    /** 播放会话快照组装（line/episode/position/duration/speed/playing/fullscreen）。 */
    public static JSONObject state(int line, int episode, long position, long duration,
                                   float speed, boolean playing, boolean fullscreen) {
        JSONObject state = new JSONObject();
        try {
            state.put("line", line); state.put("episode", episode);
            state.put("position", position); state.put("duration", duration);
            state.put("speed", speed); state.put("playing", playing);
            state.put("fullscreen", fullscreen);
        } catch (Exception ignored) { }
        return state;
    }

    public static final class Mount implements AutoCloseable {
        private final Activity activity;
        private final LinearLayout root;
        private final List<VpmPageSession> sessions = new ArrayList<>();
        private String boundKey = "";
        private boolean visible = true;
        private boolean closed;

        private Mount(Activity activity, ViewGroup parent) {
            this.activity = activity;
            this.root = new LinearLayout(activity);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setVisibility(View.GONE);
            parent.addView(root, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        /** 绑定新影片：先销毁旧会话再挂载，避免旧请求串片。 */
        public void bind(String siteKey, Vod vod, Actions actions) {
            if (closed || vod == null) return;
            String key = siteKey + "|" + vod.getId();
            if (key.equals(boundKey)) return;
            boundKey = key;
            clearSessions();
            root.removeAllViews();
            root.setVisibility(View.GONE);
            List<VpmSlots.Decl> decls = VpmSlots.find(siteKey, Set.of(), true);
            if (decls.isEmpty()) return;
            JSONObject media;
            try {
                media = VpmServices.detailSnapshot(siteKey, vod);
            } catch (Exception e) {
                return;
            }
            boolean contentUsed = false;
            for (VpmSlots.Decl decl : decls) {
                String position = decl.info().position;
                if (DetailSlot.CONTENT.equals(position)) {
                    if (contentUsed) continue;
                    contentUsed = true;
                    addInline(decl, siteKey, media, actions, true);
                } else if (DetailSlot.COMMENT_ACTIONS.equals(position)
                        && decl.info().supports(SlotInfo.SHEET)) {
                    addButton(decl, siteKey, media);
                } else if (decl.info().supports(SlotInfo.INLINE)) {
                    addInline(decl, siteKey, media, actions, false);
                }
            }
        }

        private void addButton(VpmSlots.Decl decl, String siteKey, JSONObject media) {
            Button button = new Button(activity);
            button.setText(decl.info().title);
            button.setFocusable(true);
            button.setOnClickListener(view -> {
                Intent intent = new Intent();
                intent.setClassName(activity,
                        "com.fongmi.android.tv.ui.activity.VpmPageActivity");
                intent.putExtra("moduleId", decl.info().moduleId);
                intent.putExtra("route", decl.info().route);
                intent.putExtra("instanceId", VpmHost.instanceIdOfSite(siteKey));
                try {
                    intent.putExtra("selection",
                            VpmSlots.displaySnapshot(media, true).toString());
                } catch (Exception ignored) {
                }
                activity.startActivity(intent);
            });
            root.addView(button, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            root.setVisibility(View.VISIBLE);
        }

        private void addInline(VpmSlots.Decl decl, String siteKey, JSONObject media,
                               Actions actions, boolean content) {
            FrameLayout frame = new FrameLayout(activity);
            frame.setVisibility(View.GONE);
            root.addView(frame, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            String bound = boundKey;
            DetailHost detail = new DetailHostImpl(media, actions);
            VpmHost.runOnWorker(() -> {
                VpmLoadedModule loaded;
                try {
                    loaded = VpmHost.loadSync(decl.owner().id());
                } catch (Exception e) {
                    return;
                }
                VpmHost.postMain(() -> {
                    if (closed || !bound.equals(boundKey)) return;
                    try {
                        VpmPageSession session = new VpmPageSession(
                                new VpmSlots.InlineContainer(activity, decl.info().moduleId),
                                loaded, decl.info().route, VpmHost.instanceIdOfSite(siteKey));
                        session.setInlineSlot(true);
                        session.setSelection(VpmSlots.displaySnapshot(media, true));
                        if (content || decl.legacy()) {
                            var provider = loaded.entry.detail();
                            if (provider == null) return;
                            ModulePage page = provider.create(decl.info().route, detail);
                            if (page == null) return;
                            session.setDetailPage(page, detail);
                        }
                        View view = session.createView(null);
                        if (view == null) {
                            session.destroy();
                            return;
                        }
                        sessions.add(session);
                        frame.addView(view, new FrameLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT));
                        frame.setVisibility(View.VISIBLE);
                        root.setVisibility(View.VISIBLE);
                        session.setVisible(visible);
                    } catch (Exception | LinkageError ignored) {
                        frame.setVisibility(View.GONE);
                    }
                });
            }, error -> { });
        }

        public void setVisible(boolean show) {
            visible = show;
            for (VpmPageSession session : sessions) session.setVisible(show);
        }

        private void clearSessions() {
            for (VpmPageSession session : sessions) session.destroy();
            sessions.clear();
        }

        @Override public void close() {
            if (closed) return;
            closed = true;
            clearSessions();
            root.removeAllViews();
            if (root.getParent() instanceof ViewGroup parent) parent.removeView(root);
        }
    }

    public static Mount mount(Activity activity, ViewGroup parent) {
        return new Mount(activity, parent);
    }

    private static final class DetailHostImpl implements DetailHost {
        private final JSONObject media;
        private final Actions actions;
        private VpmPageSession session;

        DetailHostImpl(JSONObject media, Actions actions) {
            this.media = media;
            this.actions = actions;
        }

        void bindSession(VpmPageSession session) {
            this.session = session;
        }

        @Override public JSONObject media() {
            try {
                return VpmSlots.displaySnapshot(media, true);
            } catch (Exception e) {
                return new JSONObject();
            }
        }

        @Override public JSONObject playback() {
            JSONObject state = actions == null ? null : actions.playback();
            return state == null ? new JSONObject() : state;
        }

        @Override public com.fongmi.vodplus.module.slot.SlotHost slots() {
            return session == null ? null : session.slots(media);
        }

        @Override public void selectEpisode(int line, int episode) {
            if (actions != null) actions.selectEpisode(line, episode);
        }

        @Override public void control(String action, long value) {
            if (actions != null) actions.control(action, value);
        }
    }

    static void bindDetailSession(DetailHost detail, VpmPageSession session) {
        if (detail instanceof DetailHostImpl impl) impl.bindSession(session);
    }
}
