package com.fongmi.android.tv.ui.activity;

import android.annotation.SuppressLint;
import android.app.SearchManager;
import android.content.Intent;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewTreeObserver;
import android.webkit.WebView;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentTransaction;
import androidx.leanback.widget.ArrayObjectAdapter;
import androidx.leanback.widget.FocusHighlight;
import androidx.leanback.widget.HorizontalGridView;
import androidx.leanback.widget.ItemBridgeAdapter;
import androidx.leanback.widget.ListRow;
import androidx.leanback.widget.OnChildViewHolderSelectedListener;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewbinding.ViewBinding;

import com.bumptech.glide.Glide;
import com.fongmi.android.tv.App;
import com.fongmi.android.tv.Product;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.config.LiveConfig;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.api.config.WallConfig;
import com.fongmi.android.tv.bean.Cache;
import com.fongmi.android.tv.bean.Class;
import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.bean.Filter;
import com.fongmi.android.tv.bean.Func;
import com.fongmi.android.tv.bean.History;
import com.fongmi.android.tv.bean.Result;
import com.fongmi.android.tv.bean.Site;
import com.fongmi.android.tv.bean.Style;
import com.fongmi.android.tv.bean.TmdbConfig;
import com.fongmi.android.tv.bean.TmdbItem;
import com.fongmi.android.tv.bean.TmdbSourceDetail;
import com.fongmi.android.tv.bean.Value;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.databinding.ActivityHomeTvBinding;
import com.fongmi.android.tv.db.AppDatabase;
import com.fongmi.android.tv.core.setting.SettingSource;
import com.fongmi.android.tv.setting.ConfigSyncPolicy;
import com.fongmi.android.tv.event.CastEvent;
import com.fongmi.android.tv.event.ConfigEvent;
import com.fongmi.android.tv.event.RefreshEvent;
import com.fongmi.android.tv.event.ServerEvent;
import com.fongmi.android.tv.following.FollowingPlaybackBridge;
import com.fongmi.android.tv.following.FollowingScheduler;
import com.fongmi.android.tv.impl.Callback;
import com.fongmi.android.tv.impl.ConfigListener;
import com.fongmi.android.tv.model.SiteViewModel;
import com.fongmi.android.tv.api.source.Source;
import com.fongmi.android.tv.server.Server;
import com.fongmi.android.tv.service.DLNARendererService;
import com.fongmi.android.tv.service.PlaybackService;
import com.fongmi.android.tv.service.TmdbHeroArtwork;
import com.fongmi.android.tv.service.TmdbMatcher;
import com.fongmi.android.tv.service.TmdbService;
import com.fongmi.android.tv.setting.AutoBackupPolicy;
import com.fongmi.android.tv.setting.AppBranding;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.theme.WebHtvAlertDialogBuilder;
import com.fongmi.android.tv.ui.adapter.BaseDiffCallback;
import com.fongmi.android.tv.ui.adapter.tv.TypeAdapterTv;
import com.fongmi.android.tv.ui.base.BaseActivity;
import com.fongmi.android.tv.ui.helper.TouchOptimizationHelper;
import com.fongmi.android.tv.ui.custom.CustomRowPresenter;
import com.fongmi.android.tv.ui.custom.CustomSelector;
import com.fongmi.android.tv.ui.custom.CustomTitleView;
import com.fongmi.android.tv.ui.dialog.CustomCspDialog;
import com.fongmi.android.tv.ui.dialog.tv.HistoryDialog;
import com.fongmi.android.tv.ui.dialog.ExitConfirmDialog;
import com.fongmi.android.tv.ui.dialog.HomeMenuDialog;
import com.fongmi.android.tv.ui.dialog.tv.SiteDialogTv;
import com.fongmi.android.tv.ui.fragment.tv.FolderFragmentTv;
import com.fongmi.android.tv.ui.presenter.FilterPresenter;
import com.fongmi.android.tv.ui.presenter.FuncPresenter;
import com.fongmi.android.tv.ui.presenter.HeaderPresenter;
import com.fongmi.android.tv.ui.presenter.HistoryPresenter;
import com.fongmi.android.tv.ui.presenter.ProgressPresenter;
import com.fongmi.android.tv.ui.presenter.VodPresenter;
import com.fongmi.android.tv.service.Clock;
import com.fongmi.android.tv.utils.CrashRestartMode;
import com.fongmi.android.tv.utils.HeroPosterBlurTransformation;
import com.fongmi.android.tv.utils.ImgUtil;
import com.fongmi.android.tv.utils.TmdbProxy;
import com.fongmi.android.tv.utils.PreviousProcessCrashRecovery;
import com.fongmi.android.tv.utils.Task;
import com.fongmi.android.tv.ui.helper.FileChooser;
import com.fongmi.android.tv.ui.helper.LegacyMigrationGuide;
import com.fongmi.android.tv.utils.KeyUtil;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.PermissionUtil;
import com.fongmi.android.tv.utils.ResUtil;
import com.fongmi.android.tv.utils.UrlUtil;
import com.fongmi.android.tv.web.HomeWebController;
import com.fongmi.android.tv.web.WebHomeTarget;

import com.fongmi.android.tv.web.WebHomeViewport;
import com.github.catvod.crawler.SpiderDebug;
import com.github.catvod.net.OkHttp;
import com.github.catvod.utils.Json;
import com.google.common.collect.Lists;
import com.google.gson.JsonObject;

import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;

public class HomeActivityTv extends BaseActivity implements ExitConfirmDialog.Listener, CustomTitleView.Listener, VodPresenter.OnClickListener, FuncPresenter.OnClickListener, HistoryPresenter.OnClickListener, TypeAdapterTv.OnClickListener, HomeWebController.Listener, ConfigListener<Config>, HomeMenuDialog.Listener, FolderFragmentTv.FilterHost, FolderFragmentTv.ScrollHeaderHost, FolderFragmentTv.CategoryEdgeHost {

    private static final String TV_NORMAL = "tv-normal";
    private static final String TV_TOOLBAR_HIDDEN = "tv-toolbar-hidden";
    private static final String TV_OVERLAY = "tv-overlay";
    private static final String TV_FULL = "tv-full";
    private static final long TYPE_SWITCH_DELAY_MS = 100;
    private static final long CONFIRM_LONG_PRESS_MS = 550;

    private ActivityHomeTvBinding mBinding;
    private ArrayObjectAdapter mRecommendAdapter;
    private ListRow mRecommendRow;
    private ArrayObjectAdapter mHistoryAdapter;
    private ListRow mHistoryRow;
    private ArrayObjectAdapter mAdapter;
    private ArrayObjectAdapter mHomeFilterAdapter;
    private List<Filter> mHomeFilters = Collections.emptyList();
    private final HashMap<String, String> mHomeFilterExtend = new HashMap<>();
    private boolean mHomeFilterVisible;
    private HistoryPresenter mPresenter;
    private SiteViewModel mViewModel;
    private TypeAdapterTv mTypeAdapter;
    private FolderFragmentTv mFolder;
    private HomeWebController mWeb;
    private WebView mHomeWeb;
    private Result mResult;
    private Result mHomeResult;
    private Clock mClock;
    private View mSelectedTypeView;
    private Class mCurrentType;
    private int mPendingTypePosition = -1;
    private String mCategorySiteKey = "";
    private String webChromeMode = TV_NORMAL;
    private String webDefaultChromeMode = TV_FULL;
    private boolean webToolbarVisible = true;
    private boolean toolbarRequestedVisible = true;
    private boolean loadingHomeCategory;
    private boolean skipNextVodConfigRefresh;
    private boolean pendingOpenVod; // 手动点击"点播"后等待数据加载完成再进分类页
    private boolean webConfirmKeyDown;
    private boolean webConfirmLongPress;
    private boolean mTypeSelectionFromTouch;
    private boolean mPendingCategoryCleanup;
    private boolean mPendingContentRefresh;
    private boolean mPendingContentRefreshForceNative;
    private int focusGeneration;
    private Runnable mPendingTypeUpdate;
    private boolean mTypeUpdatePosted;
    private Runnable mPendingCategoryFocus;
    private static final long IDLE_DELAY_MS = 8000L;
    private static final long IDLE_ANIM_MS = 500L;
    private Vod mPendingHero;
    private Vod mHeroItem;
    private String mHeroKey = "";
    private String mHeroItemName = "";
    private String mHeroSiteContent = "";
    private String mHeroFallbackPic = "";
    private String mHeroBackdropUrl = "";
    private String mHeroLogoUrl = "";
    private String mHeroOverviewText = "";
    private String mHeroLogoToken = "";
    private String mHeroBackdropToken = "";
    private String mHeroPosterToken = "";
    private boolean mHeroBackdropIsTmdb;
    private boolean mHeroPosterFallback;
    private final ConcurrentHashMap<String, TmdbHeroArtwork.Info> mHeroTmdbInfoCache = new ConcurrentHashMap<>();
    private final java.util.Set<String> mHeroTmdbLoading = ConcurrentHashMap.newKeySet();
    private int mHeroGeneration;
    private boolean mIdleMode;
    private boolean mResumed;
    private final Runnable mIdleRunnable = this::enterIdleMode;
    private final Runnable mHeroUpdate = () -> {
        if (mPendingHero != null) bindHero(mPendingHero);
    };
    private final Runnable mTypeSwitch = this::switchType;
    private final Runnable mWebConfirmLongPress = this::triggerWebFocusedLongPress;
    private final Runnable mDelayedInitConfig = this::initConfig;
    private final Runnable mDelayedPermissionRequest = () -> {
        if (!isFinishing() && !isDestroyed()) PermissionUtil.requestFile(this, allGranted -> PermissionUtil.requestNotify(this));
    };
    private final Runnable mDelayedDlnaStart = () -> {
        if (!isFinishing() && !isDestroyed()) DLNARendererService.start(this);
    };

    private Site getHome() {
        return VodConfig.get().getHome();
    }

    private Config getConfig() {
        return VodConfig.get().getConfig();
    }

    @Override
    protected ViewBinding getBinding() {
        return mBinding = ActivityHomeTvBinding.inflate(getLayoutInflater());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        checkAction(intent);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        setTheme(R.style.Theme_App);
        App.resumeBackgroundServices();
        super.onCreate(savedInstanceState);
    }

    @Override
    protected void initView(Bundle savedInstanceState) {
        if (savedInstanceState == null
                && !getIntent().getBooleanExtra("vpmRestoreOriginal", false)
                && com.fongmi.android.tv.vpm.VpmHost.defaultHome() != null) {
            var home = com.fongmi.android.tv.vpm.VpmHost.defaultHome();
            VpmPageActivity.start(this, home.id(), home.manifest.homeRoute, "");
            finish();
            return;
        }
        SpiderDebug.log("startup", "home initView start cost=%sms", System.currentTimeMillis() - App.time());
        mResult = Result.empty();
        mHomeResult = Result.empty();
        mClock = Clock.create(mBinding.clock);
        setLogo();
        syncHomeSiteLock();
        mBinding.progressLayout.showProgress();
        setRecyclerView();
        setViewModel();
        setAdapter();
        runAfterFirstFrame(this::initAfterFirstFrame);
        SpiderDebug.log("startup", "home initView end cost=%sms", System.currentTimeMillis() - App.time());
    }

    private void initAfterFirstFrame() {
        SpiderDebug.log("startup", "home first frame cost=%sms", System.currentTimeMillis() - App.time());
        App.post(mDelayedInitConfig, 80);
        App.post(() -> LegacyMigrationGuide.check(this), 600);
        App.post(mDelayedPermissionRequest, 1800);
        App.post(mDelayedDlnaStart, 2500);
    }

