package com.fongmi.android.tv.ui.helper;

import android.content.pm.PackageManager;
import android.text.TextUtils;

import androidx.fragment.app.FragmentActivity;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.bean.Config;
import com.fongmi.android.tv.device.DeviceModePolicy;
import com.fongmi.android.tv.impl.Callback;
import com.fongmi.android.tv.theme.WebHtvAlertDialogBuilder;
import com.fongmi.android.tv.ui.dialog.phone.RestoreDialogPhone;
import com.fongmi.android.tv.ui.dialog.tv.RestoreDialogTv;
import com.fongmi.android.tv.utils.Notify;
import com.fongmi.android.tv.utils.PermissionUtil;
import com.github.catvod.utils.Prefers;

/** 旧包名 WebHTV 迁移引导：无配置且旧包已安装时只提示一次，按钮直达备份恢复。 */
public final class LegacyMigrationGuide {

    private static final String KEY_PROMPTED = "legacy_migration_prompted";

    private LegacyMigrationGuide() {
    }

    public static void check(FragmentActivity activity) {
        try {
            if (activity.isFinishing() || activity.isDestroyed() || Prefers.getBoolean(KEY_PROMPTED)) return;
            // 延迟调用时 Activity 可能已切后台，未 resumed 时 show() 会抛 BadTokenException；
            // 本次不标记已提示，下次进首页再查。
            if (!activity.getLifecycle().getCurrentState()
                    .isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) return;
            if (!TextUtils.isEmpty(Config.vod().getUrl())) return; // 已有配置（含已迁移）不再打扰
            try { // targetSdk 28 不受 Android 11 包可见性过滤，无需 <queries>（清单注释亦禁止）
                activity.getPackageManager().getPackageInfo("com.silent.android.webhtv", 0);
            } catch (PackageManager.NameNotFoundException e) {
                return;
            }
            Prefers.put(KEY_PROMPTED, true);
            new WebHtvAlertDialogBuilder(activity)
                    .setTitle(R.string.legacy_migration_title)
                    .setMessage(R.string.legacy_migration_message)
                    .setNegativeButton(R.string.dialog_negative, null)
                    .setPositiveButton(R.string.legacy_migration_restore, (dialog, which) -> restore(activity))
                    .show();
        } catch (Throwable e) {
            // 迁移引导是可选功能，任何异常都不能让首页闪退。
            com.github.catvod.crawler.SpiderDebug.log("startup", "legacy migration check failed: %s", e.toString());
        }
    }

    private static void restore(FragmentActivity activity) {
        PermissionUtil.requestFile(activity, granted -> {
            if (!granted) {
                Notify.show(R.string.backup_permission_denied);
                return;
            }
            Callback callback = new Callback() {
                @Override public void success() { Notify.show(R.string.restore_success); }
                @Override public void error() { Notify.show(R.string.restore_fail); }
            };
            if (DeviceModePolicy.current().isTv()) RestoreDialogTv.create().callback(callback).show(activity);
            else RestoreDialogPhone.create().show(activity, callback);
        });
    }
}
