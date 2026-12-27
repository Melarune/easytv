/* 内部代理：模块内核在回环端口就绪后 connected(port) 接入宿主 OkHttp 代理选择器。
 * 规则名 vpm:<id> 独立增删，不改变用户既有 shell 代理规则；停用/断开即撤销。 */
package com.fongmi.android.tv.vpm;

import android.content.Context;
import android.content.SharedPreferences;

import com.fongmi.vodplus.module.ProxyHost;
import com.github.catvod.bean.Proxy;
import com.github.catvod.net.OkHttp;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class VpmProxy {

    private VpmProxy() {
    }

    static String ruleName(String moduleId) {
        return "vpm:" + moduleId;
    }

    /** 生效范围：scopes 的值是逗号分隔主机规则；为空表示全部（*），excluded 主机不走代理由选择器回退。 */
    static List<String> hostsOf(Map<String, String> scopes, Set<String> excluded) {
        Set<String> hosts = new LinkedHashSet<>();
        if (scopes != null) {
            for (String value : scopes.values()) {
                if (value == null) continue;
                for (String host : value.split(",")) {
                    String trimmed = host.trim();
                    if (!trimmed.isEmpty() && (excluded == null || !excluded.contains(trimmed)))
                        hosts.add(trimmed);
                }
            }
        }
        if (hosts.isEmpty()) hosts.add("*");
        return List.copyOf(hosts);
    }

    static void disconnect(String moduleId) {
        OkHttp.selector().remove(ruleName(moduleId));
    }

    static ProxyHost host(Context context, VpmRegistry.Record record) {
        SharedPreferences prefs = context.getSharedPreferences(
                "vpm_" + record.id() + "_proxy", Context.MODE_PRIVATE);
        return new ProxyHost() {
            @Override public int port() {
                return prefs.getInt(PORT, DEFAULT_PORT);
            }

            @Override public boolean enabled() {
                return prefs.getBoolean("enabled", false);
            }

            @Override public Map<String, String> scopes() {
                Map<String, String> out = new LinkedHashMap<>();
                String raw = prefs.getString("scopes", "");
                for (String line : raw.split("\n")) {
                    int eq = line.indexOf('=');
                    if (eq > 0) out.put(line.substring(0, eq), line.substring(eq + 1));
                }
                return out;
            }

            @Override public Set<String> excluded() {
                return new LinkedHashSet<>(prefs.getStringSet("excluded", Set.of()));
            }

            @Override public void exclude(Set<String> keys) {
                prefs.edit().putStringSet("excluded",
                        keys == null ? Set.of() : new LinkedHashSet<>(keys)).apply();
            }

            @Override public void resumeInternal(boolean enabled) {
                prefs.edit().putBoolean("resume", enabled).apply();
            }

            @Override public void connected(int port, boolean vpn) {
                if (port <= 0 || port > 65535) return;
                prefs.edit().putInt(PORT, port).putBoolean("enabled", true).apply();
                disconnect(record.id());
                JsonObject rule = new JsonObject();
                rule.addProperty("name", ruleName(record.id()));
                JsonArray hosts = new JsonArray();
                hostsOf(scopes(), excluded()).forEach(hosts::add);
                rule.add("hosts", hosts);
                JsonArray urls = new JsonArray();
                urls.add("socks://127.0.0.1:" + port);
                rule.add("urls", urls);
                JsonArray array = new JsonArray();
                array.add(rule);
                List<Proxy> rules = Proxy.arrayFrom(array);
                OkHttp.selector().addAll(rules);
                OkHttp.closeIdleConnections();
            }

            @Override public void disconnected() {
                prefs.edit().putBoolean("enabled", false).apply();
                disconnect(record.id());
                OkHttp.closeIdleConnections();
            }
        };
    }
}
