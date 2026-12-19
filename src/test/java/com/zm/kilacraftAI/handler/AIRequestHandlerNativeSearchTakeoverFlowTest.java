package com.zm.kilacraftAI.handler;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.enums.CacheCallTypeEnum;
import com.zm.kilacraftAI.common.enums.ConversationSourceEnum;
import com.zm.kilacraftAI.config.ConfigManager;
import com.zm.kilacraftAI.config.LanguageManager;
import com.zm.kilacraftAI.config.OutputConfigManager;
import com.zm.kilacraftAI.llm.DeepSeekServerTools.State;
import com.zm.kilacraftAI.llm.GenericLLMProvider;
import com.zm.kilacraftAI.llm.GenericLLMProvider.NativeSearchStatus;
import com.zm.kilacraftAI.llm.LLMManager;
import com.zm.kilacraftAI.service.conversation.ConversationManager;
import com.zm.kilacraftAI.service.lifecycle.RequestLifecycleManager;
import com.zm.kilacraftAI.service.mod.ModChannelHandler;
import com.zm.kilacraftAI.service.mod.ModConnectionManager;
import com.zm.kilacraftAI.service.output.AIResponsePipeline;
import com.zm.kilacraftAI.skills.framework.Skill;
import com.zm.kilacraftAI.skills.framework.SkillIntentRecognizer;
import com.zm.kilacraftAI.skills.framework.SkillManager;
import com.zm.kilacraftAI.skills.framework.SkillResult;
import com.zm.kilacraftAI.skills.framework.resume.PendingAction;
import com.zm.kilacraftAI.skills.framework.resume.PendingResume;
import com.zm.kilacraftAI.skills.framework.resume.PendingResumeManager;
import com.zm.kilacraftAI.skills.framework.task.BatchReActLoop;
import com.zm.kilacraftAI.skills.framework.task.ExecutionVerdict;
import com.zm.kilacraftAI.skills.framework.task.LLMOutputCoordinator;
import com.zm.kilacraftAI.skills.framework.task.TaskPlan;
import com.zm.kilacraftAI.skills.framework.task.TaskStep;
import com.zm.kilacraftAI.skills.framework.task.VerdictService;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atMost;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 内置联网搜索没完成、改由原生联网搜索处理的流程契约：从任务计划入口走到普通对话，
 * 验证续体槽位、Mod 的 NEED_INFO 信号、裁决与交给模型的消息。
 *
 * <p>技能层用真实的 {@link SkillManager} 加一个桩技能：NEED_INFO 时技能层会真的存下续体槽位，
 * 「接管后槽位被清」才是可区分的断言。原生搜索不支持的对照组证明这套装配下槽位确实会留下、
 * NEED_INFO 信号确实会发。</p>
 *
 * @author Zm_Mmm
 * @since 2026-12-19
 */
class AIRequestHandlerNativeSearchTakeoverFlowTest {

    private static final long SESSION = 7L;
    private static final String MESSAGE = "帮我搜一下 26.4 更新了什么";
    private static final String REPLY = "26.4 的更新内容是……";
    private static final String NEED_QUERY = "请告诉我你想搜索什么关键词";
    private static final String NOT_CONFIGURED = "联网搜索功能未配置 API Key，请联系服主在 web.yml 中配置搜索供应商的 API Key";

    private MockedStatic<KilacraftAI> pluginStatic;
    private ConfigManager configManager;
    private UUID playerId;
    private Player player;
    private GenericLLMProvider provider;
    private VerdictService verdictService;
    private LLMOutputCoordinator outputCoordinator;
    private SkillIntentRecognizer intentRecognizer;
    private ModChannelHandler modChannelHandler;
    private SkillManager skillManager;
    private AIRequestHandler handler;
    private Deque<ConversationManager.Message> history;

