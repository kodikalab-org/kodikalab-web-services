package com.kodika.kodikalab.knowledge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.kodika.kodikalab.common.exception.ConflictException;
import com.kodika.kodikalab.common.exception.FieldValidationException;
import com.kodika.kodikalab.common.exception.ForbiddenException;
import com.kodika.kodikalab.common.exception.NotFoundException;
import com.kodika.kodikalab.knowledge.dto.KnowledgeDocumentResponse;
import com.kodika.kodikalab.profiles.CurrentUserResolver;
import com.kodika.kodikalab.users.Role;
import com.kodika.kodikalab.users.User;
import com.kodika.kodikalab.users.UserStatus;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

class KnowledgeDocumentServiceTests {
    private static final String TEXT = "La programacion dinamica descompone un problema en subproblemas que se repiten "
            + "y guarda sus resultados para no calcularlos otra vez.";

    private final InMemoryKnowledgeRepository repository = new InMemoryKnowledgeRepository();
    private final CurrentUserResolver users = mock(CurrentUserResolver.class);
    private final KnowledgeDocumentService service = new KnowledgeDocumentService(repository, users,
            new KnowledgeProperties(64, "fragmento_conocimiento", true, 0.35, 1, 3000));

    private static User user(int id, String name, Role role) {
        User user = new User();
        user.setId(id);
        user.setFullName(name);
        user.setRole(role);
        user.setStatus(UserStatus.ACTIVO);
        return user;
    }

    private static MultipartFile pdf(String name, byte[] content) {
        return new MockMultipartFile("file", name, "application/pdf", content);
    }

    @BeforeEach
    void coach() {
        when(users.currentUser()).thenReturn(user(7, "Coach Uno", Role.COACH));
    }

    private KnowledgeDocumentResponse upload() {
        return service.upload(pdf("dp.pdf", TestPdf.of(TEXT, TEXT + " Segunda pagina.")), "Guia de DP",
                List.of("Programación dinámica"), "INTERMEDIO");
    }

    @Test
    void aCoachUploadsAPdfAndItsChunksCarryTheMetadata() {
        KnowledgeDocumentResponse response = upload();

        assertThat(response.type()).isEqualTo("RECURSO");
        assertThat(response.chunks()).isEqualTo(2);
        assertThat(response.difficulty()).isEqualTo("INTERMEDIO");
        assertThat(response.uploadedBy().id()).isEqualTo(7);
        assertThat(response.uploadedBy().fullName()).isEqualTo("Coach Uno");
        assertThat(response.ownedByMe()).isTrue();
        assertThat(repository.chunks).hasSize(2).allSatisfy(chunk -> {
            assertThat(chunk.getMetadata()).containsEntry("type", "RECURSO").containsEntry("difficulty", "INTERMEDIO")
                    .containsEntry("documentId", response.documentId()).containsEntry("uploadedBy", 7)
                    .containsEntry("topics", List.of("dp")).containsEntry("topicLabels", List.of("Programación dinámica"))
                    .containsEntry("source", "dp.pdf").containsKeys("contentHash", "page", "chunkIndex", "createdAt");
        });
    }

    @Test
    void topicsCanComeRepeatedOrCommaSeparated() {
        var errors = new java.util.LinkedHashMap<String, String>();

        assertThat(KnowledgeDocumentService.topicLabels(List.of("Grafos", "DP, Árboles", "grafos"), errors))
                .containsExactly("Grafos", "DP", "Árboles");
        assertThat(errors).isEmpty();
    }

    @Test
    void invalidFieldsAreRejectedWithTheirOwnMessages() {
        assertThatThrownBy(() -> service.upload(pdf("a.pdf", TestPdf.of(TEXT)), "ab", List.of(), "EXPERTO"))
                .isInstanceOfSatisfying(FieldValidationException.class, e -> assertThat(e.getErrors())
                        .containsKeys("title", "topics", "difficulty"));
        assertThat(repository.chunks).isEmpty();
    }

    @Test
    void aNonPdfIsRejectedEvenWithAPdfName() {
        assertThatThrownBy(() -> service.upload(pdf("a.pdf", "no soy un pdf".getBytes()), "Titulo", List.of("dp"), "AVANZADO"))
                .isInstanceOfSatisfying(FieldValidationException.class,
                        e -> assertThat(e.getErrors()).containsEntry("file", "Solo se admiten archivos PDF"));
        assertThatThrownBy(() -> service.upload(pdf("a.txt", TestPdf.of(TEXT)), "Titulo", List.of("dp"), "AVANZADO"))
                .isInstanceOfSatisfying(FieldValidationException.class, e -> assertThat(e.getErrors()).containsKey("file"));
    }

