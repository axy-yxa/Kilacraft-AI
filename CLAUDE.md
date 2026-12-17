# CLAUDE.md

> 本文件是 **Kilacraft-AI 的开发规范与项目导览**，面向在仓库内工作的开发者与 AI 协作代理。
> Claude Code 会在每次会话自动加载本文件；人类开发者也请在动手前通读。
> 它不是给服主/使用者的文档——那些在 `doc/` 下（见 §10）。

---

## 0. 一句话定位

Kilacraft-AI 是一个 **Minecraft LLM Agent 插件**：玩家在游戏内用自然语言对话，插件经两阶段意图识别路由到「技能（Skill）」执行，再用 LLM 做二次总结后输出；另有两套 AI 主动层——**玩家自定义监听（WatchSkill）**与**跨玩家上下线订阅（PlayerWatch）**，在玩家非即时感知的时机主动发声。支持知识库 RAG 检索、玩家画像、第三方插件集成，兼容 Spigot/Paper/Folia。

- **技术栈**：Java 17 · Maven · Bukkit/Paper/Folia（api-version 1.16）· OkHttp + Gson · HikariCP · H2/MySQL · HanLP（中文分词）· bStats · Lombok
- **主类**：`com.zm.kilacraftAI.KilacraftAI`（单例，`KilacraftAI.getInstance()`）
- **命令**：`/kilacraft`（别名 `kila` / `ai` / `zm`），文档统一用 `/kila`
- **分支**：`master` 为主干（PR 目标）；特性分支命名如 `future-<版本>-<日期>`
- **提交**：Conventional Commits，**一律英文**（`fix(llm): …`、`feat(bukkit): …`、`docs: …`），正文说清改了什么、为什么、影响面，末尾加 `Assisted-by: AI coding agent` 尾注；**未经用户明确要求不要提交**；在 `master` 上改动前先开分支；提交前必须过一遍 §6.9 的自审流程

---

## 1. 构建与验证

```bash
# 离线全量构建 + 测试（依赖已缓存时用 -o；首次或更新依赖去掉 -o）
mvn -o clean test
```

- **全部测试通过才算改动合格**。不在此记录测试数量——以 `mvn test` 的输出为准。JaCoCo 覆盖率报告生成在 `target/site/jacoco`。
- **surefire 配置**见 `pom.xml`：单 JVM、有 fork 超时；`argLine` 带 `-Djdk.attach.allowAttachSelf=true`（JaCoCo agent 在新版 JDK 上需要它），改 surefire 配置时不要丢掉。
- **只跑某个测试类**：`mvn -o test -Dtest=<测试类名>`。
- **改完代码只跑到 `test`，不要主动 `package`**：AI 代理改完代码，验证止于 `mvn -o clean test`（编译 + 单测通过即可）。**不要顺手执行 `mvn package`、不要替维护者产出 jar**——维护者往服务器上部署真机测试时会自己重新打包，代理打的包既多余，又可能因为中间还有未提交的改动而与最终发布物不一致。只有维护者明确要求打包时才执行。
- **产物**（供参考，由维护者构建）：shade 后的主插件 jar + `maven-assembly-plugin` 产出的 `Kilacraft-Skill-API` jar（第三方技能开发用的 SPI 包，见 §4）。发布渠道与 profile 的对应关系见 §8。
- **编译桩**：第三方插件 API 的编译桩在 `compat-stubs/`，只含签名、不进发布包，构建时自动参与编译；详见 §6.8 与 `compat-stubs/README.md`。
- **版本号**：改 `pom.xml` 的 `<version>`；`plugin.yml` 用 `${project.version}` 占位符自动跟随——两处不要写死不一致。
- **红线**：任何代码/资源改动后，提交前必须 `mvn -o clean test` 通过；只改注释也要编译验证。

---

## 2. 代码架构

### 2.1 启动与生命周期（`KilacraftAI`）

`onEnable()` 按严格顺序初始化（行号会漂移，按方法名找）：

1. `instance = this`（单例）→ `saveDefaultConfig()`
2. `initializeManagers()`：config → i18n → language → personalities → conversation → **数据库**（含 EventCollector / Profile / SocialGraph / 持久化与定时任务；失败则 `databaseManager=null` 降级继续启动）
3. `initializeKnowledgeSystem()`：加载知识库 → **`new LLMManager()`** → KnowledgeRetriever（注入 BM25 参数）→ buildChunkCache / computeAvgDocLength → 条件初始化 Embedding → 词典 → InternalEnumRegistry → ItemTranslator
4. StreamOutput → SoundEffect → **ResponsePipeline**（AIResponsePipeline）→ **LLMOutputCoordinator**（内含 LLMAnalysisService + **LLMBudgetManager**，全局 LLM 预算与熔断）
5. `initializeChatAndCommands()`：注册 `/kilacraft` + ChatListener + LoginGreetingHandler
6. MythicMobs 占位符：挂官方事件 `MythicPlaceholdersLoadEvent` 的监听器（需 JDK ≥21；登记在事件回调里完成）
7. `initializeSkillsSystem()`：SkillConfig + IntentPrompt + **SkillManager + registerDefaultSkills** → **SkillSecurityFilter** → PendingResumeManager → IntentRecognizer → 延迟若干 tick 经 SkillRegistry 发现第三方 SPI 技能
8. Admin 系统（ServerHealthGuardian 三重依赖：DB + 开关 + 诊断模型；Spark 检测失败会定时重试）→ **`initializePlayerWatchSystem()`**（跨玩家上下线订阅：PlayerWatchService + PlayerWatchSkill）→ **`initializeWatchSystem()`**（玩家自定义监听：WatchConfigManager + WatchService 单例 Listener init + WatchSkill，依赖 skillManager 就绪）→ Metrics → 启动横幅（含异步 UpdateChecker）

**`onDisable()` 顺序敏感**，违反会丢消息或竞态：先 cleanup 各 Manager → `taskScheduler.shutdownAll()`（必须在 persistence flushAll **之前**）→ persistence.shutdown → profile.flushAll → **`FoliaCompat.shutdownIOPool()`（必须在 database.shutdown **之前**，否则异步写入因连接池关闭失败丢消息）** → database.shutdown → llm.shutdownAll → **`PendingResumeManager.clearAll()`**（高风险待确认操作绝不跨重启复活）。改 onDisable 务必保持这个顺序。

