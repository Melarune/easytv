package com.fongmi.android.tv.ui.adapter.tv;

import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.fongmi.android.tv.R;
import com.fongmi.android.tv.bean.Class;
import com.fongmi.android.tv.databinding.AdapterTypeTvBinding;

import java.util.ArrayList;
import java.util.List;

public class TypeAdapterTv extends RecyclerView.Adapter<TypeAdapterTv.ViewHolder> {

    private final OnClickListener mListener;
    private final List<Class> mItems;

    public TypeAdapterTv(OnClickListener listener) {
        mListener = listener;
        mItems = new ArrayList<>();
    }

    public void addAll(List<Class> items) {
        mItems.clear();
        mItems.addAll(items);
        notifyDataSetChanged();
    }

    public Class get(int position) {
        return mItems.get(position);
    }

    public int indexOf(Class item) {
        return mItems.indexOf(item);
    }

    @Override
    public int getItemCount() {
        return mItems.size();
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new ViewHolder(AdapterTypeTvBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        Class item = mItems.get(position);
        holder.binding.text.setText(item.getTypeName());
        holder.binding.getRoot().setSelected(item.isSelected());
        holder.binding.getRoot().setNextFocusUpId(R.id.title);
        holder.binding.getRoot().setNextFocusDownId(R.id.recycler);
        // 对齐 CatTV：首页分类胶囊只显示文字与选中态，不附加筛选箭头。
        holder.binding.text.setCompoundDrawablesWithIntrinsicBounds(0, 0, 0, 0);
        holder.binding.text.setListener(() -> mListener.onRefresh(item));
        holder.binding.text.setLongPressListener(() -> mListener.onLongPress(item));
        holder.binding.getRoot().setOnClickListener(v -> mListener.onItemClick(item));
    }

    public interface OnClickListener {

        void onItemClick(Class item);

        void onRefresh(Class item);

        void onLongPress(Class item);
    }

    public static class ViewHolder extends RecyclerView.ViewHolder {

        private final AdapterTypeTvBinding binding;

        ViewHolder(@NonNull AdapterTypeTvBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }
    }
}
