package com.fongmi.android.tv.ui.activity;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.MotionEvent;

import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.bean.History;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.databinding.ActivityTvHeroListBinding;
import com.fongmi.android.tv.event.ConfigEvent;
import com.fongmi.android.tv.event.RefreshEvent;
import com.fongmi.android.tv.setting.Setting;
import com.fongmi.android.tv.theme.WebHtvAlertDialogBuilder;
import com.fongmi.android.tv.ui.base.BaseActivity;
import com.fongmi.android.tv.ui.custom.FocusRestorer;
import com.fongmi.android.tv.ui.dialog.ViewingReportRangeDialog;
import com.fongmi.android.tv.ui.helper.DetailRoute;
import com.fongmi.android.tv.ui.helper.TvHeroListHost;

import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

import java.util.ArrayList;
import java.util.List;

/**
 * TV 历史页：复用首页 Hero 布局（剧照大图 + 标题 PNG + 简介 + 底部一排卡片）。
 *
 * <p>焦点在卡片行上切换时 Hero 联动刷新；长按卡片或按右上删除键进入删除模式
 * （按确认键删除当前卡片，返回键退出）；空闲沉底等交互由 {@link TvHeroListHost} 提供。</p>
 */
public class HistoryActivityTv extends BaseActivity {

    private ActivityTvHeroListBinding mBinding;
    private TvHeroListHost mHost;
    private final List<History> mItems = new ArrayList<>();
    private boolean mDeleteMode;

    public static void start(Activity activity) {
        activity.startActivity(new Intent(activity, HistoryActivityTv.class));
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
        mHost.setPageTitle(getString(R.string.home_history_button));
        mHost.setEmptyContent(
                R.string.history_empty_title,
                R.string.history_empty_description,
                R.string.history_empty_action,
                view -> goHome());
        mBinding.deleteButton.setOnClickListener(view -> onDelete());
        mBinding.reportButton.setOnClickListener(view -> onReport());
        reload(-1);
    }

    /** 空态主按钮：回点播首页去挑一部。与收藏页/播放页的回首页写法一致。 */
    private void goHome() {
        HomeActivity.goHome(this);
    }

    private void onReport() {
        ViewingReportRangeDialog.create(this)
                .callback(range -> ViewingReportActivity.start(this, range))
                .show();
    }

    private void onDelete() {
        if (mDeleteMode) confirmClearAll();
        else if (!mItems.isEmpty()) setDeleteMode(true);
    }

    private void confirmClearAll() {
        new WebHtvAlertDialogBuilder(this)
                .setTitle(R.string.dialog_delete_record)
                .setMessage(Setting.isGlobalHistoryEnabled() ? R.string.dialog_delete_global_history : R.string.dialog_delete_history)
                .setNegativeButton(R.string.dialog_negative, null)
                .setPositiveButton(R.string.dialog_positive, (dialog, which) -> clearAll())
                .show();
    }

    private void clearAll() {
        History.deleteForDisplay();
        setDeleteMode(false);
        reload(-1);
    }

    private void deleteAt(int position) {
        if (isFinishing() || isDestroyed()) return;
        History item = mItems.get(position);
        item.deleteDisplayItem();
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
        List<History> items = History.getForDisplay();
        mItems.clear();
        mItems.addAll(items);
        List<Vod> display = new ArrayList<>(items.size());
        for (History item : items) display.add(toVod(item));
        if (mItems.isEmpty()) setDeleteMode(false);
        mHost.setItems(display, focusIndex);
    }

    /** 把历史记录映射为 Hero 卡片条目：名称/海报/备注/年份/类型/地区 + 观看进度说明。 */
    private Vod toVod(History item) {
        Vod vod = new Vod();
        vod.setId(item.getKey());
        vod.setName(item.getVodName());
        vod.setPic(item.getVodPic());
        vod.setRemarks(item.getVodRemarks());
        vod.setYear(item.getYear());
        vod.setTypeName(item.getTypeName());
        vod.setArea(item.getArea());
        if (item.hasPlaybackTime()) vod.setContent(getString(R.string.tv_history_progress, item.getPlaybackTimeText()));
        return vod;
    }

    private void openItem(History item) {
        if (!DetailRoute.openHistory(this, item)) HistoryResumeCoordinator.open(this, item);
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onRefreshEvent(RefreshEvent event) {
        if (event.getType() == RefreshEvent.Type.HISTORY) reload(-1);
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onConfigEvent(ConfigEvent event) {
        if (event.isVod()) reload(-1);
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
