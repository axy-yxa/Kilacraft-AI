<div align="center">

[English](README.md) · [中文](README.zh.md)

# Kilacraft-AI

**首个让每个服务器都拥有「越用越懂你」的AI智能体插件**

[![GitHub Tag](https://img.shields.io/github/v/tag/axy-yxa/Kilacraft-AI?label=Release&color=blue)](https://github.com/axy-yxa/Kilacraft-AI/tags)
[![License](https://img.shields.io/badge/License-MIT-green)](LICENSE)
[![Discord](https://img.shields.io/badge/Discord-Join-5865F2?logo=discord&logoColor=white)](https://discord.gg/nNmhcZHDxr)
[![GitHub](https://img.shields.io/badge/GitHub-Kilacraft--AI-blue?logo=github)](https://github.com/axy-yxa/Kilacraft-AI)
[![QQ Group](https://img.shields.io/badge/QQ%E7%BE%A4-1094391147-12B7F5?logo=tencent-qq)](http://qm.qq.com/cgi-bin/qm/qr?_wv=1027&k=FlgSknDUfFcXVYsU7tqPZ8xMMBLgPJjg&authKey=pAJFrXh%2BPpr4V%2BbXhhVUWzoQN4j%2BOWitvi%2BcB59jx7S1JM21yL8kikQBhqm3Cgff&noverify=0&group_code=1094391147)

</div>

---

## ✨ v3.0.0 亮点

- **答案质量自查修正**：AI 执行完任务会检查结果质量——答非所问自动换参数/换方案重来，操作绝不重复执行，中途打断下次对话可接着完成
- **可视化对话面板（客户端 Mod）**：可选安装的 DeepSeek 式对话界面，AI 的思考、技能执行、裁决过程全程可见 → [Kilacraft-UI 仓库](https://gitee.com/zm_mmm/kilacraft-ui)
- **执行轨迹持久化**：每次回复的思考链、技能执行、裁决结论完整落库，随时回放「AI 到底做过什么」

> 完整版本记录见 [更新日志](./doc/文档/更新日志.md)。

---

## 特性一览

**核心能力**

| | 功能 | 说明 |
|:---:|:---|:---|
| 🤖 | AI 智能引擎 | LLM 意图识别 · 多步骤任务规划与执行 · 答案质量自查修正 · 5 种输出载体 · 流式输出 · 公屏广播 |
| 🖥️ | 可视化面板 | 客户端 Mod（独立仓库）· 气泡对话流 · 思考/执行过程可视化 · 命令面板 · 对话分享成书 |
| 🔍 | Bukkit API | 71 个只读 API（5 个技能）· 多步骤数据传递 · 细粒度权限 |
| 🌐 | 联网能力 | 联网搜索（10 家供应商）· 网页抓取（SSRF 三重防护）· 实时信息不再受训练数据限制 |
| 💰 | 经济系统 | GlobalMarketPlus 集成 · 自然语言查询余额/价格 · AI 代玩家上架/购买/转账 |
| 🎮 | CMI 集成 | 传送（家/地标/TPA）· 玩家增强信息（时长/AFK/隐身/在线列表） |
| 📊 | 原版统计 | 82 项统计查询 · 内部枚举注册表 · 距离/时长自动换算 |
| 🔧 | 命令执行 | 以玩家身份执行命令 · 继承权限 · 命令知识库 + 按玩家权限动态过滤 |
| 🎨 | 音效与粒子 | AI 触发音效/粒子 · 仅调用者感知 · YML 配置驱动 |

**智能化**

| | 功能 | 说明 |
|:---:|:---|:---|
| 🧠 | 玩家画像 | 八维度行为分析 · 增量累积更新 · 历史快照 · 动态注入对话上下文 |
| 🕸️ | 社交关系 | 私聊/TPA/技能交互追踪 · 强度递减累加 · 好友里程碑互推问候 |
| 👋 | 智能问候 | 登录个性化问候 · 三大分类聚合（自有事件/好友动态/游玩亮点）· 新版本提醒 |
| 🎭 | 个性化 | 多人格系统 · RAG 知识库增强（HanLP + BM25 + Embedding）· 自定义词典 |
| 🛰️ | 实时状态感知 | AI 自动感知玩家位置/生命/装备/世界/天气，无需反复说明 |
| 🔔 | 玩家监听 | 条件监听 + 11 种事件监听 · 跨玩家上下线订阅 · 触发只通知不操作 |
| 💡 | 对话推荐 | AI 回复后追加可点击推荐问题 · 基于多轮历史 + 可用技能智能生成 |
| 🏥 | 服主管理 | Spark + AI 诊断 · 玩家行为分析 · 审计日志 · Discord/钉钉告警 |

**基础设施**

| | 功能 | 说明 |
|:---:|:---|:---|
| 💾 | 数据持久化 | 对话/画像/社交/事件/审计全持久化 · 执行轨迹回放 · H2 零配置 / MySQL 热切换 |
| 🔌 | SPI 扩展 | 第三方 Skill 注册 · 插件命令模式 · 全球 Skill 台账监管 |
| 🛡️ | 安全隔离 | 非合作式 Value 扫描 · 跨玩家操作拦截 · Skill 权限预检过滤 · WebFetch SSRF 三重防护 |
| 📈 | 用量治理 | `/kila usage` 用量统计 · `/kila cache` 缓存命中率 · LLM 预算熔断兜底 |

## 快速开始

**1.** 下载 [Kilacraft-AI-3.0.0.jar](https://gitee.com/zm_mmm/kilacraft-ai/releases) 放入 `plugins/`

**2.** 编辑 `plugins/Kilacraft-AI/llm.yml`，填入 API 密钥：

```yaml
llm:
  api_url: "https://api.deepseek.com/v1/chat/completions"
  api_key: "your-api-key"
  model: "deepseek-v4-flash"
```

**3.** 重启服务器，输入 `/ai 你好` 测试

> 支持所有 OpenAI 兼容 API — DeepSeek / 智谱AI / Moonshot / 硅基流动（国内）· OpenAI / Groq / Gemini / OpenRouter / OrcaRouter（国际），修改 `api_url` 和 `model` 即可切换。

## 使用示例

```
玩家：钻石多少钱？
  AI：钻石当前价格：$100.00/个（库存 15 个）

玩家：帮我查一下今天更新的插件版本，顺便推荐几个好玩的模组
  AI：（联网搜索后）今天更新的内容有……

玩家：帮我盯着 Steve 上线
  AI：好的，Steve 上线时我会提醒你。
  🔔 Steve 上线啦！

玩家：铁锭攒够 64 个了提醒我
  AI：好的，我会盯着你的铁锭数量。
  🔔 你的铁锭已经到 64 个了！
```

## 兼容性

| Minecraft | Java | 服务端 | 状态 |
|---|---|---|---|
| 1.16.5 | 17+ | Paper / Spigot / Purpur / Leaf / Folia / Lophine / Mohist | ✅ |
| 1.17 - 1.19 | 17+ | Paper / Spigot / Purpur / Leaf / Folia / Lophine / Mohist | ✅ |
| 1.20 - 1.21.x | 21+ | Paper / Spigot / Purpur / Leaf / Folia / Lophine / Mohist | ✅ |
| 26.x | 25+ | Paper / Purpur / Leaf / Folia / Lophine / Mohist | ✅ |

> **客户端 Mod**（可选）：当前支持 1.21.11（开发验证版），正式发布支持矩阵见 [Kilacraft-UI 仓库](https://gitee.com/zm_mmm/kilacraft-ui)。不装 Mod 的玩家体验与原生完全一致。
> 可选依赖：MythicMobs 5.12+（NPC 占位符）· GlobalMarketPlus 1.3.8+（经济）· CMI（传送/查询）· Spark（性能分析，Paper 1.21+ 等已内置）· Vault（多货币）
> 未安装时对应功能自动禁用，不影响核心对话。

## 技能体系

| 类别 | 能力 | 依赖插件 |
|:---:|:---|:---:|
| **Bukkit API** | 71 个只读接口，拆分为 5 个技能：玩家信息/状态/物品栏、世界信息、服务器信息 | 无 |
| **原版统计** | 82 项原版累计统计查询，内部枚举注册表，自动单位转换 | 无 |
| **全球市场** | 搜索/上架/领取/求购/下架/转账/拍卖/批量操作（9 种） | GlobalMarketPlus |
| **CMI 集成** | 5 查询（家/地标/玩家信息/套装列表/在线列表）+ 3 传送 | CMI |
| **联网搜索** | 实时信息搜索（10 家供应商，按语言自动路由，最多拆 5 个子搜索） | 供应商 API Key |
| **网页抓取** | 给定网址抓正文并回答，零配置，SSRF 三重防护 | 无 |
| **玩家监听** | 条件监听 + 11 种事件监听，自然语言创建，触发只通知 | 无 |
| **上下线订阅** | 订阅好友上线/下线通知（每玩家 5 个） | 无 |
| **通用工具** | 延时等待、主动通知、全服广播 | 无 |
| **命令执行** | 以玩家身份执行命令，继承权限，命令知识库（默认所有玩家） | 无 |
| **音效粒子** | AI 触发音效/粒子，仅调用者感知 | 无 |
| **服主管理** | 健康监控、玩家分析、审计日志 | Spark（可选） |

## 命令

| 命令 | 权限 | 说明 |
|---|---|---|
| `/kila <消息>` | 无 | 与 AI 对话（`/kilacraft`、`/ai`、`/zm` 均可） |
| `/kila chat` | 无 | 进入/退出连续对话模式 |
| `/kila clear [玩家]` | `kilacraft.clear.self` / `kilacraft.clear.other` | 清除对话历史 |
| `/kila reload` | `kilacraft.reload` | 重载配置和语言文件 |
| `/kila knowledge reload` | `kilacraft.knowledge` | 重载知识库 |
| `/kila personalities reload` | `kilacraft.personalities` | 重载人格配置 |
| `/kila suggestion [on\|off\|status]` | 无 | 开关/查看对话推荐（默认开启） |
| `/kila share [轮数]` | `kilacraft.share` | 将最近对话分享为成书（默认最近 1 轮） |
| `/kila tasks` | `kilacraft.tasks` | 查看定时任务运行状态（默认 OP） |
| `/kila usage [玩家\|all] [1d/3d/7d/30d]` | `kilacraft.query.self` / `kilacraft.usage.other` | AI 用量统计（对话轮数/技能调用/热门技能） |
| `/kila history [玩家] [页码] [-f]` | `kilacraft.query.self` / `kilacraft.history.other` | 对话历史（-f 完整不缩略） |
| `/kila memory [玩家]` | `kilacraft.query.self` / `kilacraft.memory.other` | 玩家画像与八维度分析 |
| `/kila skills [页码]` | 无 | 列出可用技能 |
| `/kila run <技能> <提示词>` | 按技能 | 强制执行指定技能，跳过意图识别（仅玩家） |
| `/kila doctor` | `kilacraft.admin.info` | 17 项配置自检 |
| `/kila cache [reset]` | `kilacraft.admin.cache` | 查看 LLM 缓存命中率统计（默认 OP） |
| `/kila about` | `kilacraft.admin.info` | 版本与更新检查 |
| `/kila profile start [秒]` | `kilacraft.admin.health` | 启动手动性能采样（30-120 秒） |
| `/kila profile status` | `kilacraft.admin.health` | 查看采样状态 |
| `/kila profile stop` | `kilacraft.admin.health` | 中断采样并丢弃 |
| `/kila notify test` | `kilacraft.admin.health` | 测试外部通知渠道 |
| `/kila plugins <人格> <内容> <UUID> [回调]` | 控制台 | 第三方插件集成 |

## 文档

| 文档 | 说明 |
|---|---|
| [文档索引](./doc/文档索引.md) | 全部文档的快速入口 |
| [服主指南](./doc/文档/服主指南.md) | 功能全景与快速上手 |
| [服主管理功能指南](./doc/文档/服主管理功能使用指南.md) | 健康监控/玩家分析/审计日志 |
| [更新日志](./doc/文档/更新日志.md) | 版本历史 |
| [内置 Skill 与 Event 能力清单](./doc/文档/内置Skill与Event能力清单.md) | 20 个技能 + 11 种事件 + 71 个 API 字段参考 |
| [数据库与持久化配置指南](./doc/文档/数据库与持久化配置指南.md) | H2/MySQL 与数据持久化 |
| [生命周期与钩子技术文档](./doc/文档/生命周期与钩子技术文档.md) | 请求生命周期与三层钩子（第三方开发者） |
| [人格系统指南](./doc/文档/人格系统配置指南.md) | AI 人设管理 |
| [知识库指南](./doc/文档/知识库增强指南.md) | RAG 知识库配置 |
| [Skill SPI 文档](./doc/文档/Skill-SPI-接入文档.md) | 第三方 Skill 开发 |
| [Skill 全球台账](https://axy-yxa.github.io/Kilacraft-AI/skill-registry.html) | 实时 Skill 使用统计与安全审查 |

## 开发者

- **客户端 Mod 仓库**：[Kilacraft-UI](https://gitee.com/zm_mmm/kilacraft-ui) —— Fabric 客户端 Mod（可视化对话面板），与服务端经 Plugin Channel 协议通信
- **源码编译**需 JDK 21+（MythicMobs 5.12+ 依赖），生成的 JAR 兼容 Java 17+ 运行
- 第三方插件可通过 **Skill SPI** 注册自定义技能 → [接入文档](./doc/文档/Skill-SPI-接入文档.md)
- 仓库内置 [AGENTS.md](./AGENTS.md) 与 CLAUDE.md 开发规范，使用 AI 编程工具二次开发时开箱即用
- 欢迎 [Issues](https://gitee.com/zm_mmm/kilacraft-ai/issues) / Pull Request

## 提交 Skill 审查

想让 Skill 进入全球台账白名单？提交审查后，用户可在 [Skill 全球台账](https://axy-yxa.github.io/Kilacraft-AI/skill-registry.html) 看到 🟢 已审查 标记。

**提交方式**：在 [Issues](https://gitee.com/zm_mmm/kilacraft-ai/issues) 创建新 Issue，标题格式 `[Skill 审查] 你的 Skill 名称`

**需要提供：**
1. **Skill 名称**（与注册时一致）
2. **源码或 JAR 文件**（必须，用于安全审查）
3. **功能描述**（简要说明 Skill 做什么）
4. **权限说明**（需要哪些 Bukkit 权限或依赖哪些插件）
5. **文档链接**（可选，如有使用文档或 Wiki）

**审查标准：**
- ✅ 不直接操作其他玩家数据（除非明确声明且合理）
- ✅ 不执行危险命令（op 级别命令、文件读写等）
- ✅ 无恶意网络请求或数据外传
- ✅ 资源释放正确（无内存泄漏）

审查通过后，我会将你的 Skill 加入白名单，并在台账页面标记为 🟢 已审查。

---

<div align="center">

本项目完全开源免费，赞助纯属自愿。你的支持是我持续更新的动力 ❤️

**🎁 赞助可享：** 💬 独立 Discord 频道 · 🎫 工单优先响应 · 🚀 抢先体验新版本

<img src="sponsor.jpg" width="350" alt="赞助码" />

*赞助后请保留截图，联系我开通权益*

</div>

---

<div align="center">

MIT License · Made by [Zm_Mmm](https://gitee.com/zm_mmm) · <a href="http://qm.qq.com/cgi-bin/qm/qr?_wv=1027&k=FlgSknDUfFcXVYsU7tqPZ8xMMBLgPJjg&authKey=pAJFrXh%2BPpr4V%2BbXhhVUWzoQN4j%2BOWitvi%2BcB59jx7S1JM21yL8kikQBhqm3Cgff&noverify=0&group_code=1094391147"><img src="https://img.shields.io/badge/QQ%E7%BE%A4-1094391147-12B7F5?logo=tencent-qq" height="20" valign="middle" alt="QQ群" /></a> · <a href="https://discord.gg/nNmhcZHDxr"><img src="https://img.shields.io/badge/Discord-Join-5865F2?logo=discord&logoColor=white" height="20" valign="middle" alt="Discord" /></a>

大服私人定制 / 针对性优化 · QQ 1456133139 · 微信 lyh1456133139 · [Discord](https://discord.gg/nNmhcZHDxr)

</div>