**条件加载**（`plugin.yml`）：GlobalMarketPlus → 市场技能 + 事件采集；CMI → CMI 技能；Spark → 健康守护采样——三者走 `softdepend`（它们先启用，本插件再挂接）；Vault 仅声明、代码内无硬集成。**MythicMobs 走 `loadbefore`**（本插件先启用，JDK21+）——必须在它启用之前挂好 `MythicPlaceholdersLoadEvent` 的监听器才接得住开服那一次事件，原因见 §7，不要改回 `softdepend`。

### 2.2 核心 AI 请求流水线（玩家消息 → AI 回复）

```
ChatListener（玩家聊天 / 连续对话模式 / 关键词触发）
  └─ 异步懒加载历史（ConversationPersistenceService.loadHistoryIfNeeded）
     └─ AIRequestHandler.handleAIRequest → buildPlayerContext(RequestContext) → handleAIRequestInternal
        ├─ [短路] PendingResumeManager 有活跃槽位 → classifyPendingResponse（关键词免 LLM / 单次 LLM 分类）→ handlePendingAction
        └─ runNormalRecognition → SkillIntentRecognizer.recognizeIntent（两阶段，.orTimeout(120s)）
              ├─ Phase 1：精简描述选 Skill 分类（静默 Handler，不开知识检索，JSON 输出）
              └─ Phase 2：全量描述选 action + 提取参数（开知识检索）→ SkillIntent（单意图）/ TaskPlan（多步）
           → dispatchIntentResult
              ├─ TaskPlan 且多步 → TaskExecutor（拓扑排序、占位符解析、算术固化）→ AnalysisSummary
              ├─ SkillIntent 且合法 → SkillManager.executeSkillByIntent → AnalysisSummary
              └─ 其他 → 回退普通 AI
           → LLMOutputCoordinator.outputAnalysisResult → LLMAnalysisService（二次分析，LLM Provider）
           → AIResponsePipeline.send（音效 + Markdown→MC + 载体路由）→ MessageDispatcher（CHAT/ACTION_BAR/BOSS_BAR/TITLE/SIDEBAR）

回退普通 AI → GenericLLMProvider：玩家主动对话且对话模型是 DeepSeek 时声明 deepseek_web_search（模型自主决定是否搜索；
             能力以 DeepSeekServerTools 的探测结论为准）→ CitationProcessor 清理引用标记并附「来源」→ 同一条输出管线
```

**关键咽喉与不变量**：
- **玩家数据隔离唯一咽喉**：`SkillManager.executeSkillByIntent` 调 `SkillSecurityFilter.sanitize`，拦截器**始终运行、不可跳过**（§6.4）。
- **后台 LLM 调用绝不打扰玩家**：意图识别 / 续体分类统一用 `buildSilentHandler`（`SkillIntentRecognizer`），`isStreamOutputEnabled()=false`。
- **§c 错误信号协议**（§2.4）。
- **原生联网搜索只进玩家主动对话**：请求只有在调用类型为 `NORMAL_CHAT`、非 JSON 输出、且处理器 `allowsServerTools()` 为真时才声明服务端工具（`DeepSeekServerTools.shouldAttach`）；能力以探测结论为准，不确定一律不带。回复里的 `[citationurl:N]` 只删除、不编号——它的 N 与返回的来源对不上。内置 `web_search` 技能没能完成而原生搜索可用时，回退不注入失败提示（`AIRequestHandler.nativeSearchTakesOver`），否则模型会照着提示说「联网搜索未配置」。
- **`RequestContext`**（`AIRequestHandler` 内 record）：`name/player/history/sendResponse/sendError/scenario/isBroadcast/source/executionSource`。仅玩家流程构建；控制台 AI 对话路径**已移除**（历史决策，勿重建）。

### 2.3 线程与并发模型

- **IO 线程池** `FoliaCompat.getIOPool()`：核心=CPU，最大=`min(CPU*4,128)`，队列满**丢弃 + warn（绝不阻塞主线程）**，daemon。所有 LLM / 知识库 / Embedding I/O、审计日志写库都走这里。
- **整条链路用 `CompletableFuture` 串联**：识别 → 分发 → 执行 → 二次分析 → 输出；关键阶段 `.orTimeout(...)`；`.exceptionally` 经 `formatAsyncError` 解包 `CompletionException` / `TimeoutException`。
- **LLM 请求**：`CompletableFuture.supplyAsync(..., getIOPool())`，OkHttp 同步 `execute()` 跑在 IO 线程；OkHttp 连接池容量与 IO 线程池最大线程数一致。
- **在途请求取消**：`GenericLLMProvider.inFlightCalls`（UUID→Set<Call>），玩家下线 `cancelInFlight` 中断未完成调用。
- **必须主线程/区域线程**：一切 Bukkit API（玩家操作、BossBar、Scoreboard、命令派发）经 `FoliaCompat.runTask`/`callSync`/`dispatchCommand`。**玩家绑定 API（`getTargetBlock` 等）在 Folia 必须用 `callSyncOnEntity`**（EntityScheduler），否则报 `getCurrentWorldData() is null`。读实体状态的完整规则见 §6.5。
- **配置热重载用 volatile + 不可变快照发布**（非 clear+put），避免读线程命中空/半 Map（典型：`OutputConfigManager`）。新增任何缓存型 Manager 遵循此模式。

### 2.4 §c 错误信号协议（关键不变量）

所有 LLM 错误返回**必须**经 `LLMResponseUtil.errorResponse(msg)` 构造，统一 `§c` 前缀；正常 LLM 自然语言回复不会以 `§c` 开头。靠 `LLMResponseUtil.isErrorResponse(...)` 判定：

- **错误响应不写对话历史**：`AIRequestHandler` 处理普通回复的 `thenAccept` 命中 `isErrorResponse` 直接 return；意图识别各 `parseXxx` 命中直接判非技能/无效返回。这避免把错误串当真实回复污染历史、避免误导性「JSON 解析失败」日志。
- **新增任何 LLM 错误返回路径必须用 `errorResponse()`**，否则破坏此不变量。

---

## 3. 包组织结构

包根 `src/main/java/com/zm/kilacraftAI/`。按职责分包，新增顶层包时在此登记一行：

