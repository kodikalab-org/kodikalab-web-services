package com.kodika.kodikalab.agent.core;

import com.kodika.kodikalab.agent.app.dto.AgentResponse;
import com.kodika.kodikalab.agent.core.conversation.ChatRequest;
import com.kodika.kodikalab.agent.app.actions.ActionService;
import com.kodika.kodikalab.agent.app.actions.ActionDecisionRequest;
import com.kodika.kodikalab.agent.voice.TranscriptionResponse;
import com.kodika.kodikalab.agent.voice.VoiceTranscriptionService;
import org.springframework.beans.factory.annotation.Autowired;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/agent")
@Tag(name = "Asistente de IA", description = "Conversación con el agente de KodikaLab.")
public class AgentController {
    private final AgentService agentService;
    private ActionService actions;
    private VoiceTranscriptionService voice;

    public AgentController(AgentService agentService) {
        this.agentService = agentService;
    }

    @Autowired
    void useActions(ActionService actions) { this.actions = actions; }

    @Autowired
    void useVoice(VoiceTranscriptionService voice) { this.voice = voice; }

    @PostMapping("/confirm")
    public AgentResponse confirm(@RequestBody ActionDecisionRequest request) { return actions.confirm(request); }

    @PostMapping("/reject")
    public AgentResponse reject(@RequestBody ActionDecisionRequest request) { return actions.reject(request); }

    @Operation(summary = "Enviar un mensaje al asistente",
            description = "El router elige el agente; el código valida el rol. Las cifras y tarjetas de la respuesta "
                    + "salen de los datos de la plataforma. Responde 503 si la IA está desactivada o no disponible.")
    @PostMapping("/chat")
    public AgentResponse chat(@Valid @RequestBody ChatRequest request) {
        return agentService.chat(request);
    }

    @Operation(summary = "Transcribir un audio para hablarle al asistente",
            description = "Recibe el audio en el campo multipart `audio` (máximo 5 MB; webm, ogg, mp4/m4a, mp3, wav o "
                    + "flac) y devuelve el texto en español. No ejecuta nada: el texto se envía después por "
                    + "`/agent/chat`. Responde 503 si la transcripción por voz no está disponible.")
    @PostMapping(value = "/transcribe", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public TranscriptionResponse transcribe(@RequestPart("audio") MultipartFile audio) {
        return voice.transcribe(audio);
    }
}
