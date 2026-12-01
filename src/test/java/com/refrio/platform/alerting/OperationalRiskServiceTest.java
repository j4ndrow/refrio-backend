package com.refrio.platform.alerting;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.refrio.platform.alerting.application.OperationalRiskService;
import com.refrio.platform.events.domain.model.repositories.OperationalEventRepository;
import com.refrio.platform.shared.application.compatibility.DocumentRepository;
import com.refrio.platform.shared.domain.DomainException;
import com.refrio.platform.shared.domain.repositories.UnitOfWorkLock;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
class OperationalRiskServiceTest {
 @Test void temperatureCreatesOneEpisodeHoldsBatchAndRequiresRecovery(){
  var mapper=new ObjectMapper();var store=mock(DocumentRepository.class);
  Map<String,Map<String,ObjectNode>> db=new HashMap<>();
  when(store.object()).thenAnswer(i->mapper.createObjectNode());
  when(store.copy(any())).thenAnswer(i->((ObjectNode)i.getArgument(0)).deepCopy());
  when(store.all(anyString())).thenAnswer(i->{ArrayNode list=mapper.createArrayNode();db.getOrDefault(i.getArgument(0),Map.of()).values().forEach(n->list.add(n.deepCopy()));return list;});
  when(store.find(anyString(),anyString())).thenAnswer(i->Optional.ofNullable(db.getOrDefault(i.getArgument(0),Map.of()).get(i.getArgument(1))).map(ObjectNode::deepCopy));
  when(store.get(anyString(),anyString())).thenAnswer(i->db.get(i.getArgument(0)).get(i.getArgument(1)).deepCopy());
  doAnswer(i->{ObjectNode n=i.getArgument(1);db.computeIfAbsent(i.getArgument(0),k->new HashMap<>()).put(n.path("id").asText(),n.deepCopy());return null;}).when(store).put(anyString(),any());
  store.put("inventory",mapper.createObjectNode().put("id","P").put("category","Dairy").put("name","Leche"));
  store.put("batches",mapper.createObjectNode().put("id","B").put("productId","P").put("quantity",10).put("audience","Supervisor").put("status","Disponible"));
  var service=new OperationalRiskService(store,mock(UnitOfWorkLock.class),mock(OperationalEventRepository.class));
  service.evaluateTemperature("P","Supervisor",10);
  service.evaluateTemperature("P","Supervisor",11);
  assertEquals(1,store.all("alerts").size());assertEquals(1,store.all("incidents").size());
  assertEquals("Inmovilizado",store.get("batches","B").path("status").asText());
  String id=store.all("alerts").get(0).path("id").asText();
  assertThrows(DomainException.class,()->service.verifyResolution(id));
  service.evaluateTemperature("P","Supervisor",4);
  assertDoesNotThrow(()->service.verifyResolution(id));
  assertEquals("Inmovilizado",store.get("batches","B").path("status").asText());
  service.evaluateTemperature("P","Supervisor",10);
  assertEquals(2,store.all("alerts").size());
 }
}
