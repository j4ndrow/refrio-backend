package com.refrio.platform.inventory.application;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.refrio.platform.iam.domain.model.AuthenticatedUser;
import com.refrio.platform.shared.application.compatibility.DocumentRepository;
import com.refrio.platform.shared.domain.ForbiddenOperationException;
import org.springframework.stereotype.Component;

@Component
public class RetailOwnership {
 private final DocumentRepository store;
 public RetailOwnership(DocumentRepository store){this.store=store;}
 private boolean owned(JsonNode node,AuthenticatedUser actor){return String.valueOf(actor.id()).equals(node.path("ownerId").asText());}
 public boolean product(String id,AuthenticatedUser actor){return store.find("bodeguero-inventory",id).filter(n->owned(n,actor)).isPresent();}
 public boolean batch(String id,AuthenticatedUser actor){return store.find("batches",id).filter(n->"Minorista".equals(n.path("audience").asText())&&owned(n,actor)).isPresent();}
 public boolean shipment(String id,AuthenticatedUser actor){return store.find("shipments",id).filter(n->String.valueOf(actor.id()).equals(n.path("recipientId").asText())).isPresent();}
 public boolean subject(String id,AuthenticatedUser actor){return !id.isBlank()&&(product(id,actor)||batch(id,actor)||shipment(id,actor));}
 public void requireProduct(String id,AuthenticatedUser actor){if(!actor.warehouseStaff()&&!product(id,actor))throw new ForbiddenOperationException("El producto no pertenece a tu inventario.");}
 public void requireBatch(String id,AuthenticatedUser actor){if(!actor.warehouseStaff()&&!batch(id,actor))throw new ForbiddenOperationException("El lote no pertenece a tu inventario.");}
 public void mark(String resource,String id,AuthenticatedUser actor){if(actor.warehouseStaff())return;ObjectNode node=store.get(resource,id);node.put("ownerId",String.valueOf(actor.id()));store.put(resource,node);}
 public boolean visible(String resource,JsonNode item,AuthenticatedUser actor){
  return switch(resource){
   case "bodeguero-inventory","batches" -> owned(item,actor);
   case "telemetry" -> item.hasNonNull("shipmentId")?shipment(item.path("shipmentId").asText(),actor):product(item.path("productId").asText(),actor);
   case "losses" -> batch(item.path("batchId").asText(),actor);
   case "alerts","incidents","events" -> subject(item.path("aggregateId").asText(item.path("subjectId").asText()),actor);
   default -> false;
  };
 }
}