| 包 | 职责 |
|----|------|
| `(root)` | `KilacraftAI` 主类（生命周期、单例、技能注册、Spark/Admin 初始化） |
| `command` / `command/impl` | `/kilacraft` 命令分发（`KilacraftCommand`）+ 各子命令处理器 + TabCompleter |
| `common/enums` | 枚举（权限 `PluginPermissionEnum`、输出载体/场景、对话来源、LLM 调用类型 `CacheCallTypeEnum` 等） |
| `common/util` | 工具类：`PluginLoggerUtil`（自带 i18n）、`LLMResponseUtil`（§c 协议）、`SilentCallHandlerFactory`（后台静默调用）等 |
| `compat/folia` | `FoliaCompat` + `FoliaReflection`：Spigot/Folia 调度抽象、IO 线程池、命令派发 |
| `compat/{cmi,globalmarketplus,mythicmobs}` | 第三方插件条件集成（市场/CMI/MythicMobs 占位符），选型规则见 §6.8 |
| `config` | 各 ConfigManager（config/llm/output/knowledge/personalities/intent_prompts/greeting/admin/database/skill/watch）、`LanguageManager` |
| `db` / `db/dao` / `db/model` / `db/service` | 持久化：`DatabaseManager`/`SchemaManager`（迁移）、H2/MySQL Provider、各 DAO、`ConversationPersistenceService`（write-behind） |
| `handler` / `handler/impl` | `AIRequestHandler`（请求编排）、`AIResponseHandler`/`PlayerResponseHandler` |
| `i18n` | `I18nService`（zh-key 翻译引擎）、`TextProcessorFactory`/`ChineseTextProcessor`/`EnglishTextProcessor`（关键词提取） |
| `listener` | 事件监听：`ChatListener`、`PrivateChatListener`、`TpaListener`、`AdminListener` |
| `llm` | `LLMManager`、`LLMProvider` 接口、`GenericLLMProvider`（SSE 流式、在途取消、思考模式治理、原生联网搜索接线）、`DeepSeekServerTools`（服务端工具能力探测）、`LLMCompatibilityResolver`（模型名与 API 地址归一）、`CitationProcessor` / `ToolActivity`（引用清理、工具活动） |
| `metrics` | bStats 统计（`MetricsBootstrap`） |
| `model/**` | 数据模型：`bukkit`/`event`/`greeting`/`knowledge`/`notification`/`profile` |
| `scheduler` | 定时任务调度（分布式水位锁、社交衰减、对话/事件清理） |
| `service/playerwatch` | **跨玩家上下线订阅**：`PlayerWatchService`（内存订阅 + Bukkit Listener）。社交订阅，与玩家请求流水线独立 |
| `service/watch` | **玩家自定义监听系统（WatchSkill）**：`WatchService`（内存态监听 + 双模式 + 轮询定时器 + 延迟删除 + 事件 Listener 管理）、`WatchMode`（POLLING/EVENT）、`PlayerWatchListener`（每玩家一实例）、`ProbeValue`/`ConditionEvaluator`（取值+判定）。轮询型执行 skill action，事件型监听 Bukkit 事件 |
| `service/conversation` | `ConversationManager`（内存历史，有上限） |
| `service/{event,greeting,health,knowledge,notification,output,player,profile,translate,update}` | 各业务服务（事件采集、问候、健康监控、RAG、通知、输出管线——`AIResponsePipeline` / `StreamOutputManager` / `MessageDispatcher`、玩家实时元数据采集 `PlayerMetaCollector`、画像、物品与姿势翻译 `ItemTranslator`、版本检查） |
| `service/websearch` | 联网搜索供应商抽象 `SearchProvider` 与各厂商实现（含 `DeepSeekSearchProvider`） |
| `skills/framework(/resume,task)` | 技能框架核心：`Skill`/`SkillProvider` SPI、`SkillManager`/`SkillRegistry`、`SkillSecurityFilter`、`SkillIntentRecognizer`、`TaskExecutor`、`LLMAnalysisService`、`PendingResumeManager` |
| `skills/{admin,playerwatch,watch,bukkit,cmi,command,globalmarketplus,utility,websearch,webfetch}` | 内置技能实现。`skills/bukkit` 下的只读查询技能继承 `AbstractBukkitQuerySkill`（线程模型见 §6.5）；`skills/webfetch` 含页面缓存 `FetchedPageCache` |

---

## 4. 技能（Skill）框架要点

- **SPI 接入**：第三方以 `Kilacraft-Skill-API` jar 作 compileOnly 依赖，在 `onEnable` 用 Bukkit `ServicesManager` 注册 `SkillProvider`。**版本兼容**：`SkillRegistry.discoverAndRegister` 运行期反射预检，旧版 API 编译的技能会被跳过并 warn，**不是构建期检查**。同名冲突不覆盖。
- **SPI 白名单**：`src/assembly/skill-api.xml` 决定哪些 class 进 SPI jar。目前只有 `skills/framework` 下的契约类（Skill / SkillContext / SkillResult / SkillStatus / SkillIntent / SkillProvider / SkillEntityHelper）。往白名单里加东西是对外契约变更，需与维护者确认。
- **Phase 2 动态上下文注入（内部增强，不进 SPI）**：`SkillIntentRecognizer.buildPhase2SkillDescription` 组装每个选中 skill 的提示词时，按 `instanceof DynamicContextProvider` 判断——实现的 skill 可向 Phase 2 提示词追加运行时动态内容（如 WatchSkill 注入可监听列表：遍历 `instanceof ProbeSource` 的 skill 输出可监听 action + 列出事件型监听类型）。`DynamicContextProvider` 与 `ProbeSource`（声明可监听的只读 action）都是 `skills/framework` 下的**内部接口**，不在 SPI 白名单内，第三方无法访问。需要注入动态内容的内置 skill 自己实现该接口即可，无需改 `Skill` 契约。
- **权限过滤唯一真源**：`SkillManager.getAvailableSkills`。意图识别提示词、`/kila skills`、`/kila run` 三处都必须调它，保证同源。
- **执行咽喉**：`SkillManager.executeSkillByIntent` = 校验 → **安全消毒** → 执行 → 统计 + 异步审计写库 + NEED_INFO 续体捕获。
- **`SkillResult.message` 必须裸文本**（无 `[STATUS]` 前缀），前缀由归一化层统一加；`needInfo()` 是第三方实现「二次确认/补全信息」的官方契约。
- **Bukkit 只读查询技能**：每个技能一个 `skills/bukkit/<Name>Skill.yml`（+ `_en`）描述 action 与参数，Java 侧继承 `AbstractBukkitQuerySkill` 实现 `executeActions`。线程模型由基类统一保证（§6.5），handler 只读状态、组装结果。**字段名三处同步**：handler 放进 `SkillResult.data` 的键 ↔ `TaskExecutor` 多步占位符 `{step_x.field}` ↔ 技能 yml 里对返回字段的描述——改任一处字段名必须同改另两处。
- **NEED_INFO 续体**：`PendingResumeManager` 每玩家一槽位，`save`/`claim` 原子。多步任务续体**只重放当前那一个 step**，不重展开整个 TaskPlan——这是**有意设计**（§7）。

