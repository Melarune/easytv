package com.fongmi.android.tv.following;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.startup.Initializer;

import java.util.Collections;
import java.util.List;

/** Replaces only WorkManager's eager initializer; all other Startup entries remain intact. */
public final class FollowingWorkInitializer implements Initializer<FollowingWorkInitializer> {
    @NonNull
    @Override
    public FollowingWorkInitializer create(@NonNull Context context) {
        try {
            FollowingWorkManager.initialize(context);
        } catch (Throwable e) {
            // Provider 阶段在 App.onCreate 之前执行，WorkManager 初始化失败
            // 只应禁用 Following 功能，绝不能拖垮整个进程启动。
            android.util.Log.w("FollowingWork", "initialize failed, following disabled", e);
        }
        return this;
    }

    @NonNull
    @Override
    public List<Class<? extends Initializer<?>>> dependencies() {
        return Collections.emptyList();
    }
}
