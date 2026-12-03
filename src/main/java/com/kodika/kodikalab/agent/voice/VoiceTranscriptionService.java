package com.kodika.kodikalab.agent.voice;

import com.kodika.kodikalab.agent.core.AgentConcurrencyLimiter;
import com.kodika.kodikalab.agent.core.AgentRateLimiter;
import com.kodika.kodikalab.common.exception.BadRequestException;
import com.kodika.kodikalab.common.exception.FieldValidationException;
import com.kodika.kodikalab.common.exception.ForbiddenException;
import com.kodika.kodikalab.common.exception.ServiceUnavailableException;
import com.kodika.kodikalab.profiles.CurrentUserResolver;
import com.kodika.kodikalab.users.User;
import com.kodika.kodikalab.users.UserStatus;
import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.ai.audio.transcription.AudioTranscription;
import org.springframework.ai.audio.transcription.AudioTranscriptionOptions;
import org.springframework.ai.audio.transcription.AudioTranscriptionPrompt;
import org.springframework.ai.audio.transcription.AudioTranscriptionResponse;
import org.springframework.ai.audio.transcription.TranscriptionModel;
import org.springframework.ai.openai.OpenAiAudioTranscriptionModel;
import org.springframework.ai.openai.OpenAiAudioTranscriptionOptions;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartFile;

/**
 * Transcribe el audio de una persona para que pueda hablarle al asistente. El texto vuelve al navegador y de ahí entra
 * por {@code /agent/chat}: este servicio no ejecuta nada, no guarda el audio ni la transcripción y no registra su
 * contenido.
 */
@Service
public class VoiceTranscriptionService {
    public static final String LANGUAGE = "es";
    public static final String UNINTELLIGIBLE = "No se entendió el audio. Intenta de nuevo hablando más cerca del "
            + "micrófono.";
    public static final String UNAVAILABLE = "La transcripción por voz no está disponible en este momento.";
    static final String PROMPT_HINT = "KodikaLab, Codeforces, grupo, concurso, problema";

    private static final Log log = LogFactory.getLog(VoiceTranscriptionService.class);
    private static final ExecutorService CALLS = Executors.newVirtualThreadPerTaskExecutor();

    private final CurrentUserResolver currentUserResolver;
    private final ObjectProvider<TranscriptionModel> models;
    private final AgentRateLimiter rateLimiter;
    private final ObjectProvider<AgentConcurrencyLimiter> concurrency;
    private final long maxBytes;
    private final Duration timeout;

    public VoiceTranscriptionService(CurrentUserResolver currentUserResolver,
                                     ObjectProvider<TranscriptionModel> models, AgentRateLimiter rateLimiter,
                                     ObjectProvider<AgentConcurrencyLimiter> concurrency,
                                     @Value("${kodikalab.agent.voice.max-bytes:5242880}") long maxBytes,
                                     @Value("${kodikalab.agent.voice.timeout:20s}") Duration timeout) {
        this.currentUserResolver = currentUserResolver;
        this.models = models;
        this.rateLimiter = rateLimiter;
        this.concurrency = concurrency;
        this.maxBytes = maxBytes;
        this.timeout = timeout;
    }

    public TranscriptionResponse transcribe(MultipartFile audio) {
        User user = currentUserResolver.currentUser();
        if (user.getStatus() != UserStatus.ACTIVO) {
            throw new ForbiddenException("La cuenta no está activa");
        }
        byte[] bytes = validate(audio);
        TranscriptionModel model = models.getIfAvailable();
        if (model == null) {
            throw new ServiceUnavailableException(UNAVAILABLE);
        }
        AgentConcurrencyLimiter limiter = concurrency.getIfAvailable();
        // Same order as the chat: the global cap first, so a rejected request does not use the quota of the person.
        try (AgentConcurrencyLimiter.Permit ignored = limiter == null ? () -> { } : limiter.acquire()) {
            rateLimiter.acquire(user.getId());
            return new TranscriptionResponse(clean(call(model, bytes)), LANGUAGE, null);
        }
    }

    private byte[] validate(MultipartFile audio) {
        if (audio == null || audio.isEmpty()) {
            throw invalid("El audio está vacío.");
        }
        if (audio.getSize() > maxBytes) {
            throw new MaxUploadSizeExceededException(maxBytes);
        }
        if (!AudioFormat.declaresAudio(audio.getContentType(), audio.getOriginalFilename())) {
            throw invalid("El formato del audio no es compatible. Usa webm, ogg, mp4, mp3, wav o flac.");
        }
        byte[] bytes;
        try {
            bytes = audio.getBytes();
        } catch (IOException exception) {
            throw invalid("No se pudo leer el audio.");
        }
        if (AudioFormat.sniff(bytes).isEmpty()) {
            throw invalid("El archivo no parece ser un audio válido.");
        }
        return bytes;
    }

    private static FieldValidationException invalid(String detail) {
        return new FieldValidationException(detail, Map.of("audio", detail));
    }

    private AudioTranscriptionResponse call(TranscriptionModel model, byte[] bytes) {
        AudioFormat format = AudioFormat.sniff(bytes).orElseThrow();
        // The provider detects the container from the file name.
        ByteArrayResource resource = new ByteArrayResource(bytes) {
            @Override
            public String getFilename() {
                return "audio." + format.extension();
            }
        };
        AudioTranscriptionPrompt prompt = new AudioTranscriptionPrompt(resource, options(model));
        Future<AudioTranscriptionResponse> future = CALLS.submit(() -> model.call(prompt));
        try {
            return future.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException exception) {
            future.cancel(true);
            log.warn("Voice transcription timed out after " + timeout.toSeconds() + " s");
            throw new ServiceUnavailableException(UNAVAILABLE);
        } catch (InterruptedException exception) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw new ServiceUnavailableException(UNAVAILABLE);
        } catch (ExecutionException exception) {
            // Only the type is logged: provider messages could echo request details.
            log.warn("Voice transcription failed: " + exception.getCause().getClass().getSimpleName());
            throw new ServiceUnavailableException(UNAVAILABLE);
        }
    }

    /**
     * Keeps the configured model, timeout and retries of the OpenAI-compatible client: merging options built from
     * scratch would replace the configured model with the library default.
     */
    static AudioTranscriptionOptions options(TranscriptionModel model) {
        OpenAiAudioTranscriptionOptions.Builder builder = OpenAiAudioTranscriptionOptions.builder();
        if (model instanceof OpenAiAudioTranscriptionModel openAi) {
            builder.from(openAi.getOptions());
        }
        return builder.language(LANGUAGE).prompt(PROMPT_HINT).build();
    }

    private static String clean(AudioTranscriptionResponse response) {
        AudioTranscription result = response == null ? null : response.getResult();
        String text = result == null || result.getOutput() == null ? "" : result.getOutput().strip();
        // Whisper echoes the prompt hint when the audio has no speech.
        if (text.isEmpty() || text.strip().equalsIgnoreCase(PROMPT_HINT)) {
            throw new BadRequestException(UNINTELLIGIBLE);
        }
        return text;
    }
}