---

## 5. 国际化（i18n）规范 — 每次含中文改动必读

> 这是本仓库最高频的踩坑区。**凡是 Java 代码里新增或修改的硬编码中文字符串，必须走国际化；改了文案就必须同步翻译资源，否则非中文服的日志/提示会回退成中文。**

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

### 提交前检查清单（i18n 部分）

> 这是 §6.9 提交前自审流程的第一步，只管文案；逻辑、线程、生命周期的审查在 §6.9。

- [ ] 新增/修改的中文字符串都走了 `LanguageManager` 或 `I18nService.tr` / `PluginLoggerUtil`。
- [ ] 玩家可见文案在 `language.yml`；日志/内部文本在 `messages_en.yml`。
- [ ] 每个 key 与代码逐字符一致，已补进资源文件。
- [ ] 动态文案用 `{}` 模板重载，没有字符串拼接。
- [ ] 动态 + 异常用了「先 `tr()` 再传 Throwable」。
- [ ] 新日志模块名已登记 `modules:` 段。

---

## 6. 代码与改动约定

### 6.1 文件改动：CRLF 行尾（禁 sed）

仓库 `autocrlf=true`，工作区为 **CRLF**。**禁止用 `sed -i` 等批量改文件**——会把 CRLF 转成 LF，制造整篇伪 diff。改文件用 Edit 工具（保留行尾）；必须批量替换时用「保留 CRLF 的 python 脚本」。同文件多处编辑分多条消息进行，避免 read-state 失效。

### 6.2 代码注释规范

- **不得**在注释里暴露方案设计/对话期间的过程标签：修复编号（F1-F20 之类）、优先级（P0-P3）、「供单元测试」「与改动前一致」「向后兼容」、事件日期叙述（如「堵死 X/XX 卡死」)等。
- 只写两类：(1) 非显而易见的算法/并发/安全设计理由；(2) 简短的不变量/行为说明。精简中文、维护者视角。
- **禁止类体级分隔注释**：方法与方法之间（含字段组之间）**不得**写 `// ===== text =====` / `// ==================== text ====================` / `// ---- text ----` 这类分隔横幅注释——它们用空行 + Javadoc 即可分隔，横幅纯属噪声。同类风格（无论等号、连字符、星号长度）一律不得出现在方法外。**唯一例外**：方法体内部分段可用此风格注释（如把一个长方法的若干步骤切开），但应尽量精简、能少则少。
- **临时调试日志永远不入库**：排查问题时临时加的 `debug` 日志、`System.out`、打印堆栈，只存在于工作区，**提交前必须删干净**（`git add -p` 逐块确认）。能留下的日志必须是正式设计的一部分——有明确的长期排查价值、走 `PluginLoggerUtil`、按 §5 登记 i18n。拿不准该不该留，就是不该留。

### 6.3 命令前缀

所有命令示例与文档统一 `/kila`（子命令如 `/kila reload`、`/kila skills`）；`/kilacraft` `/ai` `/zm` 仅作别名列出（`/ai` 有冲突风险，不作示例）。`/kila plugins` **仅控制台可用**（玩家执行会被拒绝）。

### 6.4 玩家数据隔离（SkillSecurityFilter）

零信任、非合作式扫描：不信任 Skill 声明的参数名，直接扫 `entities` 的 Value，命中「其他已知玩家名（在线 `ONLINE_PLAYER_NAMES` + 近期活跃 `RECENT_PLAYER_NAMES`）且非自身、非白名单」→ 替换为当前玩家名。复合值（如命令文本）拆 token 逐个扫。**白名单 action（合法跨玩家操作，如转账/TPA）仅审计、不替换**——这是有意边界，不是疏漏（替换会破坏命令）。该拦截器始终运行、不可跳过。

### 6.5 线程模型与 Folia 兼容

**一切调度经 `FoliaCompat`，绝不直接 `Bukkit.getScheduler()`**（Folia 无全局主线程）。Folia 检测靠 `RegionizedServer` 类探测（非接口存在，避免 Paper 分支误判）。命令派发：Folia 下对 Player 用 `EntityScheduler`、非玩家用 `GlobalRegionScheduler`。

**读实体、玩家、世界、方块的状态必须回主线程**：

- **哪些线程不是主线程**：`Skill.execute()`（跑在 IO 线程池上）、`CompletableFuture.supplyAsync` / 任何 executor 的 lambda、LLM 请求前后在 IO 线程上构造提示词的代码（`PlayerMetaCollector`、问候、对话推荐、画像分析、PlayerWatch、WatchSkill 等）、`AsyncPlayerChatEvent` 等 Bukkit 异步事件、`runAsyncTimer` 的轮询线程。`@EventHandler` 方法默认在主线程，除非事件类名以 `Async` 开头。
- **为什么**：实体的**姿势、潜行、疾跑、游泳、睡眠、氧气**等存在 NMS 的 `SynchedEntityData` 里，底层是**普通数组**（无 volatile、无锁），主线程每 tick 写，异步线程读没有 happens-before 保证——真机上玩家在飞行，技能却返回「站立」（实体的初始姿态）。另一些字段（生命、食物、游戏模式、飞行速度）是普通字段，Paper 还给 `getHealth` 单独做了异步缓存，所以它们「多数时候」读得对——这正是这类问题长期没被发现的原因：**同一批读取里一部分对一部分错**。
- **已经怎么做**：`AbstractBukkitQuerySkill.execute` 把整个 `executeActions` 交给 `callSyncOnEntity` 在主线程执行（所有 Bukkit 查询技能一处覆盖，由 `AbstractBukkitQuerySkillThreadModelTest` 锁死契约）；`PlayerMetaCollector.collect` 内部自己回主线程一次读完全部字段，调用方直接调即可；`CMISkill` 的查询各自回主线程。**在 handler 内部不要再包一层 `callSync`**——线程模型的职责只归基类，handler 直接读。
- **新技能怎么写**：读 `Player` / `LivingEntity` / `Entity` 状态的技能，要么继承 `AbstractBukkitQuerySkill`，要么自己在 `execute` 里经 `FoliaCompat.callSyncOnEntity(player, () -> …, timeout)` 执行读取；读 `World` / `Block` / `Server` 经 `FoliaCompat.callSync(...)`。需要多个字段就**一次回主线程全部读完**，不要为每个字段各跑一次同步调用。**离线判定放在同步调用之前**：Folia 的 `EntityScheduler.run` 对已卸载的实体不执行任务，只能等到超时。
- **性能**：一次查询在主线程上只花几十微秒，成本几乎全在等主线程下一个 tick，相对秒级的 LLM 请求可忽略。handler 里不要做 IO、网络、LLM 调用——那些必须留在 IO 线程。
- **超时行为**：`callSync*` 超时**抛 `RuntimeException`**，不返回 null——调用后的 `== null` 判的是被调 API 自身的可空返回（如 `getTargetBlock` 瞄不到方块），不是超时。不要为超时另写分支；异常由 `SkillManager` 统一兜成技能失败并记日志。
- **不需要回主线程的**：纯计算、读插件自己的缓存/配置、读已经拷贝出来的快照数据、`Bukkit.getPlayer` / `isOnline`（在线玩家表是并发容器）。

