package com.fongmi.android.tv.ui.custom;

import android.content.Context;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.ViewConfiguration;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.leanback.widget.VerticalGridView;

/**
 * 首页卡片行容器：遥控器焦点/按键行为沿用 VerticalGridView，但触屏纵向拖动不再让卡片整体上下滑动。
 * 首页只有一条卡片行，纵向拖动原本只会把卡片拖离位置并露出空白；这里拦截纵向拖动事件并吞掉，
 * 横向滑动仍交给行内 HorizontalGridView 处理，轻点卡片也照常触发点击。
 */
public class FixedVerticalGridView extends VerticalGridView {

    private final int mTouchSlop;
    private float mDownX;
    private float mDownY;
    private boolean mBlockDrag;

    public FixedVerticalGridView(@NonNull Context context) {
        this(context, null);
    }

    public FixedVerticalGridView(@NonNull Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public FixedVerticalGridView(@NonNull Context context, @Nullable AttributeSet attrs, int defStyle) {
        super(context, attrs, defStyle);
        mTouchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                mDownX = ev.getX();
                mDownY = ev.getY();
                mBlockDrag = false;
                break;
            case MotionEvent.ACTION_MOVE:
                float dx = Math.abs(ev.getX() - mDownX);
                float dy = Math.abs(ev.getY() - mDownY);
                if (dy > mTouchSlop && dy > dx) {
                    // 判定为纵向拖动：拦截并消费，后续 move/up 不再传给网格滚动
                    mBlockDrag = true;
                    return true;
                }
                break;
            case MotionEvent.ACTION_CANCEL:
            case MotionEvent.ACTION_UP:
                mBlockDrag = false;
                break;
        }
        return super.onInterceptTouchEvent(ev);
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (mBlockDrag) {
            int action = ev.getActionMasked();
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) mBlockDrag = false;
            return true;
        }
        return super.onTouchEvent(ev);
    }
}