    @BeforeEach
    void setUp() {
        KilacraftAI plugin = mock(KilacraftAI.class);
        Logger quiet = Logger.getLogger("takeover-flow-test");
        quiet.setLevel(Level.OFF);
        when(plugin.getLogger()).thenReturn(quiet);
        when(plugin.isEnabled()).thenReturn(true);
        pluginStatic = mockStatic(KilacraftAI.class);
        pluginStatic.when(KilacraftAI::getInstance).thenReturn(plugin);

        configManager = mock(ConfigManager.class);
        when(configManager.getReactBatchMaxRounds()).thenReturn(3);
        when(configManager.getReactBatchTimeoutSeconds()).thenReturn(60);
        when(configManager.getMaxHistory()).thenReturn(20);
        when(configManager.isPendingResumeEnabled()).thenReturn(true);
        when(configManager.getPendingResumeTtlSeconds()).thenReturn(300);
        when(configManager.getPendingResumeMaxRounds()).thenReturn(5);
        when(plugin.getConfigManager()).thenReturn(configManager);
        // 重规划前有一句进度提示（MessageUtil.sendThinkingMessage），要从输出配置取载体
        when(configManager.getOutputConfigManager()).thenReturn(mock(OutputConfigManager.class));
        LanguageManager languageManager = mock(LanguageManager.class);
        when(languageManager.getPluginCommandError()).thenReturn("");
        when(plugin.getLanguageManager()).thenReturn(languageManager);
        when(plugin.getResponsePipeline()).thenReturn(mock(AIResponsePipeline.class));

        // 真实的技能管理器：NEED_INFO 时由它存下续体槽位
        skillManager = new SkillManager();
        when(plugin.getSkillManager()).thenReturn(skillManager);

        provider = mock(GenericLLMProvider.class);
        when(provider.processRequestWithCustomSystemPrompt(anyString(), any(), any(), any(), any(), anyBoolean(), anyBoolean(), anyBoolean(), any()))
                .thenReturn(CompletableFuture.completedFuture(REPLY));
        LLMManager llmManager = mock(LLMManager.class);
        when(llmManager.getCurrentProvider()).thenReturn(provider);
        when(plugin.getLlmManager()).thenReturn(llmManager);

        verdictService = mock(VerdictService.class);
        when(plugin.getVerdictService()).thenReturn(verdictService);
        outputCoordinator = mock(LLMOutputCoordinator.class);
        when(plugin.getLlmOutputCoordinator()).thenReturn(outputCoordinator);
        intentRecognizer = mock(SkillIntentRecognizer.class);
        when(plugin.getIntentRecognizer()).thenReturn(intentRecognizer);
        when(plugin.getBatchReActLoop()).thenReturn(new BatchReActLoop(plugin));

        // 装了 Mod 的玩家：NEED_INFO 信号会真的发出，才看得出接管时没发
        modChannelHandler = mock(ModChannelHandler.class);
        ModConnectionManager modConnections = mock(ModConnectionManager.class);
        when(modConnections.isModReady(any())).thenReturn(true);
        when(plugin.getModChannelHandler()).thenReturn(modChannelHandler);
        when(plugin.getModConnectionManager()).thenReturn(modConnections);

        playerId = UUID.randomUUID();
        player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(playerId);
        when(player.getName()).thenReturn("Tester");
        when(player.isOnline()).thenReturn(true);
        history = new ArrayDeque<>();

        handler = new AIRequestHandler(plugin);
    }

    @AfterEach
    void tearDown() {
        PendingResumeManager.getInstance().clearAll();
        RequestLifecycleManager.getInstance().clearAll();
        pluginStatic.close();
    }

    private void stubSkill(String name, SkillResult result) {
        Skill skill = mock(Skill.class);
        when(skill.getName()).thenReturn(name);
        when(skill.isAvailable(any())).thenReturn(true);
        when(skill.execute(any())).thenReturn(CompletableFuture.completedFuture(result));
        skillManager.registerSkill(skill);
    }

    private void nativeSearch(State state) {
        when(provider.nativeSearchStatus()).thenReturn(new NativeSearchStatus(state, "deepseek-flash"));
    }

    private TaskPlan singleStep(String skill, Map<String, String> entities) {
        TaskPlan plan = new TaskPlan("测试目标", null);
        plan.addStep(new TaskStep("step_0", skill, "search", entities, List.of()));
        return plan;
    }

    private TaskPlan webSearch() {
        return singleStep("web_search", Map.of());
    }

    /** 普通对话收到的消息（按调用顺序） */
    private List<String> normalChatMessages() {
        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(provider, atMost(5)).processRequestWithCustomSystemPrompt(captor.capture(), any(), any(), any(), any(),
                anyBoolean(), anyBoolean(), eq(false), eq(CacheCallTypeEnum.NORMAL_CHAT));
        return captor.getAllValues();
    }

