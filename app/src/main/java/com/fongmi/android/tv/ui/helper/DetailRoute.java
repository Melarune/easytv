package com.fongmi.android.tv.ui.helper;

import android.app.Activity;

import com.fongmi.android.tv.bean.History;
import com.fongmi.android.tv.bean.Keep;
import com.fongmi.android.tv.device.DeviceModePolicy;
import com.fongmi.android.tv.ui.activity.DetailActivityTv;

/**
 * TV 侧点播详情入口的统一分流：所有「浏览到片名」的入口统一先进入独立详情页，
 * 点「播放」再由详情页分发回播放页；触屏侧一律返回 false，沿用原有直达播放的流程。
 *
 * <p>各入口原有的上下文（搜索词、聚合标记、wallPic、历史续播）由详情页携带并在播放时还原，
 * 避免为了换页面丢掉换源/续播语义。</p>
 */
public final class DetailRoute {

    private DetailRoute() {
    }

    public static boolean open(Activity activity, String key, String id, String name, String pic) {
        return open(activity, key, id, name, pic, null, null, null, false);
    }

    public static boolean open(Activity activity, String key, String id, String name, String pic,
                               String mark, String wallPic, String keyword, boolean collect) {
        if (activity == null || !DeviceModePolicy.current().isTv()) return false;
        DetailActivityTv.start(activity, key, id, name, pic, mark, wallPic, keyword, collect);
        return true;
    }

    public static boolean openKeep(Activity activity, Keep item) {
        if (item == null) return false;
        return open(activity, item.getSiteKey(), item.getVodId(), item.getVodName(), item.getVodPic());
    }

    public static boolean openHistory(Activity activity, History item) {
        if (activity == null || item == null || !DeviceModePolicy.current().isTv()) return false;
        DetailActivityTv.startFromHistory(activity, item);
        return true;
    }
}
