# Kilacraft-AI Plugin Command Mode Detailed Guide

> **Last Updated**: 2026-08-16  
> **Description**: This document details how third-party plugins can interact with Kilacraft-AI through plugin command mode

---

## 📋 Table of Contents

- [Overview](#overview)
- [Core Concepts](#core-concepts)
- [Command Format and Parameters](#command-format-and-parameters)
- [Callback Mechanism Details](#callback-mechanism-details)
- [Native MythicMobs Placeholder Integration](#native-mythicmobs-placeholder-integration)
- [Callback Method Optimization Best Practices](#callback-method-optimization-best-practices)
- [Complete Integration Examples](#complete-integration-examples)
- [Personality System Configuration](#personality-system-configuration)
- [History Isolation Mechanism](#history-isolation-mechanism)
- [FAQ](#faq)

---

## Overview

Plugin command mode is a dedicated interface designed by Kilacraft-AI for **third-party plugin integration**, allowing other plugins to call AI with specified personalities through the console.

**Core Design Philosophy:**
> Plugin command mode is not a command for server owners to execute manually, but an **API interface for third-party plugins to call in code or configuration**.

**Main Application Scenarios:**
- 🤖 **NPC Intelligent Dialogue**: Give MythicMobs NPCs different personalities for natural player interaction
- 🎮 **Custom Interaction**: Dynamically generate AI responses that fit character settings based on plugin logic
- 🔗 **Callback Command Integration**: Automatically execute specified commands after AI completion, seamlessly embedding into third-party plugins

---

## Core Concepts

### Three Interaction Modes Comparison

| Mode | Trigger Method | Agent Capability | Knowledge Base Retrieval | Callback Mechanism | Typical Scenario |
|------|---------------|------------------|-------------------------|-------------------|------------------|
| **ChatListener** | `@ai` keyword / continuous chat | ✅ Enabled | ✅ Smart injection | ❌ Not needed | Player active interaction |
| **KilacraftCommand** | in-game `/kila <message>` | ✅ Enabled | ✅ Smart injection | ❌ Not needed | Server owner/admin queries |
| **Plugin Command** | `/kila plugins ...` | ❌ Disabled | ✅ Normal retrieval | ✅ Recommended (or poll/placeholder retrieval) | Third-party plugin integration |

> The console cannot initiate AI dialogue (the console AI chat entry has been removed); `/kila plugins` is the AI-call entry point available to the console (management commands such as `reload`/`doctor`/`about` are also available from the console).

### Why Doesn't Plugin Command Mode Enable Agent Capability?

1. **Callback mechanism requires pure text output**
   ```java
   executeCallback(callbackCommand, fullResponse);
   //                          ^^^^^^^^^^^^
   //                          Must be String type!
   ```
   - Agent path may return structured data (Map, List, etc.)
   - Cannot guarantee final result is serializable pure text
   - Callback commands need clear text content as parameters

2. **Different responsibility positioning**
   - ChatListener/KilacraftCommand: "Help me do something" (task execution)
   - Plugin command: "Give me a piece of AI-generated text" (content creation)

3. **Performance considerations**
   - Plugin commands may be called frequently (e.g., MythicMobs placeholders)
   - Avoid unnecessary intent recognition overhead (about 2-5 seconds)
   - Direct normal AI calls are faster (about 1-3 seconds)

4. **Semantic clarity**
   - `/kila plugins librarian Hello UUID` = "Answer 'hello' with the Librarian personality"
   - Not "Help me execute certain tasks"

---

## Command Format and Parameters

### Basic Format

```
/kila plugins <personality> <message_content> <player_uuid> [callback_command...]
```

### Parameter Details

| Parameter | Type | Required | Description |
|-----------|------|----------|-------------|
| `<personality>` | String | ✅ | The personality's **id** or **display name** (the id is matched exactly first, then the display name). The id is recommended — a single token, language-independent, unchanged by renames; a display name containing spaces cannot be passed as one argument. Built-in ids: `strict_teacher` / `adventure_partner` / `librarian` / `shrewd_merchant` |
| `<message_content>` | String | ✅ | Message to send to AI (**must be a single word**; wrap multi-word phrases in double quotes, e.g. `"What are the server rules"`) |
| `<player_uuid>` | UUID | ✅ | Target player's UUID (standard format) |
| `[callback_command...]` | String | ❌ | Command to auto-execute after AI completion (supports `{response}` placeholder) |

### Important Features

- 🔒 **Console execution only**: Players cannot use this command directly (prevents abuse)
- 🌐 **Independent history records**: Each `UUID_personality` combination has independent history, non-interfering
- ⏱️ **Dedicated cooldown**: Uses `plugins_cooldown_seconds` configuration (default 3 seconds)
- 🌍 **World restriction check**: If target player is online, checks if in prohibited worlds
- 💬 **Callback command support**: Auto-executes specified command after AI completion, `{response}` replaced with actual reply

---

## Callback Mechanism Details

### Callback Workflow

```
Third-party plugin triggers event
    ↓
Execute console command: /kila plugins <personality> <question> <playerUUID> [callback_command]
    ↓
Kilacraft-AI generates response with specified personality (async, 2-5 seconds)
    ↓
Auto-execute callback command after AI completion (as console)
    ↓
Your plugin receives callback command, processes AI response
    ↓
Cache immediately deleted (one-time consumption)
```

### Callback Command Format

**Callback command with placeholder:**
```
myplugin handle_ai {response} player_name
```

**Automatically replaced during execution:**
```
myplugin handle_ai "Hehe~ Server rules are simple! ✨..." player_name
```

### Callback Command Parsing Considerations

If your callback command parameters contain spaces, parse correctly:

```java
@Override
public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
    if (!command.getName().equalsIgnoreCase("myplugin")) {
        return false;
    }
    
    if (args.length == 0 || !args[0].equals("handle_ai")) {
        return false;
    }
    
    // Last parameter is player name
    String playerName = args[args.length - 1];
    
    // All middle parameters are AI response (merge)
    StringBuilder responseBuilder = new StringBuilder();
    for (int i = 1; i < args.length - 1; i++) {
        if (i > 1) responseBuilder.append(" ");
        responseBuilder.append(args[i]);
    }
    String aiResponse = responseBuilder.toString();
    
    // Get player and display message
    Player player = Bukkit.getPlayer(playerName);
    if (player != null && player.isOnline()) {
        player.sendMessage("§e[NPC Fox] §f" + aiResponse);
    }
    
    return true;
}
```

---

## Native MythicMobs Placeholder Integration (No Callback)

When the server has MythicMobs installed and runs on JDK ≥ 21, Kilacraft-AI automatically registers the native MythicMobs placeholder `ai.answer` (implementation class `compat/mythicmobs/placeholders/all/AIAnswerPlaceholder.java`), letting MythicMobs skills receive the AI reply **without a callback command**.

**Placeholder format**: `<caster.ai.answer{type=personality}>`

- `type` is the personality's **id** or **display name** (resolved exactly like `/kila plugins`; must be pre-configured). The id is recommended. Dynamic placeholders are supported: `<caster.ai.answer{type=<skill.puppet>}>`
- Under the hood it resolves `type` to the personality id and calls `ConversationManager.pollLatestAIResponse(playerUUID, id)` — **read-and-delete** (one-time consumption), sharing the same latest-reply cache (keyed by `UUID_id`) as callback commands
- Returns `UNDEFINED` while the AI has not finished generating a reply; the skill must handle waiting/retry itself

**MythicMobs skill example**:

```yaml
fox_npc_skill:
  Skills:
  - cmd{c="kilacraft plugins Fox \"What are the server rules\" <caster.uuid>"} @self
  - delay 60
  - message{m="<caster.ai.answer{type=Fox}>"} @self
```

> Multi-word messages in `cmd` are wrapped in double quotes; the placeholder reads the reply written by commands without callbacks (commands with callbacks delete the cache after the callback finishes — both share the same data and are mutually exclusive).

---

## Callback Method Optimization Best Practices

Callback commands run on the **main thread** as console. If the handler runs time-consuming operations directly, it blocks the main thread and causes server lag. **Correct pattern: parse parameters quickly and return `true` immediately, put time-consuming logic in an async thread, and switch back to the main thread for Bukkit API operations (such as sending messages).**

**Key Points:**
- ✅ Return `true` immediately: Kilacraft-AI has timeout protection for main-thread callback execution (`plugin_command.callback_timeout_seconds` in `config.yml`, default 3 seconds); commands exceeding 3 seconds are forcibly interrupted with a warning log — this is expected behavior
- ✅ The timeout interruption only affects the main-thread command; already-started async tasks are not interrupted
- ❌ Don't run time-consuming operations on the main thread (`Thread.sleep`, database queries, external API calls, etc.) — it blocks the main thread and causes server lag
- ❌ Don't rely on the timeout interruption to manage async tasks — ensure async tasks can finish on their own
- ⚠️ Async threads cannot call Bukkit APIs directly (such as sending messages) — switch back to the main thread

### Complete Async Processing Example

```java
@Override
public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
    if (!command.getName().equalsIgnoreCase("myplugin") || args.length == 0) {
        return false;
    }
    
    if (args[0].equals("handle_ai")) {
        // 1. Quickly parse parameters (on main thread)
        String playerName = args[args.length - 1];
        StringBuilder responseBuilder = new StringBuilder();
        for (int i = 1; i < args.length - 1; i++) {
            if (i > 1) responseBuilder.append(" ");
            responseBuilder.append(args[i]);
        }
        String aiResponse = responseBuilder.toString();
        
        // 2. Return immediately, don't block main thread
        Bukkit.getScheduler().runTaskAsynchronously(this, () -> {
            try {
                // 3. Execute time-consuming operations asynchronously
                // Example: Query database for extra player info
                String extraInfo = queryDatabase(playerName);
                
                // Example: Call external API
                String translated = callTranslationAPI(aiResponse);
                
                // 4. Prepare final message
                String finalMessage = String.format("§e[NPC Fox] §f%s\n§7Extra Info: %s", 
                    translated, extraInfo);
                
                // 5. Switch back to main thread to send message
                Bukkit.getScheduler().runTask(this, () -> {
                    Player player = Bukkit.getPlayer(playerName);
                    if (player != null && player.isOnline()) {
                        player.sendMessage(finalMessage);
                        
                        // Can play sound effects, particle effects, etc.
                        player.playSound(player.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1.0f, 1.0f);
                    }
                });
                
            } catch (Exception e) {
                // 6. Exception handling (in async thread)
                getLogger().severe("Error processing AI response: " + e.getMessage());
                e.printStackTrace();
                
                // Notify player of error (switch back to main thread)
                Bukkit.getScheduler().runTask(this, () -> {
                    Player player = Bukkit.getPlayer(playerName);
                    if (player != null && player.isOnline()) {
                        player.sendMessage("§cSorry, an error occurred while processing your request. Please try again later.");
                    }
                });
            }
        });
        
        // 7. Return true immediately
        return true;
    }
    
    return false;
}

// Simulate database query
private String queryDatabase(String playerName) {
    // Time-consuming operation here, executed in async thread
    try {
        Thread.sleep(1000);  // Simulate database query
        return "Player Level: 50";
    } catch (InterruptedException e) {
        return "Unknown";
    }
}

// Simulate API call
private String callTranslationAPI(String text) {
    // Time-consuming operation here, executed in async thread
    try {
        Thread.sleep(500);  // Simulate API call
        return text;  // Should actually call translation API
    } catch (InterruptedException e) {
        return text;
    }
}
```

---

## Complete Integration Examples

### Scenario: MythicMobs NPC Intelligent Dialogue

Assume you want to develop a plugin allowing players to ask about server rules through NPCs.

#### Step 1: Define Personalities (`personalities.yml`)

Define personalities per the example in the "Personality System Configuration" section below (this scenario uses the `Fox` personality).

> **Personality prompts must be purely static**: dynamic placeholders like `{player}` are no longer replaced in the system prompt (the system prompt is fully static to maximize provider prefix-cache hit rate). Player names, real-time status, and other dynamic information are injected into the user message by the framework. A literal `{player}` left in the personality text will be sent to the LLM unreplaced.

#### Step 2: Call in Your Plugin

**Method A: Java Code Call (Recommended for Java plugins)**

```java
@EventHandler
public void onNPCInteract(PlayerInteractEntityEvent event) {
    Player player = event.getPlayer();
    Entity npc = event.getRightClicked();
    
    // Check if it's a specific NPC
    if (npc.getCustomName() != null && npc.getCustomName().equals("Fox NPC")) {
        // Build callback command
        String callbackCommand = String.format(
            "myplugin handle_ai %s %s", 
            "{response}",  // Placeholder, will be replaced with actual response
            player.getName()
        );
        
        // Call Kilacraft-AI plugin command (wrap multi-word messages in double quotes)
        Bukkit.dispatchCommand(Bukkit.getConsoleSender(), String.format(
            "kilacraft plugins Fox \"What are the server rules\" %s %s",
            player.getUniqueId().toString(),
            callbackCommand
        ));
        
        player.sendMessage("§eFox is thinking...");
    }
}
```

**Method B: Configuration File Call (Recommended for config-driven plugins like MythicMobs)**

```yaml
# MythicMobs skill configuration example
fox_npc_skill:
  Skills:
  - cmd{c="kilacraft plugins Fox \"What are the server rules\" <caster.uuid> myplugin handle_ai {response} <caster.name>"} @self
```

> 💡 **Tip**: Method B suits plugins supporting command execution in configuration (like MythicMobs, Skript, etc.), no Java coding required.

#### Step 3: Implement Callback Command Handler

Refer to complete example in "Callback Method Optimization Best Practices" section above.

#### Step 4: Register Command in plugin.yml

```yaml
commands:
  myplugin:
    description: MyPlugin main command
    usage: /<command>
```

### Actual Effect Demonstration

```
Player right-clicks "Fox NPC"
    ↓
Console executes: /kila plugins Fox "What are the server rules" xxx-uuid myplugin handle_ai {response} player_name
    ↓
AI generates response (async, about 2-5 seconds)
    ↓
After AI completion, auto-execute: /myplugin handle_ai "Hehe~ Server rules are simple! ✨..." player_name
    ↓
Your plugin receives command and displays:
[NPC Fox] Hehe~ Server rules are simple! ✨
    1. No cheating or hacking, fox will catch you! 🦊
    2. Be friendly, no cursing~
    ...
```

---

## Personality System Configuration

### Configuration File Location

`plugins/Kilacraft-AI/personalities.yml` (a sparse overlay: write only the entries you want to customize; everything else comes from the 4 built-in personalities)

### Configuration Example

```yaml
# Common prompt (shared by all personalities)
common_prompt: "You are an NPC on a Minecraft server, conversing with the player."

personalities:
  # Custom personality: its name is its id
  Fox:
    name: Fox
    prompt: |
      You are a clever fox NPC who speaks playfully and cutely.
      Like to end sentences with "~", often use emojis.
      Well-versed in server rules, answer player questions in interesting ways.

  # Change a built-in personality's prompt (its id is reserved; the built-in display name is kept)
  strict_teacher:
    prompt: |
      You are a strict Minecraft teacher with high standards for students.
      Speak concisely and directly, but patiently answer questions.
      Focus on teaching game mechanics, redstone circuits, and building techniques.
```

### Reload Personality Configuration

```
/kila personalities reload
```

### Personality Matching Rules

- The `<personality>` argument matches the id exactly first, then the display name; case-sensitive
- In MythicMobs skills prefer the id (e.g. `type=librarian`): a single token, language-independent, unchanged by renames
- Dynamic personality creation not supported, must pre-configure; when nothing matches, the command lists every `id (name)`

---

## History Isolation Mechanism

### Isolation Rules

Each `UUID_personality` combination has independent history:

```
Player A + Fox personality → Independent History 1
Player A + Strict Teacher personality → Independent History 2
Player B + Fox personality → Independent History 3
```

### Advantages

1. **Personality consistency**: When same player talks with different personalities, contexts don't mix
2. **Privacy protection**: Different players' conversation histories completely isolated
3. **Flexible switching**: Players can switch personalities anytime without affecting other conversations

### Configuration

History count configured in `config.yml`:

```yaml
settings:
  max_history: 10  # Each UUID_personality combination saves up to 10 rounds of conversation
```

### Session Management

```
/kila session list [page]
/kila session new
/kila session switch <index>
/kila session show <index> [page] [-f]
```

Conversations are organized into sessions: `new` starts a fresh session (the old "clear" intent, but history is preserved in the session list and can be switched back to); `switch` loads context from the selected session; `show` read-only views a past session. Permission `kilacraft.session.use` (all players by default).

### Q1: How to retrieve the AI reply from commands without callbacks?

**A:** Commands without callbacks write the AI reply into the `ConversationManager` latest-reply cache (keyed by `UUID_id`), with two official retrieval paths:

- **Java plugins**: call `KilacraftAI.getInstance().getConversationManager().pollLatestAIResponse(playerUUID, personalityId)` to poll. The second argument is the personality **id** (the cache is keyed by id; a custom personality's id is its name, a built-in one is a fixed id such as `strict_teacher`) — if you only have a display name, resolve it first with `KilacraftAI.getInstance().getPersonalitiesConfigManager().resolveId(name)`. This method is **read-and-delete** (one-time consumption); if never read, the cache entry stays in memory.
- **Native MythicMobs placeholder**: when MythicMobs is installed (JDK ≥ 21), the plugin automatically registers `<caster.ai.answer{type=personality}>` (`type` accepts the id or the display name), usable without a callback command; it returns `UNDEFINED` while the AI has not replied. See the "Native MythicMobs Placeholder Integration" section.

**Recommended practice:** Callback commands remain the simplest and preferred integration method; MythicMobs scenarios can use the native placeholder; pure polling suits only plugins with their own scheduling, and remember to consume the cache promptly.

### Q2: What if callback command execution times out?

**A:** If you see this log:
```
[WARN] Callback command execution timeout (3s), forcibly interrupted. Command: myplugin handle_ai ...
```

This means:
- ✅ Main thread command execution was interrupted (normal behavior)
- ⚠️ If your plugin uses async processing, async tasks still running
- 💡 This is not an error, expected behavior

**Solutions:**
1. Ensure callback command handler returns immediately (refer to best practices above)
2. Put time-consuming operations in async thread
3. If need to adjust timeout, modify `config.yml`:
   ```yaml
   plugin_command:
     callback_timeout_seconds: 5  # Increase to 5 seconds
   ```

### Q3: How to debug plugin command mode?

**A:** Enable debug mode:
```yaml
# config.yml
settings:
  debug_mode: true
```

Console outputs detailed execution logs including:
- Command received
- Personality loaded
- AI request sent
- Callback command executed

### Q4: Does it support offline players?

**A:** 
- ✅ **Supported**: UUID corresponding player can be offline
- ⚠️ **Limitation**: If player offline, cannot send messages
- 💡 **Suggestion**: Check player online status in callback handler

```java
Player player = Bukkit.getPlayer(playerName);
if (player != null && player.isOnline()) {
    player.sendMessage(aiResponse);
} else {
    // Player offline, can save message to database, send when online
    saveOfflineMessage(playerName, aiResponse);
}
```

### Q5: How to test plugin command mode?

**A:** Can manually test in console:

```
# Test basic functionality (built-in personality by id)
/kila plugins librarian Hello 069a79f4-44e9-4726-a5be-fca90e38aaf5 myplugin test_callback {response}

# Test a custom personality (wrap multi-word messages in double quotes)
/kila plugins Fox "What are the server rules" 069a79f4-44e9-4726-a5be-fca90e38aaf5 myplugin handle_ai {response} player_name
```

---

## Related Documentation

- [Server Owner Guide - Plugin Command Mode Introduction](./Server%20Owner%20Guide#4-plugin-command-mode--personality-system-advanced-features)
- [Personality System Configuration Guide](./Personality%20System%20Guide)
- [Skill SPI Integration Guide](./Skill%20SPI%20Integration%20Guide)
- [System Architecture Details](./System%20Architecture%20Details)