    private void assertTakenOverWithTheOriginalMessage() {
        assertNull(PendingResumeManager.getInstance().get(playerId, SESSION), "接管后不该留下续体槽位，否则下一句话会被当成补值");
        verify(modChannelHandler, never()).sendNeedInfo(any(), anyLong(), any());
        verifyNoInteractions(outputCoordinator);
        assertEquals(List.of(MESSAGE), normalChatMessages(), "原话原样交给普通对话，不带失败提示");
        assertEquals(2, history.size(), "写入历史的只有这一问一答");
        assertEquals(MESSAGE, history.getFirst().content, "历史里存的是玩家原话");
    }

    /** 对照组里不接管时的二次分析：不转述、不写历史 */
    private void noNarration() {
        SkillResult failed = SkillResult.failure("不转述");
        when(outputCoordinator.outputAnalysisResult(any(), any(), any(), any(), any(), anyBoolean(), any(), anyLong()))
                .thenReturn(CompletableFuture.completedFuture(failed));
    }

    @Test
    @DisplayName("闭环：联网搜索要补关键词，原生搜索接管后槽位被清、不发 NEED_INFO 信号、不进裁决")
    void closedLoopNeedInfoIsTakenOver() {
        nativeSearch(State.SUPPORTED);
        stubSkill("web_search", SkillResult.needInfo(NEED_QUERY));

        handler.handleForcedSkillResult(player, webSearch(), MESSAGE, history, ConversationSourceEnum.MOD, SESSION, 0L);

        assertTakenOverWithTheOriginalMessage();
        verifyNoInteractions(verdictService);
    }

    @Test
    @DisplayName("开环（单轮）：同样在 NEED_INFO 信号之前接管")
    void openLoopNeedInfoIsTakenOver() {
        nativeSearch(State.SUPPORTED);
        stubSkill("web_search", SkillResult.needInfo(NEED_QUERY));
        when(configManager.getReactBatchMaxRounds()).thenReturn(1);

        handler.handleForcedSkillResult(player, webSearch(), MESSAGE, history, ConversationSourceEnum.MOD, SESSION, 0L);

        assertTakenOverWithTheOriginalMessage();
        verifyNoInteractions(verdictService);
    }

    @Test
    @DisplayName("闭环：搜索失败（如未配搜索供应商）同样接管，交给模型的是原话而不是失败提示")
    void closedLoopFailureIsTakenOver() {
        nativeSearch(State.PROBING);
        stubSkill("web_search", SkillResult.failure(NOT_CONFIGURED));

        handler.handleForcedSkillResult(player, webSearch(), MESSAGE, history, ConversationSourceEnum.MOD, SESSION, 0L);

        assertTakenOverWithTheOriginalMessage();
        verifyNoInteractions(verdictService);
    }

    @Test
    @DisplayName("重规划后改走单步联网搜索：接管仍成立，用的是重规划后那一步的技能名")
    void takeoverAppliesToTheReplannedStep() {
        nativeSearch(State.SUPPORTED);
        stubSkill("web_fetch", SkillResult.success("页面内容"));
        stubSkill("web_search", SkillResult.needInfo(NEED_QUERY));
        when(verdictService.verdict(any(), eq(1), eq(3), eq(player), eq(SESSION))).thenReturn(CompletableFuture.completedFuture(
                new ExecutionVerdict(ExecutionVerdict.VerdictMode.REPLAN, "换个办法", List.of(), List.of())));
        when(intentRecognizer.recognizeIntentWithRetry(eq(MESSAGE), any(), eq(player), anyString(), eq(SESSION)))
                .thenReturn(CompletableFuture.completedFuture(webSearch()));

        handler.handleForcedSkillResult(player, singleStep("web_fetch", Map.of("url", "https://example.com")), MESSAGE, history,
                ConversationSourceEnum.MOD, SESSION, 0L);

        verify(verdictService).verdict(any(), eq(1), anyInt(), eq(player), eq(SESSION));
        verify(verdictService, never()).verdict(any(), eq(2), anyInt(), any(), anyLong());
        assertTakenOverWithTheOriginalMessage();
    }

