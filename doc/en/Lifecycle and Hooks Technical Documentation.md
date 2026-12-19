# Kilacraft-AI Lifecycle and Hooks Technical Documentation

> **Last Updated**: 2026-08-16
> **Description**: Full lifecycle of a single AI request in Kilacraft-AI and the three-layer hook system built on lifecycle events — for maintainers, AI coding agents, and third-party Bukkit plugin developers.

---

## 1. Full Lifecycle of a Single AI Request

Code baseline: the `skills/framework/lifecycle/` package + `service/lifecycle/` (RequestLifecycleManager / RequestTraceCollector / CommittedActionCache), implemented 2026-08-11, enhanced 2026-08-12 (trace persistence), enhanced 2026-08-15 (STAGE_PUSH process segments), enhanced 2026-08-16 (external event publishing: LifecycleEventPublisher + public Bukkit events).

### 1.1 Sequence Diagram (ReAct-Batch Architecture)

```
Player message arrives (Mod USER_INPUT / chat / command / /kila run)
  │
  ├─ Entry layer: cooldown check → lifecycle.tryBegin (serial mutex + generation number)
  │   tryBegin failure → reject (Mod = REJECTED packet / chat = native message)
  │
  ▼ fireRequestBegin ─────────────────────────────────────────────
【Stage 0 · Request start】
  │   LLM: none | Mod: USER_ECHO (REJECTED when tryBegin fails)
  │
  ▼ fireRecognitionStart ─────────────────────────────────────────
【Stage 1 · Resume shortcut】（only when PendingResumeManager has an active slot）
  │   classifyPendingResponse [LLM: PENDING_RESUME, JSON, non-streaming]
  │   hit → handlePendingAction; miss → stage 2
  │
【Stage 2 · Two-phase intent recognition】recognizeIntent
  │   Phase 1 [LLM: INTENT_PHASE1, JSON{skill_names}, non-streaming]
  │   Phase 2 [LLM: INTENT_PHASE2, JSON TaskPlan, KB enabled]
  │
  ▼ fireRecognitionComplete ──────────────────────────────────────
【Stage 3 · Dispatch】dispatchIntentResult
  │   valid → handleTaskPlan; !valid → handleNormalAIRequest (stage 7)
  │
  ▼ fireExecutionStart ───────────────────────────────────────────
【Stage 4 · Skill execution】（PAE open loop maxRounds≤1 / ReAct closed loop maxRounds≥2）
  │
  │   ┌─ PAE open loop: TaskExecutor.executeSteps (serial, per step)
  │   │   per step: fireStepStart → SkillManager.executeSkill → fireStepComplete
  │   │
  │   └─ ReAct closed loop: BatchReActLoop.executeRound (recursive, per round)
  │       per round: executeSteps → verdict → four-state branch
  │       ├─ fireVerdictStart → verdict [LLM: VERDICT, JSON] → fireVerdictComplete
  │       ├─ DONE → outputTaskResult (stage 6)
  │       ├─ RETRY → buildRetryPlan → next round
  │       ├─ fireReplan → recognizeIntentWithRetry → next round
  │       └─ FALLBACK → handleNormalAIRequest (stage 7)
  │
  ▼ fireResponseStart ────────────────────────────────────────────
【Stage 6 · Secondary analysis】/ 【Stage 7 · Normal AI chat】
  │   Secondary analysis [LLM: SECONDARY_ANALYSIS, natural language, streaming optional, reasoning optional]
  │   Normal chat [LLM: NORMAL_CHAT, natural language, streaming optional, reasoning optional]
  │   reasoning pushed live via fireReasoningChunk (staged by cacheCallType)
  │
  ▼ fireResponseComplete → saveToHistory ─────────────────────────
【Stage 8 · Output】AIResponsePipeline → Mod channel / chat channel
  │
  ▼ fireRequestEnd ───────────────────────────────────────────────
【Stage 9 · Terminal state】endRequest (lifecycle.end releases the mutex)
  │
  ▼ fireLlmCallStart/fireLlmCallComplete ─────────────────────────
  LLM-call-level hooks span stages 1-7 (each processRequestWithCustomSystemPrompt call)
```

