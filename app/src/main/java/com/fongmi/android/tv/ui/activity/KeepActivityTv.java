package com.fongmi.android.tv.ui.activity;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;

import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.api.config.VodConfig;
import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.bean.Keep;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.databinding.ActivityTvHeroListBinding;
import com.fongmi.android.tv.event.RefreshEvent;
import com.fongmi.android.tv.impl.Callback;
import com.fongmi.android.tv.theme.WebHtvAlertDialogBuilder;
import com.fongmi.android.tv.ui.base.BaseActivity;
import com.fongmi.android.tv.ui.custom.FocusRestorer;
import com.fongmi.android.tv.ui.helper.ActivityLauncher;
import com.fongmi.android.tv.ui.helper.DetailRoute;
import com.fongmi.android.tv.ui.helper.TvHeroListHost;
import com.fongmi.android.tv.utils.Notify;

import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

import java.util.ArrayList;
import java.util.List;

/**
 * TV 收藏页：与历史页共用 Hero 列表布局（剧照大图 + 标题 PNG + 简介 + 底部一排卡片）。
 *
 * <p>长按卡片或按右上删除键进入删除模式（按确认键删除当前卡片，返回键退出）；
 * 空闲沉底、左右切卡片等交互由 {@link TvHeroListHost} 提供。</p>
 */
public class KeepActivityTv extends BaseActivity {

    private ActivityTvHeroListBinding mBinding;
    private TvHeroListHost mHost;
    private final List<Keep> mItems = new ArrayList<>();
    private boolean mDeleteMode;

    public static void start(Activity activity) {
        activity.startActivity(new Intent(activity, KeepActivityTv.class));
    }

    @Override
    protected ViewBinding getBinding() {
        return mBinding = ActivityTvHeroListBinding.inflate(getLayoutInflater());
    }

    @Override
    protected void initView(Bundle savedInstanceState) {
        mHost = new TvHeroListHost(this, mBinding, new TvHeroListHost.Listener() {
            @Override
            public void onCardClick(int position) {
                if (position < 0 || position >= mItems.size()) return;
                if (mDeleteMode) deleteAt(position);
                else openItem(mItems.get(position));
            }

            @Override
            public void onCardLongClick(int position) {
                setDeleteMode(!mDeleteMode);
            }

            @Override
            public void onBackClick() {
                onBackInvoked();
            }
        });
        // 收藏页没有观影报告入口
        mBinding.reportButton.setVisibility(View.GONE);
        mHost.setPageTitle(getString(R.string.home_keep));
        mHost.setEmptyContent(
                R.string.keep_empty_title,
                R.string.keep_empty_description,
                R.string.keep_empty_action,
                view -> goHome());
        mBinding.deleteButton.setOnClickListener(view -> onDelete());
        reload(-1);
    }

    /** 空态主按钮：回点播首页去挑一部。与历史页/播放页的回首页写法一致。 */
    private void goHome() {
        HomeActivity.goHome(this);
    }

    private void onDelete() {
        if (mDeleteMode) confirmClearAll();
        else if (!mItems.isEmpty()) setDeleteMode(true);
    }

    private void confirmClearAll() {
        new WebHtvAlertDialogBuilder(this)
                .setTitle(R.string.dialog_delete_record)
                .setMessage(R.string.dialog_delete_keep)
                .setNegativeButton(R.string.dialog_negative, null)
                .setPositiveButton(R.string.dialog_positive, (dialog, which) -> clearAll())
                .show();
    }

    private void clearAll() {
        for (Keep item : new ArrayList<>(mItems)) item.delete();
        setDeleteMode(false);
        reload(-1);
    }

    private void deleteAt(int position) {
        if (isFinishing() || isDestroyed()) return;
        Keep item = mItems.get(position);
        item.delete();
        int remaining = mItems.size() - 1;
        if (remaining <= 0) {
            setDeleteMode(false);
            reload(-1);
            return;
        }
        reload(FocusRestorer.nextPosition(position, remaining, 1));
    }

    private void setDeleteMode(boolean delete) {
        if (mDeleteMode == delete) return;
        mDeleteMode = delete;
        mHost.setDeleteMode(delete);
    }

    private void reload(int focusIndex) {
        if (isFinishing() || isDestroyed()) return;
        List<Keep> items = Keep.getVod();
        mItems.clear();
        mItems.addAll(items);
        List<Vod> display = new ArrayList<>(items.size());
        for (Keep item : items) display.add(toVod(item));
        if (mItems.isEmpty()) setDeleteMode(false);
        mHost.setItems(display, focusIndex);
    }

    /** 把收藏条目映射为 Hero 卡片条目：名称/海报 + 站点名（作为 Hero meta 最后一项展示）。 */
    private Vod toVod(Keep item) {
        Vod vod = new Vod();
        vod.setId(item.getKey());
        vod.setName(item.getVodName());
        vod.setPic(item.getVodPic());
        vod.setArea(item.getSiteName());
        return vod;
    }

    private void openItem(Keep item) {
        Config config = Config.find(item.getCid());
        if (config == null) {
            ActivityLauncher.startWithKeyword(this, "com.fongmi.android.tv.ui.activity.CollectActivity", item.getVodName());
        } else if (item.getCid() != VodConfig.getCid()) {
            loadConfig(config, item);
        } else if (!DetailRoute.openKeep(this, item)) {
            ActivityLauncher.startVod(this, "com.fongmi.android.tv.ui.activity.VideoActivity", item);
        }
    }

    private void loadConfig(Config config, Keep item) {
        mHost.showContent();
        VodConfig.load(config, new Callback() {
            @Override
            public void success() {
                if (!DetailRoute.openKeep(getActivity(), item))
                    ActivityLauncher.startVod(getActivity(), "com.fongmi.android.tv.ui.activity.VideoActivity", item);
            }

            @Override
            public void error(String msg) {
                Notify.show(msg);
                mHost.showError(R.string.error_config_load, msg, R.string.error_retry,
                        view -> loadConfig(config, item));
            }
        });
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onRefreshEvent(RefreshEvent event) {
        if (event.getType() == RefreshEvent.Type.KEEP) reload(-1);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (mHost != null && mHost.handleKeyEvent(event)) return true;
        return super.dispatchKeyEvent(event);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        if (mHost != null && mHost.handleTouchEvent(event)) return true;
        return super.dispatchTouchEvent(event);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (mHost != null) mHost.onResume();
    }

    @Override
    protected void onPause() {
        if (mHost != null) mHost.onPause();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (mHost != null) mHost.onDestroy();
        super.onDestroy();
    }

    @Override
    protected void onBackInvoked() {
        if (mDeleteMode) {
            setDeleteMode(false);
            mHost.restoreCardFocus();
            return;
        }
        super.onBackInvoked();
    }
}