    private void runAfterFirstFrame(Runnable runnable) {
        View root = mBinding.getRoot();
        root.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                if (root.getViewTreeObserver().isAlive()) root.getViewTreeObserver().removeOnPreDrawListener(this);
                root.post(runnable);
                return true;
            }
        });
    }

    @Override
    protected void initEvent() {
        mBinding.title.setListener(this);
        // CatTV 顶栏：LIVE 左侧图标按钮切换站源，LIVE 胶囊进入直播；快捷按钮行不再占据首屏。
        mBinding.logo.setOnClickListener(view -> showDialog());
        mBinding.livePill.setOnClickListener(view -> LiveActivityTv.start(this));
        mBinding.homeSearch.setOnClickListener(view -> SearchActivity.start(this));
        mBinding.homeHistory.setOnClickListener(view -> HistoryActivity.start(this));
        mBinding.homeKeep.setOnClickListener(view -> KeepActivity.start(this));
        mBinding.homeSetting.setOnClickListener(view -> com.fongmi.android.tv.ui.helper.ActivityLauncher.startByClass(this, "com.fongmi.android.tv.ui.activity.SettingActivity"));
        mBinding.toolbar.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            syncNativeContentInset();
            syncWebOverlayLayout();
            scheduleHeroRefit();
        });
        // Hero 文案块底边必须停在分类胶囊行之上：标题 Logo / 简介高度变化（不同条目比例差异很大）时重新收拢，
        // 否则高 Logo + 两行简介会压住分类胶囊与卡片行顶部。layout 回调内直接 requestLayout 会被跳过，
        // 所以统一 post 到布局结束后再调整。
        mBinding.heroBlock.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> scheduleHeroRefit());
        mBinding.typeRecycler.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> scheduleHeroRefit());
        mBinding.typeRecycler.setOnFocusChangeListener((view, hasFocus) -> {
            if (!hasFocus) {
                invalidatePendingFocusRequests();
                if (mFolder != null) mFolder.clearContentFocusRequest();
            } else if (isCategoryVisible() && mFolder != null) {
                mFolder.scrollContentToTop();
            }
        });
        mBinding.recycler.addOnChildViewHolderSelectedListener(new OnChildViewHolderSelectedListener() {
            @Override
            public void onChildViewHolderSelected(@NonNull RecyclerView parent, @Nullable RecyclerView.ViewHolder child, int position, int subposition) {
                if (!isCategoryVisible()) {
                    boolean headerVisible = isTopRow(position);
                    updateTypeRecyclerVisibility(headerVisible);
                    updateToolbarVisibility(headerVisible);
                }
                if (mPresenter.isDelete()) setHistoryDelete(false);
            }
        });
        mBinding.typeRecycler.addOnChildViewHolderSelectedListener(new OnChildViewHolderSelectedListener() {
            @Override
            public void onChildViewHolderSelected(@NonNull RecyclerView parent, @Nullable RecyclerView.ViewHolder child, int position, int subposition) {
                if (mSelectedTypeView != null) mSelectedTypeView.setSelected(false);
                if (child == null) return;
                mSelectedTypeView = child.itemView;
                mSelectedTypeView.setSelected(true);
                if (parent.hasFocus()) updateToolbarVisibility(true);
                mTypeSelectionFromTouch = TouchOptimizationHelper.isTouchActive(parent);
                if (SettingSource.current().getBoolean("home_vod_auto_load", true) && !mTypeSelectionFromTouch) scheduleTypeSwitch(position);
            }
        });
    }

    /**
     * 类型栏的结构性修改（换 adapter 数据）在 RecyclerView 正在计算布局时必须让路：布局
     * 过程中增删子 View 会让某个子 View 拿不到 ViewHolder，RecyclerView 随后在
     * dispatchLayoutStep1 里崩溃。
     *
     * <p>这是类型栏结构性写入的唯一入口。本方法自己决定「立即执行」还是「入槽延后」，并且
     * 两个分支都由本方法负责真正调用 {@code update}：调用方只允许写一句裸语句
     * {@code runTypeMutation(...)}，不得再自己执行目标，也不得把本方法当成判定条件去决定
     * 是否重复执行。（历史上它返回 boolean，于是非延后路径「方法内 run 一次 + 调用方再 run
     * 一次」造成双执行，属于真缺陷，不是风格问题。）
     *
     * <p>单槽合并成立的前提是「写入均为整表替换」：槽位里只允许放整体覆盖 adapter 数据的
     * 写入，后来的写入直接顶掉先前的，所以被顶掉的旧写入不需要单独执行，也不需要任何代际号。
     *
     * <p>延后不是一次性的：投递到下一帧动画时布局仍可能没结束，所以闭包必须像
     * {@code BaseActivity#postRecyclerUpdate} 那样重新复查 {@link #isTypeLayoutBusy()}，
     * 未就绪就把同一个 Runnable 再挂一帧。
     *
     * <p>排队语义是「单槽合并 + 必执行」，不是「代际号丢弃」：丢弃式代际号会让一次布局中的
     * 写入被随后的焦点失效静默作废，类型栏就永久空白。这里的待写入只有一个槽位
     * （{@link #mPendingTypeUpdate}），后来的写入直接覆盖先前的，因此旧写入不会盖掉新写入；
     * 排队只允许存在一个 runner（{@link #mTypeUpdatePosted}），它执行时取出并执行槽位里的
     * 最新写入，所以最新写入必然落地，不会变成无人执行的孤儿。丢弃只发生在一种情况下：
     * 宿主正在结束或已销毁（{@code isFinishing() || isDestroyed()}）时，那时的 adapter
     * 写入没有任何意义。
     */
    private void runTypeMutation(Runnable update) {
        final RecyclerView view = mBinding.typeRecycler;
        if (!isTypeLayoutBusy()) {
            // 这次写入立刻落地，此前排队的那次已被它取代，必须清掉，否则旧数据会在下一帧
            // 覆盖刚刚同步写入的新数据。
            mPendingTypeUpdate = null;
            update.run();
            return;
        }
        // 单槽合并：后写者覆盖前者，这就是「旧不盖新」的全部实现，不需要任何代际号。
        mPendingTypeUpdate = update;
        // 同一时刻只允许一个 runner 在排队；已在排队时它执行时自然读到刚放进去的最新写入。
        if (mTypeUpdatePosted) return;
        mTypeUpdatePosted = true;
        view.postOnAnimation(new Runnable() {
            @Override
            public void run() {
                mTypeUpdatePosted = false;
                // 宿主正在结束或已销毁：此时的 adapter 写入没有任何意义，丢弃是安全的。
                if (!canDeferFragmentWork()) {
                    mPendingTypeUpdate = null;
                    return;
                }
                if (isTypeLayoutBusy()) {
                    mTypeUpdatePosted = true;
                    view.postOnAnimation(this);
                    return;
                }
                // 取出并执行槽位里的最新写入：它必然被执行，不会被静默丢弃。
                Runnable pending = mPendingTypeUpdate;
                mPendingTypeUpdate = null;
                if (pending != null) pending.run();
            }
        });
    }

    /**
     * 布局忙碌判定：类型栏自己或内容行 recycler 正在算布局时，结构性写入都必须让路。
     * 单点定义，避免同一个条件在守卫里出现两遍、改一处漏一处。
     */
    private boolean isTypeLayoutBusy() {
        return mBinding.typeRecycler.isComputingLayout() || mBinding.recycler.isComputingLayout();
    }

    private void scheduleTypeSwitch(int position) {
        mPendingTypePosition = position;
        mBinding.typeRecycler.removeCallbacks(mTypeSwitch);
        mBinding.typeRecycler.postDelayed(mTypeSwitch, TYPE_SWITCH_DELAY_MS);
    }

    private void resumeTypeSwitch() {
        if (!SettingSource.current().getBoolean("home_vod_auto_load", true) || mTypeSelectionFromTouch || mBinding.typeRecycler.getVisibility() != View.VISIBLE) return;
        int position = mBinding.typeRecycler.getSelectedPosition();
        if (position >= 0) scheduleTypeSwitch(position);
    }

    /** 切换分类胶囊时复用首页横滑 3:2 卡片行，布局保持不变（对齐 CatTV 交互）。 */
    private void loadCategoryIntoHome(Class item) {
        loadCategoryIntoHome(item, null);
    }

    private void loadCategoryIntoHome(Class item, HashMap<String, String> extend) {
        if (item == null || isFinishing() || isDestroyed()) return;
        if (!isCurrentCategory(item)) {
            hideHomeFilter(false);
            mHomeFilterExtend.clear();
        }
        mCurrentType = item;
        loadingHomeCategory = true;
        mAdapter.clear();
        mAdapter.add("progress");
        mViewModel.categoryContent(getHome().getKey(), item.getTypeId(), "1", true,
                extend != null ? extend : new HashMap<>(mHomeFilterExtend));
    }

    private void switchType() {
        int position = mPendingTypePosition;
        if (isFinishing() || isDestroyed() || getSupportFragmentManager().isStateSaved()) return;
        if (!SettingSource.current().getBoolean("home_vod_auto_load", true) || position < 0 || position >= mTypeAdapter.getItemCount()) return;
        loadCategoryIntoHome(mTypeAdapter.get(position));
    }

    @Override
    public void onCategoryContentHorizontalEdge(Class item, int contentRow, boolean towardEnd) {
        if (!isCurrentCategory(item) || contentRow < 0) return;
        mTypeSelectionFromTouch = false;
        item = getAdjacentCategory(item, towardEnd);
        if (item == null) return;
        mBinding.typeRecycler.removeCallbacks(mTypeSwitch);
        int position = mTypeAdapter.indexOf(item);
        mBinding.typeRecycler.setSelectedPosition(position);
        focusCategoryButton(item);
    }

    private Class getAdjacentCategory(Class item, boolean towardEnd) {
        int position = mTypeAdapter.indexOf(item);
        int target = position + (towardEnd ? 1 : -1);
        if (position < 0 || target < 0 || target >= mTypeAdapter.getItemCount()) return null;
        return mTypeAdapter.get(target);
    }

    private void focusCategoryButton(Class item) {
        if (item == null || getSupportFragmentManager().isStateSaved()) return;
        loadCategoryIntoHome(item);
        int position = mTypeAdapter.indexOf(item);
        if (position >= 0) mBinding.typeRecycler.setSelectedPosition(position);
    }

    private void invalidatePendingFocusRequests() {
        focusGeneration++;
        if (mBinding != null && mPendingCategoryFocus != null) {
            mBinding.typeRecycler.removeCallbacks(mPendingCategoryFocus);
        }
        if (mBinding != null) mBinding.typeRecycler.removeCallbacks(mTypeSwitch);
        mPendingCategoryFocus = null;
    }

    private void showHomeContent() {
        invalidatePendingFocusRequests();
        hideHomeFilter(false);
        mHomeFilterExtend.clear();
        mCurrentType = null;
        // 分类页里的滚动隐藏是分类页的临时状态，不该跨内容模式留下来：否则在分类页往下滚过
        // 再返回首页，记录下来的“不想显示”会让首页工具条一直藏着（CustomVerticalGridView
        // 会把 typeRecycler 和 toolbar 一起藏掉并回调到这里）。
        toolbarRequestedVisible = true;
        mBinding.progressLayout.setVisibility(View.VISIBLE);
        mBinding.categoryContainer.setVisibility(View.GONE);
        applyToolbarVisibility();
        if (mFolder != null && mFolder.isAdded() && !mFolder.isHidden()) {
            mFolder.clearContentFocusRequest();
            mFolder.setUserVisibleHint(false);
            // 这条路径也会从选中监听（updateTypeRecyclerVisibility）进来，同样可能
            // 落在已保存状态窗口里；本地可见性状态照旧清，事务则只在能提交时才提交。
            if (canCommitFragmentTransaction()) getSupportFragmentManager().beginTransaction().hide(mFolder).commit();
        }
    }

    private void showCategoryContent(Class item) {
        showCategoryContent(item, false);
    }

    private void showCategoryContent(Class item, boolean toggleFilter) {
        if (getSupportFragmentManager().isStateSaved()) {
            invalidatePendingFocusRequests();
            return;
        }
        final int generation = ++focusGeneration;
        if (mBinding != null && mPendingCategoryFocus != null) mBinding.typeRecycler.removeCallbacks(mPendingCategoryFocus);
        mPendingCategoryFocus = null;
        if (mFolder != null) mFolder.clearContentFocusRequest();
        getSupportFragmentManager().executePendingTransactions();
        if (item == null || item.isHome()) {
            showHomeContent();
            return;
        }
        if (isCurrentCategory(item)) {
            if (toggleFilter) updateFilter(item);
            return;
        }
        boolean keepTypeFocus = mBinding.typeRecycler.hasFocus();
        applyTvChrome(TV_NORMAL);
        if (mWeb != null) mWeb.hide();
        hideWebOverlay();
        mBinding.progressLayout.setVisibility(View.GONE);
        mBinding.categoryContainer.setVisibility(View.VISIBLE);

        String tag = "home-category:" + mCategorySiteKey + ":" + item.getTypeId();
        Fragment existing = getSupportFragmentManager().findFragmentByTag(tag);
        FolderFragmentTv target = existing instanceof FolderFragmentTv ? (FolderFragmentTv) existing : FolderFragmentTv.newInstance(getHome().getKey(), item);
        if (target == mFolder && target.isAdded() && !target.isHidden()) {
            mCurrentType = item;
            applyToolbarVisibility();
            if (toggleFilter) updateFilter(item);
            return;
        }

        FragmentTransaction transaction = getSupportFragmentManager().beginTransaction();
        if (mFolder != null && mFolder.isAdded()) {
            mFolder.clearContentFocusRequest();
            mFolder.setUserVisibleHint(false);
            transaction.hide(mFolder);
        }
        if (target.isAdded()) transaction.show(target);
        else transaction.add(R.id.categoryContainer, target, tag);
        target.setUserVisibleHint(true);
        transaction.runOnCommit(() -> {
            if (generation != focusGeneration || target != mFolder || !isCurrentCategory(item)) return;
            target.scrollContentToTop(generation);
            restoreTypeFocus(keepTypeFocus, item);
            if (toggleFilter && target == mFolder && isCurrentCategory(item)) updateFilter(item);
        });
        transaction.commit();
        mFolder = target;
        mCurrentType = item;
        applyToolbarVisibility();
    }

    private void restoreTypeFocus(boolean keepTypeFocus, Class item) {
        if (!keepTypeFocus) return;
        int position = mTypeAdapter.indexOf(item);
        if (!isCategoryVisible() || position < 0 || mBinding.typeRecycler.getSelectedPosition() != position) return;
        mBinding.typeRecycler.setVisibility(View.VISIBLE);
        updateToolbarVisibility(true);
        mBinding.typeRecycler.requestFocus();
    }

    private void syncCategorySite() {
        String key = getHome().getKey();
        if (TextUtils.equals(mCategorySiteKey, key)) return;
        mCategorySiteKey = key;
        clearCategoryContent();
    }

    /**
     * 宿主已保存状态、正在结束或已销毁时不能再提交 Fragment 事务。
     *
     * <p>首页的分类页重建由**进程级**单例 {@code VodConfig} 的加载回调驱动
     * （{@code BaseConfig.loadConfig()} 用 {@code App.post(callback::success)} 投递），
     * 回调与 Activity 生命周期无关：外观页改主题色/主题模式/UI 缩放都会
     * {@code recreate()}，而配置加载可能在这个重建窗口里才返回。此前
     * {@link #clearCategoryContent()} 无条件 {@code commit()}，于是这条延迟回调在
     * 已保存状态上抛 {@code IllegalStateException: Can not perform this action after
     * onSaveInstanceState} 并崩溃（见 docs/archive/2026/CRASH-FRAGMENT-STATE-20261022.md）。
     *
     * <p>判定条件与文件内既有的 4 处守卫（{@code switchType}、
     * {@code focusCategoryButton}、{@code showCategoryContent}、
     * {@code openCustomCsp}）保持一致。
     */
    private boolean canCommitFragmentTransaction() {
        return !isFinishing() && !isDestroyed() && !getSupportFragmentManager().isStateSaved();
    }

    /**
     * 宿主仍然存活、只是被保存了状态（例如配置回调在用户切走之后才返回）时，
     * 被 {@link #canCommitFragmentTransaction()} 拒绝的工作要推迟到回到前台补做；
     * 正在结束或已销毁的实例没有可恢复的宿主，直接丢弃。
     */
    private boolean canDeferFragmentWork() {
        return !isFinishing() && !isDestroyed();
    }

    private void clearCategoryContent() {
        invalidatePendingFocusRequests();
        mBinding.typeRecycler.removeCallbacks(mTypeSwitch);
        // 换源时不需要额外作废上一站点在途的写入：清理本身是最后一次写入，单槽合并让
        // 它直接覆盖先前排队的那次（后写者胜）。
        clearStaleSiteTypes();
        mCurrentType = null;
        mFolder = null;
        toolbarRequestedVisible = true;
        mBinding.progressLayout.setVisibility(View.VISIBLE);
        mBinding.categoryContainer.setVisibility(View.GONE);
        applyToolbarVisibility();
        // 状态清理是纯内存赋值，与能否提交事务无关；这里必须已经丢弃 mFolder，
        // 否则 isCurrentCategory() 会把一个即将消失的 Fragment 当成当前分类。
        if (!canCommitFragmentTransaction()) {
            // 这次移除不能丢：旧站点的分类页（含子 Fragment）会一直留在容器里，
            // 等容器再次可见就会和新站点的页面叠加。
            if (canDeferFragmentWork()) mPendingCategoryCleanup = true;
            return;
        }
        removeCategoryFragments();
    }

    /** 移除所有已加入的分类页；调用方必须先通过 {@link #canCommitFragmentTransaction()}。 */
    private void removeCategoryFragments() {
        FragmentTransaction transaction = null;
        for (Fragment fragment : getSupportFragmentManager().getFragments()) {
            if (!(fragment instanceof FolderFragmentTv folder)) continue;
            folder.clearContentFocusRequest();
            if (transaction == null) transaction = getSupportFragmentManager().beginTransaction();
            transaction.remove(fragment);
        }
        if (transaction != null) transaction.commit();
    }

    private void clearStaleSiteTypes() {
        // Site switching starts asynchronously. Remove the old type row immediately so stale
        // category buttons cannot be mistaken for the newly selected site during loading.
        // 隐藏与选中的撤销是纯状态量，必须同步做完：延后它们会让旧分类按钮至少多活一帧，
        // 期间它仍然可见、可聚焦，switchType() 还会按旧 adapter 判定并打开旧 Class。
        mPendingTypePosition = -1;
        mBinding.typeRecycler.setVisibility(View.GONE);
        // 只有真正的结构性写入（adapter 换数据）需要让路：这条链路
        // （clearCategoryContent ← syncCategorySite ← 站点切换）就是目标崩溃场景。
        runTypeMutation(this::clearStaleTypeItems);
    }

    /** 清空旧站点的分类按钮；结构性修改只允许经 {@link #runTypeMutation(Runnable)} 这条守卫进入。 */
    private void clearStaleTypeItems() {
        mTypeAdapter.addAll(Collections.emptyList());
    }

    private void updateToolbarVisibility(boolean visible) {
        toolbarRequestedVisible = visible;
        applyToolbarVisibility();
    }

    /**
     * 首页顶部工具条（logo + 站点名 + 时钟）只属于首页内容。
     *
     * <p>点播内联分类页要和关闭「默认加载点播」后 VodActivity 分类页保持一致：那边只有分类按钮行 +
     * 内容容器，没有这条工具条（见 {@code app/src/leanback/res/layout/activity_vod.xml}），所以分类页
     * 把工具条藏起来；分类按钮行照旧留在顶部，方向键还能继续切分类。首页里按最近一次滚动请求
     * 恢复，切换内容模式时（离开或回到首页）这个请求会复位成显示。
     */
    private void applyToolbarVisibility() {
        boolean show = toolbarRequestedVisible && webToolbarVisible && !isCategoryVisible();
        mBinding.toolbar.setVisibility(show ? View.VISIBLE : View.GONE);
        syncHeroVisibility();
        syncNativeContentInset();
        syncWebOverlayLayout();
    }

    /** Hero（背景/文案/占位）只属于首页推荐态；分类页恢复全高网格，WebHome 由 webOverlay 覆盖。 */
    private void syncHeroVisibility() {
        int visibility = isCategoryVisible() ? View.GONE : View.VISIBLE;
        mBinding.heroBackdrop.setVisibility(visibility);
        mBinding.heroBackdropOriginal.setVisibility(visibility);
        mBinding.heroScrim.setVisibility(visibility);
        mBinding.heroScrimIdle.setVisibility(visibility);
        mBinding.heroPosterFrame.setVisibility(mHeroPosterFallback && !isCategoryVisible() && !mHomeFilterVisible ? View.VISIBLE : View.GONE);
        // 筛选面板展开时只隐藏 Hero 文案，背景剧照和分类/卡片位置保持不变
        mBinding.heroBlock.setVisibility(isCategoryVisible() || mHomeFilterVisible ? View.GONE : View.VISIBLE);
        mBinding.heroSpacer.setVisibility(visibility);
        if (isCategoryVisible() || mHomeFilterVisible || mBinding.webOverlay.getVisibility() == View.VISIBLE) resetIdleState();
        else resetIdleTimer();
    }

    /** CatTV 风格空闲态：剧名/简介沉到底部，分类与卡片行整体滑出屏幕，任意按键恢复。 */
    private boolean isIdleAllowed() {
        return mBinding != null && mResumed && !isCategoryVisible() && !mHomeFilterVisible
                && mBinding.webOverlay.getVisibility() != View.VISIBLE
                && mBinding.heroBlock.getVisibility() == View.VISIBLE
                && mBinding.nativeContent.getVisibility() == View.VISIBLE;
    }

    private void resetIdleTimer() {
        if (mBinding == null) return;
        View root = mBinding.getRoot();
        root.removeCallbacks(mIdleRunnable);
        if (!mIdleMode && isIdleAllowed()) root.postDelayed(mIdleRunnable, IDLE_DELAY_MS);
    }

    /** Hero 文案块的默认顶边（layout 里的 218dp）；仅在内容过高会压到分类行时才向上收拢。 */
    private static final int HERO_BLOCK_BASE_TOP_DP = 218;
    private static final int HERO_BLOCK_MIN_TOP_DP = 96;
    private static final int HERO_BLOCK_BOTTOM_GAP_DP = 10;
    private boolean mHeroRefitPosted;

    /** 离开当前 layout 周期后再调整 Hero 文案块位置，避免在 layout 回调内 setLayoutParams 被吞掉。 */
    private void scheduleHeroRefit() {
        if (mHeroRefitPosted || mBinding == null) return;
        mHeroRefitPosted = true;
        mBinding.heroBlock.post(() -> {
            mHeroRefitPosted = false;
            if (mBinding == null) return;
            refitHeroBlock();
        });
    }

    /**
     * 动态约束 Hero 文案块（标题/评分/简介）的垂直范围：底边始终停在分类胶囊行上方
     * {@link #HERO_BLOCK_BOTTOM_GAP_DP} dp 处。标题 Logo 高度随 TMDB 比例变化（40~84dp）、
     * 简介有一到两行，固定 topMargin 会导致内容溢出并压住分类胶囊与卡片行，这里按实际高度回退顶边。
     */
    private void refitHeroBlock() {
        if (mBinding == null) return;
        View hero = mBinding.heroBlock;
        if (hero == null || hero.getVisibility() != View.VISIBLE) return;
        if (isCategoryVisible() || mHomeFilterVisible) return;
        int height = hero.getHeight();
        if (height <= 0) return;
        int boundary = -1;
        if (mBinding.typeRecycler.getVisibility() == View.VISIBLE && mBinding.typeRecycler.getHeight() > 0) {
            boundary = mBinding.typeRecycler.getTop();
        } else if (mBinding.heroSpacer.getVisibility() == View.VISIBLE && mBinding.heroSpacer.getHeight() > 0) {
            boundary = mBinding.heroSpacer.getBottom();
        }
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
            if (mBinding != null && mIdleMode) applyIdlePositions(false);
        });
    }

    private void enterIdleMode() {
        if (mBinding == null || mIdleMode || !isIdleAllowed()) return;
        if (mBinding.heroBlock.getHeight() <= 0 || mBinding.nativeContent.getHeight() <= 0) {
            resetIdleTimer();
            return;
        }
        mIdleMode = true;
        applyIdlePositions(true);
    }

    private void applyIdlePositions(boolean animate) {
        if (mBinding == null) return;
        int rootHeight = mBinding.getRoot().getHeight();
        if (rootHeight <= 0) return;
        float heroTarget = Math.max(0f, rootHeight - mBinding.heroBlock.getBottom() - ResUtil.dp2px(44));
        float contentTarget = mBinding.nativeContent.getHeight() + ResUtil.dp2px(8);
        View hero = mBinding.heroBlock;
        View content = mBinding.nativeContent;
        // 暗角遮罩跟着标题/简介一起下沉：顶部遮罩淡出，底部遮罩淡入接管（上方画面保持通透，文字落在底部暗角里）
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
                .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
        content.animate().translationY(contentTarget).setDuration(IDLE_ANIM_MS)
                .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
        scrim.animate().alpha(0f).setDuration(IDLE_ANIM_MS).start();
        idleScrim.animate().alpha(1f).setDuration(IDLE_ANIM_MS).start();
    }

    /** 空闲沉底态按确认键：进入当前卡片（焦点所在卡片，缺省为 Hero 当前条目）的详情页。 */
    private void openIdleHeroCard() {
        if (mBinding == null) return;
        View card = mBinding.recycler.hasFocus() ? mBinding.recycler.getFocusedChild() : null;
        wakeFromIdle();
        if (card != null && card.performClick()) return;
        if (mHeroItem != null) onItemClick(mHeroItem);
    }

    private void wakeFromIdle() {
        if (mBinding == null) return;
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
                .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
        content.animate().translationY(0f).setDuration(320)
                .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
        scrim.animate().alpha(1f).setDuration(320).start();
        idleScrim.animate().alpha(0f).setDuration(320).start();
        resetIdleTimer();
    }

    private void resetIdleState() {
        if (mBinding == null) return;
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

    private void syncNativeContentInset() {
        // 工具条藏掉后首页内容贴到顶部；分类页的分类按钮行需要自己的留白，与 VodActivity 分类页一致。
        // 三臂的单位都是 px（getPaddingTop/setPadding 和 toolbarHeight 都是 px），别在这里改成 dp。
        int top = isToolbarVisible() ? toolbarHeight() : (isCategoryVisible() ? getResources().getDimensionPixelSize(R.dimen.webhtv_space_6) : 0);
        if (mBinding.nativeContent.getPaddingTop() == top) return;
        mBinding.nativeContent.setPadding(mBinding.nativeContent.getPaddingLeft(), top, mBinding.nativeContent.getPaddingRight(), mBinding.nativeContent.getPaddingBottom());
    }

    private void syncWebOverlayLayout() {
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) mBinding.webOverlay.getLayoutParams();
        int top = constrainWebBelowToolbar() ? toolbarHeight() : 0;
        if (params.topMargin == top) return;
        params.topMargin = top;
        mBinding.webOverlay.setLayoutParams(params);
    }

    private boolean constrainWebBelowToolbar() {
        return (TV_NORMAL.equals(webChromeMode) || TV_OVERLAY.equals(webChromeMode)) && isToolbarVisible();
    }

    private boolean isToolbarVisible() {
        return mBinding.toolbar.getVisibility() == View.VISIBLE;
    }

    private int toolbarHeight() {
        int height = mBinding.toolbar.getHeight();
        if (height <= 0) height = mBinding.toolbar.getMeasuredHeight();
        return height > 0 ? height : ResUtil.dp2px(80);
    }

    private boolean isTopRow(int position) {
        // 对齐 CatTV TV 首页：顶栏与分类胶囊常驻，不随内容行焦点隐藏。
        return true;
    }

    private void checkAction(Intent intent) {
        PreviousProcessCrashRecovery.checkBeforeConfig(this, () -> handleAction(intent));
    }

    private void handleAction(Intent intent) {
        if (Intent.ACTION_SEND.equals(intent.getAction())) {
            VideoActivity.push(this, intent.getStringExtra(Intent.EXTRA_TEXT));
        } else if (Intent.ACTION_VIEW.equals(intent.getAction()) && intent.getData() != null) {
            PermissionUtil.requestFile(this, allGranted -> checkType(intent));
        } else if (Intent.ACTION_SEARCH.equals(intent.getAction())) {
            String keyword = intent.getStringExtra(SearchManager.QUERY);
            if (!TextUtils.isEmpty(keyword)) SearchActivity.start(this, keyword);
        }
    }

    private void checkType(Intent intent) {
        if ("text/plain".equals(intent.getType()) || UrlUtil.path(intent.getData()).endsWith(".m3u")) {
            loadLive("file:/" + FileChooser.getPathFromUri(intent.getData()));
        } else {
            VideoActivity.push(this, intent.getData().toString());
        }
    }

    @SuppressLint("RestrictedApi")
    private void setRecyclerView() {
        CustomSelector selector = new CustomSelector();
        selector.addPresenter(Integer.class, new HeaderPresenter());
        selector.addPresenter(String.class, new ProgressPresenter());
        selector.addPresenter(Vod.class, new VodPresenter(this, Style.list()));
        // 首页卡片行统一读设计系统的 TV 卡片间距 token（§6「TV 横向间距 20dp」）。
        int tvCardGap = ResUtil.dpOf(R.dimen.webhtv_size_tv_card_gap);
        selector.addPresenter(ListRow.class, new CustomRowPresenter(tvCardGap), VodPresenter.class);
        selector.addPresenter(ListRow.class, new CustomRowPresenter(tvCardGap), FuncPresenter.class);
        selector.addPresenter(ListRow.class, new CustomRowPresenter(tvCardGap), HistoryPresenter.class);
        mBinding.recycler.setAdapter(new ItemBridgeAdapter(mAdapter = new ArrayObjectAdapter(selector)));
        mBinding.recycler.setVerticalSpacing(ResUtil.dp2px(16));
        CustomSelector filterSelector = new CustomSelector();
        filterSelector.addPresenter(ListRow.class, new CustomRowPresenter(8, FocusHighlight.ZOOM_FACTOR_NONE, HorizontalGridView.FOCUS_SCROLL_ALIGNED, true), FilterPresenter.class);
        mBinding.filterPanel.setAdapter(new ItemBridgeAdapter(mHomeFilterAdapter = new ArrayObjectAdapter(filterSelector)));
        mBinding.filterPanel.setVerticalSpacing(ResUtil.dp2px(4));
        mBinding.typeRecycler.setHorizontalSpacing(ResUtil.dp2px(16));
        mBinding.typeRecycler.setRowHeight(android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        mBinding.typeRecycler.setAdapter(mTypeAdapter = new TypeAdapterTv(this));
    }

    private void setWebView() {
        try {
            SpiderDebug.log("startup", "webview create start cost=%sms", System.currentTimeMillis() - App.time());
            WebView webView = getHomeWeb();
            if (webView == null) {
                SpiderDebug.log("startup", "webview unavailable, web home disabled");
                return;
            }
            mWeb = new HomeWebController(this, webView, this);
            mWeb.setViewport(tvViewport(webChromeMode));
            SpiderDebug.log("startup", "webview create end cost=%sms", System.currentTimeMillis() - App.time());
        } catch (Throwable e) {
            SpiderDebug.log("startup", "webview init failed: %s", e.toString());
            mHomeWeb = null;
            mWeb = null;
        }
    }

    private void ensureWebView() {
        if (mWeb == null) setWebView();
    }

    private WebView getHomeWeb() {
        if (mHomeWeb != null) return mHomeWeb;
        try {
            mHomeWeb = new WebView(this);
            mHomeWeb.setFocusable(true);
            mHomeWeb.setFocusableInTouchMode(true);
            mHomeWeb.setVisibility(View.GONE);
            mBinding.webOverlay.addView(mHomeWeb, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            return mHomeWeb;
        } catch (Throwable e) {
            SpiderDebug.log("startup", "webview construction failed: %s", e.toString());
            mHomeWeb = null;
            return null;
        }
    }

    private void setViewModel() {
        mViewModel = new ViewModelProvider(this).get(SiteViewModel.class);
        mViewModel.getResult().observe(this, result -> {
            boolean categoryResult = isHomeCategoryResult(result);
            mAdapter.remove("progress");
            if (!categoryResult) {
                Cache.clear().put(result);
                setTypes(mHomeResult = result);
            }
            mResult = result;
            addVideo(result);
            // 如果用户手动点击了"点播"按钮，数据加载完成后自动进入分类页
            if (pendingOpenVod && !result.getTypes().isEmpty()) {
                pendingOpenVod = false;
                openCategory(result.getTypes().get(0));
            }
        });
    }

    private boolean isHomeCategoryResult(Result result) {
        // 分类胶囊切换走首页横滑卡片行，分类请求结果一律不得覆盖胶囊列表。
        return loadingHomeCategory;
    }

    private void setAdapter() {
        // 对齐 CatTV TV 首页：单行横向滑动的 3:2 横卡，无快捷按钮行、无行标题。
        // 首页有推荐时显示推荐行，无推荐时显示历史行，始终只占一条卡片行。
        mHistoryAdapter = new ArrayObjectAdapter(mPresenter = new HistoryPresenter(this));
        mHistoryRow = new ListRow(mHistoryAdapter);
        // CatTV 卡片：150×100dp 3:2 图 + 图下标题，一屏可见 5 张以上并可横向滑动。
        Style heroStyle = new Style("rect", 1.5f);
        int[] heroSize = {ResUtil.dp2px(150), ResUtil.dp2px(100)};
        mRecommendAdapter = new ArrayObjectAdapter(new VodPresenter(this, heroStyle, heroSize, true));
        mRecommendRow = new ListRow(mRecommendAdapter);
    }

    private void setTitle() {
        mBinding.title.setText(AppBranding.getDisplayName(this, getHome().getDisplayName(), getConfig().getName()));
    }

    private void syncHomeSiteLock() {
        mBinding.title.setSiteLocked(Setting.isHomeSiteLock());
    }

    private void initConfig() {
        PreviousProcessCrashRecovery.checkBeforeConfig(this, this::loadConfig);
    }

    private void loadConfig() {
        if (CrashRestartMode.consume()) {
            SpiderDebug.log("startup", "skip config load once after crash restart");
            showContent();
            return;
        }
        SpiderDebug.log("startup", "config load start cost=%sms", System.currentTimeMillis() - App.time());
        VodConfig.get().init().load(getCallback());
        LiveConfig.get().init().load();
        WallConfig.get().init();
    }

    private Callback getCallback() {
        return new Callback() {
            @Override
            public void success() {
                SpiderDebug.log("startup", "config load success cost=%sms", System.currentTimeMillis() - App.time());
                skipNextVodConfigRefresh = true;
                showContent();
            }

            /**
             * 还没有配置任何内容源（重置应用、重装或恢复出厂后的首次启动）。
             *
             * <p>这不是失败：没有地址可请求、没有失败原因、重试也永远不会成功。改动前
             * {@code BaseConfig} 把它当 {@code error("")} 抛出来，首页便显示「内容源加载失败 /
             * 重试」——一个不存在的故障加一个点了没用的按钮。这里改走「未配置」状态：
             * 不接管首页、直接进入内容态（导航恢复）；添加接口仍走既有的
             * 「设置 → 点播」里的管理面板（`HistoryDialog` 的「添加」→ `ConfigDialog`）。
             */
            @Override
            public void noConfig() {
                SpiderDebug.log("startup", "no vod config configured");
                skipNextVodConfigRefresh = true;
                showNoConfig();
            }

            @Override
            public void error(String msg) {
                SpiderDebug.log("startup", "config load error cost=%sms msg=%s", System.currentTimeMillis() - App.time(), msg);
                Notify.show(msg);
                skipNextVodConfigRefresh = true;
                // 失败不接管首页：点播/直播/设置这一行是首页列表的第一行，全屏状态浮层会把它
                // 整块藏起来（ProgressLayout 把内容视图置为 INVISIBLE），用户连切换内容源和进
                // 设置都做不到；吐司几秒后消失，页面上也没有任何恢复入口。这里回到内容态，
                // 失败只由吐司提示。
                showContent();
            }
        };
    }

    /**
     * 还没有配置内容源：这不是失败，所以**不接管首页**。
     *
     * <p>TV 首页的站源切换、直播、搜索、收藏、设置均常驻顶栏，不再依赖卡片区的功能按钮行；
     * 一旦走 {@code progressLayout.showEmpty()}，{@code ProgressLayout} 会把内容视图整块
     * INVISIBLE，顶栏仍可见，新装用户依然能进设置添加接口。
     */
    private void showNoConfig() {
        showContent();
    }

    private void showContent() {
        SpiderDebug.log("startup", "home showContent start cost=%sms", System.currentTimeMillis() - App.time());
        mBinding.progressLayout.showContent();
        checkAction(getIntent());
        setTitle();
        setLogo();
        setFunc();
        getHistory();
        getVideo();
        setFocus();
        App.post(this::prewarmWebView, 1500);
        SpiderDebug.log("startup", "home showContent end cost=%sms", System.currentTimeMillis() - App.time());
    }

    private void prewarmWebView() {
        if (isFinishing() || mWeb != null) return;
        boolean hasWebHome = VodConfig.get().getSites().stream().anyMatch(Site::hasHomePage);
        if (!hasWebHome) return;
        SpiderDebug.log("startup", "webview prewarm start cost=%sms", System.currentTimeMillis() - App.time());
        ensureWebView();
        SpiderDebug.log("startup", "webview prewarm end cost=%sms", System.currentTimeMillis() - App.time());
    }

    private void loadLive(String url) {
        LiveConfig.load(Config.find(url, 1), new Callback() {
            @Override
            public void success() {
                LiveActivityTv.start(getActivity());
            }
        });
    }

    private void setFocus() {
        updateToolbarVisibility(true);
        if (mBinding.typeRecycler.getVisibility() == View.VISIBLE && mBinding.typeRecycler.requestFocus()) return;
        if (!mBinding.livePill.hasFocus()) mBinding.recycler.requestFocus();
    }

    private void getVideo() {
        getVideo(false);
    }

    private void getVideo(boolean forceNative) {
        syncCategorySite();
        // 这次刷新打给的是一个已经过去（已保存状态）的窗口：重建后的实例会由
        // initAfterFirstFrame → initConfig 自己加载。继续重排只会再撞一次事务守卫。
        if (!canCommitFragmentTransaction()) {
            // 没有重建、只是被保存了状态时这次刷新不能丢：回到前台（onResume）再补。
            if (canDeferFragmentWork()) {
                mPendingContentRefresh = true;
                mPendingContentRefreshForceNative |= forceNative;
            }
            return;
        }
        if (!forceNative && WebHomeTarget.canLoad(getHome())) {
            ensureWebView();
        }
        if (!forceNative && mWeb != null && mWeb.load(getHome())) {
            mBinding.typeRecycler.setVisibility(View.GONE);
            mBinding.recycler.setVisibility(View.GONE);
            if (mWeb.isReady()) {
                mBinding.progressLayout.showContent();
                showWebOverlay();
            } else {
                hideWebOverlay();
                mBinding.progressLayout.showProgress();
            }
            return;
        }
        if (mWeb != null) mWeb.hide();
        hideWebOverlay();
        applyTvChrome(TV_NORMAL);
        mBinding.recycler.setVisibility(View.VISIBLE);
        mResult = Result.empty();
        mHomeResult = Result.empty();
        loadingHomeCategory = false;
        if (!SettingSource.current().getBoolean("home_vod_auto_load", true)) mBinding.typeRecycler.setVisibility(View.GONE);
        mAdapter.clear();
        mAdapter.add("progress");
        mViewModel.homeContent();
    }

    private void showWebOverlay() {
        mBinding.webOverlay.setVisibility(View.VISIBLE);
        syncWebOverlayLayout();
    }

    private void hideWebOverlay() {
        mBinding.webOverlay.setVisibility(View.GONE);
    }

    private void setTypes(Result result) {
        if (result.getTypes().isEmpty()) {
            // 守卫自己负责执行或入槽；这里直接返回，绝不能自己再执行一次目标。
            runTypeMutation(this::clearTypes);
            return;
        }
        // 对齐 CatTV：分类胶囊只展示站点真实分类，不额外合成"首页"项。
        List<Class> items = new ArrayList<>();
        if (SettingSource.current().getBoolean("home_vod_auto_load", true)) items.addAll(result.getTypes());
        runTypeMutation(() -> applyTypes(items));
    }

    private void clearTypes() {
        mTypeAdapter.addAll(Collections.emptyList());
        mBinding.typeRecycler.setVisibility(View.GONE);
        showHomeContent();
    }

    private void applyTypes(List<Class> items) {
        mTypeAdapter.addAll(items);
        if (SettingSource.current().getBoolean("home_vod_auto_load", true) && !items.isEmpty()) {
            mBinding.typeRecycler.setSelectedPosition(0);
            scheduleTypeSwitch(0);
        }
        updateTypeRecyclerVisibility();
    }

    private void updateTypeRecyclerVisibility() {
        updateTypeRecyclerVisibility(isCategoryVisible() || isTopRow(mBinding.recycler.getSelectedPosition()));
    }

    private void updateTypeRecyclerVisibility(boolean headerVisible) {
        boolean enabled = mTypeAdapter.getItemCount() > 0 && SettingSource.current().getBoolean("home_vod_auto_load", true);
        mBinding.typeRecycler.setVisibility(enabled && headerVisible ? View.VISIBLE : View.GONE);
        if (!enabled) showHomeContent();
    }

    private void syncTypeItems() {
        boolean enabled = SettingSource.current().getBoolean("home_vod_auto_load", true);
        boolean hasTypes = mTypeAdapter.getItemCount() > 0;
        if (mHomeResult != null && !mHomeResult.getTypes().isEmpty() && enabled != hasTypes) setTypes(mHomeResult);
        else updateTypeRecyclerVisibility();
    }

    private void addVideo(Result result) {
        // 默认加载点播时 applyTypes 已调度首个分类，这里不再重复发起同一请求。
        if (!loadingHomeCategory && result.getList().isEmpty() && !result.getTypes().isEmpty()
                && !SettingSource.current().getBoolean("home_vod_auto_load", true)) {
            Class type = result.getTypes().get(0);
            SpiderDebug.log("home", "home list empty, auto open first category key=%s tid=%s", getHome().getKey(), type.getTypeId());
            loadingHomeCategory = true;
            mAdapter.clear();
            mAdapter.add("progress");
            mViewModel.categoryContent(getHome().getKey(), type.getTypeId(), "1", true, new java.util.HashMap<>());
            return;
        }
        loadingHomeCategory = false;
        clearRecommendRows();
        if (!result.getList().isEmpty()) {
            // 对齐 CatTV：所有推荐项进入同一条横向滑动行，按卡片焦点联动 Hero。
            mRecommendAdapter.setItems(result.getList(), new BaseDiffCallback<Vod>());
            mAdapter.add(mRecommendRow);
            bindHero(result.getList().get(0));
        } else {
            getHistory();
        }
    }

    @Override
    public void onItemFocused(Vod item) {
        // 快速横移时不逐张解码全屏图：停稳 180ms 后再切 Hero。
        mPendingHero = item;
        mBinding.heroBackdrop.removeCallbacks(mHeroUpdate);
        mBinding.heroBackdrop.postDelayed(mHeroUpdate, 180);
    }

    /** Hero 文案/背景随聚焦标题切换；TMDB 内嵌/匹配数据优先，缺失时按标题异步补全，最后用海报兜底。 */
    private void bindHero(Vod item) {
        if (item == null || mBinding == null) return;
        mHeroItem = item;
        String name = item.getName() == null ? "" : item.getName();
        TmdbConfig config = TmdbConfig.effectiveCurrent();
        TmdbSourceDetail detail = item.getTmdb() == null ? null : item.getTmdb().getDetail();
        TmdbHeroArtwork.Info info = detail == null ? new TmdbHeroArtwork.Info() : TmdbHeroArtwork.fromEmbedded(detail, config);
        TmdbHeroArtwork.Info cached = mHeroTmdbInfoCache.get(name);
        if (cached != null) mergeHeroInfo(info, cached);
        boolean hasTmdbBackdrop = !TextUtils.isEmpty(info.backdropUrl);
        String backdrop = hasTmdbBackdrop ? info.backdropUrl : (item.getPic() == null ? "" : item.getPic());
        String logoUrl = info.logoUrl == null ? "" : info.logoUrl;
        String overview = !TextUtils.isEmpty(info.overview) ? info.overview
                : (item.getContent() == null ? "" : item.getContent());
        String key = heroKey(name, hasTmdbBackdrop, backdrop, logoUrl, overview);
        if (key.equals(mHeroKey)) return;
        mHeroKey = key;
        mHeroItemName = name;
        mHeroSiteContent = item.getContent() == null ? "" : item.getContent();
        mHeroFallbackPic = item.getPic() == null ? "" : item.getPic();
        mHeroBackdropUrl = backdrop;
        mHeroBackdropIsTmdb = hasTmdbBackdrop;
        mHeroLogoUrl = logoUrl;
        mHeroOverviewText = overview;
        mBinding.heroTitle.setText(name);
        List<String> meta = new ArrayList<>();
        String year = !TextUtils.isEmpty(item.getYear()) ? item.getYear()
                : detail != null && detail.releaseDate().length() >= 4 ? detail.releaseDate().substring(0, 4) : "";
        if (!TextUtils.isEmpty(year)) meta.add(year);
        if (!TextUtils.isEmpty(item.getRemarks())) meta.add(item.getRemarks().replace("分分", "分"));
        String genre = item.getTypeName();
        if (TextUtils.isEmpty(genre) && detail != null && detail.genres() != null && detail.genres().size() > 0
                && detail.genres().get(0).isJsonObject()) {
            genre = detail.genres().get(0).getAsJsonObject().has("name")
                    ? detail.genres().get(0).getAsJsonObject().get("name").getAsString() : "";
        }
        if (!TextUtils.isEmpty(genre)) meta.add(genre);
        if (detail != null && detail.voteAverage() > 0) meta.add(String.format(Locale.US, "TMDB %.1f", detail.voteAverage()));
        if (!TextUtils.isEmpty(item.getArea())) meta.add(item.getArea());
        mBinding.heroMeta.setText(TextUtils.join(" · ", meta));
        mBinding.heroMeta.setVisibility(meta.isEmpty() ? View.GONE : View.VISIBLE);
        mBinding.heroOverview.setText(overview);
        mBinding.heroOverview.setVisibility(TextUtils.isEmpty(overview) ? View.GONE : View.VISIBLE);
        applyHeroLogo(name, logoUrl);
        applyHeroImage(name, backdrop, hasTmdbBackdrop);
        boolean needEnrich = !mHeroTmdbInfoCache.containsKey(name) && !mHeroTmdbLoading.contains(name)
                && (detail == null || TextUtils.isEmpty(info.backdropUrl)
                || TextUtils.isEmpty(info.logoUrl) || TextUtils.isEmpty(info.overview));
        if (needEnrich) resolveHeroTmdbInfo(item);
        if (mIdleMode) mBinding.heroBlock.post(() -> {
            if (mIdleMode && mBinding != null) applyIdlePositions(false);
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
        if (mBinding == null) return;
        if (tmdbBackdrop) {
            // 原画下载期间先展示方案1（模糊海报 + 右上卡片），加载完成后淡入原画并隐藏卡片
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
                if (mBinding == null || !TextUtils.equals(token, mHeroBackdropToken)) return;
                mBinding.heroBackdropOriginal.animate().alpha(1f).setDuration(260).start();
                mHeroPosterFallback = false;
                syncHeroVisibility();
            }, () -> {
                if (mBinding == null || !TextUtils.equals(token, mHeroBackdropToken)) return;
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

    /** 方案1：模糊暗化竖版海报做氛围底，右上显示清晰海报卡片（不写失败占位）。 */
    private void loadHeroPosterFallback(String url) {
        if (mBinding == null || TextUtils.isEmpty(url)) return;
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
            if (mBinding != null && TextUtils.equals(posterToken, mHeroPosterToken) && mHeroPosterFallback) {
                mBinding.heroPosterFrame.setVisibility(View.GONE);
            }
        });
    }

    /** 有 TMDB 标题 PNG 时替换左侧文字剧名；加载失败或取消则保持文本标题。 */
    private void applyHeroLogo(String name, String logoUrl) {
        if (mBinding == null) return;
        mHeroLogoUrl = logoUrl == null ? "" : logoUrl;
        if (TextUtils.isEmpty(mHeroLogoUrl)) {
            mHeroLogoToken = "";
            ImgUtil.cancelLogo(mBinding.heroLogo);
            mBinding.heroLogo.setImageDrawable(null);
            mBinding.heroLogo.setVisibility(View.GONE);
            mBinding.heroTitle.setVisibility(View.VISIBLE);
            return;
        }
        final String token = name + "|" + mHeroLogoUrl;
        mHeroLogoToken = token;
        mBinding.heroLogo.setVisibility(View.GONE);
        mBinding.heroTitle.setVisibility(View.VISIBLE);
        ImgUtil.loadLogo(mHeroLogoUrl, mBinding.heroLogo, () -> {
            if (mBinding == null || !TextUtils.equals(token, mHeroLogoToken)) return;
            mBinding.heroLogo.setVisibility(View.VISIBLE);
            mBinding.heroTitle.setVisibility(View.GONE);
            mBinding.heroBlock.post(() -> {
                if (mBinding != null && mIdleMode) applyIdlePositions(false);
            });
        }, () -> {
            if (mBinding == null || !TextUtils.equals(token, mHeroLogoToken)) return;
            mBinding.heroLogo.setVisibility(View.GONE);
            mBinding.heroTitle.setVisibility(View.VISIBLE);
            mBinding.heroBlock.post(() -> {
                if (mBinding != null && mIdleMode) applyIdlePositions(false);
            });
        });
    }

    /** 站点未内嵌完整 TMDB 数据时，按标题异步匹配并拉取原画剧照、中文标题 PNG、TMDB 简介。 */
    private void resolveHeroTmdbInfo(Vod item) {
        if (item == null || TextUtils.isEmpty(item.getName())) return;
        TmdbConfig config = TmdbConfig.effectiveCurrent();
        if (!config.isReady()) return;
        String name = item.getName();
        if (mHeroTmdbInfoCache.containsKey(name) || !mHeroTmdbLoading.add(name)) return;
        Task.execute(() -> {
            TmdbHeroArtwork.Info info;
            try {
                info = TmdbHeroArtwork.resolve(new TmdbService(), config, name, item);
            } catch (Throwable ignored) {
                info = null;
            }
            final TmdbHeroArtwork.Info result = info == null ? new TmdbHeroArtwork.Info() : info;
            mHeroTmdbLoading.remove(name);
            mHeroTmdbInfoCache.put(name, result);
            if (isFinishing() || isDestroyed()) return;
            App.post(() -> {
                if (isFinishing() || isDestroyed() || mBinding == null) return;
                if (!TextUtils.equals(name, mHeroItemName)) return;
                applyHeroTmdbInfo(name, result);
            });
        });
    }

    private void applyHeroTmdbInfo(String name, TmdbHeroArtwork.Info info) {
        if (mBinding == null || info == null || !TextUtils.equals(name, mHeroItemName)) return;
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
        if (mIdleMode) mBinding.heroBlock.post(() -> {
            if (mIdleMode && mBinding != null) applyIdlePositions(false);
        });
    }

    /** 首页内容区只保留一条横向滑动卡片行（推荐优先，历史兜底），清空加载态与旧行。 */
    private void clearRecommendRows() {
        mAdapter.clear();
    }

    /** 快捷按钮行已从 TV 首页移除：直播/搜索/收藏/设置/站源切换均收敛到顶栏。 */
    private void setFunc() {
    }

    private void refreshFollowingCount() {
        FollowingPlaybackBridge.refreshUnreadCountAsync(unread -> {
            if (!isFinishing() && !isDestroyed()) setFunc();
        });
    }

    private void getHistory() {
        getHistory(false);
    }

    private void getHistory(boolean renew) {
        if (!Setting.isHomeHistory()) {
            removeHistoryRows();
            return;
        }
        if (renew) {
            mHistoryAdapter = new ArrayObjectAdapter(mPresenter = new HistoryPresenter(this));
            mHistoryRow = new ListRow(mHistoryAdapter);
        }
        List<History> items = History.getForDisplay();
        mHistoryAdapter.setItems(items, new BaseDiffCallback<History>());
        boolean exist = isHistoryRowAt(0);
        if (items.isEmpty()) {
            if (exist) mAdapter.removeItems(0, 1);
            return;
        }
        // 推荐行尚未出内容时由历史行顶上，首屏仍然只有一条横向卡片行。
        if (!exist && mAdapter.indexOf("progress") == -1 && mAdapter.size() == 0) mAdapter.add(mHistoryRow);
    }

    private boolean isHistoryRowAt(int index) {
        return index >= 0 && index < mAdapter.size()
                && mAdapter.get(index) instanceof ListRow
                && ((ListRow) mAdapter.get(index)).getAdapter() == mHistoryAdapter;
    }

    private void removeHistoryRows() {
        if (isHistoryRowAt(0)) mAdapter.removeItems(0, 1);
        mHistoryAdapter.clear();
        mPresenter.setDelete(false);
    }

    private void setHistoryDelete(boolean delete) {
        mPresenter.setDelete(delete);
        mHistoryAdapter.notifyArrayItemRangeChanged(0, mHistoryAdapter.size());
    }

    private void clearHistory() {
        if (!Setting.isGlobalHistoryEnabled()) {
            performClearHistory();
            return;
        }
        new WebHtvAlertDialogBuilder(this)
                .setTitle(R.string.dialog_delete_record)
                .setMessage(R.string.dialog_delete_global_history)
                .setNegativeButton(R.string.dialog_negative, null)
                .setPositiveButton(R.string.dialog_positive, (dialog, which) -> performClearHistory())
                .show();
    }

    private void performClearHistory() {
        if (isHistoryRowAt(0)) mAdapter.removeItems(0, 1);
        History.deleteForDisplay();
        mPresenter.setDelete(false);
        mHistoryAdapter.clear();
    }

    private void setLogo() {
        AppBranding.applyLogo(mBinding.logo);
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onConfigEvent(ConfigEvent event) {
        switch (event.type()) {
            case VOD:
                if (skipNextVodConfigRefresh) {
                    skipNextVodConfigRefresh = false;
                    SpiderDebug.log("startup", "skip duplicate vod config refresh");
                } else {
                    RefreshEvent.history();
                    RefreshEvent.home();
                }
                setLogo();
                break;
            case COMMON:
                setFunc();
                break;
            case BOOT:
                LiveActivityTv.start(this);
                break;
        }
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onRefreshEvent(RefreshEvent event) {
        switch (event.getType()) {
            case HOME:
                setTitle();
                dismissStateIfConfigured();
                SpiderDebug.log("site-dialog", "home refresh start key=%s homePage=%s", getHome().getKey(), getHome().hasHomePage());
                if (mWeb != null && mWeb.isVisible()) {
                    if (!mWeb.load(getHome(), true)) getVideo(true);
                } else {
                    getVideo();
                }
                SpiderDebug.log("site-dialog", "home refresh end key=%s", getHome().getKey());
                break;
            case HISTORY:
                getHistory();
                break;
            case SIZE:
                if (mWeb != null && mWeb.isVisible()) return;
                getVideo();
                getHistory(true);
                break;
        }
    }

    /**
     * 状态浮层只会被「又一次启动 / 点重试」收掉，而配置可能在别的路径上变得可用：
     * 恢复备份、远程指令切换接口、设置页切换接口、接收推送接口。这些路径发的是
     * {@link RefreshEvent#home()} 而不是重新走 {@link #showContent()}，于是用户在这些页面上
     * 操作完回到首页，首页仍顶着那张状态卡，**必须杀进程冷启动才恢复**。
     *
     * <p>这里把「配置真的可用了」当成收卡的唯一判据：HOME 刷新意味着首页马上会重新拉内容，
     * 此时若还停在空态/错误态就直接收起，不依赖任何调用方记得收。
     */
    private void dismissStateIfConfigured() {
        if (VodConfig.get().getSites().isEmpty()) return;
        if (!mBinding.progressLayout.isEmpty() && !mBinding.progressLayout.isError()) return;
        mBinding.progressLayout.showContent();
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onServerEvent(ServerEvent event) {
        switch (event.type()) {
            case SEARCH:
                SearchActivity.start(this, event.text());
                break;
            case PUSH:
                VideoActivity.push(this, event.text());
                break;
        }
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onCastEvent(CastEvent event) {
        if (VodConfig.get().getConfig().equals(event.config())) {
            VideoActivity.cast(this, event.history().save(VodConfig.getCid()));
        } else {
            VodConfig.load(event.config(), getCallback(event));
        }
    }

    private Callback getCallback(CastEvent event) {
        return new Callback() {
            @Override
            public void success() {
                onCastEvent(event);
            }

            @Override
            public void error(String msg) {
                Notify.show(msg);
            }
        };
    }

    @Override
    public void onItemClick(Func item) {
        if (item.getResId() == R.string.home_vod) {
            // mHomeResult 才可靠保存首页分类（mResult 可能被分类内容结果覆盖）
            Result homeResult = mHomeResult != null && !mHomeResult.getTypes().isEmpty() ? mHomeResult : mResult;
            if (homeResult.getTypes().isEmpty()) {
                // 内容未加载（如 Web 站源首页未拉取原生分类），强制加载原生数据后自动进分类页
                pendingOpenVod = true;
                getVideo(true);
            } else {
                // 内容已加载，进入第一个分类
                openCategory(homeResult.getTypes().get(0));
            }
        } else if (item.getResId() == R.string.home_live) LiveActivityTv.start(this);
        else if (item.getResId() == R.string.home_keep) KeepActivity.start(this);
        else if (item.getResId() == R.string.home_following) FollowingActivity.start(this, null);
        else if (item.getResId() == R.string.home_push) PushActivity.start(this);
        else if (item.getResId() == R.string.home_search) SearchActivity.start(this);
        else if (item.getResId() == R.string.home_setting) com.fongmi.android.tv.ui.helper.ActivityLauncher.startByClass(this, "com.fongmi.android.tv.ui.activity.SettingActivity");
        else if (item.getResId() == R.string.home_cast) PushActivity.start(this, 3);
        else if (item.getResId() == R.string.home_history_button) HistoryActivity.start(this);
        else if (item.getResId() == R.string.home_custom_csp) openCustomCsp();
    }

    private void openCustomCsp() {
        PermissionUtil.requestFile(this, granted -> {
            if (isFinishing() || isDestroyed() || getSupportFragmentManager().isStateSaved()) return;
            if (granted) CustomCspDialog.show(this, this::setFunc);
            else Notify.show(R.string.setting_custom_csp_permission_required);
        });
    }

    @Override
    public boolean onLongClick(Func item) {
        if (item.getResId() != R.string.home_search) return false;
        SearchActivity.start(this, "", getHome().getKey());
        return true;
    }

    private boolean isCategoryVisible() {
        return mCurrentType != null && mBinding.categoryContainer.getVisibility() == View.VISIBLE;
    }

    private boolean isCurrentCategory(Class item) {
        return item != null && item.equals(mCurrentType);
    }

    private boolean isFilterVisible() {
        return mHomeFilterVisible || (isCategoryVisible() && mCurrentType != null && mCurrentType.getFilter());
    }

    private void updateFilter(Class item) {
        if (item == null || item.isHome() || !isCurrentCategory(item)) return;
        if (isCategoryVisible() && mFolder != null) {
            item.setFilter(!item.getFilter());
            mFolder.toggleFilter(item.getFilter());
            int position = mTypeAdapter.indexOf(item);
            if (position >= 0) mTypeAdapter.notifyItemRangeChanged(position, 1);
            return;
        }
        // 首页横滑模式：对齐 CatTV，选中当前分类按确认键展开/收起多行筛选面板
        if (mHomeFilterVisible) hideHomeFilter(true);
        else showHomeFilter(item);
    }

    private ListRow getHomeFilterRow(Filter filter) {
        FilterPresenter presenter = new FilterPresenter(filter.getKey());
        ArrayObjectAdapter adapter = new ArrayObjectAdapter(presenter);
        presenter.setOnClickListener((key, item) -> selectHomeFilter(adapter, key, item));
        adapter.setItems(filter.getValue(), null);
        return new ListRow(adapter);
    }

    private void showHomeFilter(Class item) {
        if (item == null || mHomeFilterAdapter == null || mBinding == null) return;
        mHomeFilters = Cache.copy(item.getTypeId());
        if (mHomeFilters.isEmpty()) {
            Notify.show(R.string.home_filter_empty);
            return;
        }
        mHomeFilterExtend.clear();
        for (Filter filter : mHomeFilters) {
            if (filter.getInit() != null) {
                filter.setSelected(filter.getInit());
                mHomeFilterExtend.put(filter.getKey(), filter.getInit());
            }
        }
        mHomeFilterAdapter.clear();
        for (Filter filter : mHomeFilters) mHomeFilterAdapter.add(getHomeFilterRow(filter));
        resetIdleState();
        mHomeFilterVisible = true;
        item.setFilter(true);
        mBinding.heroBlock.setVisibility(View.GONE);
        mBinding.filterPanel.setVisibility(View.VISIBLE);
        updateFilterFocusChain(true);
        mBinding.filterPanel.post(() -> {
            if (mHomeFilterVisible) mBinding.filterPanel.setSelectedPosition(0);
        });
        mBinding.filterPanel.requestFocus();
    }

    private void hideHomeFilter(boolean restoreFocus) {
        if (!mHomeFilterVisible) return;
        mHomeFilterVisible = false;
        if (mCurrentType != null) mCurrentType.setFilter(false);
        mBinding.filterPanel.setVisibility(View.GONE);
        mBinding.heroBlock.setVisibility(View.VISIBLE);
        mHomeFilterAdapter.clear();
        updateFilterFocusChain(false);
        if (restoreFocus) mBinding.typeRecycler.requestFocus();
        resetIdleTimer();
    }

    private void updateFilterFocusChain(boolean filterVisible) {
        int upId = filterVisible ? R.id.filterPanel : R.id.title;
        int downId = filterVisible ? R.id.filterPanel : R.id.typeRecycler;
        for (int i = 0; i < mBinding.typeRecycler.getChildCount(); i++) {
            View child = mBinding.typeRecycler.getChildAt(i);
            if (child != null) child.setNextFocusUpId(upId);
        }
        for (int i = 0; i < mBinding.toolbar.getChildCount(); i++) {
            View child = mBinding.toolbar.getChildAt(i);
            if (child != null && child.isFocusable()) child.setNextFocusDownId(downId);
        }
    }

    private void selectHomeFilter(ArrayObjectAdapter adapter, String key, Value item) {
        for (int i = 0; i < adapter.size(); i++) ((Value) adapter.get(i)).setSelected(item);
        adapter.notifyArrayItemRangeChanged(0, adapter.size());
        if (item.isSelected()) mHomeFilterExtend.put(key, item.getV());
        else mHomeFilterExtend.remove(key);
        if (mCurrentType != null) loadCategoryIntoHome(mCurrentType);
    }

    @Override
    public void closeFilter() {
        if (mHomeFilterVisible) hideHomeFilter(true);
        else if (isFilterVisible()) updateFilter(mCurrentType);
    }

    @Override
    public int[] getScrollHeaderIds() {
        return new int[]{R.id.typeRecycler, R.id.toolbar};
    }

    @Override
    public void onScrollHeaderVisibilityChanged(boolean visible) {
        updateToolbarVisibility(visible);
    }

    private void openCategory(Class item) {
        if (SettingSource.current().getBoolean("home_vod_auto_load", true)) {
            int position = mTypeAdapter.indexOf(item);
            if (position >= 0) {
                mBinding.typeRecycler.setSelectedPosition(position);
                mBinding.typeRecycler.requestFocus();
                scheduleTypeSwitch(position);
                return;
            }
        }
        loadCategoryIntoHome(item);
    }

    @Override
    public void onItemClick(Class item) {
        mTypeSelectionFromTouch = false;
        if (isCurrentCategory(item)) updateFilter(item);
        else {
            mBinding.typeRecycler.removeCallbacks(mTypeSwitch);
            loadCategoryIntoHome(item);
        }
    }

    @Override
    public void onRefresh(Class item) {
        if (item.equals(mCurrentType)) loadCategoryIntoHome(item);
    }

    @Override
    public void onLongPress(Class item) {
        if (item == null || item.isHome() || !isCurrentCategory(item)) return;
        if (isCategoryVisible() && mFolder != null) {
            mFolder.resetFilter();
            return;
        }
        if (mHomeFilterExtend.isEmpty()) return;
        mHomeFilterExtend.clear();
        if (mHomeFilterVisible) showHomeFilter(item);
        loadCategoryIntoHome(item);
        Notify.show(R.string.filter_reset);
    }

    @Override
    public void onItemClick(Vod item) {
        if (item.isAction()) com.fongmi.android.tv.content.ActionCardHelper.handleAction(this, getHome().getKey(), item.getAction());
        else if (getHome().isIndex()) com.fongmi.android.tv.ui.helper.ActivityLauncher.startCollectFull(this, item.getName(), null, null, null, null);
        else com.fongmi.android.tv.ui.helper.DetailRoute.open(this, getHome().getKey(), item.getId(), item.getName(), item.getPic());
    }

    @Override
    public boolean onLongClick(Vod item) {
        if (item.isAction()) return false;
        if (com.fongmi.android.tv.vpm.VpmMenus.show(this, "vod", getHome().getKey(), item)) return true;
        com.fongmi.android.tv.ui.helper.ActivityLauncher.startCollectFull(this, item.getName(), null, null, null, null);
        return true;
    }

    @Override
    public void onItemClick(History item) {
        if (!com.fongmi.android.tv.ui.helper.DetailRoute.openHistory(this, item))
            HistoryResumeCoordinator.open(this, item);
    }

    @Override
    public void onItemDelete(History item) {
        mHistoryAdapter.remove(item.deleteDisplayItem());
        if (mHistoryAdapter.size() > 0) return;
        if (isHistoryRowAt(0)) mAdapter.removeItems(0, 1);
        mPresenter.setDelete(false);
    }

    @Override
    public boolean onLongClick() {
        if (mPresenter.isDelete()) clearHistory();
        else setHistoryDelete(true);
        return true;
    }

    @Override
    public void showDialog() {
        long start = System.currentTimeMillis();
        SpiderDebug.log("site-dialog", "open requested cost=%sms", System.currentTimeMillis() - App.time());
        SiteDialogTv.create().show(this);
        SpiderDebug.log("site-dialog", "show returned delay=%sms", System.currentTimeMillis() - start);
    }

    private void onHomeMenuKey() {
        int index = Setting.getHomeMenuKey();
        if (index == 0) HomeMenuDialog.create().show(this);
        else onHomeMenuItem(index);
    }

    /**
     * 执行 select_home_menu_key 中某一项对应的动作，下标 1..11（0 是「选项弹窗」自身，不会走到这里）。
     */
    @Override
    public void onHomeMenuItem(int index) {
        switch (index) {
            case 1 -> SiteDialogTv.create().action().show(this);
            case 2 -> HistoryDialog.create().vod().show(this);
            case 3 -> LiveActivityTv.start(this);
            case 4 -> HistoryActivity.start(this);
            case 5 -> SearchActivity.start(this);
            case 6 -> PushActivity.start(this);
            case 7 -> PushActivity.start(this, 3);
            case 8 -> KeepActivity.start(this);
            case 9 -> com.fongmi.android.tv.ui.helper.ActivityLauncher.startByClass(this, "com.fongmi.android.tv.ui.activity.SettingActivity");
            case 10 -> FollowingActivity.start(this, null);
            case 11 -> openCustomCsp();
        }
    }

    @Override
    public void onRefresh() {
        if (mWeb != null && mWeb.isVisible()) mWeb.reload();
        else getVideo();
    }

    @Override
    public void reloadConfig() {
        VodConfig.get().clear("leanback-home-reload").config(getConfig()).load(new Callback() {
            @Override
            public void start() {
                mBinding.progressLayout.showProgress();
            }

            @Override
            public void success() {
                showContent();
            }

            @Override
            public void error(String msg) {
                Notify.show(msg);
                showContent();
            }
        });
    }

    @Override
    public void setConfig(Config config) {
        if (config.getType() != 0) return;
        if (config.getUrl().startsWith("file")) {
            PermissionUtil.requestFile(this, allGranted -> loadVodConfig(config));
        } else {
            loadVodConfig(config);
        }
    }

    private void loadVodConfig(Config config) {
        String previousVodUrl = VodConfig.getUrl();
        VodConfig.load(config, getCallback());
        if (!ConfigSyncPolicy.shouldSyncLive(previousVodUrl, LiveConfig.getUrl())) return;
        Config liveConfig = AppDatabase.get().getConfigDao().find(config.getUrl(), 1);
        if (liveConfig != null) LiveConfig.load(liveConfig, new Callback());
    }

    @Override
    public void setSite(Site item) {
        SpiderDebug.log("site-dialog", "set site key=%s name=%s homePage=%s", item.getKey(), item.getName(), item.hasHomePage());
        VodConfig.get().setHome(item);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (mIdleMode) {
            int action = event.getAction();
            if (action == KeyEvent.ACTION_DOWN && KeyUtil.isEnterKey(event)) {
                // 空闲沉底态：确认键直接进入当前 Hero 对应卡片的详情页
                openIdleHeroCard();
                return true;
            }
            if (action == KeyEvent.ACTION_DOWN && (KeyUtil.isLeftKey(event) || KeyUtil.isRightKey(event))) {
                // 空闲沉底态：左右键只切换卡片（联动 Hero 标题/简介/背景），保持分类胶囊与卡片行隐藏；
                // 若焦点不在卡片行先拉回卡片行，避免去切屏幕外的分类胶囊或工具条。
                if (!mBinding.recycler.hasFocus()) mBinding.recycler.requestFocus();
                return super.dispatchKeyEvent(event);
            }
            if (action == KeyEvent.ACTION_DOWN) wakeFromIdle();
            return true;
        }
        if (event.getAction() == KeyEvent.ACTION_DOWN || event.getAction() == KeyEvent.ACTION_UP) resetIdleTimer();
        if (KeyUtil.isMenuKey(event)) {
            if (mHomeFilterVisible || isCategoryVisible()) updateFilter(mCurrentType);
            else onHomeMenuKey();
            return true;
        }
        if (mWeb != null && mWeb.isVisible() && mBinding.webOverlay.getVisibility() == View.VISIBLE) {
            if (KeyUtil.isBackKey(event)) {
                if (KeyUtil.isActionUp(event)) onBackInvoked();
                return true;
            }
            if (mBinding.toolbar.hasFocus()) {
                if (KeyUtil.isActionDown(event) && KeyUtil.isDownKey(event)) return requestWebFocus();
                return super.dispatchKeyEvent(event);
            }
            if (KeyUtil.isEnterKey(event)) return dispatchWebConfirmKey(event);
            if (KeyUtil.isUpKey(event) && isToolbarVisible()) return super.dispatchKeyEvent(event);
            if (mWeb.dispatchKeyEvent(event)) return true;
            return super.dispatchKeyEvent(event);
        }
        if (KeyUtil.isActionDown(event) & KeyUtil.isUpKey(event) && mBinding.typeRecycler.hasFocus()) return requestTitleFocus();
        if (KeyUtil.isActionDown(event) & KeyUtil.isDownKey(event) && mBinding.typeRecycler.hasFocus()) return requestContentFocus();
        if (KeyUtil.isActionDown(event) & KeyUtil.isUpKey(event) && mBinding.recycler.hasFocus() && mBinding.typeRecycler.getVisibility() == View.VISIBLE) updateToolbarVisibility(true);
        if (KeyUtil.isActionDown(event) & KeyUtil.isDownKey(event) && getCurrentFocus() == mBinding.livePill) return requestHomeFocus();
        return super.dispatchKeyEvent(event);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        if (event != null && event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            if (mIdleMode) {
                wakeFromIdle();
                return true;
            }
            resetIdleTimer();
        }
        return super.dispatchTouchEvent(event);
    }

    private boolean dispatchWebConfirmKey(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            if (!webConfirmKeyDown) {
                webConfirmKeyDown = true;
                webConfirmLongPress = false;
                mBinding.webOverlay.postDelayed(mWebConfirmLongPress, CONFIRM_LONG_PRESS_MS);
            }
            if (event.isLongPress() || event.getRepeatCount() > 0) triggerWebFocusedLongPress();
            return true;
        }
        if (event.getAction() == KeyEvent.ACTION_UP) {
            mBinding.webOverlay.removeCallbacks(mWebConfirmLongPress);
            boolean click = webConfirmKeyDown && !webConfirmLongPress && !event.isCanceled();
            webConfirmKeyDown = false;
            webConfirmLongPress = false;
            if (click && mWeb != null) mWeb.dispatchFocusedClick();
            return true;
        }
        return true;
    }

    private void triggerWebFocusedLongPress() {
        if (!webConfirmKeyDown || webConfirmLongPress || mWeb == null) return;
        mBinding.webOverlay.removeCallbacks(mWebConfirmLongPress);
        webConfirmLongPress = mWeb.dispatchFocusedLongPress();
    }

    private void cancelWebConfirmKey() {
        if (mBinding != null) mBinding.webOverlay.removeCallbacks(mWebConfirmLongPress);
        webConfirmKeyDown = false;
        webConfirmLongPress = false;
    }

    private boolean requestTitleFocus() {
        updateToolbarVisibility(true);
        return mBinding.livePill.requestFocus();
    }

    private boolean requestHomeFocus() {
        if (mHomeFilterVisible) return mBinding.filterPanel.requestFocus();
        if (mBinding.typeRecycler.getVisibility() == View.VISIBLE) return mBinding.typeRecycler.requestFocus();
        return requestContentFocus();
    }

    private boolean requestWebFocus() {
        return mWeb != null && mWeb.isVisible() && mWeb.requestFocus("toolbar-down");
    }

    private boolean requestContentFocus() {
        if (mHomeFilterVisible) return mBinding.filterPanel.requestFocus();
        if (isCategoryVisible()) {
            invalidatePendingFocusRequests();
            if (mFolder == null) return false;
            mFolder.clearContentFocusRequest();
            return mFolder.requestContentFocus();
        }
        if (mBinding.recycler.getVisibility() != View.VISIBLE || mBinding.recycler.getChildCount() == 0) return false;
        View child = mBinding.recycler.getFocusedChild();
        if (child == null) child = mBinding.recycler.getChildAt(0);
        return child != null && child.requestFocus();
    }

    @Override
    protected void onResume() {
        super.onResume();
        mClock.start();
        syncHomeSiteLock();
        if (mWeb != null) mWeb.onResume();
        FollowingScheduler.ensurePeriodic(this);
        FollowingScheduler.enqueueDueNow(this);
        setFunc();
        refreshFollowingCount();
        mResumed = true;
        syncTypeItems();
        resumeTypeSwitch();
        resumeDeferredFragmentWork();
        resetIdleTimer();
    }

    /** 回到前台后补做在「已保存状态」窗口里被推迟的分类页清理与首页内容刷新。 */
    private void resumeDeferredFragmentWork() {
        if (!canCommitFragmentTransaction()) return;
        if (mPendingCategoryCleanup) {
            mPendingCategoryCleanup = false;
            removeCategoryFragments();
        }
        if (!mPendingContentRefresh) return;
        mPendingContentRefresh = false;
        boolean forceNative = mPendingContentRefreshForceNative;
        mPendingContentRefreshForceNative = false;
        getVideo(forceNative);
    }

    @Override
    protected void onPause() {
        mResumed = false;
        resetIdleState();
        invalidatePendingFocusRequests();
        if (mFolder != null) mFolder.clearContentFocusRequest();
        mBinding.typeRecycler.removeCallbacks(mTypeSwitch);
        cancelWebConfirmKey();
        if (mWeb != null) mWeb.onPause();
        super.onPause();
        mClock.stop();
    }

    @Override
    protected void onBackInvoked() {
        if (mHomeFilterVisible) {
            hideHomeFilter(true);
            return;
        }
        if (mWeb != null && mWeb.isVisible() && mWeb.handleBack()) {
            return;
        } else if (mWeb != null && mWeb.isVisible() && consumeTvFullscreenBack()) {
            return;
        } else if (mWeb != null && mWeb.isVisible()) {
            exitHome();
            return;
        } else if (isCategoryVisible()) {
            if (isFilterVisible()) closeFilter();
            else if (mFolder != null && mFolder.canBack()) mFolder.goBack();
            else selectHomeType();
        } else if (mBinding.progressLayout.isProgress()) {
            showContent();
        } else if (mPresenter.isDelete()) {
            setHistoryDelete(false);
        } else if (mBinding.recycler.getSelectedPosition() != 0) {
            mBinding.recycler.scrollToPosition(0);
        } else {
            exitHome();
        }
    }

    private void selectHomeType() {
        if (mTypeAdapter.getItemCount() == 0) {
            showHomeContent();
            return;
        }
        mBinding.typeRecycler.setSelectedPosition(0);
        mBinding.typeRecycler.requestFocus();
        scheduleTypeSwitch(0);
    }

    private boolean consumeTvFullscreenBack() {
        if (!TV_FULL.equals(webChromeMode) && !TV_TOOLBAR_HIDDEN.equals(webChromeMode)) return false;
        applyTvChrome(TV_NORMAL);
        requestTitleFocus();
        return true;
    }

    private void exitHome() {
        ExitConfirmDialog.create(PlaybackService.canContinueInBackground()).show(this);
    }

    private void continueInBackground() {
        moveTaskToBack(true);
    }

    private void exitCompletely() {
        cancelPendingStartupTasks();
        AppExitCoordinator.exit(this);
    }

    private void cancelPendingStartupTasks() {
        App.removeCallbacks(mDelayedInitConfig, mDelayedPermissionRequest, mDelayedDlnaStart);
    }

    @Override
    protected void onDestroy() {
        mHeroGeneration++;
        resetIdleState();
        if (mBinding != null) ImgUtil.cancelLogo(mBinding.heroLogo);
        PreviousProcessCrashRecovery.release(this);
        invalidatePendingFocusRequests();
        if (mFolder != null) mFolder.clearContentFocusRequest();
        mBinding.typeRecycler.removeCallbacks(mTypeSwitch);
        cancelPendingStartupTasks();
        if (mWeb != null) mWeb.destroy();
        DLNARendererService.stop(this);
        LiveConfig.get().clear();
        VodConfig.get().clear("leanback-home-destroy");
        if (AutoBackupPolicy.shouldRun(
                Setting.isAutoBackup(),
                Setting.hasFileAccess(),
                isFinishing(),
                isChangingConfigurations())) {
            AppDatabase.autoBackup();
        }
        OkHttp.get().clear();
        Source.get().exit();
        Server.get().stop();
        super.onDestroy();
    }

    @Override
    public void onBackgroundPlayback() {
        continueInBackground();
    }

    @Override
    public void onFullExit() {
        exitCompletely();
    }

    @Override
    public void onWebLoading() {
        cancelWebConfirmKey();
        hideWebOverlay();
        mBinding.progressLayout.showProgress();
    }

    @Override
    public void onWebReady() {
        showWebOverlay();
        mBinding.progressLayout.showContent();
        mBinding.typeRecycler.setVisibility(View.GONE);
        mBinding.recycler.setVisibility(View.GONE);
    }

    @Override
    public void onWebError() {
        applyTvChrome(TV_NORMAL);
        if (mWeb != null) mWeb.hide();
        hideWebOverlay();
        mBinding.recycler.setVisibility(View.VISIBLE);
        getVideo(true);
    }

    @Override
    public void setToolbar(boolean visible) {
        if (!SettingSource.current().getBoolean("web_home_fullscreen", true)) {
            applyTvChrome(TV_NORMAL);
            return;
        }
        applyTvChrome(visible ? webDefaultChromeMode : TV_TOOLBAR_HIDDEN);
    }

    @Override
    public void applyDefaultChrome(Site site) {
        if (!SettingSource.current().getBoolean("web_home_fullscreen", true)) {
            webDefaultChromeMode = TV_NORMAL;
            applyTvChrome(TV_NORMAL);
            return;
        }
        webDefaultChromeMode = tvDefaultMode(site == null ? "" : site.getChromeMode());
        applyTvChrome(webDefaultChromeMode);
    }

    @Override
    public void setChrome(JsonObject payload) {
        if (!SettingSource.current().getBoolean("web_home_fullscreen", true)) {
            applyTvChrome(TV_NORMAL);
            return;
        }
        applyTvChrome(tvRuntimeMode(Json.safeString(payload, "mode")));
    }

    @Override
    public void restoreChrome() {
        if (!SettingSource.current().getBoolean("web_home_fullscreen", true)) {
            applyTvChrome(TV_NORMAL);
            return;
        }
        applyTvChrome(webDefaultChromeMode);
    }

    @Override
    public WebHomeViewport getViewport() {
        return tvViewport(webChromeMode);
    }

    @Override
    public void openVod() {
        applyTvChrome(TV_NORMAL);
        if (mWeb != null) mWeb.hide();
        hideWebOverlay();
        getVideo(true);
    }

    @Override
    public void openSite() {
        showDialog();
    }

    @Override
    public void openSetting() {
        com.fongmi.android.tv.ui.helper.ActivityLauncher.startByClass(this, "com.fongmi.android.tv.ui.activity.SettingActivity");
    }

    private void applyTvChrome(String mode) {
        webChromeMode = mode;
        webToolbarVisible = TV_NORMAL.equals(mode) || TV_OVERLAY.equals(mode);
        updateToolbarVisibility(webToolbarVisible);
        syncWebOverlayLayout();
        if (mWeb != null) mWeb.setViewport(tvViewport(mode));
    }

    private String tvDefaultMode(String mode) {
        return tvMode(mode, TV_FULL);
    }

    private String tvRuntimeMode(String mode) {
        return tvMode(mode, webChromeMode);
    }

    private String tvMode(String mode, String fallback) {
        String value = TextUtils.isEmpty(mode) ? "" : mode.trim().toLowerCase(Locale.ROOT);
        if (TV_NORMAL.equals(value) || "normal".equals(value)) return TV_NORMAL;
        if (TV_TOOLBAR_HIDDEN.equals(value)) return TV_TOOLBAR_HIDDEN;
        if (TV_OVERLAY.equals(value)) return TV_OVERLAY;
        if (TV_FULL.equals(value) || "edge".equals(value) || "immersive".equals(value)) return TV_FULL;
        return fallback;
    }

    private WebHomeViewport tvViewport(String mode) {
        return WebHomeViewport.fixed(ResUtil.dp2px(28), ResUtil.dp2px(48), ResUtil.dp2px(28), ResUtil.dp2px(48), mode);
    }

}
