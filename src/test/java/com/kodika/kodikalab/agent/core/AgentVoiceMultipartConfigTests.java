package com.kodika.kodikalab.agent.core;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.util.unit.DataSize;

/** The servlet limit must admit a 5 MB voice clip; a duplicated multipart key would silently drop one limit. */
class AgentVoiceMultipartConfigTests {
    @Test
    void theEffectiveMultipartLimitsAdmitAVoiceClipAndTheYamlHasASingleBlock() throws Exception {
        // SnakeYAML rejects duplicate keys, so a second `multipart:` block fails here.
        PropertySource<?> yaml = new YamlPropertySourceLoader()
                .load("application", new ClassPathResource("application.yaml")).getFirst();

        long file = DataSize.parse(String.valueOf(yaml.getProperty("spring.servlet.multipart.max-file-size")))
                .toBytes();
        long request = DataSize.parse(String.valueOf(yaml.getProperty("spring.servlet.multipart.max-request-size")))
                .toBytes();

        assertThat(file).isGreaterThanOrEqualTo(5L * 1024 * 1024);
        assertThat(request).isGreaterThanOrEqualTo(file);
    }
}
