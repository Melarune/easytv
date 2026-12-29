package com.fongmi.android.tv.ui.custom;

import android.animation.ValueAnimator;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.LinearInterpolator;
import android.widget.TextView;

import androidx.annotation.NonNull;

import com.fongmi.android.tv.utils.ResUtil;

/**
 * 卡片标题的焦点滚动：只有处于焦点且文本超出可视宽度时才启动，先向左滚到末尾，停顿后再向右滚回开头，
 * 循环往返以展示完整剧名；失焦/复用/解绑时立刻停止并恢复居中或开头位置。
 *
 * <p>布局要求：TextView 放在一个固定可视宽度、裁剪子 View 的容器里（如 FrameLayout），
 * 文本不省略、单行，宽度由本类按完整文本宽度设置，通过 translationX 平移文本实现滚动。
 */
public class FocusTextScroller {

    private static final long MIN_MOVE_MS = 900L;
    private static final long MAX_MOVE_MS = 6500L;
    private static final long PAUSE_MS = 650L;
    private static final int SPEED_DP_PER_SEC = 60;

    private final View container;
    private final TextView view;
    private final Runnable starter = this::startIfNeeded;
    private ValueAnimator animator;
    private boolean focused;

    public FocusTextScroller(@NonNull View container, @NonNull TextView view) {
        this.container = container;
        this.view = view;
    }

    /** 绑定标题：按完整文本设置 TextView 宽度（不省略），未聚焦时居中（放得下）或从开头显示（放不下）。 */
    public void bind(CharSequence text) {
        reset();
        view.setText(text);
        int desired = 1;
        if (!TextUtils.isEmpty(text)) {
            desired = (int) Math.ceil(view.getPaint().measureText(text, 0, text.length()))
                    + view.getPaddingLeft() + view.getPaddingRight();
        }
        ViewGroup.LayoutParams lp = view.getLayoutParams();
        if (lp != null && lp.width != desired) {
            lp.width = desired;
            view.setLayoutParams(lp);
        }
        view.post(this::applyStaticPosition);
    }

    /** 焦点变化时调用；聚焦时等布局完成后测量并启动，失焦立即复位。 */
    public void setFocused(boolean focused) {
        this.focused = focused;
        stop();
        if (focused) view.post(starter);
        else view.post(this::applyStaticPosition);
    }

    /** 复用时清掉焦点状态与动画并恢复初始位置。 */
    public void reset() {
        focused = false;
        stop();
        view.post(this::applyStaticPosition);
    }

    private void stop() {
        view.removeCallbacks(starter);
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
    }

    private void applyStaticPosition() {
        if (focused) return;
        int boxWidth = container.getWidth();
        int textWidth = view.getWidth();
        view.setTranslationX(textWidth > 0 && boxWidth > 0 && textWidth <= boxWidth ? (boxWidth - textWidth) / 2f : 0f);
    }

    private void startIfNeeded() {
        if (!focused || !view.isAttachedToWindow()) return;
        int boxWidth = container.getWidth();
        int textWidth = view.getWidth();
        if (boxWidth <= 0 || textWidth <= 0) {
            view.postDelayed(starter, 50);
            return;
        }
        int range = textWidth - boxWidth;
        if (range <= 0) {
            // 放得下：保持居中，不需要滚动
            view.setTranslationX((boxWidth - textWidth) / 2f);
            return;
        }
        long moveMs = range * 1000L / Math.max(1, ResUtil.dp2px(SPEED_DP_PER_SEC));
        moveMs = Math.max(MIN_MOVE_MS, Math.min(MAX_MOVE_MS, moveMs));
        long total = moveMs * 2 + PAUSE_MS * 2;
        final float forwardEnd = moveMs / (float) total;
        final float forwardHoldEnd = (moveMs + PAUSE_MS) / (float) total;
        final float backEnd = (moveMs * 2 + PAUSE_MS) / (float) total;
        final float max = range;
        animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(total);
        animator.setRepeatCount(ValueAnimator.INFINITE);
        animator.setInterpolator(new LinearInterpolator());
        animator.addUpdateListener(a -> {
            float f = a.getAnimatedFraction();
            float x;
            if (f < forwardEnd) x = -max * (f / forwardEnd);
            else if (f < forwardHoldEnd) x = -max;
            else if (f < backEnd) x = -max * (1f - (f - forwardHoldEnd) / (backEnd - forwardHoldEnd));
            else x = 0f;
            view.setTranslationX(x);
        });
        animator.start();
    }
}
