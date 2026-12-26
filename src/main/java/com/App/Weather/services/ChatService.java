package com.App.Weather.services;

import com.App.Weather.tools.SimpleDateTimeTool;
import com.App.Weather.tools.WeatherTool;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import reactor.core.publisher.Flux;

@Service
public class ChatService {

    private final ChatClient groqChatClient;
    private final ChatClient geminiChatClient;
    private final WeatherTool weatherTool;
    private final SimpleDateTimeTool simpleDateTimeTool;

    public ChatService(
            @Qualifier("groqChatClient") ChatClient groqChatClient,
            @Qualifier("geminiChatClient") ChatClient geminiChatClient,
            WeatherTool weatherTool,
            SimpleDateTimeTool simpleDateTimeTool) {

        this.groqChatClient = groqChatClient;
        this.geminiChatClient = geminiChatClient;
        this.weatherTool = weatherTool;
        this.simpleDateTimeTool = simpleDateTimeTool;
    }

    public String chat(String q, String provider) {
        if (!StringUtils.hasText(q)) {
            throw new IllegalArgumentException("Query parameter 'q' must not be empty.");
        }
        return selectClient(provider)
                .prompt()
                .tools(simpleDateTimeTool, weatherTool)
                .user(q)
                .call()
                .content();
    }

    /**
     * Streams AI response tokens reactively without blocking, preserving tool calling and Advisors.
     */
    public Flux<String> chatStream(String q, String provider) {
        if (!StringUtils.hasText(q)) {
            return Flux.error(new IllegalArgumentException("Query parameter 'q' must not be empty."));
        }
        return selectClient(provider)
                .prompt()
                .tools(simpleDateTimeTool, weatherTool)
                .user(q)
                .stream()
                .content();
    }

    private ChatClient selectClient(String provider) {
        return "gemini".equalsIgnoreCase(provider) ? geminiChatClient : groqChatClient;
    }
}