    @Test
    @DisplayName("续体恢复时技能又要补信息：接管后同样不留槽位")
    void resumedNeedInfoIsTakenOver() {
        nativeSearch(State.SUPPORTED);
        stubSkill("web_search", SkillResult.needInfo(NEED_QUERY));
        when(configManager.isApiKeyConfigured()).thenReturn(true);
        PendingResumeManager.getInstance().save(playerId, SESSION, "web_search", "search", Map.of("query", "旧词"), NEED_QUERY);
        when(intentRecognizer.classifyPendingResponse(anyString(), any(), any(), anyLong()))
                .thenReturn(CompletableFuture.completedFuture(PendingAction.respond(Map.of("query", "新词"))));

        handler.handleAIRequest(player, "新词", history, true, false, ConversationSourceEnum.MOD, SESSION, 0L);

        assertNull(PendingResumeManager.getInstance().get(playerId, SESSION), "续体恢复后的接管同样要清槽位");
        verify(modChannelHandler, never()).sendNeedInfo(any(), anyLong(), any());
        assertEquals(List.of("新词"), normalChatMessages(), "原话原样交给普通对话");
        assertEquals("新词", history.getFirst().content, "历史里存的是玩家原话");
    }

    @Test
    @DisplayName("对照组·闭环：原生搜索不支持时要补关键词，槽位保留并向 Mod 发 NEED_INFO 信号")
    void closedLoopNeedInfoWithoutNativeSearchKeepsTheSlot() {
        nativeSearch(State.UNSUPPORTED);
        stubSkill("web_search", SkillResult.needInfo(NEED_QUERY));
        noNarration();

        handler.handleForcedSkillResult(player, webSearch(), MESSAGE, history, ConversationSourceEnum.MOD, SESSION, 0L);

        PendingResume slot = PendingResumeManager.getInstance().get(playerId, SESSION);
        assertNotNull(slot, "不接管时槽位保留，等玩家补关键词");
        assertEquals("web_search", slot.getSkillName());
        verify(modChannelHandler).sendNeedInfo(eq(player), eq(SESSION), any());
        verify(provider, never()).processRequestWithCustomSystemPrompt(any(), any(), any(), any(), any(), anyBoolean(), anyBoolean(), anyBoolean(), any());
    }

    @Test
    @DisplayName("对照组·开环：原生搜索不支持时同样保留槽位并发 NEED_INFO 信号")
    void openLoopNeedInfoWithoutNativeSearchKeepsTheSlot() {
        nativeSearch(State.UNSUPPORTED);
        stubSkill("web_search", SkillResult.needInfo(NEED_QUERY));
        when(configManager.getReactBatchMaxRounds()).thenReturn(1);
        noNarration();

        handler.handleForcedSkillResult(player, webSearch(), MESSAGE, history, ConversationSourceEnum.MOD, SESSION, 0L);

        assertNotNull(PendingResumeManager.getInstance().get(playerId, SESSION));
        verify(modChannelHandler).sendNeedInfo(eq(player), eq(SESSION), any());
        verify(provider, never()).processRequestWithCustomSystemPrompt(any(), any(), any(), any(), any(), anyBoolean(), anyBoolean(), anyBoolean(), any());
    }

    @Test
    @DisplayName("对照组：原生搜索不支持、裁决回退时，交给模型的是带失败提示的消息")
    void fallbackWithoutNativeSearchInjectsTheFailure() {
        nativeSearch(State.UNSUPPORTED);
        stubSkill("web_search", SkillResult.failure(NOT_CONFIGURED));
        when(verdictService.verdict(any(), eq(1), eq(3), eq(player), eq(SESSION))).thenReturn(CompletableFuture.completedFuture(
                new ExecutionVerdict(ExecutionVerdict.VerdictMode.FALLBACK, "无法完成", List.of(), List.of())));

        handler.handleForcedSkillResult(player, webSearch(), MESSAGE, history, ConversationSourceEnum.MOD, SESSION, 0L);

        List<String> messages = normalChatMessages();
        assertEquals(1, messages.size());
        assertTrue(messages.get(0).contains(NOT_CONFIGURED), "不接管时把技能失败如实告诉模型: " + messages.get(0));
        assertFalse(messages.get(0).equals(MESSAGE));
        assertEquals(MESSAGE, history.getFirst().content, "写历史的仍是玩家原话");
    }
}
