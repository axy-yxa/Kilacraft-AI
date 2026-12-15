package com.zm.kilacraftAI.skills.framework.lifecycle;

import com.zm.kilacraftAI.common.enums.CacheCallTypeEnum;
import com.zm.kilacraftAI.common.enums.ConversationSourceEnum;
import com.zm.kilacraftAI.common.enums.OutputScenarioEnum;
import com.zm.kilacraftAI.skills.framework.SkillResult;
import com.zm.kilacraftAI.skills.framework.SkillStatus;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.LlmCallEvents.LlmCallEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.LlmCallEvents.ReasoningEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.RequestLifecycleEvents.CancelEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.RequestLifecycleEvents.RequestEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.SkillExecutionEvents.SkillLogEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.SkillExecutionEvents.StepEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 生命周期钩子注册表测试：注册/触发/异常隔离/移除。
 *
 * @author Zm_Mmm
 * @since 2026-08-11
 */
class LifecycleHookRegistryTest {

    private static final UUID PID = UUID.randomUUID();
    private LifecycleHookRegistry registry;

    @BeforeEach
    void setUp() {
        registry = LifecycleHookRegistry.getInstance();
        registry.clearAll();
    }

    @AfterEach
    void tearDown() {
        registry.clearAll();
    }

    @Test
    void registerAndFireRequestHook() {
        AtomicReference<RequestEvent> received = new AtomicReference<>();
        registry.registerRequestHook(new RequestLifecycleHook() {
            @Override
            public void onRequestBegin(RequestEvent event) {
                received.set(event);
            }
        });

        RequestEvent event = new RequestEvent(PID, 0L, "hello", ConversationSourceEnum.MOD, 1L, 0);
        registry.fireRequestBegin(event);

        assertNotNull(received.get());
        assertEquals(PID, received.get().playerId());
        assertEquals("hello", received.get().message());
    }

    @Test
    void registerAndFireLlmHook() {
        AtomicReference<LlmCallEvent> received = new AtomicReference<>();
        registry.registerLlmHook(new LlmCallHook() {
            @Override
            public void onLlmCallStart(LlmCallEvent event) {
                received.set(event);
            }
        });

        LlmCallEvent event = new LlmCallEvent(PID, 0L, CacheCallTypeEnum.NORMAL_CHAT, false, true, null, null, 0);
        registry.fireLlmCallStart(event);

        assertNotNull(received.get());
        assertEquals(CacheCallTypeEnum.NORMAL_CHAT, received.get().cacheCallType());
    }

    @Test
    void registerAndFireReasoningChunk() {
        AtomicReference<ReasoningEvent> received = new AtomicReference<>();
        registry.registerLlmHook(new LlmCallHook() {
            @Override
            public void onReasoningChunk(ReasoningEvent event) {
                received.set(event);
            }
        });

        registry.fireReasoningChunk(new ReasoningEvent(PID, 0L, CacheCallTypeEnum.INTENT_PHASE1, "思考", "思考"));

        assertNotNull(received.get());
        assertEquals("思考", received.get().delta());
    }

    @Test
    void registerAndFireSkillHook() {
        AtomicReference<StepEvent> received = new AtomicReference<>();
        registry.registerSkillHook(new SkillExecutionHook() {
            @Override
            public void onStepStart(StepEvent event) {
                received.set(event);
            }
        });

        registry.fireStepStart(new StepEvent(PID, 0L, "step_0", "server_info", "query", null, null, null, 0, 0));

        assertNotNull(received.get());
        assertEquals("server_info", received.get().skillName());
    }

    @Test
    void registerAndFireSkillLog() {
        AtomicReference<SkillLogEvent> received = new AtomicReference<>();
        registry.registerSkillHook(new SkillExecutionHook() {
            @Override
            public void onSkillLog(SkillLogEvent event) {
                received.set(event);
            }
        });

        SkillResult result = SkillResult.success("ok");
        registry.fireSkillLog(new SkillLogEvent(PID, 0L, "server_info", "query", null, result, "agent", 0));

        assertNotNull(received.get());
        assertEquals("server_info", received.get().skillName());
    }

    @Test
    void registerAndFireCancel() {
        AtomicReference<CancelEvent> received = new AtomicReference<>();
        registry.registerRequestHook(new RequestLifecycleHook() {
            @Override
            public void onCancel(CancelEvent event) {
                received.set(event);
            }
        });

        registry.fireCancel(new CancelEvent(PID, 0L, CancelCause.STOP, 1L));

        assertNotNull(received.get());
        assertEquals(CancelCause.STOP, received.get().cause());
    }