    @Test
    void anEmptyOrOversizedFileIsRejected() {
        assertThatThrownBy(() -> service.upload(pdf("a.pdf", new byte[0]), "Titulo", List.of("dp"), "AVANZADO"))
                .isInstanceOfSatisfying(FieldValidationException.class,
                        e -> assertThat(e.getErrors()).containsEntry("file", "Debe adjuntar un PDF"));
        MultipartFile huge = new MockMultipartFile("file", "big.pdf", "application/pdf", TestPdf.of(TEXT)) {
            @Override
            public long getSize() {
                return KnowledgeDocumentService.MAX_BYTES + 1;
            }
        };
        assertThatThrownBy(() -> service.upload(huge, "Titulo", List.of("dp"), "AVANZADO"))
                .isInstanceOfSatisfying(FieldValidationException.class,
                        e -> assertThat(e.getErrors().get("file")).contains("20 MB"));
    }

    @Test
    void aPdfWithoutExtractableTextIsRejected() {
        assertThatThrownBy(() -> service.upload(pdf("scan.pdf", TestPdf.of("", "")), "Escaneado", List.of("dp"), "AVANZADO"))
                .isInstanceOfSatisfying(FieldValidationException.class,
                        e -> assertThat(e.getErrors()).containsEntry("file", "El PDF no contiene texto extraíble"));
        assertThat(repository.chunks).isEmpty();
    }

    @Test
    void aPractitionerCannotUpload() {
        when(users.currentUser()).thenReturn(user(9, "Practicante", Role.PRACTICANTE));

        assertThatThrownBy(this::upload).isInstanceOf(ForbiddenException.class);
        assertThat(repository.chunks).isEmpty();
    }

    @Test
    void theSamePdfCannotBeLoadedTwice() {
        byte[] bytes = TestPdf.of(TEXT);
        service.upload(pdf("a.pdf", bytes), "Guia", List.of("dp"), "INTERMEDIO");

        assertThatThrownBy(() -> service.upload(pdf("copia.pdf", bytes), "Otra", List.of("dp"), "INTERMEDIO"))
                .isInstanceOf(ConflictException.class);
        assertThat(repository.chunks).hasSize(1);
    }

    @Test
    void ingestionIsAllOrNothingWhenAChunkFails() {
        repository.addsBeforeFailure = 0;

        assertThatThrownBy(this::upload).isInstanceOf(KnowledgeUnavailableException.class);

        assertThat(repository.chunks).isEmpty();
        assertThat(repository.operations).anyMatch(op -> op.startsWith("delete:"));
    }

    @Test
    void nothingIsStoredWhenEmbeddingsAreDown() {
        repository.embeddingsDown = true;

        assertThatThrownBy(this::upload).isInstanceOf(KnowledgeUnavailableException.class);

        assertThat(repository.chunks).isEmpty();
    }

    @Test
    void listingMarksOnlyTheOwnDocuments() {
        upload();
        when(users.currentUser()).thenReturn(user(8, "Coach Dos", Role.COACH));

        List<KnowledgeDocumentResponse> documents = service.list(KnowledgeType.RECURSO);

        assertThat(documents).hasSize(1);
        assertThat(documents.get(0).ownedByMe()).isFalse();
        assertThat(documents.get(0).uploadedBy().fullName()).isEqualTo("Coach Uno");
        assertThat(documents.get(0).chunks()).isEqualTo(2);
    }

    @Test
    void onlyTheUploaderDeletesADocument() {
        String id = upload().documentId();
        when(users.currentUser()).thenReturn(user(8, "Coach Dos", Role.COACH));

        assertThatThrownBy(() -> service.delete(id)).isInstanceOf(ForbiddenException.class);
        assertThat(repository.chunks).hasSize(2);

        when(users.currentUser()).thenReturn(user(7, "Coach Uno", Role.COACH));
        service.delete(id);
        assertThat(repository.chunks).isEmpty();
        assertThatThrownBy(() -> service.delete(id)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.delete("no-es-un-uuid")).isInstanceOf(NotFoundException.class);
    }
}
