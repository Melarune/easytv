package com.fongmi.android.tv.ui.activity;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.fongmi.android.tv.device.DeviceModePolicy;
import com.fongmi.android.tv.utils.Util;

/**
 * 首页。设备形态在运行期决定，编译期不再分 flavour。
 *
 * <p><b>为什么是这个形状。</b>4.6-c6 要删掉 {@code mode} flavor 维度，但首页的 TV 与触屏两套实现
 * 早已分叉：方法共享率仅 12.4%（143 个 TV 方法 / 51 个触屏方法，同名同体只有 4 个），接口集合
 * 也几乎不重叠。合并类体等于把 2,300 行重写成一份新的混合实现，风险与收益不成比例。
 *
 * <p>所以两套实现原样保留、各自改名迁入 {@code main}（{@link HomeActivityTv} /
 * {@link HomeActivityPhone}），本类只做一件事：把启动 Intent 转发给当前设备形态对应的实现。
 *
 * <p><b>为什么不能直接继承其中一侧。</b>{@code HomeActivity} 是 Manifest 组件（main 清单
 * 声明 {@code .ui.activity.HomeActivity}，也被 {@code activity-alias} 的 {@code targetActivity} 指向），
 * 类名和 FQN 都不能变，所以它必须存在于 {@code main} 且是具体类。
 *
 * <p><b>为什么继承 {@code AppCompatActivity} 而不是 {@code BaseActivity}。</b>本类不渲染任何界面：
 * {@code BaseActivity} 的 {@code attachBaseContext} 会做语言/显示包装、{@code onCreate} 会绑主题、
 * 注册事件订阅并调用 {@code initView}，这些副作用对一次纯转发的 Activity 全是浪费，而且会让
 * 主题绑定作用在一个马上被 {@code finish()} 的实例上。转发目标自己继承 {@code BaseActivity}，
 * 该做的初始化一步不少。
 */
public class HomeActivity extends AppCompatActivity {

    /**
     * 首页底部导航的初始下标。触屏实现在自己的 Intent 里读它，而 {@code LiveActivity} 等
     * 调用方写的是 {@code HomeActivity.EXTRA_NAV_POSITION}，所以壳类必须原样暴露同一个常量值，
     * 否则转发时会丢掉「打开首页并定位到某个 tab」的语义。
     */
    public static final String EXTRA_NAV_POSITION = "nav_position";

    /** 目标实现类名以字符串给出：两侧实现都在同一 APK 里，但只有一侧与当前设备匹配。 */
    private static final String TV_IMPL = "com.fongmi.android.tv.ui.activity.HomeActivityTv";
    private static final String PHONE_IMPL = "com.fongmi.android.tv.ui.activity.HomeActivityPhone";

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        dispatchToImpl();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        dispatchToImpl();
    }

    /**
     * 把当前 Intent 转交给真实实现后结束自己。
     *
     * <p>转发后立即 {@code finish()}，原实例不复用，因此不会出现「壳类与实现类同时存活」的
     * 双实例；两套实现各自拿到完整 Intent，行为与原先「直接启动那一侧的 HomeActivity」等价。
     *
     * <p>必须剥掉 {@code FLAG_ACTIVITY_RESET_TASK_IF_NEEDED}，否则桌面图标冷启动会闪回桌面
     * ——原因与取舍见 {@link Util#stripResetTaskFlag}。
     */
    private void dispatchToImpl() {
        Intent intent = new Intent(getIntent()).setClassName(this, implClassName());
        // 桌面图标/外部入口带 NEW_TASK 进壳：栈里只有真身、没有壳，转发时若不补
        // CLEAR_TOP|SINGLE_TOP，真身 singleTop 只在栈顶复用，深层页面点图标会再叠一个
        // 首页（P2-10）。补上后命中既有真身走 onNewIntent（两侧都处理 VIEW/SEND/SEARCH/
        // nav_position）；冷启动栈为空时 CLEAR_TOP 无副作用。RESET_TASK 仍须剥掉（R4）。
        if ((intent.getFlags() & Intent.FLAG_ACTIVITY_NEW_TASK) != 0) {
            intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        }
        startActivity(Util.stripResetTaskFlag(intent));
        finish();
    }

    private static String implClassName() {
        return DeviceModePolicy.current().isTv() ? TV_IMPL : PHONE_IMPL;
    }

    /**
     * 回首页统一入口（P1-5）：Intent 必须直发真身，CLEAR_TOP 才能命中栈里的首页实例；
     * 发给壳时组件名永不入栈，CLEAR_TOP 落空、每次再叠一个新首页。
     */
    public static void goHome(Activity activity) {
        activity.startActivity(homeIntent(activity,
                Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP
                        | Intent.FLAG_ACTIVITY_SINGLE_TOP));
    }

    /** 回首页并定位底部导航（手机直播页切换 tab 用）。 */
    public static void goHome(Activity activity, int navPosition) {
        activity.startActivity(homeIntent(activity,
                Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(EXTRA_NAV_POSITION, navPosition));
    }

    private static Intent homeIntent(Context context, int flags) {
        return new Intent().setClassName(context, implClassName()).addFlags(flags);
    }
}
