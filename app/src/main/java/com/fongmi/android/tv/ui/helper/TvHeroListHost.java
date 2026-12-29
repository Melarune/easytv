package com.fongmi.android.tv.ui.helper;

import android.graphics.drawable.ColorDrawable;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.leanback.widget.ArrayObjectAdapter;
import androidx.leanback.widget.HorizontalGridView;
import androidx.leanback.widget.ItemBridgeAdapter;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.fongmi.android.tv.App;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.bean.Style;
import com.fongmi.android.tv.bean.TmdbConfig;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.databinding.ActivityTvHeroListBinding;
import com.fongmi.android.tv.service.TmdbHeroArtwork;
import com.fongmi.android.tv.service.TmdbService;
import com.fongmi.android.tv.ui.adapter.BaseDiffCallback;
import com.fongmi.android.tv.ui.base.BaseActivity;
import com.fongmi.android.tv.ui.presenter.VodPresenter;
import com.fongmi.android.tv.utils.HeroPosterBlurTransformation;
import com.fongmi.android.tv.utils.ImgUtil;
import com.fongmi.android.tv.utils.KeyUtil;
import com.fongmi.android.tv.utils.ResUtil;
import com.fongmi.android.tv.utils.Task;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 收藏/历史等 TV 列表页共用的「Hero + 底部单行卡片」宿主，复用首页的视觉与交互：
 *
 * <ul>
 *   <li>背景：有 TMDB 横版剧照时原画铺满；没有时模糊海报做氛围底 + 右上清晰卡片；</li>
 *   <li>文案：剧名（有 TMDB 标题 PNG 时替换文本）+ meta + 两行简介，随聚焦卡片联动；</li>
 *   <li>空闲态：{@code IDLE_DELAY_MS} 无操作后文案沉底、卡片行移出屏幕，左右键只切卡片，
 *       确认键进入当前卡片，其它键/触摸唤醒。</li>
 * </ul>
 */
public final class TvHeroListHost {

    public interface Listener {

        void onCardClick(int position);

        void onCardLongClick(int position);

        void onBackClick();
    }

    private static final long HERO_DELAY_MS = 180L;
    private static final long IDLE_DELAY_MS = 8000L;
    private static final long IDLE_ANIM_MS = 500L;
    private static final int HERO_BLOCK_BASE_TOP_DP = 218;
    private static final int HERO_BLOCK_MIN_TOP_DP = 96;
    private static final int HERO_BLOCK_BOTTOM_GAP_DP = 10;

    private final BaseActivity mActivity;
    private final ActivityTvHeroListBinding mBinding;
    private final Listener mListener;
    private final VodPresenter mPresenter;
    private final ArrayObjectAdapter mAdapter;
    private final List<Vod> mItems = new ArrayList<>();
    private final ConcurrentHashMap<String, TmdbHeroArtwork.Info> mTmdbCache = new ConcurrentHashMap<>();
    private final java.util.Set<String> mTmdbLoading = ConcurrentHashMap.newKeySet();

    private Vod mPendingHero;
    private Vod mHeroItem;
    private String mHeroKey = "";
    private String mHeroItemName = "";
    private String mHeroFallbackPic = "";
    private String mHeroBackdropUrl = "";
    private String mHeroLogoUrl = "";
    private String mHeroOverviewText = "";
    private String mHeroLogoToken = "";
    private String mHeroBackdropToken = "";
    private String mHeroPosterToken = "";
    private boolean mHeroBackdropIsTmdb;
    private boolean mHeroPosterFallback;
    private int mHeroGeneration;
    private boolean mIdleMode;
    private boolean mResumed;
    private boolean mHeroRefitPosted;
    private boolean mWantCardFocus = true;
    private boolean mHintVisible;
    private boolean mEmptyActionFocused;
    private String mHintText = "";

    private final Runnable mIdleRunnable = this::enterIdleMode;
    private final Runnable mHeroUpdate = () -> {
        if (mPendingHero != null) bindHero(mPendingHero);
    };

