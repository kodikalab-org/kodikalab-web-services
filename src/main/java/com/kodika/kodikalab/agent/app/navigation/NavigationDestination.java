package com.kodika.kodikalab.agent.app.navigation;

import com.kodika.kodikalab.agent.app.dto.NavigationInfo;
import com.kodika.kodikalab.users.Role;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

/**
 * Lista permitida de destinos (US-21, contrato {@code docs/agent/contract.md}). El nombre de la constante es la clave
 * que recibe el frontend, que es quien conoce la ruta.
 */
public enum NavigationDestination {
    HOME("Inicio", Access.BOTH, true, "the home page"),
    GROUPS("Grupos", Access.BOTH, true, "training groups"),
    RANKING("Ranking", Access.PRACTITIONER, true, "ranking"),
    PROFILE("Mi perfil", Access.BOTH, true, "the user's profile"),
    ASSIGNED_PROBLEMS("Problemas", Access.BOTH, true, "assigned problems"),
    CONTESTS("Concursos", Access.BOTH, true, "contests and competitions"),
    LAST_CHART("Último gráfico", Access.BOTH, false, "the last chart shown in this chat"),
    CREATE_GROUP("Crear grupo", Access.COACH, true, "the form to create a group"),
    GROUP_REQUESTS("Solicitudes", Access.COACH, true, "requests to join the coach's groups"),
    OFFICIAL_RESULTS("Resultados oficiales", Access.COACH, true, "official results of the coach's group contests"),
    ASSIGN_PROBLEMS("Asignar problemas", Access.COACH, true, "the screen to assign problems"),
    PERFORMANCE("Rendimiento", Access.COACH, true, "team performance"),
    HOME_PENDING_REQUESTS("Solicitudes pendientes", Access.COACH, false,
            "pending requests section of the coach home"),
    HOME_WEAK_TOPICS("Temas por reforzar", Access.COACH, false, "weak topics section of the coach home"),
    HOME_MY_TEAMS("Mis grupos", Access.COACH, false, "my teams section of the coach home"),
    HOME_UPCOMING_CONTESTS("Próximas competencias", Access.COACH, false,
            "upcoming contests section of the coach home"),
    PROGRESS("Progreso por tema", Access.PRACTITIONER, true, "the practitioner's progress"),
    RESOURCES("Recursos", Access.BOTH, true, "study resources and materials"),
    HOME_RECOMMENDED("Problemas recomendados", Access.PRACTITIONER, false,
            "recommended problems section of the practitioner home"),
    HOME_PROGRESS("Mi progreso en Inicio", Access.PRACTITIONER, false,
            "progress section of the practitioner home"),
    HOME_MY_GROUPS("Mis grupos", Access.PRACTITIONER, false, "my groups section of the practitioner home");

    /** Separate from {@link Role} sets because enum constants cannot read static fields of their own class. */
    private enum Access {
        BOTH(Set.of(Role.COACH, Role.PRACTICANTE)),
        COACH(Set.of(Role.COACH)),
        PRACTITIONER(Set.of(Role.PRACTICANTE));

        private final Set<Role> roles;

        Access(Set<Role> roles) {
            this.roles = roles;
        }
    }

    private final String label;
    private final Access access;
    /** Whether it is suggested when the request is unclear; sections and the chart are not. */
    private final boolean suggested;
    private final String meaning;

    NavigationDestination(String label, Access access, boolean suggested, String meaning) {
        this.label = label;
        this.access = access;
        this.suggested = suggested;
        this.meaning = meaning;
    }

    public static List<NavigationDestination> of(Role role) {
        return Arrays.stream(values()).filter(destination -> destination.isAllowedFor(role)).toList();
    }

    boolean isAllowedFor(Role role) {
        return role != null && access.roles.contains(role);
    }

    boolean suggested() {
        return suggested;
    }

    String meaning() {
        return meaning;
    }

    NavigationInfo info() {
        return new NavigationInfo(name(), label);
    }
}