### 1.2 LLM Call Matrix

| Stage | cacheCallType | Output form | Streaming | reasoning | Budgeted |
|------|--------------|---------|------|-----------|--------|
| Phase 1 | INTENT_PHASE1 | JSON `{skill_names}` | No | Optional | No |
| Phase 2 | INTENT_PHASE2 | JSON TaskPlan | No | Optional | No |
| Resume classification | PENDING_RESUME | JSON `{pending_action}` | No | Optional | No |
| Verdict | VERDICT | JSON `{mode,committed,reruns}` | No | Optional | Yes |
| Secondary analysis | SECONDARY_ANALYSIS | Natural language | Optional | Optional | Yes |
| Normal chat | NORMAL_CHAT | Natural language | Optional | Optional | Yes |

> **Reasoning gate**: all LLM calls enable reasoning uniformly when configured (`GenericLLMProvider.isThinkingEnabled`).
> Gate conditions: server master switch `llm.deep_thinking_enabled` AND Mod ready AND per-player switch.
> There is no stage whitelist (intent recognition / verdict may also enable reasoning).

### 1.3 Serial Mutex and Cancellation

**Single mutex source**: `RequestLifecycleManager.tryBegin(playerId)` — shared by all entry points (Mod/chat/command/run).
- In-flight rejection (no queueing): tryBegin returns `OptionalLong.empty()`
- On success returns the generation number: monotonically increasing, passed through the whole chain

**Cancellation**: `RequestLifecycleManager.cancel(playerId, CancelCause)` — cuts across any stage.
- Sets the cancelled generation + releases the mutex + interrupts in-flight LLM HTTP calls (silently)
- All stages on the chain short-circuit via `isCancelled(playerId, generation)`
- The onCancel hook fires (consumers filter by cause)

**Generation semantics**: cancellation only invalidates the current generation; a new request automatically opens a new generation → products of the old chain (output / history writes / skill executions) are all invalidated.

---

## 2. Three-Layer Hook Interfaces

All interfaces live in the `com.zm.kilacraftAI.skills.framework.lifecycle` package.
All methods are `default` no-ops — listeners override only what they care about.

### 2.1 Layer 1: RequestLifecycleHook (request level, 11 methods)

Macro stage boundaries. Each fires once per request (stages 4-6 repeat across ReAct rounds).

| Method | Firing point |
|------|---------|
| `onRequestBegin(RequestEvent)` | After tryBegin succeeds, before processing |
| `onRecognitionStart(RecognitionEvent)` | Before recognizeIntent (before Phase 1) |
| `onRecognitionComplete(RecognitionEvent)` | TaskPlan ready, at dispatchIntentResult entry |
| `onExecutionStart(ExecutionEvent)` | At handleTaskPlan entry, before skill execution |
| `onVerdictStart(VerdictEvent)` | Before VerdictService's verdict LLM call |
| `onVerdictComplete(VerdictEvent)` | After VerdictService returns ExecutionVerdict (incl. fallback) |
| `onReplan(ReplanEvent)` | BatchReActLoop REPLAN branch, before re-running intent recognition |
| `onResponseStart(ResponseEvent)` | Before the final-response LLM call (secondary analysis / normal chat) |
| `onResponseComplete(ResponseEvent)` | Final response done, before saveToHistory |
| `onRequestEnd(RequestEvent)` | Request ended (terminal endRequest) |
| `onCancel(CancelEvent)` | Request cancelled (cross-cutting, any stage) |

### 2.2 Layer 2: LlmCallHook (LLM call level, 4 methods)

Fine-grained events for each model call, hooked at the single choke point `GenericLLMProvider.processRequestWithCustomSystemPrompt`.

