package com.refrio.platform.iam.application;
import com.refrio.platform.shared.domain.DomainException;
import java.util.Map;
public class RegistrationValidationException extends DomainException {
    private final Map<String,String> fields;
    public RegistrationValidationException(Map<String,String> fields) {
        super("Registration validation failed");
        this.fields=Map.copyOf(fields);
    }
    public Map<String,String> fields(){return fields;}
}
