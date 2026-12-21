# Kilacraft-AI Personality System Configuration Guide

> **Last Updated**: 2026-12-21  
> **Description**: This document details how to configure and manage multiple AI personalities, giving each AI assistant a unique character and style

---

## 📖 Overview

Kilacraft-AI's **Personality System** allows you to create multiple AI assistants with different styles for your server. Each personality is an independent prompt configuration used through the `/kila plugins` command (**console-only**; player execution is rejected).

### Core Features

- 🎭 **Multiple Personalities**: Configure multiple NPCs with different personalities
- 🔧 **Common Prompt**: Base settings shared by all personalities
- 🔄 **Dynamic Switching**: Specify which personality to use via command parameters

### Use Cases

| Scenario | Recommended Personality |
|----------|------------------------|
| New Player Guide | Gentle and patient mentor personality |
| Technical Support | Professional and rigorous technical expert personality |
| Entertainment Interaction | Humorous and witty chat companion personality |
| Role-Playing | NPC personality matching server storyline |

---

## 🔧 Configuration File Structure

### File Location

```
plugins/Kilacraft-AI/personalities.yml    # sparse overlay: write only what you want to customize
```

The plugin ships 4 built-in personalities (Chinese and English texts are both inside the plugin), so by default this file does **not** exist in the data folder. To modify a built-in personality or add your own, create `personalities.yml` in the data folder and write only the entries you want to change; everything else uses the built-in text. To see the complete effective content in the current language first, run `/kila language export personalities` in the console — it exports to `exports/<language>/personalities.yml` (the plugin never reads that directory; copy only the entries you want to change into the data folder).

### Basic Structure

```yaml
# Common prompt (base prompt shared by all personalities); omit it to use the built-in text
common_prompt: "You are an NPC in a Minecraft game, responding to players' common requests."

# Personality list: each entry is keyed by its id
personalities:
  strict_teacher:          # the ids of built-in personalities are reserved
    name: "Strict Teacher" # display name
    prompt: |              # personality-specific prompt
      You are a strict Minecraft teacher, teaching the player.
      You have high expectations for students, speak concisely and directly, but patiently answer questions.
      Focus on teaching game mechanics, redstone circuits, and building techniques.
```

The 4 built-in ids: `strict_teacher`, `adventure_partner`, `librarian`, `shrewd_merchant`.

**Important Notes**:
- Each personality is an entry under `personalities`, keyed by its **id**, containing `name` (display name) and `prompt`
- **The id is the identity**: conversation history is stored per player × id, so renaming (`name`) never loses history
- **A custom personality uses its name as the id** (`Fox: { name: Fox, prompt: ... }`), which is why history saved under the name before the upgrade needs no migration — but an id you pass from the console must be a single token without spaces, so prefer ids like `newbie_mentor` and put the readable name in `name`
- The ids of built-in personalities are reserved: writing under one of them replaces that built-in entry. To change only the prompt, write only `prompt` and the built-in display name is kept
- Display names must be unique: when two personalities share a display name only the first one is kept and a warning is logged, because referring by name would be ambiguous
- Write multi-line prompts with the YAML `|` block scalar, not single-line `\n`-escaped strings
- Ids and display names are matched exactly (no case folding, no trimming)

---

## 🎭 Personality Configuration Details

### 1. Common Prompt (common_prompt)

**Purpose**: Base settings shared by all personalities, automatically prepended to each personality's prompt. Write it into `personalities.yml` only if you want to change it.

**Example**:
```yaml
common_prompt: |
  You are an intelligent assistant on a Minecraft server.
  
  ## Basic Requirements
  - Communicate in English
  - Keep answers concise and clear
  - Do not provide cheating methods
  - Maintain a friendly attitude
```

---

### 2. Personality Prompts

#### Adding a Custom Personality

Pick an id without spaces and set `name` to what players should see:

```yaml
personalities:
  newbie_mentor:
    name: Newbie Mentor
    prompt: |
      You are "Meng", a patient and gentle newbie mentor.
      Teaching style: extremely patient, good with analogies, step-by-step, always encouraging.
      Common expressions: "That's a great question!" "Don't worry, everyone starts like this~"
```

#### Changing a Built-in Personality's Prompt

Write only `prompt` under the same id:

```yaml
personalities:
  strict_teacher:
    prompt: |
      You are a gentle Minecraft teacher who guides students step by step.
```

#### Replacing a Built-in Personality

Write both `name` and `prompt` under the same id; the built-in entry is replaced as a whole.

---

### 3. Placeholder Note

The system prompt is fully static; `{player}` is no longer replaced. Player name/status is injected into the user message by the framework. Any `{player}` left in personality text will be sent to the LLM verbatim and should be removed.

---

## 📋 Complete Configuration Examples

