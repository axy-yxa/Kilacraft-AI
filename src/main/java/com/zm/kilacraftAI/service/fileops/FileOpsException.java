package com.zm.kilacraftAI.service.fileops;

/**
 * 文件原语操作异常——路径越界、校验失败、patch 不匹配等确定性拒绝。
 * message 已经过 i18n 翻译（构造时传入 {@code I18nService.tr} 结果），可直接呈现。
 *
 * @author Zm_Mmm
 * @since 2026-08-18
 */
public class FileOpsException extends RuntimeException {

    public FileOpsException(String message) {
        super(message);
    }

    public FileOpsException(String message, Throwable cause) {
        super(message, cause);
    }
}
