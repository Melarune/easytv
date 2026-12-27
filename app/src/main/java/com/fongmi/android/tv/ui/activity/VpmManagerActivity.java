package com.fongmi.android.tv.ui.activity;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.activity.result.ActivityResult;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.viewbinding.ViewBinding;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.ActivityVpmManagerBinding;
import com.fongmi.android.tv.theme.WebHtvAlertDialogBuilder;
import com.fongmi.android.tv.ui.base.BaseActivity;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.Util;
import com.fongmi.android.tv.vpm.VpmHost;
import com.fongmi.android.tv.vpm.VpmInstaller;
import com.fongmi.android.tv.vpm.VpmManifest;
import com.fongmi.android.tv.vpm.VpmRegistry;
import com.fongmi.vodplus.module.ModuleEntry;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.textview.MaterialTextView;

import java.io.InputStream;
import java.util.List;

/**
 * 扩展模块（VPM）管理页：选 .vpm 安装、信任确认、列表、启停、卸载、打开独立页面。
 * 与既有 JS 插件体系（PluginManagerActivity）完全独立，互不影响。
 * TV 与手机共用同一 Activity，形态差异只在安全区与焦点上（单包化约定）。
 */
public class VpmManagerActivity extends BaseActivity {

    private final ActivityResultLauncher<Intent> mPicker =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(),
                    this::onPicked);

    private ActivityVpmManagerBinding mBinding;
    private boolean mBusy;

    public static void start(Activity activity) {
        activity.startActivity(new Intent(activity, VpmManagerActivity.class));
    }

    @Override
    protected ViewBinding getBinding() {
        return mBinding = ActivityVpmManagerBinding.inflate(getLayoutInflater());
    }

    @Override
    protected void initView(Bundle savedInstanceState) {
        if (!VpmHost.isInitialized()) VpmHost.init(this);
        if (Util.isMobile()) {
            View root = mBinding.getRoot();
            int left = root.getPaddingLeft();
            int top = root.getPaddingTop();
            int right = root.getPaddingRight();
            int bottom = root.getPaddingBottom();
            ViewCompat.setOnApplyWindowInsetsListener(root, (view, windowInsets) -> {
                Insets bars = windowInsets.getInsets(
                        WindowInsetsCompat.Type.systemBars()
                                | WindowInsetsCompat.Type.displayCutout());
                view.setPadding(left + bars.left, top + bars.top,
                        right + bars.right, bottom + bars.bottom);
                return windowInsets;
            });
            ViewCompat.requestApplyInsets(root);
        }
        mBinding.toolbar.setNavigationOnClickListener(view -> finish());
        mBinding.sdkInfo.setText(getString(R.string.vpm_sdk_info,
                ModuleEntry.MIN_SUPPORTED_VERSION, ModuleEntry.API_VERSION,
                VpmHost.processAbi()));
        refresh();
    }

    @Override
    protected void initEvent() {
        mBinding.installModule.setOnClickListener(view -> pickModule());
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    private void pickModule() {
        if (mBusy) return;
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.setType("*/*");
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.putExtra(Intent.EXTRA_MIME_TYPES,
                new String[]{"application/octet-stream", "application/zip", "*/*"});
        try {
            mPicker.launch(intent);
        } catch (ActivityNotFoundException e) {
            // 部分 TV 无系统文件选择器，回退内置文件页（回传 file:// Uri，同样走取流安装）。
            mPicker.launch(new Intent(this, FileActivity.class));
        }
    }

    private void onPicked(ActivityResult result) {
        if (result.getResultCode() != RESULT_OK || result.getData() == null) return;
        Uri uri = result.getData().getData();
        if (uri == null) {
            Notify.show(R.string.vpm_pick_failed);
            return;
        }
        InputStream input;
        try {
            input = getContentResolver().openInputStream(uri);
        } catch (Exception e) {
            Notify.show(R.string.vpm_pick_failed);
            return;
        }
        if (input == null) {
            Notify.show(R.string.vpm_pick_failed);
            return;
        }
        setBusy(true);
        VpmHost.prepareInstall(input, new VpmHost.Callback<>() {
            @Override public void onSuccess(VpmInstaller.Prepared prepared) {
                setBusy(false);
                confirmInstall(prepared);
            }

            @Override public void onFailure(Throwable error) {
                setBusy(false);
                showError(error);
            }
        });
    }

    /** 首次安装展示名称/版本/能力/发布者指纹并经用户信任；更新展示版本变化。 */
    private void confirmInstall(VpmInstaller.Prepared prepared) {
        if (isFinishing() || isDestroyed()) {
            VpmHost.abortInstall(prepared);
            return;
        }
        if (prepared.sameAsInstalled()) {
            VpmHost.abortInstall(prepared);
            Notify.show(R.string.vpm_already_installed);
            return;
        }
        VpmManifest manifest = prepared.pack.manifest;
        WebHtvAlertDialogBuilder builder = new WebHtvAlertDialogBuilder(this);
        byte[] icon = prepared.pack.previewIcon();
        if (icon != null) {
            ImageView image = new ImageView(this);
            image.setImageBitmap(BitmapFactory.decodeByteArray(icon, 0, icon.length));
            int size = Math.round(64 * getResources().getDisplayMetrics().density);
            image.setLayoutParams(new ViewGroup.LayoutParams(size, size));
            builder.setView(image);
        }
        if (prepared.isUpdate()) {
            builder.setTitle(R.string.vpm_update_title);
            builder.setMessage(getString(R.string.vpm_update_message, manifest.name,
                    prepared.existing.manifest.version, manifest.version));
        } else {
            builder.setTitle(R.string.vpm_trust_title);
            builder.setMessage(getString(R.string.vpm_trust_message, manifest.name,
                    manifest.version, manifest.kind,
                    manifest.developer.isEmpty() ? "-" : manifest.developer,
                    fingerprint(prepared.pack.signer)));
        }
        builder.setPositiveButton(R.string.vpm_install, (dialog, which) -> {
            setBusy(true);
            VpmHost.commitInstall(prepared, new VpmHost.Callback<>() {
                @Override public void onSuccess(VpmRegistry.Record record) {
                    setBusy(false);
                    Notify.show(getString(R.string.vpm_install_ok, record.manifest.name));
                    refresh();
                }

                @Override public void onFailure(Throwable error) {
                    setBusy(false);
                    showError(error);
                    refresh();
                }
            });
        });
        builder.setNegativeButton(android.R.string.cancel,
                (dialog, which) -> VpmHost.abortInstall(prepared));
        builder.setOnCancelListener(dialog -> VpmHost.abortInstall(prepared));
        builder.show();
    }

    private String fingerprint(String signer) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < signer.length(); i += 4) {
            if (i > 0) out.append(' ');
            out.append(signer, i, Math.min(i + 4, signer.length()));
        }
        return out.toString();
    }

    private void refresh() {
        if (mBinding == null) return;
        List<VpmRegistry.Record> records = VpmHost.snapshot();
        ViewGroup list = mBinding.moduleList;
        list.removeAllViews();
        if (records.isEmpty()) {
            MaterialTextView empty = new MaterialTextView(this);
            empty.setText(R.string.vpm_empty);
            empty.setTextSize(16);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, dp(32), 0, dp(32));
            list.addView(empty);
            return;
        }
        for (VpmRegistry.Record record : records) list.addView(row(record));
    }

    private View row(VpmRegistry.Record record) {
        VpmManifest manifest = record.manifest;
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.selector_item);
        card.setPadding(dp(16), dp(12), dp(16), dp(12));
        LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardParams.topMargin = dp(8);
        card.setLayoutParams(cardParams);

        MaterialTextView title = new MaterialTextView(this);
        title.setText(manifest.name + "  ·  "
                + getString(record.enabled ? R.string.vpm_enabled : R.string.vpm_disabled));
        title.setTextSize(18);
        card.addView(title);

        MaterialTextView meta = new MaterialTextView(this);
        meta.setText(getString(R.string.vpm_meta, manifest.version, manifest.kind,
                manifest.sdk, manifest.abi));
        meta.setTextSize(14);
        card.addView(meta);

        MaterialTextView publisher = new MaterialTextView(this);
        String developer = manifest.developer.isEmpty() ? manifest.id : manifest.developer;
        publisher.setText(developer + " · "
                + getString(R.string.vpm_publisher, record.signer.substring(0, 12) + "…"));
        publisher.setTextSize(14);
        card.addView(publisher);

        if (!manifest.description.isEmpty()) {
            MaterialTextView description = new MaterialTextView(this);
            description.setText(manifest.description);
            description.setTextSize(14);
            card.addView(description);
        }

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setPadding(0, dp(8), 0, 0);
        MaterialButton open = button(R.string.vpm_open, record.enabled && !mBusy);
        open.setOnClickListener(view -> VpmPageActivity.start(this, record.id(), "", ""));
        MaterialButton toggle = button(
                record.enabled ? R.string.vpm_disable : R.string.vpm_enable, !mBusy);
        toggle.setOnClickListener(view -> toggleEnabled(record));
        MaterialButton uninstall = button(R.string.vpm_uninstall, !mBusy);
        uninstall.setOnClickListener(view -> confirmUninstall(record));
        actions.addView(open);
        actions.addView(toggle);
        actions.addView(uninstall);
        card.addView(actions);
        LinearLayout entries = new LinearLayout(this);
        entries.setOrientation(LinearLayout.HORIZONTAL);
        MaterialButton desktop = button(R.string.vpm_desktop,
                record.enabled && !manifest.desktopRoute.isEmpty());
        desktop.setOnClickListener(view -> {
            try {
                com.fongmi.android.tv.vpm.VpmHost.requestDesktopShortcut(this, record);
            } catch (RuntimeException e) {
                Notify.show(R.string.vpm_no_page);
            }
        });
        MaterialButton home = button(R.string.vpm_default_home,
                record.enabled && !manifest.homeRoute.isEmpty());
        home.setOnClickListener(view -> {
            boolean isDefault = record.id().equals(
                    com.fongmi.android.tv.vpm.VpmHost.defaultHomeId());
            com.fongmi.android.tv.vpm.VpmHost.setDefaultHomeId(isDefault ? "" : record.id());
            refresh();
        });
        MaterialButton tab = button(R.string.vpm_tab, record.enabled
                && (!manifest.desktopRoute.isEmpty() || !manifest.homeRoute.isEmpty()));
        tab.setOnClickListener(view -> {
            com.fongmi.android.tv.vpm.VpmHost.setTabEnabled(record.id(),
                    !com.fongmi.android.tv.vpm.VpmHost.tabEnabled(record.id()));
            refresh();
        });
        entries.addView(desktop);
        entries.addView(home);
        entries.addView(tab);
        card.addView(entries);
        return card;
    }

    private MaterialButton button(int textRes, boolean enabled) {
        MaterialButton button = new MaterialButton(this);
        button.setText(textRes);
        button.setEnabled(enabled);
        button.setFocusable(true);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        params.setMarginEnd(dp(8));
        button.setLayoutParams(params);
        return button;
    }

    private void toggleEnabled(VpmRegistry.Record record) {
        if (mBusy) return;
        setBusy(true);
        VpmHost.setEnabled(record.id(), !record.enabled, new VpmHost.Callback<>() {
            @Override public void onSuccess(Boolean enabled) {
                setBusy(false);
                refresh();
            }

            @Override public void onFailure(Throwable error) {
                setBusy(false);
                showError(error);
                refresh();
            }
        });
    }

    private void confirmUninstall(VpmRegistry.Record record) {
        new WebHtvAlertDialogBuilder(this)
                .setTitle(getString(R.string.vpm_uninstall_title, record.manifest.name))
                .setMessage(R.string.vpm_uninstall_message)
                .setPositiveButton(R.string.vpm_uninstall_delete_data,
                        (dialog, which) -> uninstall(record, true))
                .setNeutralButton(R.string.vpm_uninstall_keep_data,
                        (dialog, which) -> uninstall(record, false))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void uninstall(VpmRegistry.Record record, boolean deleteData) {
        if (mBusy) return;
        setBusy(true);
        VpmHost.uninstall(record.id(), deleteData, new VpmHost.Callback<>() {
            @Override public void onSuccess(Boolean value) {
                setBusy(false);
                Notify.show(getString(R.string.vpm_uninstall_ok, record.manifest.name));
                refresh();
            }

            @Override public void onFailure(Throwable error) {
                setBusy(false);
                showError(error);
                refresh();
            }
        });
    }

    private void setBusy(boolean busy) {
        mBusy = busy;
        if (mBinding == null) return;
        mBinding.progress.setVisibility(busy ? View.VISIBLE : View.GONE);
        mBinding.installModule.setEnabled(!busy);
    }

    private void showError(Throwable error) {
        String message = error.getMessage();
        Notify.show(getString(R.string.vpm_install_failed,
                message == null || message.isEmpty()
                        ? error.getClass().getSimpleName() : message));
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
