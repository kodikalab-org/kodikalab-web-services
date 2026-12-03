package com.kodika.kodikalab.knowledge;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/** La configuración real (application.yaml y la de pruebas) enlaza con las propiedades del conocimiento. */
@SpringBootTest(classes = KnowledgeConfig.class)
class KnowledgePropertiesBindingTests {
    @Autowired
    KnowledgeProperties properties;

    @Test
    void testsDoNotIndexTheFaqAtStartupAndTheDefaultsAreTheDocumentedOnes() {
        assertThat(properties.faq().indexOnStartup()).isFalse();
        assertThat(properties.dimensions()).isEqualTo(512);
        assertThat(properties.tableName()).isEqualTo("fragmento_conocimiento");
        assertThat(properties.schemaName()).isEqualTo("public");
        assertThat(properties.maxPages()).isEqualTo(300);
        assertThat(properties.maxChunks()).isEqualTo(3000);
    }
}
