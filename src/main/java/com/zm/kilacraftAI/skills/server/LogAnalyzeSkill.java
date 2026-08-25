package com.zm.kilacraftAI.skills.server;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.enums.PluginPermissionEnum;
import com.zm.kilacraftAI.compat.folia.FoliaCompat;
import com.zm.kilacraftAI.config.ConfigManager;
import com.zm.kilacraftAI.config.SkillConfigManager;
import com.zm.kilacraftAI.i18n.I18nService;
import com.zm.kilacraftAI.service.fileops.FileOpsException;
import com.zm.kilacraftAI.service.fileops.SandboxedFileAccess;
import com.zm.kilacraftAI.service.fileops.SensitiveItemProtector;
import com.zm.kilacraftAI.skills.framework.*;
import org.bukkit.entity.Player;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

/**
 * 服务器日志分析技能（服主级运维，纯只读）。
 *
 * <p>在 file_ops 沙箱底座之上提供日志域语义入口：时间窗跨文件检索（latest.log 与
 * 日期轮转的 .gz）、日志尾部读取。message 按诊断级证据规范组织——摘要在前，
 * 原文摘录（敏感项掩码、带 file:line 锚点）以「── 证据 ──」分隔在后；证据块即
 * evidence 通道落地后的载荷形态，迁移时原样平移。崩溃报告不在此解析——它是普通
 * 文本文件，由 file_ops 通用读取（日志检索可索引到其路径，编排循环内自取）。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-25
 */
public class LogAnalyzeSkill implements Skill {

    /**
     * 技能名（LLM 意图识别的身份标识）
     */
    public static final String SKILL_NAME = "log_analyze";

    /**
     * message 内证据摘录行数上限（超出只计数不展开；data 不受此限）
     */
    private static final int EVIDENCE_LINES_IN_MESSAGE = 40;
    /**
     * 单条证据行字符上限
     */
    private static final int EVIDENCE_LINE_CHARS = 200;
    /**
     * 时间窗内最多扫描的日志文件数（含轮转 .gz）
     */
    private static final int MAX_LOG_FILES = 10;

    /**
     * 日志级别提取——兼容 Paper {@code [HH:mm:ss] [Thread/INFO]:} 与 Spigot {@code [HH:mm:ss INFO]:}
     */
    private static final Pattern LEVEL_PATTERN = Pattern.compile("^\\[\\d{1,2}:\\d{2}:\\d{2}(?:\\]\\s*\\[(?:[^/\\]]+/)?|\\s+)(ERROR|WARN|INFO|DEBUG|TRACE|FATAL)\\]");
    private static final Set<String> VALID_LEVELS = Set.of("ERROR", "WARN", "INFO", "DEBUG");
    private static final Pattern ROTATED_LOG_PATTERN = Pattern.compile("^(\\d{4}-\\d{2}-\\d{2})-\\d+\\.log(\\.gz)?$");
    private static final Pattern WINDOW_PATTERN = Pattern.compile("(?i)^(\\d{1,3})([hd])$");

    private final SkillConfigManager configManager;

    public LogAnalyzeSkill() {
        SkillConfigManager cm = SkillConfigManager.getInstance();
        this.configManager = cm;
        if (cm != null && cm.getSkillConfig(this) == null) {
            cm.saveDefaultSkillConfig(this);
            cm.loadSingleSkillConfig(this);
        }
    }

    private SkillConfig getConfig() {
        return configManager != null ? configManager.getSkillConfig(this) : null;
    }

    @Override
    public String getName() {
        return SKILL_NAME;
    }

    @Override
    public String getRequiredPermission() {
        return PluginPermissionEnum.SERVER_FILE_READ.getNode();
    }

    @Override
    public boolean isAvailable(SkillContext context) {
        ConfigManager cm = KilacraftAI.getInstance() != null ? KilacraftAI.getInstance().getConfigManager() : null;
        return cm == null || cm.isServerOpsEnabled();
    }

    @Override
    public String getDescription() {
        SkillConfig config = getConfig();
        return (config != null && !config.getDescription().isEmpty()) ? config.getDescription() : null;
    }

