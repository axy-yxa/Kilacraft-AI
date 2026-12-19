package com.zm.kilacraftAI.service.mod;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.zm.kilacraftAI.common.enums.OutputScenarioEnum;

/**
 * 客户端 Mod 通信协议常量与信封构造工具。
 *
 * <p>单通道 {@link #CHANNEL} 双向通信，以 JSON {@code type} 字段路由不同功能，
 * 顶层信封结构为 {@code {v, type, ts, payload}}。本类是服务端与客户端 Mod 共同遵守的
 * 协议契约，字段变更须同步客户端 Mod（Kilacraft-UI）的协议镜像并升 protoVersion。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-09
 */
public final class ModProtocol {

    /**
     * 通信通道名（自定义命名空间，Paper 原生支持）
     */
    public static final String CHANNEL = "kilacraft:main";

    /**
     * 协议主版本（不兼容的 breaking change 才升）
     */
    public static final int PROTO_VERSION = 1;

    /**
     * 服务端能接受的最低主版本（老客户端兼容下限）
     */
    public static final int MIN_PROTO_VERSION = 1;

    /**
     * 分片阈值（字节），留余量低于协议层 32767 硬限制
     */
    public static final int CHUNK_THRESHOLD = 30000;

    /**
     * 握手超时（tick，约 6 秒）——进服后未收到 HELLO_ACK 视为未装 Mod
     */
    public static final long HANDSHAKE_TIMEOUT_TICKS = 120L;

    static final Gson GSON = new Gson();

    private ModProtocol() {
    }

    /**
     * 服务端→客户端：握手包（进服时服务端主动下发，玩家未装 Mod 则被忽略）
     */
    public static final String TYPE_HELLO = "HELLO";
    public static final String TYPE_HISTORY_SYNC = "HISTORY_SYNC";
    public static final String TYPE_STREAM_START = "STREAM_START";
    public static final String TYPE_STREAM_CHUNK = "STREAM_CHUNK";
    /**
     * S→C 完整回复。payload: {replyId, content（原始 Markdown）, scenario, totalTokens}；
     * 原生联网搜索带来源时另有 sources: [{title, url}]（正文里本身带「来源」列表，没有来源时不带该字段）。
     */
    public static final String TYPE_STREAM_END = "STREAM_END";
    public static final String TYPE_STREAM_CANCEL = "STREAM_CANCEL";
    public static final String TYPE_USER_ECHO = "USER_ECHO";
    public static final String TYPE_RECOMMEND = "RECOMMEND";
    public static final String TYPE_NEED_INFO = "NEED_INFO";
    public static final String TYPE_ERROR = "ERROR";
    /**
     * 请求拒绝（在途互斥/冷却/会话失效）——不写对话历史，客户端 toast 提示后自动消失。
     * payload: message + reason（in_flight / cooldown / session_not_found）
     */
    public static final String TYPE_REJECTED = "REJECTED";
    /**
     * 内存裁剪同步（内存超 max_history 移除顶部时通知客户端）
     */
    public static final String TYPE_HISTORY_TRIM = "HISTORY_TRIM";
    /**
     * 可执行命令清单（权限过滤后下发）
     */
    public static final String TYPE_COMMAND_LIST = "COMMAND_LIST";
    /**
     * 命令执行输出（实时转发，逐条）
     */
    public static final String TYPE_COMMAND_OUTPUT = "COMMAND_OUTPUT";
    /**
     * 二级参数补全候选
     */
    public static final String TYPE_COMMAND_TAB_RSP = "COMMAND_TAB_RSP";
    /**
     * 思考内容流式——段开始
     */
    public static final String TYPE_REASONING_START = "REASONING_START";
    /**
     * 思考内容增量
     */
    public static final String TYPE_REASONING_CHUNK = "REASONING_CHUNK";
    /**
     * 思考内容段结束（正文即将开始）
     */
    public static final String TYPE_REASONING_END = "REASONING_END";

