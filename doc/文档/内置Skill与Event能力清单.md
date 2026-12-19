# Kilacraft-AI 内置 Skill 与 Event 能力清单

> **最后更新**: 2026-08-16
> **说明**: 本文档汇总了 Kilacraft-AI 内置的所有 Skill 动作和支持的 Bukkit Event 监听器，帮助服主和插件开发者快速了解插件的能力边界、集成的第三方插件以及安全风险。当前内置 **20 个 Skill**。文末附录收录全部 **71 个只读 Bukkit API** 的字段参考。

---

## 📋 目录

1. [Skill 能力清单](#skill-能力清单)
2. [Bukkit Event 监听（WatchSkill）](#bukkit-event-监听watchskill-事件监听)
3. [第三方插件依赖](#第三方插件依赖)
4. [能力边界](#能力边界)
5. [附录：Bukkit API 字段参考](#附录bukkit-api-字段参考)

---

## Skill 能力清单

> v2.2.0 移除了挂机任务系统（AFKTaskSkill），其能力由下方 WatchSkill、PlayerWatchSkill 两个新 Skill 替代。

### 1. WatchSkill - 玩家自定义监听

**能力类型**: 条件监听（轮询）+ 事件监听  
**依赖插件**: 纯 Bukkit

#### 支持的动作

| 动作 | 说明 | 必需参数 | 可选参数 |
|------|------|----------|----------|
| `create_watch` | 创建监听 | `mode`（polling/event 二选一） | `single_shot`（默认 true）、`display_name`、`intent`、`filter_*` 等；polling 模式另需 `source`/`result_path`/`operator`/`threshold`，event 模式另需 `event_type` |
| `cancel_watch` | 取消监听 | `watch_id`（精确）或 `description`（模糊，二选一） | 无 |
| `list_watches` | 列出当前玩家所有活跃监听 | 无 | 无 |

#### 支持的 11 种事件监听类型

| 事件类型 | 监控目标 | 可用 filter |
|---------|---------|------------|
| `furnace_smelt` | 熔炉烧好 | `result_type`（产物材质） |
| `crop_mature` | 作物成熟 | `crop_type`（作物类型） |
| `entity_death` | 实体死亡 | `entity_type`（实体类型） |
| `entity_spawn` | 实体生成 | `entity_type`（实体类型） |
| `player_death` | 玩家死亡 | 无 |
| `player_teleport` | 玩家传送 | `cause`（传送原因） |
| `player_level_change` | 经验等级变化 | 无 |
| `player_changed_world` | 切换世界 | 无 |
| `block_break` | 方块破坏 | `block_type`（方块类型） |
| `player_fish` | 钓鱼成功 | 无 |
| `player_chat` | 聊天消息 | `keyword`（关键词） |

#### 核心特性

- ✅ **两种模式**：条件监听（polling，定时执行技能查询动作取返回字段比较）+ 事件监听（event，Bukkit 事件命中即触发）
- ✅ **触发后只通知 AI，不自动回调**（比旧挂机任务更安全）
- ✅ **上限**：每玩家条件监听 ≤ 3 / 事件监听 ≤ 5 / 全服合计 200
- ✅ **下线延迟删除窗口**（默认 5 分钟，便于重连恢复）
- ✅ **不持久化**：重启不恢复；无人订阅时零性能开销

---

### 2. PlayerWatchSkill - 跨玩家上下线订阅

**能力类型**: 玩家社交轻交互（上下线通知订阅）  
**依赖插件**: 纯 Bukkit

#### 支持的动作

| 动作 | 说明 | 必需参数 | 可选参数 |
|------|------|----------|----------|
| `subscribe` | 订阅某玩家上线/下线通知 | `target_player` | `trigger_event`（JOIN/QUIT/BOTH，默认 BOTH） |
| `unsubscribe` | 取消对某玩家的订阅 | `target_player` | `trigger_event`（不填则取消全部） |
| `list` | 列出当前玩家名下所有活跃订阅 | 无 | 无 |
| `unsubscribe_all` | 取消当前玩家全部订阅 | 无 | 无 |

#### 核心特性

- ✅ **单向订阅**：被订阅方不感知，仅订阅者在线期间有效
- ✅ **支持多目标**：一次可订阅多个玩家（旧系统只能盯一个）
- ✅ **防乱序**：下线通知会取消尚未发出的上线通知，避免"下线早于上线"的倒序
- ✅ **上线通知延迟 2 秒**：等玩家完全进服
- ✅ **不持久化**：重启不恢复，订阅者下线自动清空；每玩家上限 5 个订阅

---

### 3-7. Bukkit 查询技能（5 个）

> v2.2.0 重构：原单一数据驱动的 `apis.yml` 模型按职责拆分为 5 个独立的标准配置驱动技能，共 71 个只读查询动作（动作 ID、返回字段、输出格式完全保持不变）。每个技能的提示词新增反向边界与消歧义提示，AI 路由查询更精准。旧 `skills/bukkit/apis.yml` / `apis_en.yml` 已移除。

**能力类型**: 原生 API 数据查询（只读）  
**依赖插件**: 纯 Bukkit 原生 API

#### 5 个拆分技能与权限

| # | Skill 名 | 职责 | API 数 | 权限节点（default: true） |
|---|---------|------|--------|--------------------------|
| 3 | `player_info` | 玩家基础信息（位置/游戏模式/经验/客户端/重生点等） | 18 | `kilacraft.api.player.info` |
| 4 | `player_status` | 玩家实时状态（生命/饥饿/氧气/着火/冰冻/姿势等） | 18 | `kilacraft.api.player.status` |
| 5 | `player_inventory` | 玩家物品栏（主副手/装备/打开的容器/占用情况） | 8 | `kilacraft.api.player.inventory` |
| 6 | `world_info` | 世界信息（时间/天气/生物群系/实体统计/袭击等） | 21 | `kilacraft.api.world.info` |
| 7 | `server_info` | 服务器信息（在线/版本/MOTD/世界列表/设置） | 6 | `kilacraft.api.server.info` |

#### 支持的 API 动作（共 71 个，按技能分类）

> 完整 API 清单（每个 API 的返回字段与多步骤数据传递说明）见文末「附录：Bukkit API 字段参考」。下方按技能分类列出代表性动作。

**player_info（玩家基础信息，18 个）** — 位置与移动、游戏模式与飞行、经验与等级、客户端信息、重生点等

| API 动作（节选） | 说明 | 额外数据字段 |
|----------|------|--------------|
| `get_player_location` | 获取玩家脚部位置 | `x`, `y`, `z`, `world` |
| `get_player_eye_location` | 获取玩家眼部位置 | `x`, `y`, `z` |
| `get_player_velocity` | 获取玩家速度向量 | - |
| `get_player_gamemode` | 获取玩家游戏模式 | - |
| `get_player_exp` | 获取玩家经验值 | `level`, `exp_progress` |
| `get_player_locale` | 获取玩家客户端语言 | - |
| `get_player_bed_spawn` | 获取玩家床重生点 | `x`, `y`, `z`, `world` |
| `get_player_total_exp` | 获取玩家总经验值 | `total_exp` |

**player_status（玩家实时状态，18 个）** — 生命与状态、其他状态、装备与效果、动作状态

| API 动作（节选） | 说明 | 额外数据字段 |
|----------|------|--------------|
| `get_player_health` | 获取玩家生命值 | `health`, `max_health` |
| `get_player_food` | 获取玩家饥饿值 | `food_level`, `saturation` |
| `get_player_oxygen` | 获取玩家氧气值 | `remaining_air`, `maximum_air` |
| `get_player_armor` | 获取玩家全套盔甲 | `helmet_name`/`helmet_type`/`helmet_amount`... `boots_remaining_durability`（每件含名称/类型/数量/附魔/耐久） |
| `get_player_potion_effects` | 获取玩家药水效果 | `effects` |
| `get_player_target_block` | 获取玩家瞄准方块 | `block_type`, `x`, `y`, `z` |
| `get_player_sneak_status` | 获取玩家潜行状态 | - |

**player_inventory（玩家物品栏，8 个）** — 三层库存设计

| API 动作（节选） | 说明 | 额外数据字段 |
|----------|------|--------------|
| `get_player_hand_item` | 获取玩家主手物品 | `item_name`, `item_amount` |
| `get_player_offhand_item` | 获取玩家副手物品 | `item_name`, `item_amount` |
| `get_player_open_inventory` | 获取玩家当前打开的容器内容 | `raw_result` |
| `get_player_inventory_usage` | 获取物品栏占用情况 | `item_count`（已占用格数）, `empty_slots`（空格数） |

**world_info（世界信息，21 个）** — 时间与天气、世界信息、生物群系与环境、实体统计、袭击事件

| API 动作（节选） | 说明 | 额外数据字段 |
|----------|------|--------------|
| `get_world_time` | 获取世界时间 | `time_ticks` |
| `get_weather` | 获取天气状况 | `weather_desc` |
| `get_world_biome` | 获取世界生物群系 | `biome` |
| `get_world_raids` | 获取世界袭击事件 | `raids` |
| `get_world_temperature` | 获取世界温度 | `temperature` |

**server_info（服务器信息，6 个）**

| API 动作 | 说明 | 额外数据字段 |
|----------|------|--------------|
| `get_online_players` | 获取在线玩家数量和列表 | - |
| `get_max_players` | 获取最大玩家数 | - |
| `get_server_version` | 获取服务器版本 | `version`, `bukkit_version` |
| `get_server_motd` | 获取服务器 MOTD | - |
| `get_server_worlds` | 获取服务器世界列表 | - |
| `get_server_settings` | 获取服务器设置 | `allow_flight`, `allow_nether`, `allow_end` |

#### 核心特性

- ✅ **只读操作**: 所有 API 都是数据查询，不会改变游戏状态
- ✅ **标准配置驱动**: 提示词由配置文件定义，支持热重载
- ✅ **消歧义提示**: 每个技能提示词含反向边界（如"位置"=脚部坐标 vs "眼部位置"=眼睛坐标），AI 路由查询更精准
- ✅ **返回字段可跨步骤引用**: 返回字段可在多步骤任务中通过占位符引用（详见文末附录）

---

### 8. CMISkill - CMI 插件集成（技能名 cmi）

**能力类型**: 传送 + 玩家信息查询  
**依赖插件**: CMI (v9.8.6.4+)

#### 支持的动作

| 动作 | 说明 | 必需参数 | 可选参数 |
|------|------|----------|----------|
| `query_homes` | 查询玩家自己的家列表 | 无 | 无 |
| `query_warps` | 查询服务器公共地标列表 | 无 | 无 |
| `query_player_info` | 查询当前玩家自己的 CMI 增强信息（游戏时长/AFK/隐身/飞行/模式） | 无 | 无 |
| `query_kits` | 查询服务器可用套装列表 | 无 | 无 |
| `query_online_players` | 查询在线玩家列表（增强版） | 无 | 无 |
| `teleport_home` | 传送到玩家自己的家 | `home_name` | 无 |
| `teleport_to_warp` | 传送到公共地标 | `warp_name` | 无 |
| `send_tp_request` | 发送传送请求给目标玩家（TPA） | `target_player` | 无 |

#### 核心特性

- ✅ **AFK 状态识别**: 查询玩家信息时自动识别 AFK 状态
- ✅ **隐身状态识别**: 查询在线玩家时自动识别隐身状态
- ✅ **前置查询约束**: `teleport_home` 必须先调用 `query_homes`，`teleport_to_warp` 必须先调用 `query_warps`
- ✅ **数组索引占位符**: 多步骤任务中通过 `{step_X.homes[0].home_name}` 引用查询结果
- ✅ **增强玩家信息**: 游戏时长、飞行状态、游戏模式等详细数据

#### 典型使用场景

```
玩家: 帮我回家
→ CMISkill (创建多步骤任务)
    1. query_homes (查询家列表)
    2. teleport_home (传送到家，使用 {step_1.homes[0].home_name})
```

---

### 9. CommandSkill - 命令执行（技能名 command）

**能力类型**: 服务器命令执行（玩家身份）  
**依赖插件**: 纯 Bukkit 原生 API

#### 支持的动作

| 动作 | 说明 | 必需参数 |
|------|------|----------|
| `execute_command` | 以玩家身份执行一条服务器命令 | `command` |

#### 核心特性

- ✅ **始终注册**（v2.2.0 起移除 `command_skill.enabled` 配置开关），由 `kilacraft.command.execute` 权限节点统一控制（默认所有玩家可用）
- ✅ **命令知识库**：依据 `commands/commands.md`（英文为 `commands/commands_en.md`）文档识别命令意图，服主可按模板追加第三方插件命令
- ✅ **权限边界**: AI 以玩家身份执行命令，受服务器权限系统约束；AI 看到的命令列表会按当前玩家实际权限动态过滤
- ✅ **兜底机制**: 当专用 Skill 无法覆盖用户需求时，可尝试执行命令
- ✅ **安全机制**: 不绕过任何服务器安全机制（权限、冷却、安全区域）

---

### 10. BukkitFXSkill - 音效与粒子效果（技能名 sound_fx）

**能力类型**: 客户端效果播放（仅调用者可见/可听）  
**依赖插件**: 纯 Bukkit 原生 API

#### 支持的动作

| 动作 | 说明 | 必需参数 | 可选参数 |
|------|------|----------|----------|
| `play_sound` | 播放音效（仅调用者听到） | `sound` | `volume`, `pitch` |
| `spawn_particle` | 显示粒子效果（仅调用者看到） | `particle` | `count`, `offset_x`, `offset_y`, `offset_z` |

#### 音效分类示例

| 分类 | 示例 | 适用场景 |
|------|------|---------|
| 环境音效 | `AMBIENT_CAVE` | 洞穴探索氛围 |
| 方块音效 | `BLOCK_ANVIL_BREAK` | 建筑/破坏提示 |
| 实体音效 | `ENTITY_PLAYER_LEVELUP` | 升级庆祝、任务完成 |
| 物品音效 | `ITEM_ARMOR_EQUIP_DIAMOND` | 装备提示 |

#### 粒子分类示例

| 分类 | 示例 | 适用场景 |
|------|------|---------|
| 庆祝类 | `HEART`, `VILLAGER_HAPPY` | 任务完成、庆祝 |
| 警告类 | `VILLAGER_ANGRY`, `DAMAGE_INDICATOR` | 危险提醒 |
| 战斗类 | `CRIT`, `SWEEP_ATTACK` | 战斗反馈 |
| 魔法类 | `ENCHANTMENT_TABLE`, `SPELL` | 附魔/药水效果 |
| 自然类 | `FLAME`, `SMOKE_NORMAL` | 环境氛围 |
| 爆炸类 | `EXPLOSION_NORMAL`, `EXPLOSION_LARGE` | 爆炸效果 |
| 传送类 | `PORTAL`, `END_ROD` | 传送提示 |

#### 核心特性

- ✅ **安全隔离**: 所有效果仅对调用者本人可见/可听，不影响其他玩家
- ✅ **参数范围限制**: 音量 0.0-1.0，音调 0.5-2.0，粒子数量 1-100
- ✅ **YML 配置驱动**: 描述和提示词通过配置文件定义，支持热重载
- ✅ **知识库增强**: 支持通过知识库文件扩展支持的音效/粒子列表

#### 典型使用场景

```
玩家: 给我放个升级音效庆祝一下
→ BukkitFXSkill (play_sound)
    sound: ENTITY_PLAYER_LEVELUP
    volume: 1.0, pitch: 1.0
```

---

### 11. BukkitStatsSkill - 原版统计数据查询（技能名 player_stats）

**能力类型**: 玩家原版累计统计数据查询（生涯记录）  
**依赖插件**: 纯 Bukkit 原生 API  
**知识库**: 内置统计枚举库（82 条）

#### 支持的动作

| 动作 | 说明 | 必需参数 | 可选参数 | 返回 data 字段 |
|------|------|----------|----------|---------------|
| `query_statistic` | 查询指定统计项的值 | `statistic` | `entity_type`, `material` | `statistic`, `value`, `statistic_type` |

#### 四种统计类型

| 类型 | 说明 | 示例统计项 | 额外参数 |
|------|------|-----------|----------|
| UNTYPED | 无参数，直接查询 | DEATHS, PLAYER_KILLS, JUMP | 无 |
| ITEM | 需要物品参数 | CRAFT_ITEM, USE_ITEM, BREAK_ITEM | `material` |
| BLOCK | 需要方块参数 | MINE_BLOCK | `material` |
| ENTITY | 需要实体参数 | KILL_ENTITY, ENTITY_KILLED_BY | `entity_type` |

#### 典型统计项

| 统计项 | 类型 | 说明 |
|--------|------|------|
| DEATHS | UNTYPED | 总死亡次数 |
| PLAYER_KILLS | UNTYPED | 击杀玩家总数 |
| MOB_KILLS | UNTYPED | 击杀生物总数 |
| PLAY_ONE_MINUTE | UNTYPED | 游戏总时长（tick） |
| TIME_SINCE_DEATH | UNTYPED | 距上次死亡的时间（tick） |
| WALK_ONE_CM | UNTYPED | 行走总距离（厘米） |
| JUMP | UNTYPED | 跳跃总次数 |
| KILL_ENTITY | ENTITY | 击杀指定生物次数 |
| ENTITY_KILLED_BY | ENTITY | 被指定生物击杀次数 |
| MINE_BLOCK | BLOCK | 挖掘指定方块次数 |
| CRAFT_ITEM | ITEM | 合成指定物品次数 |

#### 智能格式化

- **距离统计**：自动转换厘米 → 米/公里（如 1234567 厘米 → 12.3 公里）
- **时长统计**：自动转换 tick → 可读时间（如 72000 tick → 1 小时）
- **EntityType 翻译**：30+ 常见实体中文名称
- **Material 翻译**：内置物品名翻译

#### 核心特性

- ✅ **内置枚举库自动关键词匹配**: AI 自动获取正确统计枚举名
- ✅ **多步骤数据传递**: 返回 value 字段，支持 WatchSkill 条件监听（轮询型）引用
- ✅ **参数校验**: 自动验证物品/实体类型合法性
- ✅ **累计统计边界**: 明确与当前状态（血量/饱食度/等级）查询的区分

#### 典型使用场景

```
玩家: 我总共死了多少次
→ BukkitStatsSkill (query_statistic)
    statistic: DEATHS
    返回: 总死亡次数：42
```

---

### 12. MarketQuerySkill - GlobalMarketPlus 插件集成（技能名 market_query）

**能力类型**: 市场信息查询  
**依赖插件**: GlobalMarketPlus (v1.3.8.0+)

#### 支持的动作

| 动作 | 说明 | 必需参数 | 可选参数 |
|------|------|----------|----------|
| `query_balance` | 查询玩家账户余额 | 无 | 无 |
| `query_price` | 查询指定物品的市场价格 | `item` | 无 |
| `query_items` | 查询市场上架的商品列表 | 无 | 无 |
| `query_availability` | 查询指定物品是否在售 | `item` | 无 |
| `query_my_items` | 查询玩家自己在售的商品 | 无 | 无 |
| `query_seller_items` | 查询指定卖家的在售商品 | `seller_name` | 无 |
| `query_mailbox` | 查询玩家邮箱待领取邮件 | 无 | 无 |
| `query_market_stats` | 查询市场统计信息 | 无 | 无 |

#### 核心特性

- ✅ **物品参数格式**: `物品名:数量`
- ✅ **前置查询约束**: `query_price` 需先调用 `get_player_hand_item` 获取物品名
- ✅ **格式化价格**: 金额自动格式化显示

---

### 13. MarketActionSkill - 全球市场操作技能（技能名 market_action）

**能力类型**: 市场交易操作（写入类）  
**依赖插件**: GlobalMarketPlus (v1.3.8.0+)

#### 支持的动作

| 动作 | 说明 | 必需参数 | 可选参数 |
|------|------|----------|----------|
| `search_item` | 搜索商品并打开购买 GUI | `item` | 无 |
| `sell_item` | 将主手物品上架（须主手有物品） | 无 | `price`（缺失返回参考价 + [NEED_INFO]）、`quantity` |
| `pickup_mail` | 领取邮箱物品 | 无 | `target`（默认 all，可指定邮件 UID） |
| `buy_item` | 以指定单价发起收购订单（须主手有物品） | 无 | `price`、`quantity` |
| `cancel_listing` | 展示在售列表，选择后下架 | 无 | `uid`（未指定则返回在售列表供选择） |
| `transfer_money` | 向其他玩家转账 | `target_player` | `amount`（缺失返回 [NEED_INFO]，支持 `{step_0.balance}/3` 算术占位符） |
| `auction_item` | 将主手物品发起拍卖（须主手有物品） | 无 | `price`、`quantity` |
| `sell_inventory` | 批量出售背包同类物品（打开 GUI） | `price` | 无 |
| `buy_inventory` | 批量收购物品（打开 GUI） | `price` | 无 |

#### 核心特性

- ✅ **仅当 GlobalMarketPlus 存在时自动注册**
- ✅ **命令代执行**：所有写操作通过 Bukkit 命令代执行，由 GMP 内部保证原子性
- ✅ **引导式价格确认**：上架时 AI 引导玩家确认价格
- ✅ **大额转账二次确认**：防止误操作

---

### 14. UtilitySkill - 通用工具技能（技能名 utility）

**能力类型**: 延时等待 + 主动通知 + 全服广播  
**依赖插件**: 纯 Bukkit 原生 API

#### 支持的动作

| 动作 | 说明 | 必需参数 | 可选参数 |
|------|------|----------|----------|
| `delay_wait` | 非阻塞延迟 1-60 秒 | `seconds` | 无 |
| `notify_player` | 将阶段性结果通过 LLM 概括后主动通知玩家 | `message` | 无 |
| `broadcast_message` | OP 管理员专用，将消息通过 AI 美化后全服广播 | `message` | 无 |

#### 核心特性

- ✅ **delay_wait**：非阻塞延时等待，不阻塞服务器
- ✅ **notify_player**：结果经 LLM 概括后主动通知，尊重服主流式输出配置
- ✅ **broadcast_message**：聊天栏全服广播，支持单意图和多步骤编排
- ✅ 可在多步骤任务中灵活编排组合

---

### 15. WebSearchSkill - 联网搜索（技能名 web_search）

**能力类型**: 实时联网信息查询  
**依赖插件**: 纯 Bukkit（自管 HTTP 调用，需服主在 `web.yml` 配 API Key）

#### 支持的动作

| 动作 | 说明 | 必需参数 | 可选参数 |
|------|------|----------|----------|
| `search` | 按关键词联网搜索，返回标题/URL/摘要 | `query` | `count`、`recency` 等 |

#### 支持的搜索引擎供应商（10 家）

| 类别 | 供应商 | 说明 |
|------|--------|------|
| 国内 | `deepseek` | DeepSeek 联网搜索（与对话模型共用 API Key） |
| 国内 | `zhipu` | 智谱 AI |
| 国内 | `baidu_qianfan` | 百度千帆 |
| 国内 | `volcengine_doubao` | 火山引擎豆包 |
| 国内 | `qiniu_baidu` | 七牛云百度 |
| 国内 | `alibaba_iqs` | 阿里云百炼 IQS |
| 国际 | `tavily` | Tavily |
| 国际 | `brave` | Brave |
| 国际 | `exa` | Exa |
| 国际 | `you_com` | You.com |

#### 核心特性

- ✅ **多供应商可插拔**：`provider: auto` 按服务器语言自动路由（中文走国内、其他走国际），也可手动指定
- ✅ **时间范围筛选**：`recency` 取值 day/week/month/year
- ✅ **自动多步搜索**：复杂问题拆成最多 5 个子搜索
- ✅ 内置 15 秒超时，摘要按配置截断
- ✅ 需 `kilacraft.websearch` 权限，且需服主配置 API Key 才生效

---

### 16. WebFetchSkill - 网页抓取（技能名 web_fetch）

**能力类型**: 抓取指定网址正文并回答  
**依赖插件**: 纯 Bukkit（本地抓取，零配置无 API Key）

#### 支持的动作

| 动作 | 说明 | 必需参数 | 可选参数 |
|------|------|----------|----------|
| `fetch` | 抓取指定 URL 提取正文 | `url` | `question` 等 |

#### 核心特性

- ✅ **内置 SSRF 防护**（`ssrf_protection: true` 时生效）：内网地址拦截 + 防 DNS 重绑定 + 强制 HTTPS，响应体大小硬限制（默认 2MB）
- ✅ **零配置纯本地**，无需任何 API Key
- ✅ 自动移除 script/style/nav 等噪声后取正文，超 `max_text_chars` 截断
- ✅ 异步抓取，自带超时保护
- ✅ 需 `kilacraft.webfetch` 权限（默认所有玩家可用）

---

### 17. VersionInfoSkill - 版本信息查询（技能名 version_info）

**能力类型**: 插件版本与更新信息查询（只读）  
**依赖插件**: 纯 Bukkit（数据源 Gitee/GitHub，按服务器语言选源）

#### 支持的动作

| 动作 | 说明 | 必需参数 | 可选参数 |
|------|------|----------|----------|
| `check_update` | 当前版本自检 + 查最新版（对比 + 下载地址 + 更新日志） | 无 | 无 |
| `read_changelog` | 读指定版本的完整更新日志 | `version` | 无 |
| `list_versions` | 列出近期所有版本 | 无 | `limit`（默认 10） |

#### 核心特性

- ✅ 纯只读查询，不负责下载安装（下载地址随结果返回）
- ✅ 默认动作 `check_update` 一次覆盖三类需求
- ✅ 查询不阻塞服务器
- ✅ 需 `kilacraft.admin.info` 权限（默认 OP）

---

### 18-20. 服主管理类 Skill

服主管理类 Skill 共 3 个，详细使用方法见《服主管理功能使用指南》：

| # | Skill | 技能名 | 动作 | 权限 |
|---|-------|--------|------|------|
| 18 | ServerHealthSkill | `server_health` | `health_report` / `list_reports` / `read_report` | `kilacraft.admin.health` |
| 19 | PlayerAnalysisSkill | `player_analysis` | `online_trend` / `top_active` / `new_players` / `profile_coverage` / `social_insights` / `player_relations` | `kilacraft.admin.player` |
| 20 | AuditLogSkill | `audit_log` | `query_logs` / `skill_stats` / `error_logs` | `kilacraft.admin.audit` |

---

## 安全拦截器

Kilacraft-AI v1.4.5 引入了**非合作式安全过滤机制**（SkillSecurityFilter），在所有 Skill 执行前自动扫描参数中的玩家名，保护玩家数据不被恶意 Skill 访问或篡改。

### 核心机制

- **Value 扫描 + 消毒**: 直接扫描 Skill 参数中所有值，检测到在线玩家名时校验权限
- **非合作式**: 不依赖 Skill 声明，直接检测实际传递的数据值
- **自动消毒**: 校验不通过时替换为当前玩家名，Skill 继续执行而非阻断

### 内置 Skill 白名单

| Skill/动作 | 白名单类型 | 说明 |
|-----------|-----------|------|
| `cmi.send_tp_request` | 动作级 | CMI 传送请求（TPA），允许向其他玩家发送传送请求 |
| `market_query.query_seller_items` | 动作级 | 市场查询：查看指定卖家的在售商品（公开市场信息） |
| `command.execute_command` | 动作级 | 命令以玩家身份执行，权限边界 = 玩家自身权限 |
| `market_action.transfer_money` | 动作级 | 转账：target_player 为收款人，需允许指定其他玩家 |
| `utility.notify_player` | 动作级 | 中途通知：仅通知文本，不执行操作，消息中可含其他玩家名 |
| `utility.broadcast_message` | 动作级 | 全服广播：仅输出公告文本，消息中可含其他玩家名 |
| `player_analysis.player_relations` | 动作级 | 管理员查询指定玩家的社交关系 |
| `audit_log.query_logs` | 动作级 | 管理员查询指定玩家的技能执行记录 |
| `player_watch` | 技能级 | 跨玩家上下线订阅：target_player 为被订阅玩家名（社交功能） |

> 白名单 action 仅审计、不替换（替换会破坏跨玩家操作命令）；该拦截器始终运行、不可跳过。服主可在 `config.yml` 的 `security.player_isolation.allowed_actions` 中增删条目，格式为 `技能名.动作名`（精确匹配）或 `技能名`（技能级白名单），改后 `/kila reload` 生效。

### 第三方 Skill 防护

- 即使第三方 Skill 尝试操作其他玩家，安全过滤器会自动消毒（替换为当前玩家名）
- 建议服主在安装第三方 Skill 前审查代码，确认其行为符合预期

---

## Bukkit Event 监听（WatchSkill 事件监听）

> v2.2.0 起，事件监听能力由 WatchSkill 提供（替代已移除的挂机任务系统的 19 个监听器）。玩家通过自然语言创建事件监听，WatchSkill 监听以下 11 种高价值 Bukkit 事件，命中 filter 后触发通知。

### 事件监听类型（11 种）

| 事件类型 | 监听的 Bukkit 事件 | 触发时机 | 可用 filter |
|---------|-------------------|---------|------------|
| `furnace_smelt` | FurnaceExtractEvent | 玩家从熔炉取出烧好的物品 | `result_type`（产物材质） |
| `crop_mature` | BlockGrowEvent | 作物长到最大成熟度 | `crop_type`（作物类型） |
| `entity_death` | EntityDeathEvent | 实体死亡 | `entity_type`（实体类型） |
| `entity_spawn` | CreatureSpawnEvent | 实体生成于玩家附近 | `entity_type`（实体类型） |
| `player_death` | PlayerDeathEvent | 玩家死亡 | 无 |
| `player_teleport` | PlayerTeleportEvent | 玩家传送 | `cause`（传送原因） |
| `player_level_change` | PlayerLevelChangeEvent | 经验等级变化 | 无 |
| `player_changed_world` | PlayerChangedWorldEvent | 切换世界 | 无 |
| `block_break` | BlockBreakEvent | 破坏方块 | `block_type`（方块类型） |
| `player_fish` | PlayerFishEvent | 钓鱼成功（过滤未钓中状态） | 无 |
| `player_chat` | AsyncPlayerChatEvent | 聊天消息 | `keyword`（关键词包含匹配） |

### 事件归属

事件命中后按归属判定通知哪些玩家，共三种模式：**玩家自身**（该玩家自己的事件）、**击杀者归属**（击杀者/相关行为者的事件）、**创建位置**（在玩家创建监听时的位置附近发生）。命中后只通知 AI，不自动执行任何操作。

### 条件监听（polling，补充说明）

除事件监听外，WatchSkill 还支持**条件监听**（polling 模式）：定时执行内置技能提供的只读查询动作，取返回值字段做阈值比较。取值类型（数字/布尔/字符串）自动识别。

> 详细的监听创建、取消、管理见《服主指南》「玩家自定义监听」节。

---

## 第三方插件依赖

### 必需依赖

| 插件名称 | 版本要求 | 功能 | 提供能力 |
|---------|---------|------|---------|
| **无** | - | - | 核心功能无需第三方插件 |

### 可选依赖（推荐安装以获得完整功能）

| 插件名称 | 版本要求 | 功能 | 提供能力 | 依赖的 Skill |
|---------|---------|------|---------|----------|
| **CMI** | v9.8.6.4+ | 传送、家、地标、套装、玩家增强、TPA | 传送、玩家信息查询 | CMISkill |
| **GlobalMarketPlus** | v1.3.8.0+ | 全球市场、商品交易、邮箱、套装 | 市场查询 | MarketQuerySkill |

### 兼容性说明

- ✅ **Folia 支持**: 插件通过反射完全兼容 Folia 服务端架构
- ✅ **无软依赖**: 未安装可选插件时，对应 Skill 自动不可用，不影响核心功能
- ✅ **SPI 扩展**: 第三方插件可通过 Bukkit ServicesManager 注册自己的 Skill

---

## 能力边界

### AI 插件能做什么

✅ **可以**:
- 查询 Minecraft 原生 API 数据（玩家、世界、服务器状态）
- 玩家自定义监听（11 种事件 + 条件轮询，WatchSkill）
- 跨玩家上下线订阅（PlayerWatchSkill）
- 联网搜索与网页抓取（WebSearch / WebFetch）
- 执行服务器命令（以玩家身份，受权限约束）
- 查询第三方插件数据（CMI 传送/信息、GlobalMarketPlus 市场）
- 多步骤任务链（支持步骤间数据引用和占位符替换）
- LLM 二次分析（将 API 执行结果转换为自然语言）

### AI 插件不能做什么

❌ **不能**:
- 修改 Minecraft 核心数据（修改世界配置、服务器设置等）
- 绕过服务器权限系统（所有操作都受权限约束）
- 执行需要 OP 权限的命令（除非玩家拥有该权限）
- 直接操作游戏物理引擎（无法修改方块/实体等）
- 访问玩家隐私数据（只查询公开的游戏状态）
- 在监听触发时自动执行写操作（WatchSkill 触发后只通知 AI，不自动回调——这是有意设计，比旧挂机任务更安全）

### 数据访问边界

| 数据类型 | 读/写 | 边界说明 |
|---------|-------|----------|
| 玩家状态 | 只读 | 可查询生命值、位置、物品等，无法修改 |
| 世界状态 | 只读 | 可查询时间、天气、生物群系等，无法修改 |
| 服务器配置 | 只读 | 可查询版本、MOTD、世界列表，无法修改 |
| 命令执行 | 写（间接） | 通过 dispatchCommand 执行，受权限约束 |
| CMI 数据 | 只读 | 查询家、地标、玩家信息，无法直接修改 |
| 市场数据 | 读写 | 查询价格/商品（只读 MarketQuerySkill）；交易操作（写入 MarketActionSkill，通过命令代执行） |
| 联网信息 | 只读 | WebSearch 搜索、WebFetch 抓取（受 SSRF 防护约束） |

---

## 📚 附录：Bukkit API 字段参考

> 本附录收录 5 个 Bukkit 查询技能全部 **71 个只读 API** 的完整字段说明，整合自《Bukkit-API 参考手册》。每个 API 的 action 归属哪个技能，见主文「3-7. Bukkit 查询技能」一节。

自 v2.2.0 起，原单一 `apis.yml` 数据驱动模型已移除：71 个 API 拆分为 5 个标准配置驱动技能（`player_info`/`player_status`/`player_inventory`/`world_info`/`server_info`），调用与格式化逻辑由各技能 Java 类实现，**新增 API 不再支持用户通过配置扩展**（属代码层开发）。action ID、返回字段与输出格式与旧版完全一致，以下字段说明来自各技能 yml 配置与 Java 实现。

## 📊 Bukkit API 快速参考表

### 👤 玩家相关 API（44 个）

| API ID | 显示名称 | 功能 | 权限 |
|--------|---------|------|------|
| `get_player_hand_item` | 获取玩家主手物品 | 获取主手物品信息 | `kilacraft.api.player.inventory` |
| `get_player_offhand_item` | 获取玩家副手物品 | 获取副手（盾牌槽）物品 | `kilacraft.api.player.inventory` |
| `get_player_health` | 获取玩家生命值 | 获取当前/最大生命值 | `kilacraft.api.player.status` |
| `get_player_food` | 获取玩家饥饿值 | 获取饱食度和饱和度 | `kilacraft.api.player.status` |
| `get_player_oxygen` | 获取玩家氧气值 | 获取水下呼吸时间 | `kilacraft.api.player.status` |
| `get_player_location` | 获取玩家位置 | 获取坐标和世界 | `kilacraft.api.player.info` |
| `get_player_eye_location` | 获取玩家视线位置 | 获取眼睛精确坐标 | `kilacraft.api.player.info` |
| `get_player_velocity` | 获取玩家速度向量 | 获取移动速度向量 | `kilacraft.api.player.info` |
| `get_player_gamemode` | 获取玩家游戏模式 | 获取生存/创造/冒险/旁观 | `kilacraft.api.player.info` |
| `get_player_fly_status` | 获取玩家飞行状态 | 获取允许飞行/正在飞行 | `kilacraft.api.player.info` |
| `get_player_fly_speed` | 获取玩家飞行速度 | 获取飞行速度设置 | `kilacraft.api.player.info` |
| `get_player_walk_speed` | 获取玩家行走速度 | 获取行走速度设置 | `kilacraft.api.player.info` |
| `get_player_exp` | 获取玩家经验值 | 获取等级和经验进度 | `kilacraft.api.player.status` |
| `get_player_exp_to_level` | 获取升到下一级所需经验 | 获取升级经验需求 | `kilacraft.api.player.status` |
| `get_player_main_hand` | 获取玩家主手偏好 | 获取左撇子/右撇子设置 | `kilacraft.api.player.info` |
| `get_player_ping` | 获取玩家延迟 | 获取网络延迟（ms） | `kilacraft.api.player.info` |
| `get_player_sleep_status` | 获取玩家睡眠状态 | 获取是否睡觉及时间 | `kilacraft.api.player.status` |
| `get_player_last_death` | 获取玩家上次死亡位置 | 获取死亡地点坐标 | `kilacraft.api.player.info` |
| `get_player_attack_cooldown` | 获取玩家攻击冷却 | 获取攻击冷却进度（0-1） | `kilacraft.api.player.status` |
| `get_player_vehicle` | 获取玩家骑乘状态 | 获取是否在载具中 | `kilacraft.api.player.info` |
| `get_player_fire_status` | 获取玩家着火状态 | 获取是否着火及燃烧时间 | `kilacraft.api.player.status` |
| `get_player_freeze_status` | 获取玩家冰冻状态 | 获取是否冰冻及程度 | `kilacraft.api.player.status` |
| `get_player_pose` | 获取玩家姿势 | 获取站立/蹲下/游泳等 | `kilacraft.api.player.info` |
| `get_player_armor` | 获取玩家盔甲装备 | 获取全套盔甲信息 | `kilacraft.api.player.inventory` |
| `get_player_potion_effects` | 获取玩家药水效果 | 获取所有活跃药水效果 | `kilacraft.api.player.status` |
| `get_player_target_block` | 获取玩家瞄准方块 | 获取准星瞄准的方块 | `kilacraft.api.player.info` |
| `get_player_sneak_status` | 获取玩家潜行状态 | 获取是否潜行（Shift） | `kilacraft.api.player.status` |
| `get_player_sprint_status` | 获取玩家冲刺状态 | 获取是否冲刺（双击W） | `kilacraft.api.player.status` |
| `get_player_locale` | 获取玩家客户端语言 | 获取语言设置（zh_CN等） | `kilacraft.api.player.info` |
| `get_player_display_name` | 获取玩家显示名称 | 获取显示名称（含前缀） | `kilacraft.api.player.info` |
| `get_player_bed_spawn` | 获取玩家床重生点 | 获取床重生点位置 | `kilacraft.api.player.info` |
| `get_player_total_exp` | 获取玩家总经验值 | 获取累积总经验 | `kilacraft.api.player.status` |
| `get_player_inventory_usage` | 获取背包使用率 | 获取已占用格数/空格数 | `kilacraft.api.player.inventory` |
| `get_player_inventory` | 获取背包物品摘要 | 获取背包内物品名称+数量列表 | `kilacraft.api.player.inventory` |
| `get_player_ender_chest` | 获取末影箱摘要 | 获取末影箱物品名称+数量列表 | `kilacraft.api.player.inventory` |
| `get_player_open_container` | 获取打开的容器内容 | 获取当前打开的容器物品摘要 | `kilacraft.api.player.inventory` |
| `get_player_open_inventory` | 获取当前打开的界面 | 获取正在查看的容器/类型 | `kilacraft.api.player.inventory` |
| `get_player_absorption` | 获取玩家吸收之心 | 获取额外吸收生命值 | `kilacraft.api.player.status` |
| `get_player_arrows_in_body` | 获取玩家身上箭数 | 获取嵌入身体的箭数量 | `kilacraft.api.player.status` |
| `get_player_no_damage_ticks` | 获取玩家无敌帧 | 获取受伤后无敌时间（tick） | `kilacraft.api.player.status` |
| `get_player_fall_distance` | 获取玩家下落距离 | 获取当前累积下落距离 | `kilacraft.api.player.status` |
| `get_player_compass_target` | 获取指南针目标 | 获取指南针指向的坐标 | `kilacraft.api.player.info` |
| `get_player_feet_block` | 获取脚下方块 | 获取脚下站立的方块信息 | `kilacraft.api.player.info` |
| `get_player_last_damage` | 获取上次受伤原因 | 获取上次受伤来源/原因/伤害量 | `kilacraft.api.player.status` |

### 🌍 世界相关 API（21 个）

| API ID | 显示名称 | 功能 | 权限 |
|--------|---------|------|------|
| `get_world_time` | 获取世界时间 | 获取游戏时间（HH:MM） | `kilacraft.api.world.info` |
| `get_weather` | 获取天气状况 | 获取晴天/雨天/雷暴 | `kilacraft.api.world.info` |
| `get_world_info` | 获取世界基本信息 | 获取名称/环境/难度 | `kilacraft.api.world.info` |
| `get_world_seed` | 获取世界种子 | 获取世界种子值 | `kilacraft.api.world.info` |
| `get_world_spawn` | 获取世界出生点 | 获取世界出生点位置 | `kilacraft.api.world.info` |
| `get_world_height_limit` | 获取世界高度限制 | 获取最低/最高建筑高度 | `kilacraft.api.world.info` |
| `get_world_spawn_rules` | 获取世界生物生成规则 | 获取是否允许刷怪/动物 | `kilacraft.api.world.info` |
| `get_world_pvp` | 获取世界 PVP 设置 | 获取是否允许PVP | `kilacraft.api.world.info` |
| `get_world_biome` | 获取世界生物群系 | 获取群系类型（平原/沙漠等） | `kilacraft.api.world.info` |
| `get_world_temperature` | 获取世界温度 | 获取温度值（影响降雪） | `kilacraft.api.world.info` |
| `get_world_humidity` | 获取世界湿度 | 获取湿度值（影响降雨） | `kilacraft.api.world.info` |
| `get_world_player_count` | 获取世界玩家数量 | 获取世界中玩家数量 | `kilacraft.api.world.info` |
| `get_world_living_entities` | 获取世界生物数量 | 获取存活生物数量 | `kilacraft.api.world.info` |
| `get_world_entity_count` | 获取世界实体总数 | 获取所有实体总数 | `kilacraft.api.world.info` |
| `get_world_sea_level` | 获取世界海平面高度 | 获取海平面Y坐标 | `kilacraft.api.world.info` |
| `get_world_clear_weather_duration` | 获取晴天剩余时间 | 获取晴天持续tick数 | `kilacraft.api.world.info` |
| `get_world_thunder_duration` | 获取雷暴剩余时间 | 获取雷暴持续tick数 | `kilacraft.api.world.info` |
| `get_world_full_time` | 获取世界总时间 | 获取总运行时间（不受睡眠影响） | `kilacraft.api.world.info` |
| `get_world_game_time` | 获取世界游戏时间 | 获取自创建以来总时间 | `kilacraft.api.world.info` |
| `get_world_raids` | 获取世界袭击事件 | 获取正在进行的袭击列表 | `kilacraft.api.world.info` |
| `get_world_border` | 获取世界边界信息 | 获取世界边界的中心/大小/伤害 | `kilacraft.api.world.info` |

### 🖥️ 服务器相关 API（6 个）

| API ID | 显示名称 | 功能 | 权限 |
|--------|---------|------|------|
| `get_online_players` | 获取在线玩家数量 | 获取在线玩家数量和列表 | `kilacraft.api.server.info` |
| `get_max_players` | 获取最大玩家数 | 获取服务器最大容量 | `kilacraft.api.server.info` |
| `get_server_version` | 获取服务器版本 | 获取Bukkit和MC版本 | `kilacraft.api.server.info` |
| `get_server_motd` | 获取服务器 MOTD | 获取服务器介绍消息 | `kilacraft.api.server.info` |
| `get_server_worlds` | 获取服务器世界列表 | 获取所有已加载世界 | `kilacraft.api.server.info` |
| `get_server_settings` | 获取服务器设置 | 获取飞行/下界/末地设置 | `kilacraft.api.server.info` |

**统计**：共计 **71 个 API**（玩家 44 + 世界 21 + 服务器 6），权限节点与所属技能一一对应。

## 👤 玩家相关 API

### 物品栏相关

#### get_player_hand_item

**功能**：获取玩家主手物品
**返回字段**：`item_type`（物品材质枚举名）、`item_name`（自定义名，仅有自定义名时存在）、`item_amount`（数量）、`enchantments`（附魔列表）、`damage`（损伤值）、`max_durability`（最大耐久度）、`remaining_durability`（剩余耐久度）、`unbreakable`（是否不可破坏）、`lore`（描述列表）、`attributes`（属性修饰词，仅 Folia 端）、`custom_model_data`（自定义模型数据）、`item_flags`（物品标志）；空手时无这些字段

---

#### get_player_offhand_item

**功能**：获取玩家副手物品
**返回字段**：同 `get_player_hand_item`（`item_type`、`item_name`、`item_amount`、`enchantments`、耐久、`lore` 等）

---

### 生命与状态

#### get_player_health

**功能**：获取玩家生命值
**返回字段**：`health`（当前生命值）、`max_health`（最大生命值）

---

#### get_player_food

**功能**：获取玩家饥饿值
**返回字段**：`food_level`（饱食度，0-20）、`saturation`（饱和度）

---

#### get_player_oxygen

**功能**：获取玩家氧气值
**返回字段**：`remaining_air`（剩余氧气）、`maximum_air`（最大氧气）

---

### 位置与移动

#### get_player_location

**功能**：获取玩家位置坐标
**返回字段**：`x`、`y`、`z`（坐标）、`world`（世界名）

---

#### get_player_eye_location

**功能**：获取玩家视线位置
**返回字段**：`x`、`y`、`z`、`yaw`、`pitch`、`world`

---

#### get_player_velocity

**功能**：获取玩家速度向量
**返回字段**：`x`、`y`、`z`（各方向速度分量）

---

### 游戏模式与飞行

#### get_player_gamemode

**功能**：获取玩家游戏模式
**返回字段**：`game_mode`（游戏模式枚举名，SURVIVAL/CREATIVE/ADVENTURE/SPECTATOR）

---

#### get_player_fly_status

**功能**：获取玩家飞行状态
**返回字段**：`allow_flight`（是否允许飞行）、`is_flying`（是否正在飞行）

---

#### get_player_fly_speed

**功能**：获取玩家飞行速度
**返回字段**：`fly_speed`（飞行速度，0-1）

---

#### get_player_walk_speed

**功能**：获取玩家行走速度
**返回字段**：`walk_speed`（行走速度，0-1）

---

### 经验与等级

#### get_player_exp

**功能**：获取玩家经验值
**返回字段**：`level`（当前等级）、`exp_progress`（当前等级经验进度，0-1）

---

#### get_player_exp_to_level

**功能**：获取升到下一级所需经验
**返回字段**：`exp_to_level`（升到下一级所需经验）

---

### 其他状态

#### get_player_main_hand

**功能**：获取玩家主手偏好
**返回字段**：`main_hand`（主手偏好枚举名，LEFT/RIGHT）

---

#### get_player_ping

**功能**：获取玩家延迟
**返回字段**：`ping`（延迟毫秒数）

---

#### get_player_sleep_status

**功能**：获取玩家睡眠状态
**返回字段**：`is_sleeping`（是否在睡觉）、`sleep_ticks`（睡眠 tick 数）

---

#### get_player_last_death

**功能**：获取玩家上次死亡位置
**返回字段**：`x`、`y`、`z`、`yaw`、`pitch`、`world`（从未死亡或服务器重启后可能为空）

---

#### get_player_attack_cooldown

**功能**：获取玩家攻击冷却
**返回字段**：`attack_cooldown`（冷却进度，0-1，1 表示冷却完成）

---

#### get_player_vehicle

**功能**：获取玩家骑乘状态
**返回字段**：`in_vehicle`（是否在载具中）

---

#### get_player_fire_status

**功能**：获取玩家着火状态
**返回字段**：`fire_ticks`（着火剩余 tick）、`max_fire_ticks`（最大燃烧 tick）；未着火时 fire_ticks ≤ 0

---

#### get_player_freeze_status

**功能**：获取玩家冰冻状态
**返回字段**：`is_frozen`（是否冰冻）、`freeze_ticks`（冰冻 tick）、`max_freeze_ticks`（最大冰冻 tick）

---

#### get_player_pose

**功能**：获取玩家姿势
**返回字段**：`pose`（姿势枚举名，如 STANDING/SNEAKING/SWIMMING）

---

#### get_player_armor

**功能**：获取玩家盔甲装备
**返回字段**：每个非空槽位返回 `helmet_*`/`chestplate_*`/`leggings_*`/`boots_*` 系列字段：`_type`（材质枚举名）、`_name`（自定义名，仅有自定义名时存在）、`_amount`（数量）、`_enchantments`（附魔 Map）、`_max_durability`（最大耐久）、`_remaining_durability`（剩余耐久）
**多步骤数据传递**：返回的 data 中每个槽位展开为一组字段：`<slot>_name`、`<slot>_type`、`<slot>_amount`，若有附魔/耐久则额外包含 `<slot>_enchantments`、`<slot>_max_durability`、`<slot>_remaining_durability`。其中 `<slot>` ∈ `helmet`/`chestplate`/`leggings`/`boots`。后续步骤可通过 `{step_xxx.helmet_name}`、`{step_xxx.boots_remaining_durability}` 等引用。空槽位对应的字段不会被写入。

---

#### get_player_potion_effects

**功能**：获取玩家药水效果
**返回字段**：`effects`（效果列表，每项含 `type`/`amplifier`/`duration_seconds`）、`effect_count`（效果数量）
**多步骤数据传递**：返回的 data 中包含 `effects` 字段（药水效果列表，每个效果包含 `type`、`amplifier`、`duration_seconds` 字段）和 `effect_count`（效果数量），后续步骤可通过 `{step_xxx.effects[0].type}` 等引用列表中的特定元素。

---

#### get_player_target_block

**功能**：获取玩家瞄准方块
**返回字段**：`block_type`（方块类型）、`x`、`y`、`z`（方块坐标）、`world`（世界名）；瞄准太远或无方块时返回空
**多步骤数据传递**：返回的 data 中包含 `block_type`、`x`、`y`、`z`、`world` 字段，后续步骤可通过 `{step_xxx.block_type}` 等引用。

---

#### get_player_sneak_status

**功能**：获取玩家潜行状态
**返回字段**：`sneaking`（是否潜行）

---

#### get_player_sprint_status

**功能**：获取玩家冲刺状态
**返回字段**：`sprinting`（是否冲刺）

---

#### get_player_locale

**功能**：获取玩家客户端语言
**返回字段**：`locale`（语言代码）

---

#### get_player_display_name

**功能**：获取玩家显示名称
**返回字段**：`display_name`（显示名）

---

#### get_player_bed_spawn

**功能**：获取玩家床重生点
**返回字段**：`x`、`y`、`z`、`yaw`、`pitch`、`world`（未设置床点时返回空）
**多步骤数据传递**：返回的 data 中包含 `x`、`y`、`z`、`yaw`、`pitch`、`world` 字段，后续步骤可通过 `{step_xxx.x}` 等引用。

---

#### get_player_total_exp

**功能**：获取玩家总经验值
**返回字段**：`total_exp`（总经验值）
**多步骤数据传递**：返回的 data 中包含 `total_exp` 字段，后续步骤可通过 `{step_xxx.total_exp}` 引用。

---

## 🌍 世界相关 API

### 时间与天气

#### get_world_time

**功能**：获取世界时间
**返回字段**：`time_ticks`（当前世界刻数，0-24000）
**多步骤数据传递**：返回的 data 中包含 `time_ticks` 字段（Long 类型，世界刻数），后续步骤可通过 `{step_xxx.time_ticks}` 引用。WatchSkill 轮询型条件监听也可用该字段做数值比较（如「盯世界时间到 12000」）。

---

#### get_weather

**功能**：获取天气状况
**返回字段**：`has_storm`（是否有风雨）、`is_thundering`（是否雷暴）

---

### 世界信息

#### get_world_info

**功能**：获取世界基本信息
**返回字段**：`name`（世界名）、`environment`（环境枚举名，NORMAL/NETHER/THE_END/CUSTOM）、`difficulty`（难度枚举名，PEACEFUL/EASY/NORMAL/HARD）

---

#### get_world_seed

**功能**：获取世界种子
**返回字段**：`seed`（世界种子，长整型）

---

#### get_world_spawn

**功能**：获取世界出生点
**返回字段**：`x`、`y`、`z`、`yaw`、`pitch`、`world`

---

#### get_world_height_limit

**功能**：获取世界高度限制
**返回字段**：`min_height`（最低 Y）、`max_height`（最高 Y）

---

#### get_world_spawn_rules

**功能**：获取世界生物生成规则
**返回字段**：`allow_monsters`（是否允许刷怪）、`allow_animals`（是否允许刷动物）

---

#### get_world_pvp

**功能**：获取世界 PVP 设置
**返回字段**：`pvp`（是否允许 PVP）

---

#### get_world_biome

**功能**：获取世界生物群系
**返回字段**：`biome`（生物群系枚举名，如 PLAINS/DESERT）
**多步骤数据传递**：返回的 data 中包含 `biome` 字段，后续步骤可通过 `{step_xxx.biome}` 引用。

---

#### get_world_temperature

**功能**：获取世界温度
**返回字段**：`temperature`（温度，0-1）
**多步骤数据传递**：返回的 data 中包含 `temperature` 字段，后续步骤可通过 `{step_xxx.temperature}` 引用。

---

#### get_world_humidity

**功能**：获取世界湿度
**返回字段**：`humidity`（湿度，0-1）
**多步骤数据传递**：返回的 data 中包含 `humidity` 字段，后续步骤可通过 `{step_xxx.humidity}` 引用。

---

#### get_world_sea_level

**功能**：获取世界海平面高度
**返回字段**：`sea_level`（海平面 Y）

---

#### get_world_player_count

**功能**：获取世界玩家数量
**返回字段**：`player_count`（当前世界玩家数）

---

#### get_world_living_entities

**功能**：获取世界生物数量
**返回字段**：`living_entities`（生物数量）

---

#### get_world_entity_count

**功能**：获取世界实体总数
**返回字段**：`entity_count`（实体总数）

---

#### get_world_clear_weather_duration

**功能**：获取晴天剩余时间
**返回字段**：`clear_weather_duration`（剩余 tick）

---

#### get_world_thunder_duration

**功能**：获取雷暴剩余时间
**返回字段**：`thunder_duration`（剩余 tick）

---

#### get_world_full_time

**功能**：获取世界总时间
**返回字段**：`full_time`（总时间 tick）
**多步骤数据传递**：返回的 data 中包含 `full_time` 字段，后续步骤可通过 `{step_xxx.full_time}` 引用。

---

#### get_world_game_time

**功能**：获取世界游戏时间
**返回字段**：`game_time`（游戏时间 tick）
**多步骤数据传递**：返回的 data 中包含 `game_time` 字段，后续步骤可通过 `{step_xxx.game_time}` 引用。

---

#### get_world_raids

**功能**：获取世界袭击事件
**返回字段**：`raids`（正在进行的袭击数量）
**多步骤数据传递**：返回的 data 中包含 `raids` 字段（袭击数量），后续步骤可通过 `{step_xxx.raids}` 引用。

---

## 🖥️ 服务器相关 API

### 玩家信息

#### get_online_players

**功能**：获取在线玩家数量
**返回字段**：`online_count`（在线人数）、`players`（全部在线玩家名，逗号分隔字符串）

---

#### get_max_players

**功能**：获取最大玩家数
**返回字段**：`max_players`（最大玩家数）

---

### 版本信息

#### get_server_version

**功能**：获取服务器版本
**返回字段**：`version`（服务器版本）、`bukkit_version`（Bukkit 版本）

---

#### get_server_motd

**功能**：获取服务器 MOTD
**返回字段**：`raw_result`（MOTD 原始文本，含格式化代码；仅适合直接展示，不适合多步骤任务引用）

---

### 世界列表

#### get_server_worlds

**功能**：获取服务器世界列表
**返回字段**：`world_count`（世界数量）

---

### 服务器设置

#### get_server_settings

**功能**：获取服务器设置
**返回字段**：`allow_flight`（是否允许飞行）、`allow_nether`（是否允许下界）、`allow_end`（是否允许末地）

## 🐛 故障排除

- **API 返回空**：多为查询对象不存在（如未打开容器时查询 `get_player_open_container`）；确认目标玩家在线、世界已加载。
- **提示无权限**：权限按技能粒度授予，5 个节点对应 5 个技能（见主文「3-7」节权限列）；用 `/lp user <玩家名> permission set kilacraft.api.player.status true` 授予。
- **AI 无法识别某个 API**：检查对应 `Bukkit*.yml` 配置文件是否缺失或格式错误，执行 `/kila reload` 后重试；旧 `apis.yml` 已废弃，无需再创建或编辑。

> **插件版本**: 3.0.0+
> **内置 Skill 总数**: 20 个
> **API 动作总数**: 71 个只读查询（5 个 Bukkit 查询技能合计）+ 8 个（CMISkill）+ 2 个（BukkitFXSkill）+ 8 个（MarketQuerySkill，含 query_seller_items）+ 9 个（MarketActionSkill）+ 3 个（UtilitySkill）等
> **事件监听类型**: 11 种（WatchSkill）
