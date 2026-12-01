package com.refrio.platform.analytics.infrastructure.persistence.jpa.adapters;
import com.refrio.platform.analytics.domain.model.OperationalMetrics;
import com.refrio.platform.analytics.domain.model.repositories.AnalyticsReadRepository;
import com.refrio.platform.shared.application.compatibility.DocumentRepository;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Repository;
import java.util.stream.*;

@Repository
public class AnalyticsReadRepositoryAdapter implements AnalyticsReadRepository {
    private final DocumentRepository documents;
    public AnalyticsReadRepositoryAdapter(DocumentRepository documents){this.documents=documents;}
    @Override public OperationalMetrics calculate(String audience,String recipientId){
        boolean supervisor="Supervisor".equals(audience)||"Operario".equals(audience);
        String inventoryAudience=supervisor?"Supervisor":audience;
        var products=documents.all(supervisor?"inventory":"bodeguero-inventory");
        var batches=documents.all("batches");
        var shipments=documents.all("shipments");
        var losses=documents.all("losses");
        var telemetry=documents.all("telemetry");
        long activeBatches=StreamSupport.stream(batches.spliterator(),false)
           .filter(b->inventoryAudience.equals(b.path("audience").asText("Supervisor"))&&b.path("quantity").asInt()>0&&(supervisor||recipientId.equals(b.path("ownerId").asText()))).count();
        var accessibleShipments=StreamSupport.stream(shipments.spliterator(),false)
           .filter(s->supervisor||recipientId.equals(s.path("recipientId").asText())).toList();
        long delivered=accessibleShipments.stream().filter(s->"Delivered".equals(s.path("status").asText())).count();
        long lossUnits=StreamSupport.stream(losses.spliterator(),false).filter(l->inventoryAudience.equals(l.path("audience").asText())&&(supervisor||documents.find("batches",l.path("batchId").asText()).filter(b->recipientId.equals(b.path("ownerId").asText())).isPresent()))
           .mapToLong(l->l.path("quantity").asLong()).sum();
        long readings=StreamSupport.stream(telemetry.spliterator(),false).filter(t->inventoryAudience.equals(t.path("audience").asText())&&(supervisor||documents.find("bodeguero-inventory",t.path("productId").asText()).filter(b->recipientId.equals(b.path("ownerId").asText())).isPresent())).count();
        long productCount=StreamSupport.stream(products.spliterator(),false).filter(p->supervisor||recipientId.equals(p.path("ownerId").asText())).count();
        return new OperationalMetrics((int)productCount,activeBatches,accessibleShipments.size(),delivered,lossUnits,readings);
    }
}
