/* 长按菜单：模块 menus 声明加入影片长按，selection 只传展示标识。 */
package com.fongmi.android.tv.vpm;

import android.app.Activity;
import android.content.Intent;

import com.fongmi.android.tv.bean.Vod;
import com.fongmi.android.tv.theme.WebHtvAlertDialogBuilder;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

public final class VpmMenus {

    private VpmMenus() {
    }

    public record Entry(String moduleId, String title, String route) {
    }

    public static List<Entry> entries(String position) {
        List<Entry> out = new ArrayList<>();
        for (VpmRegistry.Record record : VpmHost.snapshot()) {
            if (!record.enabled) continue;
            for (VpmManifest.MenuDecl menu : record.manifest.menus) {
                if (menu.position().equals(position))
                    out.add(new Entry(record.id(), menu.title(), menu.route()));
            }
        }
        return out;
    }

    /** 有模块菜单时弹选择并返回 true；无则返回 false 保留原始长按行为。 */
    public static boolean show(Activity activity, String position, String siteKey, Vod vod) {
        if (activity == null || vod == null || vod.isFolder() || vod.isAction()) return false;
        List<Entry> entries = entries(position);
        if (entries.isEmpty()) return false;
        String[] titles = entries.stream().map(Entry::title).toArray(String[]::new);
        new WebHtvAlertDialogBuilder(activity)
                .setTitle(vod.getName())
                .setItems(titles, (dialog, which) -> {
                    Entry entry = entries.get(which);
                    Intent intent = new Intent();
                    intent.setClassName(activity,
                            "com.fongmi.android.tv.ui.activity.VpmPageActivity");
                    intent.putExtra("moduleId", entry.moduleId());
                    intent.putExtra("route", entry.route());
                    intent.putExtra("instanceId", vod.getId());
                    try {
                        JSONObject selection = new JSONObject()
                                .put("site", siteKey == null ? "" : siteKey)
                                .put("id", vod.getId())
                                .put("title", vod.getName())
                                .put("year", vod.getYear())
                                .put("poster", vod.getPic());
                        intent.putExtra("selection", selection.toString());
                    } catch (Exception ignored) {
                    }
                    activity.startActivity(intent);
                })
                .show();
        return true;
    }
}