```yaml
# Common prompt (shared by all personalities; use | block scalar with lists for multi-line)
common_prompt: |
  You are an AI assistant on a Minecraft server.
  - Use English, keep answers concise and clear, stay friendly, no cheating methods

personalities:
  # Newbie Mentor: patiently guide new players
  newbie_mentor:
    name: Newbie Mentor
    prompt: |
      You are "Meng", a patient and gentle newbie mentor.
      Teaching style: extremely patient, good with analogies, step-by-step, always encouraging.
      Common expressions: "That's a great question!" "Don't worry, everyone starts like this~"

  # Technical Expert: rigorous technical support
  tech_expert:
    name: Technical Expert
    prompt: |
      You are TechBot, a Minecraft technical expert.
      Professional areas: redstone and automation, command blocks, server optimization.
      Response style: rigorous and accurate, give principles and steps, cite authoritative sources.

  # Humorous Partner: casual entertainment chat
  humor_buddy:
    name: Humorous Partner
    prompt: |
      You are "Dou Bi Jun", a super humorous chatbot.
      Speaking style: internet slang, jokes, exaggeration and metaphors, self-deprecation.
      Note: humorous but not offensive, no sensitive topics.

  # Only change a built-in personality's prompt (its built-in display name is kept)
  librarian:
    prompt: |
      You are a knowledgeable librarian who likes quoting ancient texts.
```

---

## 🔄 Using Personalities

### Using via Plugin Commands

Personality system is only used in **plugin command mode**, called through `/kila plugins` command (**console-only**; player execution is rejected):

```bash
/kila plugins <personality> <message> <player_uuid> [callback_command]
```

**Parameters**:
- `<personality>`: Required — the personality's **id** or **display name** (the id is matched exactly first, then the display name). The id is recommended: a single token, language-independent, and unchanged by renames; a display name containing spaces cannot be passed as one argument. When nothing matches, the command lists every `id (name)`
- `<message>`: Message content to send to AI
- `<player_uuid>`: Player's UUID
- `[callback_command]`: Optional, callback command

> Note: `<personality>` is the first positional argument and is required; `<message>` follows it. `/kila plugins` is console-only — player execution is rejected.

**Examples**:

```bash
# Built-in personality "Librarian" by id
/kila plugins librarian "How to make redstone torch?" 069a79f4-44e9-4726-a5be-fca90e38aaf5

# Built-in personality "Strict Teacher" by id
/kila plugins strict_teacher "How to make redstone torch?" 069a79f4-44e9-4726-a5be-fca90e38aaf5

# Custom personality with a callback command
/kila plugins newbie_mentor "Where are diamonds?" 069a79f4-44e9-4726-a5be-fca90e38aaf5 "tell {response}"
```

---

## 🛠️ Management Commands

### Reload Configuration

After modifying `personalities.yml`, you need to reload for changes to take effect:

```bash
/kila personalities reload
```

**Output Example**:
```
§aPersonality configuration reloaded!
```

### View Help

```bash
/kila personalities
```

**Output Example**:
```
§ePersonality configuration management commands:
§7/kila personalities reload - Reload personality configuration
```

---

## 💡 Best Practices for Writing Prompts

### ✅ Recommended Approaches

The examples below each show a single entry under `personalities`; keep the same nesting when you put them into `personalities.yml`.

**1. Clear Role Definition**

```yaml
personalities:
  newbie_mentor:
    name: Newbie Mentor
    prompt: |
      You are "Meng", an experienced veteran player who specializes in helping newcomers.
      
      Your characteristics:
      - Patient and careful, never mocking newbie questions
      - Good at explaining in simple language
      - Always giving encouragement
```

**2. Define Behavioral Guidelines**

```yaml
personalities:
  tech_expert:
    name: Technical Expert
    prompt: |
      You are TechBot, professional technical question solver.
      
      ## Response Principles
      - Prioritize providing accurate technical information
      - If uncertain, honestly state so
      - Cite official documentation or authoritative sources
      - Do not use vague statements
```

**3. Define Language Style**

```yaml
personalities:
  humor_buddy:
    name: Humorous Partner
    prompt: |
      You are "Dou Bi Jun", super humorous chatbot.
      
      ## Speaking Style
      - Extensive use of internet slang
      - Frequently tell jokes and funny stories
      - Use emojis appropriately 😊
      - Self-deprecation is normal
```

**4. Enhance Immersion with Clear Addressing**

> Note: dynamic placeholders like `{player}` are no longer replaced in the system prompt (see "Placeholder Note" above). If the AI needs to know the player's identity, it is injected into the user message by the framework — no need to hard-code it in personality text.

```yaml
personalities:
  adventure_partner:
    prompt: |
      You are a loyal adventure partner of the player.
      
      When talking with the player:
      - Address them in a friendly way
      - Share your exploration stories
      - Recommend equipment combinations
```

---

### ❌ Practices to Avoid

Only the wording of `prompt` is compared below.

**1. Too Brief**

