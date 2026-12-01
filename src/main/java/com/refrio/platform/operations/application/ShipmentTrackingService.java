package com.refrio.platform.operations.application;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.refrio.platform.iam.domain.model.AuthenticatedUser;
import com.refrio.platform.shared.application.compatibility.DocumentRepository;
import com.refrio.platform.shared.domain.DomainException;
import com.refrio.platform.shared.domain.ForbiddenOperationException;
import com.refrio.platform.shared.domain.repositories.UnitOfWorkLock;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.Instant;

@Service
public class ShipmentTrackingService {
    private final DocumentRepository documents;
    private final UnitOfWorkLock mutex;

    public ShipmentTrackingService(DocumentRepository documents, UnitOfWorkLock mutex) {
        this.documents = documents;
        this.mutex = mutex;
    }

    @Transactional
    public ObjectNode update(String shipmentId, Double latitude, Double longitude,
                             String label, AuthenticatedUser actor) {
        if (actor == null || !actor.warehouseStaff()) {
            throw new ForbiddenOperationException("Solo el equipo autorizado puede registrar la ubicación");
        }
        if (latitude == null || longitude == null || !Double.isFinite(latitude)
                || !Double.isFinite(longitude) || latitude < -90 || latitude > 90
                || longitude < -180 || longitude > 180
                || label == null || label.isBlank() || label.length() > 250) {
            throw new DomainException("La ubicación no es válida");
        }
        mutex.acquire();
        ObjectNode shipment = documents.get("shipments", shipmentId);
        if(java.util.Set.of("Delivered","Rejected","Cancelled").contains(shipment.path("status").asText()))throw new DomainException("El despacho ya terminó.");
        String responsible = shipment.path("trackingOperatorId").asText("");
        if (actor.operator() && !responsible.isBlank()
                && !responsible.equals(String.valueOf(actor.id()))) {
            throw new ForbiddenOperationException("El envío está asignado a otro operario");
        }
        if (actor.operator() && responsible.isBlank()) {
            shipment.put("trackingOperatorId", String.valueOf(actor.id()));
        }
        ObjectNode location = documents.object();
        location.put("latitude", latitude);
        location.put("longitude", longitude);
        location.put("label", label.trim());
        location.put("source", "MANUAL");
        location.put("updatedAt", Instant.now().toString());
        shipment.set("location", location);
        documents.put("shipments", shipment);
        return location;
    }
}