| Method | Firing point |
|------|---------|
| `onLlmCallStart(LlmCallEvent)` | Inside processRequestWithCustomSystemPrompt, before the HTTP call |
| `onReasoningChunk(ReasoningEvent)` | When parseSSEStream parses `delta.reasoning_content` |
| `onLlmCallComplete(LlmCallEvent)` | Inside processRequestWithCustomSystemPrompt, after SSE parsing, before return |
| `onToolCall(ToolCallEvent)` | When parseSSEStream parses `server_tool_event` (start / end of a native web search call) |

> **Core value**: `onReasoningChunk` carries `cacheCallType`, letting consumers route reasoning to different display areas by stage
> (intent analysis / parameter extraction / verdict / final reply collapsible sections). It does not depend on handler-chain forwarding (bypasses the silentHandler restriction).

### 2.3 Layer 3: SkillExecutionHook (skill execution level, 3 methods)

Execution boundaries of each step in a multi-step task.

| Method | Firing point |
|------|---------|
| `onStepStart(StepEvent)` | TaskExecutor.notifyStepStart (before step execution) |
| `onStepComplete(StepEvent)` | TaskExecutor.notifyStepComplete (after step execution) |
| `onSkillLog(SkillLogEvent)` | SkillManager.submitSkillLog (at audit-log write) |

---

## 3. Event Data (Immutable Records)

Located in the `com.zm.kilacraftAI.skills.framework.lifecycle.event` package.
All events always use `java.util.UUID` for `playerId` (never hold a Player object).

### 3.1 RequestLifecycleEvents (request-level events)

```java
// Request start / end (elapsedMs is 0 at begin)
public record RequestEvent(UUID playerId, String message, ConversationSourceEnum source,
                           long generation, long elapsedMs) {}

// Request cancelled (cross-cutting)
public record CancelEvent(UUID playerId, CancelCause cause, long generation) {}

// Recognition start / complete (taskPlan / isValid are null / false at start)
public record RecognitionEvent(UUID playerId, String userInput, TaskPlan taskPlan, boolean isValid) {}

// Skill execution start
public record ExecutionEvent(UUID playerId, TaskPlan plan, int maxRounds) {}

// Verdict start / complete (verdict is null at start)
public record VerdictEvent(UUID playerId, int round, int maxRounds,
                           AnalysisSummary summary, ExecutionVerdict verdict) {}

// REPLAN re-planning (newPlan is null when fired — the new plan is not yet generated)
public record ReplanEvent(UUID playerId, String attemptRecord, TaskPlan newPlan, int round) {}

// Final response start / complete (response / reasoning are null at start)
public record ResponseEvent(UUID playerId, OutputScenarioEnum scenario,
                            String response, String reasoning) {}
```

### 3.2 LlmCallEvents (LLM-call-level events)

```java
// LLM call start / complete. At start: response/reasoning=null, totalTokens=0;
// at complete: response=final content, reasoning=full reasoning chain (returned via SSEParseResult,
// for RequestTraceCollector segmentation), totalTokens=actual
public record LlmCallEvent(UUID playerId, CacheCallTypeEnum cacheCallType,
                           boolean enableJson, boolean enableReasoning,
                           String response, String reasoning, int totalTokens) {}

// Reasoning increment (delta = this increment, accumulated = full accumulated text for the stage)
public record ReasoningEvent(UUID playerId, CacheCallTypeEnum cacheCallType,
                             String delta, String accumulated) {}
```

### 3.3 SkillExecutionEvents (skill-execution-level events)

```java
// Step start / complete (status / message / elapsedMs are null / null / 0 at start)
public record StepEvent(UUID playerId, String stepId, String skillName, String action,
                        SkillStatus status, String message, int round, long elapsedMs) {}

// skill_log audit write (same source as persisted data)
public record SkillLogEvent(UUID playerId, String skillName, String action, String entities,
                            SkillResult result, String source, int round) {}
```

### 3.4 CancelCause Enum