### 6.6 批量修改安全规范

**背景**：无约束的跨大量文件批量修改曾导致过上百个编译错误，且没有安全网可回退。

**强制规则**：

1. **批量修改前必须先 snapshot**：任何涉及超过 3 个文件的代码修改操作，执行前必须跑 `mvn -o clean test` 确认当前基准通过，并提示用户 `git stash` 或 commit 保护未提交工作。确认后才可开始。
2. **出问题立即停止，禁止自行修复**：如果批量操作后 `mvn -o compile` 失败，第一条规则是**停止一切操作，报告用户**。绝不执行 `git checkout`、`git stash apply`、`git show :$f` 等对工作目录/暂存区有副作用的命令——这些操作的连锁影响对用户不可见，会毁灭性恶化局面。
3. **强制验证门槛**：每完成一个独立功能模块的代码修改后，必须 `mvn -o clean test` 通过。上一个模块验证未通过前，绝不进入下一个。

---

### 6.7 逆向第三方实现时的验证规范

**背景**：靠反编译字节码下结论时，出过两类错——把一个方法体误读成构造函数，据此写出的修复比修复前更糟；用脚本截取方法时脚本提前退出，漏掉了方法末尾的官方事件，于是断言「没有回调能插进去」，差点让维护者在次优方案里做选择。两次都是维护者和真机日志纠正的。

**强制规则**：

1. **先找官方扩展点，再考虑绕过**。知名的插件不会没有给第三方的对接方式——事件、公开接口、注解、服务加载器都算。在确认「官方没提供」之前，不得提出反射私有字段、自动派发命令之类的绕过方案。判断依据要写出来：**完整**读过相关方法、搜过它的 `events` 包、查过官方 wiki 与 javadoc。
2. **读字节码必须读完整的方法体**。用 `javap -c` 时按方法边界（下一个 `public`/`private`/`protected` 声明行）截取，截完先看末尾几条指令是否是 `return`/`areturn`；用脚本截取后，**用已知答案的方法对拍一次**（比如先用脚本截一个你熟的方法，确认长度对得上）。偏移量要连同所在方法一起记录，不能只记数字。
3. **生命周期要按真实调用链核对，不能按名字猜**。`load()`/`enable()`/构造函数分别对应 Bukkit 的哪个回调、某个字段在哪一步才被赋值，要在反编译输出里逐个确认，不能因为字段声明了就假设它早就有值。
4. **单测不得把待验证的事实 mock 成前提**。要验证的是「A 时 X 非空」，测试里就绝不能 `when(X).thenReturn(非空)`。mock 只能用在测试的前提条件上，不能用在被测结论上。拿不准哪个是结论时，问自己：**这个 mock 如果去掉，测试还能不能区分对错？** 不能，就说明它在替被测代码作弊。
5. **「修好了」的定义包含真机验证**。单测通过只是逻辑层通过；加载顺序、类加载、事件时序这类问题只有真机能证明。没有真机日志证据之前，结论一律写成「待验证」，不得在文档和更新日志里写成已修复。

---

### 6.8 第三方插件集成准则

本项目接入的每个第三方插件（MythicMobs、GlobalMarketPlus、CMI、Spark、Folia 调度器等）都用下表对号入座。**三种方式并存是有意为之，是各自条件下的最优解，不要为了「统一」把已有集成迁移到别的方式。**

#### 6.8.1 选型规则

| 条件 | 做法 | 现有集成 |
|------|------|---------|
| 厂商公开发布了 API 构件，且可稳定获取 | `provided` 依赖，直接调用（**首选，零成本**） | Spark、CMI（JitPack） |
| 无公开构件或许可不许转发，**且**业务代码需要继承、实现、泛型、注解等**类型级交互** | **编译桩** + 直接调用 | MythicMobs（`AIAnswerPlaceholder` 继承其占位符基类） |
| 无公开构件，**且**只需调用若干方法、读若干字段 | **反射**：薄封装 + 自有 POJO | GlobalMarketPlus |
| 目标类只在特定服务端才存在 | **只能反射** | Folia 调度器 |

判断要点：

- **桩解决的是「离线构建 + 许可合规 + 类型级交互」，不解决运行期版本漂移。** 桩按某个版本生成，服务器装了别的版本照样 `NoSuchMethodError`。第三方版本多、各版本签名不一时，反射 + 运行期按方法名匹配才是正确解，迁到桩等于把容错退化成硬链接（GMP 即此情形）。
- **桩不是轻量化手段。** 三种方式对服务器的运行时开销完全相同（都不进发布包）；维护成本上桩最重（生成工具 + 契约校验 + 升级要重新生成），反射居中，`provided` 构件最轻。桩换来的是类型级交互能力，不是轻。
- 新增集成时业务层不接触第三方类型、返回值一律映射为自有 POJO，这一条与选用哪种方式无关。

#### 6.8.2 三条底线（无论哪种方式都必须满足）

1. **业务层永不直接接触第三方类型**：统一经 `compat/` 下的薄封装，返回自有 POJO/DTO。
2. **`isAvailable()` 判空必须排在任何第三方类引用之前。** 桩方式下继承或实现了桩类的类（如 `AIAnswerPlaceholder`）加载时硬依赖真实插件在场，靠 JVM 懒加载 + 这条约定才安全；在启动早期直接 `new` 这类类、或把它注册成监听器，没装该插件的服务器会 `NoClassDefFoundError`。
3. **调用点捕获 `Exception | LinkageError`**：`catch (Exception)` 拦不住 `Error`，版本不一致时会把整条对话请求炸穿。技能执行、启动期注册、反射底层的 catch 都要带上 `LinkageError`。

#### 6.8.3 编译桩的用法与约束

