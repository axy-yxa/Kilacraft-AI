package com.zm.kilacraftAI.service.command;

import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.i18n.I18nService;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * 命令文档内置段同步器：部署文件与 jar 模板对齐。
 *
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
 * <p>隔离性：命令文档的读取全部经精确文件名路径（{@code CommandSkill.resolveCommandDocPath}），
 * 本目录无任何遍历逻辑，{@code .bak} 对解析/过滤/自检完全不可见。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-16
 */
public final class CommandDocumentSync {

    private static final String LOG_PREFIX = "命令文档";

    private CommandDocumentSync() {
    }

    /**
     * 同步部署文件与 jar 模板的内置段。
     *
     * @param deployedFile    部署文件路径（commands.md / commands_语言.md）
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

    /**
     * 读取模板资源流为全文。
     *
     * @param resourceStream jar 资源流（如经 {@code plugin.getResource} 打开）；null 返回 null
     * @return 模板内容；读取失败返回 null（调用方按降级处理）
     */
    public static String loadTemplate(InputStream resourceStream) {
        if (resourceStream == null) {
            return null;
        }
        try (InputStream in = resourceStream) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            PluginLoggerUtil.warn(LOG_PREFIX, I18nService.tr("命令文档同步失败，保留原文件: {}"), e.getMessage());
            return null;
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