```java
public enum CancelCause {
    STOP,            // Player-initiated stop (Mod STOP button)
    QUIT,            // Player disconnected
    PLUGIN_DISABLE   // Plugin shutdown
}
```

---

## 4. Registry API (LifecycleHookRegistry)

Singleton: `LifecycleHookRegistry.getInstance()`.

### 4.1 Register / Unregister

```java
void registerRequestHook(RequestLifecycleHook hook)     // addIfAbsent, prevents duplicates
void unregisterRequestHook(RequestLifecycleHook hook)
void registerLlmHook(LlmCallHook hook)
void unregisterLlmHook(LlmCallHook hook)
void registerSkillHook(SkillExecutionHook hook)
void unregisterSkillHook(SkillExecutionHook hook)
void clearAll()                                          // Clears everything (used by onDisable)
```

### 4.2 fire Methods (called internally by the framework; third parties need not call them)

Each layer has corresponding `fireXxx(event)` methods that iterate a CopyOnWriteArrayList and call listeners.
**A throwing listener is isolated by try-catch** (logged, then continue with the next), without affecting the main chain or other listeners.

---

## 5. Integration Point List (framework internal, precise to file:method)

### 5.1 Request-level fire

| Hook | Integration point |
|------|---------|
| fireRequestBegin | `AIRequestHandler.handleAIRequest` (after buildPlayerContext) / `handleForcedSkillResult` (same) |
| fireRecognitionStart | `SkillIntentRecognizer.recognizeIntent` (after the llmProvider null check) |
| fireRecognitionComplete | `AIRequestHandler.dispatchIntentResult` (after the null check) |
| fireExecutionStart | `AIRequestHandler.handleTaskPlan` (after maxRounds is computed) |
| fireVerdictStart | `VerdictService.verdict` (before the LLM call) |
| fireVerdictComplete | `VerdictService.verdict` (thenApply after exceptionally, incl. fallback) |
| fireReplan | `BatchReActLoop` executeRound REPLAN branch (when player != null) |
| fireResponseStart | `AIRequestHandler.handleNormalAIRequest` (before the LLM call) / `LLMOutputCoordinator.outputAnalysisResult` (before the LLM call) |
| fireResponseComplete | `AIRequestHandler` handleNormalAIRequest before saveToHistory / outputTaskResult before saveToHistory |
| fireRequestEnd | `AIRequestHandler.endRequest` |
| fireCancel | `RequestLifecycleManager.cancel` |

### 5.2 LLM-call-level fire

| Hook | Integration point |
|------|---------|
| fireLlmCallStart | `GenericLLMProvider.processRequestWithCustomSystemPrompt` (after registerInFlight + budget accounting, before HTTP execute) |
| fireReasoningChunk | `GenericLLMProvider.parseSSEStream` (when delta.reasoning_content is parsed, **independent of handler.isStreamOutputEnabled()**) |
| fireLlmCallComplete | `GenericLLMProvider.processRequestWithCustomSystemPrompt` (after parseSSEStream, after cache metrics, before return) |

### 5.3 Skill-execution-level fire

| Hook | Integration point |
|------|---------|
| fireStepStart | `TaskExecutor.notifyStepStart` (after listener callback; fires even when listener=null) |
| fireStepComplete | `TaskExecutor.notifyStepComplete` (after listener callback; fires even when listener=null) |
| fireSkillLog | `SkillManager.submitSkillLog` (after entitiesJson is computed, before IO submission) |

---

## 6. Built-in Consumers

The framework has three built-in consumers of the three hook layers: `ModLifecycleListener` (protocol forwarding) + `RequestTraceCollector` (execution-trace persistence) + `LifecycleEventPublisher` (external event publishing; the third-party integration surface is §7).

### 6.0 ModLifecycleListener

`service/mod/ModLifecycleListener.java` — implements the three interfaces and uniformly converts lifecycle events into Mod protocol packets.

Registered in: `ModChannelHandler.register()` (at onEnable).
Unregistered in: `ModChannelHandler.cleanup()` (at onDisable).

