# CLAUDE.md

> 本文件是 **Kilacraft-AI 的开发规范与项目导览**，面向在仓库内工作的开发者与 AI 协作代理。
> Claude Code 会在每次会话自动加载本文件；人类开发者也请在动手前通读。
> 它不是给服主/使用者的文档——那些在 `doc/` 下（见 §9）。

---

## 0. 一句话定位

Kilacraft-AI 是一个 **Minecraft LLM Agent 插件**：玩家在游戏内用自然语言对话，插件经两阶段意图识别路由到「技能（Skill）」执行，再用 LLM 做二次总结后输出；另有两套 AI 主动层——**玩家自定义监听（WatchSkill）**与**跨玩家上下线订阅（PlayerWatch）**，在玩家非即时感知的时机主动发声。支持知识库 RAG 检索、玩家画像、第三方插件集成，兼容 Spigot/Paper/Folia。

- **技术栈**：Java 17 · Maven · Bukkit/Paper/Folia（api-version 1.16）· OkHttp + Gson · HikariCP · H2/MySQL · HanLP（中文分词）· bStats · Lombok
- **主类**：`com.zm.kilacraftAI.KilacraftAI`（单例，`KilacraftAI.getInstance()`）
- **命令**：`/kilacraft`（别名 `kila` / `ai` / `zm`），文档统一用 `/kila`
- **分支**：`master` 为主干（PR 目标）；特性分支命名如 `future-<版本>-<日期>`
- **提交**：提交信息遵循 Conventional Commits（§6.11，一律英文）；**未经用户明确要求不要提交**，AI 代理完成改动并自检通过后保持工作区状态，仅提供建议提交信息文本；在 `master` 上改动前先开分支

---

## 1. 构建与验证

```bash
# 离线全量构建 + 测试（依赖已缓存时用 -o；首次或更新依赖去掉 -o）
mvn -o clean test
```

- **测试规模**：全部测试通过才算改动合格。JaCoCo 覆盖率报告生成在 `target/site/jacoco`。
- **测试入库范围**：`src/test/java` 下的离线单元测试随仓库提交；`llmprobe`（真实 LLM 调用、需外部 key 的私有探针）与 `dogfood/`（本地运行数据）由 `.gitignore` 精确忽略，且 `llmprobe` 被默认测试编译排除——`mvn -o clean test` 恒为离线、零真实调用。**提交的测试不得依赖外部 key 或发起真实调用**，此类私有用例放 `llmprobe` 下。
- **超时**：surefire `forkedProcessTimeoutInSeconds=180`，单 JVM；`argLine` 含 `-Djdk.attach.allowAttachSelf=true`（JaCoCo agent 在 JDK 21 需要它）。
- **只跑某个测试类**：`mvn -o test -Dtest=<测试类名>`
- **产物**：`target/Kilacraft-AI-<version>.jar`（shade 打包，已重定位 Gson/OkHttp/HikariCP/SLF4J/H2/bStats）；同时 `maven-assembly-plugin` 产出 `Kilacraft-Skill-API-<version>.jar`（第三方技能开发用的 SPI 包，见 §4）。
- **编译桩**：第三方插件 API 的编译桩在 `compat-stubs/`，只含签名、不进发布包，构建时自动参与编译；详见 §6.12 与 `compat-stubs/README.md`。
- **版本号**：改 `pom.xml` 的 `<version>`；`plugin.yml` 用 `${project.version}` 占位符自动跟随——两处不要写死不一致。
- **红线**：任何代码/资源改动后，提交前必须 `mvn -o clean test` 通过；只改注释也要编译验证。

---

## 2. 代码架构

### 2.1 启动与生命周期（`KilacraftAI.java`）

`onEnable()` 按严格顺序初始化：

1. `instance = this`（单例）→ `saveDefaultConfig()`
2. `initializeManagers()`：config → i18n → language → personalities → conversation → **数据库**（含 EventCollector / Profile / SocialGraph / 持久化与定时任务；失败则 `databaseManager=null` 降级继续启动）
3. `initializeKnowledgeSystem()`：加载知识库 → **`new LLMManager()`** → KnowledgeRetriever（注入 BM25 参数）→ buildChunkCache / computeAvgDocLength → 条件初始化 Embedding → 词典 → InternalEnumRegistry
4. StreamOutput → SoundEffect → **ResponsePipeline**（AIResponsePipeline）→ **LLMOutputCoordinator**（内含 LLMAnalysisService + **LLMBudgetManager**，全局 LLM 预算与熔断）
5. `initializeChatAndCommands()`：注册 `/kilacraft` + ChatListener + LoginGreetingHandler
6. MythicMobs 占位符反射注册（需 JDK ≥21）
7. `initializeSkillsSystem()`：SkillConfig + IntentPrompt + **SkillManager + registerDefaultSkills** → **SkillSecurityFilter** → PendingResumeManager → IntentRecognizer → 延迟 20 tick 经 SkillRegistry 发现第三方 SPI 技能
8. Admin 系统（ServerHealthGuardian 三重依赖：DB + 开关 + 诊断模型；Spark 检测失败 2 分钟重试）→ **`initializePlayerWatchSystem()`**（跨玩家上下线订阅：PlayerWatchService + PlayerWatchSkill）→ **`initializeWatchSystem()`**（玩家自定义监听：WatchConfigManager + WatchService 单例 Listener init + WatchSkill，依赖 skillManager 就绪）→ Metrics → 启动横幅（含异步 UpdateChecker）

**`onDisable()` 顺序敏感**，违反会丢消息或竞态：先 cleanup 各 Manager → `taskScheduler.shutdownAll()`（必须在 persistence flushAll **之前**）→ persistence.shutdown → profile.flushAll → **`FoliaCompat.shutdownIOPool()`（必须在 database.shutdown **之前**，否则异步写入因连接池关闭失败丢消息）** → database.shutdown → llm.shutdownAll → **`PendingResumeManager.clearAll()`**（高风险待确认操作绝不跨重启复活）。改 onDisable 务必保持这个顺序。

**soft-depend 条件加载**（`plugin.yml`）：GlobalMarketPlus → 市场技能 + 事件采集；CMI → CMI 技能；MythicMobs → 占位符（JDK21+）；Spark → 健康守护采样；Vault 仅声明、代码内无硬集成。

### 2.2 核心 AI 请求流水线（玩家消息 → AI 回复）

```
ChatListener（玩家聊天 / 连续对话模式 / 关键词触发）
  └─ 会话解析（ConversationManager.resolveSession：活跃会话快路径；无则单飞建新会话行——标题=首条消息直写）
     └─ AIRequestHandler.handleAIRequest → buildPlayerContext(RequestContext) → handleAIRequestInternal
        ├─ [短路] PendingResumeManager 有活跃槽位 → classifyPendingResponse（关键词免 LLM / 单次 LLM 分类）→ handlePendingAction
        └─ runNormalRecognition → SkillIntentRecognizer.recognizeIntent（两阶段，.orTimeout(120s)）
              ├─ Phase 1：精简描述选 Skill 分类（静默 Handler，不开知识检索，JSON 输出）
              └─ Phase 2：全量描述选 action + 提取参数（开知识检索）→ TaskPlan（1 步=单步任务，N 步=多步任务，路径统一）
           → dispatchIntentResult
              ├─ TaskPlan 合法 → handleTaskPlan → BatchReActLoop（maxRounds≥2：执行→裁决→修正闭环；≤1：PAE 开环）→ AnalysisSummary
              └─ 无效 → 回退普通 AI
           → LLMOutputCoordinator.outputAnalysisResult → LLMAnalysisService（二次分析，LLM Provider）
           → AIResponsePipeline.send（音效 + Markdown→MC + 载体路由）→ MessageDispatcher（CHAT/ACTION_BAR/BOSS_BAR/TITLE/SIDEBAR）
```

