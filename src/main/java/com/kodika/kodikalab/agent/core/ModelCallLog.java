package com.kodika.kodikalab.agent.core;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.ToolCallingAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.metadata.Usage;

/**
 * Mide cada llamada al modelo. Va por dentro del ciclo de tools, así que registra una línea por cada ronda. Nunca
 * registra el mensaje ni la respuesta.
 *
 * @param step  paso de la orquestación: {@code router}, {@code agent}, {@code conversation} o {@code navigation}
 * @param agent agente al que pertenece la llamada
 */
public record ModelCallLog(String step, String agent) implements CallAdvisor {
    private static final Logger log = LoggerFactory.getLogger(ModelCallLog.class);

    @Override
    public ChatClientResponse adviseCall(ChatClientRequest request, CallAdvisorChain chain) {
        // Rounds of the tool loop pass through here too, so an expired deadline stops the next provider call.
        AgentDeadline.check();
        long start = System.nanoTime();
        ChatClientResponse response = null;
        try {
            response = chain.nextCall(request);
            return response;
        } finally {
            Usage usage = response == null || response.chatResponse() == null ? null
                    : response.chatResponse().getMetadata().getUsage();
            // A provider that reports nothing leaves zeros, which would look like a real measurement.
            boolean reported = usage != null && usage.getTotalTokens() != null && usage.getTotalTokens() > 0;
            String model = response == null || response.chatResponse() == null ? null
                    : response.chatResponse().getMetadata().getModel();
            log.info("AI call step={} agent={} model={} promptTokens={} completionTokens={} elapsedMs={} failed={}",
                    step, agent, model == null || model.isBlank() ? "n/a" : model,
                    reported ? usage.getPromptTokens() : "n/a",
                    reported ? usage.getCompletionTokens() : "n/a", (System.nanoTime() - start) / 1_000_000,
                    response == null);
        }
    }

    @Override
    public String getName() {
        return "ModelCallLog";
    }

    @Override
    public int getOrder() {
        return ToolCallingAdvisor.DEFAULT_ORDER + 100;
    }
}
