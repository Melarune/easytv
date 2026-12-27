package com.fongmi.android.tv.ui.activity;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.ActivityVpmPageBinding;
import com.fongmi.android.tv.ui.base.BaseActivity;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.vpm.VpmHost;
import com.fongmi.android.tv.vpm.VpmLoadedModule;
import com.fongmi.android.tv.vpm.VpmPageSession;
import com.fongmi.vodplus.module.ExternalResult;
import com.fongmi.vodplus.module.ModulePage;
import com.fongmi.vodplus.module.PageProvider;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

/**
 * VPM 模块独立页面容器。二级页默认不建工具栏，先查 showHostToolbar 与 edgeToEdge
 * 再创建视图；安全区变化报告给页面，返回/隐藏时恢复宿主系统栏。
 * 页面栈：openPage 压栈新会话，系统返回先问页面 onBack，再弹栈，最后退出。
 */
public class VpmPageActivity extends BaseActivity implements VpmPageSession.Container {

    private static final int REQUEST_PERMISSIONS = 0x5650;

    private final Deque<VpmPageSession> mStack = new ArrayDeque<>();
    private Consumer<ExternalResult> mLaunchCallback;
    private Consumer<Map<String, Boolean>> mPermissionCallback;
    private final ActivityResultLauncher<Intent> mLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(),
                    result -> {
                        Consumer<ExternalResult> callback = mLaunchCallback;
                        mLaunchCallback = null;
                        if (callback != null) callback.accept(
                                new ExternalResult(result.getResultCode(), result.getData()));
                    });

    private ActivityVpmPageBinding mBinding;
    private VpmLoadedModule mLoaded;
    private String mModuleId = "";
    private Bundle mSavedPageState;
    private Insets mWindowInsets = Insets.NONE;
    private int mOriginalStatusColor;
    private int mOriginalNavColor;
    private int mOriginalSystemUi;
    private boolean mBarsCaptured;

    public static void start(Activity activity, String moduleId, String route, String instanceId) {
        Intent intent = new Intent(activity, VpmPageActivity.class);
        intent.putExtra("moduleId", moduleId);
        intent.putExtra("route", route == null ? "" : route);
        intent.putExtra("instanceId", instanceId == null ? "" : instanceId);
        activity.startActivity(intent);
    }

    @Override
    protected ViewBinding getBinding() {
        return mBinding = ActivityVpmPageBinding.inflate(getLayoutInflater());
    }

    @Override
    protected boolean customWall() {
        return false;
    }

    @Override
    protected void initView(Bundle savedInstanceState) {
        if (!VpmHost.isInitialized()) VpmHost.init(this);
        captureSystemBars();
        mModuleId = getIntent().getStringExtra("moduleId");
        if (mModuleId == null) mModuleId = "";
        String route = getIntent().getStringExtra("route");
        String instanceId = getIntent().getStringExtra("instanceId");
        if (savedInstanceState != null) mSavedPageState = savedInstanceState.getBundle("vpmPage");
        mBinding.backButton.setOnClickListener(view -> popPage());
        ViewCompat.setOnApplyWindowInsetsListener(mBinding.root, (view, windowInsets) -> {
            mWindowInsets = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout()
                    | WindowInsetsCompat.Type.ime());
            applyInsets();
            return windowInsets;
        });
        ViewCompat.requestApplyInsets(mBinding.root);
        showLoading();
        VpmHost.loadForPage(mModuleId, new VpmHost.Callback<>() {
            @Override public void onSuccess(VpmLoadedModule loaded) {
                if (isFinishing() || isDestroyed()) return;
                mLoaded = loaded;
                String target = route == null ? "" : route;
                if (target.isEmpty()) target = defaultRoute(loaded);
                pushPage(target, instanceId == null ? "" : instanceId, true);
            }

            @Override public void onFailure(Throwable error) {
                if (isFinishing() || isDestroyed()) return;
                String message = error.getMessage();
                Notify.show(getString(R.string.vpm_open_failed,
                        message == null ? error.getClass().getSimpleName() : message));
                finish();
            }
        });
    }

    /** 点击模块卡片进入 settingsRoute；无页面提供者时回退 desktopRoute。 */
    private String defaultRoute(VpmLoadedModule loaded) {
        PageProvider provider = loaded.entry.pages();
        if (provider != null) {
            String settings = provider.settingsRoute();
            if (settings != null && !settings.isEmpty()) return settings;
        }
        String desktop = loaded.record.manifest.desktopRoute;
        return desktop == null ? "" : desktop;
    }

    private void showLoading() {
        TextView loading = new TextView(this);
        loading.setText(R.string.vpm_loading);
        loading.setTextSize(16);
        loading.setGravity(android.view.Gravity.CENTER);
        mBinding.pageContainer.removeAllViews();
        mBinding.pageContainer.addView(loading, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void pushPage(String route, String instanceId, boolean root) {
        VpmPageSession session = new VpmPageSession(this, mLoaded, route, instanceId);
        if (root) {
            String selection = getIntent().getStringExtra("selection");
            if (selection != null && !selection.isEmpty()) {
                try {
                    session.setSelection(new org.json.JSONObject(selection));
                } catch (Exception ignored) {
                }
            }
            var content = com.fongmi.android.tv.vpm.VpmContent.fromIntent(this, getIntent(), () -> {
                com.fongmi.android.tv.vpm.VpmContent.openOriginalDetail(this,
                        getIntent().getStringExtra("contentSite"),
                        getIntent().getStringExtra("contentId"),
                        getIntent().getStringExtra("contentTitle"),
                        getIntent().getStringExtra("contentPoster"));
                finish();
            });
            if (content != null) session.setContentHost(content);
        }
        View view;
        try {
            view = session.createView(root ? mSavedPageState : null);
            if (view == null && root) {
                // settingsRoute 无页面时再试 desktopRoute（如仅声明桌面入口的模块）。
                String desktop = mLoaded.record.manifest.desktopRoute;
                if (!desktop.isEmpty() && !desktop.equals(route)) {
                    session.destroy();
                    pushPage(desktop, instanceId, true);
                    return;
                }
            }
        } catch (RuntimeException | LinkageError e) {
            session.destroy();
            Notify.show(getString(R.string.vpm_open_failed, e.getClass().getSimpleName()));
            if (root) finish();
            return;
        }
        if (view == null) {
            session.destroy();
            Notify.show(R.string.vpm_no_page);
            if (root) finish();
            return;
        }
        VpmPageSession current = mStack.peek();
        if (current != null) current.setVisible(false);
        mStack.push(session);
        mBinding.pageContainer.removeAllViews();
        if (view.getParent() instanceof ViewGroup parent) parent.removeView(view);
        mBinding.pageContainer.addView(view, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        updateToolbar(session);
        applyInsets();
        if (hasWindowFocus()) session.setVisible(true);
    }

    private void updateToolbar(VpmPageSession session) {
        ModulePage page = session.page();
        boolean show = page != null && page.showHostToolbar();
        mBinding.toolbarRow.setVisibility(show ? View.VISIBLE : View.GONE);
        mBinding.toolbarActions.removeAllViews();
        if (show) {
            String title = page.title();
            if (title == null || title.isEmpty()) title = mLoaded.record.manifest.name;
            mBinding.pageTitle.setText(title);
        }
    }

    /**
     * 普通页由宿主消化安全区（根布局 padding）并向页面报告零；
     * edgeToEdge 页内容铺满，剩余安全区报告给页面自行避让，工具栏消化顶部。
     */
    private void applyInsets() {
        VpmPageSession session = mStack.peek();
        ModulePage page = session == null ? null : session.page();
        boolean edge = page != null && page.edgeToEdge();
        if (edge) {
            mBinding.root.setPadding(0, 0, 0, 0);
            int top = mWindowInsets.top;
            if (mBinding.toolbarRow.getVisibility() == View.VISIBLE) top = 0;
            session.reportSafeInsets(new Rect(
                    mWindowInsets.left, top, mWindowInsets.right, mWindowInsets.bottom));
        } else {
            mBinding.root.setPadding(mWindowInsets.left, mWindowInsets.top,
                    mWindowInsets.right, mWindowInsets.bottom);
            if (session != null) session.reportSafeInsets(new Rect());
        }
    }

    private void handleBack() {
        VpmPageSession session = mStack.peek();
        if (session != null && session.handleBack()) return;
        popPage();
    }

    private void popPage() {
        VpmPageSession session = mStack.poll();
        if (session != null) session.destroy();
        restoreSystemBars();
        VpmPageSession previous = mStack.peek();
        if (previous == null) {
            finish();
            return;
        }
        // 弹栈后重建上一页视图会丢失 WebView 等状态；阶段1保存其 View 实例直接复用。
        // 上一页 View 在压栈时被移出容器，这里从会话持有的页面重新挂载原视图。
        View view = previous.detachView();
        mBinding.pageContainer.removeAllViews();
        if (view != null) {
            if (view.getParent() instanceof ViewGroup parent) parent.removeView(view);
            mBinding.pageContainer.addView(view, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        updateToolbar(previous);
        applyInsets();
        previous.setVisible(true);
    }

    @Override
    protected void onBackInvoked() {
        handleBack();
    }

    @Override
    protected void onResume() {
        super.onResume();
        VpmPageSession session = mStack.peek();
        if (session != null) session.setVisible(true);
    }

    @Override
    protected void onPause() {
        VpmPageSession session = mStack.peek();
        if (session != null) session.setVisible(false);
        restoreSystemBars();
        super.onPause();
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        VpmPageSession session = mStack.peek();
        if (session != null) {
            Bundle pageState = new Bundle();
            session.saveState(pageState);
            outState.putBundle("vpmPage", pageState);
        }
        super.onSaveInstanceState(outState);
    }

    @Override
    protected void onDestroy() {
        while (!mStack.isEmpty()) mStack.poll().destroy();
        restoreSystemBars();
        super.onDestroy();
    }

    // ---- Container ----

    @Override public Activity activity() { return this; }

    @Override public void openPage(String route, String instanceId) {
        if (mLoaded == null || isFinishing() || isDestroyed()) return;
        pushPage(route == null ? "" : route, instanceId == null ? "" : instanceId, false);
    }

    @Override public void back() {
        // host.back() 是页面主动退出，直接弹栈，不再回调 onBack。
        if (!isFinishing() && !isDestroyed()) popPage();
    }

    @Override public boolean setToolbarActions(View actions) {
        if (mBinding.toolbarRow.getVisibility() != View.VISIBLE) return false;
        if (actions.getParent() instanceof ViewGroup parent) parent.removeView(actions);
        mBinding.toolbarActions.removeAllViews();
        mBinding.toolbarActions.addView(actions);
        return true;
    }

    @Override public boolean systemBars(int status, int navigation, boolean darkIcons) {
        Window window = getWindow();
        if (window == null) return false;
        window.setStatusBarColor(status);
        window.setNavigationBarColor(navigation);
        View decor = window.getDecorView();
        int flags = decor.getSystemUiVisibility();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags = darkIcons
                    ? flags | View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                    : flags & ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            flags = darkIcons
                    ? flags | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
                    : flags & ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        }
        decor.setSystemUiVisibility(flags);
        return true;
    }

    @Override public void launch(Intent intent, Consumer<ExternalResult> result) {
        mLaunchCallback = result;
        try {
            mLauncher.launch(intent);
        } catch (RuntimeException e) {
            mLaunchCallback = null;
            result.accept(new ExternalResult(Activity.RESULT_CANCELED, null));
        }
    }

    @Override public void permissions(String[] names, Consumer<Map<String, Boolean>> result) {
        Map<String, Boolean> granted = new HashMap<>();
        boolean needRequest = false;
        for (String name : names) {
            boolean ok = ContextCompat.checkSelfPermission(this, name)
                    == PackageManager.PERMISSION_GRANTED;
            granted.put(name, ok);
            if (!ok) needRequest = true;
        }
        if (!needRequest) {
            result.accept(granted);
            return;
        }
        mPermissionCallback = result;
        ActivityCompat.requestPermissions(this, names, REQUEST_PERMISSIONS);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
                                           @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQUEST_PERMISSIONS || mPermissionCallback == null) return;
        Map<String, Boolean> granted = new HashMap<>();
        for (int i = 0; i < permissions.length; i++) {
            granted.put(permissions[i], i < grantResults.length
                    && grantResults[i] == PackageManager.PERMISSION_GRANTED);
        }
        Consumer<Map<String, Boolean>> callback = mPermissionCallback;
        mPermissionCallback = null;
        callback.accept(granted);
    }

    private void captureSystemBars() {
        Window window = getWindow();
        if (window == null) return;
        mOriginalStatusColor = window.getStatusBarColor();
        mOriginalNavColor = window.getNavigationBarColor();
        mOriginalSystemUi = window.getDecorView().getSystemUiVisibility();
        mBarsCaptured = true;
    }

    private void restoreSystemBars() {
        if (!mBarsCaptured) return;
        Window window = getWindow();
        if (window == null) return;
        window.setStatusBarColor(mOriginalStatusColor);
        window.setNavigationBarColor(mOriginalNavColor);
        window.getDecorView().setSystemUiVisibility(mOriginalSystemUi);
    }
}
