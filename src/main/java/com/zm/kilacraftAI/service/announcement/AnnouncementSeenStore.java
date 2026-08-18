package com.zm.kilacraftAI.service.announcement;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.i18n.I18nService;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 公告已读记录的文件落盘存储
 *
 * <p>per-player 内存 Map + 数据目录单文件全量重写（公告标记频率 = 玩家登录频率，小文件
 * 全量写无需 write-behind）。key 淘汰：公告从生效列表消失（过期/删除）时经 {@link #cleanup(Set)}
 * 清除孤儿 id 并删掉因此变空的玩家行，防只增不减。文件损坏按空缓存降级——公告重新提示
 * 一次，可接受（非重要内容）。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-16
 */
public class AnnouncementSeenStore {

    private final Path file;
    private final Map<UUID, Set<String>> seen = new ConcurrentHashMap<>();

    public AnnouncementSeenStore(Path dataFolder) {
        this.file = dataFolder.resolve("data").resolve("announcements-seen.json");
    }

    /**
     * 启动时从磁盘加载已读记录；文件不存在或损坏时按空缓存启动
     */
    public synchronized void load() {
        if (!Files.exists(file)) {
            return;
        }
        try {
            JsonObject root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
            for (Map.Entry<String, JsonElement> entry : root.entrySet()) {
                if (!entry.getValue().isJsonArray()) {
                    continue;
                }
                UUID playerId = UUID.fromString(entry.getKey());
                Set<String> ids = ConcurrentHashMap.newKeySet();
                for (var elem : entry.getValue().getAsJsonArray()) {
                    ids.add(elem.getAsString());
                }
                seen.put(playerId, ids);
            }
        } catch (Exception e) {
            seen.clear();
            PluginLoggerUtil.warn("公告", I18nService.tr("公告已读记录文件损坏，已重置（公告将重新提示一次）: {}"), e.getMessage());
        }
    }

    /**
     * 玩家是否已见过指定公告
     */
    public boolean hasSeen(UUID playerId, String announcementId) {
        Set<String> ids = seen.get(playerId);
        return ids != null && ids.contains(announcementId);
    }

    /**
     * 标记已读并全量重写落盘（调用方须在 IO 线程）
     */
    public synchronized void markAndPersist(UUID playerId, String announcementId) {
        seen.computeIfAbsent(playerId, k -> ConcurrentHashMap.newKeySet()).add(announcementId);
        persist();
    }

    /**
     * 清除不再生效的公告 id 与因此变空的玩家行（缓存刷新时调用）
     */
    public synchronized void cleanup(Set<String> activeIds) {
        boolean changed = false;
        var iterator = seen.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            changed |= entry.getValue().removeIf(id -> !activeIds.contains(id));
            if (entry.getValue().isEmpty()) {
                iterator.remove();
                changed = true;
            }
        }
        if (changed) {
            persist();
        }
    }

    /**
     * 已记录玩家数（清理逻辑的观察口）
     */
    int playerCount() {
        return seen.size();
    }

    private void persist() {
        try {
            JsonObject root = new JsonObject();
            for (Map.Entry<UUID, Set<String>> entry : seen.entrySet()) {
                JsonArray ids = new JsonArray();
                entry.getValue().forEach(ids::add);
                root.add(entry.getKey().toString(), ids);
            }
            Files.createDirectories(file.getParent());
            Files.writeString(file, root.toString(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            PluginLoggerUtil.warn("公告", I18nService.tr("公告已读记录写入失败: {}"), e.getMessage());
        }
    }
}
