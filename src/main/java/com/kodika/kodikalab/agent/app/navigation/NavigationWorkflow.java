package com.kodika.kodikalab.agent.app.navigation;

import com.kodika.kodikalab.agent.app.dto.NavigationInfo;
import com.kodika.kodikalab.agent.app.dto.ResponseData;
import com.kodika.kodikalab.users.Role;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.api.Advisor;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.stereotype.Component;

/**
 * US-21: como el router, el modelo solo devuelve una clave con salida estructurada, sin tools. Java la comprueba contra
 * la lista del rol y escribe el mensaje; así el modelo no puede inventar destinos ni direcciones. Los fallos del
 * proveedor se propagan.
 */
@Component
public class NavigationWorkflow {

    /** @return the message for the user; the destination or the options are left in {@code data} */
    public String navigate(ChatModel model, String instructions, String message, Role role, ResponseData data,
                           Advisor... advisors) {
        return navigate(model, instructions, message, List.of(), role, data, advisors);
    }

    /** @param history recent turns, so "and the other one?" resolves against the section just discussed */
    public String navigate(ChatModel model, String instructions, String message, List<Message> history, Role role,
                           ResponseData data, Advisor... advisors) {
        var converter = new BeanOutputConverter<>(NavigationDecision.class);
        String destinations = Arrays.stream(NavigationDestination.values())
                .map(destination -> "- " + destination.name() + ": " + destination.meaning()
                        + (destination.isAllowedFor(role) ? "" : " (not available to this user)"))
                .collect(Collectors.joining("\n"));
        String answer = ChatClient.create(model).prompt().advisors(advisors)
                .system(instructions + "\n\nDestinations:\n" + destinations + "\n\n" + converter.getFormat())
                .messages(history)
                .user(message)
                .call()
                .content();
        Optional<NavigationDestination> chosen = chosen(converter, answer);
        if (chosen.isEmpty()) {
            data.setNavigationOptions(options(role));
            return "Elige una opción: ¿a qué sección quieres ir?";
        }
        NavigationInfo target = chosen.get().info();
        if (!chosen.get().isAllowedFor(role)) {
            return "La sección " + target.label() + " no está disponible para tu rol.";
        }
        data.setNavigation(target);
        return "Te llevo a " + target.label() + ".";
    }

    private static List<NavigationInfo> options(Role role) {
        return NavigationDestination.of(role).stream().filter(NavigationDestination::suggested)
                .map(NavigationDestination::info).toList();
    }

    private static Optional<NavigationDestination> chosen(BeanOutputConverter<NavigationDecision> converter,
                                                          String answer) {
        NavigationDecision decision;
        try {
            decision = answer == null ? null : converter.convert(answer);
        } catch (RuntimeException unreadable) {
            return Optional.empty();
        }
        if (decision == null || decision.destination() == null) {
            return Optional.empty();
        }
        String key = decision.destination().strip();
        return Arrays.stream(NavigationDestination.values())
                .filter(destination -> destination.name().equalsIgnoreCase(key)).findFirst();
    }
}
