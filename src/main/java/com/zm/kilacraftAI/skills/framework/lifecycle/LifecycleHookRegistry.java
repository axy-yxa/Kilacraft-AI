package com.zm.kilacraftAI.skills.framework.lifecycle;

import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.i18n.I18nService;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.LlmCallEvents.LlmCallEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.LlmCallEvents.ReasoningEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.LlmCallEvents.ToolCallEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.RequestLifecycleEvents.*;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.SkillExecutionEvents.SkillLogEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.SkillExecutionEvents.StepEvent;

import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 生命周期钩子注册表（单例）—— 三层钩子的统一注册与分发入口。
 *
 * <p>三层各维护一个 {@link CopyOnWriteArrayList}：遍历时安全、读多写少场景最优。
 * fire 方法遍历调用，单个监听器抛异常被 try-catch 隔离（记录日志后继续下一个），
 * 绝不影响主链路和其他监听器。</p>
 *
 * <p><b>只在插件内部使用</b>：三层钩子接口与本注册表都不进 SPI jar，第三方的接入面是
 * {@code publish} 包的公开 Bukkit 事件（由 {@code LifecycleEventPublisher} 把钩子事件转出去）。
 * 内置消费者：执行轨迹收集器与事件发布器（{@code AIRequestHandler} 构造时注册）、
 * Mod 协议的阶段推送（{@code ModChannelHandler} 注册与注销）。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-11
 */
public final class LifecycleHookRegistry {

    private static final LifecycleHookRegistry INSTANCE = new LifecycleHookRegistry();

    private final CopyOnWriteArrayList<RequestLifecycleHook> requestHooks = new CopyOnWriteArrayList<>();
    private final CopyOnWriteArrayList<LlmCallHook> llmHooks = new CopyOnWriteArrayList<>();
    private final CopyOnWriteArrayList<SkillExecutionHook> skillHooks = new CopyOnWriteArrayList<>();

    private LifecycleHookRegistry() {
    }

    public static LifecycleHookRegistry getInstance() {
        return INSTANCE;
    }

    public void registerRequestHook(RequestLifecycleHook hook) {
        if (hook != null) requestHooks.addIfAbsent(hook);
    }

    public void unregisterRequestHook(RequestLifecycleHook hook) {
        requestHooks.remove(hook);
    }

    public void registerLlmHook(LlmCallHook hook) {
        if (hook != null) llmHooks.addIfAbsent(hook);
    }

    public void unregisterLlmHook(LlmCallHook hook) {
        llmHooks.remove(hook);
    }

    public void registerSkillHook(SkillExecutionHook hook) {
        if (hook != null) skillHooks.addIfAbsent(hook);
    }

    public void unregisterSkillHook(SkillExecutionHook hook) {
        skillHooks.remove(hook);
    }

    public void clearAll() {
        requestHooks.clear();
        llmHooks.clear();
        skillHooks.clear();
    }

    public void fireRequestBegin(RequestEvent event) {
        for (RequestLifecycleHook hook : requestHooks) {
            try {
                hook.onRequestBegin(event);
            } catch (Throwable e) {
                PluginLoggerUtil.error("生命周期钩子", I18nService.tr("请求开始钩子异常: {}", e.getMessage()), e);
            }
        }
    }

    public void fireRecognitionStart(RecognitionEvent event) {
        for (RequestLifecycleHook hook : requestHooks) {
            try {
                hook.onRecognitionStart(event);
            } catch (Throwable e) {
                PluginLoggerUtil.error("生命周期钩子", I18nService.tr("意图识别开始钩子异常: {}", e.getMessage()), e);
            }
        }
    }

    public void fireRecognitionComplete(RecognitionEvent event) {
        for (RequestLifecycleHook hook : requestHooks) {
            try {
                hook.onRecognitionComplete(event);
            } catch (Throwable e) {
                PluginLoggerUtil.error("生命周期钩子", I18nService.tr("意图识别完成钩子异常: {}", e.getMessage()), e);
            }
        }
    }

    public void fireExecutionStart(ExecutionEvent event) {
        for (RequestLifecycleHook hook : requestHooks) {
            try {
                hook.onExecutionStart(event);
            } catch (Throwable e) {
                PluginLoggerUtil.error("生命周期钩子", I18nService.tr("技能执行开始钩子异常: {}", e.getMessage()), e);
            }
        }
    }

    public void fireVerdictStart(VerdictEvent event) {
        for (RequestLifecycleHook hook : requestHooks) {
            try {
                hook.onVerdictStart(event);
            } catch (Throwable e) {
                PluginLoggerUtil.error("生命周期钩子", I18nService.tr("裁决开始钩子异常: {}", e.getMessage()), e);
            }
        }
    }

