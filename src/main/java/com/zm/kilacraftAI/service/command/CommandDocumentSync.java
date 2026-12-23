package com.zm.kilacraftAI.service.command;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.util.ConfigResourceUtil;
import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.i18n.I18nService;
import com.zm.kilacraftAI.i18n.LanguageRegistry;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 命令文档的加载入口与内置段同步器：部署文件与 jar 模板对齐。
 *
 * <p>加载统一经 {@link #load}：部署文件不存在时，启动用当前语言的模板生成一份，reload 直接解析内存里的模板。</p>
 * <p>部署文件按「尾分隔行」（模板中最后一行 {@code # ============} 样式注释，中英文各自措辞）
 * 切为内置段（插件权威管理，随版本新增/移除/更新）与自定义段（服主私有，逐字保留）。
 * 内置段与模板不一致时覆写对齐：先滚动备份整个旧文件为 {@code <name>.bak}（单份，插件从不
 * 读取，纯手工恢复物料），再原子写合并结果（模板内置段 + 原自定义段）。服主覆盖内置条目的
 * 正规姿势是在自定义段重复编写——解析器支持重复命令名后者覆盖前者。</p>
 *
 * <p>稳定性语义：备份写失败即中止本次同步（绝不无备份覆写）；任何异常保持原文件不动，
 * 解析继续用旧文档——降级 = 不同步，不是损坏。部署文件无分隔行（历史版本/误删）时
 * 备份后重建为全新模板并把旧内容整体追加到尾部，重复条目由后者覆盖语义自动收敛。</p>
 *
 * <p>部署文件固定为数据目录下的 {@code commands/commands.md}，模板按当前语言整文件选择（中文基线或
 * {@code i18n/<lang>/commands.md}）。切过语言后部署文件里的分隔行措辞与模板不同，精确锚点失配时按分隔样式行回退
 * （取第一条模板里没有的条目之前的最后一个），内置段整体换成新模板、自定义段保留；只有连分隔样式行都没有才走重建追加。</p>
 *
 * <p>隔离性：命令文档的读取全部经这一条精确路径，本目录无任何遍历逻辑，{@code .bak} 对解析/过滤/自检完全不可见。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-16
 */
public final class CommandDocumentSync {

    private static final String LOG_PREFIX = "命令文档";

    private CommandDocumentSync() {
    }

    /**
     * 让部署文件跟上当前语言的模板并解析，是命令文档的唯一加载入口。
     *
     * <p>部署文件存在时对齐内置段；不存在时，{@code createIfMissing} 为真就用当前语言的模板生成一份（启动时的首次生成），
     * 否则直接解析内存里的模板（reload 不落盘）。模板读取失败且部署文件不存在时得到空文档，由调用方的自检提示。</p>
     *
     * @param plugin          插件实例；为 {@code null}（单测环境）时返回空文档
     * @param createIfMissing 部署文件不存在时是否生成
     * @return 解析结果
     */
    public static CommandDocument load(KilacraftAI plugin, boolean createIfMissing) {
        if (plugin == null) {
            return CommandDocumentParser.parse("");
        }
        // 命令文档模板是整文件选择：中文读基线，其他语言读 catalog 里的 commands.md（缺则英文）
        ClassLoader loader = plugin.getClass().getClassLoader();
        String template = LanguageRegistry.current().sourceLanguage() ? ConfigResourceUtil.readResourceText(loader, "commands/commands.md") : ConfigResourceUtil.loadCatalogText(loader, "commands.md");
        Path deployedFile = plugin.getDataFolder().toPath().resolve("commands/commands.md");
        if (!Files.exists(deployedFile)) {
            if (!createIfMissing || template == null || template.isBlank()) {
                return CommandDocumentParser.parse(template);
            }
            try {
                ConfigResourceUtil.writeAtomically(deployedFile, template.getBytes(StandardCharsets.UTF_8));
            } catch (IOException e) {
                PluginLoggerUtil.warn(LOG_PREFIX, I18nService.tr("命令文档生成失败，本次使用内置模板: {}"), e.getMessage());
                return CommandDocumentParser.parse(template);
            }
        }
        sync(deployedFile, template);
        return CommandDocumentParser.parse(deployedFile);
    }

    /**
     * 同步部署文件与 jar 模板的内置段。
     *
     * @param deployedFile    部署文件路径（commands.md）
     * @param templateContent jar 内模板全文（UTF-8）；null 或空白时静默跳过
     */
    public static void sync(Path deployedFile, String templateContent) {
        if (deployedFile == null || templateContent == null || templateContent.isBlank()) {
            return;
        }
        try {
            doSync(deployedFile, templateContent);
        } catch (Exception e) {
            PluginLoggerUtil.warn(LOG_PREFIX, I18nService.tr("命令文档同步失败，保留原文件: {}"), e.getMessage());
        }
    }

    private static void doSync(Path deployedFile, String templateContent) throws IOException {
        if (!Files.exists(deployedFile)) {
            return;
        }
        List<String> templateLines = splitLines(templateContent);
        String anchor = extractAnchor(templateLines);
        if (anchor == null) {
            // 模板自身无分隔行属于打包错误，静默不动部署文件
            return;
        }

        String raw = Files.readString(deployedFile, StandardCharsets.UTF_8);
        List<String> deployedLines = splitLines(raw);
        String eol = detectEol(raw);

        int anchorIdx = indexOfAnchor(deployedLines, anchor);
        if (anchorIdx < 0) {
            // 精确锚点失配（切过语言后分隔行措辞不同）：按分隔样式行回退，内置段整体替换、自定义段保留
            anchorIdx = fallbackAnchorIndex(deployedLines, templateLines);
        }
        if (anchorIdx < 0) {
            rebuildWithAppend(deployedFile, templateLines, deployedLines, eol);
            return;
        }

        List<String> templateBuiltIn = templateLines.subList(0, templateLines.lastIndexOf(anchor) + 1);
        List<String> deployedBuiltIn = deployedLines.subList(0, anchorIdx + 1);
        if (deployedBuiltIn.equals(templateBuiltIn)) {
            return;
        }

        List<String> merged = new ArrayList<>(templateBuiltIn);
        merged.addAll(deployedLines.subList(anchorIdx + 1, deployedLines.size()));

        List<String> added = diffTitles(templateBuiltIn, deployedBuiltIn);
        List<String> removed = diffTitles(deployedBuiltIn, templateBuiltIn);
        backupThenWrite(deployedFile, merged, eol);
        logSync(added, removed);
    }

    /**
     * 无分隔行重建：备份旧文件 → 部署全新模板 → 旧内容整体追加尾部。
     */
    private static void rebuildWithAppend(Path deployedFile, List<String> templateLines, List<String> deployedLines, String eol) throws IOException {
        List<String> merged = new ArrayList<>(templateLines);
        if (!deployedLines.isEmpty()) {
            merged.add("");
            merged.addAll(deployedLines);
        }
        backupThenWrite(deployedFile, merged, eol);
        PluginLoggerUtil.warn(LOG_PREFIX, I18nService.tr("命令文档缺少内置分隔标记，已备份并重建，原内容已追加: {}"), deployedFile.getFileName().toString());
    }

    /**
     * 先滚动备份整个旧文件为 .bak（失败即中止，绝不无备份覆写），再原子写新内容。
     */
    private static void backupThenWrite(Path deployedFile, List<String> lines, String eol) throws IOException {
        Path backup = deployedFile.resolveSibling(deployedFile.getFileName().toString() + ".bak");
        Files.copy(deployedFile, backup, StandardCopyOption.REPLACE_EXISTING);

        Path tmp = deployedFile.resolveSibling(deployedFile.getFileName().toString() + ".tmp");
        Files.writeString(tmp, String.join(eol, lines) + eol, StandardCharsets.UTF_8);
        try {
            Files.move(tmp, deployedFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException atomicUnsupported) {
            // 个别文件系统不支持原子移动：退化为普通替换（内容已完整写入临时文件，仍防半写）
            Files.move(tmp, deployedFile, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void logSync(List<String> added, List<String> removed) {
        String sep = I18nService.tr("、");
        boolean hasAdded = !added.isEmpty();
        boolean hasRemoved = !removed.isEmpty();
        if (hasAdded && hasRemoved) {
            PluginLoggerUtil.info(LOG_PREFIX, I18nService.tr("命令文档内置段已同步：新增 {}，移除 {}"), String.join(sep, added), String.join(sep, removed));
        } else if (hasAdded) {
            PluginLoggerUtil.info(LOG_PREFIX, I18nService.tr("命令文档内置段已同步：新增 {}"), String.join(sep, added));
        } else if (hasRemoved) {
            PluginLoggerUtil.info(LOG_PREFIX, I18nService.tr("命令文档内置段已同步：移除 {}"), String.join(sep, removed));
        } else {
            PluginLoggerUtil.info(LOG_PREFIX, I18nService.tr("命令文档内置段已同步"));
        }
    }

    /**
     * 提取锚点：模板中最后一行 {@code # ============} 样式分隔行（中英文模板各自措辞，
     * 逐字取自模板故天然适配任意语言文件）。
     */
    private static String extractAnchor(List<String> templateLines) {
        String anchor = null;
        for (String line : templateLines) {
            if (isSeparatorLine(line)) {
                anchor = line;
            }
        }
        return anchor;
    }

    private static int indexOfAnchor(List<String> lines, String anchor) {
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).equals(anchor)) {
                return i;
            }
        }
        return -1;
    }

    /**
     * 精确锚点失配时的回退位置。切过语言或跨版本升级后，分隔行措辞与内置条目标题都可能不同：
     * 取「第一条不属于内置段的条目」之前的最后一个分隔样式行——自定义段里服主自己画的分隔线排在它之后，
     * 不会被误当成分界；没有这样的条目时取最后一个分隔样式行。
     *
     * <p>内置条目的判定不依赖完整标题逐字相等：模板里不同语言的参数占位符不同（如 {@code <序号>} 与
     * {@code <index>}），且旧版本部署文件可能带着已移除的内置命令。占位符归一后比较，或标题首词与模板
     * 内置命令同根（如 {@code kila}）的条目都视为内置段。</p>
     */
    private static int fallbackAnchorIndex(List<String> deployedLines, List<String> templateLines) {
        Set<String> builtInTitles = new HashSet<>();
        Set<String> builtInRoots = new HashSet<>();
        for (String line : templateLines) {
            String title = titleOf(line);
            if (title != null) {
                builtInTitles.add(normalizeTitle(title));
                builtInRoots.add(commandRoot(title));
            }
        }
        int lastSeparator = -1;
        for (int i = 0; i < deployedLines.size(); i++) {
            if (isSeparatorLine(deployedLines.get(i))) {
                lastSeparator = i;
            }
            String title = titleOf(deployedLines.get(i));
            if (title != null && !builtInTitles.contains(normalizeTitle(title)) && !builtInRoots.contains(commandRoot(title))) {
                return lastSeparator;
            }
        }
        return lastSeparator;
    }

    private static String commandRoot(String title) {
        int space = title.indexOf(' ');
        return space < 0 ? title : title.substring(0, space);
    }

    /**
     * 归一参数占位符：{@code <序号>}/{@code <index>}、{@code [页码]}/{@code [page]} 都收敛为 {@code *}。
     */
    private static String normalizeTitle(String title) {
        return title.replaceAll("[<\\[][^<>\\[\\]]*[>\\]]", "*");
    }

    private static boolean isSeparatorLine(String line) {
        String t = line.trim();
        return t.startsWith("# ============") && t.endsWith("============");
    }

    /**
     * 条目标题差集：from 有 to 无（保持出现顺序）。用于日志呈现新增/移除清单。
     */
    private static List<String> diffTitles(List<String> from, List<String> to) {
        LinkedHashSet<String> toTitles = new LinkedHashSet<>();
        for (String line : to) {
            String title = titleOf(line);
            if (title != null) {
                toTitles.add(title);
            }
        }
        List<String> result = new ArrayList<>();
        for (String line : from) {
            String title = titleOf(line);
            if (title != null && !toTitles.contains(title)) {
                result.add(title);
            }
        }
        return result;
    }

    private static String titleOf(String line) {
        String t = line.trim();
        if (!t.startsWith("## ")) {
            return null;
        }
        String title = t.substring(3).trim();
        return title.isEmpty() ? null : title;
    }

    private static List<String> splitLines(String content) {
        return content.lines().map(CommandDocumentSync::stripCarriageReturn).toList();
    }

    private static String stripCarriageReturn(String line) {
        return line.endsWith("\r") ? line.substring(0, line.length() - 1) : line;
    }

    private static String detectEol(String content) {
        int crlf = content.indexOf("\r\n");
        if (crlf >= 0) {
            return "\r\n";
        }
        return content.indexOf('\n') >= 0 ? "\n" : "\r\n";
    }
}
