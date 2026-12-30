package com.ticketflow.assistantservice.ai;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

import java.util.Map;

/**
 * Active le modèle Spring AI seulement si {@code ticketflow.assistant.llm.provider=gemini}
 * et si une clé est fournie.
 *
 * <p>Sans cela, l'auto-configuration Google GenAI fait échouer le démarrage quand la clé est
 * vide. Désactivée, elle laisse la place au {@code StubLlmClient}.
 */
public class SpringAiActivation implements EnvironmentPostProcessor {

    static final String CHAT_MODEL = "spring.ai.model.chat";
    static final String GOOGLE_GENAI = "google-genai";

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        boolean gemini = "gemini".equals(environment.getProperty("ticketflow.assistant.llm.provider"));
        boolean hasKey = !environment.getProperty("spring.ai.google.genai.api-key", "").isBlank();
        environment.getPropertySources().addFirst(new MapPropertySource("ticketflowSpringAi",
                Map.of(CHAT_MODEL, gemini && hasKey ? GOOGLE_GENAI : "none")));
    }
}
