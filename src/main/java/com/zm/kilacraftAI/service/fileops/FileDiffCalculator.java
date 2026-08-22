package com.zm.kilacraftAI.service.fileops;

import java.util.ArrayList;
import java.util.List;

/**
 * 统一 diff 计算器——文件变更对比的单一真源（命令行文本渲染与 Mod 面板结构化展示共用）。
 *
 * <p>行级 LCS diff：<b>前缀/后缀裁剪</b>压缩对比区（补丁型变更常见形态），中间区走
 * 经典 DP（乘积 ≤ {@link #MAX_DIFF_CELLS} 4M 时精确，超出降级为头尾摘要）。产出结构化
 * 行序列（类型 + 新旧行号 + 文本），{@link #renderText} 渲染为 {@code -/+/空格} 前缀文本
 * （截断 {@code maxLines} 行并标注省略）。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-18
 */
public final class FileDiffCalculator {

    /**
     * 精确 diff 的 DP 单元格上限（超出降级头尾摘要，防大文件 O(n·m) 内存爆炸）。
     */
    private static final int MAX_DIFF_CELLS = 4_000_000;

    /**
     * 结构化 diff 行类型
     */
    public enum DiffType {CONTEXT, REMOVE, ADD}

    /**
     * 结构化 diff 行（oldLine/newLine 为 1 起始行号；对应侧不存在为 null）。
     */
    public record DiffLine(DiffType type, Integer oldLine, Integer newLine, String text) {
    }

    /**
     * 文本渲染结果（截断后；truncated 表示超过 maxLines 被省略）。
     */
    public record RenderedDiff(String text, boolean truncated) {
    }

    private FileDiffCalculator() {
    }

    /**
     * 计算行级 diff。
     *
     * @param contextLines 变更块前后保留的上下文行数（0 表示纯变更行）
     * @param maxBlocks    最多输出的变更块数（超出的块合并截断）
     */
    public static List<DiffLine> diff(String oldText, String newText, int contextLines, int maxBlocks) {
        String[] oldLines = splitLines(oldText);
        String[] newLines = splitLines(newText);
        List<DiffLine> raw = lcsDiff(oldLines, newLines);
        if (raw.isEmpty()) {
            return raw;
        }
        return applyContext(raw, oldLines, newLines, contextLines, maxBlocks);
    }

    /**
     * 渲染为 -/+/空格 前缀文本（供确认消息、diff_summary 落库）。截断从头部保留 maxLines 行。
     */
    public static RenderedDiff renderText(String oldText, String newText, int contextLines, int maxLines) {
        List<DiffLine> lines = diff(oldText, newText, contextLines, 8);
        StringBuilder sb = new StringBuilder();
        boolean truncated = false;
        int emitted = 0;
        for (DiffLine line : lines) {
            if (emitted >= maxLines) {
                truncated = true;
                break;
            }
            sb.append(switch (line.type()) {
                case CONTEXT -> "  ";
                case REMOVE -> "- ";
                case ADD -> "+ ";
            }).append(line.text()).append('\n');
            emitted++;
        }
        if (sb.length() > 0) {
            sb.setLength(sb.length() - 1);
        }
        return new RenderedDiff(sb.toString(), truncated);
    }

    private static String[] splitLines(String text) {
        if (text == null || text.isEmpty()) {
            return new String[0];
        }
        return text.split("\n", -1);
    }

