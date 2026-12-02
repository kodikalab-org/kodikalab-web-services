package com.kodika.kodikalab.agent.app.tools;

import com.kodika.kodikalab.agent.app.dto.ResponseData;
import com.kodika.kodikalab.agent.knowledge.KnowledgeService;
import com.kodika.kodikalab.agent.knowledge.dto.KnowledgeChunkResponse;
import com.kodika.kodikalab.agent.knowledge.dto.KnowledgeSearchResponse;
import com.kodika.kodikalab.common.exception.BadRequestException;
import com.kodika.kodikalab.common.exception.ForbiddenException;
import com.kodika.kodikalab.profiles.CurrentUserResolver;
import com.kodika.kodikalab.users.Role;
import com.kodika.kodikalab.users.User;
import com.kodika.kodikalab.users.UserStatus;
import java.util.ArrayList;
import java.util.List;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

@Component
public class KnowledgeTools {
    private final KnowledgeService knowledgeService;
    private final CurrentUserResolver currentUserResolver;

    public KnowledgeTools(KnowledgeService knowledgeService, CurrentUserResolver currentUserResolver) {
        this.knowledgeService = knowledgeService;
        this.currentUserResolver = currentUserResolver;
    }

    @Tool(name = "searchKnowledge", description = "Busca fragmentos de conocimiento RAG (PDFs/documentos ingeridos) relevantes para una consulta. Úsala cuando el usuario pregunte por material, guías, PDFs o conocimiento cargado en KodikaLab.")
    public ToolOutcome searchKnowledge(
            @ToolParam(description = "Consulta de búsqueda en lenguaje natural") String query,
            @ToolParam(required = false, description = "Máximo de fragmentos, 1-10") Integer limit,
            ToolContext context) {
        User user = currentUserResolver.currentUser();
        if (user.getStatus() != UserStatus.ACTIVO || (user.getRole() != Role.COACH && user.getRole() != Role.PRACTICANTE)) {
            return ToolOutcome.of(ToolOutcome.Status.DENIED, "No tienes acceso al conocimiento RAG");
        }
        try {
            KnowledgeSearchResponse response = knowledgeService.search(query, limit == null ? 5 : limit);
            List<String> details = new ArrayList<>();
            for (KnowledgeChunkResponse r : response.results()) {
                details.add("[" + r.score() + "] " + r.title()
                        + (r.page() != null ? " p." + r.page() : "")
                        + " - " + r.source() + ": " + r.snippet());
            }
            if (details.isEmpty()) {
                return ToolOutcome.of(ToolOutcome.Status.INSUFFICIENT_DATA, "No se encontraron fragmentos relevantes en la base de conocimiento");
            }
            return new ToolOutcome(ToolOutcome.Status.OK, "Fragmentos recuperados del RAG", details);
        } catch (BadRequestException | ForbiddenException e) {
            return ToolOutcome.of(ToolOutcome.Status.DENIED, e.getMessage());
        }
    }

    @Tool(name = "summarizeUs17", description = "Genera un resumen de US-17 usando fragmentos recuperados por RAG. Úsala cuando pregunten por el resumen de US-17 o desempeño del equipo antes de una competencia.")
    public ToolOutcome summarizeUs17(ToolContext context) {
        User user = currentUserResolver.currentUser();
        if (user.getStatus() != UserStatus.ACTIVO) {
            return ToolOutcome.of(ToolOutcome.Status.DENIED, "La cuenta no está activa");
        }
        try {
            KnowledgeSearchResponse response = knowledgeService.search("US-17 resumen desempeño equipo antes de competencia preparación coach", 5);
            if (response.results().isEmpty()) {
                return ToolOutcome.of(ToolOutcome.Status.INSUFFICIENT_DATA,
                        "No hay conocimiento ingerido para US-17. Ingiere el documento o texto de US-17 en /api/agent/knowledge/ingest/*");
            }
            List<String> details = new ArrayList<>();
            details.add("US-17: Resumen del desempeño del equipo antes de una competencia (basado en RAG).");
            for (KnowledgeChunkResponse r : response.results()) {
                details.add("- " + r.title() + (r.page() != null ? " (p." + r.page() + ")" : "") + ": " + r.snippet());
            }
            return new ToolOutcome(ToolOutcome.Status.OK, "Resumen de US-17 preparado con fragmentos RAG", details);
        } catch (BadRequestException e) {
            return ToolOutcome.of(ToolOutcome.Status.INSUFFICIENT_DATA, e.getMessage());
        }
    }
}