    @Test
    void multipleHooksAllFired() {
        AtomicInteger count = new AtomicInteger(0);
        registry.registerRequestHook(new RequestLifecycleHook() {
            @Override
            public void onRequestBegin(RequestEvent event) {
                count.incrementAndGet();
            }
        });
        registry.registerRequestHook(new RequestLifecycleHook() {
            @Override
            public void onRequestBegin(RequestEvent event) {
                count.incrementAndGet();
            }
        });

        registry.fireRequestBegin(new RequestEvent(PID, 0L, "msg", ConversationSourceEnum.CHAT, 1L, 0));

        assertEquals(2, count.get());
    }

    @Test
    void exceptionIsolationDoesNotAffectOthers() {
        AtomicInteger secondCalled = new AtomicInteger(0);
        registry.registerRequestHook(new RequestLifecycleHook() {
            @Override
            public void onRequestBegin(RequestEvent event) {
                throw new RuntimeException("钩子异常");
            }
        });
        registry.registerRequestHook(new RequestLifecycleHook() {
            @Override
            public void onRequestBegin(RequestEvent event) {
                secondCalled.incrementAndGet();
            }
        });

        registry.fireRequestBegin(new RequestEvent(PID, 0L, "msg", ConversationSourceEnum.CHAT, 1L, 0));

        assertEquals(1, secondCalled.get(), "第一个钩子异常不应阻止第二个钩子执行");
    }

    @Test
    void unregisterStopsReceivingEvents() {
        AtomicInteger count = new AtomicInteger(0);
        RequestLifecycleHook hook = new RequestLifecycleHook() {
            @Override
            public void onRequestBegin(RequestEvent event) {
                count.incrementAndGet();
            }
        };
        registry.registerRequestHook(hook);
        registry.fireRequestBegin(new RequestEvent(PID, 0L, "msg", ConversationSourceEnum.CHAT, 1L, 0));
        assertEquals(1, count.get());

        registry.unregisterRequestHook(hook);
        registry.fireRequestBegin(new RequestEvent(PID, 0L, "msg", ConversationSourceEnum.CHAT, 1L, 0));
        assertEquals(1, count.get(), "unregister 后不再收到事件");
    }

    @Test
    void defaultEmptyHooksDoNothing() {
        // 注册全 default 实现的钩子，fire 不抛异常
        registry.registerRequestHook(new RequestLifecycleHook() {});
        registry.registerLlmHook(new LlmCallHook() {});
        registry.registerSkillHook(new SkillExecutionHook() {});

        assertDoesNotThrow(() -> registry.fireRequestBegin(new RequestEvent(PID, 0L, "msg", ConversationSourceEnum.CHAT, 1L, 0)));
        assertDoesNotThrow(() -> registry.fireLlmCallStart(new LlmCallEvent(PID, 0L, CacheCallTypeEnum.NORMAL_CHAT, false, false, null, null, 0)));
        assertDoesNotThrow(() -> registry.fireStepStart(new StepEvent(PID, 0L, "s", "sk", "act", null, null, null, 0, 0)));
    }

    @Test
    void nullHookNotRegistered() {
        registry.registerRequestHook(null);
        registry.registerLlmHook(null);
        registry.registerSkillHook(null);

        // fire 不抛异常（无监听器）
        assertDoesNotThrow(() -> registry.fireRequestBegin(new RequestEvent(PID, 0L, "msg", ConversationSourceEnum.CHAT, 1L, 0)));
    }

    @Test
    void addIfAbsentPreventsDuplicates() {
        AtomicInteger count = new AtomicInteger(0);
        RequestLifecycleHook hook = new RequestLifecycleHook() {
            @Override
            public void onRequestBegin(RequestEvent event) {
                count.incrementAndGet();
            }
        };
        registry.registerRequestHook(hook);
        registry.registerRequestHook(hook); // 同一实例不重复注册

        registry.fireRequestBegin(new RequestEvent(PID, 0L, "msg", ConversationSourceEnum.CHAT, 1L, 0));

        assertEquals(1, count.get(), "同一实例不应重复注册");
    }

    @Test
    void errorIsolationDoesNotAffectOthers() {
        AtomicInteger secondCalled = new AtomicInteger(0);
        registry.registerRequestHook(new RequestLifecycleHook() {
            @Override
            public void onRequestBegin(RequestEvent event) {
                throw new AssertionError("恶意 Error");
            }
        });
        registry.registerRequestHook(new RequestLifecycleHook() {
            @Override
            public void onRequestBegin(RequestEvent event) {
                secondCalled.incrementAndGet();
            }
        });

        registry.fireRequestBegin(new RequestEvent(PID, 0L, "msg", ConversationSourceEnum.CHAT, 1L, 0));

        assertEquals(1, secondCalled.get(), "监听器抛出 Error 也不应阻止后续监听器执行");
    }
}
