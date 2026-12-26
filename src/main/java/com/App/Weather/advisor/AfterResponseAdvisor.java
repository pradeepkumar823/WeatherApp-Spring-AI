package com.App.Weather.advisor;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.ToolCallingAdvisor;
import org.springframework.ai.chat.client.advisor.api.AdvisorChain;
import org.springframework.ai.chat.client.advisor.api.BaseAdvisor;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisorChain;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import reactor.core.publisher.Flux;

/**
 * Spring AI "After" advisor that inspects, times, validates, and formats LLM
 * responses
 * for both blocking ({@code .call()}) and reactive streaming
 * ({@code .stream()}) interactions.
 *
 * <p>
 * For streaming, chunks pass downstream immediately without buffering to
 * optimize
 * Time to First Token (TTFT), while recording TTFT, total latency, tool calls,
 * cancellation,
 * and stream errors.
 */
@Component
public class AfterResponseAdvisor implements BaseAdvisor {

    private static final String CONTEXT_START_NANOS = "advisor.llmCallStartNanos";
    private static final String EMPTY_RESPONSE_FALLBACK = "I could not generate a weather response right now. Please try again.";

    private static final int ORDER = ToolCallingAdvisor.DEFAULT_ORDER + 200;

    private final Logger logger = LoggerFactory.getLogger(getClass());

    @Override
    public int getOrder() {
        return ORDER;
    }

    @Override
    public ChatClientRequest before(ChatClientRequest request, AdvisorChain advisorChain) {
        return request.mutate()
                .context(CONTEXT_START_NANOS, System.nanoTime())
                .build();
    }

    @Override
    public ChatClientResponse after(ChatClientResponse response, AdvisorChain advisorChain) {
        long durationMs = calculateDurationMs(response);
        Object stage = response.context().getOrDefault(
                BeforePromptAdvisor.CONTEXT_CALL_STAGE, BeforePromptAdvisor.STAGE_INITIAL);

        ChatResponse chatResponse = response.chatResponse();
        if (chatResponse == null || chatResponse.getResult() == null) {
            logger.warn("[AfterAdvisor] [{}] Received empty ChatResponse in {} ms.", stage, durationMs);
            return response;
        }

        // Call #1: Preserve tool calls untouched so ToolCallingAdvisor executes the
        // requested tool.
        if (chatResponse.hasToolCalls()) {
            String toolNames = extractToolNames(chatResponse);
            logger.info("[AfterAdvisor] [{}] tool_call=[{}] llm={} ms",
                    stage, toolNames, durationMs);
            return response;
        }

        // Call #2 (or direct non-tool answer): Validate and format the final response
        // text.
        long afterStartNanos = System.nanoTime();
        Generation primary = chatResponse.getResult();
        AssistantMessage assistant = primary.getOutput();
        String rawText = assistant.getText();

        String formattedText;
        if (!StringUtils.hasText(rawText)) {
            logger.warn("[AfterAdvisor] [{}] Blank response in {} ms; applying fallback.",
                    stage, durationMs);
            formattedText = EMPTY_RESPONSE_FALLBACK;
        } else {
            formattedText = rawText.trim();
        }

        long afterUs = (System.nanoTime() - afterStartNanos) / 1_000;
        logger.info("[AfterAdvisor] [{}] llm={} ms | after={} us | Response: {}",
                stage, durationMs, afterUs, formattedText);

        if (formattedText.equals(rawText)) {
            return response;
        }

        AssistantMessage updatedAssistant = AssistantMessage.builder()
                .content(formattedText)
                .properties(assistant.getMetadata())
                .toolCalls(assistant.getToolCalls())
                .media(assistant.getMedia())
                .build();

        Generation updatedGeneration = new Generation(updatedAssistant, primary.getMetadata());
        ChatResponse updatedChatResponse = ChatResponse.builder()
                .from(chatResponse)
                .generations(List.of(updatedGeneration))
                .build();

        return response.mutate()
                .chatResponse(updatedChatResponse)
                .build();
    }

    @Override
    public Flux<ChatClientResponse> adviseStream(ChatClientRequest request, StreamAdvisorChain streamAdvisorChain) {
        return Flux.defer(() -> {
            long startNanos = System.nanoTime();
            Object stage = request.context().getOrDefault(
                    BeforePromptAdvisor.CONTEXT_CALL_STAGE, BeforePromptAdvisor.STAGE_INITIAL);

            AtomicLong ttftMs = new AtomicLong(-1L);
            AtomicBoolean sawToolCalls = new AtomicBoolean(false);
            StringBuilder responseBuffer = new StringBuilder();

            ChatClientRequest timedRequest = request.mutate()
                    .context(CONTEXT_START_NANOS, startNanos)
                    .build();

            return streamAdvisorChain.nextStream(timedRequest)
                    .doOnNext(chunk -> {
                        ChatResponse chatResponse = chunk.chatResponse();
                        if (chatResponse == null || chatResponse.getResult() == null) {
                            return;
                        }
                        if (chatResponse.hasToolCalls() && sawToolCalls.compareAndSet(false, true)) {
                            long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000;
                            logger.info("[AfterAdvisor] [STREAM] [{}] LLM requested tool(s) [{}] in {} ms.",
                                    stage, extractToolNames(chatResponse), elapsedMs);
                            return;
                        }
                        String token = chatResponse.getResult().getOutput().getText();
                        if (StringUtils.hasText(token)) {
                            if (ttftMs.get() == -1L) {
                                long firstTokenElapsed = (System.nanoTime() - startNanos) / 1_000_000;
                                if (ttftMs.compareAndSet(-1L, firstTokenElapsed)) {
                                    logger.info("[AfterAdvisor] [STREAM] [{}] Time to First Token (TTFT): {} ms.",
                                            stage, firstTokenElapsed);
                                }
                            }
                            responseBuffer.append(token);
                        }
                    })
                    .doOnComplete(() -> {
                        if (!sawToolCalls.get()) {
                            long totalMs = (System.nanoTime() - startNanos) / 1_000_000;
                            logger.info("[AfterAdvisor] [STREAM] [{}] Completed in {} ms (TTFT: {} ms) | Response: {}",
                                    stage, totalMs, ttftMs.get(), responseBuffer.toString().trim());
                        }
                    })
                    .doOnCancel(() -> {
                        long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000;
                        logger.info("[AfterAdvisor] [STREAM] [{}] Stream cancelled after {} ms.", stage, elapsedMs);
                    })
                    .doOnError(error -> {
                        long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000;
                        logger.error("[AfterAdvisor] [STREAM] [{}] Stream failed after {} ms: {}",
                                stage, elapsedMs, error.getMessage());
                    });
        });
    }

    private String extractToolNames(ChatResponse chatResponse) {
        return chatResponse.getResult().getOutput().getToolCalls().stream()
                .map(AssistantMessage.ToolCall::name)
                .collect(Collectors.joining(", "));
    }

    private long calculateDurationMs(ChatClientResponse response) {
        Object startObj = response.context().get(CONTEXT_START_NANOS);
        if (startObj instanceof Long startNanos) {
            return (System.nanoTime() - startNanos) / 1_000_000;
        }
        return -1L;
    }
}