### 6.1 Event → Packet Mapping

| Hook method | Packet | Notes |
|---------|--------|------|
| onRequestBegin | (no packet) | Defensive cleanup of leftover reasoningStage / verdictStart |
| onStepStart | STAGE_PUSH (skill segment, status=running, elapsedMs=0) | Isomorphic with the trace skill segment |
| onStepComplete | STAGE_PUSH (skill segment, terminal status) | Client replaces the running segment by (type+stepId) |
| onVerdictStart | (no packet) | Records per-player start time (for elapsedMs) |
| onVerdictComplete | STAGE_PUSH (verdict segment type/round/mode/reasoning/elapsedMs) | Isomorphic with the trace verdict segment |
| onReasoningChunk | REASONING_START (first chunk) / REASONING_CHUNK | per-player reasoningStage tracking |
| onLlmCallComplete | REASONING_END | Only when reasoningStage has an entry for that player |
| onToolCall | STAGE_PUSH (skill segment, skill=web_search, native=true; running on start, SUCCESS on end) | Start and end cards of one call share a stepId; calls that never end are closed with a FAILURE card in onLlmCallComplete |
| onCancel | STREAM_CANCEL | Only when cause==STOP and the player is online |

> In-progress indication is self-explanatory via segment content (STAGE_PUSH segments carry the progress themselves); there is no separate stage-status protocol packet.

### 6.2 Fine-Grained Running States (client responsibility)

The server sends running segments uniformly (status=running). Fine-grained outer labels such as "searching the web / parsing page / executing skills" are rendered by the client from the segment's `skill`/`action` fields (web_search / web_fetch have dedicated labels).

### 6.3 STAGE_PUSH Skill Segment stepId Format

```
skillName + "." + action (e.g. "server_info.query")
```

Identical to the persisted trace skill segment — real-time segments are a pre-write of the trace segments.

### 6.4 RequestTraceCollector

`service/lifecycle/RequestTraceCollector.java` — implements the three interfaces, collects the outputs of each lifecycle stage of a request (reasoning chain + skill executions + verdict conclusions), and serializes them once at the terminal state into trace JSON persisted with the conversation (`conversation.trace` column; the trace segment structure is documented in §3 of this document).

Registered in: the `AIRequestHandler` constructor (each of the three interfaces registered once, idempotent via addIfAbsent).

| Hook method | Collected content |
|---------|---------|
| `onReasoningChunk` | Continuously accumulates reasoning deltas (pendingReasoning, interrupt fallback) |
| `onLlmCallComplete` | Closes a reasoning segment (phase by cacheCallType: intent/verdict/analysis); native web searches that never ended are closed as FAILURE segments |
| `onToolCall` | Appends one skill segment per native web search when it ends (skill=web_search, native=true); start events only record the call and are not traced |
| `onStepComplete` | Appends a skill segment (stepId/skill/action/status/message/round/elapsedMs) |
| `onVerdictComplete` | Appends a verdict segment (round/mode/reasoning) |
| `onRequestBegin` | Clears leftovers from the previous request (leak prevention) |

**Consumer methods**:
- `getAndSerialize(UUID)` — terminal serialization of the trace JSON (consume-once, includes closing leftover pendingReasoning as a segment)
- `buildInterruptSummary(UUID)` — builds an execution-progress summary from skill segments (assistant content on interrupt)
- `hasContent(UUID)` — whether there is persistable content (interrupt fallback; nothing is written when empty)

**Interrupt covers mid-reasoning content**: `onReasoningChunk` accumulates continuously (synchronous fire); when an HTTP interrupt prevents `onLlmCallComplete` from firing, `getAndSerialize` still closes the leftover pendingReasoning as a segment (phase=interrupted).

Upstream change: `SSEParseResult` gained a `reasoning` field and `parseSSEStream` returns `currentReasoning.toString()`; `fireLlmCallComplete`'s `LlmCallEvent.reasoning` changed from null to the actual reasoning (for the collector's per-stage segmentation).