**关键咽喉与不变量**：
- **玩家数据隔离唯一咽喉**：`SkillManager.executeSkill` 调 `SkillSecurityFilter.sanitize`，拦截器**始终运行、不可跳过**（§6.4）。
- **后台 LLM 调用绝不打扰玩家**：意图识别 / 续体分类统一用 `buildSilentHandler`（`SkillIntentRecognizer`），`isStreamOutputEnabled()=false`。
- **§c 错误信号协议**（§2.4）。
- **system 提示词必须纯静态（缓存命中率核心约束）**：所有 LLM 调用的 system 消息**不得含任何每玩家或每请求变化的占位符**（`{player}`、`{time}`、`{online_players}`、坐标、画像等）。供应商前缀缓存按「从第 0 字节起连续相同前缀」命中，system 一旦混入动态内容，前缀从该处失效，多玩家场景缓存命中归零。`GenericLLMProvider.buildRequestBody` 对 system 只追加静态 `langDirective`，**不再做任何占位符替换**——system 文本由调用方保证纯静态。**全局语言与思考要求指令**（`ConfigManager.LANGUAGE_DIRECTIVE_ZH/EN` + `getLanguageDirective()`，`buildRequestBody` **前置注入** system 第 0 字节起）：①思考过程与最终输出的语言必须跟随服务器配置语言（思考流不受输出层约束，不显式约束时推理模型常以英语思考，zh 模式也注入）；②思考表达规范：不复述提示词/技能描述/JSON 结构原文（允许简短引用关键规则/参数名）、最终回复（含 JSON）不得出现在思考中（防 answer-in-reasoning 双倍 token 与提示词暴露）。**前置注入的缓存理由**：INTENT_PHASE1/2 的权限过滤技能列表与 SUGGESTION 的技能摘要是半静态内容（跨玩家可变）且位于静态模板之后——指令若追加在 system 末尾会落在半静态内容之后，权限不同的玩家前缀在技能列表处断裂、指令随尾段不进缓存；前置注入使指令成为所有玩家共享的缓存前缀起点。指令按服务器语言模式静态选择，不破坏缓存前缀。玩家身份/实时状态等动态信息统一经 `buildDynamicContext` → `buildUserContent` 注入 **user 消息**（`PlayerMetaCollector` 含玩家名、`ProfileManager` 含画像）。**三个入口例外：不注入动态上下文**（`buildDynamicContext` 内按 `cacheCallTypeEnum` 短路：INTENT_PHASE1/INTENT_PHASE2/PENDING_RESUME）——识别输入只含当前话语+历史+技能描述，画像/实时状态会诱导倾向性选择与参数编造，物理隔离优于提示词声明。**时间例外**：Phase 2 与裁决（VERDICT）的 **user 内容**注入一行当前时间（`SkillIntentRecognizer.buildUserPromptWithDate` / `VerdictService.buildVerdictUserContent`）——日历日期非画像/状态，仅作相对日期（「昨天」「这个月1号」）换算绝对日期的锚点；system 不碰、缓存无影响、检索词不污染（时间行在「用户说：」之前）。**裁决输入契约**：每行步骤结果为 `- stepId skill.action(参数=值) [第N轮]: [状态] 内容`，步骤行下可能跟 `└ 证据:` 缩进行（`SkillResult.evidence` 预算内摘录，见 §7 三分载荷）——entities（输入实参）是裁决构造 entityOverrides 的唯一合法参数名来源（禁自造；证据文本内容不作参数名来源）。触发指令构造（TriggerActionPresenter）同样不注入动态上下文——但走「传 null player」约定（接口 Javadoc：null 表示无玩家上下文），不占用短路列表；且 cacheCallTypeEnum 传 null 不参与缓存统计（token 极少、频率极低）。新增任何 AI 调用入口时，system 只放角色定义 + 行为规则，动态数据一律走 user 端。
- **`RequestContext`**（`AIRequestHandler` 内 record）：`name/player/sessionId/history/sendResponse/sendError/scenario/isBroadcast/source/executionSource`。sessionId 是会话归属唯一真源——整条链路（执行/裁决/trace/流式/写历史）只认 ctx 携带的会话，与「当前查看哪个会话」解耦。仅玩家流程构建；控制台 AI 对话路径不存在，勿重建。

### 2.3 线程与并发模型

- **IO 线程池** `FoliaCompat.getIOPool()`：核心=CPU，最大=`min(CPU*4,128)`，队列满**丢弃 + warn（绝不阻塞主线程）**，daemon。所有 LLM / 知识库 / Embedding I/O、审计日志写库都走这里。
- **整条链路用 `CompletableFuture` 串联**：识别 → 分发 → 执行 → 二次分析 → 输出；关键阶段 `.orTimeout(120s/60s)`；`.exceptionally` 经 `formatAsyncError` 解包 `CompletionException` / `TimeoutException`。
- **LLM 请求**：`CompletableFuture.supplyAsync(..., getIOPool())`，OkHttp 同步 `execute()` 跑在 IO 线程；OkHttp 连接池容量 = IO_POOL 最大线程数。
- **在途请求取消**：`GenericLLMProvider.inFlightCalls`（UUID→Set<Call>），玩家下线 `cancelInFlight` 中断未完成调用。
- **必须主线程/区域线程**：一切 Bukkit API（玩家操作、BossBar、Scoreboard、命令派发）经 `FoliaCompat.runTask`/`callSync`/`dispatchCommand`。**玩家绑定 API（`getTargetBlock` 等）在 Folia 必须用 `callSyncOnEntity`**（EntityScheduler），否则报 `getCurrentWorldData() is null`。
- **配置热重载用 volatile + 不可变快照发布**（非 clear+put），避免读线程命中空/半 Map（典型：`OutputConfigManager`）。新增任何缓存型 Manager 遵循此模式。

### 2.4 §c 错误信号协议（关键不变量）

所有 LLM 错误返回**必须**经 `LLMResponseUtil.errorResponse(msg)` 构造，统一 `§c` 前缀；正常 LLM 自然语言回复不会以 `§c` 开头。靠 `LLMResponseUtil.isErrorResponse(...)` 判定：

- **错误响应不写对话历史**：`handleNormalAIRequest` 的 `thenAccept` 命中 `isErrorResponse` 直接 return；意图识别各 `parseXxx` 命中直接判非技能/无效返回。这避免把错误串当真实回复污染历史、避免误导性「JSON 解析失败」日志。
- **新增任何 LLM 错误返回路径必须用 `errorResponse()`**，否则破坏此不变量。

### 2.5 生命周期钩子（三层 Hook）+ 对外事件发布

AI 请求全生命周期事件经三层钩子接口统一分发，供内置消费者使用。**内部钩子（`LifecycleHookRegistry`）不对外**——第三方接入面是公开 Bukkit 事件（异步发布，见下）。**完整 API、接入点清单、事件数据、公开事件清单见 `doc/文档/生命周期与钩子技术文档.md`。**

- **三层接口**（`skills/framework/lifecycle/` 包，全 `default` 空实现）：
  - `RequestLifecycleHook`（请求级，11 方法）：onRequestBegin / RecognitionStart / RecognitionComplete / ExecutionStart / VerdictStart / VerdictComplete / Replan / ResponseStart / ResponseComplete / RequestEnd / Cancel
  - `LlmCallHook`（LLM 调用级，3 方法）：onLlmCallStart / ReasoningChunk / LlmCallComplete
  - `SkillExecutionHook`（技能执行级，3 方法）：onStepStart / StepComplete / SkillLog
- **注册表** `LifecycleHookRegistry`（单例，`CopyOnWriteArrayList`）：`register/unregister` + `fireXxx` 遍历调用；**单个监听器异常被 catch Throwable 隔离**（Error 也不断链），不影响主链路和其他监听器。
- **事件数据**：不可变 record（`lifecycle/event/` 包），playerId 用 UUID 不持有 Player 对象；`CancelCause` 枚举（STOP/QUIT/PLUGIN_DISABLE）。
- **内置消费者** `ModLifecycleListener`（`service/mod/`）：实现三层接口，事件 → Mod 协议包统一转发（补齐 verdict/replanning/reasoning 盲区）。注册在 `ModChannelHandler.register()`，注销在 `cleanup()`。
- **内置消费者** `RequestTraceCollector`（`service/lifecycle/`）：实现三层接口，收集请求全生命周期各阶段产出（reasoning 思考链 + skill 执行 + 裁决结论），终态一次性序列化为 trace JSON 随对话持久化（`conversation.trace` 列）。注册在 `AIRequestHandler` 构造器（三接口各注册一次）。**中断覆盖思考中内容**：`onReasoningChunk` 持续累积 pendingReasoning，HTTP 中断导致 `onLlmCallComplete` 未触发时 `getAndSerialize` 仍把残留封段带出。
- **内置消费者** `LifecycleEventPublisher`（`service/lifecycle/`）：实现三层接口，把内部事件扁平化映射为**公开 Bukkit 事件**（`skills/framework/lifecycle/publish/` 包，17 个 `KilacraftXxxEvent` + 基类，进 SPI jar），经 `LifecycleEventDispatcher`（单线程 + 有界队列 2048，满则丢弃+warn）异步 `callEvent` 投递——**第三方订阅者代码不在 AI 请求链路内执行**（无法阻塞/抛错/影响决策，观察语义）。shutdown 在 `onDisable` 的 `FoliaCompat.shutdownIOPool()` 之前。内部重对象（TaskPlan/ExecutionVerdict/SkillResult）不进公开契约，扁平化为基础字段；`source/cacheCallType/scenario/mode` 为 String（枚举名），`SkillStatus/CancelCause` 为公开枚举。
- **`onReasoningChunk` 不依赖 handler 流式状态**：无论 handler 是否静默（silentHandler），reasoning 都能被钩子捕获——在 `GenericLLMProvider.parseSSEStream` 解析 `reasoning_content` 时始终 fire（绕过 silentHandler 不转发 reasoning 的限制）。`onLlmCallComplete` 的 `LlmCallEvent.reasoning` 字段经 `SSEParseResult.reasoning` 回传完整思考链（供 RequestTraceCollector 按阶段封段）。消费者按 `cacheCallType` 路由到不同展示区域。
- **思考门控**：所有 LLM 调用在配置开启思考模式下统一开启（`GenericLLMProvider.isThinkingEnabled`）。门控 = 服主总开关 `llm.deep_thinking_enabled` AND Mod 就绪 AND per-player 开关。**无阶段白名单**（意图识别/裁决也可开启思考）。

