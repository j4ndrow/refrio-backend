package com.refrio.platform.operations.application;
import com.refrio.platform.iam.domain.model.AuthenticatedUser;
import com.refrio.platform.inventory.domain.model.Allocation;
import com.refrio.platform.inventory.domain.services.FefoPolicy;
import com.refrio.platform.operations.domain.services.ShipmentPolicy;
import com.refrio.platform.operations.application.ports.RecipientIdentityPort;
import com.refrio.platform.operations.domain.model.aggregates.*;
import com.refrio.platform.operations.domain.model.repositories.ShipmentRepository;
import com.refrio.platform.operations.domain.model.valueobjects.ShipmentRoute;
import com.refrio.platform.inventory.domain.model.aggregates.*;
import com.refrio.platform.inventory.domain.model.repositories.*;
import com.refrio.platform.alerting.application.AlertingApplicationService;
import com.refrio.platform.events.application.OperationalEventPublisher;
import com.refrio.platform.shared.domain.DomainException;
import com.refrio.platform.shared.domain.ForbiddenOperationException;
import com.refrio.platform.shared.domain.repositories.UnitOfWorkLock;
import com.refrio.platform.shared.application.compatibility.DocumentRepository;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.*;
import java.util.*;
import java.util.stream.*;
@Service
public class OperationsApplicationService {
 private static final List<String> RESOURCES=List.of("inventory","bodeguero-inventory","batches","shipments","clients","suppliers","alerts","incidents","losses","telemetry","events","temperature-simulations");
 private final DocumentRepository store;private final UnitOfWorkLock mutex;
 private final ShipmentRepository shipmentRepository;
 private final RecipientIdentityPort recipientIdentities;
 private final StockBatchRepository batchRepository;
 private final InventoryProductRepository productRepository;
 private final AlertingApplicationService alerting;
 private final OperationalEventPublisher eventPublisher;
 @org.springframework.beans.factory.annotation.Autowired private com.refrio.platform.alerting.application.OperationalRiskService risks;
 @org.springframework.beans.factory.annotation.Autowired private com.refrio.platform.iam.domain.model.repositories.UserAccountRepository accounts;
 @org.springframework.beans.factory.annotation.Autowired private com.refrio.platform.inventory.application.RetailOwnership ownership;
 public OperationsApplicationService(DocumentRepository store,UnitOfWorkLock mutex,
         ShipmentRepository shipmentRepository,RecipientIdentityPort recipientIdentities,
         StockBatchRepository batchRepository,InventoryProductRepository productRepository,
         AlertingApplicationService alerting,
         OperationalEventPublisher eventPublisher){
  this.store=store;this.mutex=mutex;this.shipmentRepository=shipmentRepository;this.recipientIdentities=recipientIdentities;
  this.batchRepository=batchRepository;this.productRepository=productRepository;
  this.alerting=alerting;this.eventPublisher=eventPublisher;
 }
 @Transactional(readOnly=true) public ObjectNode snapshot(AuthenticatedUser user){
  ObjectNode data=store.object();for(String key:RESOURCES){ArrayNode list=store.all(key);if(!user.supervisor())list=visible(key,list,user);data.set(key,list);}
  ArrayNode reads=store.array();for(JsonNode item:store.all("notification-reads"))if(String.valueOf(user.id()).equals(item.path("userId").asText()))reads.add(item);data.set("notification-reads",reads);return data;
 }
 public ArrayNode visible(String key,ArrayNode data,AuthenticatedUser user){
  if("temperature-simulations".equals(key)&&!user.warehouseStaff())return store.array();
  if(user.supervisor())return data;
  if(user.operator()){
   if("bodeguero-inventory".equals(key))return store.array();
   if(Set.of("alerts","incidents","events","telemetry","batches","losses").contains(key)){
    ArrayNode own=store.array();for(JsonNode item:data){
     if("Minorista".equals(item.path("audience").asText()))continue;
     String subject=item.path("shipmentId").asText(item.path("aggregateId").asText(item.path("subjectId").asText("")));
     var shipment=store.find("shipments",subject);
     if(shipment.isPresent()){String responsible=shipment.get().path("trackingOperatorId").asText("");if(!responsible.isBlank()&&!responsible.equals(String.valueOf(user.id())))continue;}
     own.add(item);
    }return own;
   }
   if(!"shipments".equals(key))return data;
   ArrayNode own=store.array();
   for(JsonNode shipment:data){
    String responsible=shipment.path("trackingOperatorId").asText("");
    if(responsible.isBlank()||responsible.equals(String.valueOf(user.id())))own.add(shipment);
   }
   return own;
  }
  ArrayNode result=store.array();
  for(JsonNode x:data){String audience=x.path("audience").asText("Supervisor");
   boolean allowed=switch(key){
    case "inventory","suppliers","clients"->false;
    case "shipments"->String.valueOf(user.id()).equals(x.path("recipientId").asText());
    case "bodeguero-inventory","batches","losses","telemetry","events","alerts","incidents"->ownership!=null&&ownership.visible(key,x,user)&&(!Set.of("alerts","incidents").contains(key)||"Minorista".equals(audience)||"ALL".equals(audience));
    default->false;
   };if(allowed)result.add(x);
   else if("alerts".equals(key)&&x.path("automatic").asBoolean(false)&&Set.of("SHIPMENT_DELAYED","AMBIENT_HEAT","SHIPMENT_TEMPERATURE","SHIPMENT_NO_SIGNAL","SHIPMENT_DAMAGE","SHIPMENT_EXPOSURE").contains(x.path("ruleId").asText())){
    var shipment=store.find("shipments",x.path("aggregateId").asText());
    if(shipment.isPresent()&&String.valueOf(user.id()).equals(shipment.get().path("recipientId").asText())){
     ObjectNode notice=store.copy(x);notice.put("audience","Minorista");notice.put("readOnly",true);
     store.find("incidents",x.path("id").asText()).ifPresent(i->notice.put("status",i.path("status").asText("OPEN")));result.add(notice);
    }
   }
  }return result;
 }
 @Transactional public ObjectNode execute(String command,ArrayNode args,AuthenticatedUser user){
  mutex.acquire();
  JsonNode result=switch(command){
   case "setThermalPolicy"->{risks.setThermalPolicy(text(arg(args,0)),number(arg(args,1)),number(arg(args,2)),integer(arg(args,3)),user);yield NullNode.getInstance();}
   case "markNotificationRead"->{markRead(text(arg(args,0)),user);yield NullNode.getInstance();}
   case "cancelShipment"->{cancelShipment(text(arg(args,0)),text(arg(args,1)),user);yield NullNode.getInstance();}
   case "reportShipmentDamage"->{reportDamage(text(arg(args,0)),text(arg(args,1)),user);yield NullNode.getInstance();}
   case "saveProduct"->saveProduct(arg(args,0),arg(args,1),user);
   case "registerBatch"->registerBatch(arg(args,0),user);
   case "createShipment"->createShipment(arg(args,0),user);
   case "advanceShipment"->advanceShipment(text(arg(args,0)),user);
   case "receiveShipment"->receiveShipment(text(arg(args,0)),text(arg(args,1)),arg(args,2),text(arg(args,3)),user);
   case "recordLoss"->recordLoss(text(arg(args,0)),integer(arg(args,1)),text(arg(args,2)),user);
   case "setShipmentSimulation"->{risks.configureShipment(text(arg(args,0)),text(arg(args,1)),user);yield NullNode.getInstance();}
   case "releaseBatch"->{risks.releaseBatch(text(arg(args,0)),text(arg(args,1)),user);yield NullNode.getInstance();}
   case "updateShipmentEta"->{updateEta(text(arg(args,0)),text(arg(args,1)),text(arg(args,2)),user);yield NullNode.getInstance();}
   case "assignShipment"->{assignShipment(text(arg(args,0)),text(arg(args,1)),user);yield NullNode.getInstance();}
   case "setTemperatureSimulation"->{risks.configureSimulation(text(arg(args,0)),text(arg(args,1)),user);yield NullNode.getInstance();}
   case "recordTemperature"->recordTemperature(text(arg(args,0)),number(arg(args,1)),user);
   case "updateIncident"->updateIncident(args,user);
   default->throw new DomainException("Operación desconocida: "+command);
  };
  risks.evaluateLocked();
  ObjectNode response=store.object();response.set("result",result==null?NullNode.getInstance():result);response.set("data",snapshot(user));return response;
 }
 private void markRead(String id,AuthenticatedUser actor){
  boolean visible=false;for(JsonNode a:visible("alerts",store.all("alerts"),actor))if(id.equals(a.path("id").asText())){visible=true;break;}
  if(!visible)throw new ForbiddenOperationException("La notificación no pertenece a tu cuenta.");
  store.put("notification-reads",store.object().put("id",actor.id()+"-"+id).put("userId",String.valueOf(actor.id())).put("alertId",id).put("readAt",now()));
 }
 private void cancelShipment(String id,String reason,AuthenticatedUser actor){
  if(!actor.supervisor())throw new ForbiddenOperationException("Solo un Supervisor puede cancelar un despacho.");
  if(reason.isBlank()||reason.length()>1000)throw new DomainException("Indica el motivo de cancelación (máximo 1000 caracteres).");
  ObjectNode shipment=store.get("shipments",id);
  if(!"Preparing".equals(text(shipment.path("status"))))throw new DomainException("Solo puedes cancelar un despacho que aún no ha salido.");
  for(Allocation a:toAllocations(shipment.path("allocations"))){
   ObjectNode batch=store.get("batches",a.batchId());
   if(!a.productId().equals(text(batch.path("productId")))||!"Supervisor".equals(text(batch.path("audience"))))throw new DomainException("El lote reservado no coincide con el despacho.");
   batch.put("quantity",Math.addExact(integer(batch.path("quantity")),a.quantity()));store.put("batches",batch);
   var product=productRepository.findById(a.productId(),"Supervisor").orElseThrow(()->new DomainException("Producto inexistente"));
   productRepository.save(product.withStockAdjustment(a.quantity()),"Supervisor");
  }
  shipment.put("status","Cancelled");shipment.put("cancellationReason",reason.trim());shipment.put("cancelledAt",now());
  ArrayNode timeline=shipment.path("timeline") instanceof ArrayNode a?a:store.array();timeline.add(timelineEntry("Cancelled"));shipment.set("timeline",timeline);store.put("shipments",shipment);
  event("Despacho cancelado",id,"Operations",actor,"SUCCESS",reason.trim(),"Supervisor");
 }
 private void reportDamage(String id,String reason,AuthenticatedUser actor){
  if(!"Minorista".equals(actor.role())||!ownership.shipment(id,actor))throw new ForbiddenOperationException("Solo el destinatario puede informar daños en su despacho.");
  ObjectNode shipment=store.get("shipments",id);
  if(!Set.of("Awaiting Receipt","Delivered").contains(text(shipment.path("status"))))throw new DomainException("Puedes informar daños al recibir el despacho.");
  if(reason.isBlank()||reason.length()>1000)throw new DomainException("Describe el daño (máximo 1000 caracteres).");
  risks.reportDamage(id,reason.trim(),actor);
 }
 private void updateEta(String id,String eta,String reason,AuthenticatedUser actor){
  ObjectNode shipment=risks.authorizedShipment(id,actor);
  if(!Set.of("Preparing","In Transit","Delayed").contains(text(shipment.path("status"))))throw new DomainException("Este despacho ya no admite cambios de llegada.");
  if(reason.isBlank())throw new DomainException("Indica el motivo del cambio.");
  Instant time;try{time=LocalDateTime.parse(eta).atZone(ZoneId.of("America/Lima")).toInstant();}catch(Exception e){throw new DomainException("Selecciona una fecha y hora de llegada válidas.");}
  if(!time.isAfter(Instant.now()))throw new DomainException("La nueva llegada debe ser posterior a la hora actual.");
  shipment.put("eta",eta);if("Delayed".equals(text(shipment.path("status"))))shipment.put("status","In Transit");
  store.put("shipments",shipment);event("Llegada estimada actualizada",id,"Operations",actor,"SUCCESS","Nueva llegada: "+eta+". "+reason,"Supervisor");
 }
 private void assignShipment(String id,String username,AuthenticatedUser actor){
  if(!actor.supervisor())throw new ForbiddenOperationException("Solo un Supervisor puede asignar despachos.");
  ObjectNode shipment=store.get("shipments",id);
  if(!Set.of("Preparing","In Transit","Delayed","Awaiting Receipt").contains(text(shipment.path("status"))))throw new DomainException("El despacho ya terminó.");
  var user=accounts.byUsername(username.trim()).filter(u->"Operario".equals(u.role())).orElseThrow(()->new DomainException("Selecciona una cuenta de Operario válida."));
  shipment.put("trackingOperatorId",String.valueOf(user.id()));shipment.put("trackingOperatorName",user.username());store.put("shipments",shipment);
  event("Operario asignado",id,"Operations",actor,"SUCCESS",user.username(),"Supervisor");
 }
 private JsonNode saveProduct(JsonNode input,JsonNode existingId,AuthenticatedUser actor){
  ObjectNode product=store.copy(input);String id=existingId.isNull()?"":text(existingId);String table=actor.warehouseStaff()?"inventory":"bodeguero-inventory";
  if(id.isBlank())id="PRD-"+UUID.randomUUID().toString().substring(0,8).toUpperCase();
  String name=text(product.path("name"));if(name.isBlank())throw new DomainException("El nombre del producto es obligatorio");
  if(!existingId.isNull()&&!actor.warehouseStaff())ownership.requireProduct(id,actor);
  if(!existingId.isNull()&&!store.find(table,id).isPresent())throw new DomainException("Producto inexistente");
  product.put("id",id);product.put("stock",existingId.isNull()?"0":store.get(table,id).path("stock").asText("0"));
  if(!product.has("temp"))product.put("temp","4°C");if(!product.has("exp"))product.put("exp","");
  if(!product.has("warehouse"))product.put("warehouse",actor.warehouseStaff()?"Almacén principal":"Bodega principal");
  InventoryProduct domainProduct=new InventoryProduct(id,name,text(product.path("category")),
      text(product.path("stock")),text(product.path("temp")),text(product.path("exp")),
      text(product.path("warehouse")),product.path("status").asText(null),
      product.path("sourceProductId").asText(null));
  productRepository.save(domainProduct,actor.role());ownership.mark(table,id,actor);
  event("Producto guardado",id,"Inventory & FEFO",actor,"SUCCESS","Registro de producto",actor.role());return TextNode.valueOf(id);
 }
 private JsonNode registerBatch(JsonNode input,AuthenticatedUser actor){
  ObjectNode batch=store.copy(input);String productId=text(batch.path("productId"));String table=actor.warehouseStaff()?"inventory":"bodeguero-inventory";
  ownership.requireProduct(productId,actor);
  ObjectNode product=store.get(table,productId);int quantity=integer(batch.path("quantity"));if(quantity<=0)throw new DomainException("La cantidad debe ser mayor que cero");
  String expiration=text(batch.path("expirationDate"));try{LocalDate.parse(expiration);}catch(Exception e){throw new DomainException("La fecha de vencimiento debe tener formato YYYY-MM-DD");}
  String id=batch.path("id").asText("");if(id.isBlank())id="BT-"+UUID.randomUUID().toString().substring(0,8).toUpperCase();
  if(store.find("batches",id).isPresent())throw new DomainException("El lote ya existe");
  batch.put("id",id);batch.put("audience",actor.inventoryAudience());batch.put("status",batch.path("status").asText("Disponible"));
  batch.put("receptionDate",batch.path("receptionDate").asText(LocalDate.now(ZoneId.of("America/Lima")).toString()));
  StockBatch newBatch=new StockBatch(id,productId,quantity,batch.path("weight").asText(null),
      batch.path("receptionDate").asText(),expiration,batch.path("supplier").asText(null),
      batch.path("location").asText(null),batch.path("status").asText(),actor.inventoryAudience(),batch.path("notes").asText(null));
  batchRepository.save(newBatch);ownership.mark("batches",id,actor);
  InventoryProduct current=productRepository.findById(productId,actor.role()).orElseThrow(()->new DomainException("Producto inexistente"));
  productRepository.save(current.withStockAdjustment(quantity),actor.role());
  event("Lote registrado",id,"Inventory & FEFO",actor,"SUCCESS","Ingreso de "+quantity+" unidades",actor.role());return NullNode.getInstance();
 }
 private JsonNode createShipment(JsonNode input,AuthenticatedUser actor){
  warehouseStaff(actor);String clientId=text(input.path("clientId"));ObjectNode client=store.get("clients",clientId);
  String recipient=text(client.path("recipientId"));String expected=text(input.path("expectedRecipientId"));
  if(recipient.isBlank())throw new DomainException("El cliente no tiene usuario destinatario");
  if(!recipientIdentities.isExistingMinorista(recipient))throw new DomainException("El cliente debe tener un usuario Minorista registrado y válido");
  if(!expected.isBlank()&&!recipient.equals(expected))throw new DomainException("El destinatario no coincide con el cliente");
  if(!input.path("lines").isArray()||input.path("lines").isEmpty())throw new DomainException("El despacho debe tener productos");
  LocalDate today=LocalDate.now(ZoneId.of("America/Lima"));List<FefoPolicy.Batch> batches=StreamSupport.stream(store.all("batches").spliterator(),false).map(b->new FefoPolicy.Batch(text(b.path("id")),text(b.path("productId")),integer(b.path("quantity")),date(b.path("expirationDate")),text(b.path("status")),text(b.path("audience")))).toList();
  List<Allocation> plan=new ArrayList<>();Set<String> products=new HashSet<>();
  for(JsonNode line:input.path("lines")){String productId=text(line.path("productId"));if(!products.add(productId))throw new DomainException("No repitas productos en un envío");store.get("inventory",productId);plan.addAll(FefoPolicy.plan(batches,productId,integer(line.path("quantity")),today));}
  if(!input.path("scanned").isArray())throw new DomainException("Debes escanear los lotes en orden FEFO");
  List<String> scanned=new ArrayList<>();input.path("scanned").forEach(s->scanned.add(text(s)));FefoPolicy.validatePicking(plan,scanned);
  for(Allocation a:plan){
   StockBatch batch=batchRepository.findById(a.batchId()).orElseThrow(()->new DomainException("Lote inexistente"));
   batchRepository.save(batch.debit(a.quantity()));
   InventoryProduct product=productRepository.findById(a.productId(),"Supervisor").orElseThrow(()->new DomainException("Producto inexistente"));
   productRepository.save(product.withStockAdjustment(-a.quantity()),"Supervisor");
  }
  String id="ENV-"+UUID.randomUUID().toString().substring(0,8).toUpperCase();ObjectNode shipment=store.object();shipment.put("id",id);
  String productName=products.stream().map(p->store.get("inventory",p).path("name").asText()).collect(Collectors.joining(", "));
  ShipmentRoute route=new ShipmentRoute(text(input.path("origin")),text(input.path("destination")));
  shipment.put("product",productName);shipment.put("route",route.label());
  shipment.put("temperature","4°C");shipment.put("eta",text(input.path("eta")));shipment.put("driver",text(input.path("driver")));shipment.put("vehicle",text(input.path("vehicle")));
  shipment.put("clientId",clientId);shipment.put("clientName",text(client.path("name")));shipment.put("recipientId",recipient);
  if(actor.operator())shipment.put("trackingOperatorId",String.valueOf(actor.id()));
  shipment.set("allocations",allocations(plan));shipment.put("status","Preparing");shipment.put("createdAt",now());
  ArrayNode timeline=store.array();timeline.add(timelineEntry("Preparing"));shipment.set("timeline",timeline);store.put("shipments",shipment);
  event("Despacho creado",id,"Operations",actor,"SUCCESS","Picking FEFO confirmado; "+plan.size()+" lotes",actor.role());return TextNode.valueOf(id);
 }
 private JsonNode advanceShipment(String id,AuthenticatedUser actor){
  warehouseStaff(actor);
  if(actor.operator()){
   ObjectNode document=store.get("shipments",id);
   String responsible=text(document.path("trackingOperatorId"));
   if(!responsible.isBlank()&&!responsible.equals(String.valueOf(actor.id())))
    throw new ForbiddenOperationException("El envío está asignado a otro operario");
   if(responsible.isBlank()){
    document.put("trackingOperatorId",String.valueOf(actor.id()));store.put("shipments",document);
   }
  }
  ShipmentAggregate current=shipmentRepository.findById(id).orElseThrow(()->new DomainException("Despacho inexistente"));
  ShipmentAggregate advanced=current.advance();String next=advanced.status();
  shipmentRepository.save(advanced);
  if("Preparing".equals(current.status())&&"In Transit".equals(next))risks.startShipment(id,actor);
  event("Despacho actualizado",id,"Operations",actor,"SUCCESS",next,"Supervisor");return NullNode.getInstance();
 }
 private JsonNode receiveShipment(String id,String decision,JsonNode received,String notes,AuthenticatedUser actor){
  ObjectNode shipment=store.get("shipments",id);if(!actor.supervisor()&&!String.valueOf(actor.id()).equals(text(shipment.path("recipientId"))))throw new ForbiddenOperationException("El despacho pertenece a otro destinatario");
  List<Allocation> actual=toAllocations(received);
  ShipmentAggregate current=shipmentRepository.findById(id).orElseThrow(()->new DomainException("Despacho inexistente"));
  ShipmentAggregate updated=current.receive(decision,actual,notes,actor.username());
  for(Allocation a:actual){if(a.quantity()==0)continue;ObjectNode original=store.get("inventory",a.productId());
   String owner=shipment.path("recipientId").asText();String retailProductId="RET-"+owner+"-"+a.productId();
   ObjectNode product=store.find("bodeguero-inventory",retailProductId).orElseGet(()->{ObjectNode p=original.deepCopy();p.put("id",retailProductId);p.put("ownerId",owner);p.put("sourceProductId",a.productId());p.put("stock","0");p.put("warehouse","Bodega destino");return p;});
   increaseStock(product,a.quantity());store.put("bodeguero-inventory",product);
   String batchId="REC-"+id+"-"+a.batchId();ObjectNode batch=store.find("batches",batchId).orElseGet(()->{ObjectNode b=store.get("batches",a.batchId()).deepCopy();b.put("id",batchId);b.put("ownerId",owner);b.put("productId",retailProductId);b.put("audience","Minorista");b.put("quantity",0);b.put("location","Bodega destino");return b;});
   batch.put("quantity",integer(batch.path("quantity"))+a.quantity());store.put("batches",batch);
  }
  shipmentRepository.save(updated);
  if(store.find("shipment-simulations",id).isPresent())store.delete("shipment-simulations",id);
  event("Recepción registrada",id,"Traceability & Certification",actor,"SUCCESS",decision,"ALL");return NullNode.getInstance();
 }
 private JsonNode recordLoss(String batchId,int quantity,String cause,AuthenticatedUser actor){
  ownership.requireBatch(batchId,actor);
  if(quantity<=0||cause.isBlank())throw new DomainException("Indica cantidad y causa de la merma");ObjectNode batch=store.get("batches",batchId);
  if(!actor.inventoryAudience().equals(text(batch.path("audience"))))throw new ForbiddenOperationException("El lote no pertenece a este rol");
  if(quantity>integer(batch.path("quantity")))throw new DomainException("La merma excede las existencias");
  StockBatch currentBatch=batchRepository.findById(batchId).orElseThrow(()->new DomainException("Lote inexistente"));
  batchRepository.save(currentBatch.debit(quantity));
  String productId=currentBatch.productId();
  InventoryProduct currentProduct=productRepository.findById(productId,actor.role()).orElseThrow(()->new DomainException("Producto inexistente"));
  productRepository.save(currentProduct.withStockAdjustment(-quantity),actor.role());
  ObjectNode loss=store.object();loss.put("id",UUID.randomUUID().toString());loss.put("batchId",batchId);loss.put("productId",productId);loss.put("quantity",quantity);loss.put("cause",cause);loss.put("at",now());loss.put("audience",actor.inventoryAudience());store.put("losses",loss);
  event("Merma registrada",batchId,"Inventory & FEFO",actor,"WARNING",quantity+" unidades. Causa: "+cause,actor.role());return NullNode.getInstance();
 }
 private JsonNode recordTemperature(String productId,double value,AuthenticatedUser actor){
  ownership.requireProduct(productId,actor);
  if(!Double.isFinite(value)||value < -100||value > 100)throw new DomainException("Lectura de temperatura inválida");String table=actor.warehouseStaff()?"inventory":"bodeguero-inventory";
  InventoryProduct currentProduct=productRepository.findById(productId,actor.role()).orElseThrow(()->new DomainException("Producto inexistente"));
  productRepository.save(currentProduct.withTemperature(value),actor.role());
  ObjectNode reading=store.object();reading.put("id",UUID.randomUUID().toString());reading.put("productId",productId);reading.put("audience",actor.inventoryAudience());reading.put("value",value);reading.put("at",now());reading.put("source","MANUAL");store.put("telemetry",reading);
  if(actor.warehouseStaff()&&store.find("temperature-simulations",productId).isPresent())store.delete("temperature-simulations",productId);
  risks.evaluateTemperature(productId,actor.inventoryAudience(),value);
  event("Lectura manual registrada",productId,"Storage & Telemetry",actor,"SUCCESS",value+" °C",actor.role());return NullNode.getInstance();
 }
 private JsonNode updateIncident(ArrayNode args,AuthenticatedUser actor){
  String alertId=text(arg(args,0)),stage=text(arg(args,1));JsonNode input=arg(args,2),subjectId=arg(args,3),audience=arg(args,4);
  String scope=audience.isNull()?actor.role():text(audience);
  if(!input.isObject())throw new DomainException("Datos de incidencia inválidos");
  var saved=alerting.update(alertId,stage,text(input.path("cause")),text(input.path("action")),
      input.hasNonNull("decision")?text(input.path("decision")):null,
      text(input.path("verification")),subjectId.isNull()?null:text(subjectId),scope,actor);
  // Optional evidence snapshot from the Angular incident workflow.
  if(arg(args,5).isObject()){
   ObjectNode doc=store.get("incidents",saved.id());doc.set("snapshot",arg(args,5));store.put("incidents",doc);
  }
  event("Incidencia "+saved.status(),alertId,"Alerting",actor,"SUCCESS",saved.action()==null?"":saved.action(),scope);
  return NullNode.getInstance();
 }
 private void increaseStock(ObjectNode product,int adjustment){
  int stock;try{stock=Integer.parseInt(text(product.path("stock")));}catch(Exception ex){throw new DomainException("Stock del producto no es un número entero válido");}
  if(stock+adjustment<0)throw new DomainException("Stock insuficiente para la operación");product.put("stock",String.valueOf(stock+adjustment));
 }
 private void event(String name,String id,String context,AuthenticatedUser actor,String outcome,String description,String audience){
  eventPublisher.publish(name,id,context,actor,outcome,description,audience);
 }
 private static JsonNode arg(ArrayNode a,int index){return index<a.size()?a.get(index):NullNode.getInstance();}
 private static String text(JsonNode x){return x.isMissingNode()||x.isNull()?"":x.asText("");}
 private static int integer(JsonNode x){if(x.isIntegralNumber()&&x.canConvertToInt())return x.intValue();try{String s=text(x);if(!s.matches("-?[0-9]+"))throw new Exception();return Integer.parseInt(s);}catch(Exception e){throw new DomainException("Se necesita un número entero válido");}}
 private static double number(JsonNode x){try{return Double.parseDouble(text(x));}catch(Exception e){throw new DomainException("Se necesita un número válido");}}
 private static LocalDate date(JsonNode x){try{return LocalDate.parse(text(x));}catch(Exception e){return null;}}
 private static String now(){return Instant.now().toString();}
 private static void warehouseStaff(AuthenticatedUser actor){if(!actor.warehouseStaff())throw new ForbiddenOperationException("Esta operación requiere rol Supervisor u Operario");}
 private ObjectNode timelineEntry(String status){ObjectNode t=store.object();t.put("status",status);t.put("at",now());return t;}
 private ArrayNode allocations(List<Allocation> values){ArrayNode out=store.array();values.forEach(a->{ObjectNode n=store.object();n.put("batchId",a.batchId());n.put("productId",a.productId());n.put("quantity",a.quantity());out.add(n);});return out;}
 private List<Allocation> toAllocations(JsonNode nodes){if(!nodes.isArray())throw new DomainException("Se esperaba un arreglo de lotes");List<Allocation> a=new ArrayList<>();for(JsonNode n:nodes)a.add(new Allocation(text(n.path("batchId")),text(n.path("productId")),integer(n.path("quantity"))));return a;}
}