- 桩只含类头与方法签名、不含实现，由 `StubGen` 依据真实 jar 生成，源码隔离在 `compat-stubs/`，作为附加源码根参与编译，由 shade 过滤器排除出发布包；运行时生效的是服务器上的真实插件。用法、重新生成与新增集成的步骤见 `compat-stubs/README.md`。
- **不要手工修改桩，也不要把第三方 jar 提交进仓库**（`lib/` 不入库）。`lib/` 下有真实 jar 时 `StubContractTest` 会做契约校验；升级第三方插件的适配版本时，必须用新 jar 重新生成并校验。
- **不得从 `target/classes` 目录直接加载插件**：桩类会遮蔽服务器上的真实同名类。运行与分发一律使用 shade 后的 jar。
- **新增桩的顶层包时**，必须在 `pom.xml` 的 shade 过滤器与 JaCoCo 排除里各加一条规则；`StubContractTest` 会核对，漏了则构建失败。
- **MythicMobs 必须在 `plugin.yml` 的 `loadbefore` 里**（见 §7）。

#### 6.8.4 集成正确性怎么验证（三层，真机只是最后一层）

| 层 | 验证什么 | 手段 |
|----|---------|------|
| 契约 | 桩 ≡ 真类（类型、泛型、继承、每个成员的签名与访问标志、`throws`、枚举顺序、注解保留策略） | `StubContractTest` 随 `mvn test` 运行，字节码级逐成员比对 `lib/` 下的真实 jar；可放多个版本，其他版本只比对业务代码实际引用到的成员 |
| 隔离 | 没装该插件的服务器不能炸 | 单测断言未安装时不注册监听器、不触碰任何第三方类（如 `MythicMobsPlaceholderManagerTest`） |
| 链路 | 真服务器上完整跑通 | 真机测试；加载顺序类的问题（如 `ai.answer`）要核对开服日志的先后 |

「功能能通」只证明链路层，不等于集成正确——契约层与隔离层由单测保证，改动集成代码后必须跑全量单测。反射方式没有契约层，其版本兼容性靠运行期按名匹配 + 真机覆盖多版本。

---

### 6.9 提交前自审（强制）

**背景**：写完就提交的改动里，有几处是几小时后自己审查出来的——刚把「`callSync*` 超时抛异常不返回 null」写进规范，转头就写了一个永远不成立的 null 分支；把 `isOnline()` 挪到同步调用之后，Folia 下离线玩家会等满超时；一个测试全部跑在默认中文环境，英文分支一次都没测过。「`mvn test` 通过」只证明测试覆盖到的地方没错，**不证明改动的意图达成了**。

**自审的时机**：`mvn -o clean test` 通过之后、`git commit` 之前。**每次提交都做**，改动再小也做；连续多次提交时每次单独做，不要攒到最后一起过。

**流程**：

1. **过 i18n 清单**（§5 末尾）。
2. **拉完整 diff 读一遍**——`git diff --cached`（或 `git diff` 看未暂存的），逐文件读，不凭记忆。写代码时的思路和几分钟后读到的代码不是一回事，要以后者为准。
3. **逐项问这八个问题**，答案要能在 diff 或代码里指出来，不能是「应该没问题」：
   - **异常路径**：新增/修改的每个外部调用，失败时（超时、返回 null、抛异常）走到哪？调用后的判空判的到底是「被调 API 返回 null」还是「调用失败」？两者是不是同一个东西？
   - **生命周期与状态**：新对象谁持有、谁释放？监听器、流、线程有没有对应的关闭/注销？有没有写了但没人调的清理方法？
   - **线程**：改动有没有把读取挪到另一个线程？那个线程上读的数据有可见性保证吗（§6.5）？离线、卸载、退出这类边界下同步调用会怎样？
   - **死代码**：新加的分支有没有一个是不可达的？新加的 public 方法有没有调用方？
   - **测试的有效性**：新增/修改的测试，**去掉哪个 mock 它还能区分对错**？如果某个 mock 正是待验证的事实本身，测试在替被测代码作弊（§6.7 第 4 条）。测试跑在什么默认环境（语言、Folia、线程）下？另一条分支有没有被测过？
   - **初始化顺序**：新调用的静态工具（`I18nService`、`PluginLoggerUtil`、`FoliaCompat`）在这个调用点一定已经初始化了吗？没初始化时会 NPE 还是有降级？
   - **大小写与格式**：外部输入（配置值、模型名、URL、命令）有没有大小写、尾斜杠、空白这类边界？归一化处理得一致吗？
   - **上下游**：被改方法的全部调用方都看过吗？签名变了的话每个调用点都改了？返回值语义变了吗？
4. **发现问题就修，修完重跑测试**，然后**重新读一遍改动的部分**——修复本身也要过一遍上面的问题。
5. **在提交信息正文里如实写**：自审发现了什么、怎么处理的。自审没发现问题的不用写，但流程要做。

**红线**：

- 不许因为「刚才已经跑过测试了」跳过自审。测试通过是自审的**前置条件**，不是替代品。
- 自审发现的问题如果牵涉到设计取舍（比如改了线程模型、改了对外契约），**不要自己拍板**，停下来和维护者确认。
- 自审是在**提交之前**。提交之后再发现的问题，要么追加一个修复提交，要么 `commit --amend`（**仅限尚未推送、且是同一个逻辑改动**），不许改写已推送的历史。

## 7. 关键设计约束 — 勿擅改（改动前先与维护者确认）

这些是经过深思的既有设计，看起来像 bug 或「可以更好」，但改了会破坏正确性或返工：

