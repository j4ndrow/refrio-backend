package com.refrio.platform.operations;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.refrio.platform.iam.domain.model.AuthenticatedUser;
import com.refrio.platform.operations.application.OperationsApplicationService;
import com.refrio.platform.shared.application.compatibility.DocumentRepository;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ShipmentVisibilityTest {
    @Test
    void operatorsSeeTheirOwnOrUnassignedShipmentsAndRetailersOnlyTheirOwn() {
        var mapper = new ObjectMapper();
        var documents = mock(DocumentRepository.class);
        when(documents.array()).thenAnswer(invocation -> mapper.createArrayNode());
        var service = new OperationsApplicationService(documents, null, null, null, null, null, null, null);
        ArrayNode shipments = mapper.createArrayNode();
        shipments.addObject().put("id", "mine").put("trackingOperatorId", "2").put("recipientId", "8");
        shipments.addObject().put("id", "other").put("trackingOperatorId", "3").put("recipientId", "9");
        shipments.addObject().put("id", "unassigned").put("recipientId", "8");

        ArrayNode operator = service.visible("shipments", shipments, new AuthenticatedUser(2L, "operator", "Operario"));
        assertEquals(2, operator.size());
        assertEquals("mine", operator.get(0).path("id").asText());
        assertEquals("unassigned", operator.get(1).path("id").asText());

        ArrayNode retailer = service.visible("shipments", shipments, new AuthenticatedUser(9L, "retail", "Minorista"));
        assertEquals(1, retailer.size());
        assertEquals("other", retailer.get(0).path("id").asText());
    }
}
