package com.refrio.platform.iam.interfaces.rest;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.refrio.platform.iam.application.PlanRequestService;
import com.refrio.platform.iam.domain.model.AuthenticatedUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/iam/users/me/plan-requests")
public class PlanRequestController {
    private final PlanRequestService service;

    public PlanRequestController(PlanRequestService service) { this.service = service; }

    public record Request(@NotBlank @Size(max=30) String plan,
                          @NotBlank @Size(max=10) String billing) {}

    @GetMapping
    public ArrayNode mine(@AuthenticationPrincipal AuthenticatedUser actor) {
        return service.mine(actor);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ObjectNode request(@AuthenticationPrincipal AuthenticatedUser actor,
                              @Valid @RequestBody Request request) {
        return service.request(actor, request.plan(), request.billing());
    }
}
