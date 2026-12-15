package com.zm.kilacraftAI.service.command;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 命令文档解析器测试。
 * <p>
 * 覆盖格式解析、容错（缺字段/格式错误/空文件）、字段名中英文别名、重复命令名覆盖等行为。
 *
 * @author Zm_Mmm
 * @since 2026-08-03
 */
class CommandDocumentParserTest {

    @TempDir
    Path tempDir;

    private Path writeDoc(String content) throws IOException {
        Path file = tempDir.resolve("commands.md");
        Files.writeString(file, content);
        return file;
    }

    @Test
    @DisplayName("标准格式命令条目正确解析全部字段")
    void parsesStandardEntry() throws IOException {
        Path file = writeDoc("""
                ## kila clear
                说明: 清除自己的 AI 对话历史
                示例: kila clear
                权限: kilacraft.clear.self
                关键词: 清除对话, 清空聊天记录
                """);
        CommandDocument doc = CommandDocumentParser.parse(file);
        assertFalse(doc.isEmpty());
        assertEquals(1, doc.entries().size());
        CommandEntry entry = doc.entries().get(0);
        assertEquals("kila clear", entry.command());
        assertEquals("清除自己的 AI 对话历史", entry.description());
        assertEquals("kila clear", entry.example());
        assertEquals("kilacraft.clear.self", entry.permission());
        assertEquals(List.of("清除对话", "清空聊天记录"), entry.keywords());
    }

    @Test
    @DisplayName("英文字段名正确解析")
    void parsesEnglishFields() throws IOException {
        Path file = writeDoc("""
                ## home
                description: Teleport to your set home
                example: home [home_name]
                permission: essentials.home
                keywords: go home, teleport home
                """);
        CommandDocument doc = CommandDocumentParser.parse(file);
        CommandEntry entry = doc.entries().get(0);
        assertEquals("home", entry.command());
        assertEquals("Teleport to your set home", entry.description());
        assertEquals("home [home_name]", entry.example());
        assertEquals("essentials.home", entry.permission());
        assertEquals(List.of("go home", "teleport home"), entry.keywords());
    }

    @Test
    @DisplayName("混用中英文字段名可正确解析")
    void parsesMixedFieldNames() throws IOException {
        Path file = writeDoc("""
                ## tpa
                说明: 请求传送到指定玩家身边
                example: tpa 玩家名
                permission: essentials.tpa
                keywords: 传送, 找玩家
                """);
        CommandDocument doc = CommandDocumentParser.parse(file);
        CommandEntry entry = doc.entries().get(0);
        assertEquals("tpa", entry.command());
        assertEquals("请求传送到指定玩家身边", entry.description());
        assertEquals("tpa 玩家名", entry.example());
    }

    @Test
    @DisplayName("缺少 description 的条目被跳过并保留其他条目")
    void skipsEntryWithoutDescription() throws IOException {
        Path file = writeDoc("""
                ## bad
                示例: bad cmd

                ## good
                说明: 好条目
                示例: good cmd
                """);
        CommandDocument doc = CommandDocumentParser.parse(file);
        assertEquals(1, doc.entries().size());
        assertEquals("good", doc.entries().get(0).command());
    }

    @Test
    @DisplayName("缺少 example 时回退用命令名")
    void fallsBackExampleToCommand() throws IOException {
        Path file = writeDoc("""
                ## kila about
                说明: 查看插件版本
                权限: kilacraft.admin.info
                """);
        CommandDocument doc = CommandDocumentParser.parse(file);
        assertEquals("kila about", doc.entries().get(0).example());
    }

    @Test
    @DisplayName("缺少 permission 时视为无权限限制")
    void nullPermissionWhenMissing() throws IOException {
        Path file = writeDoc("""
                ## freecmd
                说明: 无权限限制的命令
                """);
        CommandDocument doc = CommandDocumentParser.parse(file);
        assertNull(doc.entries().get(0).permission());
    }

    @Test
    @DisplayName("缺少 keywords 时为空列表")
    void emptyKeywordsWhenMissing() throws IOException {
        Path file = writeDoc("""
                ## nokw
                说明: 没有关键词
                """);
        CommandDocument doc = CommandDocumentParser.parse(file);
        assertTrue(doc.entries().get(0).keywords().isEmpty());
    }

