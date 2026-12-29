package com.fongmi.android.tv.ui.holder.tv;

import androidx.annotation.NonNull;

import com.bumptech.glide.Glide;
import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.databinding.AdapterVodRectHomeTvBinding;
import com.fongmi.android.tv.ui.base.BaseVodHolderTv;
import com.fongmi.android.tv.ui.custom.FocusTextScroller;
import com.fongmi.android.tv.ui.presenter.VodPresenter;
import com.fongmi.android.tv.utils.ImgUtil;

/**
 * TV 首页横版卡片 holder：与 {@link VodRectHolderTv} 同逻辑，另把焦点变化上报给
 * 首页 Hero（背景/标题/简介随聚焦标题切换）。
 */
public class VodRectHomeHolderTv extends BaseVodHolderTv {

    private final VodPresenter.OnClickListener listener;
    private final VodPresenter presenter;
    private final AdapterVodRectHomeTvBinding binding;
    private final FocusTextScroller titleScroller;

    public VodRectHomeHolderTv(@NonNull AdapterVodRectHomeTvBinding binding, VodPresenter.OnClickListener listener, VodPresenter presenter) {
        super(binding.getRoot());
        this.binding = binding;
        this.listener = listener;
        this.presenter = presenter;
        this.titleScroller = new FocusTextScroller(binding.nameBox, binding.name);
    }

    public VodRectHomeHolderTv size(int[] size) {
        binding.image.getLayoutParams().height = size[1];
        binding.getRoot().getLayoutParams().width = size[0];
        return this;
    }

    @Override
    public void initView(Vod item) {
        titleScroller.bind(item.getName());
        // CatTV 式纯图卡片：图下只保留标题，不叠加年份/站点/集数角标。
        binding.site.setVisibility(android.view.View.GONE);
        binding.year.setVisibility(android.view.View.GONE);
        binding.name.setVisibility(item.getNameVisible());
        binding.remark.setVisibility(android.view.View.GONE);
        // 删除模式角标：TV 收藏/历史页由宿主打开，其它页面保持隐藏
        binding.deleteBadge.setVisibility(presenter != null && presenter.isDeleteBadge()
                ? android.view.View.VISIBLE : android.view.View.GONE);
        binding.getRoot().setOnClickListener(v -> listener.onItemClick(item));
        binding.getRoot().setOnLongClickListener(v -> listener.onLongClick(item));
        binding.getRoot().setOnFocusChangeListener((v, hasFocus) -> {
            if (hasFocus) listener.onItemFocused(item);
            titleScroller.setFocused(hasFocus);
        });
        ImgUtil.load(item.getName(), item.getPic(), binding.image);
    }

    @Override
    public void unbind() {
        titleScroller.reset();
        binding.getRoot().setOnFocusChangeListener(null);
        Glide.with(binding.image).clear(binding.image);
    }
}
