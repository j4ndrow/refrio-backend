package com.refrio.platform.operations;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.refrio.platform.iam.domain.model.AuthenticatedUser;
import com.refrio.platform.operations.application.ShipmentTrackingService;
import com.refrio.platform.shared.application.compatibility.DocumentRepository;
import com.refrio.platform.shared.domain.DomainException;
import com.refrio.platform.shared.domain.ForbiddenOperationException;
import com.refrio.platform.shared.domain.repositories.UnitOfWorkLock;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ShipmentTrackingServiceTest {
    private final DocumentRepository documents = mock(DocumentRepository.class);
    private final UnitOfWorkLock mutex = mock(UnitOfWorkLock.class);
    private final ShipmentTrackingService service = new ShipmentTrackingService(documents, mutex);
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void onlyAuthorizedStaffCanSendValidPositions() {
        var retailer = new AuthenticatedUser(1L, "retail", "Minorista");
        var operator = new AuthenticatedUser(2L, "operator", "Operario");
        assertThrows(ForbiddenOperationException.class, () -> service.update("ENV-1", -12.0, -77.0, "Lima", retailer));
        assertThrows(DomainException.class, () -> service.update("ENV-1", 91.0, -77.0, "Lima", operator));
        assertThrows(DomainException.class, () -> service.update("ENV-1", -12.0, -77.0, "", operator));
        verify(documents, never()).put(anyString(), any());
    }

    @Test
    void storesLastActualPositionWithoutReplacingShipmentFields() {
        var operator = new AuthenticatedUser(2L, "operator", "Operario");
        ObjectNode shipment = mapper.createObjectNode().put("id", "ENV-1")
            .put("status", "In Transit").put("route", "Lima → Callao");
        when(documents.get("shipments", "ENV-1")).thenReturn(shipment);
        when(documents.object()).thenAnswer(invocation -> mapper.createObjectNode());
        ObjectNode result = service.update("ENV-1", -12.05, -77.04, "Lima", operator);
        assertEquals(-12.05, result.path("latitude").asDouble());
        assertFalse(result.path("updatedAt").asText().isBlank());
        assertEquals("MANUAL", result.path("source").asText());
        assertEquals("Lima", result.path("label").asText());
        assertEquals("Lima → Callao", shipment.path("route").asText());
        assertEquals(-77.04, shipment.path("location").path("longitude").asDouble());
        assertEquals("2", shipment.path("trackingOperatorId").asText());
        verify(mutex).acquire();
        verify(documents).put("shipments", shipment);
    }

    @Test
    void anotherOperatorCannotChangeAnAssignedShipment() {
        ObjectNode shipment = mapper.createObjectNode().put("id", "ENV-2").put("trackingOperatorId", "3");
        when(documents.get("shipments", "ENV-2")).thenReturn(shipment);
        assertThrows(ForbiddenOperationException.class, () ->
            service.update("ENV-2", -12.05, -77.04, "Lima", new AuthenticatedUser(2L, "other", "Operario")));
        verify(documents, never()).put(anyString(), any());
    }
}
