package com.zm.kilacraftAI.command.impl;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.enums.PluginPermissionEnum;
import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.config.LanguageExporter;
import com.zm.kilacraftAI.config.LanguageManager;
import com.zm.kilacraftAI.i18n.I18nService;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.Locale;

/**
 * /kila language export：把当前语言的完整有效文案导出到数据目录的 {@code exports/<语言代码>/}（language 权限，仅控制台）。
 *
 * <p>导出目录是惰性的，插件不读取它；服主只把要修改的 key 从导出文件复制到数据目录的真实路径。</p>
 *
 * @author Zm_Mmm
 * @since 2026-12-21
 */
public final class LanguageCommand {

    private static final String LOG_MODULE = "命令";

    private LanguageCommand() {
    }

    public static void handle(KilacraftAI plugin, CommandSender sender, String[] args) {
        LanguageManager lm = plugin.getLanguageManager();
        if (!PluginPermissionEnum.ADMIN_LANGUAGE.hasPermission(sender)) {
            sender.sendMessage(lm.getPermissionLanguage());
            return;
        }

        if (args.length < 2) {
            sender.sendMessage(lm.getHelpLanguage());
            return;
        }

        String subCommand = args[1].toLowerCase(Locale.ROOT);
        if (!"export".equals(subCommand)) {
            sender.sendMessage(lm.getCommandUnknownSubcommand() + subCommand);
            sender.sendMessage(lm.getHelpLanguage());
            return;
        }

        String scope = args.length >= 3 ? args[2].toLowerCase(Locale.ROOT) : LanguageExporter.SCOPE_ALL;
        if (!LanguageExporter.supports(scope)) {
            sender.sendMessage(lm.getCommandLanguageUsage());
            return;
        }

        if (sender instanceof Player) {
            sender.sendMessage(lm.getCommandLanguageConsoleOnly());
            return;
        }

        LanguageExporter.Result result = new LanguageExporter(plugin).export(scope);
        sender.sendMessage(lm.replacePlaceholders(lm.getCommandLanguageExported(), "count", String.valueOf(result.exported().size()), "dir", "exports/" + result.language() + "/"));
        if (!result.failed().isEmpty()) {
            sender.sendMessage(lm.replacePlaceholders(lm.getCommandLanguageExportFailed(), "count", String.valueOf(result.failed().size())));
        }
        PluginLoggerUtil.info(LOG_MODULE, I18nService.tr("语言文案已导出：范围 {}，{} 个文件，目录 exports/{}/"), scope, result.exported().size(), result.language());
    }
}
