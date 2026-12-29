package com.fongmi.android.tv.ui.presenter;

import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.leanback.widget.Presenter;

import com.fongmi.android.tv.Product;
import com.fongmi.android.tv.bean.Style;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.databinding.AdapterVodListTvBinding;
import com.fongmi.android.tv.databinding.AdapterVodOvalTvBinding;
import com.fongmi.android.tv.databinding.AdapterVodRectHomeTvBinding;
import com.fongmi.android.tv.databinding.AdapterVodRectTvBinding;
import com.fongmi.android.tv.ui.base.BaseVodHolderTv;
import com.fongmi.android.tv.bean.ViewType;
import com.fongmi.android.tv.ui.holder.tv.VodListHolderTv;
import com.fongmi.android.tv.ui.holder.tv.VodOvalHolderTv;
import com.fongmi.android.tv.ui.holder.tv.VodRectHolderTv;
import com.fongmi.android.tv.ui.holder.tv.VodRectHomeHolderTv;

public class VodPresenter extends Presenter {

    private final OnClickListener listener;
    private final Style style;
    private final int[] size;
    private final boolean homeCard;
    private boolean deleteBadge;

    public VodPresenter(OnClickListener listener) {
        this(listener, Style.rect());
    }

    public VodPresenter(OnClickListener listener, Style style) {
        this(listener, style, Product.getSpec(style), false);
    }

    public VodPresenter(OnClickListener listener, Style style, int[] size) {
        this(listener, style, size, false);
    }

    /** TV 首页 Hero 卡片：横版布局 + 焦点上报，其余页面保持原样。 */
    public VodPresenter(OnClickListener listener, Style style, boolean homeCard) {
        this(listener, style, Product.getSpec(style), homeCard);
    }

    /** 指定卡片像素尺寸（用于 TV 首页对齐 CatTV 的 150×100dp 3:2 横卡）。 */
    public VodPresenter(OnClickListener listener, Style style, int[] size, boolean homeCard) {
        this.listener = listener;
        this.style = style;
        this.size = size;
        this.homeCard = homeCard;
    }

    public interface OnClickListener {

        void onItemClick(Vod item);

        boolean onLongClick(Vod item);

        /** 卡片获得遥控器焦点（仅首页 Hero 卡片上报）；默认忽略。 */
        default void onItemFocused(Vod item) {
        }
    }

    /** 删除模式：卡片图中央显示删除图标（仅 TV 收藏/历史页开启，首页保持关闭）。 */
    public void setDeleteBadge(boolean show) {
        this.deleteBadge = show;
    }

    public boolean isDeleteBadge() {
        return deleteBadge;
    }

    @NonNull
    @Override
    public Presenter.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent) {
        if (homeCard && style.getViewType() == ViewType.RECT) {
            return new VodRectHomeHolderTv(AdapterVodRectHomeTvBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false), listener, this).size(size);
        }
        return switch (style.getViewType()) {
            case ViewType.LIST -> new VodListHolderTv(AdapterVodListTvBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false), listener);
            case ViewType.OVAL -> new VodOvalHolderTv(AdapterVodOvalTvBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false), listener).size(size);
            default -> new VodRectHolderTv(AdapterVodRectTvBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false), listener).size(size);
        };
    }

    @Override
    public void onBindViewHolder(@NonNull Presenter.ViewHolder viewHolder, Object object) {
        ((BaseVodHolderTv) viewHolder).initView((Vod) object);
    }

    @Override
    public void onUnbindViewHolder(@NonNull Presenter.ViewHolder viewHolder) {
        ((BaseVodHolderTv) viewHolder).unbind();
    }
}
