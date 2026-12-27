package com.fongmi.android.tv.ui.fragment;

import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.fongmi.android.tv.vpm.VpmHost;
import com.fongmi.android.tv.vpm.VpmLoadedModule;
import com.fongmi.android.tv.vpm.VpmPageSession;

/** 模块 Tab 嵌入首页容器：复用页面会话，显隐随 Fragment，停用时会话被宿主失效。 */
public class VpmTabFragment extends Fragment implements VpmPageSession.Container {

    private FrameLayout container;
    private VpmPageSession session;
    private String moduleId = "";
    private String route = "";

    public static VpmTabFragment newInstance(String moduleId, String route) {
        VpmTabFragment fragment = new VpmTabFragment();
        Bundle args = new Bundle();
        args.putString("moduleId", moduleId);
        args.putString("route", route);
        fragment.setArguments(args);
        return fragment;
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup parent,
                             @Nullable Bundle savedInstanceState) {
        container = new FrameLayout(requireContext());
        if (getArguments() != null) {
            moduleId = getArguments().getString("moduleId", "");
            route = getArguments().getString("route", "");
        }
        TextView loading = new TextView(requireContext());
        loading.setText("加载中…");
        loading.setGravity(android.view.Gravity.CENTER);
        container.addView(loading, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        VpmHost.loadForPage(moduleId, new VpmHost.Callback<>() {
            @Override public void onSuccess(VpmLoadedModule loaded) {
                if (!isAdded() || container == null) return;
                session = new VpmPageSession(VpmTabFragment.this, loaded, route, "");
                View view;
                try {
                    view = session.createView(null);
                } catch (RuntimeException | LinkageError e) {
                    view = null;
                }
                container.removeAllViews();
                if (view == null) {
                    TextView empty = new TextView(requireContext());
                    empty.setText("该模块没有可打开的页面");
                    empty.setGravity(android.view.Gravity.CENTER);
                    container.addView(empty);
                    return;
                }
                if (view.getParent() instanceof ViewGroup group) group.removeView(view);
                container.addView(view, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                session.setVisible(isResumed() && !isHidden());
            }

            @Override public void onFailure(Throwable error) {
                if (!isAdded() || container == null) return;
                container.removeAllViews();
                TextView empty = new TextView(requireContext());
                empty.setText("模块打开失败");
                empty.setGravity(android.view.Gravity.CENTER);
                container.addView(empty);
            }
        });
        return container;
    }

    @Override
    public void onHiddenChanged(boolean hidden) {
        super.onHiddenChanged(hidden);
        if (session != null) session.setVisible(!hidden && isResumed());
    }

    @Override
    public void onResume() {
        super.onResume();
        if (session != null) session.setVisible(!isHidden());
    }

    @Override
    public void onPause() {
        if (session != null) session.setVisible(false);
        super.onPause();
    }

    @Override
    public void onDestroyView() {
        if (session != null) session.destroy();
        session = null;
        container = null;
        super.onDestroyView();
    }

    // ---- Container ----

    @Override public android.app.Activity activity() { return requireActivity(); }

    @Override public void openPage(String route, String instanceId) {
        Intent intent = new Intent();
        intent.setClassName(requireActivity(),
                "com.fongmi.android.tv.ui.activity.VpmPageActivity");
        intent.putExtra("moduleId", moduleId);
        intent.putExtra("route", route == null ? "" : route);
        intent.putExtra("instanceId", instanceId == null ? "" : instanceId);
        startActivity(intent);
    }

    @Override public void back() {
        requireActivity().onBackPressed();
    }

    @Override public boolean setToolbarActions(View actions) { return false; }
    @Override public boolean systemBars(int status, int navigation, boolean darkIcons) {
        return false;
    }

    @Override public void launch(android.content.Intent intent,
                                 java.util.function.Consumer<com.fongmi.vodplus.module.ExternalResult> result) {
        try {
            startActivity(intent);
            result.accept(new com.fongmi.vodplus.module.ExternalResult(
                    android.app.Activity.RESULT_OK, null));
        } catch (RuntimeException e) {
            result.accept(new com.fongmi.vodplus.module.ExternalResult(
                    android.app.Activity.RESULT_CANCELED, null));
        }
    }

    @Override public void permissions(String[] names,
                                      java.util.function.Consumer<java.util.Map<String, Boolean>> result) {
        java.util.Map<String, Boolean> granted = new java.util.HashMap<>();
        for (String name : names) granted.put(name, false);
        result.accept(granted);
    }
}
