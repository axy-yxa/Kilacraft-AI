package com.zm.kilacraftAI.skills.framework;

import com.zm.kilacraftAI.i18n.I18nService;

import java.util.ArrayList;
import java.util.List;

/**
 * 证据预算治理——{@code SkillResult.evidence} 通道的容量控制单点（框架内部，不进 SPI jar）。
 *
 * <p>两层预算：单步封顶在 StepEvent / StepResult 构造点应用（存储/展示/事件侧硬顶，
 * 防单个技能占满全局与第三方无界注入）；全局预算在裁决/二次分析组装输入时应用
 * （水位法公平分摊）。数值为代码常量、有意不进配置——调整走改码。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-26
 */
public final class EvidenceBudget {

    /**
     * 裁决/二次分析组装输入时全部证据的总字符预算
     */
    public static final int GLOBAL_PROMPT_BUDGET = 4000;

    /**
     * 单步证据封顶（StepEvent / StepResult 构造点硬顶）
     */
    public static final int PER_STEP_CAP = 2000;

    private EvidenceBudget() {
    }

    /**
     * 单步封顶：超长截断并标注。null / 空白原样返回；输出长度不超过 {@link #PER_STEP_CAP}
     * （截断标注占用封顶额度内空间，保证幂等——重复封顶不二次截断）。
     *
     * @param evidence 原始证据
     * @return 封顶后的证据
     */
    public static String capForStep(String evidence) {
        if (evidence == null || evidence.length() <= PER_STEP_CAP) {
            return evidence;
        }
        String marker = I18nService.tr("[证据已截断]");
        return evidence.substring(0, PER_STEP_CAP - marker.length()) + marker;
    }

    /**
     * 全局预算水位分配：给每条证据计算可进提示词的长度。
     *
     * <p>总量不超预算时全量放行；超限时水位法分摊——短者保全、剩余额度均分给长者，
     * 避免按比例截断把短证据掐成碎片。无证据项恒为 0。</p>
     *
     * @param evidences 与步骤等长的证据列表（可含 null）
     * @return 与入参等长的额度数组
     */
    public static int[] allocateShares(List<String> evidences) {
        int n = evidences.size();
        int[] shares = new int[n];
        int[] lengths = new int[n];
        int total = 0;
        for (int i = 0; i < n; i++) {
            String e = evidences.get(i);
            lengths[i] = e == null || e.isBlank() ? 0 : e.length();
            total += lengths[i];
        }
        if (total <= GLOBAL_PROMPT_BUDGET) {
            System.arraycopy(lengths, 0, shares, 0, n);
            return shares;
        }
        // 水位法：每轮把「长度 ≤ 当前公平份额」的证据全量放行并释放额度，
        // 直到剩余证据全部超份额（各得份额，可能为 0）
        int remaining = GLOBAL_PROMPT_BUDGET;
        List<Integer> pending = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            if (lengths[i] > 0) pending.add(i);
        }
        while (!pending.isEmpty()) {
            int fair = remaining / pending.size();
            boolean released = false;
            for (int i : new ArrayList<>(pending)) {
                if (lengths[i] <= fair) {
                    shares[i] = lengths[i];
                    remaining -= lengths[i];
                    pending.remove((Integer) i);
                    released = true;
                }
            }
            if (!released) {
                for (int i : pending) shares[i] = fair;
                break;
            }
        }
        return shares;
    }

    /**
     * 按分配额度把单步证据追加进步骤行之后（裁决输入与二次分析 [执行结果] 共用格式，
     * 保证两消费者对同一证据的呈现一致）。调用方步骤行须以换行结尾，本方法不补前导换行。
     *
     * @param sb       组装中的提示词
     * @param evidence 单步证据（StepResult.evidence，已单步封顶）
     * @param allowed  {@link #allocateShares} 分配的额度（0 或证据为空时不追加）
     */
    public static void appendStepEvidence(StringBuilder sb, String evidence, int allowed) {
        if (evidence == null || evidence.isBlank() || allowed <= 0) {
            return;
        }
        sb.append("  └ ").append(I18nService.tr("证据")).append(": ");
        if (evidence.length() <= allowed) {
            sb.append(evidence);
        } else {
            String marker = I18nService.tr("[证据已截断]");
            sb.append(evidence, 0, Math.max(0, allowed - marker.length())).append(marker);
        }
        sb.append("\n");
    }
}