    /**
     * LCS diff：前缀/后缀裁剪 + 中间区 DP。相同文件（全等）返回空序列。
     */
    private static List<DiffLine> lcsDiff(String[] oldLines, String[] newLines) {
        int n = oldLines.length;
        int m = newLines.length;
        int prefix = 0;
        while (prefix < n && prefix < m && oldLines[prefix].equals(newLines[prefix])) {
            prefix++;
        }
        int suffix = 0;
        while (suffix < n - prefix && suffix < m - prefix && oldLines[n - 1 - suffix].equals(newLines[m - 1 - suffix])) {
            suffix++;
        }
        int oldMid = n - prefix - suffix;
        int newMid = m - prefix - suffix;
        List<DiffLine> result = new ArrayList<>();
        if (oldMid == 0 && newMid == 0) {
            return result;
        }
        // 中间区超预算：降级为「变更区整段替换」（保前缀/后缀正确，中间不再细分）
        if ((long) oldMid * newMid > MAX_DIFF_CELLS) {
            for (int i = prefix; i < n - suffix; i++) {
                result.add(new DiffLine(DiffType.REMOVE, i + 1, null, oldLines[i]));
            }
            for (int i = prefix; i < m - suffix; i++) {
                result.add(new DiffLine(DiffType.ADD, null, i + 1, newLines[i]));
            }
            return result;
        }
        // DP LCS + 回溯（保留原顺序的编辑脚本）
        int[][] dp = new int[oldMid + 1][newMid + 1];
        for (int i = 1; i <= oldMid; i++) {
            for (int j = 1; j <= newMid; j++) {
                dp[i][j] = oldLines[prefix + i - 1].equals(newLines[prefix + j - 1]) ? dp[i - 1][j - 1] + 1 : Math.max(dp[i - 1][j], dp[i][j - 1]);
            }
        }
        List<DiffLine> reversed = new ArrayList<>();
        int i = oldMid;
        int j = newMid;
        while (i > 0 || j > 0) {
            if (i > 0 && j > 0 && oldLines[prefix + i - 1].equals(newLines[prefix + j - 1])) {
                reversed.add(new DiffLine(DiffType.CONTEXT, prefix + i, prefix + j, oldLines[prefix + i - 1]));
                i--;
                j--;
            } else if (j > 0 && (i == 0 || dp[i][j - 1] >= dp[i - 1][j])) {
                reversed.add(new DiffLine(DiffType.ADD, null, prefix + j, newLines[prefix + j - 1]));
                j--;
            } else {
                reversed.add(new DiffLine(DiffType.REMOVE, prefix + i, null, oldLines[prefix + i - 1]));
                i--;
            }
        }
        for (int k = reversed.size() - 1; k >= 0; k--) {
            result.add(reversed.get(k));
        }
        return result;
    }

    /**
     * 变更块加上下文行（REMOVE/ADD 均计入块边界）：块首前导 + 块尾尾随，游标去重
     * （raw 内的 CONTEXT 行已覆盖的区域不再补），块数超 maxBlocks 时后续省略为标记行。
     */
    private static List<DiffLine> applyContext(List<DiffLine> raw, String[] oldLines, String[] newLines, int contextLines, int maxBlocks) {
        List<DiffLine> result = new ArrayList<>();
        int blockCount = 0;
        boolean inChange = false;
        Integer lastOldCovered = null;
        Integer lastBlockAnchor = null;
        boolean lastChangeFromOld = true;
        for (DiffLine line : raw) {
            if (line.type() == DiffType.CONTEXT) {
                result.add(line);
                lastOldCovered = line.oldLine();
                inChange = false;
                continue;
            }
            if (!inChange) {
                blockCount++;
                if (blockCount > maxBlocks) {
                    result.add(new DiffLine(DiffType.CONTEXT, null, null, "…（其余变更已省略）"));
                    return result;
                }
                inChange = true;
                Integer anchor = line.oldLine() != null ? line.oldLine() : line.newLine();
                if (anchor != null && contextLines > 0) {
                    for (int c = Math.max(1, anchor - contextLines); c < anchor; c++) {
                        if (c <= oldLines.length && (lastOldCovered == null || c > lastOldCovered)) {
                            result.add(new DiffLine(DiffType.CONTEXT, c, null, oldLines[c - 1]));
                        }
                    }
                }
            }
            result.add(line);
            lastBlockAnchor = line.oldLine() != null ? line.oldLine() : line.newLine();
            lastChangeFromOld = line.oldLine() != null;
        }
        // 块尾尾随上下文（仅当最后一行是变更行——raw 以 CONTEXT 结尾时无需补）
        if (lastBlockAnchor != null && contextLines > 0 && !result.isEmpty() && result.get(result.size() - 1).type() != DiffType.CONTEXT) {
            String[] trailingSource = lastChangeFromOld ? oldLines : newLines;
            for (int c = lastBlockAnchor + 1; c <= lastBlockAnchor + contextLines && c <= trailingSource.length; c++) {
                result.add(new DiffLine(DiffType.CONTEXT, lastChangeFromOld ? c : null, lastChangeFromOld ? null : c, trailingSource[c - 1]));
            }
        }
        return result;
    }
}
