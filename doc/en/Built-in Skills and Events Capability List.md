# Kilacraft-AI Built-in Skills and Events Capability List

> **Last Updated**: 2026-08-16
> **Description**: This document summarizes all built-in Skills of Kilacraft-AI, helping server administrators and plugin developers quickly understand the plugin's capabilities, integrated third-party plugins, and security risks. Currently **20 built-in Skills**. The appendix at the end collects the field reference for all **71 read-only Bukkit APIs**.

---

## 📋 Table of Contents

1. [Skill Capability List](#skill-capability-list)
2. [Bukkit Event Listening (WatchSkill Event Watches)](#bukkit-event-listening-watchskill-event-watches)
3. [Third-Party Plugin Dependencies](#third-party-plugin-dependencies)
4. [Capability Boundaries](#capability-boundaries)
5. [Appendix: Bukkit API Field Reference](#appendix-bukkit-api-field-reference)

---

## Skill Capability List

> v2.2.0 removed the AFK task system (AFKTaskSkill). Its capabilities are replaced by the two new Skills below: WatchSkill, PlayerWatchSkill.

### 1. WatchSkill - Player Custom Watch

**Capability Type**: Condition watch (polling) + event watch  
**Dependency**: Pure Bukkit

#### Supported Actions

| Action | Description | Required Parameters | Optional Parameters |
|--------|-------------|---------------------|---------------------|
| `create_watch` | Create a watch | `mode` (polling/event, choose one) | `single_shot` (default true), `display_name`, `intent`, `filter_*`, etc.; polling mode additionally requires `source`/`result_path`/`operator`/`threshold`, event mode additionally requires `event_type` |
| `cancel_watch` | Cancel a watch | `watch_id` (exact) or `description` (fuzzy, choose one) | None |
| `list_watches` | List all active watches for the current player | None | None |

#### Supported 11 Event Watch Types

| Event Type | Monitoring Target | Available Filter |
|------------|------------------|-----------------|
| `furnace_smelt` | Furnace smelt complete | `result_type` (product material) |
| `crop_mature` | Crop mature | `crop_type` (crop type) |
| `entity_death` | Entity death | `entity_type` (entity type) |
| `entity_spawn` | Entity spawn | `entity_type` (entity type) |
| `player_death` | Player death | None |
| `player_teleport` | Player teleport | `cause` (teleport cause) |
| `player_level_change` | XP level change | None |
| `player_changed_world` | World change | None |
| `block_break` | Block break | `block_type` (block type) |
| `player_fish` | Fishing success | None |
| `player_chat` | Chat message | `keyword` (keyword match) |

#### Core Features

- ✅ **Two modes**: polling (periodically run a skill action and compare returned field values) + event (Bukkit event triggers on hit)
- ✅ **Notify-only on trigger** (safer than the old AFK task system — no automatic callback execution)
- ✅ **Limits**: per-player polling ≤ 3 / event ≤ 5 / global 200
- ✅ **Offline grace window** (default 5 min, for reconnect recovery)
- ✅ **Non-persistent**: lost on restart; zero performance overhead when no one is watching

---

### 2. PlayerWatchSkill - Cross-Player Online/Offline Subscription

**Capability Type**: Player social light interaction (online/offline notification subscription)  
**Dependency**: Pure Bukkit

#### Supported Actions

| Action | Description | Required Parameters | Optional Parameters |
|--------|-------------|---------------------|---------------------|
| `subscribe` | Subscribe to a player's online/offline notifications | `target_player` | `trigger_event` (JOIN/QUIT/BOTH, default BOTH) |
| `unsubscribe` | Unsubscribe from a player | `target_player` | `trigger_event` (omitting cancels all) |
| `list` | List all active subscriptions for the current player | None | None |
| `unsubscribe_all` | Cancel all subscriptions for the current player | None | None |

#### Core Features

- ✅ **One-way subscription**: the target is unaware; only active while subscriber is online
- ✅ **Multi-target support**: subscribe to multiple players at once (old system only allowed one)
- ✅ **Anti-disorder**: offline notification cancels any pending online notification
- ✅ **Online notification delayed 2 sec**: wait for player to fully enter
- ✅ **Non-persistent**: cleared on restart; subscriber offline auto-clears; per-player limit of 5

---

### 3-7. Bukkit Query Skills (5)

> v2.2.0 refactor: The old single data-driven `apis.yml` model was split by responsibility into 5 independent standard config-driven skills, totaling 71 read-only query actions (action IDs, return fields, and output format are all preserved unchanged). Each skill's prompt now includes reverse-boundary and disambiguation hints for more precise AI routing. The old `skills/bukkit/apis.yml` / `apis_en.yml` have been removed.

**Capability Type**: Native API Data Query (read-only)
**Dependency Plugin**: Pure Bukkit Native API

#### 5 Split Skills and Permissions

| # | Skill Name | Responsibility | API Count | Permission Node (default: true) |
|---|-----------|----------------|-----------|---------------------------------|
| 3 | `player_info` | Player base info (location/gamemode/XP/client/respawn, etc.) | 18 | `kilacraft.api.player.info` |
| 4 | `player_status` | Player live status (HP/hunger/oxygen/fire/freeze/pose, etc.) | 18 | `kilacraft.api.player.status` |
| 5 | `player_inventory` | Player inventory (main/off hand/armor/open container/usage) | 8 | `kilacraft.api.player.inventory` |
| 6 | `world_info` | World info (time/weather/biome/entity stats/raids, etc.) | 21 | `kilacraft.api.world.info` |
| 7 | `server_info` | Server info (online/version/MOTD/world list/settings) | 6 | `kilacraft.api.server.info` |

#### Supported API Actions (71 total, grouped by skill)

> For the full API list (return fields and multi-step data passing for each API), see the "Appendix: Bukkit API Field Reference" at the end of this document. Below are representative actions grouped by skill.

**player_info (Player base info, 18)** — location & movement, gamemode & flight, XP & level, client info, respawn

| API Action (selected) | Description | Additional Data Fields |
|-----------|-------------|-----------------------|
| `get_player_location` | Get player foot location | `x`, `y`, `z`, `world` |
| `get_player_eye_location` | Get player eye location | `x`, `y`, `z` |
| `get_player_velocity` | Get player velocity vector | - |
| `get_player_gamemode` | Get player game mode | - |
| `get_player_exp` | Get player experience | `level`, `exp_progress` |
| `get_player_locale` | Get player client language | - |
| `get_player_bed_spawn` | Get player bed spawn point | `x`, `y`, `z`, `world` |
| `get_player_total_exp` | Get player total experience | `total_exp` |

**player_status (Player live status, 18)** — health & status, other status, equipment & effects, action status

| API Action (selected) | Description | Additional Data Fields |
|-----------|-------------|-----------------------|
| `get_player_health` | Get player health | `health`, `max_health` |
| `get_player_food` | Get player hunger | `food_level`, `saturation` |
| `get_player_oxygen` | Get player oxygen | `remaining_air`, `maximum_air` |
| `get_player_armor` | Get player full armor | `helmet_name`/`helmet_type`/`helmet_amount`... `boots_remaining_durability` (each piece: name/type/count/enchants/durability) |
| `get_player_potion_effects` | Get player potion effects | `effects` |
| `get_player_target_block` | Get player target block | `block_type`, `x`, `y`, `z` |
| `get_player_sneak_status` | Get player sneak status | - |

**player_inventory (Player inventory, 8)** — three-tier inventory design

| API Action (selected) | Description | Additional Data Fields |
|-----------|-------------|-----------------------|
| `get_player_hand_item` | Get player main hand item | `item_name`, `item_amount` |
| `get_player_offhand_item` | Get player off hand item | `item_name`, `item_amount` |
| `get_player_open_inventory` | Get player currently open container contents | `raw_result` |
| `get_player_inventory_usage` | Get inventory usage | `item_count` (occupied slots), `empty_slots` |

**world_info (World info, 21)** — time & weather, world info, biome & environment, entity stats, raid events

| API Action (selected) | Description | Additional Data Fields |
|-----------|-------------|-----------------------|
| `get_world_time` | Get world time | `time_ticks` |
| `get_weather` | Get weather condition | `weather_desc` |
| `get_world_biome` | Get world biome | `biome` |
| `get_world_raids` | Get world raid events | `raids` |
| `get_world_temperature` | Get world temperature | `temperature` |

**server_info (Server info, 6)**

| API Action | Description | Additional Data Fields |
|-----------|-------------|-----------------------|
| `get_online_players` | Get online player count and list | - |
| `get_max_players` | Get max player count | - |
| `get_server_version` | Get server version | `version`, `bukkit_version` |
| `get_server_motd` | Get server MOTD | - |
| `get_server_worlds` | Get server world list | - |
| `get_server_settings` | Get server settings | `allow_flight`, `allow_nether`, `allow_end` |

#### Core Features

- ✅ **Read-Only Operations**: All APIs are data queries, no game state changes
- ✅ **Standard config-driven**: prompts defined via config files, supports hot reload
- ✅ **Disambiguation hints**: each skill prompt includes reverse boundaries (e.g., "location" = foot coords vs "eye location" = eye coords), for more precise AI routing
- ✅ **Fields referenceable across steps**: returned fields can be referenced via placeholders in multi-step tasks (see the appendix at the end)

---

### 8. CMISkill - CMI Plugin Integration (skill name cmi)

**Capability Type**: Teleportation + Player Info Query
**Dependency Plugin**: CMI (v9.8.6.4+)

#### Supported Actions

| Action | Description | Required Parameters | Optional Parameters |
|--------|-------------|---------------------|---------------------|
| `query_homes` | Query player's own home list | None | None |
| `query_warps` | Query server public warp list | None | None |
| `query_player_info` | Query current player's own CMI enhanced info (playtime/AFK/vanish/fly/mode) | None | None |
| `query_kits` | Query server available kit list | None | None |
| `query_online_players` | Query online player list (enhanced) | None | None |
| `teleport_home` | Teleport to player's own home | `home_name` | None |
| `teleport_to_warp` | Teleport to public warp | `warp_name` | None |
| `send_tp_request` | Send teleport request to target player (TPA) | `target_player` | None |

#### Core Features

- ✅ **AFK Status Recognition**: Automatically identify AFK status when querying player info
- ✅ **Vanish Status Recognition**: Automatically identify vanish status when querying online players
- ✅ **Pre-Query Constraint**: `teleport_home` must first call `query_homes`, `teleport_to_warp` must first call `query_warps`
- ✅ **Array Index Placeholder**: Use `{step_X.homes[0].home_name}` in multi-step tasks to reference query results
- ✅ **Enhanced Player Info**: Detailed data including playtime, flight status, game mode, etc.

#### Typical Usage Scenario

```
Player: Help me go home
→ CMISkill (create multi-step task)
    1. query_homes (query home list)
    2. teleport_home (teleport home, use {step_1.homes[0].home_name})
```

---

### 9. CommandSkill - Command Execution (skill name command)

**Capability Type**: Server Command Execution (Player Identity)
**Dependency Plugin**: Pure Bukkit Native API

#### Supported Actions

| Action | Description | Required Parameters |
|--------|-------------|---------------------|
| `execute_command` | Execute one server command as player | `command` |

#### Core Features

- ✅ **Always registered** (v2.2.0 removed the `command_skill.enabled` config switch), controlled solely by the `kilacraft.command.execute` permission node (default: all players)
- ✅ **Command knowledge base**: identifies command intent based on the `commands/commands.md` doc (English: `commands/commands_en.md`); server owners can append third-party plugin commands via the template
- ✅ **Permission Boundary**: AI executes commands as player, constrained by server permission system; the command list the AI sees is dynamically filtered by the current player's actual permissions
- ✅ **Fallback Mechanism**: When dedicated Skills cannot cover user needs, try executing commands
- ✅ **Security Mechanism**: Does not bypass any server security mechanisms (permissions, cooldowns, safe areas)

---

### 10. BukkitFXSkill - Sound & Particle Effects (skill name sound_fx)

**Capability Type**: Client-side Effect Playback (Only Caller Visible/Audible)  
**Dependency Plugin**: Pure Bukkit Native API

#### Supported Actions

| Action | Description | Required Parameters | Optional Parameters |
|--------|-------------|---------------------|---------------------|
| `play_sound` | Play sound (only caller hears) | `sound` | `volume`, `pitch` |
| `spawn_particle` | Show particle effect (only caller sees) | `particle` | `count`, `offset_x`, `offset_y`, `offset_z` |

#### Sound Categories Examples

| Category | Example | Applicable Scenario |
|----------|---------|---------------------|
| Ambient Sound | `AMBIENT_CAVE` | Cave exploration atmosphere |
| Block Sound | `BLOCK_ANVIL_BREAK` | Building/destruction prompt |
| Entity Sound | `ENTITY_PLAYER_LEVELUP` | Level up celebration, task completion |
| Item Sound | `ITEM_ARMOR_EQUIP_DIAMOND` | Equipment prompt |

#### Particle Categories Examples

| Category | Example | Applicable Scenario |
|----------|---------|---------------------|
| Celebration | `HEART`, `VILLAGER_HAPPY` | Task completion, celebration |
| Warning | `VILLAGER_ANGRY`, `DAMAGE_INDICATOR` | Danger reminder |
| Combat | `CRIT`, `SWEEP_ATTACK` | Combat feedback |
| Magic | `ENCHANTMENT_TABLE`, `SPELL` | Enchantment/potion effect |
| Nature | `FLAME`, `SMOKE_NORMAL` | Environment atmosphere |
| Explosion | `EXPLOSION_NORMAL`, `EXPLOSION_LARGE` | Explosion effect |
| Portal | `PORTAL`, `END_ROD` | Teleport prompt |

#### Core Features

- ✅ **Security Isolation**: All effects are visible/audible only to the caller, no impact on other players
- ✅ **Parameter Range Limits**: Volume 0.0-1.0, pitch 0.5-2.0, particle count 1-100
- ✅ **YML Configuration Driven**: Descriptions and hints defined via config files, supports hot reload
- ✅ **Knowledge Base Enhanced**: Supports extending supported sound/particle lists through knowledge base files

#### Typical Usage Scenario

```
Player: Play a level up sound to celebrate
→ BukkitFXSkill (play_sound)
    sound: ENTITY_PLAYER_LEVELUP
    volume: 1.0, pitch: 1.0
```

---

### 11. BukkitStatsSkill - Vanilla Statistics Query (skill name player_stats)

**Capability Type**: Player Vanilla Cumulative Statistics Query (Career Records)  
**Dependency Plugin**: Pure Bukkit Native API  
**Knowledge Base**: built-in statistics enum library (82 entries)

#### Supported Actions

| Action | Description | Required Params | Optional Params | Returned Data Fields |
|--------|-------------|-----------------|-----------------|---------------------|
| `query_statistic` | Query specified statistic value | `statistic` | `entity_type`, `material` | `statistic`, `value`, `statistic_type` |

#### Four Statistic Types

| Type | Description | Example Statistics | Extra Param |
|------|-------------|-------------------|-------------|
| UNTYPED | No parameter, direct query | DEATHS, PLAYER_KILLS, JUMP | None |
| ITEM | Requires item parameter | CRAFT_ITEM, USE_ITEM, BREAK_ITEM | `material` |
| BLOCK | Requires block parameter | MINE_BLOCK | `material` |
| ENTITY | Requires entity parameter | KILL_ENTITY, ENTITY_KILLED_BY | `entity_type` |

#### Typical Statistics

| Statistic | Type | Description |
|-----------|------|-------------|
| DEATHS | UNTYPED | Total death count |
| PLAYER_KILLS | UNTYPED | Total player kills |
| MOB_KILLS | UNTYPED | Total mob kills |
| PLAY_ONE_MINUTE | UNTYPED | Total game time (ticks) |
| TIME_SINCE_DEATH | UNTYPED | Time since last death (ticks) |
| WALK_ONE_CM | UNTYPED | Total walking distance (cm) |
| JUMP | UNTYPED | Total jump count |
| KILL_ENTITY | ENTITY | Kills of specified entity |
| ENTITY_KILLED_BY | ENTITY | Times killed by specified entity |
| MINE_BLOCK | BLOCK | Times mined specified block |
| CRAFT_ITEM | ITEM | Times crafted specified item |

#### Smart Formatting

- **Distance Stats**: Auto-converts cm → meters/km (e.g., 1234567 cm → 12.3 km)
- **Time Stats**: Auto-converts ticks → readable time (e.g., 72000 ticks → 1 hour)
- **EntityType Translation**: 30+ common entity Chinese names
- **Material Translation**: built-in item name translation

#### Core Features

- ✅ **Built-in enum library with automatic keyword matching**: AI auto-gets the correct statistic enum name
- ✅ **Multi-step Data Passing**: Returns value field, supports WatchSkill condition watch (polling) references
- ✅ **Parameter Validation**: Auto-validates item/entity type legality
- ✅ **Cumulative Stats Boundary**: Clear distinction from current state (HP/hunger/level) queries

#### Typical Use Cases

```
Player: How many times have I died in total
→ BukkitStatsSkill (query_statistic)
    statistic: DEATHS
    Returns: Total death count: 42
```

---

### 12. MarketQuerySkill - GlobalMarketPlus Plugin Integration (skill name market_query)

**Capability Type**: Market Information Query
**Dependency Plugin**: GlobalMarketPlus (v1.3.8.0+)

#### Supported Actions

| Action | Description | Required Parameters | Optional Parameters |
|--------|-------------|---------------------|---------------------|
| `query_balance` | Query player account balance | None | None |
| `query_price` | Query market price of specified item | `item` | None |
| `query_items` | Query items listed on market | None | None |
| `query_availability` | Query if specified item is for sale | `item` | None |
| `query_my_items` | Query player's own listed items | None | None |
| `query_seller_items` | Query a specific seller's listed items | `seller_name` | None |
| `query_mailbox` | Query player mailbox unclaimed mail | None | None |
| `query_market_stats` | Query market statistics | None | None |

#### Core Features

- ✅ **Item parameter format**: `ItemName:Quantity`
- ✅ **Pre-Query Constraint**: `query_price` needs to first call `get_player_hand_item` to get item name
- ✅ **Formatted Price**: Amount automatically formatted for display

---

### 13. MarketActionSkill - GlobalMarket Write Operations (skill name market_action)

**Capability Type**: Market Write Operations (Trade Delegation)
**Dependency Plugin**: GlobalMarketPlus (v1.3.8.0+)

#### Supported Actions

| Action | Description | Required | Optional |
|--------|-------------|----------|----------|
| `search_item` | Search items and open buy GUI | `item` | None |
| `sell_item` | List the main-hand item (must have item in main hand) | None | `price` (missing → returns ref price + [NEED_INFO]), `quantity` |
| `pickup_mail` | Claim mailbox items | None | `target` (default all; may specify mail UID) |
| `buy_item` | Create a buy order (must have item in main hand) | None | `price`, `quantity` |
| `cancel_listing` | Show listings, then delist | None | `uid` (omitting returns the listings to pick from) |
| `transfer_money` | Transfer money to another player | `target_player` | `amount` (missing → [NEED_INFO]; supports arithmetic placeholder like `{step_0.balance}/3`) |
| `auction_item` | Auction the main-hand item (must have item in main hand) | None | `price`, `quantity` |
| `sell_inventory` | Batch sell same-type inventory items (opens GUI) | `price` | None |
| `buy_inventory` | Batch buy items (opens GUI) | `price` | None |

#### Core Features
- ✅ **Only auto-registered when GlobalMarketPlus is present**
- ✅ All write operations executed via Bukkit command delegation, atomicity guaranteed by GMP internally
- ✅ **Guided price confirmation**: when listing, AI guides the player to confirm the price
- ✅ **Large-transfer double confirmation**: prevents mistakes

---

### 14. UtilitySkill - Generic Utility Actions (skill name utility)

**Capability Type**: Basic Utility Actions (Delay, Notification, Broadcast)  
**Dependency**: Pure Bukkit Native API

#### Supported Actions

| Action | Description | Required Parameters |
|--------|-------------|---------------------|
| `delay_wait` | Non-blocking delayed wait (1-60 sec) | `seconds` |
| `notify_player` | Summarize interim results via LLM and notify player | `message` |
| `broadcast_message` | OP-only: beautify and broadcast a message server-wide | `message` |

#### Core Features

- ✅ **delay_wait**: non-blocking wait, does not block the server
- ✅ **notify_player**: LLM-summarized proactive notification, respects the server's streaming output config
- ✅ **broadcast_message**: chat-carrier server-wide broadcast, supports single-intent and multi-step
- ✅ Flexible composition in multi-step tasks

---

### 15. WebSearchSkill - Web Search (skill name web_search)

**Capability Type**: Real-time web search  
**Dependency**: Pure Bukkit (self-managed HTTP calls; requires API Key in `web.yml`)

#### Supported Actions

| Action | Description | Required Parameters | Optional Parameters |
|--------|-------------|---------------------|---------------------|
| `search` | Search with keywords, returns title/URL/snippet | `query` | `count`, `recency`, etc. |

#### Core Features

- ✅ **10 search engine providers**: 6 domestic (DeepSeek/Zhipu/Baidu Qianfan/Volcengine Doubao/Qiniu Baidu/Alibaba IQS) + 4 international (Tavily/Brave/Exa/You.com); `provider: auto` routes by server language
- ✅ **Time range filtering**: `recency` accepts day/week/month/year
- ✅ **Auto multi-step search**: complex queries split into up to 5 sub-searches
- ✅ Requires `kilacraft.websearch` permission + API Key configured by server owner

---

### 16. WebFetchSkill - Web Fetch (skill name web_fetch)

**Capability Type**: Fetch URL body and answer questions about it  
**Dependency**: Pure Bukkit (local fetch, zero-config, no API Key)

#### Supported Actions

| Action | Description | Required Parameters | Optional Parameters |
|--------|-------------|---------------------|---------------------|
| `fetch` | Fetch a URL and extract body text | `url` | `question`, etc. |

#### Core Features

- ✅ **Built-in SSRF protection** (when `ssrf_protection: true`): private-network address blocking + anti-DNS-rebinding + forced HTTPS, hard byte limit on the response body (default 2 MB)
- ✅ **Zero config pure local**, no API Key needed
- ✅ Auto-strips script/style/nav noise; truncated at `max_text_chars`
- ✅ Async fetch with its own timeout protection
- ✅ Requires `kilacraft.webfetch` permission (default: all players)

---

### 17. VersionInfoSkill - Version Info Query (skill name version_info)

**Capability Type**: Plugin version & update info query (read-only)  
**Dependency**: Pure Bukkit (data source: Gitee/GitHub, routed by server language)

#### Supported Actions

| Action | Description | Required Parameters | Optional Parameters |
|--------|-------------|---------------------|---------------------|
| `check_update` | Self-check current version + query latest (compare + download URL + full changelog) | None | None |
| `read_changelog` | Read full changelog for a specific version | `version` | None |
| `list_versions` | List recent versions | None | `limit` (default 10) |

#### Core Features

- ✅ Read-only query only; download URL returned with the result
- ✅ Default action `check_update` covers all three needs in one call
- ✅ Requires `kilacraft.admin.info` permission (default OP)

---

### 18-20. Server Admin Skills

Three server admin Skills; detailed usage in the "Admin Features Guide":

| # | Skill | Skill Name | Actions | Permission |
|---|-------|-----------|---------|------------|
| 18 | ServerHealthSkill | `server_health` | `health_report` / `list_reports` / `read_report` | `kilacraft.admin.health` |
| 19 | PlayerAnalysisSkill | `player_analysis` | `online_trend` / `top_active` / `new_players` / `profile_coverage` / `social_insights` / `player_relations` | `kilacraft.admin.player` |
| 20 | AuditLogSkill | `audit_log` | `query_logs` / `skill_stats` / `error_logs` | `kilacraft.admin.audit` |

---

## Security Interceptor

Kilacraft-AI v1.4.5 introduces a **non-cooperative security filtering mechanism** (SkillSecurityFilter) that automatically scans player names in parameters before every Skill execution, protecting player data from being accessed or tampered with by malicious Skills.

### Core Mechanism

- **Value Scanning + Sanitization**: Directly scans all values in Skill parameters, validates permissions when online player names are detected
- **Non-Cooperative**: Does not rely on Skill declarations, directly detects actual transmitted data values
- **Automatic Sanitization**: Replaces with current player name if validation fails, Skill continues execution instead of being blocked

### Built-in Skill Whitelist

| Skill/Action | Whitelist Type | Description |
|-------------|---------------|-------------|
| `cmi.send_tp_request` | Action-level | CMI teleport request (TPA), allows sending teleport requests to other players |
| `market_query.query_seller_items` | Action-level | Market query: view a specified seller's listed items (public market info) |
| `command.execute_command` | Action-level | Commands execute as player identity, permission boundary = player's own permissions |
| `market_action.transfer_money` | Action-level | Money transfer: target_player is the recipient, must allow specifying other players |
| `utility.notify_player` | Action-level | Mid-task notification: text-only, no operations, message may contain other player names |
| `utility.broadcast_message` | Action-level | Server-wide broadcast: announcement text output only, message may contain other player names |
| `player_analysis.player_relations` | Action-level | Admin queries a specified player's social relations |
| `audit_log.query_logs` | Action-level | Admin queries a specified player's skill execution logs |
| `player_watch` | Skill-level | Cross-player join/quit subscription: target_player is the player being watched (social feature) |

> Whitelisted actions are only audited, not replaced (replacing would break cross-player operation commands). This interceptor always runs and cannot be skipped. Server owners can add/remove entries in `config.yml` under `security.player_isolation.allowed_actions`, using the format `skill_name.action_name` (exact match) or `skill_name` (skill-level whitelist); run `/kila reload` to apply changes.

### Third-Party Skill Protection

- Even if third-party Skills attempt to operate on other players, the security filter will automatically sanitize (replace with current player name)
- Server administrators are advised to review code before installing third-party Skills to ensure behavior meets expectations

---

## Bukkit Event Listening (WatchSkill Event Watches)

> Starting from v2.2.0, event listening is provided by WatchSkill (replacing the 19 old AFK system listeners). Players create event watches via natural language; WatchSkill monitors the following 11 high-value Bukkit events, triggering notifications when filters match.

### Event Watch Types (11)

| Event Type | Bukkit Event | Trigger Timing | Available Filter |
|------------|-------------|----------------|-----------------|
| `furnace_smelt` | FurnaceExtractEvent | Player extracts smelted item from furnace | `result_type` (product material) |
| `crop_mature` | BlockGrowEvent | Crop reaches max maturity | `crop_type` (crop type) |
| `entity_death` | EntityDeathEvent | Entity dies | `entity_type` (entity type) |
| `entity_spawn` | CreatureSpawnEvent | Entity spawns near player | `entity_type` (entity type) |
| `player_death` | PlayerDeathEvent | Player dies | None |
| `player_teleport` | PlayerTeleportEvent | Player teleports | `cause` (teleport cause) |
| `player_level_change` | PlayerLevelChangeEvent | XP level changes | None |
| `player_changed_world` | PlayerChangedWorldEvent | Player changes world | None |
| `block_break` | BlockBreakEvent | Player breaks block | `block_type` (block type) |
| `player_fish` | PlayerFishEvent | Fishing success (filters non-catch states) | None |
| `player_chat` | AsyncPlayerChatEvent | Chat message | `keyword` (substring match) |

### Event Ownership

When an event fires, ownership decides which players get notified, in three modes: **self** (the player's own event), **killer attribution** (the event of the killer/related actor), and **creation location** (happening near the location where the player created the watch). After a match, the AI is only notified — no action is executed automatically.

### Polling Watch (supplementary note)

In addition to event watches, WatchSkill supports **polling watches** (`polling` mode): periodically execute read-only query actions provided by built-in skills and compare returned field values against thresholds. Value types (number/boolean/string) are auto-detected at runtime.

> For detailed watch creation, cancellation, and management, see the "Player Custom Watch" section of the Server Owner Guide.

---

## Third-Party Plugin Dependencies

### Required Dependencies

| Plugin Name | Version Requirement | Function | Provided Capabilities |
|-------------|-------------------|-----------|----------------------|
| **None** | - | - | Core features require no third-party plugins |

### Optional Dependencies (Recommended for Complete Functionality)

| Plugin Name | Version Requirement | Function | Provided Capabilities | Dependent Skill |
|-------------|-------------------|-----------|----------------------|-------------------|
| **CMI** | v9.8.6.4+ | Teleportation, homes, warps, kits, player enhancements, TPA | Teleportation, Player Info Query | CMISkill |
| **GlobalMarketPlus** | v1.3.8.0+ | Global market, item trading, mailbox, kits | Market Query, Market Actions | MarketQuerySkill, MarketActionSkill |

### Compatibility Notes

- ✅ **Folia Support**: Plugin fully compatible with Folia server architecture via reflection
- ✅ **No Soft Dependencies**: When optional plugins are not installed, corresponding Skills become automatically unavailable without affecting core features
- ✅ **SPI Extension**: Third-party plugins can register their own Skills via Bukkit ServicesManager

---

## Capability Boundaries

### What AI Plugin Can Do

✅ **Can**:
- Query Minecraft native API data (player, world, server status)
- Player custom watches (11 event types + polling, WatchSkill)
- Cross-player online/offline subscriptions (PlayerWatchSkill)
- Web search & fetch (WebSearch / WebFetch)
- Execute server commands (as player identity, constrained by permissions)
- Query third-party plugin data (CMI teleportation/info, GlobalMarketPlus market)
- Multi-step task chains (support data references and placeholder replacement between steps)
- LLM secondary analysis (convert API execution results to natural language)

### What AI Plugin Cannot Do

❌ **Cannot**:
- Modify Minecraft core data (modify world configs, server settings, etc.)
- Bypass server permission system (all operations are constrained by permissions)
- Execute commands requiring OP permission (unless player has that permission)
- Directly manipulate game physics (cannot modify blocks/entities, etc.)
- Access player private data (only query public game status)
- Auto-execute write operations on watch triggers (WatchSkill trigger is notify-only, not auto-callback — this is by design, safer than the old AFK task system)

### Data Access Boundaries

| Data Type | Read/Write | Boundary Description |
|------------|-------------|----------------------|
| Player Status | Read-Only | Can query health, location, items, etc., cannot modify |
| World Status | Read-Only | Can query time, weather, biome, etc., cannot modify |
| Server Config | Read-Only | Can query version, MOTD, world list, cannot modify |
| Command Execution | Write (Indirect) | Execute via dispatchCommand, constrained by permissions |
| CMI Data | Read-Only | Query homes, warps, player info, cannot directly modify |
| Market Data | Read/Write | Query prices and items, AI-delegated trading via command delegation |

---

> **Last Updated**: 2026-08-16
---

## 📚 Appendix: Bukkit API Field Reference

> This appendix collects the complete field reference for all **71 read-only APIs** of the 5 Bukkit query skills, consolidated from the "Bukkit API Reference". For which skill each API action belongs to, see the "3-7. Bukkit Query Skills" section of the main text.

Since v2.2.0 the old single `apis.yml` data-driven model has been removed: the 71 APIs are split across 5 standard config-driven skills (`player_info`/`player_status`/`player_inventory`/`world_info`/`server_info`), invocation and formatting logic now lives in each skill's Java class, and **new APIs can no longer be added via user configuration** (adding an API is now code-level development). Action IDs, return fields, and output format are unchanged from the old `apis.yml`; the field descriptions below are sourced from each skill's yml config and Java implementation.

## 📊 Bukkit API Quick Reference

### 👤 Player-related APIs (44)

| API ID | Display Name | Function | Permission |
|--------|-------------|----------|------------|
| `get_player_hand_item` | Get Player Main Hand Item | Get main hand item info | `kilacraft.api.player.inventory` |
| `get_player_offhand_item` | Get Player Offhand Item | Get off hand (shield slot) item | `kilacraft.api.player.inventory` |
| `get_player_health` | Get Player Health | Get current/max health | `kilacraft.api.player.status` |
| `get_player_food` | Get Player Hunger | Get food level and saturation | `kilacraft.api.player.status` |
| `get_player_oxygen` | Get Player Oxygen | Get underwater breathing time | `kilacraft.api.player.status` |
| `get_player_location` | Get Player Location | Get coordinates and world | `kilacraft.api.player.info` |
| `get_player_eye_location` | Get Player Eye Location | Get precise eye coordinates | `kilacraft.api.player.info` |
| `get_player_velocity` | Get Player Velocity | Get movement velocity vector | `kilacraft.api.player.info` |
| `get_player_gamemode` | Get Player Gamemode | Get Survival/Creative/Adventure/Spectator | `kilacraft.api.player.info` |
| `get_player_fly_status` | Get Player Fly Status | Get allow flying/is flying | `kilacraft.api.player.info` |
| `get_player_fly_speed` | Get Player Fly Speed | Get fly speed setting | `kilacraft.api.player.info` |
| `get_player_walk_speed` | Get Player Walk Speed | Get walk speed setting | `kilacraft.api.player.info` |
| `get_player_exp` | Get Player Experience | Get level and exp progress | `kilacraft.api.player.status` |
| `get_player_exp_to_level` | Get Exp to Next Level | Get exp needed to level up | `kilacraft.api.player.status` |
| `get_player_main_hand` | Get Player Main Hand Preference | Get left-handed/right-handed setting | `kilacraft.api.player.info` |
| `get_player_ping` | Get Player Ping | Get network latency (ms) | `kilacraft.api.player.info` |
| `get_player_sleep_status` | Get Player Sleep Status | Get whether sleeping and duration | `kilacraft.api.player.status` |
| `get_player_last_death` | Get Player Last Death Location | Get death location coordinates | `kilacraft.api.player.info` |
| `get_player_attack_cooldown` | Get Player Attack Cooldown | Get attack cooldown progress (0-1) | `kilacraft.api.player.status` |
| `get_player_vehicle` | Get Player Vehicle Status | Get whether in a vehicle | `kilacraft.api.player.info` |
| `get_player_fire_status` | Get Player Fire Status | Get whether on fire and burn time | `kilacraft.api.player.status` |
| `get_player_freeze_status` | Get Player Freeze Status | Get whether frozen and freeze level | `kilacraft.api.player.status` |
| `get_player_pose` | Get Player Pose | Get standing/crouching/swimming, etc. | `kilacraft.api.player.info` |
| `get_player_armor` | Get Player Armor | Get full armor set info | `kilacraft.api.player.inventory` |
| `get_player_potion_effects` | Get Player Potion Effects | Get all active potion effects | `kilacraft.api.player.status` |
| `get_player_target_block` | Get Player Target Block | Get block the crosshair is aiming at | `kilacraft.api.player.info` |
| `get_player_sneak_status` | Get Player Sneak Status | Get whether sneaking (Shift) | `kilacraft.api.player.status` |
| `get_player_sprint_status` | Get Player Sprint Status | Get whether sprinting (double-tap W) | `kilacraft.api.player.status` |
| `get_player_locale` | Get Player Client Language | Get language setting (e.g. zh_CN) | `kilacraft.api.player.info` |
| `get_player_display_name` | Get Player Display Name | Get display name (incl. prefix) | `kilacraft.api.player.info` |
| `get_player_bed_spawn` | Get Player Bed Spawn | Get bed spawn location | `kilacraft.api.player.info` |
| `get_player_total_exp` | Get Player Total Experience | Get accumulated total experience | `kilacraft.api.player.status` |
| `get_player_inventory_usage` | Get Inventory Usage | Get occupied slots/empty slots | `kilacraft.api.player.inventory` |
| `get_player_inventory` | Get Inventory Summary | Get inventory item name+amount list | `kilacraft.api.player.inventory` |
| `get_player_ender_chest` | Get Ender Chest Summary | Get ender chest item name+amount list | `kilacraft.api.player.inventory` |
| `get_player_open_container` | Get Open Container Content | Get current open container item summary | `kilacraft.api.player.inventory` |
| `get_player_open_inventory` | Get Open Inventory | Get currently viewing container/type | `kilacraft.api.player.inventory` |
| `get_player_absorption` | Get Absorption Hearts | Get extra absorption health | `kilacraft.api.player.status` |
| `get_player_arrows_in_body` | Get Arrows in Body | Get embedded arrow count | `kilacraft.api.player.status` |
| `get_player_no_damage_ticks` | Get No Damage Ticks | Get invincibility time after hit (tick) | `kilacraft.api.player.status` |
| `get_player_fall_distance` | Get Fall Distance | Get accumulated fall distance | `kilacraft.api.player.status` |
| `get_player_compass_target` | Get Compass Target | Get compass pointing coordinates | `kilacraft.api.player.info` |
| `get_player_feet_block` | Get Feet Block | Get block standing on | `kilacraft.api.player.info` |
| `get_player_last_damage` | Get Last Damage | Get last damage source/cause/amount | `kilacraft.api.player.status` |

### 🌍 World-related APIs (21)

| API ID | Display Name | Function | Permission |
|--------|-------------|----------|------------|
| `get_world_time` | Get World Time | Get game time (HH:MM) | `kilacraft.api.world.info` |
| `get_weather` | Get Weather | Get clear/rain/thunderstorm | `kilacraft.api.world.info` |
| `get_world_info` | Get World Basic Info | Get name/environment/difficulty | `kilacraft.api.world.info` |
| `get_world_seed` | Get World Seed | Get world seed value | `kilacraft.api.world.info` |
| `get_world_spawn` | Get World Spawn | Get world spawn location | `kilacraft.api.world.info` |
| `get_world_height_limit` | Get World Height Limit | Get min/max build height | `kilacraft.api.world.info` |
| `get_world_spawn_rules` | Get World Spawn Rules | Get whether mobs/animals can spawn | `kilacraft.api.world.info` |
| `get_world_pvp` | Get World PVP Setting | Get whether PVP is allowed | `kilacraft.api.world.info` |
| `get_world_biome` | Get World Biome | Get biome type (plains/desert, etc.) | `kilacraft.api.world.info` |
| `get_world_temperature` | Get World Temperature | Get temperature (affects snowfall) | `kilacraft.api.world.info` |
| `get_world_humidity` | Get World Humidity | Get humidity (affects rainfall) | `kilacraft.api.world.info` |
| `get_world_player_count` | Get World Player Count | Get player count in world | `kilacraft.api.world.info` |
| `get_world_living_entities` | Get World Living Entities Count | Get living entity count | `kilacraft.api.world.info` |
| `get_world_entity_count` | Get World Entity Count | Get total entity count | `kilacraft.api.world.info` |
| `get_world_sea_level` | Get World Sea Level | Get sea level Y coordinate | `kilacraft.api.world.info` |
| `get_world_clear_weather_duration` | Get Clear Weather Duration | Get remaining clear weather ticks | `kilacraft.api.world.info` |
| `get_world_thunder_duration` | Get Thunder Duration | Get remaining thunder ticks | `kilacraft.api.world.info` |
| `get_world_full_time` | Get World Full Time | Get total running time (unaffected by sleep) | `kilacraft.api.world.info` |
| `get_world_game_time` | Get World Game Time | Get total time since creation | `kilacraft.api.world.info` |
| `get_world_raids` | Get World Raids | Get list of ongoing raids | `kilacraft.api.world.info` |
| `get_world_border` | Get World Border | Get border center/size/damage | `kilacraft.api.world.info` |

### 🖥️ Server APIs (6)

| API ID | Display Name | Function | Permission |
|--------|-------------|----------|------------|
| `get_online_players` | Get Online Player Count | Get online player count and list | `kilacraft.api.server.info` |
| `get_max_players` | Get Max Players | Get server max capacity | `kilacraft.api.server.info` |
| `get_server_version` | Get Server Version | Get Bukkit and MC version | `kilacraft.api.server.info` |
| `get_server_motd` | Get Server MOTD | Get server intro message | `kilacraft.api.server.info` |
| `get_server_worlds` | Get Server Worlds List | Get all loaded worlds | `kilacraft.api.server.info` |
| `get_server_settings` | Get Server Settings | Get flight/nether/end settings | `kilacraft.api.server.info` |

**Statistics**: **71 APIs** total (Player 44 + World 21 + Server 6); one permission node per owning skill.

## 👤 Player-related APIs

### Inventory-related

#### get_player_hand_item

**Function**: Get player main hand item
**Return Fields**: `item_type` (item material enum name), `item_name` (custom name, present only when the item has one), `item_amount` (amount), `enchantments` (enchantment list), `damage` (damage value), `max_durability` (max durability), `remaining_durability` (remaining durability), `unbreakable` (whether unbreakable), `lore` (lore list), `attributes` (attribute modifiers, Folia only), `custom_model_data` (custom model data), `item_flags` (item flags); none of these fields exist when empty-handed

---

#### get_player_offhand_item

**Function**: Get player offhand item
**Return Fields**: Same as `get_player_hand_item` (`item_type`, `item_name`, `item_amount`, `enchantments`, durability, `lore`, etc.)

---

### Health & Status

#### get_player_health

**Function**: Get player health
**Return Fields**: `health` (current health), `max_health` (max health)

---

#### get_player_food

**Function**: Get player hunger level
**Return Fields**: `food_level` (food level, 0-20), `saturation` (saturation)

---

#### get_player_oxygen

**Function**: Get player oxygen level
**Return Fields**: `remaining_air` (remaining air), `maximum_air` (maximum air)

---

### Location & Movement

#### get_player_location

**Function**: Get player location coordinates
**Return Fields**: `x`, `y`, `z` (coordinates), `world` (world name)

---

#### get_player_eye_location

**Function**: Get player eye location
**Return Fields**: `x`, `y`, `z`, `yaw`, `pitch`, `world`

---

#### get_player_velocity

**Function**: Get player velocity vector
**Return Fields**: `x`, `y`, `z` (velocity components in each direction)

---

### Game Mode & Flight

#### get_player_gamemode

**Function**: Get player game mode
**Return Fields**: `game_mode` (game mode enum name, SURVIVAL/CREATIVE/ADVENTURE/SPECTATOR)

---

#### get_player_fly_status

**Function**: Get player fly status
**Return Fields**: `allow_flight` (whether flying is allowed), `is_flying` (whether currently flying)

---

#### get_player_fly_speed

**Function**: Get player fly speed
**Return Fields**: `fly_speed` (fly speed, 0-1)

---

#### get_player_walk_speed

**Function**: Get player walk speed
**Return Fields**: `walk_speed` (walk speed, 0-1)

---

### Experience & Level

#### get_player_exp

**Function**: Get player experience
**Return Fields**: `level` (current level), `exp_progress` (exp progress in current level, 0-1)

---

#### get_player_exp_to_level

**Function**: Get experience needed for next level
**Return Fields**: `exp_to_level` (experience needed for next level)

---

### Other Status

#### get_player_main_hand

**Function**: Get player main hand preference
**Return Fields**: `main_hand` (main hand enum name, LEFT/RIGHT)

---

#### get_player_ping

**Function**: Get player ping
**Return Fields**: `ping` (latency in milliseconds)

---

#### get_player_sleep_status

**Function**: Get player sleep status
**Return Fields**: `is_sleeping` (whether sleeping), `sleep_ticks` (sleep ticks)

---

#### get_player_last_death

**Function**: Get player last death location
**Return Fields**: `x`, `y`, `z`, `yaw`, `pitch`, `world` (may be empty if never died or after server restart)

---

#### get_player_attack_cooldown

**Function**: Get player attack cooldown
**Return Fields**: `attack_cooldown` (cooldown progress, 0-1, 1 means ready)

---

#### get_player_vehicle

**Function**: Get player vehicle status
**Return Fields**: `in_vehicle` (whether in a vehicle)

---

#### get_player_fire_status

**Function**: Get player fire status
**Return Fields**: `fire_ticks` (remaining fire ticks), `max_fire_ticks` (max burn ticks); fire_ticks ≤ 0 when not on fire

---

#### get_player_freeze_status

**Function**: Get player freeze status
**Return Fields**: `is_frozen` (whether frozen), `freeze_ticks` (freeze ticks), `max_freeze_ticks` (max freeze ticks)

---

#### get_player_pose

**Function**: Get player pose
**Return Fields**: `pose` (pose enum name, e.g. STANDING/SNEAKING/SWIMMING)

---

#### get_player_armor

**Function**: Get player armor equipment
**Return Fields**: For each non-empty slot, the `helmet_*`/`chestplate_*`/`leggings_*`/`boots_*` field groups: `_type` (material enum name), `_name` (custom name, present only when the item has one), `_amount` (amount), `_enchantments` (enchantment map), `_max_durability` (max durability), `_remaining_durability` (remaining durability)
**Multi-step Data Passing**: The returned data expands each slot into a group of fields: `<slot>_name`, `<slot>_type`, `<slot>_amount`, and if applicable `<slot>_enchantments`, `<slot>_max_durability`, `<slot>_remaining_durability`, where `<slot>` ∈ `helmet`/`chestplate`/`leggings`/`boots`. Subsequent steps can reference them via `{step_xxx.helmet_name}`, `{step_xxx.boots_remaining_durability}`, etc. Empty slots do not write their corresponding fields.

---

#### get_player_potion_effects

**Function**: Get player potion effects
**Return Fields**: `effects` (effect list; each entry contains `type`/`amplifier`/`duration_seconds`), `effect_count` (number of effects)
**Multi-step Data Passing**: The returned data contains `effects` field (potion effect list, each effect contains `type`, `amplifier`, `duration_seconds` fields) and `effect_count` (number of effects). Subsequent steps can reference specific elements in the list via `{step_xxx.effects[0].type}`, etc.

---

#### get_player_target_block

**Function**: Get player target block
**Return Fields**: `block_type` (block type), `x`, `y`, `z` (block coordinates), `world` (world name); empty when aiming too far or at no block
**Multi-step Data Passing**: The returned data contains `block_type`, `x`, `y`, `z`, `world` fields. Subsequent steps can reference them via `{step_xxx.block_type}`, etc.

---

#### get_player_sneak_status

**Function**: Get player sneak status
**Return Fields**: `sneaking` (whether sneaking)

---

#### get_player_sprint_status

**Function**: Get player sprint status
**Return Fields**: `sprinting` (whether sprinting)

---

#### get_player_locale

**Function**: Get player client language
**Return Fields**: `locale` (language code)

---

#### get_player_display_name

**Function**: Get player display name
**Return Fields**: `display_name` (display name)

---

#### get_player_bed_spawn

**Function**: Get player bed spawn location
**Return Fields**: `x`, `y`, `z`, `yaw`, `pitch`, `world` (empty when no bed spawn is set)
**Multi-step Data Passing**: The returned data contains `x`, `y`, `z`, `yaw`, `pitch`, `world` fields. Subsequent steps can reference them via `{step_xxx.x}`, etc.

---

#### get_player_total_exp

**Function**: Get player total experience
**Return Fields**: `total_exp` (total experience)
**Multi-step Data Passing**: The returned data contains `total_exp` field. Subsequent steps can reference it via `{step_xxx.total_exp}`.

---

## 🌍 World-related APIs

### Time & Weather

#### get_world_time

**Function**: Get world time
**Return Fields**: `time_ticks` (current world ticks, 0-24000)
**Multi-step Data Passing**: The returned data contains `time_ticks` field (Long type, world ticks). Subsequent steps can reference it via `{step_xxx.time_ticks}`. WatchSkill polling condition watches can also use this field for numeric comparison (e.g. "watch the world time until 12000").

---

#### get_weather

**Function**: Get weather conditions
**Return Fields**: `has_storm` (whether stormy/raining), `is_thundering` (whether thundering)

---

### World Information

#### get_world_info

**Function**: Get world basic information
**Return Fields**: `name` (world name), `environment` (environment enum name, NORMAL/NETHER/THE_END/CUSTOM), `difficulty` (difficulty enum name, PEACEFUL/EASY/NORMAL/HARD)

---

#### get_world_seed

**Function**: Get world seed
**Return Fields**: `seed` (world seed, long)

---

#### get_world_spawn

**Function**: Get world spawn point
**Return Fields**: `x`, `y`, `z`, `yaw`, `pitch`, `world`

---

#### get_world_height_limit

**Function**: Get world height limit
**Return Fields**: `min_height` (min Y), `max_height` (max Y)

---

#### get_world_spawn_rules

**Function**: Get world spawn rules
**Return Fields**: `allow_monsters` (whether monsters can spawn), `allow_animals` (whether animals can spawn)

---

#### get_world_pvp

**Function**: Get world PVP setting
**Return Fields**: `pvp` (whether PVP is allowed)

---

#### get_world_biome

**Function**: Get world biome
**Return Fields**: `biome` (biome enum name, e.g. PLAINS/DESERT)
**Multi-step Data Passing**: The returned data contains `biome` field. Subsequent steps can reference it via `{step_xxx.biome}`.

---

#### get_world_temperature

**Function**: Get world temperature
**Return Fields**: `temperature` (temperature, 0-1)
**Multi-step Data Passing**: The returned data contains `temperature` field. Subsequent steps can reference it via `{step_xxx.temperature}`.

---

#### get_world_humidity

**Function**: Get world humidity
**Return Fields**: `humidity` (humidity, 0-1)
**Multi-step Data Passing**: The returned data contains `humidity` field. Subsequent steps can reference it via `{step_xxx.humidity}`.

---

#### get_world_sea_level

**Function**: Get world sea level
**Return Fields**: `sea_level` (sea level Y)

---

#### get_world_player_count

**Function**: Get world player count
**Return Fields**: `player_count` (player count in current world)

---

#### get_world_living_entities

**Function**: Get world living entities count
**Return Fields**: `living_entities` (living entity count)

---

#### get_world_entity_count

**Function**: Get world entity count
**Return Fields**: `entity_count` (total entity count)

---

#### get_world_clear_weather_duration

**Function**: Get clear weather duration
**Return Fields**: `clear_weather_duration` (remaining ticks)

---

#### get_world_thunder_duration

**Function**: Get thunder duration
**Return Fields**: `thunder_duration` (remaining ticks)

---

#### get_world_full_time

**Function**: Get world full time
**Return Fields**: `full_time` (total time ticks)
**Multi-step Data Passing**: The returned data contains `full_time` field. Subsequent steps can reference it via `{step_xxx.full_time}`.

---

#### get_world_game_time

**Function**: Get world game time
**Return Fields**: `game_time` (game time ticks)
**Multi-step Data Passing**: The returned data contains `game_time` field. Subsequent steps can reference it via `{step_xxx.game_time}`.

---

#### get_world_raids

**Function**: Get world raids
**Return Fields**: `raids` (number of ongoing raids)
**Multi-step Data Passing**: The returned data contains `raids` field (number of ongoing raids). Subsequent steps can reference it via `{step_xxx.raids}`.

---

## 🖥️ Server-related APIs

### Player Information

#### get_online_players

**Function**: Get online player count
**Return Fields**: `online_count` (online player count), `players` (all online player names, comma-separated string)

---

#### get_max_players

**Function**: Get max players
**Return Fields**: `max_players` (max player count)

---

### Version Information

#### get_server_version

**Function**: Get server version
**Return Fields**: `version` (server version), `bukkit_version` (Bukkit version)

---

#### get_server_motd

**Function**: Get server MOTD
**Return Fields**: `raw_result` (raw MOTD text with formatting codes; only suitable for direct display, not for multi-step task references)

---

### World List

#### get_server_worlds

**Function**: Get server worlds list
**Return Fields**: `world_count` (number of worlds)

---

### Server Settings

#### get_server_settings

**Function**: Get server settings
**Return Fields**: `allow_flight` (whether flight is allowed), `allow_nether` (whether nether is allowed), `allow_end` (whether the end is allowed)

## 🐛 Troubleshooting

- **API returns empty**: Usually the queried object doesn't exist (e.g. `get_player_open_container` with no container open); confirm the target player is online and the world is loaded.
- **"No permission" prompt**: Permissions are granted per skill — 5 nodes for the 5 skills (see the permission column in the main text's "3-7" section); grant via `/lp user <player> permission set kilacraft.api.player.status true`.
- **AI cannot recognize an API**: Check that the relevant `Bukkit*.yml` config file exists and is valid YAML, then run `/kila reload`; the old `apis.yml` is deprecated — no need to create or edit it.

> **Plugin Version**: 3.0.0+
> **Total Built-in Skills**: 20
> **Total API Actions**: 71 read-only queries (5 Bukkit query skills combined) + 8 (CMISkill) + 2 (BukkitFXSkill) + 8 (MarketQuerySkill, incl. `query_seller_items`) + 9 (MarketActionSkill) + 3 (UtilitySkill), etc.
> **Event Watch Types**: 11 (WatchSkill)
