package com.App.Weather.config;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;

import com.App.Weather.advisor.AfterResponseAdvisor;
import com.App.Weather.advisor.BeforePromptAdvisor;

import reactor.core.publisher.Flux;

@Configuration
public class AiConfig {

    @Bean("groqChatClient")
    public ChatClient groqChatClient(
            ToolCallingManager toolCallingManager,
            BeforePromptAdvisor beforePromptAdvisor,
            AfterResponseAdvisor afterResponseAdvisor,
            @Value("${app.groq.base-url}") String baseUrl,
            @Value("${app.groq.api-key}") String apiKey,
            @Value("${app.groq.model}") String model,
            @Value("${app.ai.temperature:0.3}") double temperature,
            @Value("${app.groq.reasoning-effort:}") String reasoningEffort) {
        return buildOpenAiChatClient(
                toolCallingManager, beforePromptAdvisor, afterResponseAdvisor,
                baseUrl, apiKey, model, temperature, reasoningEffort);
    }

    @Bean("geminiChatClient")
    public ChatClient geminiChatClient(
            ToolCallingManager toolCallingManager,
            BeforePromptAdvisor beforePromptAdvisor,
            AfterResponseAdvisor afterResponseAdvisor,
            @Value("${app.gemini.base-url}") String baseUrl,
            @Value("${app.gemini.api-key}") String apiKey,
            @Value("${app.gemini.model}") String model,
            @Value("${app.ai.temperature:0.3}") double temperature,
            @Value("${app.gemini.reasoning-effort:low}") String reasoningEffort) {
        return buildOpenAiChatClient(
                toolCallingManager, beforePromptAdvisor, afterResponseAdvisor,
                baseUrl, apiKey, model, temperature, reasoningEffort);
    }

    private ChatClient buildOpenAiChatClient(
            ToolCallingManager toolCallingManager,
            BeforePromptAdvisor beforePromptAdvisor,
            AfterResponseAdvisor afterResponseAdvisor,
            String baseUrl,
            String apiKey,
            String model,
            double temperature,
            String reasoningEffort) {
        OpenAiChatOptions.Builder optionsBuilder = OpenAiChatOptions.builder()
                .baseUrl(baseUrl)
                .apiKey(apiKey)
                .model(model)
                .temperature(temperature);
        if (StringUtils.hasText(reasoningEffort)) {
            optionsBuilder.reasoningEffort(reasoningEffort.trim());
        }

        OpenAiChatModel delegate = OpenAiChatModel.builder()
                .options(optionsBuilder.build())
                .toolCallingManager(toolCallingManager)
                // Reuse warm TLS connections across Call #1, Call #2, and concurrent requests.
                .httpClientBuilderCustomizer(client -> client
                        .timeout(Duration.ofSeconds(30))
                        .maxIdleConnections(16)
                        .keepAliveDuration(Duration.ofMinutes(5)))
                .build();

        // Strip "reasoningContent" metadata from prior assistant tool-call messages so
        // OpenAiChatModel does not emit "reasoning_content" to providers like Groq that
        // reject it.
        ChatModel sanitizedModel = new ChatModel() {
            @Override
            public ChatResponse call(Prompt prompt) {
                return delegate.call(stripReasoningContent(prompt));
            }

            @Override
            public Flux<ChatResponse> stream(Prompt prompt) {
                return delegate.stream(stripReasoningContent(prompt));
            }

            @Override
            public ChatOptions getOptions() {
                return delegate.getOptions();
            }

            @Override
            @SuppressWarnings("deprecation")
            public ChatOptions getDefaultOptions() {
                return delegate.getDefaultOptions();
            }
        };

        // Register custom Before/After advisors (replaces SimpleLoggerAdvisor to avoid
        // duplicate logs).
        return ChatClient.builder(sanitizedModel)
                .defaultAdvisors(beforePromptAdvisor, afterResponseAdvisor)
                .build();
    }

    private Prompt stripReasoningContent(Prompt prompt) {
        boolean modified = false;
        List<Message> sanitized = null;
        List<Message> instructions = prompt.getInstructions();
        for (int i = 0; i < instructions.size(); i++) {
            Message message = instructions.get(i);
            if (message instanceof AssistantMessage assistant
                    && assistant.getMetadata().containsKey("reasoningContent")) {
                if (!modified) {
                    sanitized = new java.util.ArrayList<>(instructions.size());
                    sanitized.addAll(instructions.subList(0, i));
                    modified = true;
                }
                Map<String, Object> metadata = new HashMap<>(assistant.getMetadata());
                metadata.remove("reasoningContent");
                sanitized.add(AssistantMessage.builder()
                        .content(assistant.getText())
                        .properties(metadata)
                        .toolCalls(assistant.getToolCalls())
                        .media(assistant.getMedia())
                        .build());
            } else if (modified) {
                sanitized.add(message);
            }
        }
        return modified ? prompt.mutate().messages(sanitized).build() : prompt;
    }

    @Bean
    public RestClient restClient() {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(4))
                .version(HttpClient.Version.HTTP_2)
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofSeconds(8));
        requestFactory.enableCompression(true);

        return RestClient.builder()
                .baseUrl("https://api.weatherapi.com/v1")
                .requestFactory(requestFactory)
                .build();
    }
}
