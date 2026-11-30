package com.refrio.platform.iam;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.refrio.platform.iam.application.PlanRequestService;
import com.refrio.platform.iam.domain.model.AuthenticatedUser;
import com.refrio.platform.shared.application.compatibility.DocumentRepository;
import com.refrio.platform.shared.domain.DomainException;
import com.refrio.platform.shared.domain.repositories.UnitOfWorkLock;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PlanRequestServiceTest {
    @Test
    void listsOnlyRequestsBelongingToTheSignedInUser() {
        var mapper = new ObjectMapper();
        var documents = mock(DocumentRepository.class);
        var mutex = mock(UnitOfWorkLock.class);
        ArrayNode all = mapper.createArrayNode();
        all.addObject().put("id", "a").put("userId", 1);
        all.addObject().put("id", "b").put("userId", 2);
        when(documents.all("plan-requests")).thenReturn(all);
        when(documents.array()).thenAnswer(invocation -> mapper.createArrayNode());
        var service = new PlanRequestService(documents, mutex);
        var own = service.mine(new AuthenticatedUser(1L, "user", "Minorista"));
        assertEquals(1, own.size());
        assertEquals("a", own.get(0).path("id").asText());
        assertThrows(DomainException.class, () ->
            service.request(new AuthenticatedUser(1L, "user", "Minorista"), "Unknown", "monthly"));
    }
}