- **NEED_INFO 续体只重放单步**：多步任务遇到 NEED_INFO，玩家确认后只重放当前那一步，不重展开整个 TaskPlan。是否做多步断点续传待深度讨论，勿自行改成整 plan 重建。
- **知识库统一无结构、不加元数据**：召回靠内容优化 + 检索引擎调优（语料播种词典、软阈值、RRF），不引入结构化标签。
- **默认 BM25、不引入 Rerank**：目标用户是非技术服主，几乎无人开 Embedding。检索优化聚焦 BM25 默认路径。
- **IDF 用 `ln(1+x)`（BM25+ 形式）而非经典 `ln(x)`**（`BM25Scorer.computeIdf`）：后者在 df>N/2 时为负，会与外层 `score>0` 过滤冲突。`totalDocs≤0` 返回 1.0 等价不做 IDF。
- **软阈值无需「兜底返回 1 条」**（`KnowledgeRetriever.applySoftThreshold`）：数学保证最高分过噪声地板时必返回 ≥1 条，别画蛇添足。
- **`DatabaseManager.createProvider` 先 initialize 再发布 volatile**：否则 reload 期间异步刷盘拿到半成品 Provider 抛 NPE。
- **H2/MySQL 双兼容 SQL 约束**：`value` 列名反引号、`UPDATE`-first + `INSERT`-fallback（不用 `ON DUPLICATE KEY UPDATE`）、派生表包裹 `LIMIT`、`INFORMATION_SCHEMA` 查索引存在性。改任何 SQL 必须两库都验。
- **共享表 vs 隔离表 + 水位策略两类**：`player_profile`/`social_relation` 跨服共享（无 server_id）；`conversation`/`server_event`/`skill_log` 按子服隔离。清理/衰减用全局水位（替所有子服执行）；社交提取用带 server_id 后缀水位（各子服独立）。改分布式定时任务前先确认用哪类。
- **LLM 请求不要手工设置 `Accept-Encoding`**（`GenericLLMProvider.jsonPost`）：OkHttp 只在自己协商压缩时才透明解压。手工设置时，对响应做 gzip 的端点返回的压缩字节会被当成文本读，表现为「LLM 返回空响应，共收到 0 个 SSE chunk」。让 OkHttp 自己加头、自己解压——服务端收到的请求与压缩效果完全一样，区别只在谁来解压。
- **MythicMobs 在 `plugin.yml` 里必须是 `loadbefore`，不能改回 `softdepend`**：MythicMobs 分词技能与物品配置时，会把占位符的查找结果（**包括「没找到」**）缓存进 `PlaceholderExecutor.placeholderCache`，之后才登记的占位符不会被识别，`ai.answer` 的原文会被直接发进聊天栏。清空缓存的唯一时机是它的 `PlaceholderExecutor.load()`，而该方法的**末尾会同步发出官方事件 `MythicPlaceholdersLoadEvent`**（携带公开接口 `PlaceholderManager`）——此时缓存已清、配置尚未解析，是登记占位符唯一正确的窗口。所以本插件必须先于 MythicMobs 启用，**在 `onEnable` 里只挂监听器**，事件到达时用 `event.getManager()` 登记（`MythicMobsPlaceholderManager`）。**不要在本插件 `onEnable` 时直接 `register`**：那一刻 MythicMobs 还没启用，`MythicBukkit.inst().getPlaceholderManager()` 必然是 null（它的占位符体系在它自己的 `enable()` 里才建）。也不要用 `PluginEnableEvent`——它在 MythicMobs 的 `onEnable` 全程跑完之后才触发，负缓存已经形成。单测不得 mock `MythicBukkit.inst()` 来验证「未启用时管理器非空」：那是待验证的事实本身，这样漏掉过一次回归。
- **派生的 OkHttpClient 不得清理调度器与连接池**：推理模型客户端（`AdminConfigManager.deriveThinkingHttpClient`）是用 `getSharedHttpClient().newBuilder()` 派生的，与 LLM 提供商的客户端是同一个 `Dispatcher` 与 `ConnectionPool`。重建时只换引用；对旧实例调用 `cancelAll()` / `evictAll()` 会取消共享调度器上的全部在途请求——玩家正在等待的对话请求会以「请求失败：Canceled」收场，`/ai reload` 瞬间的能力探测也会被掐掉。只有自己用 `new OkHttpClient.Builder()` 建的客户端（通知、Embedding）才可以关闭。
- **画像分析 prompt 红线**：严禁记录任何会变的数值快照（余额/库存/坐标/在售商品等），只记定性关系与稳定倾向。改 prompt 要同步 yml 和代码两份。
- **§c 错误信号协议**（§2.4）：所有 LLM 错误返回走 `LLMResponseUtil.errorResponse()`。
- **`language.yml` 的 `commands:` 段 key 必须无前缀嵌套写**（段内 `reload-success:`，读取为 `commands.reload-success`）；带 `commands.` 前缀的扁平 key 在 Bukkit `getString` 下静默失败、服主改了不生效。
- **H2 TCP Server 默认无认证**：`allow_others=true` 会暴露全部数据，仅可信内网调试用。
- **玩家自定义监听（WatchSkill）**：玩家指定监听条件（如"盯铁锭到64个""BOSS刷新了提醒我"）由 `WatchSkill` + `WatchService` 实现。**两类监听来源**（按触发机制分）：**轮询型（POLLING）**——定时执行内置 skill 的只读查询 action 取返回值字段比较（复刻旧挂机任务系统 CUSTOM 类型的成熟执行链路：直接 `skill.execute` 带超时 + SkillSecurityFilter 消毒，绕过审计表）；**事件型（EVENT）**——`PlayerWatchListener`（每玩家一实例）监听一组高价值 Bukkit 事件（熔炉烧好/作物成熟/实体死亡/生成/爆炸/玩家死亡/传送/升级/换世界/方块破坏/钓鱼/聊天），命中 filter 即触发。事件归属三模式：玩家自身（O(1)）、击杀者归属、坐标距离（世界名粗筛+distance）。**触发后只通知 AI，不做回调执行**（复用 `LLMOutputCoordinator.outputAnalysisResult`）。取值类型 number/boolean/string 运行时自动识别（`ProbeValue.from`）。监听**内存态、不持久化**——下线暂停 + 延迟删除窗口。完成写 `server_event`（`PLAYER_WATCH_TRIGGERED`）。**放弃第三方 SPI Skill 自动注入**（风险不可控）——只支持内置 skill 的 `ProbeSource` 标注 action（内部接口不进 SPI）。有分类数量上限与全局上限（具体值见 `WatchConfigManager`），同玩家轮询合并为单定时器。CAS 防重入 + 连续失败自动删除。旧系统技术细节已融入：熔炉末次烧炼判定（source.amount<=1）、作物 getNewState()+Ageable maxAge 成熟度判定、EntityExplode entity null 防护、PlayerFish state 过滤、聊天 keyword 包含匹配。
- **跨玩家监控（PlayerWatch）**：玩家订阅其他玩家上下线通知由 `PlayerWatchSkill` + `PlayerWatchService` 实现。订阅**内存态、不持久化**——订阅者下线自动清空（每玩家有订阅数上限）。通知走统一 `LLMOutputCoordinator.outputAnalysisResult(... SKILL_RESULT ...)` 输出载体（监听/订阅通知即玩家延后请求的技能结果交付）。
- **`SkillResult.data` 不进 LLM，仅用于 step 间传递与 Watch 条件评估**：`SkillResult.success(message, data)` 中 `data` 的消费者仅有两处：(1) `TaskExecutor.resolvePlaceholders()` 做多步任务占位符解析（`{step_1.field}`）；(2) `WatchService` 做轮询型 Watch 的阈值比较。**data 绝不会被拼入 LLM 提示词**。LLM 二次分析经 `AIRequestHandler.outputSingleSkillResult()` → `AnalysisSummary.addResult(status, message)` → `buildPrompt()`，全程只取 `message` 字符串，`AnalysisSummary` 连 `data` 字段都没有。回退普通 AI 同理（`SkillResultFormatter.toLlmText(status, message)`）。因此需要 LLM 解读的内容（搜索结果摘要、网页正文、诊断报告全文等）**必须手动拼进 `message`**。参见 `ServerHealthSkill.executeReadReport()`、`WebSearchSkill.buildSummary()`、`WebFetchSkill.buildResult()`。
- **WebFetch SSRF 防护三件套（有意设计，勿回退）**：`WebFetchSkill` 的 SSRF 防护由三个互补机制组成，缺一不可——(1) **IP 检查内嵌 DNS 解析**：`SSRF_GUARD_DNS`（静态 `Dns` 实例）在 OkHttp 取 IP 时同步校验内网/回环/链路本地地址，校验失败的地址以 `UnknownHostException` 抛出。**OkHttp 实际连接的 IP 就是校验通过的 IP**，从根上消除「校验一次、连接另一次」两次独立 DNS 解析之间的 DNS rebinding（TTL=0 攻击者中途切 IP 到内网）TOCTOU 窗口。**禁止改回 `InetAddress.getAllByName` 预检查 + OkHttp 默认 DNS 连接**的写法。(2) **响应体字节级硬限制**：`readBodyWithLimit` 先用 Okio `source.request(maxBytes+1)` 判定是否超限，再从缓冲区读出（不足上限时完整返回），峰值内存严格受 `max_body_size_mb` 限制。**不要用 `readByteArray(n)`**：它要求恰好 n 字节，响应体更小时会抛 `EOFException`。**禁止改回 `response.body().string()` 全量读取后 `substring` 截断**——后者峰值内存不受控，超大页面可致 OOM（VPS 场景致命）。(3) **强制 HTTPS**：`normalizeScheme` 把 `http://` 升级为 `https://`（SSRF 开启时），`checkScheme` 随之收紧协议白名单为只允许 https，防降级/中间人注入。SSRF 检查（含 DNS）**全部走异步**（`doFetch` 内），不在 `execute()` 同步路径执行——避免阻塞 `SkillManager.executeSkillByIntent` 调用栈（可能在主线程/区域线程）。多链接抓取（一次有上限、并发）时每个地址各自经过这三道检查；页面缓存 `FetchedPageCache` 的键带 SSRF 开关，切换开关后不会跨模式命中旧内容。
- **LLM 只支持 Chat Completions 一种协议**：`GenericLLMProvider` 的请求体、认证头、流式解析全部按 OpenAI Chat Completions 写，没有协议抽象层。Claude、Gemini 等厂商通过它们的 Chat Completions 兼容端点接入；`LLMCompatibilityResolver.resolveApiUrl` 识别出指向其他协议的地址时**原样保留、不追加路径**，并由配置加载处提示服主改填兼容端点。不要让补全器对不认识的路径一律追加 `/chat/completions`——那会把 `/v1/messages` 这类地址补坏且看不出原因。

