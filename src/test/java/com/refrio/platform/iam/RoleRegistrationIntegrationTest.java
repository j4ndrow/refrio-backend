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
    "app.bootstrap.allow-operator-registration=false",
    "REFRIO_SUPERVISOR_INVITATION_CODE=supervisor-test-code",
    "REFRIO_OPERATOR_INVITATION_CODE=operator-test-code"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class RoleRegistrationIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;

    @Test
    void registrationProtectsStaffRolesAndStartsOnBasicPlan() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String supervisor = "super-" + suffix;
        String operator = "oper-" + suffix;
        String retail = "retail-" + suffix;

        mvc.perform(post("/api/users").contentType(MediaType.APPLICATION_JSON)
            .content(registration(supervisor, "Supervisor", "")))
            .andExpect(status().isBadRequest());
        mvc.perform(post("/api/users").contentType(MediaType.APPLICATION_JSON)
            .content(registration(supervisor, "Supervisor", "operator-test-code")))
            .andExpect(status().isBadRequest());
        mvc.perform(post("/api/users").contentType(MediaType.APPLICATION_JSON)
            .content(registration(supervisor, "Supervisor", "supervisor-test-code")))
            .andExpect(status().isCreated());

        mvc.perform(post("/api/users").contentType(MediaType.APPLICATION_JSON)
            .content(registration(operator, "Operario", "")))
            .andExpect(status().isBadRequest());
        mvc.perform(post("/api/users").contentType(MediaType.APPLICATION_JSON)
            .content(registration(operator, "Operario", "operator-test-code")))
            .andExpect(status().isCreated());
        mvc.perform(post("/api/users").contentType(MediaType.APPLICATION_JSON)
            .content(registration(retail, "Minorista", "")))
            .andExpect(status().isCreated());

        assertSession(supervisor, "Supervisor");
        assertSession(operator, "Operario");
        assertSession(retail, "Minorista");
    }

    private String registration(String username, String role, String code) throws Exception {
        return mapper.writeValueAsString(Map.of(
            "username", username, "email", username + "@example.org",
            "password", "test-password-123", "firstName", "Ana", "lastName", "Rios",
            "role", role, "subscriptionPlan", "Empresarial", "sede", "Lima",
            "invitationCode", code));
    }

    private void assertSession(String username, String role) throws Exception {
        String login = mapper.writeValueAsString(Map.of("username", username, "password", "test-password-123"));
        String body = mvc.perform(post("/api/session").contentType(MediaType.APPLICATION_JSON).content(login))
            .andExpect(status().isOk()).andExpect(jsonPath("$.role").value(role))
            .andReturn().getResponse().getContentAsString();
        String token = mapper.readTree(body).path("token").asText();
        assertFalse(token.isBlank());
        mvc.perform(get("/api/session").header("Authorization", "Bearer " + token))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.subscriptionPlan").value("Basico"))
            .andExpect(jsonPath("$.password").doesNotExist());
    }
}
