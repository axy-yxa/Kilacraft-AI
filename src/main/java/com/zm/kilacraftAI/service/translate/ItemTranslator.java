package com.zm.kilacraftAI.service.translate;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.i18n.I18nService;
import com.zm.kilacraftAI.i18n.LanguageRegistry;
import lombok.Getter;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 物品名称翻译管理器
 *
 * <p>负责加载和管理 MC 原版物品与姿势的中英文对照表</p>
 * <p>从 jar 内置的 internal/translate/items_CN.yml 与 internal/translate/poses_CN.yml 加载，无需生成到插件数据目录</p>
 *
 * @author Zm_Mmm
 * @since 2026-03-30
 */
public class ItemTranslator {

    /**
     * 获取实例
     */
    @Getter
    private static ItemTranslator instance;

    // 中文 -> 英文 (用于查询时翻译)
    private final Map<String, String> chineseToEnglish;

    // 英文 -> 中文 (用于展示时翻译)
    private final Map<String, String> englishToChinese;

    // 姿势 (Pose) 英文名 -> 中文名（展示时翻译；编译基线之外的姿势常量运行期经此表翻译）
    private final Map<String, String> poseEnglishToChinese;

    private boolean loaded = false;

    public ItemTranslator() {
        this.chineseToEnglish = new ConcurrentHashMap<>();
        this.englishToChinese = new ConcurrentHashMap<>();
        this.poseEnglishToChinese = new ConcurrentHashMap<>();
        instance = this;
    }

    /**
     * 加载内置翻译表（物品与姿势）
     */
    public void loadTranslationTable() {
        // 确保内置翻译表不重复加载
        if (loaded) {
            return;
        }

        try {
            int itemCount = 0;
            int poseCount = 0;

            // 物品中英对照表（双向映射：关键词提取与展示翻译都要用）
            try (InputStream inputStream = KilacraftAI.getInstance().getResource("internal/translate/items_CN.yml")) {
                if (inputStream == null) {
                    PluginLoggerUtil.error("物品翻译", "无法找到 internal/translate/items_CN.yml 文件");
                } else {
                    FileConfiguration config = YamlConfiguration.loadConfiguration(new InputStreamReader(inputStream, StandardCharsets.UTF_8));

                    // 遍历配置中的所有键值对
                    for (String key : config.getKeys(false)) {
                        String chineseName = config.getString(key);

                        if (chineseName != null && !chineseName.isEmpty()) {
                            // 双向映射
                            englishToChinese.put(key, chineseName);
                            chineseToEnglish.put(chineseName, key);
                            itemCount++;
                        }
                    }
                }
            }

            // 姿势对照表（仅展示翻译用，单向即可）
            try (InputStream poseStream = KilacraftAI.getInstance().getResource("internal/translate/poses_CN.yml")) {
                if (poseStream == null) {
                    PluginLoggerUtil.error("物品翻译", "无法找到 internal/translate/poses_CN.yml 文件");
                } else {
                    FileConfiguration poseConfig = YamlConfiguration.loadConfiguration(new InputStreamReader(poseStream, StandardCharsets.UTF_8));

                    for (String key : poseConfig.getKeys(false)) {
                        String chineseName = poseConfig.getString(key);

                        if (chineseName != null && !chineseName.isEmpty()) {
                            poseEnglishToChinese.put(key, chineseName);
                            poseCount++;
                        }
                    }
                }
            }

            PluginLoggerUtil.info("物品翻译", "已加载 {} 个物品翻译、{} 个姿势翻译", itemCount, poseCount);
            loaded = true;

        } catch (Exception e) {
            PluginLoggerUtil.error("物品翻译", I18nService.tr("加载物品翻译表失败: {}", e.getMessage()), e);
        }
    }

    /**
     * 将中文物品名称翻译成英文
     *
     * @param chineseName 中文名称
     * @return 英文名称，如果找不到则返回原值
     */
    public String translateToEnglish(String chineseName) {
        if (chineseName == null || chineseName.isEmpty()) {
            return chineseName;
        }

        // 直接查找
        String english = chineseToEnglish.get(chineseName);
        if (english != null) {
            return english;
        }

        // 尝试模糊匹配（忽略大小写）
        for (Map.Entry<String, String> entry : chineseToEnglish.entrySet()) {
            if (entry.getKey().equalsIgnoreCase(chineseName)) {
                return entry.getValue();
            }
        }

        // 找不到翻译，返回原值（可能是英文或其他语言）
        return chineseName;
    }

    /**
     * 将英文物品名称翻译成中文
     *
     * <p>在非源语言（如英文）模式下直接返回原名（不需要翻译为中文）</p>
     *
     * @param englishName 英文名称
     * @return 中文名称，如果找不到或非源语言模式则返回原值
     */
    public String translateToChinese(String englishName) {
        if (englishName == null || englishName.isEmpty()) {
            return englishName;
        }

        // 非源语言模式下不需要翻译为中文，直接返回原名
        if (!LanguageRegistry.current().sourceLanguage()) {
            return englishName;
        }

        // 直接查找
        String chinese = englishToChinese.get(englishName);
        if (chinese != null) {
            return chinese;
        }

        // 找不到翻译，返回原值
        return englishName;
    }

    /**
     * 将姿势（Pose）枚举名翻译成中文
     *
     * <p>编译基线（1.16.5）之外的姿势常量写不进代码里的 switch，运行期经此表翻译。</p>
     *
     * @param poseName Pose 枚举常量名
     * @return 中文名称；非源语言模式或对照表中没有时返回 {@code null}，由调用方决定回退显示
     */
    public String translatePoseToChinese(String poseName) {
        if (poseName == null || poseName.isEmpty() || !LanguageRegistry.current().sourceLanguage()) {
            return null;
        }
        return poseEnglishToChinese.get(poseName);
    }

}