    @Override
    public Map<String, String> getActions() {
        SkillConfig config = getConfig();
        return (config != null && config.getActionDescriptions() != null) ? new LinkedHashMap<>(config.getActionDescriptions()) : Collections.emptyMap();
    }

    @Override
    public List<String> getHints() {
        SkillConfig config = getConfig();
        return (config != null && config.getHints() != null) ? new ArrayList<>(config.getHints()) : Collections.emptyList();
    }

    @Override
    public CompletableFuture<SkillResult> execute(SkillContext context) {
        Player player = context.getPlayer();
        if (player == null) {
            return completedFailure(I18nService.tr("此功能仅限玩家使用"));
        }
        if (!player.hasPermission(getRequiredPermission())) {
            return completedFailure(I18nService.tr("你没有权限使用此功能: {}", getRequiredPermission()));
        }
        String action = context.getAction();
        return switch (action == null ? "" : action) {
            case "search" -> doSearch(context);
            case "tail" -> doTail(context);
            default -> completedFailure(I18nService.tr("未知动作: {}", action));
        };
    }

    record Components(SandboxedFileAccess sandbox, SensitiveItemProtector protector) {
    }

    private record LogHit(String file, int line, String text) {
    }

    private record TailLine(int number, String text) {
    }

    /**
     * 每次执行按当前配置构建（热重载友好）。沙箱白名单与 file_ops 同源。
     */
    Components componentsConfig() {
        KilacraftAI plugin = KilacraftAI.getInstance();
        ConfigManager cm = plugin != null ? plugin.getConfigManager() : null;
        List<String> dirs = cm != null ? cm.getServerOpsAllowedDirs() : List.of("plugins", "logs", "crash-reports");
        Path dataFolder = plugin != null ? plugin.getDataFolder().toPath() : Path.of("plugins/Kilacraft-AI");
        Path serverRoot = FileOpsSkill.resolveServerRoot(plugin, dataFolder);
        SensitiveItemProtector protector = new SensitiveItemProtector(cm != null ? cm.getServerOpsSensitiveKeys() : SensitiveItemProtector.DEFAULT_SENSITIVE_KEYS);
        return new Components(new SandboxedFileAccess(serverRoot, dirs), protector);
    }

