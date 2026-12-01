package com.refrio.platform.iam.application.commands;
import com.refrio.platform.iam.application.RegistrationValidationException;
import com.refrio.platform.iam.domain.model.valueobjects.*;
import java.util.LinkedHashMap;
import java.util.Map;
import java.nio.charset.StandardCharsets;
public record RegisterUserCommand(String username,String email,String password,String firstName,
             String lastName,String role,String subscriptionPlan,String sede) {
    public RegisterUserCommand {
        Map<String,String> errors=new LinkedHashMap<>();
        if(firstName==null||firstName.isBlank()) errors.put("firstName","FIRST_NAME_REQUIRED");
        else if(firstName.trim().length()>120) errors.put("firstName","FIRST_NAME_LENGTH");
        if(lastName==null||lastName.isBlank()) errors.put("lastName","LAST_NAME_REQUIRED");
        else if(lastName.trim().length()>120) errors.put("lastName","LAST_NAME_LENGTH");
        if(username==null||!username.trim().matches("[A-Za-z0-9._-]{3,40}")) errors.put("username","USERNAME_INVALID");
        if(email==null||email.trim().length()>254||!email.trim().matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")) errors.put("email","EMAIL_INVALID");
        if(password==null||password.length()<8) errors.put("password","PASSWORD_SHORT");
        else if(password.getBytes(StandardCharsets.UTF_8).length>72) errors.put("password","PASSWORD_LONG");
        if(role!=null&&!java.util.Set.of("Supervisor","Operario","Minorista").contains(role)) errors.put("role","ROLE_INVALID");
        if(sede!=null&&sede.trim().length()>160) errors.put("sede","SEDE_LENGTH");
        if(!errors.isEmpty()) throw new RegistrationValidationException(errors);
        username=new Username(username).value();email=new EmailAddress(email).value();
        firstName=firstName.trim();lastName=lastName.trim();sede=sede==null?"":sede.trim();
        role=role==null?"Minorista":role;
    }
}
