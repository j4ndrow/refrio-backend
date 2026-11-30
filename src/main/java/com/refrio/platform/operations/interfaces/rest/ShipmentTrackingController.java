package com.refrio.platform.operations.interfaces.rest;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.refrio.platform.iam.domain.model.AuthenticatedUser;
import com.refrio.platform.operations.application.ShipmentTrackingService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/operations/shipments")
public class ShipmentTrackingController {
    private final ShipmentTrackingService service;

    public ShipmentTrackingController(ShipmentTrackingService service) { this.service = service; }

    public record LocationInput(@NotNull Double latitude, @NotNull Double longitude,
                                @NotBlank @Size(max=250) String label) {}

    @PostMapping("/{id}/location")
    public ObjectNode update(@PathVariable String id, @Valid @RequestBody LocationInput input,
                             @AuthenticationPrincipal AuthenticatedUser actor) {
        return service.update(id, input.latitude(), input.longitude(), input.label(), actor);
    }
}
