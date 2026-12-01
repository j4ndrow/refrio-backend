package com.refrio.platform.iam;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import java.util.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
@SpringBootTest(properties={"app.bootstrap.allow-operator-registration=true","app.bootstrap.allow-supervisor-registration=false"})
@AutoConfigureMockMvc @ActiveProfiles("test")
class RegistrationValidationIntegrationTest {
 @Autowired MockMvc mvc; @Autowired ObjectMapper mapper;
 private Map<String,String> valid(){
  String name="test-"+UUID.randomUUID().toString().substring(0,8);
  return new HashMap<>(Map.of("username",name,"email",name+"@example.org","password","abcdefgh","firstName","Ana","lastName","Ríos","role","Operario","sede","Lima"));
 }
 @Test void invalidFieldsAreReturnedTogether() throws Exception {
  var body=valid();body.putAll(Map.of("firstName"," ","lastName","x".repeat(121),"username","a b","email","ana@local","password","123","role","ROOT","sede","x".repeat(161)));
  mvc.perform(post("/api/users").contentType(MediaType.APPLICATION_JSON).header("Accept-Language","es").content(mapper.writeValueAsString(body)))
   .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("REGISTRATION_VALIDATION"))
   .andExpect(jsonPath("$.fieldErrors.firstName").value("FIRST_NAME_REQUIRED"))
   .andExpect(jsonPath("$.fieldErrors.lastName").value("LAST_NAME_LENGTH"))
   .andExpect(jsonPath("$.fieldErrors.username").value("USERNAME_INVALID"))
   .andExpect(jsonPath("$.fieldErrors.email").value("EMAIL_INVALID"))
   .andExpect(jsonPath("$.fieldErrors.password").value("PASSWORD_SHORT"))
   .andExpect(jsonPath("$.fieldErrors.role").value("ROLE_INVALID"))
   .andExpect(jsonPath("$.fieldErrors.sede").value("SEDE_LENGTH"))
   .andExpect(jsonPath("$.fieldMessages.password").value("La contraseña debe tener al menos 8 caracteres."));
 }
 @Test void rejectsLongUtf8PasswordAndIdentifiesDuplicates() throws Exception {
  var body=valid();body.put("password","é".repeat(37));
  mvc.perform(post("/api/users").contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body)))
   .andExpect(status().isBadRequest()).andExpect(jsonPath("$.fieldErrors.password").value("PASSWORD_LONG"));
  body.put("password","abcdefgh");body.remove("sede");
  mvc.perform(post("/api/users").contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body))).andExpect(status().isCreated());
  mvc.perform(post("/api/users").contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body)))
   .andExpect(status().isBadRequest()).andExpect(jsonPath("$.fieldErrors.username").value("USERNAME_TAKEN"))
   .andExpect(jsonPath("$.fieldErrors.email").value("EMAIL_TAKEN"));
 }
}
