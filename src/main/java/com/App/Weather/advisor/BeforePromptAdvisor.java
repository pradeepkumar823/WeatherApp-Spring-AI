package com.App.Weather.advisor;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.ToolCallingAdvisor;
import org.springframework.ai.chat.client.advisor.api.AdvisorChain;
import org.springframework.ai.chat.client.advisor.api.BaseAdvisor;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisorChain;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import reactor.core.publisher.Flux;

/**
 * Spring AI "Before" advisor that intercepts outgoing requests before they reach the LLM.
 *
 * <p>Runs inside {@link ToolCallingAdvisor} ({@code order = ToolCallingAdvisor.DEFAULT_ORDER + 100})
 * so it intercepts both AI round-trips:
 * <ul>
 *   <li>Call #1 (initial user prompt): logs the user query once and injects default system
 *       instructions if none are present.</li>
 *   <li>Call #2 (post-tool execution): detects {@link ToolResponseMessage} and logs tool-result
 *       forwarding without duplicating the user query log or system instructions.</li>
 * </ul>
 */
@Component
public class BeforePromptAdvisor implements BaseAdvisor {

    public static final String CONTEXT_CALL_STAGE = "advisor.callStage";
    public static final String STAGE_INITIAL = "INITIAL_PROMPT";
    public static final String STAGE_TOOL_RESULT = "TOOL_RESULT_SYNTHESIS";

    private static final int ORDER = ToolCallingAdvisor.DEFAULT_ORDER + 100;

    private static final String DEFAULT_SYSTEM_INSTRUCTIONS =
            "Weather & time assistant. Use getWeather(city, country) for weather and time tools for time/alarms. Be concise and factual.";

    private final Logger logger = LoggerFactory.getLogger(getClass());

    @Override
    public int getOrder() {
        return ORDER;
    }

    @Override
    public ChatClientRequest before(ChatClientRequest request, AdvisorChain advisorChain) {
        long beforeStartNanos = System.nanoTime();
        Prompt prompt = request.prompt();
        Message lastMessage = prompt.getLastUserOrToolResponseMessage();

        if (lastMessage instanceof ToolResponseMessage toolResponse) {
            long beforeUs = (System.nanoTime() - beforeStartNanos) / 1_000;
            logger.info("[BeforeAdvisor] [{}] Forwarding {} tool response(s) (before={} us)",
                    STAGE_TOOL_RESULT, toolResponse.getResponses().size(), beforeUs);
            return request.mutate()
                    .context(CONTEXT_CALL_STAGE, STAGE_TOOL_RESULT)
                    .build();
        }

        UserMessage userMessage = prompt.getUserMessage();
        String userQuery = (userMessage != null && StringUtils.hasText(userMessage.getText()))
                ? userMessage.getText().trim()
                : "";

        Prompt updatedPrompt = prompt.getSystemMessages().isEmpty()
                ? prompt.augmentSystemMessage(DEFAULT_SYSTEM_INSTRUCTIONS)
                : prompt;

        long beforeUs = (System.nanoTime() - beforeStartNanos) / 1_000;
        logger.info("[BeforeAdvisor] [{}] Query='{}' (before={} us)", STAGE_INITIAL, userQuery, beforeUs);

        return request.mutate()
                .prompt(updatedPrompt)
                .context(CONTEXT_CALL_STAGE, STAGE_INITIAL)
                .build();
    }

    @Override
    public Flux<ChatClientResponse> adviseStream(ChatClientRequest request, StreamAdvisorChain streamAdvisorChain) {
        // Execute in-memory pre-processing directly on the caller/Netty thread to avoid boundedElastic hop latency.
        return Flux.defer(() -> streamAdvisorChain.nextStream(before(request, streamAdvisorChain)));
    }

    @Override
    public ChatClientResponse after(ChatClientResponse response, AdvisorChain advisorChain) {
        // Post-processing is handled cleanly by AfterResponseAdvisor.
        return response;
    }
}