    private CompletableFuture<SkillResult> doSearch(SkillContext context) {
        String pattern = SkillEntityHelper.getString(context, "pattern");
        String rawLevel = SkillEntityHelper.getString(context, "level");
        String window = SkillEntityHelper.getString(context, "window", "24h");
        int maxResults = SkillEntityHelper.getIntClamped(context, "max_results", 20, 1, 100);
        String level = null;
        if (rawLevel != null) {
            level = rawLevel.trim().toUpperCase(Locale.ROOT);
            if (!VALID_LEVELS.contains(level)) {
                return completedFailure(I18nService.tr("无效的日志级别: {}（取值 ERROR/WARN/INFO/DEBUG）", rawLevel));
            }
        }
        if (pattern == null && level == null) {
            return completedFailure(I18nService.tr("至少提供搜索关键词（pattern）或日志级别（level）之一"));
        }
        long windowHours = parseWindowHours(window);
        if (windowHours <= 0) {
            return completedFailure(I18nService.tr("无效的时间窗格式: {}（如 24h、3d）", window));
        }
        String needle = pattern == null ? null : pattern.toLowerCase(Locale.ROOT);
        String levelFilter = level;
        return CompletableFuture.supplyAsync(() -> {
            Components c = componentsConfig();
            try {
                Path logsDir = c.sandbox().resolveRead("logs");
                if (!Files.isDirectory(logsDir)) {
                    return SkillResult.failure(I18nService.tr("日志目录不可访问: logs"));
                }
                List<Path> files = selectLogFiles(logsDir, windowHours);
                if (files.isEmpty()) {
                    return SkillResult.failure(I18nService.tr("时间窗 {} 内没有可读的日志文件", window));
                }
                List<LogHit> hits = new ArrayList<>();
                int filesScanned = 0;
                scan:
                for (Path f : files) {
                    filesScanned++;
                    try (BufferedReader reader = openLogReader(f)) {
                        String line;
                        int lineNo = 0;
                        while ((line = reader.readLine()) != null) {
                            lineNo++;
                            if (levelFilter != null && !levelFilter.equals(extractLevel(line))) {
                                continue;
                            }
                            if (needle != null && !line.toLowerCase(Locale.ROOT).contains(needle)) {
                                continue;
                            }
                            hits.add(new LogHit("logs/" + f.getFileName(), lineNo, truncate(c.protector().mask(line), EVIDENCE_LINE_CHARS)));
                            if (hits.size() >= maxResults) {
                                break scan;
                            }
                        }
                    }
                }
                Map<String, Object> data = new LinkedHashMap<>();
                List<Map<String, Object>> matchList = new ArrayList<>();
                for (LogHit hit : hits) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("file", hit.file());
                    m.put("line", hit.line());
                    m.put("text", hit.text());
                    matchList.add(m);
                }
                data.put("matches", matchList);
                data.put("match_count", matchList.size());
                data.put("files_searched", filesScanned);
                data.put("truncated", matchList.size() >= maxResults);
                if (hits.isEmpty()) {
                    return SkillResult.success(I18nService.tr("时间窗 {} 内未命中任何日志行", window), data);
                }
                String summary;
                if (pattern != null && levelFilter != null) {
                    summary = I18nService.tr("时间窗 {} 内搜索日志「{}」（级别 {}）：命中 {} 处（扫描 {} 个日志文件）", window, pattern, levelFilter, hits.size(), filesScanned);
                } else if (pattern != null) {
                    summary = I18nService.tr("时间窗 {} 内搜索日志「{}」：命中 {} 处（扫描 {} 个日志文件）", window, pattern, hits.size(), filesScanned);
                } else {
                    summary = I18nService.tr("时间窗 {} 内级别 {} 日志：命中 {} 处（扫描 {} 个日志文件）", window, levelFilter, hits.size(), filesScanned);
                }
                StringBuilder evidence = new StringBuilder();
                int shown = 0;
                for (LogHit hit : hits) {
                    if (shown++ >= EVIDENCE_LINES_IN_MESSAGE) {
                        break;
                    }
                    evidence.append('[').append(hit.file()).append(':').append(hit.line()).append("] ").append(hit.text()).append('\n');
                }
                String message = summary + "\n" + I18nService.tr("── 证据 ──") + "\n" + evidence.substring(0, evidence.length() - 1);
                if (hits.size() > EVIDENCE_LINES_IN_MESSAGE) {
                    message += "\n" + I18nService.tr("（另有 {} 处命中未展开）", hits.size() - EVIDENCE_LINES_IN_MESSAGE);
                }
                return SkillResult.success(message, data);
            } catch (FileOpsException e) {
                return SkillResult.failure(e.getMessage());
            } catch (IOException e) {
                return SkillResult.failure(I18nService.tr("读取日志失败: {}", e.getMessage()));
            }
        }, FoliaCompat.getIOPool());
    }

    private CompletableFuture<SkillResult> doTail(SkillContext context) {
        String file = SkillEntityHelper.getString(context, "file", "latest.log");
        int lines = SkillEntityHelper.getIntClamped(context, "lines", 50, 10, 200);
        if (isUnsafeName(file)) {
            return completedFailure(I18nService.tr("日志文件名不支持路径分隔符: {}", file));
        }
        return CompletableFuture.supplyAsync(() -> {
            Components c = componentsConfig();
            try {
                Path target = c.sandbox().resolveRead("logs/" + file);
                if (!Files.isRegularFile(target)) {
                    return SkillResult.failure(I18nService.tr("日志文件不存在: {}（可用 latest.log 或 logs 目录下日期命名的轮转日志）", file));
                }
                // 单遍扫描保留最后 N 行（带真实行号），避免为求 offset 两遍读全文件
                ArrayDeque<TailLine> windowLines = new ArrayDeque<>();
                int total = 0;
                try (BufferedReader reader = openLogReader(target)) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        total++;
                        windowLines.addLast(new TailLine(total, truncate(c.protector().mask(line), EVIDENCE_LINE_CHARS)));
                        while (windowLines.size() > lines) {
                            windowLines.removeFirst();
                        }
                    }
                }
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("file", file);
                data.put("total_lines", total);
                data.put("start_line", windowLines.isEmpty() ? 0 : windowLines.peekFirst().number());
                data.put("end_line", windowLines.isEmpty() ? 0 : windowLines.peekLast().number());
                data.put("truncated", total > lines);
                if (windowLines.isEmpty()) {
                    return SkillResult.success(I18nService.tr("日志 {} 为空文件", file), data);
                }
                StringBuilder sb = new StringBuilder();
                for (TailLine tl : windowLines) {
                    sb.append(String.format("%5d | %s", tl.number(), tl.text())).append('\n');
                }
                String message = I18nService.tr("日志 {} 尾部 {} 行（共 {} 行）：\n{}", file, windowLines.size(), total, sb.substring(0, sb.length() - 1));
                return SkillResult.success(message, data);
            } catch (FileOpsException e) {
                return SkillResult.failure(e.getMessage());
            } catch (IOException e) {
                return SkillResult.failure(I18nService.tr("读取日志失败: {}", e.getMessage()));
            }
        }, FoliaCompat.getIOPool());
    }

    /**
     * 时间窗选取日志文件：latest.log（当前会话）恒入，轮转日志按文件名日期不早于窗口起点，
     * 新者在前。时间窗按文件粒度生效（日志行只含时分秒，无日期可裁）。
     */
    private List<Path> selectLogFiles(Path logsDir, long windowHours) throws IOException {
        List<Path> result = new ArrayList<>();
        Path latest = logsDir.resolve("latest.log");
        if (Files.isRegularFile(latest)) {
            result.add(latest);
        }
        LocalDate cutoff = LocalDateTime.now().minusHours(windowHours).toLocalDate();
        List<Path> rotated = new ArrayList<>();
        try (var stream = Files.list(logsDir)) {
            for (Path p : stream.toList()) {
                Matcher m = ROTATED_LOG_PATTERN.matcher(p.getFileName().toString());
                if (!m.matches()) {
                    continue;
                }
                LocalDate date;
                try {
                    date = LocalDate.parse(m.group(1));
                } catch (Exception e) {
                    continue;
                }
                if (!date.isBefore(cutoff)) {
                    rotated.add(p);
                }
            }
        }
        rotated.sort(Comparator.comparing((Path p) -> p.getFileName().toString()).reversed());
        for (Path p : rotated) {
            if (result.size() >= MAX_LOG_FILES) {
                break;
            }
            result.add(p);
        }
        return result;
    }

    private static String extractLevel(String line) {
        Matcher m = LEVEL_PATTERN.matcher(line);
        return m.find() ? m.group(1) : null;
    }

    private static long parseWindowHours(String window) {
        Matcher m = WINDOW_PATTERN.matcher(window == null ? "" : window.trim());
        if (!m.matches()) {
            return -1;
        }
        long hours = Long.parseLong(m.group(1)) * ("d".equalsIgnoreCase(m.group(2)) ? 24 : 1);
        return hours >= 1 && hours <= 720 ? hours : -1;
    }

    /**
     * file 参数只允许 logs 目录下的裸文件名——路径分隔符与上跳会在拼路径时越出日志域
     */
    private static boolean isUnsafeName(String name) {
        return name.contains("/") || name.contains("\\") || name.contains("..");
    }

    private static BufferedReader openLogReader(Path file) throws IOException {
        InputStream input = Files.newInputStream(file);
        if (file.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".gz")) {
            input = new GZIPInputStream(input);
        }
        return new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8));
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max) + "...";
    }

    private static CompletableFuture<SkillResult> completedFailure(String message) {
        return CompletableFuture.completedFuture(SkillResult.failure(message));
    }
}
