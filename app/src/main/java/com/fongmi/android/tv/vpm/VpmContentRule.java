/* 内容处理器匹配规则（移植技能包 sample ContentRule）：内置类型独占，自定义按明确程度匹配。 */
package com.fongmi.android.tv.vpm;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public record VpmContentRule(String module, String id, String route, Set<String> types,
                             Set<String> tags, Set<String> extensions, Set<String> mimeTypes,
                             boolean hostMusic) {
    public static final Set<String> BUILTIN = Set.of("video", "music", "novel", "pics", "short", "article");

    public VpmContentRule {
        Set<String> normalized = new HashSet<>();
        for (String type : types) normalized.add(key(type));
        types = normalized;
        types.add(key(id));
        Set<String> normalizedTags = new HashSet<>();
        for (String tag : tags) normalizedTags.add(key(tag));
        tags = normalizedTags;
        if (hostMusic && (types.stream().anyMatch(t -> BUILTIN.contains(t) && !t.equals("music"))
                || !types.contains("music")))
            throw new IllegalArgumentException("宿主音乐模式必须声明 music");
    }

    public static String key(String value) {
        String s = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
        if (s.startsWith("[") && s.endsWith("]")) s = s.substring(1, s.length() - 1);
        return switch (s) {
            case "听", "聽", "audio", "mp3" -> "music";
            case "书", "書", "说", "說" -> "novel";
            case "画", "畫", "图", "圖", "manga" -> "pics";
            case "短" -> "short";
            case "文" -> "article";
            case "视频" -> "video";
            default -> s;
        };
    }

    public Set<String> exclusive() {
        Set<String> slots = new HashSet<>(types);
        for (String tag : tags) slots.add(key(tag));
        slots.retainAll(BUILTIN);
        return slots;
    }

    /** 两组规则的内置类型冲突（空串=无冲突）。 */
    public static String conflict(List<VpmContentRule> a, List<VpmContentRule> b) {
        for (VpmContentRule first : a) for (VpmContentRule other : b) {
            Set<String> overlap = first.exclusive();
            overlap.retainAll(other.exclusive());
            if (!overlap.isEmpty()) return overlap.iterator().next();
        }
        return "";
    }

    /**
     * 精确匹配优先：模块ID:处理器ID > 处理器ID > 类型别名 > 站源标签 > MIME > 后缀。
     * vod_player 明确指定了不存在的模块（带冒号）时不回退到别名匹配，交回原流程。
     */
    public static VpmContentRule match(List<VpmContentRule> rules, String player,
                                       String labels, String url, String mime) {
        String type = key(player);
        String path = url == null ? "" : url.split("[?#]", 2)[0].toLowerCase(Locale.ROOT);
        String suffix = path.substring(path.lastIndexOf('.') + 1);
        String text = labels == null ? "" : labels.toLowerCase(Locale.ROOT);
        String format = mime == null ? "" : mime.split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
        VpmContentRule best = null;
        int score = 0;
        for (VpmContentRule rule : rules) {
            int rank = 0;
            if (!type.isEmpty()) {
                if (type.equalsIgnoreCase(rule.module + ":" + rule.id)) return rule;
                if (type.indexOf(':') >= 0) continue;
                if (type.equals(key(rule.id))) rank = 5;
                else if (rule.types.contains(type)) rank = 4;
            } else {
                for (String tag : rule.tags) if (text.contains("[" + tag.toLowerCase(Locale.ROOT) + "]")) rank = 3;
                if (rank == 0 && rule.mimeTypes.contains(format)) rank = 2;
                if (rank == 0 && path.contains(".") && rule.extensions.contains(suffix)) rank = 1;
            }
            if (rank > score || (rank == score && rank > 0 && best != null
                    && rule.module.compareTo(best.module) < 0)) {
                best = rule;
                score = rank;
            }
        }
        return best;
    }
}