    public void fireVerdictComplete(VerdictEvent event) {
        for (RequestLifecycleHook hook : requestHooks) {
            try {
                hook.onVerdictComplete(event);
            } catch (Throwable e) {
                PluginLoggerUtil.error("生命周期钩子", I18nService.tr("裁决完成钩子异常: {}", e.getMessage()), e);
            }
        }
    }

    public void fireReplan(ReplanEvent event) {
        for (RequestLifecycleHook hook : requestHooks) {
            try {
                hook.onReplan(event);
            } catch (Throwable e) {
                PluginLoggerUtil.error("生命周期钩子", I18nService.tr("重规划钩子异常: {}", e.getMessage()), e);
            }
        }
    }

    public void fireResponseStart(ResponseEvent event) {
        for (RequestLifecycleHook hook : requestHooks) {
            try {
                hook.onResponseStart(event);
            } catch (Throwable e) {
                PluginLoggerUtil.error("生命周期钩子", I18nService.tr("回复开始钩子异常: {}", e.getMessage()), e);
            }
        }
    }

    public void fireResponseComplete(ResponseEvent event) {
        for (RequestLifecycleHook hook : requestHooks) {
            try {
                hook.onResponseComplete(event);
            } catch (Throwable e) {
                PluginLoggerUtil.error("生命周期钩子", I18nService.tr("回复完成钩子异常: {}", e.getMessage()), e);
            }
        }
    }

    public void fireRequestEnd(RequestEvent event) {
        for (RequestLifecycleHook hook : requestHooks) {
            try {
                hook.onRequestEnd(event);
            } catch (Throwable e) {
                PluginLoggerUtil.error("生命周期钩子", I18nService.tr("请求结束钩子异常: {}", e.getMessage()), e);
            }
        }
    }

    public void fireCancel(CancelEvent event) {
        for (RequestLifecycleHook hook : requestHooks) {
            try {
                hook.onCancel(event);
            } catch (Throwable e) {
                PluginLoggerUtil.error("生命周期钩子", I18nService.tr("取消钩子异常: {}", e.getMessage()), e);
            }
        }
    }

    public void fireLlmCallStart(LlmCallEvent event) {
        for (LlmCallHook hook : llmHooks) {
            try {
                hook.onLlmCallStart(event);
            } catch (Throwable e) {
                PluginLoggerUtil.error("生命周期钩子", I18nService.tr("LLM调用开始钩子异常: {}", e.getMessage()), e);
            }
        }
    }

    public void fireReasoningChunk(ReasoningEvent event) {
        for (LlmCallHook hook : llmHooks) {
            try {
                hook.onReasoningChunk(event);
            } catch (Throwable e) {
                PluginLoggerUtil.error("生命周期钩子", I18nService.tr("思考过程钩子异常: {}", e.getMessage()), e);
            }
        }
    }

    public void fireLlmCallComplete(LlmCallEvent event) {
        for (LlmCallHook hook : llmHooks) {
            try {
                hook.onLlmCallComplete(event);
            } catch (Throwable e) {
                PluginLoggerUtil.error("生命周期钩子", I18nService.tr("LLM调用完成钩子异常: {}", e.getMessage()), e);
            }
        }
    }

    public void fireToolCall(ToolCallEvent event) {
        for (LlmCallHook hook : llmHooks) {
            try {
                hook.onToolCall(event);
            } catch (Throwable e) {
                PluginLoggerUtil.error("生命周期钩子", I18nService.tr("工具调用钩子异常: {}", e.getMessage()), e);
            }
        }
    }

    public void fireStepStart(StepEvent event) {
        for (SkillExecutionHook hook : skillHooks) {
            try {
                hook.onStepStart(event);
            } catch (Throwable e) {
                PluginLoggerUtil.error("生命周期钩子", I18nService.tr("步骤开始钩子异常: {}", e.getMessage()), e);
            }
        }
    }

    public void fireStepComplete(StepEvent event) {
        for (SkillExecutionHook hook : skillHooks) {
            try {
                hook.onStepComplete(event);
            } catch (Throwable e) {
                PluginLoggerUtil.error("生命周期钩子", I18nService.tr("步骤完成钩子异常: {}", e.getMessage()), e);
            }
        }
    }

    public void fireSkillLog(SkillLogEvent event) {
        for (SkillExecutionHook hook : skillHooks) {
            try {
                hook.onSkillLog(event);
            } catch (Throwable e) {
                PluginLoggerUtil.error("生命周期钩子", I18nService.tr("技能审计钩子异常: {}", e.getMessage()), e);
            }
        }
    }
}