---

## 7. Third-Party Integration Guide: Subscribing to Lifecycle Events

Third-party plugins **do not register hooks directly** — the internal three hook layers are the plugin's private cross-cutting channel (`LifecycleHookRegistry` is not in the SPI jar; third parties cannot access it at compile time). The official integration surface is the **public lifecycle events** (the `skills/framework/lifecycle/publish/` package, shipped with the `Kilacraft-Skill-API` jar): subscribe via standard Bukkit events. Events are **published asynchronously** (single-thread dispatcher) — subscriber code never runs inside the AI request chain and cannot affect the request itself.

### 7.1 Add Dependency

```xml
<dependency>
    <groupId>com.zm.kilacraftAI</groupId>
    <artifactId>Kilacraft-Skill-API</artifactId>
    <version>${project.version}</version>
    <scope>provided</scope>
</dependency>
```

### 7.2 Subscribe to Events (Bukkit plugin onEnable)

```java
public class MyPlugin extends JavaPlugin implements org.bukkit.event.Listener {

    @Override
    public void onEnable() {
        getServer().getPluginManager().registerEvents(this, this);
    }

    @org.bukkit.event.EventHandler
    public void onRequestEnd(KilacraftRequestEndEvent event) {
        // Auditing: who asked what, and how long it took
        getLogger().info("Request ended: " + event.getPlayerId() + " took " + event.getElapsedMs() + "ms");
    }

    @org.bukkit.event.EventHandler
    public void onLlmCallComplete(KilacraftLlmCallCompleteEvent event) {
        // Cost monitoring: per-call token accounting
    }

    @org.bukkit.event.EventHandler
    public void onStepComplete(KilacraftStepCompleteEvent event) {
        // Custom persistence: step-level details into your own database
    }
}
```

### 7.3 Public Event List (17 events; the model's native tool activity `onToolCall` publishes no public event)

| Internal hook | Public event | Key fields |
|---------|--------|---------|
| onRequestBegin | `KilacraftRequestBeginEvent` | message / source / generation |
| onRecognitionStart | `KilacraftRecognitionStartEvent` | userInput |
| onRecognitionComplete | `KilacraftRecognitionCompleteEvent` | userInput / valid / goal / stepCount |
| onExecutionStart | `KilacraftExecutionStartEvent` | goal / stepCount / maxRounds |
| onVerdictStart | `KilacraftVerdictStartEvent` | round / maxRounds |
| onVerdictComplete | `KilacraftVerdictCompleteEvent` | round / maxRounds / mode / reasoning |
| onReplan | `KilacraftReplanEvent` | round / attemptRecord |
| onResponseStart | `KilacraftResponseStartEvent` | scenario |
| onResponseComplete | `KilacraftResponseCompleteEvent` | scenario / response / reasoning |
| onRequestEnd | `KilacraftRequestEndEvent` | message / source / generation / elapsedMs |
| onCancel | `KilacraftCancelEvent` | cause (CancelCause enum) / generation |
| onLlmCallStart | `KilacraftLlmCallStartEvent` | cacheCallType / enableJson / enableReasoning |
| onReasoningChunk | `KilacraftReasoningChunkEvent` | cacheCallType / delta / accumulated |
| onLlmCallComplete | `KilacraftLlmCallCompleteEvent` | cacheCallType / response / reasoning / totalTokens |
| onToolCall | (no public event) | The model's native tool activity stays on the internal hooks |
| onStepStart | `KilacraftStepStartEvent` | stepId / skillName / action / round |
| onStepComplete | `KilacraftStepCompleteEvent` | stepId / skillName / action / status (SkillStatus enum) / message / round / elapsedMs |
| onSkillLog | `KilacraftSkillLogEvent` | skillName / action / entities / source / round |

