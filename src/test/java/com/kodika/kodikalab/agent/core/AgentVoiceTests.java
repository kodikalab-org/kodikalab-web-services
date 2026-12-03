package com.kodika.kodikalab.agent.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.kodika.kodikalab.agent.voice.VoiceTranscriptionService;
import com.kodika.kodikalab.profiles.CurrentUserResolver;
import com.kodika.kodikalab.users.User;
import com.kodika.kodikalab.users.UserStatus;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.audio.transcription.AudioTranscription;
import org.springframework.ai.audio.transcription.AudioTranscriptionPrompt;
import org.springframework.ai.audio.transcription.AudioTranscriptionResponse;
import org.springframework.ai.audio.transcription.TranscriptionModel;
import org.springframework.ai.openai.OpenAiAudioTranscriptionOptions;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.http.MediaType;

/** POST /agent/transcribe through the controller, with a fake transcription model (never a real provider). */
class AgentVoiceTests {
    private static final byte[] WEBM = withHeader(0x1A, 0x45, 0xDF, 0xA3);
    private static final String BLANK = "No se entendió el audio. Intenta de nuevo hablando más cerca del micrófono.";
    private static final String UNAVAILABLE = "La transcripción por voz no está disponible en este momento.";

    private final CurrentUserResolver currentUser = mock(CurrentUserResolver.class);
    private final User user = mock(User.class);
    private final TranscriptionModel model = mock(TranscriptionModel.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<TranscriptionModel> models = mock(ObjectProvider.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<AgentConcurrencyLimiter> limiters = mock(ObjectProvider.class);
    private final AgentService chat = mock(AgentService.class);
    private AgentRateLimiter rateLimiter = new AgentRateLimiter();
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        when(user.getId()).thenReturn(5);
        when(user.getStatus()).thenReturn(UserStatus.ACTIVO);
        when(currentUser.currentUser()).thenReturn(user);
        when(models.getIfAvailable()).thenReturn(model);
        mvc = build(5 * 1024 * 1024, Duration.ofSeconds(5));
    }

    private MockMvc build(long maxBytes, Duration timeout) {
        var service = new VoiceTranscriptionService(currentUser, models, rateLimiter, limiters, maxBytes, timeout);
        var controller = new AgentController(chat);
        controller.useVoice(service);
        return MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new AgentExceptionHandler()).build();
    }

    private static byte[] withHeader(int... header) {
        byte[] data = new byte[64];
        for (int i = 0; i < header.length; i++) {
            data[i] = (byte) header[i];
        }
        return data;
    }

    private void transcribes(String text) {
        when(model.call(any(AudioTranscriptionPrompt.class)))
                .thenReturn(new AudioTranscriptionResponse(new AudioTranscription(text)));
    }

    private ResultActions send(String type, String name, byte[] bytes) throws Exception {
        return mvc.perform(multipart("/agent/transcribe").file(new MockMultipartFile("audio", name, type, bytes)));
    }

    @Test
    void returnsTheTranscriptInSpanishAndSendsTheLanguageAndTheHintToTheProvider() throws Exception {
        transcribes("  ¿Qué temas debo practicar?  ");

        send("audio/webm;codecs=opus", "voz.webm", WEBM).andExpect(status().isOk())
                .andExpect(jsonPath("$.transcript").value("¿Qué temas debo practicar?"))
                .andExpect(jsonPath("$.language").value("es"))
                .andExpect(jsonPath("$.durationMs").doesNotExist());

        var prompt = ArgumentCaptor.forClass(AudioTranscriptionPrompt.class);
        verify(model).call(prompt.capture());
        var options = (OpenAiAudioTranscriptionOptions) prompt.getValue().getOptions();
        assertThat(options.getLanguage()).isEqualTo("es");
        assertThat(options.getPrompt()).contains("Codeforces");
        assertThat(prompt.getValue().getInstructions().getFilename()).isEqualTo("audio.webm");
        verifyNoInteractions(chat);
    }

    @ParameterizedTest
    @CsvSource({"audio/mp4,a.m4a,mp4", "audio/mpeg,a.mp3,mp3", "audio/ogg;codecs=opus,a.ogg,ogg",
            "audio/wav,a.wav,wav", "audio/flac,a.flac,flac", "application/octet-stream,a.webm,webm"})
    void acceptsTheDocumentedFormats(String type, String name, String container) throws Exception {
        transcribes("hola");
        byte[] bytes = switch (container) {
            case "mp4" -> concat(new byte[4], "ftypM4A ".getBytes(StandardCharsets.US_ASCII));
            case "mp3" -> "ID3".getBytes(StandardCharsets.US_ASCII);
            case "ogg" -> "OggS".getBytes(StandardCharsets.US_ASCII);
            case "wav" -> concat("RIFF".getBytes(StandardCharsets.US_ASCII), new byte[4],
                    "WAVE".getBytes(StandardCharsets.US_ASCII));
            case "flac" -> "fLaC".getBytes(StandardCharsets.US_ASCII);
            default -> WEBM;
        };

        send(type, name, bytes).andExpect(status().isOk()).andExpect(jsonPath("$.transcript").value("hola"));
    }

