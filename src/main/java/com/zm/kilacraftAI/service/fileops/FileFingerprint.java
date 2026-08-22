package com.zm.kilacraftAI.service.fileops;

import com.zm.kilacraftAI.i18n.I18nService;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * 文件确认基线指纹——用于预览与应用之间的 compare-and-swap 校验。
 *
 * @author Zm_Mmm
 * @since 2026-08-21
 */
public final class FileFingerprint {

    private FileFingerprint() {
    }

    public static String of(Path path) throws IOException {
        if (!Files.exists(path)) {
            return "absent";
        }
        if (Files.size(path) > 16L * 1024L * 1024L) {
            throw new IOException(I18nService.tr("文件超过指纹计算上限（16 MB）"));
        }
        return of(path, Files.readAllBytes(path));
    }

    public static String of(Path path, byte[] content) throws IOException {
        if (!Files.exists(path)) {
            return "absent";
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(content);
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                hex.append(String.format("%02x", b));
            }
            return content.length + ":" + Files.getLastModifiedTime(path).toMillis() + ":" + hex;
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
