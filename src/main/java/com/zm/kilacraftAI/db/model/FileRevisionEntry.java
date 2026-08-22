package com.zm.kilacraftAI.db.model;

import lombok.Getter;

/**
 * 文件版本史记录（file_revision 表）——AI 文件写操作的版本审计条目。
 *
 * <p>与 skill_log 分工：skill_log 记流程（谁/何时/哪个 skill/成败），本表记文件变更
 * （改了什么文件、旧内容备份在哪、diff 摘要）——git log/status/checkout/blame 的数据底座。
 * 全文不落库，经 oldBackupPath 引用备份文件。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-18
 */
@Getter
public class FileRevisionEntry {

    /**
     * 自增主键（插入前为 0，查询时填充）
     */
    private final long id;
    /**
     * 文件路径（服务器根相对路径，正斜杠规范）
     */
    private final String filePath;
    private final String serverId;
    private final String playerUuid;
    /**
     * 变更类型：edit / write / revert
     */
    private final String changeType;
    /**
     * 原内容备份相对路径（backups/<ts>/<name>；新建文件为 null）
     */
    private final String oldBackupPath;
    private final String operationId;
    private final String source;
    private final int oldLines;
    private final int newLines;
    /**
     * 截断的 diff 预览（历史/面板快速展示；全文走备份文件）
     */
    private final String diffSummary;
    /**
     * 与 skill_log 同次执行关联（skillName/action/round 可空——非技能路径写入时缺省）
     */
    private final String skillName;
    private final String action;
    private final int round;
    private final long createdAt;

    public FileRevisionEntry(long id, String filePath, String serverId, String playerUuid, String changeType, String oldBackupPath, int oldLines, int newLines, String diffSummary, String skillName, String action, int round, long createdAt) {
        this(id, filePath, serverId, playerUuid, changeType, oldBackupPath, "", "FILE_OP", oldLines, newLines, diffSummary, skillName, action, round, createdAt);
    }

    public FileRevisionEntry(long id, String filePath, String serverId, String playerUuid, String changeType, String oldBackupPath, String operationId, String source, int oldLines, int newLines, String diffSummary, String skillName, String action, int round, long createdAt) {
        this.id = id;
        this.filePath = filePath;
        this.serverId = serverId;
        this.playerUuid = playerUuid;
        this.changeType = changeType;
        this.oldBackupPath = oldBackupPath;
        this.operationId = operationId;
        this.source = source;
        this.oldLines = oldLines;
        this.newLines = newLines;
        this.diffSummary = diffSummary;
        this.skillName = skillName;
        this.action = action;
        this.round = round;
        this.createdAt = createdAt;
    }
}
