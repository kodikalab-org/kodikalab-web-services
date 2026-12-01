package com.kodika.kodikalab.agent.app.navigation;

import static org.assertj.core.api.Assertions.assertThat;

import com.kodika.kodikalab.users.Role;
import org.junit.jupiter.api.Test;

/** The destinations the assistant offers use the labels of the application menu. */
class NavigationDestinationTests {
    @Test
    void labelsAreTheOnesOfTheMenu() {
        assertThat(NavigationDestination.of(Role.COACH)).extracting(destination -> destination.info().label())
                .contains("Solicitudes", "Mi perfil", "Resultados oficiales", "Recursos", "Grupos", "Rendimiento")
                .doesNotContain("Solicitudes de grupos", "Perfil", "Mis equipos", "Ranking");
        assertThat(NavigationDestination.of(Role.PRACTICANTE)).extracting(destination -> destination.info().label())
                .contains("Ranking", "Recursos", "Progreso por tema", "Mi perfil");
    }
}