---

## 3. 包组织结构

包根 `src/main/java/com/zm/kilacraftAI/`（约 216 个类）。

| 包 | 职责 |
|----|------|
| `(root)` | `KilacraftAI` 主类（生命周期、单例、技能注册、Spark/Admin 初始化） |
| `command` / `command/impl` | `/kilacraft` 命令分发（`KilacraftCommand`）+ 各子命令处理器（reload/chat/session/knowledge/plugins/personalities/suggestion/tasks/profile/notify/announcement/usage/memory/skills/run/doctor/cache/about/share）+ TabCompleter |
| `common/enums` | 枚举（权限 `PluginPermissionEnum`、输出载体/场景（含 `OutputScenarioEnum`）、对话来源（含 `ConversationSourceEnum`）等） |
| `common/util` | 工具类：`PluginLoggerUtil`（自带 i18n）、`LLMResponseUtil`（§c 协议）、`FoliaCompat` 委托等 |
| `compat/folia` | `FoliaCompat` + `FoliaReflection`：Spigot/Folia 调度抽象、IO 线程池、命令派发 |
| `compat/{cmi,globalmarketplus,mythicmobs}` | 第三方插件条件集成（市场/CMI/MythicMobs 占位符） |
| `config` | 各 ConfigManager（config/llm/output/knowledge/personalities/intent_prompts/greeting/admin/database/skill/**watch**），`LanguageManager` |
| `db` / `db/dao` / `db/model` / `db/service` | 持久化：`DatabaseManager`/`SchemaManager`（迁移）、H2/MySQL Provider、各 DAO、`ConversationPersistenceService`（write-behind，conversation 表含 `trace` 列存执行轨迹 JSON） |
| `handler` / `handler/impl` | `AIRequestHandler`（请求编排）、`AIResponseHandler`/`PlayerResponseHandler` |
| `i18n` | `I18nService`（zh-key 翻译引擎）、`TextProcessorFactory`/`ChineseTextProcessor`/`EnglishTextProcessor`（关键词提取） |
| `listener` | 事件监听：`ChatListener`、`PrivateChatListener`、`TpaListener`、`AdminListener` |
| `llm` | `LLMManager`、`LLMProvider` 接口、`GenericLLMProvider`（SSE 流式、在途取消、思考模式治理） |
| `metrics` | bStats 统计（`MetricsBootstrap`） |
| `model/**` | 数据模型：`bukkit`/`event`/`greeting`/`knowledge`/`notification`/`profile` |
| `scheduler` | 定时任务调度（分布式水位锁、社交衰减、对话/事件清理） |
| `service/playerwatch` | **跨玩家上下线订阅**：`PlayerWatchService`（内存订阅 + Bukkit Listener）。社交订阅，与玩家请求流水线独立 |
| `service/watch` | **玩家自定义监听系统（WatchSkill）**：`WatchService`（内存态监听 + 双模式 + 轮询定时器 + 延迟删除 + 单例事件 Listener + eventType→WatchRef 反向索引）、`WatchMode`（POLLING/EVENT）、`PlayerWatchListener`（**全局单例**，11 事件）、`WatchEventTypes`/`WatchConstants`、`ProbeValue`/`ConditionEvaluator`（取值+判定）。轮询型执行 skill action，事件型监听 Bukkit 事件 |
| `service/conversation` | `ConversationManager`（内存历史，上限 100；`Message` 含 `trace` 执行轨迹） |
| `service/lifecycle` | **请求生命周期基础设施**：`RequestLifecycleManager`（世代号取消 + 全局串行互斥）、`RequestTraceCollector`（执行轨迹收集器，收集 reasoning+skill+verdict，终态序列化 trace）、`CommittedActionCache`（per-player 跨请求 committed 签名，防断点续传重复副作用）、`LifecycleEventPublisher`/`LifecycleEventDispatcher`（对外公开事件发布） |
| `service/{event,greeting,health,knowledge,notification,output,player,profile,translate,update}` | 各业务服务（事件采集、问候、健康监控、RAG、通知、输出管线、玩家实时元数据采集、画像、物品翻译、版本检查） |
| `skills/framework(/resume,task)` | 技能框架核心：`Skill`/`SkillProvider` SPI、`SkillManager`/`SkillRegistry`、`SkillSecurityFilter`、`SkillIntentRecognizer`、`TaskExecutor`、`LLMAnalysisService`、`PendingResumeManager` |
| `skills/framework/lifecycle(/event,/publish)` | **生命周期钩子与公开事件**：三层接口（`RequestLifecycleHook`/`LlmCallHook`/`SkillExecutionHook`）、事件 record、`LifecycleHookRegistry` 注册表（内部专用）、`CancelCause` 枚举、`publish/` 公开 Bukkit 事件（17 个，第三方接入面）。详见 `doc/文档/生命周期与钩子技术文档.md` |
| `skills/{admin,playerwatch,watch,bukkit,cmi,command,globalmarketplus,utility}` | 内置技能实现（`skills/playerwatch` = 跨玩家订阅入口 `PlayerWatchSkill`；`skills/watch` = 玩家自定义监听入口 `WatchSkill`） |

---

## 4. 技能（Skill）框架要点

- **技能命名规范**：`SKILL_NAME` 是 LLM 意图识别的匹配标识，Phase1/Phase2 对**中英混合长标识符**存在系统性拼写漂移，代码层容错兜底无法覆盖（无法预测 AI 拼错形态）。**新建技能命名必须**：① 禁止 `bukkit_` 前缀及其他非语义混合词；② 语义明确（`fx` 不行，`sound_fx` 才行）；③ 精简、**最多两个词**（`player_info`/`server_info`/`world_info`）；④ 用模型词表常见词（info/status/server/world/player 拼写稳定）。改名联动注意：`SkillConfigManager` 资源路径由「包名+类名」派生（类名不动则 yml 文件名不动，能只改 name 就只改 name）；权限节点若含技能名需跟随；WatchSkill 监听源运行时动态生成自动跟随，但 yml 描述里的硬编码示例需手改；当前版本文档需同步，更新日志保留历史原样。
- **SPI 接入**：第三方以 `Kilacraft-Skill-API` jar 作 compileOnly 依赖，在 `onEnable` 用 Bukkit `ServicesManager` 注册 `SkillProvider`。**版本兼容**：`SkillRegistry.discoverAndRegister` 运行期反射预检，旧版（< Kilacraft-Skill-API 2.0.2）会被跳过并 warn，**不是构建期检查**。同名冲突不覆盖。
- **Phase 2 动态上下文注入（内部增强，不进 SPI）**：`SkillIntentRecognizer.buildPhase2SkillDescription` 组装每个选中 skill 的提示词时，按 `instanceof DynamicContextProvider` 判断——实现的 skill 可向 Phase 2 提示词追加运行时动态内容（如 WatchSkill 注入可监听列表：遍历 `instanceof ProbeSource` 的 skill 输出可监听 action + 列出事件型监听类型）。`DynamicContextProvider` 是 `skills/framework` 下的**内部接口**，不在 SPI jar 白名单内（`src/assembly/skill-api.xml` 含 6 个契约类 + 生命周期公开事件类），第三方无法访问。需要注入动态内容的内置 skill 自己实现该接口即可，无需改 `Skill` 契约。`ProbeSource`（声明可监听的只读 action）同理是内部接口不进 SPI。
- **权限过滤唯一真源**：`SkillManager.getAvailableSkills`。意图识别提示词、`/kila skills`、`/kila run` 三处都必须调它，保证同源。
- **执行咽喉**：`executeSkill`（`SkillManager`）= 校验 → **安全消毒** → 执行 → 统计 + 异步审计写库 + NEED_INFO 续体捕获。
- **`SkillResult.message` 必须裸文本**（无 `[STATUS]` 前缀），前缀由归一化层统一加；`needInfo()` 是第三方实现「二次确认/补全信息」的官方契约。
- **Bukkit API 数据驱动技能**：`apis.yml`（`apis_<lang>.yml`）+ `BukkitAPIExecutor` 反射执行。**字段名三处同步**：`BukkitAPIExecutor.extractThreadSafeData`（Folia 数据提取）↔ `GenericBukkitAPISkill` 格式化 ↔ `TaskExecutor` 占位符 `{step_x.field}`——改任一处字段名必须同改另两处。主线程访问的 API 须登记 `MAIN_THREAD_METHODS`。
- **NEED_INFO 续体**：`PendingResumeManager` 每玩家一槽位，`save`/`claim` 原子。多步任务续体**只重放当前那一个 step**，不重展开整个 TaskPlan——这是**有意设计**（§7）。
- **新建内置 Skill 的产物规范**：前置方案就绪后（方案文档已审批）按统一规范产出全部骨架：`Skill.java`（常量区 / switch 派发 / 权限复查 / 统一文案 / 超时管理）、`SkillName.yml` + `_en.yml`（`|` 文本块 / 三层职责分工 / 类型词汇表 / 占位符规范）、`plugin.yml` 权限、注册代码。**骨架规范只覆盖结构**——业务逻辑（具体 API 调用、算法实现、领域适配、并发编排）在实现阶段补充。**安全/社交白名单只判定不写入**：产出骨架时给出白名单建议条目，由维护者人工复核后手动加入 `config.yml`（`security.player_isolation.allowed_actions` / `social.skill_whitelist`）。

---

## 5. 国际化（i18n）规范 — 每次含中文改动必读

> **凡是 Java 代码里新增或修改的硬编码中文字符串，必须走国际化；改了文案就必须同步翻译资源，否则非中文服的日志/提示会回退成中文。**

### 双体系（按「文案给谁看」分流）

| 场景 | 走哪套 | 写法 | 资源 |
|------|--------|------|------|
| 玩家在游戏里直接看到的命令提示/交互文案 | language.yml | `LanguageManager.getXxx()`，代码里**不出现**中文面量 | `src/main/resources/language.yml`（+ `language_en.yml`） |
| 控制台日志、临时消息、内部提示、技能返回文本 | I18nService + messages_xx.yml | `I18nService.tr(...)` 或经 `PluginLoggerUtil` 自动翻译 | `src/main/resources/i18n/messages_en.yml` |

`I18nService` 以**中文原文为 key**：zh 模式原样返回；非 zh 模式查表，**key 不在表里 → 回退中文**（这就是漏翻的来源）。

### PluginLoggerUtil 自带翻译（日志最常用）— 三规则

所有日志**必须**经 `PluginLoggerUtil`，**禁止直接 `plugin.getLogger()`**。它自动 `tr()` 消息、`trModule()` 模块名，但须按内容形态选对重载：

| 形态 | 正确 | 错误 |
|------|------|------|
| 静态（无变量） | `info("模块", "已加载 5 个技能配置")` | — |
| 动态（含变量） | `info("模块", "已加载 {} 个技能配置", count)` | `"已加载 " + count + " 个"`（拼接串匹配不上 key） |
| 动态 + 异常 | `error("模块", I18nService.tr("失败: {}", msg), e)` | `error("模块", "失败: {}", msg, e)`（异常被当 `{}` 参数，丢堆栈） |

新增日志**模块名**（第一参，如 `"LLM请求"`）也要登记到 `messages_en.yml` 顶部 `modules:` 段。

### 键写法

- key = 中文原文，**逐字符一致**（标点、全/半角、空格都要和代码里完全相同——一个字节不符就静默回退中文）。
- 动态内容用 `{}` 占位符（SLF4J 风格，按顺序填充）；英文翻译里 `{}` 顺序要与中文参数对应。
- 新增消息 → `messages:` 段对应模块分组下加一条（文件头约定「按代码调用位置顺序」）。

### 流程铁律

**任何代码变更或新增——只要出现新的或被修改的中文文案（玩家提示、日志、技能返回文本），就必须检查 i18n 并同步新增 key。** 这条对**方案设计 / plan 模式**同样生效：方案里一出现中文文案就标注「需同步 i18n」，实现时一并补齐。

### 提交前检查清单

- [ ] 新增/修改的中文字符串都走了 `LanguageManager` 或 `I18nService.tr` / `PluginLoggerUtil`。
- [ ] 玩家可见文案在 `language.yml`；日志/内部文本在 `messages_en.yml`。
- [ ] 每个 key 与代码逐字符一致，已补进资源文件。
- [ ] 动态文案用 `{}` 模板重载，没有字符串拼接。
- [ ] 动态 + 异常用了「先 `tr()` 再传 Throwable」。
- [ ] 新日志模块名已登记 `modules:` 段。

---

## 6. 代码与改动约定

### 6.1 文件改动：CRLF 行尾（禁 sed）

仓库 `autocrlf=true`，工作区为 **CRLF**。**禁止用 `sed -i` 等批量改文件**——会把 CRLF 转成 LF，制造整篇伪 diff。改文件用 Edit 工具（保留行尾）；必须批量替换时用「保留 CRLF 的 python 脚本」。同文件多处编辑分多次进行，避免 read-state 失效。

### 6.2 代码注释规范

- **类级 Javadoc 必须含 `@author Zm_Mmm` 和 `@since YYYY-MM-DD`**（日期格式，当天日期。**禁止用版本号**如 `@since 2.2.0`——版本归属看 git，日期是实际编写时间，两件事不应混用）。一行职责描述 + `<p>` 补充说明。`@since` 不可省略。
- **不得**在注释里暴露方案设计/讨论期间的过程标签：修复编号、优先级（P0-P3）、「供单元测试」「与改动前一致」「向后兼容」、事件日期叙述（如「堵死 X/XX 卡死」)等。
- 只写两类：(1) 非显而易见的算法/并发/安全设计理由；(2) 简短的不变量/行为说明。精简中文、维护者视角。
- **禁止类体级分隔注释**：方法与方法之间（含字段组之间）**不得**写 `// ===== text =====` / `// ==================== text ====================` / `// ---- text ----` 这类分隔横幅注释——它们用空行 + Javadoc 即可分隔，横幅纯属噪声。同类风格（无论等号、连字符、星号长度）一律不得出现在方法外。**唯一例外**：方法体内部分段可用此风格注释（如把一个长方法的若干步骤切开），但应尽量精简、能少则少。

### 6.3 命令前缀与新增子命令同步清单

所有命令示例与文档统一 `/kila`（子命令如 `/kila reload`、`/kila skills`）；`/kilacraft` `/ai` `/zm` 仅作别名列出（`/ai` 有冲突风险，不作示例）。`/kila plugins` **仅控制台可用**（玩家执行会被拒绝）。

**新增 `/kila` 子命令必须逐项同步（缺一即功能缺口）**：

1. `KilacraftCommand` 分发 case + `command/impl/` 处理器
2. `TabCompleter` 一级补全（带权限门控；有子动作/参数再加二级补全分支）
3. `plugin.yml` 权限节点注册（管理类节点须加入 `kilacraft.admin.*` 的 children）+ `PluginPermissionEnum` 枚举——权限语义独立成节点，不复用其他命令的（操作权限与信息可见性是两种语义）
4. `commands/commands.md` + `commands_en.md` 命令知识库条目——**权限字段只能是精确权限节点或整行省略**（省略=全体可见），不支持自然语言：`CommandSkill` 按 `player.hasPermission(权限字段)` 精确匹配过滤 AI 可见命令，写「无（xxx 需 yyy）」之类会把命令从普通玩家的 AI 可见列表里整个过滤掉；子动作权限不同必须拆独立条目
5. `language.yml` + `language_en.yml`：`help:` 段帮助行 + `commands:` 段交互文案，`LanguageManager` 同步字段与 getter
6. Mod 面板命令列表 `ModChannelHandler.sendCommandList`（硬编码注册表，新命令须手动加入；`chat`/`plugins`/`share` 有意不进——面板输入模式冲突/仅控制台/有专用分享 UI）
7. 玩家可见功能同步服主指南（中英）；更新日志在发版时统一处理

### 6.4 玩家数据隔离（SkillSecurityFilter）

零信任、非合作式扫描：不信任 Skill 声明的参数名，直接扫 `entities` 的 Value，命中「其他已知玩家名（在线 `ONLINE_PLAYER_NAMES` + 近期活跃 `RECENT_PLAYER_NAMES`）且非自身、非白名单」→ 替换为当前玩家名。复合值（如命令文本）拆 token 逐个扫。**白名单 action（合法跨玩家操作，如转账/TPA）仅审计、不替换**——这是有意边界，不是疏漏（替换会破坏命令）。该拦截器始终运行、不可跳过。

### 6.5 Folia 兼容

**一切调度经 `FoliaCompat`，绝不直接 `Bukkit.getScheduler()`**（Folia 无全局主线程）。Folia 检测靠 `RegionizedServer` 类探测（非接口存在，避免 Paper 分支误判）。命令派发：Folia 下对 Player 用 `EntityScheduler`、非玩家用 `GlobalRegionScheduler`。

### 6.6 批量修改安全规范

**强制规则**：
1. **批量修改前必须先验证基准并备份**：任何涉及超过 3 个文件的代码修改操作，执行前必须：
   - (a) 跑 `mvn -o clean test` 确认当前基准通过；
   - (b) 对未提交的工作区创建 git patch 备份（`git diff HEAD > backup/backup-<分支>-<时间戳>.patch`，`backup/` 已 gitignore）——非破坏性快照，不动工作区，出问题时可按 `git apply` 恢复。**禁止用 git stash 代替备份**（stash 清空工作区，属破坏性操作）。

   两者都确认后才可开始。
2. **出问题立即停止，禁止自行修复**：如果批量操作后 `mvn -o compile` 失败，第一条规则是**停止一切操作，报告维护者**。绝不执行 `git checkout`、`git stash apply`、`git show :$f` 等对工作目录/暂存区有副作用的命令——这些操作的连锁影响对维护者不可见，会毁灭性恶化局面。
3. **强制验证门槛（分层）**：验证分三层，按所处阶段选最小足够的一层——
   - **迭代修复循环**（编译错误定位、单点修复验证）：只跑 `mvn -o compile` 与 `mvn -o test -Dtest=<受影响的测试类>`（§1 已支持定向）。禁止在修复循环里反复跑全量 `clean test`——全量单次约 20s+ 但围绕它的调用链在高上下文位，是额度消耗的主要放大器之一。
   - **模块完成边界**（一个独立功能模块的全部修改完成）：必须 `mvn -o clean test` 全量通过。上一个模块全量未过，绝不进入下一个模块。
   - 规则 1(a) 的基准验证在每个批量修改批次开始时执行一次即可，批内迭代不重复跑。
4. **行尾首检**：服务端工作区 CRLF 与部分测试/文档 LF 混布。任何批量文本编辑脚本必须先探测目标文件行尾（读前几百字节判断 `
` 是否存在），替换 pattern 统一做双形态匹配（`
` 与 `
` 两套）；禁止假设行尾——行尾不匹配会让脚本静默 MISS 或断言失败，同一坑重复触发多轮重跑是已实证的最大无效工作量来源之一。
5. **批量脚本规范**：替换 pattern 必须锚定完整上下文（含前后行/完整方法签名），禁止裸短模式全局替换——枚举项、常量列表等结构化代码极易误伤相邻条目；脚本内每个替换必须带出现次数断言（count == 预期，多一次少一次都拒写）；脚本失败后禁止盲改重跑——先 `git diff <file>` 确认哪些编辑已落盘，再决定续跑还是修复（rep 型函数应在全部替换成功后才写文件，天然整批原子；中途断言失败则该文件未被写入）。

### 6.7 方案设计与优化决策规范（成本收益原则）

**核心原则：技术成本必须划得来**

讨论技术实现、方案细节、优化措施时，AI 协作代理应主动做这两件事：

1. **可以基于需求反向提问**：当需求存在模糊点、边界不清、或不同理解会导致截然不同的实现时，主动向维护者提问澄清，不要默默假设。
2. **可以对不合理需求提出建议**：当某个需求/优化方向的技术成本明显超过收益时，**有义务**指出并建议调整需求，而不是闷头实现。维护者掌握产品全局，但 AI 掌握实现细节——实现层面的「划不划算」判断是 AI 的职责。

**优化决策的思考框架（动手前必过）**：
- **先量化，再决定**：任何性能优化必须先回答「真实场景下的成本到底多少」，而不是停留在「理论上会慢」。虚构的极端场景（百人同时命中、TB 级数据）往往不是真实负载。
- **算清账再选方案**：对比方案时要算 A 层（固定开销）+ B 层（业务逻辑）两本账。常见误判：只看 B 层忽视 A 层。
- **复杂度是负债**：每多一层抽象/索引/状态机，都是后期维护成本。新增复杂度必须换来**真实场景下可度量**的收益，不能为「看起来更优」的架构美感买单。
- **需求可以裁剪**：如果砍掉某个功能能让实现复杂度大幅下降，应该建议裁剪，而不是为了功能完整性硬扛复杂度。功能完整性是产品决策，技术成本是工程判断——后者应当先给出数据，让前者有依据。

**落地表现**：方案讨论中，AI 应主动做成本-收益分析、主动质疑过度工程、主动建议需求调整。最终决策权在维护者，但「这个优化划不划算」的判断必须先摆到桌面上。

### 6.8 契约驱动开发与审计规范（三层审计 + 六大铁律）

**核心认知：实现 ≠ 设计落地 ≠ 测试通过。** 代码能编译、测试全绿，不代表方案文档的语义真的实现了；单文件内"代码没问题"，不代表跨组件链路不断裂。

#### 三层审计法（每轮审查必须覆盖全部三层，缺一不可）

| 层 | 视角 | 审查内容 |
|----|------|---------|
| **L1 单元级** | 代码内部正确性 | 线程安全、并发安全、内存泄漏、资源管理、Folia 兼容、关闭时序、异常处理、SQL 安全、代码质量 |
| **L2 契约级** | 跨组件数据流与格式 | 提示词↔解析器逐字段对齐、生产者输出格式↔消费者期望格式、编排层↔协议层（Mod）、数据从哪来到哪去中间有没有丢失/变形 |
| **L3 集成级** | 端到端与设计意图 | 跨轮/跨阶段状态、边界场景（空/超时/离线/并发/重入/STOP）、**方案文档逐条对照验证设计意图落地**（traceability） |

**每轮审查必须显式声明覆盖了三层**，不能只报"代码正确性结论"。

#### 审查视角清单（每轮审查逐项过，勿遗漏）

- **线程安全**：单例/共享实例的实例字段是否被并发写（跨玩家串扰）；volatile/final/不可变是否到位
- **并发安全**：CompletableFuture 链是否串行；多分支并发（allOf/anyOf）下的共享状态；原子操作（CAS/AtomicReference）
- **内存泄漏**：无界集合只增不减；文件/连接/线程未关闭；回调持有引用防 GC
- **资源管理**：IO 池/连接池/文件句柄的生命周期；超时后底层调用是否取消（orTimeout 不取消底层链）
- **Folia 兼容**：一切调度经 FoliaCompat；玩家绑定 API 用 callSyncOnEntity；不直接 Bukkit.getScheduler()
- **关闭时序**：onDisable 顺序；在途请求关服/玩家下线时的行为（取消/降级/孤儿链）
- **异常处理**：异常是否被静默吞掉；降级路径是否掩盖真实错误；同步 throw 是否逃逸调用链；exceptionally 是否区分异常类型
- **SQL 安全**：列数/参数位置；双库（H2/MySQL）兼容（反引号/大小写/幂等）；迁移的 check-then-act 竞态
- **代码质量**：死代码/未使用 import/注释与代码不符/冗余方法/过时注释
- **隐藏 BUG**：边界值（空/0/负数/超长/尾随空格）；格式容忍度；跨轮 stepId 指向；占位符与签名的一致性
- **逻辑完整性**：循环终止条件；递归深度；竞态窗口；状态机全分支
- **项目全局国际化规范**：新增/修改中文文案是否走 LanguageManager/I18nService.tr/PluginLoggerUtil；messages_en.yml key 是否逐字一致；模块名是否登记
- **项目全局代码注释规范**：类级 Javadoc 含 @author/@since；不暴露过程标签；禁类体级分隔横幅；精简维护者视角

#### 六大铁律（开发阶段强制）

1. **方案文档是需求规格，不是参考**——每个功能实现后，对照文档逐条验证"设计意图落地"（traceability）。文档说"裁决看全部结果"，代码只传当轮 → 是缺陷不是实现选择。
2. **契约先于代码**——写任何跨组件代码前，先明确"生产者的输出格式 + 消费者的期望格式"，钉成测试或断言。LLM 提示词与解析器是契约两端，必须逐字段对齐验证。
3. **修复必须闭环**——修 BUG 后：① 重新推理该路径完整数据流 ② 定向测试覆盖该路径 ③ 检查相邻路径受影响面。测试绿 ≠ 修复正确，跨组件修复尤其如此（修复本身可能引入回归）。
4. **测试测行为契约，不是测代码不崩**——契约场景（格式/跨轮/边界/离线/STOP/超时）必须显式覆盖。happy path 全绿但契约断裂 = 白测。
5. **小步验证，问题前置**——大改动拆小步，每步完成做三层验证（编译 + 定向测试 + 契约/设计对照）再进下一步。一次改 5 个模块再统一验证 = 问题堆积。
6. **审计带对抗性视角**——主动问：哪里会断？数据丢在哪？消费者会收到什么？修复破坏谁？边界（空/超时/离线/并发/重入/STOP）枚举了吗？不要只确认"代码对不对"。

#### 审查报告格式

每轮审查报告必须包含：
- **三层声明**：本报告覆盖 L1/L2/L3 哪些层（显式列出）
- **视角清单勾稽**：上述 13 项审查视角逐项给出"发现/无问题"结论
- **严重度分级**：HIGH（功能错误/数据泄露/死循环/不可逆操作风险）/ MEDIUM（降级路径错误/资源泄漏/边界缺陷）/ LOW（清理项）
- **修复闭环**：每个修复项标注"修复后定向验证"方式

### 6.9 提示词优化通用性原则

任何 LLM 提示词（intent_prompts.yml / llm.yml / skills/*.yml 描述 / behavior.yml 提示词段）的修改与优化必须遵守：

1. **全局通用、抽象原则式**：通用提示词不得带过于具体的示例——无论正例还是反例，具体示例会被模型复制或引导（错误示例会被模型模仿）。措辞用「模式规则 + 占位符」，不出现具体技能名/动作名/JSON 示例。
2. **专项优化也部分抽象，禁止测试场景打补丁**：skill 描述等专项优化不得引用测试输入的原文，否则只对测试输入生效而非普适改进（假阳性）。专项优化同样提炼抽象模式（如「购买意图 → 打开购买页或发起求购」而非「我要买X」），必要时泛化既有示例。
3. **意图识别提示词改动前必须全局精读**：intent_prompts.yml（中英）是全局通用提示词，任何单点修改前必须通读全文，站在全局角度核对——新规则不得与既有规则的语义冲突（如结论句机制、询问句规则、时序语义、安全红线、能力缺口声明之间的互斥与优先级），也不得重复既有条款造成冗余。修改后中英镜像同步。

---

### 6.10 大型实施的会话拆分与上下文纪律

大规模改造（跨多个实施阶段 / 涉及文件数十个）的额度成本主要来自**单会话上下文的复利**：上下文只增不减，每次工具调用都重新处理全部历史，几百次调用 × 持续膨胀的上下文 = 平方级放大。纪律如下：

1. **按方案阶段拆会话**：实施方案（wiki/待实施/ 或 plan 模式产物）写明实施顺序后，每个阶段（Gate）独立开会话执行；新会话开工前重读方案对应章节 + `git diff --stat` 重建现场认知，收尾时在方案文档勾选该阶段进度。方案文档是跨会话的唯一可靠交接物——写得越精确，拆会话的质量损失越小。
2. **上下文压缩后先重建现场**：会话中途被压缩后继续编码，必须先 `git diff --stat` + 抽验关键改动文件（压缩摘要可能丢失「哪些编辑已应用」的精确状态，盲目续编会对已改代码二次套用 pattern）。
3. **大文件禁止无定位全文读**：超过 400 行的文件先 grep 锚定符号/行号，再按范围读（±40 行）；仅当需要整文件重写时才允许全文读入。全文读入的大文件会永久占据后续所有调用的上下文。
4. **调研代理节制**：规划期 Explore 代理是隐藏的额度大头（每个数十万至百万 token）。优先复用已有文档与记忆；确需代理时按问题域合并（≤3 个），并明确要求「结论优先、不贴文件全文」。

### 6.11 提交信息规范（Conventional Commits）

采用 [Conventional Commits 1.0.0](https://www.conventionalcommits.org/zh-hans/v1.0.0/)（开源社区主流共识；语义化、可自动生成 CHANGELOG）：

```
<type>(<scope>): <description>

[body]

[footer]
```

- **type（必填，白名单）**：`feat` `fix` `docs` `style` `refactor` `perf` `test` `build` `ci` `chore` `revert`
- **scope（可选，受影响模块）**：取受影响的顶层包名（如 `skills` `llm` `db` `service` `command` `config` `compat` `i18n`）；跨包的构建变更用 `build`；无单一归属时省略
- **description（必填）**：英文祈使句（"add" 不是 "added"/"adds"），建议 ≤ 72 字符，结尾不加句号
- **body（可选）**：仅在动机与背景从主题行看不出来时写，保持简短，只讲**为什么改**（怎么改 diff 自己会说话）；英文，且必须满足下述精简要求
- **footer（可选）**：
    - `Closes #N`：关联并自动关闭 issue
    - `BREAKING CHANGE: <说明>`：破坏性变更（同时 type 后加 `!`，如 `feat(skills)!: ...`）
    - `Assisted-by: AI coding agent`：AI 代理参与生成的提交**必标**，固定取值，不写具体代理名称与邮箱
- **语言**：提交信息一律英文（国际化开源共识；文档与代码注释仍用中文，与此不冲突）

**精简原则**——提交信息是给未来读者的语义摘要，不是变更报告。**主题行能说清的不写 body，一行能说清的不用两行**：

1. **主题行讲语义**：一行讲清这个提交做了什么——在 `git log` 里扫主题行就能定位到目标提交，不需要点开 body。
2. **body 只写动机**：仅在「为什么改」从主题行看不出来时补 1–3 行；讲动机与背景，不展开实现。
3. **不写过程细节**：文件清单、实现步骤、逐项枚举、内部评审编号、内部设计文档章节引用，一律不进提交信息——仓库外读者没有这些上下文，也无法核实。
4. **少用内部术语**：用仓库外工程师也能读懂的通俗语义描述，不堆项目黑话。
5. **自检**：删掉 body 只剩主题行，信息损失可接受吗？可接受就删。body 总是写很长，通常说明该提交该拆（原子提交）或该开 issue 记录。

**原子提交**：一个提交一个意图。禁止在同一提交中混合功能变更、格式化重排、无关顺手修改。发现任务外问题时：记 TODO 或开 issue，不顺手修。

示例：

```
fix(websearch): keep the date filter when a query is truncated

The recency suffix was appended last, so long queries lost it.
```

```
build: keep local probe sources out of the default test build

Assisted-by: AI coding agent
```

### 6.12 第三方插件集成策略与编译桩

按「能否快速、合法地拿到公开构件」归档，新增集成前先对号入座：

| 情形 | 做法 | 现有集成 |
|------|------|---------|
| 有公开构件且可稳定获取 | `provided` 依赖，直接调用 | Spark、CMI（JitPack） |
| 无公开构件，或许可不允许转发、仓库不可用 | **编译桩** + 直接调用 | MythicMobs |
| 类型无法用桩表达 | 反射 | GlobalMarketPlus（当前） |

- **编译桩**：只含类头与方法签名、不含实现，由 `StubGen` 依据真实 jar 生成，源码隔离在 `compat-stubs/`，作为附加源码根参与编译，由 shade 过滤器排除出发布包；运行时生效的是服务器上的真实插件。用法、重新生成与新增集成的步骤见 `compat-stubs/README.md`。
- **不要手工修改桩，也不要把第三方 jar 提交进仓库**（`lib/` 不入库）。`lib/` 下有真实 jar 时 `StubContractTest` 会做契约校验；升级第三方插件的适配版本时，必须用新 jar 重新生成并校验。
- **不得从 `target/classes` 目录直接加载插件**：桩类会遮蔽服务器上真实的同名类。运行与分发一律使用 shade 后的 jar。
- **新增桩的顶层包时**，必须在 `pom.xml` 的 shade 过滤器与 JaCoCo 排除里各加一条规则；`StubContractTest` 会核对，漏了则构建失败。
- **调用第三方插件的入口**（技能执行、启动期注册）捕获 `Exception | LinkageError`：服务器上的插件版本与编译目标不一致时抛出 `NoSuchMethodError` 之类，按该集成不可用处理，不拖垮核心流程。

## 7. 关键设计约束 — 勿擅改（改动前先与维护者确认）

这些是经过深思的既有设计，看起来像 bug 或「可以更好」，但改了会破坏正确性或返工：

- **NEED_INFO 续体只重放单步**：多步任务遇到 NEED_INFO，玩家确认后只重放当前那一步，不重展开整个 TaskPlan。勿自行改成整 plan 重建。
- **conversation.trace 执行轨迹持久化（取代 reasoning 列）**：schema v3 加 `trace TEXT`（JSON，stages 数组：reasoning 段 phase+content+elapsedMs / skill 段 stepId+skill+action+status+message+round+elapsedMs / verdict 段 round+mode+reasoning+elapsedMs——reasoning/verdict 段耗时由收集器 onLlmCallComplete/onVerdictComplete 按开始时间戳现算，skill 段沿用 StepEvent）与 `elapsed_ms BIGINT`（assistant 回复端到端耗时，RequestContext.requestStartedAt 起算、saveToHistory 写入、HISTORY_SYNC 下发），不再有独立的 reasoning 列。DB 是真源——下线重连/重启/滚动加载均从 DB 取完整轨迹（无盲区）。`RequestTraceCollector`（`service/lifecycle/`）是 per-request 临时累积器（三接口 hook：`onReasoningChunk`/`onLlmCallComplete` 收 reasoning、`onStepComplete` 收 skill、`onVerdictComplete` 收 verdict），终态一次性 `getAndSerialize` 序列化随 saveToHistory 写入。**勿改成每阶段同步持久化**（write-behind 终态一次写，同 conversation 现状语义）；`SSEParseResult.reasoning` 回传完整思考链（`fireLlmCallComplete` 回传实际 reasoning，供收集器按阶段封段）。
- **多会话模型（会话系统改造，2026-08-23 实施）**：对话按 `kca_conversation_session` 会话实体组织，`conversation.session_id` 归属（0=旁路桶：greeting/人格/遗留）。核心不变量：①**重登默认新会话**——主池懒加载已删除，切换/恢复（`switchSession`/OPEN_UI 声明）是唯一 DB 加载路径；②**会话行懒创建**——首条消息时 INSERT（标题=首条消息截 32 code points 直写），无空行垃圾；③**选中权归客户端进程**——无服务端指针持久化，OPEN_UI 携带 selectedSessionId 声明恢复，客户端重启=无声明=新会话视图（clear:true 空 sync——客户端免疫层忽略普通空 sync）；④**会话级并发**——请求绑定 ctx.sessionId，同会话在途拒绝（REJECTED in_flight）、跨会话自由并发；切换/新会话零门禁零副作用；⑤**SessionKey 复合键控**——RequestLifecycleManager/RequestTraceCollector/PendingResumeManager/CommittedActionCache/ModLifecycleListener/GenericLLMProvider 三 map/StreamOutputManager/PendingEditStash/SkillInternalCallSupport 全部 per-(player,session) 键控，双会话并发数据不串；⑥**归属校验红线**——SESSION_SWITCH/USER_INPUT/OPEN_UI 携带的 sessionId 必须经 isSessionOwnedBy 校验（防伪造他人会话 id）；⑦**submit 入队时捕获 sessionId**——切换后旧会话消息按各自归属落盘（FIFO 不串会话）。`/kila clear` 与 `/kila history` 已彻底移除（会话模型下无存在意义），`/kila session list/new/switch/show` 承接。
- **断点续传不建表，靠对话历史 + LLM 自主决策 + committed 兜底**：不新建 task_session 表 / 续传注入机制 / 同步通路（过度设计）。中断时 `endRequest` 兜底写入（user + `buildInterruptSummary` 执行进度摘要 + trace，**含思考到一半的内容**——`onReasoningChunk` 持续累积 pendingReasoning，HTTP 中断未触发 `onLlmCallComplete` 时 `getAndSerialize` 仍封段带出）。下次请求 LLM 从历史 content 读执行进度摘要自主决策续传（继续/重做/询问玩家）。玩家切走会话不回 = 玩家自己的选择。committed 是代码兜底，非主防线。
- **CommittedActionCache committed 跨请求，逻辑任务边界清空**（`service/lifecycle/`）：per-player 内存态签名集（`CumulativeResults.commit` 委托写入 + `isCommitted` 委托查询），**正常完成（outputTaskResult DONE 转述成功）清空、中断保留、`onPlayerQuit` 清理**。生命周期边界 = 一个完整逻辑任务（开始→中断→续→正常结束）。连续相同操作（每次正常完成清空）不误挡；中断续传时已执行副作用不重复。进程重启丢（有意——trace 历史兜底）。主防线是 trace 历史（LLM 看到进度不重做），committed 是 LLM 万一忽略时的硬挡。
- **勿重建 STAGE_BREAK 协议或独立 reasoning 列**：reasoning 统一进 trace 的 reasoning 段 content，由 RequestTraceCollector 结构化收集。
- **知识库统一无结构、不加元数据**：召回靠内容优化 + 检索引擎调优（语料播种词典、软阈值、RRF），不引入结构化标签。
- **检索词只来自玩家原始输入**（`GenericLLMProvider.extractSearchQuery`/`extractCleanContent`）：知识库检索查询词必须只含玩家原始输入——`[识别说明]`（意图识别 reasoning 注入）、`[执行结果]`（技能执行产物，message 形态不可控且含坐标/数量等动态数据）均为噪音，不得进检索词。原因：玩家原始意图已覆盖检索意图（核心概念都在输入里），执行结果增量对静态知识库检索无增益，且执行结果每次不同会污染检索词稳定性。各路径提取：意图识别用「用户说：」标记；二次分析用 `[用户输入]` 段（`findNextMarker` 含 `[识别说明]` 边界）；普通 AI 注入（`[识别说明]`/`[系统提示：`）截断。
- **默认 BM25、不引入 Rerank**：目标用户是非技术服主，几乎无人开 Embedding。检索优化聚焦 BM25 默认路径。
- **IDF 用 `ln(1+x)`（BM25+ 形式）而非经典 `ln(x)`**（`BM25Scorer.computeIdf`）：后者在 df>N/2 时为负，会与外层 `score>0` 过滤冲突。`totalDocs≤0` 返回 1.0 等价不做 IDF。
- **软阈值无需「兜底返回 1 条」**（`KnowledgeRetriever.applySoftThreshold`）：数学保证最高分过噪声地板时必返回 ≥1 条，别画蛇添足。
- **`DatabaseManager.createProvider` 先 initialize 再发布 volatile**：否则 reload 期间异步刷盘拿到半成品 Provider 抛 NPE。
- **H2/MySQL 双兼容 SQL 约束**：`value` 列名反引号、`UPDATE`-first + `INSERT`-fallback（不用 `ON DUPLICATE KEY UPDATE`）、派生表包裹 `LIMIT`、`INFORMATION_SCHEMA` 查索引存在性。改任何 SQL 必须两库都验。
- **共享表 vs 隔离表 + 水位策略两类**：`player_profile`/`social_relation` 跨服共享（无 server_id）；`conversation`/`server_event`/`skill_log` 按子服隔离。清理/衰减用全局水位（替所有子服执行）；社交提取用带 server_id 后缀水位（各子服独立）。改分布式定时任务前先确认用哪类。
- **画像分析 prompt 红线**：严禁记录任何会变的数值快照（余额/库存/坐标/在售商品等），只记定性关系与稳定倾向。改 prompt 要同步 yml 和代码两份。
- **§c 错误信号协议**（§2.4）：所有 LLM 错误返回走 `LLMResponseUtil.errorResponse()`。
- **`language.yml` 的 `commands:` 段 key 必须无前缀嵌套写**（段内 `reload-success:`，读取为 `commands.reload-success`）；带 `commands.` 前缀的扁平 key 在 Bukkit `getString` 下静默失败、服主改了不生效。
- **H2 TCP Server 默认无认证**：`allow_others` 默认 `false`（仅 localhost，安全）；若服主改为 `true` 会暴露全部数据，仅可信内网调试用。
- **玩家自定义监听（WatchSkill）**：玩家指定监听条件（如"盯铁锭到64个""BOSS刷新了提醒我"）由 `WatchSkill` + `WatchService` 实现。**两类监听来源**（按触发机制分）：**轮询型（POLLING）**——定时执行内置 skill 的只读查询 action 取返回值字段比较（直接 `skill.execute` 带 5s 超时 + SkillSecurityFilter 消毒，绕过审计表）；**事件型（EVENT）**——`PlayerWatchListener`（**全局单例**，初始化注册一次常驻，非每玩家一实例）监听 11 种高价值 Bukkit 事件（熔炉烧好/作物成熟/实体死亡/生成/玩家死亡/传送/升级/换世界/方块破坏/钓鱼/聊天），命中 filter 即触发。事件命中后通过 `eventType → Set<WatchRef>` 反向索引定位订阅者（`WatchService.findEventWatches`），索引短路（无人订阅时零成本 return）——避免「每玩家一 Listener」在无人订阅时的事件放大开销（高频事件在每玩家模式下会唤醒 M 次 Listener 全做空功）。事件归属三模式：玩家自身（O(1)）、击杀者归属、坐标距离（**基于 watch 创建时快照位置**，非玩家实时位置——消除 Folia 跨区域读 getLocation 的风险；玩家走开后仍触发，盯的就是那个位置）。事件型冷却用 `AtomicLong` CAS（`Watch.casFireTime`），并发事件下仅一个通过。**触发后只通知 AI，不做回调执行**（复用 `LLMOutputCoordinator.outputAnalysisResult`）；通知完成后 `TriggerActionPresenter`（`service/trigger`，TRIGGER_ACTION 调用类型）把玩家创建时表达的后续动作意图（note/intent）经一次轻量 LLM 调用转换为「可执行操作」点击项展示——玩家点击即 `/ai {完整指令}` 发起（完整指令自带意图，意图识别无需历史/注入上下文，不写对话历史）。**与对话推荐系统是「通用内核双调用者」架构**：SuggestionService（主动预测）与 TriggerActionPresenter（被动确定性输出）共用 `SuggestionDisplayer` 展示内核（可点击项 + RUN_COMMAND）与 `SilentCallHandlerFactory`（common/util，静默 handler 工厂）——内部实现完全复用，新增调用者只写自己的生成逻辑。取值类型 number/boolean/string 运行时自动识别（`ProbeValue.from`）。监听**内存态、不持久化**——下线暂停 + 延迟删除窗口（offlineGraceMinutes 超时统一清理 watch + 索引，防永久离线泄漏；下线不清索引便于窗口期内重连恢复）。完成写 `server_event`（`PLAYER_WATCH_TRIGGERED`）。**放弃第三方 SPI Skill 自动注入**（风险不可控）——只支持内置 skill 的 `ProbeSource` 标注 action（内部接口不进 SPI）。分类上限：轮询≤3/事件≤5 + 全局 200 + 同玩家轮询合并为单定时器。CAS 防重入 + 连续失败 3 次自动删除。事件判定细节：熔炉末次烧炼（source.amount<=1）、作物成熟（getNewState()+Ageable maxAge）、钓鱼（PlayerFish state 过滤）、聊天（keyword 包含匹配）。**不做区块索引**（成本收益比差：快照语义下 O(N) 遍历的 N 小且每次是纯数学运算，区块索引的 81 次 chunk 查询在真实场景反而更慢）。
- **跨玩家监控（PlayerWatch）**：玩家订阅其他玩家上下线通知由 `PlayerWatchSkill` + `PlayerWatchService` 实现。订阅**内存态、不持久化**——订阅者下线自动清空（上限 5 个/玩家）。通知走统一 `LLMOutputCoordinator.outputAnalysisResult(... SKILL_RESULT ...)` 输出载体（监听/订阅通知即玩家延后请求的技能结果交付）。
- **SkillResult 三分载荷：data 机器消费 / message 人读摘要 / evidence 预算内证据（红线重述版，2026-08-26 落地）**：红线表述为「**批量数据不自动进提示词；LLM 可见内容必须走显式的、有预算的通道**」（取代旧「data 不进 LLM」一刀切）。三个字段各司其职：①`data` 纯机器消费——占位符解析（`TaskExecutor.resolvePlaceholders`，`{step_1.field}`）与 Watch 阈值比较两处，绝不进 LLM；②`message` 人读语义摘要——面板/trace 展示 + 裁决与二次分析输入的主体；③`evidence`（可选，`withEvidence` 设置）原始证据摘录——消费者=裁决输入 + 二次分析输入（各自受 `EvidenceBudget` 预算：全局 4000 字符水位公平分摊 + 单步 2000 封顶，超限截断标注 `[证据已截断]`；**代码常量不进配置，数值调整走改码**）+ trace skill 段 + Mod STAGE_PUSH + 公开 `KilacraftStepCompleteEvent`（均走 StepEvent 构造点单步封顶）；**不进**对话历史、流式输出与 data 消费路径。内置 skill 判定准则：「原文仅供裁决/诊断、应答只需摘要」→ evidence（log_analyze 命中行、config_read 对照 diff）；「原文即交付物」→ 留 message 勿复制进 evidence（file_ops.file_read / websearch / webfetch / config_read.read / server_health.read_report——无摘要层可拆，搬进 evidence 反受 2000 封顶截断造成退化）。敏感项掩码在 skill 侧先行完成（evidence 原文摘录不做 i18n）。
- **并发在 Skill 内部，不在编排层（底层架构原则，勿违背）**：`TaskExecutor`（及未来的 `ReActExecutor`）保持**严格串行编排**，不引入「无依赖步骤并行」机制。需要并发的业务逻辑（如批量 websearch、批量查询）**由 Skill 自己在内部实现并发**（典型形态：暴露批量 action 如 `search_batch`，单次 `execute` 内部并发处理），对外仍是单次调用。这是深思熟虑的架构决策，不是「还没做」：
  - **SPI 黑盒使全局并行不可控**：第三方 Skill 对框架是黑盒，无法检测/修复/穷举其并发安全性。`Skill` 接口的隐含契约是「串行调用」——第三方开发者会合理地使用实例字段缓存、假设 step 顺序执行。一旦编排层并行，数据竞争（不抛异常、返回错误数据、难复现）会让第三方 Skill 成为沉默错误源，最终归咎于 Kilacraft-AI。当前 SPI Javadoc **无任何线程安全约定**。
  - **分级并行（内置白名单 + 第三方黑名单 + `isConcurrent()` 标记）成本不划算**：真实多步任务占比低，复杂任务走串行循环、PAE 路径流量进一步压缩，并行收益持续衰减；而负债实打实（层级调度 + 来源判定 + 降级逻辑 + 新 SPI 接口 + 文档测试）。
  - **贴合「语义监督/句法执行分离」**：编排层做确定性的简单事，并发语义归属正确（Skill 最懂自己的并发边界——websearch 是 IO 并发、某 Skill 可能是 CPU 并发，统一抽象反而失真）。
  - **遗留次级问题（提示词层未来优化，不影响本原则）**：若编排产出多个独立 Skill 调用而非单个批量 action，则各 Skill 内部并发能力无法生效。未来在**提示词编排层**引导 LLM 产出批量 action（如单个 `search_batch`）而非多个独立 action（如 3 个 `search`）。
- **执行器组件应无状态、可并发安全调用**：禁止持有「当前调用上下文」型实例字段（player、target 等），一律参数透传——上下文型实例字段在并发下会把结果串到错误玩家（沉默错误）。并发安全责任在组件内部解决，不靠编排层串行化兜底。
- **WebFetch SSRF 防护三件套（有意设计，勿回退）**：`WebFetchSkill` 的 SSRF 防护由三个互补机制组成，缺一不可——(1) **IP 检查内嵌 DNS 解析**：`SSRF_GUARD_DNS`（静态 `Dns` 实例）在 OkHttp 取 IP 时同步校验内网/回环/链路本地地址，校验失败的地址以 `UnknownHostException` 抛出。**OkHttp 实际连接的 IP 就是校验通过的 IP**，从根上消除「校验一次、连接另一次」两次独立 DNS 解析之间的 DNS rebinding（TTL=0 攻击者中途切 IP 到内网）TOCTOU 窗口。**禁止改回 `InetAddress.getAllByName` 预检查 + OkHttp 默认 DNS 连接**的写法。(2) **响应体字节级硬限制**：`readBodyWithLimit` 先用 Okio `source.request(maxBytes+1)` 判定是否超限，再从缓冲区读出（不足上限时完整返回），峰值内存严格受 `max_body_size_mb` 限制（默认 2MB）。**不要用 `readByteArray(n)`**：它要求恰好 n 字节，响应体更小时会抛 `EOFException`。**禁止改回 `response.body().string()` 全量读取后 `substring` 截断**——后者峰值内存不受控，超大页面可致 OOM（VPS 场景致命）。(3) **强制 HTTPS**：`normalizeScheme` 把 `http://` 升级为 `https://`（SSRF 开启时），`checkScheme` 随之收紧协议白名单为只允许 https，防降级/中间人注入。SSRF 检查（含 DNS）**全部走异步**（`doFetch` 内），不在 `execute()` 同步路径执行——避免阻塞 `SkillManager.executeSkill` 调用栈（可能在主线程/区域线程）。

---

## 8. 发布与版本

- **双仓库镜像**：GitHub + Gitee 同步发版。**版本检测按 i18n 语言选源**：中文 → Gitee，其他 → GitHub（`UpdateChecker`）。Gitee API 缺字段需做兼容（下载 URL 按 tag 合成、日期回退 `created_at`）。
- **版本号**：`pom.xml` 的 `<version>` 是唯一真源；`plugin.yml` 用 `${project.version}` 占位符。发版三处对齐：pom 版本 → 更新日志中文（`doc/文档/更新日志.md`）→ 更新日志英文（`doc/en/Changelog.md`），格式与历史版本一致，站在使用者/服主角度精简撰写，勿堆技术细节。
- **`/kila reload`** 级联所有 ConfigManager；重载前快照 `isChinese`/`isEmbeddingEnabled`，变更则全量重建知识库（分块 + BM25 统计 + Embedding 缓存），并调 `TextProcessorFactory.reset()`、`LLMBudgetManager.refreshBudget()`（重载全局 LLM 预算与熔断阈值）。

---

## 9. 文档边界（东西放哪）

| 位置 | 内容 | 受众 |
|------|------|------|
| `CLAUDE.md`（本文件） | 开发规范、架构导览、约定、勿改约束 | 开发者 + AI 协作代理 |
| `doc/文档/` | 功能文档（服主指南、配置指南、架构详解等）+ `文档索引.md` | **使用者**（服主/玩家/第三方开发者） |
| `doc/en/` | 上述文档英文版 | 国际使用者 |
| `src/main/resources/` | 配置默认值（config/llm/knowledge 等 yml）+ i18n（language.yml、i18n/messages_en.yml）+ plugin.yml | 运行时资源 |

**勿把开发规范塞进 `doc/`**——那是给使用者的；开发规范只放本文件。

---

## 10. 何时回来更新本文件

CLAUDE.md 会随项目演进而过时。出现以下情况**必须**同步修订本文件：

- **架构/流水线变更**：新增/移除核心阶段（如改两阶段意图识别、新增请求入口、调整 onEnable/onDisable 顺序与依赖）。
- **新增顶层包或大改包职责**（§3）。
- **i18n 体系变更**：新增语言包、改翻译引擎、`PluginLoggerUtil` 翻译规则变化、新增配置文件。
- **构建/测试方式变更**：换 JDK 版本、改构建命令、测试基础设施变动（如不再用 JaCoCo、surefire 配置大改）。
- **新增或废除「勿改」约束**（§7）：做出新的有意设计决策、或某项约束已解除。
- **发布流程变更**（§8）：仓库迁移、版本检测逻辑变化、发版步骤调整。
- **命令/权限模型变更**：新增子命令、改前缀约定、调整权限节点结构。
- **Folia 兼容策略变更**：调度抽象重写、检测方式变化。

**修订原则**：保持精简可扫描（本文件每次会话都会加载进上下文）；引用关键 `file:line` 便于定位，但行号会漂移——优先描述「类 + 职责」，行号作辅助。改完跑一遍 `mvn -o clean test` 确认描述与现状一致。
