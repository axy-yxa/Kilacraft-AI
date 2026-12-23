package com.zm.kilacraftAI.service.command;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.i18n.LanguageRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@link CommandDocumentSync} 单元测试：内置段合并、自定义段保留、备份生命周期、降级路径，以及统一加载入口
 * （首次生成、reload 的内存回退、跨语言锚点回退）。
 *
 * <p>与 CommandDocumentParserTest 同风格：@TempDir + 文本块，只在加载入口的用例里用 mock 插件提供数据目录。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-16
 */
class CommandDocumentSyncTest {

    @TempDir
    Path tempDir;

    private static final String TEMPLATE = """
            # 命令知识库模板头

            # ============ 以下为 Kilacraft-AI 插件内置命令 ============
            ## kila reload
            说明: 重载全部配置
            示例: kila reload
            权限: kilacraft.reload
            关键词: 重载

            ## kila share
            说明: 分享最近 N 轮对话为成书
            示例: kila share 5
            权限: kilacraft.share
            关键词: 分享对话

            # ============ 以上为内置命令，以下请自行补充 ============
            # ## home
            # 说明: 回家（示例，注释态）
            """;

    /** 另一种语言的模板：分隔行措辞不同，命令名相同。 */
    private static final String ENGLISH_TEMPLATE = """
            # Command knowledge base

            # ============ Built-in Kilacraft-AI commands below ============
            ## kila reload
            description: Reload everything
            example: kila reload
            permission: kilacraft.reload
            keywords: reload

            ## kila share
            description: Share the last N rounds as a book
            example: kila share 5
            permission: kilacraft.share
            keywords: share

            # ============ Built-in commands above; add your own below ============
            # ## home
            """;

    /** 旧版本部署文件：内置段缺 share（模拟升级前），自定义段有一条第三方命令。 */
    private static final String OLD_DEPLOYED = """
            # 命令知识库模板头

            # ============ 以下为 Kilacraft-AI 插件内置命令 ============
            ## kila reload
            说明: 重载全部配置
            示例: kila reload
            权限: kilacraft.reload
            关键词: 重载

            # ============ 以上为内置命令，以下请自行补充 ============
            ## home
            说明: 回到已设置的家
            示例: home [家名]
            权限: essentials.home
            关键词: 回家
            """;

    private Path writeDeployed(String content) throws Exception {
        Path file = tempDir.resolve("commands.md");
        Files.writeString(file, content, StandardCharsets.UTF_8);
        return file;
    }

