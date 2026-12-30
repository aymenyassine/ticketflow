package com.ticketflow.assistantservice.ai;

import com.google.genai.Client;
import com.google.genai.types.HttpOptions;
import com.google.genai.types.HttpRetryOptions;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.ai.tool.execution.ToolExecutionExceptionProcessor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.util.Map;

/** Beans Spring AI de l'assistant. */
@Configuration
public class SpringAiConfig {

    @Bean
    Clock clock() {
        return Clock.systemDefaultZone();
    }

    /** Fenêtre glissante partagée par tous les fournisseurs, une conversation par utilisateur et session. */
    @Bean
    ChatMemory chatMemory(@Value("${ticketflow.assistant.memory-messages:10}") int maxMessages) {
        return MessageWindowChatMemory.builder().maxMessages(maxMessages).build();
    }

    /**
     * Transmet l'échec d'un outil au modèle en JSON, seul format que Gemini accepte comme résultat
     * d'outil. Seuls les messages de {@link TicketflowException} sont sûrs, les autres sont masqués.
     */
    @Bean
    ToolExecutionExceptionProcessor toolExecutionExceptionProcessor() {
        JsonMapper json = JsonMapper.builder().build();
        return exception -> json.writeValueAsString(Map.of("error",
                exception.getCause() instanceof TicketflowException safe
                        ? safe.getMessage()
                        : "Arguments invalides ou outil indisponible"));
    }

    @Configuration
    @ConditionalOnProperty(name = SpringAiActivation.CHAT_MODEL, havingValue = SpringAiActivation.GOOGLE_GENAI)
    static class GeminiEnabled {

        /** Remplace le client auto-configuré, sans délai maximal et qui relance plusieurs fois. */
        @Bean
        Client googleGenAiClient(
                @Value("${spring.ai.google.genai.api-key}") String apiKey,
                @Value("${ticketflow.assistant.llm.gemini.base-url:}") String baseUrl,
                @Value("${ticketflow.assistant.llm.gemini.read-timeout-ms:8000}") int timeoutMs) {
            HttpOptions.Builder http = HttpOptions.builder()
                    .timeout(timeoutMs)
                    .retryOptions(HttpRetryOptions.builder().attempts(1).build());
            if (!baseUrl.isBlank()) {
                http.baseUrl(baseUrl);
            }
            return Client.builder().apiKey(apiKey.trim()).httpOptions(http.build()).build();
        }

        @Bean
        SpringAiAssistant springAiAssistant(
                ChatClient.Builder builder, ChatMemory memory, TicketflowTools tools, Clock clock) {
            return new SpringAiAssistant(builder, memory, tools, clock);
        }
    }
}