    @Test
    @DisplayName("命令名含前导 / 时自动去除")
    void stripsLeadingSlash() throws IOException {
        Path file = writeDoc("""
                ## /kila reload
                说明: 重载插件
                """);
        CommandDocument doc = CommandDocumentParser.parse(file);
        assertEquals("kila reload", doc.entries().get(0).command());
    }

    @Test
    @DisplayName("重复命令名后者覆盖前者")
    void duplicateCommandOverrides() throws IOException {
        Path file = writeDoc("""
                ## kila clear
                说明: 旧描述
                ## kila clear
                说明: 新描述
                """);
        CommandDocument doc = CommandDocumentParser.parse(file);
        assertEquals(1, doc.entries().size());
        assertEquals("新描述", doc.entries().get(0).description());
    }

    @Test
    @DisplayName("空文件解析为空文档")
    void emptyFileIsEmpty() throws IOException {
        Path file = writeDoc("");
        CommandDocument doc = CommandDocumentParser.parse(file);
        assertTrue(doc.isEmpty());
        assertTrue(doc.entries().isEmpty());
    }

    @Test
    @DisplayName("纯注释文件解析为空文档")
    void commentOnlyFileIsEmpty() throws IOException {
        Path file = writeDoc("""
                # 这是注释
                # 也是注释
                # ## 被注释掉的命令
                # 说明: 不会解析
                """);
        CommandDocument doc = CommandDocumentParser.parse(file);
        assertTrue(doc.isEmpty());
    }

    @Test
    @DisplayName("格式错误的标题行跳过不影响其他条目")
    void malformedHeaderSkipped() throws IOException {
        Path file = writeDoc("""
                ## 这是没有字段的标题

                ## okcmd
                说明: 正常条目
                """);
        CommandDocument doc = CommandDocumentParser.parse(file);
        assertEquals(1, doc.entries().size());
        assertEquals("okcmd", doc.entries().get(0).command());
    }

    @Test
    @DisplayName("文件不存在时返回空文档")
    void missingFileIsEmpty() {
        CommandDocument doc = CommandDocumentParser.parse(tempDir.resolve("nonexistent.md"));
        assertTrue(doc.isEmpty());
    }

    @Test
    @DisplayName("预置模板完整解析（17 条内置命令条目）")
    void parsesPresetTemplate() throws IOException {
        Path file = writeDoc("""
                ## kila clear
                说明: 清除自己的 AI 对话历史
                权限: kilacraft.clear.self
                ## kila clear <玩家名>
                说明: 清除指定玩家的 AI 对话历史
                权限: kilacraft.clear.other
                ## kila usage
                说明: 查看自己的 AI 用量统计
                权限: kilacraft.query.self
                ## kila history
                说明: 查看自己的 AI 对话历史
                权限: kilacraft.query.self
                ## kila memory
                说明: 查看自己的玩家画像和 AI 记忆
                权限: kilacraft.query.self
                ## kila tasks
                说明: 查看定时任务运行状态
                权限: kilacraft.tasks
                ## kila reload
                说明: 重载 Kilacraft-AI 插件配置
                权限: kilacraft.reload
                ## kila doctor
                说明: 插件运行状态自检
                权限: kilacraft.admin.info
                ## kila about
                说明: 查看插件版本和更新信息
                权限: kilacraft.admin.info
                ## kila cache
                说明: 查看 AI 缓存命中率统计
                权限: kilacraft.admin.cache
                ## kila cache reset
                说明: 重置缓存命中率统计计数
                权限: kilacraft.admin.cache
                ## kila knowledge reload
                说明: 知识库重新加载
                权限: kilacraft.knowledge
                ## kila personalities reload
                说明: 人格配置重新加载
                权限: kilacraft.personalities
                ## kila notify test
                说明: 测试外部通知渠道是否正常
                权限: kilacraft.admin.health
                ## kila profile start
                说明: 开始手动性能采样
                权限: kilacraft.admin.health
                ## kila profile stop
                说明: 停止手动性能采样并生成报告
                权限: kilacraft.admin.health
                ## kila profile status
                说明: 查看手动性能采样的当前状态
                权限: kilacraft.admin.health
                """);
        CommandDocument doc = CommandDocumentParser.parse(file);
        assertFalse(doc.isEmpty());
        assertEquals(17, doc.entries().size());
    }
}
