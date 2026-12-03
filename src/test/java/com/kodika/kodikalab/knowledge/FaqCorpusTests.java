package com.kodika.kodikalab.knowledge;

import static org.assertj.core.api.Assertions.assertThat;

import com.kodika.kodikalab.knowledge.dto.FaqResult;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/** El corpus versionado de preguntas frecuentes (src/main/resources/knowledge/faq). */
class FaqCorpusTests {
    private final FaqCatalog catalog = new FaqCatalog();

    @Test
    void hasBetweenThirtyAndFiftyQuestionsEachWithItsAnswer() {
        List<FaqCatalog.FaqEntry> entries = catalog.files().stream().flatMap(file -> file.entries().stream()).toList();

        assertThat(entries).hasSizeBetween(30, 50);
        assertThat(entries).allSatisfy(entry -> {
            assertThat(entry.question()).startsWith("¿").contains("?");
            assertThat(entry.answer().length()).isBetween(80, 1500);
        });
        assertThat(entries).extracting(FaqCatalog.FaqEntry::question).doesNotHaveDuplicates();
    }

    @Test
    void everyFileIsUtf8WithoutBomOrBrokenAccents() throws IOException {
        Resource[] files = new PathMatchingResourcePatternResolver().getResources(FaqCatalog.PATTERN);

        assertThat(files).isNotEmpty();
        for (Resource file : files) {
            byte[] bytes = file.getContentAsByteArray();
            assertThat(bytes[0] & 0xFF).as(file.getFilename() + " BOM").isNotEqualTo(0xEF);
            String text = new String(bytes, StandardCharsets.UTF_8);
            assertThat(text).as(file.getFilename()).doesNotContain("Ã", "\uFFFD").contains("¿").contains("é");
        }
    }

    @Test
    void thePlatformQuestionsCanBeFoundByTheirOwnWords() {
        List<FaqResult> join = catalog.keywordSearch("cómo me uno a un grupo", 3);
        assertThat(join).isNotEmpty();
        assertThat(join.get(0).question()).isEqualTo("¿Cómo me uno a un grupo?");

        assertThat(catalog.keywordSearch("olvidé mi contraseña", 3).get(0).question())
                .isEqualTo("¿Qué hago si olvidé mi contraseña?");
        assertThat(catalog.keywordSearch("receta de pastel de chocolate", 3)).isEmpty();
    }

    @Test
    void theOverviewRanksFirstForHowToUseThePlatformForBothRoles() {
        List<FaqResult> results = catalog.keywordSearch("¿Cómo uso KodikaLab?", 3);

        assertThat(results).extracting(FaqResult::question).startsWith(
                "¿Cómo uso KodikaLab? ¿Qué puedo hacer en KodikaLab? (practicante)",
                "¿Cómo uso KodikaLab? ¿Qué puedo hacer en KodikaLab? (coach)");
        assertThat(results.get(0).score()).isGreaterThan(results.get(2).score());
        assertThat(catalog.keywordSearch("¿Qué puedo hacer en KodikaLab?", 2))
                .allSatisfy(result -> assertThat(result.source()).isEqualTo("faq/inicio.md"));
    }

    @Test
    void doesNotNameMenusOrButtonsThatTheApplicationDoesNotHave() {
        String all = catalog.files().stream().map(FaqCatalog.FaqFile::content).reduce("", String::concat);

        assertThat(all).doesNotContain("«Asistente» en el menú", "Nueva conversación", "«¿Cómo uso KodikaLab?»",
                "«Ranking» desde el menú", "«Progreso por tema» desde el menú", "pulsa «Iniciar sesión»",
                "Guardar prioridad", "últimos 30 días");
    }

    @Test
    void doesNotDescribeFeaturesThatDoNotExist() {
        String all = catalog.files().stream().map(FaqCatalog.FaqFile::content).reduce("", String::concat).toLowerCase();

        assertThat(all).doesNotContain("notificaciones", "docker", "chat entre", "pagos", "suscripción");
    }
}