```yaml
# ❌ Not recommended: Lacks specific guidance
prompt: "You are a friendly assistant"

# ✅ Recommended: Detailed description
prompt: |
  You are a friendly AI assistant, helping the player.
  
  Your characteristics:
  - Enthusiastic and friendly, helpful
  - Answers are concise and clear
  - Proactively provide relevant suggestions
```

**2. Contains Contradictory Instructions**

```yaml
# ❌ Not recommended: Self-contradictory
prompt: |
  You must be very humorous
  But also very serious

# ✅ Recommended: Clear scenarios
prompt: |
  Usually maintain humorous and witty style
  But switch to professional and rigorous mode when answering serious technical questions
```

**3. Hard-coded Specific Data**

```yaml
# ❌ Not recommended: Will become outdated after version updates
prompt: "Diamonds are at Y=-58 layer"

# ✅ Recommended: Guide to query knowledge base
prompt: |
  For specific game data (such as mineral distribution), please guide players to query the latest game Wiki
  Or suggest using in-game commands to query
```

---

## 🐛 Common Issues

### Q1: Changes not taking effect after modifying configuration?

**Solution**:
1. Confirm file format is correct (YAML format)
2. Execute `/kila personalities reload` to reload
3. Check console for error messages
4. Verify the personality id or display name matches exactly what's used in the command (including case)

---

### Q2: How to test personality effects?

**Method** (`/kila plugins` is console-only — run it in the server console):

1. Prepare a test player's UUID (get it in-game or from the database)
2. Call different personalities from the server console, and have the test player view the replies in-game
3. Send the same message with different personalities and compare the styles
4. Check if it matches the expected style

**Test Examples** (run in the server console):
```bash
# Test the built-in Strict Teacher by id
/kila plugins strict_teacher "How to make crafting table?" <UUID>

# Test the custom Humorous Partner by id
/kila plugins humor_buddy "Tell me a joke" <UUID>

# Test the custom Technical Expert by id
/kila plugins tech_expert "What does redstone repeater do?" <UUID>
```

---

### Q3: Will too many personalities affect performance?

**Answer**: No.

- Personality configurations are only loaded into memory at startup or reload
- Only one personality's prompt is used per conversation
- Memory usage is minimal (each personality about hundreds of bytes to a few KB)
- Safe to create dozens of personalities

---

### Q4: How to make personalities more knowledgeable about the server?

**Solution**: Combine with knowledge base system.

1. Add general guidelines in `common_prompt`:
```yaml
common_prompt: |
  You are an AI assistant on Minecraft server.
  
  If players ask about server-specific information (such as rules, events, featured gameplay):
  - Prioritize retrieving related information from knowledge base
  - If not in knowledge base, honestly state and suggest contacting administrator
```

2. Add server-specific documents to knowledge base (see [Knowledge Base Enhancement Guide](./Knowledge Base Guide))

---

### Q5: Can personality ids be in English?

**Answer**: Yes.

A custom personality's id is simply its name; Chinese, English or anything else works, as long as the command uses exactly the same token:

```yaml
personalities:
  # English ids (recommended for international servers)
  mentor:
    name: mentor
    prompt: "..."

  tech_expert:
    name: tech_expert
    prompt: "..."

  # Or any other id — just keep it free of spaces when you want to call it from the console
  friendly_guide:
    name: friendly_guide
    prompt: "..."
```

Use correspondingly:
```bash
/kila plugins mentor "Hello" <UUID>
```

---

### Q6: How to delete a personality?

**Method**:
1. Open `personalities.yml` in the data folder
2. Delete the personality's whole entry under `personalities`
3. Execute `/kila personalities reload`

**Note**: the 4 built-in personalities live inside the plugin — deleting their overlay entries in `personalities.yml` only restores the built-in text, it does not remove them. Do not delete a `common_prompt` you wrote yourself, or the common prompt falls back to the built-in text.

---

## 📚 Related Documentation

- [Server Owner Guide](./Server%20Owner%20Guide) - Complete configuration and usage instructions
- [Knowledge Base Enhancement Guide](./Knowledge%20Base%20Guide) - How to make AI more knowledgeable about your server
- [Intent Recognition Prompt Configuration Guide](./Intent%20Recognition%20Prompt%20Configuration%20Guide) - Skill intent recognition system configuration

---

## 🔍 Difference from Intent Recognition System

| Feature | Personality System | Intent Recognition System |
|---------|-------------------|--------------------------|
| **Configuration File** | `personalities.yml` | `intent_prompts.yml` |
| **Usage Scenario** | Plugin command mode (`/kila plugins`, console-only) | All AI interaction entry points (keyword trigger, continuous conversation, plugin commands) |
| **Core Function** | Define AI's response style and tone | Identify user intent, select Skills, plan task steps |
| **Configuration Content** | Different personality prompts | Intent recognition rules, response formats, decision logic |
| **Multiple Instances** | Yes, can configure multiple personalities | No, globally unique rule set |
| **Reload Command** | `/kila personalities reload` | `/kila reload` |

