package com.refrio.platform.iam;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import java.util.Map;
import java.util.UUID;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {
    "app.bootstrap.allow-supervisor-registration=false",
    "app.bootstrap.allow-operator-registration=true",
    "REFRIO_SUPERVISOR_INVITATION_CODE=supervisor-test-code",
    "REFRIO_OPERATOR_INVITATION_CODE=operator-test-code"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PublicOperatorRegistrationIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;

    @Test
    void publicRolesCanRegisterWithoutInvitationAndSupervisorRemainsProtected() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String operator = "oper-" + suffix;
        String retail = "retail-" + suffix;
        String supervisor = "super-" + suffix;

        register(operator, "Operario", 201);
        register(retail, "Minorista", 201);
        register(supervisor, "Supervisor", 400);
        register(operator, "Operario", 400);

        assertSession(operator, "Operario");
        assertSession(retail, "Minorista");
    }

    private void register(String username, String role, int expectedStatus) throws Exception {
        String body = mapper.writeValueAsString(Map.of(
            "username", username, "email", username + "@example.org",
            "password", "test-password-123", "firstName", "Ana", "lastName", "Rios",
            "role", role, "subscriptionPlan", "Empresarial", "sede", "Lima"));
        mvc.perform(post("/api/users").contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().is(expectedStatus));
    }

    private void assertSession(String username, String role) throws Exception {
        String login = mapper.writeValueAsString(Map.of("username", username, "password", "test-password-123"));
        String response = mvc.perform(post("/api/session").contentType(MediaType.APPLICATION_JSON).content(login))
            .andExpect(status().isOk()).andExpect(jsonPath("$.role").value(role))
            .andReturn().getResponse().getContentAsString();
        String token = mapper.readTree(response).path("token").asText();
        assertFalse(token.isBlank());
        mvc.perform(get("/api/session").header("Authorization", "Bearer " + token))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.username").value(username))
            .andExpect(jsonPath("$.role").value(role))
            .andExpect(jsonPath("$.subscriptionPlan").value("Basico"))
            .andExpect(jsonPath("$.password").doesNotExist());
    }
}