    public TvHeroListHost(BaseActivity activity, ActivityTvHeroListBinding binding, Listener listener) {
        mActivity = activity;
        mBinding = binding;
        mListener = listener;
        compareHint();
        mAdapter = new ArrayObjectAdapter(mPresenter = new VodPresenter(new VodPresenter.OnClickListener() {
            @Override
            public void onItemClick(Vod item) {
                int position = indexOf(item);
                if (position >= 0) mListener.onCardClick(position);
            }

            @Override
            public boolean onLongClick(Vod item) {
                int position = indexOf(item);
                if (position >= 0) mListener.onCardLongClick(position);
                return true;
            }

            @Override
            public void onItemFocused(Vod item) {
                mWantCardFocus = true;
                requestHero(item);
                // 焦点回到卡片行后重新开始空闲计时（焦点在顶栏按钮期间不计时）
                resetIdleTimer();
            }
        }, new Style("rect", 1.5f), new int[]{ResUtil.dp2px(150), ResUtil.dp2px(100)}, true));
        mBinding.cardRow.setHorizontalSpacing(ResUtil.dp2px(20));
        mBinding.cardRow.setRowHeight(ViewGroup.LayoutParams.WRAP_CONTENT);
        mBinding.cardRow.setFocusScrollStrategy(HorizontalGridView.FOCUS_SCROLL_ITEM);
        mBinding.cardRow.setAdapter(new ItemBridgeAdapter(mAdapter));
        // 回收/复用的卡片重新挂到窗口时同步删除角标（删除模式增删卡片的路径不整表重绑）
        mBinding.cardRow.addOnChildAttachStateChangeListener(new RecyclerView.OnChildAttachStateChangeListener() {
            @Override
            public void onChildViewAttachedToWindow(@NonNull View view) {
                applyDeleteBadgeTo(view);
            }

            @Override
            public void onChildViewDetachedFromWindow(@NonNull View view) {
            }
        });
        mBinding.back.setOnClickListener(view -> mListener.onBackClick());
        View.OnFocusChangeListener toolbarFocus = (view, hasFocus) -> {
            if (!hasFocus) return;
            mWantCardFocus = false;
            // 焦点落在顶栏按钮上时退出并暂停空闲沉底，避免"按确认键"被空闲态当成打开/删除卡片
            if (mIdleMode) wakeFromIdle();
            resetIdleTimer();
        };
        mBinding.back.setOnFocusChangeListener(toolbarFocus);
        mBinding.deleteButton.setOnFocusChangeListener(toolbarFocus);
        mBinding.reportButton.setOnFocusChangeListener(toolbarFocus);
        mBinding.heroBlock.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> scheduleHeroRefit());
        mBinding.nativeContent.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> scheduleHeroRefit());
        resetIdleTimer();
    }

    private void compareHint() {
        mHintText = mActivity.getString(R.string.tv_hero_delete_hint);
    }

    public void setPageTitle(CharSequence title) {
        mBinding.pageTitle.setText(title);
    }

    public void setEmptyContent(int titleRes, int descriptionRes, int actionRes, View.OnClickListener action) {
        mBinding.progressLayout.setEmptyContent(titleRes, descriptionRes, actionRes, action);
    }

    /** 覆盖层（错误/空态）回到内容态：仅在已有条目时生效。 */
    public void showContent() {
        if (mItems.isEmpty()) mBinding.progressLayout.showEmpty();
        else mBinding.progressLayout.showContent();
    }

    public void showError(int titleRes, CharSequence reason, int retryRes, View.OnClickListener retry) {
        mBinding.progressLayout.showError(titleRes, reason, retryRes, retry);
    }

    /** 删除模式提示：显示在 Hero 简介下方（与标题/简介一起随空闲态下沉）；卡片图中央显示删除角标。 */
    public void setDeleteMode(boolean deleteMode) {
        mHintVisible = deleteMode;
        boolean show = deleteMode && !mItems.isEmpty();
        mBinding.heroHint.setText(mHintText);
        mBinding.heroHint.setVisibility(show ? View.VISIBLE : View.GONE);
        applyDeleteBadge(show);
        scheduleHeroRefit();
    }

    /** 切换卡片中央删除角标：更新 presenter 标记（新绑定的卡片读取）并同步当前已挂载的卡片。 */
    private void applyDeleteBadge(boolean show) {
        mPresenter.setDeleteBadge(show);
        for (int i = 0; i < mBinding.cardRow.getChildCount(); i++) {
            applyDeleteBadgeTo(mBinding.cardRow.getChildAt(i));
        }
    }

    private void applyDeleteBadgeTo(View child) {
        if (child == null) return;
        View badge = child.findViewById(R.id.deleteBadge);
        if (badge == null) return;
        badge.setVisibility(mPresenter.isDeleteBadge() ? View.VISIBLE : View.GONE);
    }

    /**
     * 替换卡片列表。{@code focusIndex >= 0} 时强制把焦点落到该卡片（删除后恢复焦点）；
     * 传 {@code -1} 时保持当前聚焦位置，列表为空则由 {@link #isCardFocusWanted()} 决定。
     */
    public void setItems(List<Vod> items, int focusIndex) {
        int previous = selectedPosition();
        mItems.clear();
        if (items != null) mItems.addAll(items);
        boolean empty = mItems.isEmpty();
        mBinding.progressLayout.showContent(true, mItems.size());
        mAdapter.setItems(new ArrayList<>(mItems), new BaseDiffCallback<Vod>());
        mBinding.heroHint.setVisibility(mHintVisible && !empty ? View.VISIBLE : View.GONE);
        if (empty) {
            mPendingHero = null;
            mHeroItem = null;
            mHeroKey = "";
            mHeroItemName = "";
            clearHeroState();
            mWantCardFocus = true;
            resetIdleState();
            syncHeroVisibility();
            focusEmptyAction();
            return;
        }
        syncHeroVisibility();
        mEmptyActionFocused = false;
        int target;
        if (focusIndex >= 0) target = Math.min(focusIndex, mItems.size() - 1);
        else if (previous >= 0) target = Math.min(previous, mItems.size() - 1);
        else target = 0;
        bindHero(mItems.get(target));
        if (focusIndex >= 0 || mWantCardFocus) focusCard(target);
        resetIdleTimer();
    }

    /** 空态出现后把焦点交给主动作按钮（「去点播」），避免焦点滞留在已无意义的顶栏/卡片行上。 */
    private void focusEmptyAction() {
        if (mEmptyActionFocused) return;
        mBinding.progressLayout.post(() -> {
            if (mEmptyActionFocused || !mItems.isEmpty()) return;
            View action = mBinding.progressLayout.findViewById(R.id.action);
            if (action == null || action.getVisibility() != View.VISIBLE || !action.isFocusable()) return;
            mEmptyActionFocused = true;
            action.requestFocus();
        });
    }

    private void clearHeroState() {
        mHeroGeneration++;
        mHeroBackdropToken = "";
        mHeroLogoToken = "";
        mHeroPosterToken = "";
        ImgUtil.cancelLogo(mBinding.heroLogo);
        mBinding.heroLogo.setVisibility(View.GONE);
        mBinding.heroBackdropOriginal.animate().cancel();
        mBinding.heroBackdropOriginal.setAlpha(0f);
    }

    /** 当前选中/聚焦的卡片下标；无有效选中返回 -1。 */
    public int selectedPosition() {
        int position = mBinding.cardRow.getSelectedPosition();
        if (position == RecyclerView.NO_POSITION) {
            View focused = mBinding.cardRow.getFocusedChild();
            if (focused != null) position = mBinding.cardRow.getChildAdapterPosition(focused);
        }
        return position >= 0 && position < mItems.size() ? position : -1;
    }

    /** 列表刷新后是否应把焦点交回卡片行（用户没有把焦点移到顶栏按钮上）。 */
    public boolean isCardFocusWanted() {
        return mWantCardFocus;
    }

    /** 退出删除模式等场景：把焦点从顶栏按钮归还到当前选中的卡片（空列表则落到空态主动作）。 */
    public void restoreCardFocus() {
        if (mItems.isEmpty()) {
            mEmptyActionFocused = false;
            focusEmptyAction();
            return;
        }
        mWantCardFocus = true;
        int position = selectedPosition();
        focusCard(position < 0 ? 0 : position);
    }

    /**
     * 卡片回调传入的 Vod 可能是上一轮列表的实例：Diff 刷新会复用未变化条目的 holder，
     * holder 闭包里的 old Vod 与 mItems 里的新实例不是同一个对象（引用比较会找不到下标，
     * 导致删除模式下只能删掉第一条）。因此按引用找不到时按条目 id / 名称回查。
     */
    private int indexOf(Vod item) {
        if (item == null) return -1;
        for (int i = 0; i < mItems.size(); i++) if (mItems.get(i) == item) return i;
        String id = item.getId();
        if (!TextUtils.isEmpty(id)) {
            for (int i = 0; i < mItems.size(); i++) {
                if (TextUtils.equals(id, mItems.get(i).getId())) return i;
            }
        }
        String name = item.getName();
        if (!TextUtils.isEmpty(name)) {
            for (int i = 0; i < mItems.size(); i++) {
                if (TextUtils.equals(name, mItems.get(i).getName())) return i;
            }
        }
        return -1;
    }

    private void focusCard(int position) {
        if (mItems.isEmpty()) return;
        mBinding.cardRow.post(() -> {
            if (mItems.isEmpty()) return;
            int target = Math.max(0, Math.min(position, mItems.size() - 1));
            RecyclerView.ViewHolder holder = mBinding.cardRow.findViewHolderForAdapterPosition(target);
            if (holder != null) {
                holder.itemView.requestFocus();
                return;
            }
            mBinding.cardRow.setSelectedPosition(target, attached -> {
                if (attached != null) attached.itemView.requestFocus();
            });
            if (!mBinding.cardRow.hasFocus()) mBinding.cardRow.requestFocus();
        });
    }

    private void requestHero(Vod item) {
        mPendingHero = item;
        mBinding.heroBackdrop.removeCallbacks(mHeroUpdate);
        mBinding.heroBackdrop.postDelayed(mHeroUpdate, HERO_DELAY_MS);
    }

    /** Hero 文案/背景随聚焦卡片切换；TMDB 缓存优先，缺失时按标题异步补全，最后用海报兜底。 */
    private void bindHero(Vod item) {
        if (item == null) return;
        mHeroItem = item;
        String name = item.getName() == null ? "" : item.getName();
        TmdbHeroArtwork.Info info = new TmdbHeroArtwork.Info();
        TmdbHeroArtwork.Info cached = mTmdbCache.get(name);
        if (cached != null) mergeHeroInfo(info, cached);
        boolean hasTmdbBackdrop = !TextUtils.isEmpty(info.backdropUrl);
        String backdrop = hasTmdbBackdrop ? info.backdropUrl : (item.getPic() == null ? "" : item.getPic());
        String logoUrl = info.logoUrl == null ? "" : info.logoUrl;
        String overview = !TextUtils.isEmpty(info.overview) ? info.overview : (item.getContent() == null ? "" : item.getContent());
        String key = heroKey(name, hasTmdbBackdrop, backdrop, logoUrl, overview);
        if (key.equals(mHeroKey)) return;
        mHeroKey = key;
        mHeroItemName = name;
        mHeroFallbackPic = item.getPic() == null ? "" : item.getPic();
        mHeroBackdropUrl = backdrop;
        mHeroBackdropIsTmdb = hasTmdbBackdrop;
        mHeroLogoUrl = logoUrl;
        mHeroOverviewText = overview;
        mBinding.heroTitle.setText(name);
        List<String> meta = new ArrayList<>();
        if (!TextUtils.isEmpty(item.getYear())) meta.add(item.getYear());
        if (!TextUtils.isEmpty(item.getRemarks())) meta.add(item.getRemarks().replace("分分", "分"));
        if (!TextUtils.isEmpty(item.getTypeName())) meta.add(item.getTypeName());
        if (info.rating > 0) meta.add(String.format(Locale.US, "TMDB %.1f", info.rating));
        if (!TextUtils.isEmpty(item.getArea())) meta.add(item.getArea());
        mBinding.heroMeta.setText(TextUtils.join(" · ", meta));
        mBinding.heroMeta.setVisibility(meta.isEmpty() ? View.GONE : View.VISIBLE);
        mBinding.heroOverview.setText(overview);
        mBinding.heroOverview.setVisibility(TextUtils.isEmpty(overview) ? View.GONE : View.VISIBLE);
        applyHeroLogo(name, logoUrl);
        applyHeroImage(name, backdrop, hasTmdbBackdrop);
        boolean needEnrich = !mTmdbCache.containsKey(name) && !mTmdbLoading.contains(name)
                && (TextUtils.isEmpty(info.backdropUrl) || TextUtils.isEmpty(info.logoUrl) || TextUtils.isEmpty(info.overview));
        if (needEnrich) resolveTmdbInfo(item);
        if (mIdleMode) mBinding.heroBlock.post(() -> {
            if (mIdleMode) applyIdlePositions(false);
        });
    }

    private static void mergeHeroInfo(TmdbHeroArtwork.Info target, TmdbHeroArtwork.Info source) {
        if (target == null || source == null) return;
        if (TextUtils.isEmpty(target.backdropUrl)) target.backdropUrl = source.backdropUrl;
        if (TextUtils.isEmpty(target.logoUrl)) target.logoUrl = source.logoUrl;
        if (TextUtils.isEmpty(target.overview)) target.overview = source.overview;
        if (target.rating <= 0) target.rating = source.rating;
    }

    private static String heroKey(String name, boolean tmdbBackdrop, String backdrop, String logo, String overview) {
        return name + '|' + (tmdbBackdrop ? "tmdb:" : "poster:") + backdrop + '|' + logo + '|'
                + (overview == null ? 0 : overview.hashCode());
    }

    /** 有 TMDB 横版剧照时原画全屏铺底；否则模糊海报做氛围背景，叠加右侧清晰卡片。 */
    private void applyHeroImage(String name, String url, boolean tmdbBackdrop) {
        if (tmdbBackdrop) {
            mHeroPosterFallback = !TextUtils.isEmpty(mHeroFallbackPic);
            syncHeroVisibility();
            if (!TextUtils.isEmpty(mHeroFallbackPic)) loadHeroPosterFallback(mHeroFallbackPic);
            mBinding.heroBackdropOriginal.animate().cancel();
            mBinding.heroBackdropOriginal.setAlpha(0f);
            if (TextUtils.isEmpty(url)) {
                mHeroBackdropToken = "";
                return;
            }
            final String token = name + "|" + url;
            mHeroBackdropToken = token;
            ImgUtil.loadCrisp(url, mBinding.heroBackdropOriginal, () -> {
                if (!TextUtils.equals(token, mHeroBackdropToken)) return;
                mBinding.heroBackdropOriginal.animate().alpha(1f).setDuration(260).start();
                mHeroPosterFallback = false;
                syncHeroVisibility();
            }, () -> {
                if (!TextUtils.equals(token, mHeroBackdropToken)) return;
                mBinding.heroBackdropOriginal.setAlpha(0f);
                if (!TextUtils.isEmpty(mHeroFallbackPic)) {
                    mHeroPosterFallback = true;
                    syncHeroVisibility();
                    loadHeroPosterFallback(mHeroFallbackPic);
                } else {
                    mHeroPosterFallback = false;
                    syncHeroVisibility();
                }
            });
            return;
        }
        mHeroBackdropToken = "";
        mHeroPosterFallback = true;
        mBinding.heroBackdropOriginal.animate().cancel();
        mBinding.heroBackdropOriginal.setAlpha(0f);
        syncHeroVisibility();
        if (TextUtils.isEmpty(url)) {
            mBinding.heroBackdrop.setImageDrawable(null);
            return;
        }
        loadHeroPosterFallback(url);
    }

    /** 方案1：模糊暗化竖版海报做氛围底，右上显示清晰海报卡片。 */
    private void loadHeroPosterFallback(String url) {
        if (TextUtils.isEmpty(url)) return;
        try {
            Glide.with(mBinding.heroBackdrop).load(ImgUtil.getUrl(url))
                    .transform(new HeroPosterBlurTransformation())
                    .error(new ColorDrawable(0xFF000000))
                    .into(mBinding.heroBackdrop);
        } catch (Throwable e) {
            mBinding.heroBackdrop.setImageDrawable(new ColorDrawable(0xFF000000));
        }
        final String posterToken = mHeroItemName + "|poster|" + url;
        mHeroPosterToken = posterToken;
        ImgUtil.loadCrisp(url, mBinding.heroPoster, null, () -> {
            if (TextUtils.equals(posterToken, mHeroPosterToken) && mHeroPosterFallback) {
                mBinding.heroPosterFrame.setVisibility(View.GONE);
            }
        });
    }

    /** 有 TMDB 标题 PNG 时替换左侧文字剧名；加载失败或取消则保持文本标题。 */
    private void applyHeroLogo(String name, String logoUrl) {
        mHeroLogoUrl = logoUrl == null ? "" : logoUrl;
        if (TextUtils.isEmpty(mHeroLogoUrl)) {
            mHeroLogoToken = "";
            ImgUtil.cancelLogo(mBinding.heroLogo);
            mBinding.heroLogo.setImageDrawable(null);
            mBinding.heroLogo.setVisibility(View.GONE);
            mBinding.heroTitle.setVisibility(View.VISIBLE);
            scheduleHeroRefit();
            return;
        }
        final String token = name + "|" + mHeroLogoUrl;
        mHeroLogoToken = token;
        mBinding.heroLogo.setVisibility(View.GONE);
        mBinding.heroTitle.setVisibility(View.VISIBLE);
        ImgUtil.loadLogo(mHeroLogoUrl, mBinding.heroLogo, () -> {
            if (!TextUtils.equals(token, mHeroLogoToken)) return;
            mBinding.heroLogo.setVisibility(View.VISIBLE);
            mBinding.heroTitle.setVisibility(View.GONE);
            mBinding.heroBlock.post(() -> {
                if (mIdleMode) applyIdlePositions(false);
            });
            scheduleHeroRefit();
        }, () -> {
            if (!TextUtils.equals(token, mHeroLogoToken)) return;
            mBinding.heroLogo.setVisibility(View.GONE);
            mBinding.heroTitle.setVisibility(View.VISIBLE);
            mBinding.heroBlock.post(() -> {
                if (mIdleMode) applyIdlePositions(false);
            });
            scheduleHeroRefit();
        });
    }

    /** 按标题异步匹配 TMDB，补全剧照/中文标题 PNG/简介。 */
    private void resolveTmdbInfo(Vod item) {
        if (item == null || TextUtils.isEmpty(item.getName())) return;
        TmdbConfig config = TmdbConfig.effectiveCurrent();
        if (!config.isReady()) return;
        String name = item.getName();
        if (mTmdbCache.containsKey(name) || !mTmdbLoading.add(name)) return;
        final int generation = mHeroGeneration;
        Task.execute(() -> {
            TmdbHeroArtwork.Info info;
            try {
                info = TmdbHeroArtwork.resolve(new TmdbService(), config, name, item);
            } catch (Throwable ignored) {
                info = null;
            }
            final TmdbHeroArtwork.Info result = info == null ? new TmdbHeroArtwork.Info() : info;
            mTmdbLoading.remove(name);
            mTmdbCache.put(name, result);
            if (mActivity.isFinishing() || mActivity.isDestroyed()) return;
            App.post(() -> {
                if (mActivity.isFinishing() || mActivity.isDestroyed()) return;
                if (generation != mHeroGeneration) return;
                if (!TextUtils.equals(name, mHeroItemName)) return;
                applyTmdbInfo(name, result);
            });
        });
    }

    private void applyTmdbInfo(String name, TmdbHeroArtwork.Info info) {
        if (info == null || !TextUtils.equals(name, mHeroItemName)) return;
        if (!TextUtils.isEmpty(info.backdropUrl)) {
            mHeroBackdropUrl = info.backdropUrl;
            mHeroBackdropIsTmdb = true;
            applyHeroImage(name, info.backdropUrl, true);
        }
        if (!TextUtils.isEmpty(info.logoUrl)) {
            mHeroLogoUrl = info.logoUrl;
            applyHeroLogo(name, info.logoUrl);
        }
        if (!TextUtils.isEmpty(info.overview)) {
            mHeroOverviewText = info.overview;
            mBinding.heroOverview.setText(info.overview);
            mBinding.heroOverview.setVisibility(View.VISIBLE);
        }
        mHeroKey = heroKey(name, mHeroBackdropIsTmdb, mHeroBackdropUrl, mHeroLogoUrl, mHeroOverviewText);
        if (info.rating > 0) {
            List<String> meta = new ArrayList<>();
            if (mHeroItem != null) {
                if (!TextUtils.isEmpty(mHeroItem.getYear())) meta.add(mHeroItem.getYear());
                if (!TextUtils.isEmpty(mHeroItem.getRemarks())) meta.add(mHeroItem.getRemarks().replace("分分", "分"));
                if (!TextUtils.isEmpty(mHeroItem.getTypeName())) meta.add(mHeroItem.getTypeName());
            }
            meta.add(String.format(Locale.US, "TMDB %.1f", info.rating));
            if (mHeroItem != null && !TextUtils.isEmpty(mHeroItem.getArea())) meta.add(mHeroItem.getArea());
            mBinding.heroMeta.setText(TextUtils.join(" · ", meta));
            mBinding.heroMeta.setVisibility(View.VISIBLE);
        }
        if (mIdleMode) mBinding.heroBlock.post(() -> {
            if (mIdleMode) applyIdlePositions(false);
        });
    }

    /** Hero（背景/遮罩/文案/卡片行）只在有内容时显示，空态交给 progressLayout。 */
    private void syncHeroVisibility() {
        boolean show = !mItems.isEmpty();
        int visibility = show ? View.VISIBLE : View.GONE;
        mBinding.heroBackdrop.setVisibility(visibility);
        mBinding.heroBackdropOriginal.setVisibility(visibility);
        mBinding.heroScrim.setVisibility(visibility);
        mBinding.heroScrimIdle.setVisibility(visibility);
        mBinding.heroPosterFrame.setVisibility(show && mHeroPosterFallback ? View.VISIBLE : View.GONE);
        mBinding.heroBlock.setVisibility(visibility);
        mBinding.nativeContent.setVisibility(visibility);
        if (!show) resetIdleState();
    }

    // ------------------------------------------------------------------ 文案块位置约束

    /** 离开当前 layout 周期后再调整 Hero 文案块位置，避免在 layout 回调内 setLayoutParams 被吞掉。 */
    private void scheduleHeroRefit() {
        if (mHeroRefitPosted) return;
        mHeroRefitPosted = true;
        mBinding.heroBlock.post(() -> {
            mHeroRefitPosted = false;
            refitHeroBlock();
        });
    }

    /** 底边始终停在卡片行上方，避免高标题 Logo + 两行简介压到卡片。 */
    private void refitHeroBlock() {
        View hero = mBinding.heroBlock;
        if (hero.getVisibility() != View.VISIBLE) return;
        int height = hero.getHeight();
        if (height <= 0) return;
        int boundary = -1;
        if (mBinding.heroSpacer.getHeight() > 0) boundary = mBinding.heroSpacer.getBottom();
        if (boundary <= 0) return;
        int maxBottom = boundary - ResUtil.dp2px(HERO_BLOCK_BOTTOM_GAP_DP);
        int top = Math.min(ResUtil.dp2px(HERO_BLOCK_BASE_TOP_DP), maxBottom - height);
        top = Math.max(top, ResUtil.dp2px(HERO_BLOCK_MIN_TOP_DP));
        if (!(hero.getLayoutParams() instanceof FrameLayout.LayoutParams)) return;
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) hero.getLayoutParams();
        if (lp.topMargin == top) return;
        lp.topMargin = top;
        hero.setLayoutParams(lp);
        if (mIdleMode) hero.post(() -> {
            if (mIdleMode) applyIdlePositions(false);
        });
    }

    // ------------------------------------------------------------------ 空闲沉底态

    public boolean isIdleMode() {
        return mIdleMode;
    }

    private boolean isIdleAllowed() {
        return mResumed && !mItems.isEmpty() && !mBinding.toolbar.hasFocus()
                && mBinding.heroBlock.getVisibility() == View.VISIBLE
                && mBinding.nativeContent.getVisibility() == View.VISIBLE;
    }

    private void resetIdleTimer() {
        View root = mBinding.getRoot();
        root.removeCallbacks(mIdleRunnable);
        if (!mIdleMode && isIdleAllowed()) root.postDelayed(mIdleRunnable, IDLE_DELAY_MS);
    }

    private void enterIdleMode() {
        if (mIdleMode || !isIdleAllowed()) return;
        if (mBinding.heroBlock.getHeight() <= 0 || mBinding.nativeContent.getHeight() <= 0) {
            resetIdleTimer();
            return;
        }
        mIdleMode = true;
        applyIdlePositions(true);
    }

    private void applyIdlePositions(boolean animate) {
        int rootHeight = mBinding.getRoot().getHeight();
        if (rootHeight <= 0) return;
        float heroTarget = Math.max(0f, rootHeight - mBinding.heroBlock.getBottom() - ResUtil.dp2px(44));
        float contentTarget = mBinding.nativeContent.getHeight() + ResUtil.dp2px(8);
        View hero = mBinding.heroBlock;
        View content = mBinding.nativeContent;
        View scrim = mBinding.heroScrim;
        View idleScrim = mBinding.heroScrimIdle;
        hero.animate().cancel();
        content.animate().cancel();
        scrim.animate().cancel();
        idleScrim.animate().cancel();
        scrim.setTranslationY(0f);
        idleScrim.setTranslationY(0f);
        if (!animate) {
            hero.setTranslationY(heroTarget);
            content.setTranslationY(contentTarget);
            scrim.setAlpha(0f);
            idleScrim.setAlpha(1f);
            return;
        }
        hero.animate().translationY(heroTarget).setDuration(IDLE_ANIM_MS)
                .setInterpolator(new DecelerateInterpolator()).start();
        content.animate().translationY(contentTarget).setDuration(IDLE_ANIM_MS)
                .setInterpolator(new DecelerateInterpolator()).start();
        scrim.animate().alpha(0f).setDuration(IDLE_ANIM_MS).start();
        idleScrim.animate().alpha(1f).setDuration(IDLE_ANIM_MS).start();
    }

    private void openIdleCard() {
        int position = selectedPosition();
        wakeFromIdle();
        if (position >= 0 && position < mItems.size()) mListener.onCardClick(position);
    }

    private void wakeFromIdle() {
        mBinding.getRoot().removeCallbacks(mIdleRunnable);
        if (!mIdleMode) {
            resetIdleTimer();
            return;
        }
        mIdleMode = false;
        View hero = mBinding.heroBlock;
        View content = mBinding.nativeContent;
        View scrim = mBinding.heroScrim;
        View idleScrim = mBinding.heroScrimIdle;
        hero.animate().cancel();
        content.animate().cancel();
        scrim.animate().cancel();
        idleScrim.animate().cancel();
        hero.animate().translationY(0f).setDuration(320)
                .setInterpolator(new DecelerateInterpolator()).start();
        content.animate().translationY(0f).setDuration(320)
                .setInterpolator(new DecelerateInterpolator()).start();
        scrim.animate().alpha(1f).setDuration(320).start();
        idleScrim.animate().alpha(0f).setDuration(320).start();
        resetIdleTimer();
    }

    private void resetIdleState() {
        mBinding.getRoot().removeCallbacks(mIdleRunnable);
        mIdleMode = false;
        mBinding.heroBlock.animate().cancel();
        mBinding.nativeContent.animate().cancel();
        mBinding.heroScrim.animate().cancel();
        mBinding.heroScrimIdle.animate().cancel();
        mBinding.heroBlock.setTranslationY(0f);
        mBinding.nativeContent.setTranslationY(0f);
        mBinding.heroScrim.setTranslationY(0f);
        mBinding.heroScrimIdle.setTranslationY(0f);
        mBinding.heroScrim.setAlpha(1f);
        mBinding.heroScrimIdle.setAlpha(0f);
    }

    // ------------------------------------------------------------------ 输入与生命周期

    /**
     * 宿主在 {@code dispatchKeyEvent} 开头调用：返回 true 表示事件已被空闲态消费；
     * 返回 false 时宿主继续 {@code super.dispatchKeyEvent}。
     */
    public boolean handleKeyEvent(KeyEvent event) {
        if (mIdleMode) {
            // 兜底：若焦点仍在顶栏按钮上，先唤醒并交给按钮自己处理按键
            if (mBinding.toolbar.hasFocus()) {
                wakeFromIdle();
                return false;
            }
            int action = event.getAction();
            if (action == KeyEvent.ACTION_DOWN && KeyUtil.isEnterKey(event)) {
                openIdleCard();
                return true;
            }
            if (action == KeyEvent.ACTION_DOWN && (KeyUtil.isLeftKey(event) || KeyUtil.isRightKey(event))) {
                // 空闲态左右键只切卡片（联动 Hero），不唤起卡片行与顶栏
                if (!mBinding.cardRow.hasFocus()) mBinding.cardRow.requestFocus();
                return false;
            }
            if (action == KeyEvent.ACTION_DOWN) wakeFromIdle();
            return true;
        }
        if (event.getAction() == KeyEvent.ACTION_DOWN || event.getAction() == KeyEvent.ACTION_UP) resetIdleTimer();
        return false;
    }

    /** 宿主在 {@code dispatchTouchEvent} 开头调用：返回 true 表示这次触摸只用于唤醒空闲态。 */
    public boolean handleTouchEvent(MotionEvent event) {
        if (event != null && event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            if (mIdleMode) {
                wakeFromIdle();
                return true;
            }
            resetIdleTimer();
        }
        return false;
    }

    public void onResume() {
        mResumed = true;
        resetIdleTimer();
    }

    public void onPause() {
        mResumed = false;
        resetIdleState();
    }

    public void onDestroy() {
        mHeroGeneration++;
        mBinding.heroBackdrop.removeCallbacks(mHeroUpdate);
        resetIdleState();
        ImgUtil.cancelLogo(mBinding.heroLogo);
    }
}
