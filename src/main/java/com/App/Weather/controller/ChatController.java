package com.App.Weather.controller;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.concurrent.atomic.AtomicLong;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.App.Weather.services.ChatService;

import jakarta.servlet.http.HttpServletResponse;
import reactor.core.publisher.Flux;

@RestController
public class ChatController {

    private final Logger logger = LoggerFactory.getLogger(getClass());
    private final ChatService chatService;
    private final String serverPort;

    public ChatController(ChatService chatService, @Value("${server.port:8081}") String serverPort) {
        this.chatService = chatService;
        this.serverPort = serverPort;
    }

    @GetMapping("/chat")
    public String chat(
            @RequestParam("q") String q,
            @RequestParam(value = "provider", defaultValue = "groq") String provider) {
        long startNanos = System.nanoTime();
        String answer = chatService.chat(q, provider);
        long totalMs = (System.nanoTime() - startNanos) / 1_000_000;
        logger.info("[LatencySummary] endpoint=/chat provider={} e2e_total={} ms", provider, totalMs);
        return answer;
    }

    /**
     * Progressive Server-Sent Events (SSE) endpoint for real-time AI token streaming.
     */
    @GetMapping(value = "/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<String>> chatStream(
            @RequestParam("q") String q,
            @RequestParam(value = "provider", defaultValue = "groq") String provider,
            HttpServletResponse response) {
        long startNanos = System.nanoTime();
        AtomicLong e2eTtftMs = new AtomicLong(-1L);

        // Disable reverse-proxy/Nginx buffering so SSE chunks flush immediately (low TTFT).
        response.setHeader("X-Accel-Buffering", "no");
        response.setHeader("Cache-Control", "no-cache");

        return chatService.chatStream(q, provider)
                .doOnNext(token -> {
                    if (e2eTtftMs.get() == -1L) {
                        e2eTtftMs.compareAndSet(-1L, (System.nanoTime() - startNanos) / 1_000_000);
                    }
                })
                .map(token -> ServerSentEvent.<String>builder()
                        .data(token)
                        .build())
                .concatWithValues(ServerSentEvent.<String>builder()
                        .event("done")
                        .data("[DONE]")
                        .build())
                .doOnComplete(() -> {
                    long totalMs = (System.nanoTime() - startNanos) / 1_000_000;
                    logger.info("[LatencySummary] endpoint=/chat/stream provider={} e2e_ttft={} ms e2e_total={} ms",
                            provider, e2eTtftMs.get(), totalMs);
                })
                .onErrorResume(ex -> {
                    logger.error("SSE streaming error for provider={}: {}", provider, ex.getMessage());
                    String safeMessage = ex.getMessage() != null ? ex.getMessage() : "Streaming request failed.";
                    return Flux.just(ServerSentEvent.<String>builder()
                            .event("error")
                            .data(safeMessage)
                            .build());
                })
                .doOnCancel(() -> {
                    long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000;
                    logger.info("SSE client disconnected from /chat/stream (provider={}, elapsed={} ms)",
                            provider, elapsedMs);
                });
    }

    @GetMapping("/instance")
    public String instance() {
        String host;
        try {
            host = InetAddress.getLocalHost().getHostName();
        } catch (UnknownHostException e) {
            host = System.getenv().getOrDefault("HOSTNAME", "unknown");
        }
        return "Handled by instance: " + host + ":" + serverPort;
    }
}
