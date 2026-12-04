package com.kodika.kodikalab.agent.app;

import com.kodika.kodikalab.agent.app.tools.FaqTools;
import com.kodika.kodikalab.agent.app.tools.InsightTools;
import com.kodika.kodikalab.agent.app.tools.PracticeTools;
import com.kodika.kodikalab.agent.app.tools.ResourcesTools;
import com.kodika.kodikalab.agent.app.tools.TeamsTools;
import com.kodika.kodikalab.agent.app.tools.ActionsTools;
import com.kodika.kodikalab.agent.core.AgentDefinition;
import com.kodika.kodikalab.agent.core.AgentService;
import com.kodika.kodikalab.users.Role;
import java.util.List;
import java.util.Set;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Los agentes de KodikaLab: especializados, uno de navegación y uno de conversación. El router lee sus descripciones,
 * así que solo hay agentes que funcionan. {@code info} responde solo con las preguntas frecuentes que recupera
 * ({@code searchFaq}): el contenido vive en {@code knowledge/faq}, no en un prompt que pueda desactualizarse.
 */
@Configuration
public class AgentCatalog {

    @Bean
    public AgentDefinition insightsAgent(InsightTools tools) {
        return new AgentDefinition("insights",
                "Rendimiento de un equipo: resumen de desempeño y de preparación del grupo antes de una competencia, "
                        + "temas débiles, temas por reforzar y recomendación de problemas para practicar o asignar, "
                        + "para un grupo (de cualquier tema) o para un integrante nombrado, como \"qué le recomiendo "
                        + "a Sergio\".",
                Set.of(Role.COACH), false, List.of(tools));
    }

    @Bean
    public AgentDefinition teamsAgent(TeamsTools tools) {
        return new AgentDefinition("teams",
                "Buscar grupos de entrenamiento según disponibilidad, nivel y preferencias.",
                Set.of(Role.PRACTICANTE), false, List.of(tools));
    }

    @Bean
    public AgentDefinition actionsAgent(ActionsTools tools) {
        return new AgentDefinition("actions",
                "Preparar una acción para que la persona la confirme con un botón: unirse a un grupo (practicante), crear un grupo o registrar un resultado oficial nuevo (coach). No ejecuta nada por sí mismo.",
                Set.of(Role.COACH, Role.PRACTICANTE), false, List.of(tools));
    }

    @Bean
    public AgentDefinition infoAgent(FaqTools tools) {
        return new AgentDefinition("info",
                "Cómo usar KodikaLab: preguntas frecuentes sobre qué secciones y funciones tiene la plataforma y el "
                        + "asistente, y cómo se hace cada cosa paso a paso.",
                Set.of(Role.COACH, Role.PRACTICANTE), true, List.of(tools));
    }

    @Bean
    public AgentDefinition resourcesAgent(ResourcesTools tools) {
        return new AgentDefinition("resources",
                "Material de estudio: buscar en la biblioteca de Recursos (libros, guías y PDFs que subieron los "
                        + "coaches) por tema o nivel, para aprender o repasar algo.",
                Set.of(Role.COACH, Role.PRACTICANTE), true, List.of(tools));
    }

    @Bean
    public AgentDefinition practiceAgent(PracticeTools tools) {
        return new AgentDefinition("practice",
                "Práctica personal del practicante: recomendarle problemas para practicar, reforzar sus temas o "
                        + "prepararse para un concurso, por tema o dificultad; y responder cómo va en Codeforces: su "
                        + "perfil, rating, problemas resueltos, temas practicados, pendientes y qué mejorar.",
                Set.of(Role.PRACTICANTE), false, List.of(tools));
    }

    @Bean
    public AgentDefinition navigationAgent() {
        return new AgentDefinition(AgentService.NAVIGATION_AGENT,
                "Moverse por la aplicación: ir, llevar o abrir una página o sección (inicio, grupos, ranking, perfil, "
                        + "concursos, último gráfico y similares). Solo navega: no consulta datos ni cambia nada.",
                Set.of(Role.COACH, Role.PRACTICANTE), false, List.of());
    }

    @Bean
    public AgentDefinition generalAgent() {
        return new AgentDefinition(AgentService.CONVERSATION_AGENT,
                "Conversación general: saludos, qué puede hacer el asistente, dudas de programación y de "
                        + "programación competitiva (algoritmos, estructuras de datos, complejidad, cómo practicar) y "
                        + "cualquier mensaje que no pida una función de los otros agentes.",
                Set.of(Role.COACH, Role.PRACTICANTE), false, List.of());
    }
}
