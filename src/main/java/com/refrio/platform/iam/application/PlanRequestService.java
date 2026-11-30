package com.refrio.platform.iam.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.refrio.platform.iam.domain.model.AuthenticatedUser;
import com.refrio.platform.shared.application.compatibility.DocumentRepository;
import com.refrio.platform.shared.domain.DomainException;
import com.refrio.platform.shared.domain.repositories.UnitOfWorkLock;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;

@Service
public class PlanRequestService {
    private static final String RESOURCE = "plan-requests";
    private final DocumentRepository documents;
    private final UnitOfWorkLock mutex;

    public PlanRequestService(DocumentRepository documents, UnitOfWorkLock mutex) {
        this.documents = documents;
        this.mutex = mutex;
    }

    @Transactional(readOnly = true)
    public ArrayNode mine(AuthenticatedUser actor) {
        ArrayNode result = documents.array();
        for (JsonNode request : documents.all(RESOURCE)) {
            if (request.path("userId").asLong() == actor.id()) result.add(request);
        }
        return result;
    }

    @Transactional
    public ObjectNode request(AuthenticatedUser actor, String plan, String billing) {
        if (plan == null || billing == null || !Set.of("Profesional", "Empresarial").contains(plan)
                || !Set.of("monthly", "yearly").contains(billing)) {
            throw new DomainException("Selecciona un plan y periodo válidos");
        }
        mutex.acquire();
        for (JsonNode existing : documents.all(RESOURCE)) {
            if (existing.path("userId").asLong() == actor.id()
                    && plan.equals(existing.path("plan").asText())
                    && billing.equals(existing.path("billing").asText())
                    && "PENDING".equals(existing.path("status").asText())) {
                return documents.copy(existing);
            }
        }
        ObjectNode request = documents.object();
        request.put("id", UUID.randomUUID().toString());
        request.put("userId", actor.id());
        request.put("plan", plan);
        request.put("billing", billing);
        request.put("status", "PENDING");
        request.put("createdAt", Instant.now().toString());
        documents.put(RESOURCE, request);
        return request;
    }
}
