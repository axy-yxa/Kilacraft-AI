package com.zm.kilacraftAI.service.fileops;

import com.zm.kilacraftAI.i18n.I18nService;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 沙箱化文件路径校验（五步校验链）——文件原语的唯一路径防线。
 *
 * <p>校验对象是「实际生效的路径」（realpath 解析后的），而非请求字符串：校验一次、访问另一次的
 * 两个路径必须一致，从根上消除符号链接 TOCTOU 窗口。</p>
 *
 * <p>五步链：
 * ①空字节与非法输入检查；②相对路径以服务器根解析 + normalize（{@code ..} 逃逸在此消化）；
 * ③段级白名单前缀（{@link Path#startsWith} 按路径元素比较，非字符串前缀——
 * {@code /allow} 不会误匹配 {@code /allow2}）；④已存在路径 realpath 解析后二次白名单校验
 * （符号链接落地为真实路径再判界，防符号链接攻击）；⑤写操作目标不存在时校验其父目录的
 * realpath（新文件校验落点目录）。白名单根自身构造时也做 realpath（处理系统级链接）。</p>
 *
 * <p>Windows 注意：NTFS 大小写不敏感使 startsWith 偏安全方向（可能放过大小写变体，但不会
 * 误拒合法路径）；被进程持有的文件 move/delete 失败由调用方按 IOException 降级处理。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-18
 */
public final class SandboxedFileAccess {

    private final Path baseDir;
    private final List<Path> allowedRoots;
    private final List<Path> protectedRoots;

    /**
     * @param baseDir      服务器根目录（相对路径的解析基准，如 {@code plugins/xxx/config.yml}）
     * @param allowedRoots 白名单根（绝对或相对 baseDir；构造时 normalize + realpath）
     */
    public SandboxedFileAccess(Path baseDir, List<String> allowedRoots) {
        this(baseDir, allowedRoots, List.of());
    }

    /**
     * 构造带内部目录排除的沙箱。protectedRoots 优先于 allowedRoots，防止备份/临时文件
     * 因落在 plugins 目录下而重新暴露给文件原语。
     */
    public SandboxedFileAccess(Path baseDir, List<String> allowedRoots, List<Path> protectedRoots) {
        this.baseDir = baseDir.toAbsolutePath().normalize();
        this.allowedRoots = resolveRoots(allowedRoots);
        this.protectedRoots = protectedRoots == null ? List.of() : protectedRoots.stream().map(SandboxedFileAccess::realPathOrNormalized).toList();
    }

    private List<Path> resolveRoots(List<String> roots) {
        List<Path> resolvedRoots = new ArrayList<>();
        if (roots == null) {
            return List.of();
        }
        for (String root : roots) {
            if (root == null || root.isBlank()) {
                continue;
            }
            resolvedRoots.add(realPathOrNormalized(resolveAgainstBase(root)));
        }
        return List.copyOf(resolvedRoots);
    }

    /**
     * 校验读路径（目标必须存在于白名单内——读不存在的文件由调用方按业务语义报错，
     * 本方法只负责越界拒绝）。
     *
     * @return realpath 解析后的实际路径
     * @throws FileOpsException 越界 / 非法输入 / 符号链接逃逸
     */
    public Path resolveRead(String rawPath) {
        Path normalized = validateWithinRoots(rawPath);
        if (!Files.exists(normalized)) {
            return normalized;
        }
        Path real = toRealPathSafely(normalized);
        requireWithinRoots(real, I18nService.tr("符号链接解析后的真实路径越界: {}", real));
        return real;
    }

    /**
     * 校验写路径：目标已存在时走 realpath 二次校验；目标不存在时校验父目录 realpath
     * （新文件的落点目录必须真实在界内），不创建缺失目录（v1 不做 mkdirs）。
     *
     * @return 实际写入路径
     * @throws FileOpsException 越界 / 非法输入 / 符号链接逃逸 / 父目录缺失
     */
    public Path resolveWrite(String rawPath) {
        Path normalized = validateWithinRoots(rawPath);
        if (Files.exists(normalized)) {
            Path real = toRealPathSafely(normalized);
            requireWithinRoots(real, I18nService.tr("符号链接解析后的真实路径越界: {}", real));
            return real;
        }
        Path parent = normalized.getParent();
        if (parent == null || !Files.isDirectory(parent)) {
            throw new FileOpsException(I18nService.tr("写入目标的父目录不存在: {}", normalized));
        }
        Path realParent = toRealPathSafely(parent);
        requireWithinRoots(realParent, I18nService.tr("写入目标父目录的真实路径越界: {}", realParent));
        return normalized;
    }

    private Path validateWithinRoots(String rawPath) {
        if (rawPath == null || rawPath.isBlank() || rawPath.indexOf('\0') >= 0) {
            throw new FileOpsException(I18nService.tr("路径为空或包含非法字符"));
        }
        Path normalized = resolveAgainstBase(rawPath);
        requireWithinRoots(normalized, I18nService.tr("路径不在允许的目录白名单内: {}", normalized));
        return normalized;
    }

    private void requireWithinRoots(Path path, String message) {
        for (Path protectedRoot : protectedRoots) {
            if (path.startsWith(protectedRoot)) {
                throw new FileOpsException(I18nService.tr("路径属于内部受保护目录，禁止通过文件原语访问: {}", path));
            }
        }
        for (Path root : allowedRoots) {
            if (path.startsWith(root)) {
                return;
            }
        }
        throw new FileOpsException(message);
    }

    private Path resolveAgainstBase(String raw) {
        Path p = Path.of(raw);
        if (p.isAbsolute()) {
            return p.normalize();
        }
        return baseDir.resolve(raw).normalize();
    }

    private static Path toRealPathSafely(Path path) {
        try {
            return path.toRealPath();
        } catch (IOException e) {
            throw new FileOpsException(I18nService.tr("路径解析失败: {}"), e);
        }
    }

    private static Path realPathOrNormalized(Path path) {
        try {
            return path.toRealPath();
        } catch (IOException e) {
            // 根尚不存在（如启动早期）：保留 normalize 形态，后续访问仍受路径级校验兜底
            return path;
        }
    }
}
