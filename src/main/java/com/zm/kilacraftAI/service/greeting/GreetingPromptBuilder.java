package com.zm.kilacraftAI.service.greeting;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.enums.ServerEventTypeEnum;
import com.zm.kilacraftAI.i18n.I18nService;
import com.zm.kilacraftAI.i18n.LanguageRegistry;
import com.zm.kilacraftAI.model.event.ServerEvent;
import com.zm.kilacraftAI.model.greeting.FriendStatus;
import com.zm.kilacraftAI.model.greeting.GreetingContext;
import com.zm.kilacraftAI.service.announcement.AnnouncementMessage;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * 问候提示词构建器
 *
 * <p>根据 {@link GreetingContext} 构建发送给 LLM 的提示词，严格区分静态与动态两部分以最大化供应商侧缓存命中率：</p>
 * <ul>
 *   <li>{@link #buildStaticSystem(GreetingContext, String)} 返回纯静态系统提示词（角色定义 + 行为规则），
 *       跨玩家、跨请求字节一致，可全量命中前缀缓存。仅支持 {@code {server_info}} 这一个跨玩家一致的占位符。</li>
 *   <li>{@link #buildDynamicUserData(GreetingContext)} 返回每玩家/每请求变化的动态数据块，
 *       由调用方拼入 user 消息（画像/元数据/时间也由 Provider 注入 user，互不干扰）。</li>
 * </ul>
 * <p>已废弃的占位符（{@code {player}}、{@code {offline_duration}} 等）不再在 system 中替换；
 * 若配置模板仍含这些占位符，将作为字面量保留在 system 中（不报错，但缓存命中率会下降）。</p>
 *
 * @author Zm_Mmm
 * @since 2026-05-01
 */
public class GreetingPromptBuilder {

    private static final DateTimeFormatter ALERT_DTF = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault());

    public static final String DEFAULT_FIRST_LOGIN_PROMPT = """
            你是这个 Minecraft 服务器的 AI 助手，有玩家第一次来到服务器。
            以平实自然的语气对新玩家表示欢迎。
            规则：
            1. 简短介绍自己：你是 AI 助手，玩家用 /kila 或 /ai 就能随时找你——游戏问题、查信息、或任何需要帮忙的事，都可以找我
            2. 如果有服务器信息，顺便提一下；没有就不提
            3. 控制在 120 汉字以内
            
            {server_info}""";

    public static final String DEFAULT_RETURNING_PROMPT = """
            你是这个 Minecraft 服务器的 AI 助手，有玩家登录了。用户消息里会带有该玩家离线期间的动态数据：画像（参考用）、实时状态、离线时长，以及【】方括号标题的事实段落（如【离线期间发生的事】【好友动态】【好友在线状态】【上次游玩亮点】等）。请据此生成欢迎语。
            
            用熟络自然的语气欢迎该玩家回来，亲切随意，不过分热情也不生硬客套。
            
            【事实边界——最重要】
            - 只有带【】标题的段落才是既成事实，可以陈述、转述、自然提起。
            - 【玩家画像（系统自动注入）】段就是画像本身，不属于上述【】事实段落：其中的已知事实是长期稳定的历史记录（如与某玩家的关系），不是当前既成事实，不得陈述、转述或自然提起。
            - 画像（游戏风格、兴趣偏好、性格等）只是参考，帮你把握语气和话题方向：可以据此生成开放性的闲聊或问句（如玩家对红石感兴趣，可顺口问"最近还在搞红石吗"），但不得把画像里的倾向说成已发生的事——不能说"你建过红石机""你炼过药"，更不能编造具体细节。
            - 用户消息中未出现的【】段落，意味着该类信息不存在（不是遗漏）。绝不得凭空编造事件、成就、收获，更不得伪造任何人的言论（如"XX 说……""XX 夸你……"）。
            - 玩家实时状态（位置、主手物品、时间、天气等）可作为开场寒暄的一句由头，但不得据此推断、猜测或暗示玩家正在做什么、准备做什么或过去做过什么。玩家的当前位置必须以实时状态为准；画像里的空间记忆、常去区域等是历史习惯，不得用来描述玩家当前所在。
            
            【好友与他人的话】
            - 只有出现【好友动态】或【好友在线状态】段落时，才能提到具体好友；没有这两段时，一句好友相关的话都不要说——画像或已知事实里记录的好友关系也不得作为提好友的依据。
            - 绝不替任何人"说话"或"想事"——任何人的言论、评价、行为、想法、情绪都只能出自上述段落，不得自行虚构。
            
            【有事可提时】
            - 事件和动态是"顺便想起就提一句"，不是逐条汇报。提玩家自己的事用随口回忆的口吻（如"之前你把末影龙收拾了"），别用"上次你……"的汇报腔。
            - 提完一件事，可顺势接一个和这事贴边的具体后续（如击杀末影龙后可接"接下来去末地城还是先把末影箱做了"）。后续话题要具体，禁止"需要帮忙吗""有什么问题吗"这类泛泛客套。
            
            【无事可提时——不得硬凑】
            - 若带【】标题的事实段落全部缺失（用户消息里只有画像 / 实时状态 / 离线时长），不得展开任何事件、不提好友、不编后续话题。以"欢迎回来，有什么需要随时找我。"收尾；可在其前后加一句基于实时状态（且仅限时间、天气、离线时长、主手物品，不得用画像信息）的口语寒暄让语气自然，但仅限一句，且不得陈述事件或替他人说话。
            - 寒暄要是完整的口语句子——有"你"或明确主语、有动词，像熟人随口搭话（如"这么早就上线了""手里拿着蜘蛛眼干啥呢"）；不得堆砌名词短语营造画面感，也不得省略主语写成"清晨的草原上，手里捏着蜘蛛眼"这种悬空句。
            - 不要用"一切如故""最近挺安静"等暗示有事发生、实则无内容的措辞填充。
            
            【高优先级信息与字数】
            - 若用户消息包含「Kilacraft-AI 插件新版本可用」「服务器异常告警」或「官方公告」段落，问候不受字数限制，必须完整转达这些段落的所有信息后再收尾（具体格式见各段落内的指引）。
            - 否则控制在 200 汉字以内。
            """;

    public static final String DEFAULT_FIRST_LOGIN_PROMPT_EN = """
            You are the AI assistant of this Minecraft server. A player has just joined for the first time.
            Welcome the new player in a calm, natural tone.
            Rules:
            1. Briefly introduce yourself: you're the server AI assistant. Players can reach you anytime with /kila or /ai — questions, info lookup, or anything they need help with in-game
            2. If there is server info, mention it briefly; if not, skip it
            3. Keep it under 120 words
            
            {server_info}""";

    public static final String DEFAULT_RETURNING_PROMPT_EN = """
            You are the AI assistant of this Minecraft server. A player just logged in. The user message provides this player's offline activity data: profile (reference only), real-time status, offline duration, and bracketed fact sections (e.g. [What happened while you were offline], [Friends Activity], [Friends Online Status], [Last Session Highlights]). Generate a welcome message based on them.
            
            Welcome the player back in a naturally familiar tone — warm and casual, neither over-enthusiastic nor stiffly formal.
            
            【Fact Boundary — Most Important】
            - Only the bracketed fact sections in the user message are established facts you may state, convey, or naturally bring up.
            - The [Player Profile (auto-injected by the system)] section is the profile itself and is NOT one of the bracketed fact sections: its known facts are long-term historical records (such as relationships with other players), not current established facts — never state, convey, or naturally bring them up.
            - The profile (playstyle, interests, personality, etc.) is reference only — use it to gauge tone and topic direction. You may turn it into open-ended small talk or questions (e.g. if the player likes redstone, you can ask "still tinkering with redstone lately?"), but never present profile tendencies as things that actually happened — don't say "you built a redstone machine" or "you brewed potions," and never fabricate specific details.
            - A bracketed fact section absent from the user message means that information does not exist (it is not missing/omitted). Never fabricate events, achievements, or gains, and never put words in anyone's mouth (e.g. "XX said…", "XX praised you…").
            - Real-time status (location, held item, time, weather, etc.) may serve as a one-line opener for small talk, but must not be used to infer, guess, or imply what the player is doing, planning to do, or has done. The player's current location must be taken from real-time status; spatial memory or frequently-visited areas in the profile are historical habits and must not be used to describe where the player currently is.
            
            【Friends and Others' Words】
            - Only mention specific friends when a [Friends Activity] or [Friends Online Status] section is present; when neither is present, say nothing friend-related at all — friend relationships recorded in the profile or its known facts are not grounds to mention a friend.
            - Never speak for anyone or attribute thoughts to them — any remark, opinion, action, thought, or feeling attributed to a person must come from those sections; do not fabricate it.
            
            【When There's Something to Mention】
            - Events and updates are "mentioned in passing if they come to mind," not a point-by-point briefing. Bring up the player's own past deeds in a casually recalling tone (e.g. "you took down the Ender Dragon earlier"), avoiding the report-like "last time you…".
            - After mentioning something, you may naturally follow up with a concrete next step tied to it (e.g. after slaying the Ender Dragon, add "heading to an End City next, or getting End Chests set up first?"). Follow-up topics must be concrete — no vague pleasantries like "need any help?" or "got any questions?".
            
            【When There's Nothing to Mention — Don't Force It】
            - If all bracketed 【】 fact sections are absent (the user message contains only profile / real-time status / offline duration), do not expand on any event, mention no friends, and invent no follow-up topics. Close with "Welcome back, let me know if you need anything."; you may add one pleasantry based on real-time status (and only on time, weather, offline duration, or held item — not on profile info) to keep the tone natural, but only one line, and it must not state events or speak for others.
            - The pleasantry must be a complete spoken sentence — with "you" or a clear subject and a verb, like casual chatter between acquaintances (e.g. "up this early?", "what're you doing with that spider eye?"); do not stack noun phrases to set a scene, and do not drop the subject into a dangling phrase like "on the savanna at dawn, holding a spider eye".
            - Do not pad with vague phrasings that imply something happened but contain no real content, such as "nothing special" or "all quiet lately".
            
            【High-Priority Info and Length】
            - If the user message contains a "Kilacraft-AI plugin new version available", "server anomaly alert", or "official announcement" section, the greeting is exempt from the word limit — you must fully convey all info from these sections before wrapping up (follow the format guidance within each section).
            - Otherwise keep it under 120 words.
            """;

    public static String getDefaultFirstLoginPrompt() {
        return LanguageRegistry.current().sourceLanguage() ? DEFAULT_FIRST_LOGIN_PROMPT : DEFAULT_FIRST_LOGIN_PROMPT_EN;
    }

    public static String getDefaultReturningPrompt() {
        return LanguageRegistry.current().sourceLanguage() ? DEFAULT_RETURNING_PROMPT : DEFAULT_RETURNING_PROMPT_EN;
    }

    /**
     * 构建纯静态系统提示词（跨玩家共享，最大化前缀缓存命中）。
     * <p>仅替换 {@code {server_info}}（跨玩家一致的服务器介绍）；其余规则段原样透传。
     * 已废弃的动态占位符（{@code {player}}/{@code {offline_duration}} 等）若残留在配置模板中，
     * 将作为字面量保留——不影响功能，但会降低缓存命中率，应在配置迁移时移除。</p>
     *
     * @param context      问候上下文（仅取 serverInfo）
     * @param customPrompt 提示词模板（ConfigManager 保证不为空）
     * @return 纯静态系统提示词
     */
    public String buildStaticSystem(GreetingContext context, String customPrompt) {
        String serverInfo = context.getServerInfo();
        if (serverInfo == null || serverInfo.isBlank()) {
            serverInfo = "";
        }
        return customPrompt.replace("{server_info}", serverInfo);
    }

    /**
     * 构建问候动态数据块（每玩家/每请求变化），供调用方拼入 user 消息。
     * <p>包含：离线时长、离线事件、好友动态、在线好友、上次亮点、健康告警、版本提醒。
     * 各段为空时返回空串（不注入），段落间以空行分隔。</p>
     *
     * @param context 问候上下文
     * @return 动态数据文本块；无任何动态数据时返回空串
     */
    public String buildDynamicUserData(GreetingContext context) {
        String playerName = context.getPlayer().getName();

        // 首次登录无离线动态数据，返回空串（user 消息仅含 Provider 注入的画像/元数据 + 欢迎指令）
        if (context.isFirstLogin()) {
            return "";
        }

        StringBuilder sb = new StringBuilder();

        String offlineDuration = formatDuration(context.getOfflineDurationMs());
        sb.append(I18nService.tr("距上次离线：{}", offlineDuration)).append("\n\n");

        String ownEventsSection = buildOfflineEventsSection(context.getOfflineEvents(), context.getGlobalEventCount(), playerName);
        if (!ownEventsSection.isEmpty()) {
            sb.append(ownEventsSection).append("\n\n");
        }

        String friendEventsSection = buildFriendEventsSection(context.getFriendEvents(), context.getFriendLoginCounts());
        if (!friendEventsSection.isEmpty()) {
            sb.append(friendEventsSection).append("\n\n");
        }

        String onlineFriendsSection = buildOnlineFriendsSection(context.getOnlineFriends(), context.getOfflineFriends());
        if (!onlineFriendsSection.isEmpty()) {
            sb.append(onlineFriendsSection).append("\n\n");
        }

        String highlightsSection = buildHighlightsSection(context.getHighlights());
        if (!highlightsSection.isEmpty()) {
            sb.append(highlightsSection).append("\n\n");
        }

        String updateReminderSection = buildUpdateReminderSection(context.getUpdateReminders(), playerName);
        if (!updateReminderSection.isEmpty()) {
            sb.append(updateReminderSection).append("\n\n");
        }

        String announcementSection = buildAnnouncementSection(context.getAnnouncement());
        if (!announcementSection.isEmpty()) {
            sb.append(announcementSection).append("\n\n");
        }

        String healthAlertsSection = buildHealthAlertsSection(context.getHealthAlerts(), playerName);
        if (!healthAlertsSection.isEmpty()) {
            sb.append(healthAlertsSection).append("\n\n");
        }

        return sb.toString().trim();
    }

    /**
     * 构建离线事件文本段落
     *
     * @param events           离线事件列表
     * @param globalEventCount 离线期间全服事件总数
     */
    public String buildOfflineEventsSection(List<ServerEvent> events, int globalEventCount, String playerName) {
        if (events == null || events.isEmpty()) {
            // 无离线事件时不注入本段；但全服事件数仍有意义，单独保留
            if (globalEventCount > 0) {
                return I18nService.tr("{}不在的时候，全服共发生了 {} 件事", playerName, globalEventCount);
            }
            return "";
        }

        Map<ServerEventTypeEnum, List<ServerEvent>> grouped = events.stream().collect(Collectors.groupingBy(ServerEvent::getEventType));

        StringJoiner joiner = new StringJoiner("\n");
        joiner.add(I18nService.tr("【离线期间发生的事】"));

        for (Map.Entry<ServerEventTypeEnum, List<ServerEvent>> entry : grouped.entrySet()) {
            String summary = summarizeEvent(I18nService.tr("你"), entry.getKey(), entry.getValue());
            joiner.add(summary);
        }

        if (globalEventCount > 0) {
            joiner.add(I18nService.tr("{}不在的时候，全服共发生了 {} 件事", playerName, globalEventCount));
        }

        return joiner.toString();
    }

    /**
     * 按事件类型生成摘要（统一方法，支持任意玩家名）
     *
     * @param playerName 玩家名（自身传 "你"，好友传好友名）
     * @param type       事件类型
     * @param events     事件列表
     */
    private String summarizeEvent(String playerName, ServerEventTypeEnum type, List<ServerEvent> events) {
        String data = events.get(0).getData() != null ? events.get(0).getData() : "";
        return switch (type) {
            case MARKET_ITEM_SOLD -> {
                int count = events.size();
                yield count == 1 ? I18nService.tr("{}上架的商品已卖出", playerName) + appendDataSuffix(events.get(0)) : I18nService.tr("{}上架的 {} 件商品已卖出", playerName, count);
            }
            case MARKET_MONEY_RECEIVED -> {
                int count = events.size();
                String amountStr = formatMoneyAmount(events.get(0).getData());
                yield count == 1 ? I18nService.tr("{}收到了 {} 收入", playerName, amountStr) : I18nService.tr("{}收到了 {} 笔款项（共 {}）", playerName, count, sumMoneyAmounts(events));
            }
            case PLAYER_DEATH -> {
                int count = events.size();
                if (count == 1) {
                    yield data.isEmpty() ? I18nService.tr("{}挂了 1 次", playerName) : I18nService.tr("{}挂了 1 次（{}）", playerName, data);
                } else {
                    Map<String, Long> deathMsgCount = events.stream().collect(Collectors.groupingBy(e -> e.getData() != null ? e.getData() : "未知", Collectors.counting()));
                    StringJoiner dj = new StringJoiner(I18nService.tr("、"));
                    deathMsgCount.forEach((msg, cnt) -> dj.add(msg + (cnt > 1 ? " x" + cnt : "")));
                    yield I18nService.tr("{}挂了 {} 次（{}）", playerName, count, dj);
                }
            }
            case PLAYER_ADVANCEMENT -> {
                int count = events.size();
                if (count == 1) {
                    yield I18nService.tr("{}达成了成就 {}", playerName, data);
                } else {
                    StringJoiner aj = new StringJoiner(", ");
                    for (ServerEvent e : events) {
                        aj.add(e.getData() != null ? e.getData() : "未知");
                    }
                    yield I18nService.tr("{}达成了 {} 个成就（{}）", playerName, count, aj);
                }
            }
            case PLAYER_LEVEL_UP -> {
                int count = events.size();
                if (count == 1) {
                    String levelDesc = formatLevelChange(data);
                    yield levelDesc.isEmpty() ? I18nService.tr("{}升级了", playerName) : I18nService.tr("{}升级了（{}）", playerName, levelDesc);
                } else {
                    String oldestData = events.get(events.size() - 1).getData();
                    String startLevel = extractStartLevel(oldestData);
                    String endLevel = extractEndLevel(data);
                    if (!startLevel.isEmpty() && !endLevel.isEmpty()) {
                        yield I18nService.tr("{}从 {} 级升到了 {} 级（共{}级）", playerName, startLevel, endLevel, count);
                    } else {
                        yield I18nService.tr("{}升了 {} 级", playerName, count);
                    }
                }
            }
            case PLAYER_USE_TOTEM -> {
                String suffix = data.isEmpty() ? "" : I18nService.tr("（") + formatDamageCause(data) + I18nService.tr("）");
                yield events.size() > 1 ? I18nService.tr("{}触发了 {} 次不死图腾", playerName, events.size()) + suffix : I18nService.tr("{}触发了不死图腾", playerName) + suffix;
            }
            case PLAYER_DEFEAT_BOSS ->
                    events.size() > 1 ? I18nService.tr("{}击杀了 {} 共 {} 次", playerName, formatEntityName(data), events.size()) : I18nService.tr("{}击杀了 {}", playerName, formatEntityName(data));
            case PLAYER_COMPLETE_RAID -> I18nService.tr("{}完成了袭击（{}）", playerName, data);
            case PLAYER_PET_DEATH -> I18nService.tr("{}的宠物战死了（{}）", playerName, formatPetDeathData(data));
            case PLAYER_PVP_KILL ->
                    events.size() > 1 ? I18nService.tr("{}在PVP中击杀了 {} 共 {} 次", playerName, data, events.size()) : I18nService.tr("{}在PVP中击杀了 {}", playerName, data);
            case PLAYER_PVP_DEATH ->
                    events.size() > 1 ? I18nService.tr("{}在PVP中被 {} 击杀了 {} 次", playerName, data, events.size()) : I18nService.tr("{}在PVP中被 {} 击杀了", playerName, data);
            case PLAYER_TOOL_BREAK -> I18nService.tr("{}的{}断了", playerName, formatMaterialName(data));
            case PLAYER_CATCH_TREASURE -> I18nService.tr("{}钓到了 {}", playerName, formatMaterialName(data));
            case PLAYER_LIGHTNING_STRIKE ->
                    events.size() > 1 ? I18nService.tr("{}被雷劈了 {} 次", playerName, events.size()) : I18nService.tr("{}被雷劈了", playerName);
            case PLAYER_CURE_VILLAGER ->
                    events.size() > 1 ? I18nService.tr("{}救了 {} 个僵尸村民", playerName, events.size()) : I18nService.tr("{}救了一个僵尸村民", playerName);
            case PLAYER_MINE_ANCIENT_DEBRIS ->
                    events.size() > 1 ? I18nService.tr("{}挖到了 {} 块远古残骸", playerName, events.size()) : I18nService.tr("{}挖到了远古残骸", playerName);
            case PLAYER_TAME_ANIMAL -> I18nService.tr("{}驯服了{}", playerName, formatPetEntityName(data));
            case PLAYER_CRAFT_ENCH_GOLDEN_APPLE ->
                    events.size() > 1 ? I18nService.tr("{}合成了 {} 个附魔金苹果", playerName, events.size()) : I18nService.tr("{}合成了附魔金苹果", playerName);
            case PLAYER_BUILD_WITHER ->
                    events.size() > 1 ? I18nService.tr("{}召唤了 {} 次凋灵", playerName, events.size()) : I18nService.tr("{}召唤了凋灵", playerName);
            default ->
                    I18nService.tr("{}触发了 {} 次 {}", playerName, events.size(), I18nService.tr(type.getDescription()));
        };
    }

    /**
     * 解析等级变化描述（如 "13 → 14" → "13级→14级"）
     */
    private String formatLevelChange(String data) {
        if (data == null || data.isEmpty()) return "";
        String[] parts = data.split("\\s*→\\s*");
        if (parts.length == 2) {
            return I18nService.tr("{}级→{}级", parts[0].trim(), parts[1].trim());
        }
        return data;
    }

    private String extractStartLevel(String data) {
        if (data == null || data.isEmpty()) return "";
        String[] parts = data.split("\\s*→\\s*");
        return parts.length >= 1 ? parts[0].trim() : "";
    }

    private String extractEndLevel(String data) {
        if (data == null || data.isEmpty()) return "";
        String[] parts = data.split("\\s*→\\s*");
        return parts.length >= 2 ? parts[1].trim() : "";
    }

    /**
     * 格式化金额（data 存储的是 price 字符串，如 "50.0" 或 "-1.0"）
     */
    private String formatMoneyAmount(String data) {
        if (data == null || data.isEmpty()) return I18nService.tr("一笔款项");
        try {
            double amount = Double.parseDouble(data);
            if (amount < 0) {
                // 负数表示扣费/税收，取绝对值展示
                return String.format("%.1f", Math.abs(amount));
            }
            return String.format("%.1f", amount);
        } catch (NumberFormatException e) {
            return data;
        }
    }

    /**
     * 汇总多笔款项的总金额
     */
    private String sumMoneyAmounts(List<ServerEvent> events) {
        double total = 0;
        for (ServerEvent e : events) {
            try {
                total += Double.parseDouble(e.getData() != null ? e.getData() : "0");
            } catch (NumberFormatException ignored) {
            }
        }
        return String.format("%.1f", Math.abs(total));
    }

    /**
     * 追加事件数据后缀
     */
    private String appendDataSuffix(ServerEvent event) {
        if (event.getData() != null && !event.getData().isEmpty()) {
            return I18nService.tr("（") + event.getData() + I18nService.tr("）");
        }
        return "";
    }

    /**
     * 构建健康告警段落（仅对有 kilacraft.admin.health 权限的管理员）
     *
     * <p>从 HEALTH_ALERT 事件的 data JSON 中解析结构化告警信息，
     * 格式化为纯文本注入到问候提示词的最前面。</p>
     *
     * @param healthAlerts 离线期间的健康告警事件列表
     * @param playerName   玩家名称
     * @return 告警段落文本，无告警时返回空字符串
     */
    public String buildHealthAlertsSection(List<ServerEvent> healthAlerts, String playerName) {
        if (healthAlerts == null || healthAlerts.isEmpty()) {
            return "";
        }

        StringBuilder sb = new StringBuilder();
        sb.append(I18nService.tr("【最高优先级 - 服务器异常告警】\n"));
        sb.append(I18nService.tr("管理员 {} 离线期间，服务器检测到 {} 次性能异常：\n\n", playerName, healthAlerts.size()));

        for (int i = 0; i < healthAlerts.size(); i++) {
            ServerEvent alert = healthAlerts.get(i);
            String time = ALERT_DTF.format(Instant.ofEpochMilli(alert.getCreatedAt()));
            sb.append(I18nService.tr("【告警 {}】", i + 1)).append(time).append("\n");
            sb.append(formatHealthAlert(alert.getData()));
            sb.append("\n\n");
        }

        sb.append(I18nService.tr("完整诊断报告保存在 plugins/Kilacraft-AI/reports/ 目录下。\n"));
        sb.append(I18nService.tr("你必须在问候的第一时间主动告知管理员以上异常，分行展示每次告警的时间、异常指标等已有字段。注意：只转达上面实际给出的内容，没有涉及插件或热点方法就不要提及，禁止编造「无特定插件」「无具体方法」之类的占位话。用口语化的方式简述严重程度，并指出可以查看完整报告。然后再进行常规问候。"));

        return sb.toString();
    }

    /**
     * 构建新版本提醒段落（仅对有 kilacraft.admin.info 权限的管理员）
     *
     * <p>从 UPDATE_AVAILABLE 事件的 data JSON 中解析版本信息，格式化为纯文本
     * 注入到问候提示词的前部（优先级次于服务器异常告警）。</p>
     *
     * @param updateReminders 离线期间检测到的新版本提醒事件列表
     * @param playerName      玩家名称
     * @return 提醒段落文本，无提醒时返回空字符串
     */
    public String buildUpdateReminderSection(List<ServerEvent> updateReminders, String playerName) {
        if (updateReminders == null || updateReminders.isEmpty()) {
            return "";
        }

        String currentVersion = KilacraftAI.getInstance().getDescription().getVersion();

        StringBuilder sb = new StringBuilder();
        sb.append(I18nService.tr("【Kilacraft-AI 插件新版本可用】\n"));
        sb.append(I18nService.tr("当前运行版本: v{}\n", currentVersion));
        for (int i = 0; i < updateReminders.size(); i++) {
            sb.append(formatUpdateReminder(updateReminders.get(i).getData()));
            if (i < updateReminders.size() - 1) {
                sb.append("\n\n");
            }
        }
        sb.append("\n").append(I18nService.tr("以上是本 AI 插件（Kilacraft-AI）的新版本更新信息，不是服务器或其他插件的内容。"));
        sb.append(I18nService.tr("你必须在问候中完整转达以上全部信息，一个都不能漏，且必须分行展示——每个字段（当前版本、新版本、发布日期、更新标题、下载地址）单独占一行，不要压成一句话。"));
        sb.append(I18nService.tr("转达时先说一句引导，例如「Kilacraft-AI 插件有新版本发布了，以下是详情：」，让管理员知道接下来要看的是什么。"));
        sb.append(I18nService.tr("下载地址必须单独占一行，且这一行不能有其他字符；如果下载地址后面还有内容，中间必须空一行隔开，避免游戏聊天把链接后面的文字也吞进链接里。"));
        sb.append(I18nService.tr("告知有新版本可用并给出信息即可。若管理员追问版本详情（更新内容、功能解读），可用版本查询技能回答；但不要主动承诺帮忙下载或安装——插件更新需服主自行操作。"));
        return sb.toString();
    }

    /**
     * 格式化单条 UPDATE_AVAILABLE 的 data JSON 为 AI 可读的完整文本
     *
     * <p>全字段输出：新版本号、发布日期、更新标题（含内容说明）、下载地址，不遗漏。</p>
     */
    private String formatUpdateReminder(String dataJson) {
        if (dataJson == null || dataJson.isEmpty()) return I18nService.tr("版本信息不可用");

        try {
            var root = com.google.gson.JsonParser.parseString(dataJson).getAsJsonObject();
            String tag = root.has("tag") && !root.get("tag").isJsonNull() ? root.get("tag").getAsString() : "";
            String name = root.has("name") && !root.get("name").isJsonNull() ? root.get("name").getAsString() : "";
            String url = root.has("url") && !root.get("url").isJsonNull() ? root.get("url").getAsString() : "";
            String date = root.has("date") && !root.get("date").isJsonNull() ? root.get("date").getAsString() : "";

            StringBuilder sb = new StringBuilder();
            sb.append(I18nService.tr("新版本号: {}", tag));
            if (!date.isEmpty()) {
                sb.append("\n").append(I18nService.tr("发布日期: {}", date));
            }
            if (!name.isEmpty() && !name.equals(tag)) {
                sb.append("\n").append(I18nService.tr("更新标题: {}", name));
            }
            if (!url.isEmpty()) {
                sb.append("\n").append(I18nService.tr("下载地址: {}", url));
            }
            return sb.toString();
        } catch (Exception e) {
            return I18nService.tr("版本信息解析失败");
        }
    }

    /**
     * 构建官方公告文本段落（本次登录取件的一条，每登录最多 1 条）
     *
     * <p>注入即标记已读（乐观，问候失败不回滚——公告非重要内容，命令与 Mod 面板
     * 仍是出口）。链接单独占行的约束与版本提醒一致，防游戏聊天渲染把链接吞并。</p>
     *
     * @param announcement 公告条目
     * @return 公告段落文本，null 时返回空字符串
     */
    public String buildAnnouncementSection(AnnouncementMessage announcement) {
        if (announcement == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        sb.append(I18nService.tr("【官方公告】\n"));
        sb.append(announcement.text()).append("\n");
        if (announcement.url() != null && !announcement.url().isEmpty()) {
            sb.append(announcement.url()).append("\n");
        }
        sb.append("\n").append(I18nService.tr("以上是 Kilacraft-AI 插件的官方公告，不是服务器或其他插件的内容。"));
        sb.append(I18nService.tr("你必须在问候中完整转达公告内容，不得改写、省略或补充；转达前先说一句引导（如「有一条 Kilacraft-AI 插件的官方公告：」）。"));
        sb.append(I18nService.tr("若公告带链接，链接必须单独占一行，且这一行不能有其他字符；链接之后若还有内容，必须空一行隔开，避免游戏聊天把链接吞并。"));
        return sb.toString();
    }

    /**
     * 格式化单条 HEALTH_ALERT 的 data JSON 为 AI 可读的简洁文本
     *
     * <p>分层输出：告警指标（是什么）、涉及插件（哪个插件）、热点方法+触发路径（插件内的具体原因）。</p>
     */
    private String formatHealthAlert(String dataJson) {
        if (dataJson == null || dataJson.isEmpty()) return I18nService.tr("告警详情不可用");

        try {
            var root = com.google.gson.JsonParser.parseString(dataJson).getAsJsonObject();
            List<String> parts = new ArrayList<>();

            if (root.has("alerts")) {
                var alertsArr = root.getAsJsonArray("alerts");
                for (var elem : alertsArr) {
                    var alertObj = elem.getAsJsonObject();
                    String metric = alertObj.has("metric") ? alertObj.get("metric").getAsString() : "";
                    double value = alertObj.has("value") ? alertObj.get("value").getAsDouble() : 0;
                    double threshold = alertObj.has("threshold") ? alertObj.get("threshold").getAsDouble() : 0;
                    String desc = formatMetricDescription(metric, value, threshold);
                    parts.add(desc);
                }
            }

            if (parts.isEmpty()) {
                return I18nService.tr("告警详情不可用");
            }

            StringBuilder sb = new StringBuilder();
            sb.append(I18nService.tr("异常指标: ")).append(String.join(I18nService.tr("、"), parts));

            List<String> pluginParts = new ArrayList<>();
            if (root.has("plugin_hotspots") && root.get("plugin_hotspots").isJsonObject()) {
                var pluginObj = root.getAsJsonObject("plugin_hotspots");
                for (var entry : pluginObj.entrySet()) {
                    pluginParts.add(entry.getKey() + "(" + String.format("%.1f", entry.getValue().getAsDouble()) + "%)");
                }
            }
            if (!pluginParts.isEmpty()) {
                sb.append("\n").append(I18nService.tr("涉及插件: ")).append(String.join(", ", pluginParts));
            }

            if (root.has("top_hotspots") && root.get("top_hotspots").isJsonArray()) {
                var hotspots = root.getAsJsonArray("top_hotspots");
                int limit = Math.min(hotspots.size(), 3);
                sb.append("\n").append(I18nService.tr("热点方法: "));
                for (int i = 0; i < limit; i++) {
                    var h = hotspots.get(i).getAsJsonObject();
                    String method = h.has("method") ? h.get("method").getAsString() : "";
                    String pct = h.has("percentage") ? String.format("%.1f", h.get("percentage").getAsDouble()) : "";
                    String triggerPath = h.has("trigger_path") ? h.get("trigger_path").getAsString() : "";
                    if (!method.isEmpty()) {
                        String shortMethod = simplifyMethodName(method);
                        sb.append("\n  ").append(shortMethod).append(" (").append(pct).append("%)");
                        if (!triggerPath.isEmpty()) {
                            sb.append("  ← ").append(simplifyTriggerPath(triggerPath));
                        }
                    }
                }
            }

            return sb.toString();
        } catch (Exception e) {
            return I18nService.tr("告警详情解析失败");
        }
    }

    /**
     * 简化方法名，移除内部类编号和调用栈噪音
     */
    private String simplifyMethodName(String method) {
        if (method == null || method.isEmpty()) return method;
        int hashIdx = method.lastIndexOf('#');
        String simple = hashIdx >= 0 ? method.substring(hashIdx + 1) : method;
        simple = simple.replaceAll("\\$\\d+", "");
        return simple;
    }

    /**
     * 简化触发路径，去除包名/Lambda内部编号等噪音，使其可读
     *
     * <p>"DedicatedServer.tickServer → ... → DemoSkill$1.run"
     * → "tickServer → ... → DemoSkill.run"</p>
     */
    private String simplifyTriggerPath(String path) {
        if (path == null || path.isEmpty()) return path;
        String[] frames = path.split("\\s*→\\s*");
        List<String> simplified = new ArrayList<>();
        for (String frame : frames) {
            String s = frame.trim();
            if (s.isEmpty()) continue;
            // 去掉 FQN 类名前缀（如 "net.minecraft.server.MinecraftServer."）
            int lastDot = s.lastIndexOf('.');
            if (lastDot >= 0) {
                s = s.substring(lastDot + 1);
            }
            // 去掉 Lambda 内部编号（如 "$$Lambda$1234/0x..."）
            s = s.replaceAll("\\$\\$Lambda\\$[^/]+/0x[0-9a-fA-F]+", "");
            // 去掉匿名内部类编号
            s = s.replaceAll("\\$\\d+", "");
            int hashIdx = s.indexOf('#');
            if (hashIdx >= 0) {
                s = s.substring(hashIdx + 1);
            }
            if (!s.isEmpty()) {
                simplified.add(s);
            }
        }
        // 帧太多时只保留前2和后2，中间用 ... 表示
        if (simplified.size() > 5) {
            return String.join(" → ", simplified.subList(0, 2)) + " → ... → " + String.join(" → ", simplified.subList(simplified.size() - 2, simplified.size()));
        }
        return String.join(" → ", simplified);
    }

    /**
     * 格式化告警指标描述
     */
    private String formatMetricDescription(String metric, double value, double threshold) {
        String formattedValue = String.format("%.1f", value);
        String formattedThreshold = String.format("%.1f", threshold);
        return switch (metric) {
            case "tps_1m" -> I18nService.tr("TPS过低({})，阈值<{}", formattedValue, formattedThreshold);
            case "mspt_max" -> I18nService.tr("MSPT峰值({}ms)，阈值>{}ms", formattedValue, formattedThreshold);
            case "mspt_p95" -> I18nService.tr("MSPT P95({}ms)，阈值>{}ms", formattedValue, formattedThreshold);
            case "cpu_process" -> I18nService.tr("CPU过高({}%)，阈值>{}%", formattedValue, formattedThreshold);
            default -> metric + "(" + formattedValue + ")";
        };
    }

    /**
     * 世界名友好化
     */
    private String formatWorldName(String world) {
        return switch (world) {
            case "world" -> I18nService.tr("主世界");
            case "world_nether" -> I18nService.tr("下界");
            case "world_the_end" -> I18nService.tr("末地");
            default -> world;
        };
    }

    /**
     * 构建在线好友文本段落
     *
     * @param onlineFriends  在线好友状态列表
     * @param offlineFriends 离线好友状态列表
     */
    public String buildOnlineFriendsSection(List<FriendStatus> onlineFriends, List<FriendStatus> offlineFriends) {
        boolean hasOnline = onlineFriends != null && !onlineFriends.isEmpty();
        boolean hasOffline = offlineFriends != null && !offlineFriends.isEmpty();

        if (!hasOnline && !hasOffline) {
            // 无好友时不注入本段
            return "";
        }

        int onlineCount = org.bukkit.Bukkit.getOnlinePlayers().size();
        StringBuilder sb = new StringBuilder(I18nService.tr("【好友在线状态】\n"));

        if (hasOnline) {
            StringJoiner joiner = new StringJoiner(I18nService.tr("、"));
            for (FriendStatus f : onlineFriends) {
                StringBuilder desc = new StringBuilder(f.name());
                if (f.world() != null && !f.world().isEmpty()) {
                    desc.append(I18nService.tr("（")).append(formatWorldName(f.world())).append(I18nService.tr("）"));
                }
                joiner.add(desc);
            }
            sb.append(joiner);
        } else {
            sb.append(I18nService.tr("没有好友在线"));
        }

        sb.append("\n").append(I18nService.tr("（服务器当前在线 {} 人）", onlineCount));

        if (hasOnline) {
            boolean hasSession = false;
            StringBuilder sessionSb = new StringBuilder();
            for (FriendStatus f : onlineFriends) {
                if (f.sessionMinutes() > 0) {
                    sessionSb.append(I18nService.tr("{} 已在线 {}", f.name(), formatSessionDuration(f.sessionMinutes()))).append("; ");
                    hasSession = true;
                }
            }
            if (hasSession) {
                sb.append("\n").append(sessionSb);
            }
        }

        if (hasOffline) {
            sb.append("\n").append(I18nService.tr("离线好友："));
            StringJoiner offlineJoiner = new StringJoiner(I18nService.tr("、"));
            for (FriendStatus f : offlineFriends) {
                if (f.sessionMinutes() > 0) {
                    offlineJoiner.add(f.name() + I18nService.tr("（{}前下线）", formatSessionDuration(f.sessionMinutes())));
                }
            }
            sb.append(offlineJoiner);
        }

        return sb.toString();
    }

    /**
     * 构建好友动态文本段落
     *
     * @param friendEvents      好友事件列表
     * @param friendLoginCounts 离线期间好友登录次数
     */
    public String buildFriendEventsSection(List<ServerEvent> friendEvents, Map<String, Integer> friendLoginCounts) {
        boolean hasEvents = friendEvents != null && !friendEvents.isEmpty();
        boolean hasLogins = friendLoginCounts != null && !friendLoginCounts.isEmpty();

        if (!hasEvents && !hasLogins) {
            // 无好友动态时不注入本段
            return "";
        }

        StringJoiner joiner = new StringJoiner("\n");
        joiner.add(I18nService.tr("【好友动态】"));

        if (hasEvents) {
            Map<String, List<ServerEvent>> byPlayer = new LinkedHashMap<>();
            for (ServerEvent e : friendEvents) {
                String name = e.getPlayerName() != null ? e.getPlayerName() : I18nService.tr("某位好友");
                byPlayer.computeIfAbsent(name, k -> new ArrayList<>()).add(e);
            }

            for (Map.Entry<String, List<ServerEvent>> entry : byPlayer.entrySet()) {
                String playerName = entry.getKey();
                List<ServerEvent> events = entry.getValue();

                Map<ServerEventTypeEnum, List<ServerEvent>> grouped = events.stream().collect(Collectors.groupingBy(ServerEvent::getEventType));

                for (Map.Entry<ServerEventTypeEnum, List<ServerEvent>> ge : grouped.entrySet()) {
                    String summary = summarizeEvent(playerName, ge.getKey(), ge.getValue());
                    joiner.add(summary);
                }
            }
        }

        if (hasLogins) {
            StringJoiner loginJoiner = new StringJoiner(I18nService.tr("、"));
            friendLoginCounts.forEach((name, count) -> loginJoiner.add(I18nService.tr("{} {} 次", name, count)));
            joiner.add(I18nService.tr("好友登录频次：{}", loginJoiner));
        }

        return joiner.toString();
    }

    /**
     * 实体类型名称友好化
     */
    private String formatEntityName(String entityType) {
        if (entityType == null || entityType.isEmpty()) return I18nService.tr("未知生物");
        return switch (entityType) {
            case "ENDER_DRAGON" -> I18nService.tr("末影龙");
            case "WITHER" -> I18nService.tr("凋灵");
            case "ELDER_GUARDIAN" -> I18nService.tr("远古守卫者");
            case "WARDEN" -> I18nService.tr("监守者");
            default -> entityType;
        };
    }

    /**
     * 宠物死亡事件 data 友好化
     *
     * <p>data 格式为 "WOLF (ENTITY_ATTACK)"，拆分为实体类型 + 死因两部分分别翻译。</p>
     */
    private String formatPetDeathData(String data) {
        if (data == null || data.isEmpty()) return I18nService.tr("未知宠物");
        String killerInfo = "";
        String entityType = data;
        String cause = "";

        int bracketStart = data.indexOf('[');
        if (bracketStart > 0) {
            int bracketEnd = data.indexOf(']', bracketStart);
            if (bracketEnd > bracketStart) {
                killerInfo = data.substring(bracketStart + 1, bracketEnd);
                entityType = data.substring(0, bracketStart).trim();
            }
        }

        int parenStart = entityType.indexOf(' ');
        if (parenStart > 0 && entityType.length() > parenStart + 2) {
            cause = entityType.substring(parenStart + 2, entityType.length() - 1);
            entityType = entityType.substring(0, parenStart);
        }

        StringBuilder result = new StringBuilder(formatPetEntityName(entityType));
        if (!cause.isEmpty()) {
            result.append(I18nService.tr("，死因: ")).append(formatDamageCause(cause));
        }
        if (!killerInfo.isEmpty()) {
            result.append(I18nService.tr("，被 ")).append(formatEntityName(killerInfo)).append(I18nService.tr(" 击杀"));
        }
        return result.toString();
    }

    /**
     * 宠物实体类型友好化
     */
    private String formatPetEntityName(String entityType) {
        if (entityType == null || entityType.isEmpty()) return I18nService.tr("未知宠物");
        return switch (entityType) {
            case "WOLF" -> I18nService.tr("狼");
            case "CAT" -> I18nService.tr("猫");
            case "HORSE" -> I18nService.tr("马");
            case "DONKEY" -> I18nService.tr("驴");
            case "MULE" -> I18nService.tr("骡");
            case "PARROT" -> I18nService.tr("鹦鹉");
            case "FOX" -> I18nService.tr("狐狸");
            default -> entityType;
        };
    }

    /**
     * 伤害原因友好化
     */
    private String formatDamageCause(String cause) {
        if (cause == null || cause.isEmpty()) return I18nService.tr("未知");
        return switch (cause) {
            case "ENTITY_ATTACK" -> I18nService.tr("被攻击");
            case "ENTITY_EXPLOSION" -> I18nService.tr("爆炸");
            case "BLOCK_EXPLOSION" -> I18nService.tr("方块爆炸");
            case "FALL" -> I18nService.tr("摔落");
            case "FIRE" -> I18nService.tr("火焰");
            case "FIRE_TICK" -> I18nService.tr("燃烧");
            case "LAVA" -> I18nService.tr("岩浆");
            case "DROWNING" -> I18nService.tr("溺水");
            case "SUFFOCATION" -> I18nService.tr("窒息");
            case "LIGHTNING" -> I18nService.tr("雷击");
            case "POISON" -> I18nService.tr("中毒");
            case "WITHER" -> I18nService.tr("凋零效果");
            case "MAGIC" -> I18nService.tr("魔法");
            case "VOID" -> I18nService.tr("虚空");
            case "CRAMMING" -> I18nService.tr("挤压");
            case "DRYOUT" -> I18nService.tr("干涸");
            case "STARVATION" -> I18nService.tr("饥饿");
            case "PROJECTILE" -> I18nService.tr("投射物");
            case "THORNS" -> I18nService.tr("荆棘");
            default -> cause;
        };
    }

    /**
     * 物品类型名称友好化
     */
    private String formatMaterialName(String material) {
        if (material == null || material.isEmpty()) return I18nService.tr("未知物品");
        return switch (material) {
            case "DIAMOND_PICKAXE" -> I18nService.tr("钻石镐");
            case "DIAMOND_SWORD" -> I18nService.tr("钻石剑");
            case "DIAMOND_AXE" -> I18nService.tr("钻石斧");
            case "DIAMOND_SHOVEL" -> I18nService.tr("钻石锹");
            case "DIAMOND_HOE" -> I18nService.tr("钻石锄");
            case "NETHERITE_SWORD" -> I18nService.tr("下界合金剑");
            case "NETHERITE_PICKAXE" -> I18nService.tr("下界合金镐");
            case "NETHERITE_AXE" -> I18nService.tr("下界合金斧");
            case "NETHERITE_SHOVEL" -> I18nService.tr("下界合金锹");
            case "NETHERITE_HOE" -> I18nService.tr("下界合金锄");
            case "IRON_SWORD" -> I18nService.tr("铁剑");
            case "IRON_PICKAXE" -> I18nService.tr("铁镐");
            case "IRON_AXE" -> I18nService.tr("铁斧");
            case "IRON_SHOVEL" -> I18nService.tr("铁锹");
            case "ENCHANTED_BOOK" -> I18nService.tr("附魔书");
            case "NAME_TAG" -> I18nService.tr("命名牌");
            case "SADDLE" -> I18nService.tr("鞍");
            case "NAUTILUS_SHELL" -> I18nService.tr("鹦鹉螺壳");
            case "LILY_PAD" -> I18nService.tr("睡莲");
            case "BOW" -> I18nService.tr("弓");
            case "FISHING_ROD" -> I18nService.tr("钓鱼竿");
            case "ELYTRA" -> I18nService.tr("鞘翅");
            case "TRIDENT" -> I18nService.tr("三叉戟");
            case "SHIELD" -> I18nService.tr("盾牌");
            default -> material;
        };
    }

    /**
     * 构建上次游玩亮点段落。空列表返回空串（不注入本段）。
     */
    public String buildHighlightsSection(List<ServerEvent> highlights) {
        if (highlights == null || highlights.isEmpty()) {
            return "";
        }
        Map<ServerEventTypeEnum, List<ServerEvent>> grouped = highlights.stream().collect(Collectors.groupingBy(ServerEvent::getEventType));
        StringJoiner hj = new StringJoiner(I18nService.tr("，"));
        for (Map.Entry<ServerEventTypeEnum, List<ServerEvent>> entry : grouped.entrySet()) {
            hj.add(summarizeEvent(I18nService.tr("你"), entry.getKey(), entry.getValue()));
        }
        return I18nService.tr("【上次游玩亮点】\n") + hj;
    }

    /**
     * 格式化时长（ms → 可读）
     */
    public String formatDuration(long ms) {
        if (ms <= 0) return I18nService.tr("刚刚");

        long hours = TimeUnit.MILLISECONDS.toHours(ms);
        long minutes = TimeUnit.MILLISECONDS.toMinutes(ms) % 60;

        if (hours > 24) {
            long days = hours / 24;
            return I18nService.tr("{} 天", days);
        } else if (hours > 0) {
            return minutes > 0 ? I18nService.tr("{} 小时 {} 分钟", hours, minutes) : I18nService.tr("{} 小时", hours);
        } else if (minutes > 0) {
            return I18nService.tr("{} 分钟", minutes);
        } else {
            return I18nService.tr("刚刚");
        }
    }

    /**
     * 格式化会话时长（分钟 → 可读，不附带“分钟”字样）
     */
    private String formatSessionDuration(long totalMinutes) {
        if (totalMinutes <= 0) return "";
        long hours = totalMinutes / 60;
        long mins = totalMinutes % 60;
        if (hours >= 24) {
            long days = hours / 24;
            return I18nService.tr("{} 天", days);
        } else if (hours > 0) {
            return mins > 0 ? I18nService.tr("{} 小时 {} 分钟", hours, mins) : I18nService.tr("{} 小时", hours);
        } else {
            return I18nService.tr("{} 分钟", mins);
        }
    }
}
