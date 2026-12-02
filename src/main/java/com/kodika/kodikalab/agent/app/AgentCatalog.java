package com.kodika.kodikalab.agent.app;

import com.kodika.kodikalab.agent.app.tools.InsightTools;
import com.kodika.kodikalab.agent.app.tools.KnowledgeTools;
import com.kodika.kodikalab.agent.app.tools.PracticeTools;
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
 * así que solo hay agentes que funcionan. {@code info} no tiene tools: el agente de conversación responde con la guía
 * estática de la plataforma ({@code prompts/platform.md}).
 */
@Configuration
public class AgentCatalog {

    @Bean
    public AgentDefinition insightsAgent(InsightTools tools) {
        return new AgentDefinition("insights",
                "Rendimiento de un equipo: temas débiles, recomendación de problemas para practicar o asignar y "
                        + "temas por reforzar.",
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
    public AgentDefinition infoAgent() {
        return new AgentDefinition("info",
                "Cómo usar KodikaLab: qué secciones y funciones tiene la plataforma y para qué sirve cada una.",
                Set.of(Role.COACH, Role.PRACTICANTE), true, List.of());
    }

    @Bean
    public AgentDefinition knowledgeAgent(KnowledgeTools tools) {
        return new AgentDefinition("knowledge",
                "Conocimiento y RAG: buscar fragmentos recuperados de PDFs/documentos ingeridos y generar el resumen de US-17.",
                Set.of(Role.COACH, Role.PRACTICANTE), false, List.of(tools));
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
