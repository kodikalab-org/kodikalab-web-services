package com.kodika.kodikalab.config;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Uptime monitors call this endpoint without credentials, with GET or HEAD. */
@SpringBootTest
@AutoConfigureMockMvc
class HealthEndpointTests {
    @Autowired
    MockMvc mvc;

    @Test
    void getAnswersUpWithoutAToken() throws Exception {
        mvc.perform(get("/health"))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"status\":\"UP\"}"));
    }

    @Test
    void headAnswersOkWithoutAToken() throws Exception {
        mvc.perform(head("/health")).andExpect(status().isOk());
    }

    @Test
    void anInvalidTokenIsIgnored() throws Exception {
        mvc.perform(get("/health").header("Authorization", "Bearer not-a-token"))
                .andExpect(status().isOk());
    }

    @Test
    void writingMethodsStillRequireAuthentication() throws Exception {
        mvc.perform(post("/health")).andExpect(status().isUnauthorized());
    }
}