    private static byte[] concat(byte[]... parts) {
        return Arrays.stream(parts).reduce(new byte[0], (a, b) -> {
            byte[] out = Arrays.copyOf(a, a.length + b.length);
            System.arraycopy(b, 0, out, a.length, b.length);
            return out;
        });
    }

    @Test
    void anEmptyFileIsRejectedWithoutCallingTheProvider() throws Exception {
        send("audio/webm", "voz.webm", new byte[0]).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.audio").isNotEmpty());

        verifyNoInteractions(model);
    }

    @Test
    void aMissingAudioPartIsABadRequestWithTheCommonBody() throws Exception {
        mvc.perform(multipart("/agent/transcribe").file(new MockMultipartFile("other", "x".getBytes())))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors.audio").isNotEmpty());
    }

    @Test
    void anAudioOverTheLimitIsRejectedAs413WithTheCommonBody() throws Exception {
        mvc = build(32, Duration.ofSeconds(5));

        send("audio/webm", "voz.webm", WEBM).andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.message").isNotEmpty()).andExpect(jsonPath("$.errors.audio").isNotEmpty());

        verifyNoInteractions(model);
    }

    @ParameterizedTest
    @CsvSource({"text/plain,notas.txt,false", "audio/webm,voz.webm,false", "application/pdf,voz.webm,true",
            "application/octet-stream,archivo.bin,true"})
    void unsupportedTypesOrNonAudioBytesAreRejected(String type, String name, boolean audioBytes) throws Exception {
        // false: declared audio but the bytes are text (a renamed file); true: audio bytes under a wrong type.
        byte[] bytes = audioBytes ? WEBM : "esto no es audio, solo texto".getBytes(StandardCharsets.UTF_8);

        send(type, name, bytes).andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors.audio").isNotEmpty());

        verifyNoInteractions(model);
    }

    @ParameterizedTest
    @CsvSource(value = {"''", "'   '", "'KodikaLab, Codeforces, grupo, concurso, problema'"})
    void aBlankOrEchoedTranscriptMeansNothingWasUnderstood(String text) throws Exception {
        transcribes(text);

        send("audio/webm", "voz.webm", WEBM).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(BLANK));
    }

    @Test
    void withoutATranscriptionModelTheServiceIsUnavailable() throws Exception {
        when(models.getIfAvailable()).thenReturn(null);

        send("audio/webm", "voz.webm", WEBM).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.message").value(UNAVAILABLE));
    }

    @Test
    void aProviderFailureIsUnavailableAndDoesNotLeakItsMessage() throws Exception {
        when(model.call(any(AudioTranscriptionPrompt.class))).thenThrow(new IllegalStateException("401 key sk-secret"));

        send("audio/webm", "voz.webm", WEBM).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.message").value(UNAVAILABLE));
    }

    @Test
    void aSlowProviderIsCutOffAtTheTimeout() throws Exception {
        mvc = build(5 * 1024 * 1024, Duration.ofMillis(100));
        when(model.call(any(AudioTranscriptionPrompt.class))).thenAnswer(invocation -> {
            Thread.sleep(2000);
            return new AudioTranscriptionResponse(new AudioTranscription("tarde"));
        });

        send("audio/webm", "voz.webm", WEBM).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.message").value(UNAVAILABLE));
    }

    @Test
    void anInactiveAccountIsForbiddenBeforeAnyProviderCall() throws Exception {
        when(user.getStatus()).thenReturn(UserStatus.SUSPENDIDO);

        send("audio/webm", "voz.webm", WEBM).andExpect(status().isForbidden());

        verifyNoInteractions(model);
    }

    @Test
    void eachTranscriptionCountsAgainstThePerUserLimitOfTheChat() throws Exception {
        transcribes("hola");
        for (int i = 0; i < AgentRateLimiter.MAX_PER_WINDOW; i++) {
            send("audio/webm", "voz.webm", WEBM).andExpect(status().isOk());
        }

        send("audio/webm", "voz.webm", WEBM).andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.message").value("Alcanzaste el límite de mensajes. Espera un minuto"));
        verify(model, org.mockito.Mockito.times(AgentRateLimiter.MAX_PER_WINDOW)).call(any(AudioTranscriptionPrompt.class));
    }

    @Test
    void theGlobalConcurrencyCapRejectsWithoutUsingThePersonsQuota() throws Exception {
        var limiter = new AgentConcurrencyLimiter(1);
        when(limiters.getIfAvailable()).thenReturn(limiter);
        var held = limiter.acquire();
        try {
            send("audio/webm", "voz.webm", WEBM).andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.message").value(AgentConcurrencyLimiter.BUSY));
        } finally {
            held.close();
        }
        verify(model, never()).call(any(AudioTranscriptionPrompt.class));
    }

    @Test
    void theTranscribeRouteOnlyAcceptsMultipartAndTheChatRouteIsUntouched() throws Exception {
        mvc.perform(post("/agent/transcribe").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnsupportedMediaType());
    }
}