- Typed enums: `SkillStatus` and `CancelCause` ship with the SPI jar; `source` / `cacheCallType` / `scenario` / `mode` are `String` (enum names; see the corresponding enum classes for values).
- Internal heavy objects (TaskPlan / ExecutionVerdict / SkillResult etc.) are **not part of the public contract** — flattened into the basic fields above.
- All event objects are immutable and read-only; observation only.

### 7.4 Typical Use Cases

| Scenario | Recommended subscriptions | Notes |
|------|---------|------|
| Request audit / compliance | `KilacraftRequestBeginEvent` / `KilacraftRequestEndEvent` | Who, asked what, executed what, how long |
| External integration (Discord/Prometheus) | `KilacraftResponseCompleteEvent` / `KilacraftStepCompleteEvent` | Event-triggered push |
| Cost monitoring | `KilacraftLlmCallStartEvent` / `KilacraftLlmCallCompleteEvent` | Per-call token accounting, model comparison |
| Reasoning collection | `KilacraftReasoningChunkEvent` | Quality analysis, prompt-tuning datasets |
| Custom post-processing | `KilacraftResponseCompleteEvent` | Sensitive words, translation, scoring |
| Custom persistence | `KilacraftStepCompleteEvent` / `KilacraftSkillLogEvent` | Step-level details (skill_log stores only final results) |

### 7.5 Threading and Reliability Contract

- **Async single-thread dispatch**: events are delivered on the plugin's dedicated single-thread dispatcher (FIFO order), **never on any thread of the AI request chain** — blocking or throwing subscriber code cannot affect the request itself, the main thread, or the IO pool.
- **Bounded queue (2048), drop on overflow**: under extreme backlog events are dropped with a warning log, never blocking; subscribers should tolerate loss (audit-grade data is covered by skill_log / conversation persistence).
- **No blocking inside handlers**: the dispatch thread is shared by all subscribers — one slow handler slows everyone. Schedule yourself (BukkitRunnable / your own pool) for Bukkit API access or long work.
- **Exception isolation**: Bukkit's event dispatch isolates per-handler exceptions (one throwing handler does not affect other subscribers).
- **Observation semantics**: events are read-only and cannot be cancelled; subscribers cannot influence any decision of the AI request. To give the AI new capabilities use the Skill SPI; to intercept operations triggered by the AI use native Bukkit events (AI operations ultimately become Bukkit API / command calls, which fire native events).

---

## 8. Design Constraints and Invariants

1. **Exception isolation**: a throwing listener does not affect other listeners or the main chain (try-catch in LifecycleHookRegistry's fire methods).
2. **Events are immutable**: all event records are naturally immutable; playerId uses UUID and never holds a Player object.
3. **onReasoningChunk does not depend on handler streaming state**: reasoning is captured regardless of whether the handler is silent (silentHandler). This is the key design that bypasses the silentHandler restriction.
4. **Hooks still fire when listener=null**: TaskExecutor's notifyStepStart/Complete also call fire when listener=null (fire is outside the null check).
5. **Generation passing**: the generation is allocated by tryBegin and passed through the whole chain via RequestContext; BatchReActLoop passes it as a parameter.
6. **Cancellation semantics are guaranteed by the lifecycle**: cancel triggers the onCancel hook → ModLifecycleListener sends STREAM_CANCEL; callers only need to call `cancel(pid)`.

---

## 9. Out of Scope

- **Full packet definitions** (HELLO/STREAM/STAGE_PUSH/REASONING/REJECTED payload formats): see the constants and comments of `service/mod/ModProtocol.java` (the authoritative contract ships with the code).
- **ReAct-Batch closed-loop internals** (operational commit, CumulativeResults, four-state verdict): see the class-level Javadoc of the `skills/framework/task/` package (BatchReActLoop / VerdictService / CumulativeResults).
- **RequestLifecycleManager implementation details** (generation numbers, isCancelled checkpoints): see the Javadoc of `service/lifecycle/RequestLifecycleManager.java` + AGENTS.md §2.3.
