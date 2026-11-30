package com.refrio.platform.iam.interfaces.rest;

import com.refrio.platform.iam.application.DemoPlanService;
import com.refrio.platform.iam.domain.model.AuthenticatedUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/iam/users/me/demo-plan")
public class DemoPlanController {
    private final DemoPlanService service;
    public DemoPlanController(DemoPlanService service) { this.service = service; }

    public record Selection(@NotBlank @Size(max = 30) String plan) {}

    @PostMapping
    public Map<String, String> select(@AuthenticationPrincipal AuthenticatedUser actor,
                                      @Valid @RequestBody Selection selection) {
        return Map.of("plan", service.select(actor, selection.plan()), "mode", "SIMULATED");
    }
}