---

## 8. 发布与版本

- **双仓库镜像**：GitHub + Gitee 同步发版。**版本检测按 i18n 语言选源**：中文 → Gitee，其他 → GitHub（`UpdateChecker`）。Gitee API 缺字段需做兼容（下载 URL 按 tag 合成、日期回退 `created_at`）。
- **发布渠道与构建 profile**：两个渠道用同一份源码、不同的 Maven profile 构建，差别只在出厂默认语言——Gitee 包默认中文，GitHub 包默认英文。具体 profile 名与注入方式见 `pom.xml`。
- **版本号**：`pom.xml` 的 `<version>` 是唯一真源；`plugin.yml` 用 `${project.version}` 占位符。发版三处对齐：pom 版本 → 更新日志中文（`doc/文档/更新日志.md`）→ 更新日志英文（`doc/en/Changelog.md`），格式与历史版本一致，站在使用者/服主角度精简撰写，勿堆技术细节。
- **`/kila reload`** 级联所有 ConfigManager；重载前快照 `isChinese`/`isEmbeddingEnabled`，变更则全量重建知识库（分块 + BM25 统计 + Embedding 缓存），并调 `TextProcessorFactory.reset()`、`LLMBudgetManager.refreshBudget()`（重载全局 LLM 预算与熔断阈值）。

---

## 9. 文档边界（东西放哪）

| 位置 | 内容 | 受众 |
|------|------|------|
| `CLAUDE.md`（本文件） | 开发规范、架构导览、约定、勿改约束 | 开发者 + AI 协作代理 |
| `doc/文档/` | 功能文档（服主指南、配置指南、架构详解等）+ `文档索引.md` | **使用者**（服主/玩家/第三方开发者） |
| `doc/en/` | 上述文档英文版 | 国际使用者 |
| `wiki/` | 内部设计文档、调研报告、待实施方案 | 维护者内部 |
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
- **某个类/机制被删除或重命名**：本文件里引用它的地方一并处理。描述一个已不存在的系统的规范，比没有规范更糟——它会让人照着错误的地图走。

**写什么、不写什么**——本文件每次会话都会加载进上下文，是给人和 AI 共用的**规范**，不是项目状态的快照：

- **写**：规则、不变量、「为什么这样设计」、类名 + 职责、出事时的判据。
- **不写**：行号、测试/类/文件的数量、提交号、具体配置数值（超时多少秒、上限多少个）、日期。这些每次提交都可能变，写进来就一定会过时，而且**没人会在改代码时想起去改它们**。需要具体值时去代码里看：`grep` 一下就有，写在规范里只会骗人。
- 引用代码用「类名 + 方法名/职责」（如「`SkillManager.executeSkillByIntent` 是安全消毒的咽喉」），不用 `file:line`。行号的漂移速度远快于本文件的更新速度。
- 规则背后的「背景」用一两句说清**机制**（什么情况下会出什么错），不写事故叙事——日期、具体提交、「第几轮分析」都属于叙事，它们属于 `wiki/` 和提交历史，不属于这里。
- 保持精简可扫描。改完跑一遍 `mvn -o clean test` 确认描述与现状一致。