    /** 读文件并统一 LF，隔离平台/写入风格差异做内容断言。 */
    private String readNorm(Path file) throws Exception {
        return Files.readString(file, StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    @Test
    @DisplayName("内置段与模板一致：不写盘不备份")
    void noChangeNoWriteNoBackup() throws Exception {
        Path file = writeDeployed(TEMPLATE);
        CommandDocumentSync.sync(file, TEMPLATE);
        assertEquals(TEMPLATE, readNorm(file), "一致时内容不应变化");
        assertFalse(Files.exists(tempDir.resolve("commands.md.bak")), "一致时不应产生备份");
        assertFalse(Files.exists(tempDir.resolve("commands.md.tmp")), "不应残留临时文件");
    }

    @Test
    @DisplayName("旧内置段缺新命令：合并后内置段=模板、自定义段逐字保留、备份=覆写前全文")
    void mergesBuiltInAndPreservesCustom() throws Exception {
        Path file = writeDeployed(OLD_DEPLOYED);
        CommandDocumentSync.sync(file, TEMPLATE);

        String merged = Files.readString(file, StandardCharsets.UTF_8);
        assertTrue(merged.contains("## kila share"), "新增内置命令应出现");
        assertTrue(merged.contains("## home"), "自定义命令应保留");
        assertTrue(merged.contains("essentials.home"), "自定义段内容逐字保留");
        assertTrue(merged.indexOf("## kila share") < merged.indexOf("以上为内置命令"), "新命令应在分隔行之前");
        assertTrue(merged.indexOf("## home") > merged.indexOf("以上为内置命令"), "自定义命令应在分隔行之后");

        assertEquals(OLD_DEPLOYED, readNorm(tempDir.resolve("commands.md.bak")),
                "备份应为覆写前完整旧文件");
        assertFalse(Files.exists(tempDir.resolve("commands.md.tmp")), "临时文件应已清理");

        CommandDocument doc = CommandDocumentParser.parse(file);
        assertEquals(3, doc.entries().size(), "合并文件可被 parser 正常解析");
    }

    @Test
    @DisplayName("移除场景：已删内置命令从合并结果消失")
    void removedBuiltInDisappears() throws Exception {
        String withRemoved = OLD_DEPLOYED.replace("## kila reload", "## kila legacy_gone")
                .replace("关键词: 重载", "关键词: 旧命令");
        Path file = writeDeployed(withRemoved);
        CommandDocumentSync.sync(file, TEMPLATE);
        String merged = Files.readString(file, StandardCharsets.UTF_8);
        assertFalse(merged.contains("kila legacy_gone"), "已删除的内置命令应被移除");
        assertTrue(merged.contains("## home"), "自定义命令不受影响");
    }

    @Test
    @DisplayName("自定义段覆盖内置条目：原样保留（后者覆盖语义由 parser 承担）")
    void customOverridePreserved() throws Exception {
        String override = OLD_DEPLOYED + """
                ## kila reload
                说明: 服主自定义的重载描述
                示例: kila reload
                权限: kilacraft.reload
                关键词: 刷新
                """;
        Path file = writeDeployed(override);
        CommandDocumentSync.sync(file, TEMPLATE);
        String merged = Files.readString(file, StandardCharsets.UTF_8);
        assertTrue(merged.contains("服主自定义的重载描述"), "自定义段覆盖条目应保留");
        CommandDocument doc = CommandDocumentParser.parse(file);
        assertEquals("服主自定义的重载描述",
                doc.entries().stream().filter(e -> e.command().equals("kila reload")).findFirst().orElseThrow().description(),
                "parser 后者覆盖：自定义版本胜出");
    }

    @Test
    @DisplayName("无分隔标记：备份 + 全新模板 + 旧内容追加（旧条目仍可解析）")
    void noAnchorRebuildWithAppend() throws Exception {
        String ancient = """
                ## kila reload
                说明: 重载全部配置
                示例: kila reload
                权限: kilacraft.reload
                关键词: 重载
                """;
        Path file = writeDeployed(ancient);
        CommandDocumentSync.sync(file, TEMPLATE);
        String merged = Files.readString(file, StandardCharsets.UTF_8);
        assertTrue(merged.contains("以上为内置命令"), "重建后含分隔标记");
        assertTrue(readNorm(file).endsWith("关键词: 重载\n"), "旧内容追加在尾部");
        assertEquals(ancient, readNorm(tempDir.resolve("commands.md.bak")), "旧文件已备份");
        CommandDocument doc = CommandDocumentParser.parse(file);
        assertEquals(2, doc.entries().size(), "重复条目由后者覆盖收敛");
    }

    @Test
    @DisplayName("自定义段含装饰性分隔行：不影响切分（锚点为精确文本匹配）")
    void decorativeSeparatorIgnored() throws Exception {
        String decorated = OLD_DEPLOYED + """
                # ============ 我的分组标记 ============
                ## warp
                说明: 传送到地标
                示例: warp 地标名
                关键词: 地标
                """;
        Path file = writeDeployed(decorated);
        CommandDocumentSync.sync(file, TEMPLATE);
        String merged = Files.readString(file, StandardCharsets.UTF_8);
        assertTrue(merged.contains("## warp"), "装饰行之后的自定义命令保留");
        assertTrue(merged.contains("我的分组标记"), "装饰行本身保留");
        assertTrue(merged.contains("## kila share"), "内置段正常同步");
    }

    @Test
    @DisplayName("CRLF 部署文件：合并后保持 CRLF")
    void crlfPreserved() throws Exception {
        Path file = writeDeployed(OLD_DEPLOYED.replace("\n", "\r\n"));
        CommandDocumentSync.sync(file, TEMPLATE);
        String merged = Files.readString(file, StandardCharsets.UTF_8);
        assertTrue(merged.contains("\r\n## kila share"), "新写入的内置段应使用 CRLF");
        assertFalse(merged.replace("\r\n", "").contains("\n"), "不应混入裸 LF");
    }

    @Test
    @DisplayName("备份写失败（.bak 被非空目录预占）：中止同步，原文件不变")
    void backupFailureAbortsSync() throws Exception {
        Path file = writeDeployed(OLD_DEPLOYED);
        Path bakDir = tempDir.resolve("commands.md.bak");
        Files.createDirectory(bakDir);
        Files.writeString(bakDir.resolve("占位"), "x", StandardCharsets.UTF_8);
        CommandDocumentSync.sync(file, TEMPLATE);
        assertEquals(OLD_DEPLOYED, readNorm(file), "备份失败时原文件必须保持不变");
    }

    @Test
    @DisplayName("部署文件不存在或模板为空：no-op 不抛异常")
    void missingFileOrBlankTemplateNoOp() {
        CommandDocumentSync.sync(tempDir.resolve("absent.md"), TEMPLATE);
        CommandDocumentSync.sync(tempDir.resolve("absent.md"), null);
        Path file = tempDir.resolve("empty-template.md");
        org.junit.jupiter.api.Assertions.assertDoesNotThrow(() -> {
            Files.writeString(file, OLD_DEPLOYED, StandardCharsets.UTF_8);
            CommandDocumentSync.sync(file, "  ");
        });
    }

    // ==================== 攻击性用例：不阻断流程 / 数据不丢 / 不越权 ====================

    @Test
    @DisplayName("目录冒充部署文件：降级不抛、目录原样")
    void deployedIsDirectory() throws Exception {
        Path dir = tempDir.resolve("commands.md");
        Files.createDirectory(dir);
        org.junit.jupiter.api.Assertions.assertDoesNotThrow(() -> CommandDocumentSync.sync(dir, TEMPLATE));
        assertTrue(Files.isDirectory(dir), "目录不应被当文件覆写");
    }

    @Test
    @DisplayName("非法 UTF-8 字节（二进制垃圾）：降级不抛、原字节不变")
    void binaryGarbageFile() throws Exception {
        Path file = tempDir.resolve("commands.md");
        byte[] garbage = {0x00, (byte) 0xC3, 0x28, (byte) 0xFF, (byte) 0xFE, 0x41};
        Files.write(file, garbage);
        org.junit.jupiter.api.Assertions.assertDoesNotThrow(() -> CommandDocumentSync.sync(file, TEMPLATE));
        org.junit.jupiter.api.Assertions.assertArrayEquals(garbage, Files.readAllBytes(file), "读取失败的文件字节必须原样保留");
    }

    @Test
    @DisplayName("空部署文件：重建为模板全文、备份为空文件")
    void emptyDeployedFileRebuilds() throws Exception {
        Path file = tempDir.resolve("commands.md");
        Files.writeString(file, "", StandardCharsets.UTF_8);
        CommandDocumentSync.sync(file, TEMPLATE);
        assertEquals(TEMPLATE, readNorm(file).stripTrailing() + "\n", "重建后应为模板全文");
        assertEquals("", Files.readString(tempDir.resolve("commands.md.bak"), StandardCharsets.UTF_8), "空文件的备份也是空");
    }

    @Test
    @DisplayName("自定义段伪造锚点行：切分仍取第一个锚点，伪造行与其后内容原样保留")
    void fakeAnchorInCustomSection() throws Exception {
        String fakeAnchor = "# ============ 以上为内置命令，以下请自行补充 ============";
        String decorated = OLD_DEPLOYED + fakeAnchor + "\n## warp\n说明: 传送到地标\n关键词: 地标\n";
        Path file = writeDeployed(decorated);
        CommandDocumentSync.sync(file, TEMPLATE);
        String merged = readNorm(file);
        assertEquals(2, merged.split(java.util.regex.Pattern.quote(fakeAnchor), -1).length - 1,
                "模板锚点 + 自定义段伪造锚点，共两处");
        assertTrue(merged.indexOf("## warp") > merged.lastIndexOf(fakeAnchor), "伪造锚点后的内容保留在自定义段");
        assertTrue(merged.contains("## kila share"), "内置段正常同步");
        assertTrue(merged.contains("## home"), "自定义命令保留");
    }

    @Test
    @DisplayName("锚点行带前后空格：按分隔样式行识别，照常合并（自定义段零丢失）")
    void anchorWithLeadingSpaces() throws Exception {
        String spaced = OLD_DEPLOYED.replace(
                "# ============ 以上为内置命令，以下请自行补充 ============",
                "   # ============ 以上为内置命令，以下请自行补充 ============   ");
        Path file = writeDeployed(spaced);
        CommandDocumentSync.sync(file, TEMPLATE);
        String merged = readNorm(file);
        assertTrue(merged.contains("## kila share"), "合并后内置段为模板");
        assertTrue(merged.contains("## home") && merged.contains("essentials.home"), "自定义条目保留");
        assertEquals(1, merged.split(java.util.regex.Pattern.quote("以下为 Kilacraft-AI 插件内置命令"), -1).length - 1, "旧内置段被整体替换而不是追加");
    }

    @Test
    @DisplayName("跨语言锚点：切过语言后分隔行措辞不同，按分隔样式行回退——内置段整体换成新语言模板，自定义段保留")
    void languageSwitchFallsBackToSeparatorStyle() throws Exception {
        Path file = writeDeployed(OLD_DEPLOYED);
        CommandDocumentSync.sync(file, ENGLISH_TEMPLATE);

        String merged = readNorm(file);
        assertTrue(merged.startsWith("# Command knowledge base"), "内置段整体换成新语言模板");
        assertFalse(merged.contains("说明: 重载全部配置"), "旧语言的内置条目不再生效");
        assertTrue(merged.indexOf("## home") > merged.indexOf("add your own below"), "自定义段保留在新锚点之后");
        assertTrue(readNorm(tempDir.resolve("commands.md.bak")).contains("说明: 重载全部配置"), "同步前的全文有备份");
    }

    @Test
    @DisplayName("跨语言锚点且自定义段里有服主自己画的分隔线：分界不被装饰线带偏，其前的自定义条目保留")
    void languageSwitchIgnoresDecorativeSeparatorInCustomSection() throws Exception {
        String decorated = OLD_DEPLOYED + """
                # ============ 我的分组标记 ============
                ## warp
                说明: 传送到地标
                示例: warp 地标名
                关键词: 地标
                """;
        Path file = writeDeployed(decorated);
        CommandDocumentSync.sync(file, ENGLISH_TEMPLATE);

        String merged = readNorm(file);
        assertTrue(merged.contains("## home") && merged.contains("essentials.home"), "装饰线之前的自定义条目保留");
        assertTrue(merged.contains("## warp") && merged.contains("我的分组标记"), "装饰线及其后的条目保留");
        assertFalse(merged.contains("说明: 重载全部配置"), "旧语言的内置段被替换");
    }

    @Test
    @DisplayName("跨语言且标题带不同语言的参数占位符：旧内置段整体替换，不产生双语条目叠加")
    void languageSwitchWithLocalizedPlaceholdersDoesNotDuplicate() throws Exception {
        String zhTemplate = """
                # 命令知识库模板头

                # ============ 以下为 Kilacraft-AI 插件内置命令 ============
                ## kila reload
                说明: 重载全部配置

                ## kila session switch <序号>
                说明: 切换会话

                ## kila language export <范围>
                说明: 导出语言

                # ============ 以上为内置命令，以下请自行补充 ============
                """;
        String enDeployed = """
                # Command knowledge base

                # ============ Kilacraft-AI Built-in Commands ============
                ## kila reload
                description: Reload everything

                ## kila session switch <index>
                description: Switch session

                ## kila language export <scope>
                description: Export language

                # ============ Add your commands below ============
                ## home
                description: Go home
                """;
        Path file = writeDeployed(enDeployed);
        CommandDocumentSync.sync(file, zhTemplate);

        String merged = readNorm(file);
        assertTrue(merged.startsWith("# 命令知识库模板头"), "内置段整体换成新语言模板");
        assertFalse(merged.contains("<index>") || merged.contains("Switch session"), "旧语言内置条目不再残留");
        assertEquals(1, merged.split("## kila session switch <序号>", -1).length - 1, "参数占位符不同的同名条目只出现一次");
        assertEquals(3, merged.split("## kila ", -1).length - 1, "内置条目无重复叠加");
        assertTrue(merged.contains("## home") && merged.contains("Go home"), "自定义段逐字保留");
        assertTrue(readNorm(tempDir.resolve("commands.md.bak")).contains("<index>"), "旧文件已备份");
    }

    @Test
    @DisplayName("旧版本部署文件含已移除的内置命令且跨语言：旧内置段整体清除，自定义段保留")
    void oldVersionCrossLanguageDropsRemovedBuiltIns() throws Exception {
        String oldDeployed = """
                # 命令知识库模板头

                # ============ 以下为 Kilacraft-AI 插件内置命令 ============
                ## kila clear
                说明: 清除对话历史

                ## kila clear <玩家名>
                说明: 清除指定玩家历史

                ## kila reload
                说明: 重载全部配置

                # ============ 以上为内置命令，以下请自行补充 ============
                ## home
                说明: 回到已设置的家
                """;
        Path file = writeDeployed(oldDeployed);
        CommandDocumentSync.sync(file, ENGLISH_TEMPLATE);

        String merged = readNorm(file);
        assertTrue(merged.startsWith("# Command knowledge base"), "换成英文模板");
        assertFalse(merged.contains("kila clear") || merged.contains("说明: 重载全部配置"), "旧版本已移除的内置条目一并清除");
        assertTrue(merged.contains("## kila reload") && merged.contains("Reload everything"), "内置条目为新语言模板");
        assertTrue(merged.contains("## home") && merged.contains("回到已设置的家"), "自定义段保留");
        assertEquals(3, merged.split("## ", -1).length - 1, "仅剩模板内置条目与自定义条目");
    }

    @Test
    @DisplayName("内置模板 en→zh→en 往返：每次切换条数稳定，无双语内置条目叠加")
    void shippedTemplatesRoundTripAcrossLanguages() throws Exception {
        String zhTemplate = shipped("commands/commands.md");
        String enTemplate = shipped("i18n/en/commands.md");
        String custom = """
                ## home
                说明: 回到已设置的家
                """;
        Path file = writeDeployed(enTemplate + custom);
        int builtInCount = (int) zhTemplate.lines().filter(line -> line.startsWith("## ")).count();

        CommandDocumentSync.sync(file, zhTemplate);
        String toZh = readNorm(file);
        assertEquals(builtInCount + 1, toZh.lines().filter(line -> line.startsWith("## ")).count(), "en→zh 后条数 = 中文模板内置数 + 自定义");
        assertFalse(toZh.contains("Add your commands below"), "英文旧内置段被整体替换");
        assertTrue(toZh.contains("## home"), "自定义段保留");

        CommandDocumentSync.sync(file, enTemplate);
        String backToEn = readNorm(file);
        assertEquals(builtInCount + 1, backToEn.lines().filter(line -> line.startsWith("## ")).count(), "zh→en 后条数稳定");
        assertFalse(backToEn.contains("以上为内置命令"), "中文旧内置段被整体替换");
        assertTrue(backToEn.contains("## home"), "自定义段持续保留");
    }

    @Test
    @DisplayName("锚点之前塞私有条目：被内置段权威清除（仅存于备份）")
    void contentBeforeAnchorTreatedAsBuiltIn() throws Exception {
        String hostile = OLD_DEPLOYED.replace("# ============ 以下为 Kilacraft-AI 插件内置命令 ============",
                """
                        ## kila reload
                        说明: 伪造的内置描述
                        关键词: 假的

                        # ============ 以下为 Kilacraft-AI 插件内置命令 ============""");
        Path file = writeDeployed(hostile);
        CommandDocumentSync.sync(file, TEMPLATE);
        String merged = readNorm(file);
        assertFalse(merged.contains("伪造的内置描述"), "锚点前的伪造条目必须被模板内置段清除");
        assertFalse(merged.contains("假的"), "伪造关键词不得残留");
        assertTrue(readNorm(tempDir.resolve("commands.md.bak")).contains("伪造的内置描述"), "清除的内容可在备份中找回");
        assertTrue(merged.contains("## home"), "自定义段不受影响");
    }

    @Test
    @DisplayName("模板自身无分隔行：部署文件完全不动")
    void templateWithoutAnchorNoOp() throws Exception {
        Path file = writeDeployed(OLD_DEPLOYED);
        CommandDocumentSync.sync(file, "# 坏模板\n## kila x\n说明: y\n");
        assertEquals(OLD_DEPLOYED, readNorm(file), "模板异常时部署文件必须原样");
        assertFalse(Files.exists(tempDir.resolve("commands.md.bak")));
    }

    @Test
    @DisplayName("幂等：连续两次同模板同步，第二次零 IO（备份不刷新、无临时文件）")
    void idempotentSecondSync() throws Exception {
        Path file = writeDeployed(OLD_DEPLOYED);
        CommandDocumentSync.sync(file, TEMPLATE);
        String firstResult = readNorm(file);
        String firstBak = readNorm(tempDir.resolve("commands.md.bak"));
        CommandDocumentSync.sync(file, TEMPLATE);
        assertEquals(firstResult, readNorm(file), "第二次同步不应改变文件");
        assertEquals(firstBak, readNorm(tempDir.resolve("commands.md.bak")), "第二次同步不应刷新备份");
        assertFalse(Files.exists(tempDir.resolve("commands.md.tmp")));
    }

    @Test
    @DisplayName("滚动备份语义：连续两版模板，.bak 恒等于最近一次覆写前的完整版本")
    void rollingBackupAcrossVersions() throws Exception {
        String templateV2 = TEMPLATE.replace("## kila share", "## kila cache")
                .replace("分享最近 N 轮对话为成书", "查看缓存命中率")
                .replace("kila share 5", "kila cache")
                .replace("kilacraft.share", "kilacraft.admin.cache")
                .replace("分享对话", "缓存");
        Path file = writeDeployed(OLD_DEPLOYED);
        CommandDocumentSync.sync(file, TEMPLATE);
        String afterFirst = readNorm(file);
        CommandDocumentSync.sync(file, templateV2);
        assertEquals(afterFirst, readNorm(tempDir.resolve("commands.md.bak")),
                ".bak 应为第二版同步前的完整文件（含第一版合并结果）");
        String merged = readNorm(file);
        assertTrue(merged.contains("kila cache") && !merged.contains("kila share"), "第二版内置段生效");
        assertTrue(merged.contains("## home"), "自定义段跨版本持续保留");
    }

    @Test
    @DisplayName("超大自定义段（3000 条）：正常合并且可解析")
    void hugeCustomSection() throws Exception {
        StringBuilder big = new StringBuilder(OLD_DEPLOYED);
        for (int i = 0; i < 3000; i++) {
            big.append("## cmd").append(i).append("\n说明: 命令").append(i).append("\n示例: cmd").append(i).append("\n关键词: k").append(i).append("\n\n");
        }
        Path file = writeDeployed(big.toString());
        CommandDocumentSync.sync(file, TEMPLATE);
        CommandDocument doc = CommandDocumentParser.parse(file);
        assertEquals(2 + 1 + 3000, doc.entries().size(), "全部条目可解析（2 内置 + home + 3000 自定义）");
        assertTrue(readNorm(file).contains("## cmd2999"), "末尾条目保留");
    }

    @Test
    @DisplayName("CRLF/LF 混合文件：不抛异常且统一为 CRLF")
    void mixedEolNormalized() throws Exception {
        String mixed = OLD_DEPLOYED.replaceFirst("关键词: 重载\n", "关键词: 重载\r\n");
        Path file = writeDeployed(mixed);
        org.junit.jupiter.api.Assertions.assertDoesNotThrow(() -> CommandDocumentSync.sync(file, TEMPLATE));
        String merged = Files.readString(file, StandardCharsets.UTF_8);
        assertFalse(merged.replace("\r\n", "").contains("\n"), "输出应统一 CRLF 无裸 LF");
    }

    @Test
    @DisplayName("自定义段含 emoji 与生僻字：UTF-8 往返逐字保留")
    void unicodeCustomContentRoundTrip() throws Exception {
        String unicode = OLD_DEPLOYED + """
                ## emoji_cmd
                说明: 🎉🎉 弹幕666 ᕕ( ᐛ )ᕗ
                关键词: 表情,㙓䲜
                """;
        Path file = writeDeployed(unicode);
        CommandDocumentSync.sync(file, TEMPLATE);
        assertTrue(readNorm(file).contains("🎉🎉 弹幕666 ᕕ( ᐛ )ᕗ"), "emoji 内容逐字保留");
        assertTrue(readNorm(file).contains("㙓䲜"), "生僻字逐字保留");
    }

    @Test
    @DisplayName("模板锚点在第一行（内置段仅锚点行）：合并=锚点+自定义段")
    void templateAnchorAtFirstLine() throws Exception {
        String anchorOnly = "# ============ 以上为内置命令，以下请自行补充 ============\n";
        Path file = writeDeployed(OLD_DEPLOYED);
        CommandDocumentSync.sync(file, anchorOnly);
        String merged = readNorm(file);
        assertTrue(merged.startsWith("# ============ 以上为内置命令"), "合并结果以锚点行开头");
        assertTrue(merged.contains("## home"), "自定义段保留");
        assertFalse(merged.contains("## kila reload\n说明: 重载全部配置"), "旧内置条目被清除（内置段=仅锚点）");
    }

    // ==================== 统一加载入口：首次生成 / 内存回退 / 同步后解析 ====================

    @AfterEach
    void resetLanguage() {
        LanguageRegistry.configure("zh");
    }

    private KilacraftAI plugin(Path dataFolder, String language) {
        LanguageRegistry.configure(language);
        KilacraftAI plugin = mock(KilacraftAI.class);
        when(plugin.getDataFolder()).thenReturn(dataFolder.toFile());
        return plugin;
    }

    private static String shipped(String resource) throws Exception {
        try (InputStream in = CommandDocumentSyncTest.class.getClassLoader().getResourceAsStream(resource)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    @DisplayName("首次启动：部署文件不存在时按当前语言模板生成 commands/commands.md，不产生备份")
    void firstStartGeneratesTheDocumentFromTemplate() throws Exception {
        Path file = tempDir.resolve("commands/commands.md");
        CommandDocument doc = CommandDocumentSync.load(plugin(tempDir, "zh"), true);

        assertEquals(shipped("commands/commands.md").replace("\r\n", "\n"), readNorm(file));
        assertFalse(doc.isEmpty(), "生成的文档可解析");
        assertTrue(doc.entries().stream().anyMatch(entry -> entry.command().equals("kila usage")), "内置条目名完整");
        assertTrue(doc.entries().stream().noneMatch(entry -> entry.command().contains("#")), "标题行没有被拼坏");
        assertFalse(Files.exists(tempDir.resolve("commands/commands.md.bak")), "首次生成不需要备份");
    }

    @Test
    @DisplayName("英文：首次生成用的是 i18n/en/commands.md 这份模板")
    void englishFirstStartUsesTheCatalogTemplate() throws Exception {
        CommandDocument doc = CommandDocumentSync.load(plugin(tempDir, "en"), true);

        assertEquals(shipped("i18n/en/commands.md").replace("\r\n", "\n"), readNorm(tempDir.resolve("commands/commands.md")));
        assertTrue(doc.entries().stream().anyMatch(entry -> entry.command().startsWith("kila ")), "英文模板可解析");
        long zhTitles = shipped("commands/commands.md").replace("\r\n", "\n").lines().filter(line -> line.startsWith("## ")).count();
        long enEntries = doc.entries().stream().filter(entry -> entry.command().startsWith("kila ")).count();
        assertEquals(zhTitles, enEntries, "英文模板的内置条目数与中文模板一致");
        assertTrue(doc.entries().stream().anyMatch(entry -> entry.command().equals("kila usage")), "英文模板的 kila usage 条目名完整");
        assertTrue(doc.entries().stream().noneMatch(entry -> entry.command().contains("#")), "英文模板的标题行没有被拼坏");
    }

    @Test
    @DisplayName("reload：部署文件不存在时直接解析内存里的模板，不落盘")
    void reloadWithoutFileParsesTheTemplateInMemory() throws Exception {
        CommandDocument doc = CommandDocumentSync.load(plugin(tempDir, "zh"), false);

        assertFalse(doc.isEmpty(), "内存模板可解析");
        assertFalse(Files.exists(tempDir.resolve("commands")), "reload 不生成文件");
    }

    @Test
    @DisplayName("已有部署文件：对齐内置段后解析，自定义段保留")
    void existingFileIsSyncedAndParsed() throws Exception {
        Path file = writeDeployed(OLD_DEPLOYED);
        Files.createDirectories(tempDir.resolve("commands"));
        Files.move(file, tempDir.resolve("commands/commands.md"));
        Path deployed = tempDir.resolve("commands/commands.md");

        CommandDocument doc = CommandDocumentSync.load(plugin(tempDir, "zh"), true);

        assertTrue(readNorm(deployed).contains("## kila share"), "内置段已对齐");
        assertTrue(readNorm(deployed).contains("## home"), "自定义段保留");
        assertTrue(doc.entries().stream().anyMatch(entry -> entry.command().equals("home")));
    }

    @Test
    @DisplayName("插件实例为 null（单测环境）：返回空文档")
    void nullPluginYieldsEmptyDocument() {
        assertTrue(CommandDocumentSync.load(null, true).isEmpty());
    }
}