    /**
     * 客户端→服务端：握手确认
     */
    public static final String TYPE_HELLO_ACK = "HELLO_ACK";
    public static final String TYPE_USER_INPUT = "USER_INPUT";
    public static final String TYPE_SELECT_RECOMMEND = "SELECT_RECOMMEND";
    public static final String TYPE_PROVIDE_INFO = "PROVIDE_INFO";
    public static final String TYPE_OPEN_UI = "OPEN_UI";
    public static final String TYPE_CLOSE_UI = "CLOSE_UI";
    /**
     * 停止当前生成（Send/Stop 按钮取消在途 LLM 调用）
     */
    public static final String TYPE_STOP_GENERATION = "STOP_GENERATION";
    /**
     * 加载更早历史（滚动到顶触发，DB 查指定时间戳之前）
     */
    public static final String TYPE_HISTORY_LOAD_MORE = "HISTORY_LOAD_MORE";
    /**
     * C→S 切换会话——点击会话列表项。payload: {sessionId}。
     * 归属校验服务端做；响应用 HISTORY_SYNC（clear:true + messages）+ SESSION_LIST_SYNC。
     */
    public static final String TYPE_SESSION_SWITCH = "SESSION_SWITCH";
    /**
     * C→S 会话列表分页加载。payload: {offset}。响应 SESSION_LIST_SYNC（append:true）。
     */
    public static final String TYPE_SESSION_LIST_MORE = "SESSION_LIST_MORE";
    /**
     * C→S 新会话：视图重置（活跃会话归零，下一条消息懒建新会话行）。响应空
     * HISTORY_SYNC（clear:true）+ SESSION_LIST_SYNC；旧会话行不动，列表可切回。
     */
    public static final String TYPE_NEW_CONVERSATION = "NEW_CONVERSATION";
    /**
     * 执行插件命令
     */
    public static final String TYPE_COMMAND_EXEC = "COMMAND_EXEC";
    /**
     * 二级参数补全请求
     */
    public static final String TYPE_COMMAND_TAB = "COMMAND_TAB";
    /**
     * 对话分享请求（C→S）：客户端选好的消息列表
     */
    public static final String TYPE_SHARE_REQUEST = "SHARE_REQUEST";
    /**
     * 对话分享结果（S→C）：成功 / 失败原因
     */
    public static final String TYPE_SHARE_RESULT = "SHARE_RESULT";
    /**
     * 管理员配置清单（S→C，按权限过滤的白名单配置项）
     */
    public static final String TYPE_CONFIG_LIST = "CONFIG_LIST";
    /**
     * 配置更新结果（S→C）
     */
    public static final String TYPE_CONFIG_RESULT = "CONFIG_RESULT";
    /**
     * 配置更新请求（C→S）
     */
    public static final String TYPE_CONFIG_UPDATE = "CONFIG_UPDATE";
    /**
     * 实时段推送（S→C）：payload 的 stages 数组与 conversation.trace 的 stages 完全同构——
     * 实时段即 trace 段的预写，skill 段（running/终态按 stepId 替换）与 verdict 段共用此通道。
     * 模型的原生联网搜索也以 skill 段出现（skill=web_search，native=true），客户端归进「联网搜索」分组。
     */
    public static final String TYPE_STAGE_PUSH = "STAGE_PUSH";
    /**
     * S→C 会话列表同步。payload: {sessions:[{id,title,lastMessageAt}], hasMore, append?, activeId}。
     * 首页 replace（OPEN_UI/新建/切换/标题就绪触发），append:true 为分页追加。
     */
    public static final String TYPE_SESSION_LIST_SYNC = "SESSION_LIST_SYNC";
    /**
     * 玩家选项同步（开关变化即时上报，不等到下次发消息）
     */
    public static final String TYPE_OPTION_UPDATE = "OPTION_UPDATE";
    /**
     * 官方公告同步（S→C）：面板打开时推送当前可见公告全量列表（payload.announcements 数组，
     * 元素 {id,audience,text,url?}），幂等无状态、客户端零状态不回执
     */
    public static final String TYPE_ANNOUNCEMENT_SYNC = "ANNOUNCEMENT_SYNC";

    /**
     * 分片包类型（大 payload 拆分用）
     */
    public static final String TYPE_CHUNK = "CHUNK";

    /**
     * 构造协议信封。
     *
     * @param type    消息类型（TYPE_* 常量）
     * @param payload 负载 JSON（可为空对象）
     * @return 完整信封 JsonObject
     */
    public static JsonObject envelope(String type, JsonObject payload) {
        JsonObject env = new JsonObject();
        env.addProperty("v", PROTO_VERSION);
        env.addProperty("type", type);
        env.addProperty("ts", System.currentTimeMillis());
        env.add("payload", payload != null ? payload : new JsonObject());
        return env;
    }

    /**
     * 构造 HELLO 握手包 payload（含能力位）。
     *
     * @param webSearch    服主级联网搜索是否可用
     * @param deepThinking 深度思考是否可用（服主 llm.yml 总开关）
     * @param shareEnabled 对话分享是否开放（config.yml share_enabled）
     * @return HELLO 的 payload
     */
    public static JsonObject helloCapabilities(boolean webSearch, boolean deepThinking, boolean shareEnabled) {
        JsonObject caps = new JsonObject();
        caps.addProperty("webSearch", webSearch);
        caps.addProperty("deepThinking", deepThinking);
        caps.addProperty("shareEnabled", shareEnabled);
        return caps;
    }

    /**
     * 将 OutputScenarioEnum 转为协议字符串（payload 中的 scenario 字段）。
     */
    public static String scenarioTag(OutputScenarioEnum scenario) {
        return scenario == null ? OutputScenarioEnum.NORMAL_CHAT.name() : scenario.name();
    }
}
