package com.refrio.platform.alerting.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.refrio.platform.shared.application.compatibility.DocumentRepository;
import com.refrio.platform.shared.domain.repositories.UnitOfWorkLock;
import com.refrio.platform.shared.domain.DomainException;
import com.refrio.platform.iam.domain.model.AuthenticatedUser;
import com.refrio.platform.events.domain.model.aggregates.OperationalEventAggregate;
import com.refrio.platform.events.domain.model.repositories.OperationalEventRepository;
import com.refrio.platform.operations.domain.model.valueobjects.AmbientWeather;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.*;
import java.util.*;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;

/** Server-owned, persisted risk episodes. A normal reading does not authorize food release. */
@Service
public class OperationalRiskService {
    private final DocumentRepository store;
    private final UnitOfWorkLock lock;
    private final OperationalEventRepository events;
    private static final ZoneId LIMA=ZoneId.of("America/Lima");
    public OperationalRiskService(DocumentRepository store,UnitOfWorkLock lock,OperationalEventRepository events){
        this.store=store;this.lock=lock;this.events=events;
    }
    public record Range(double min,double max) {
        public boolean contains(double value){return Double.isFinite(value)&&value>=min&&value<=max;}
    }
    public static Range range(String category){
        String c=Normalizer.normalize(category==null?"":category,Normalizer.Form.NFD).replaceAll("\\p{M}","").toLowerCase(Locale.ROOT);
        if(c.matches(".*(congel|frozen|helado).*"))return new Range(-25,-15);
        if(c.matches(".*(lact|dairy|leche|queso).*"))return new Range(1,6);
        if(c.matches(".*(carne|meat|pollo|chicken|seafood|pescado).*"))return new Range(0,4);
        if(c.matches(".*(fruta|fruit|verdura|vegetable).*"))return new Range(2,8);
        if(c.matches(".*(bebida|drink).*"))return new Range(2,10);
        return new Range(0,8);
    }
    public record ThermalPolicy(double min,double max,int exposureMinutes) {
        public Range range(){return new Range(min,max);}
    }
    public static ThermalPolicy policy(JsonNode product){
        Range defaults=range(str(product,"category"));
        JsonNode p=product.path("thermalPolicy");
        return new ThermalPolicy(p.path("min").asDouble(defaults.min()),p.path("max").asDouble(defaults.max()),p.path("exposureMinutes").asInt(5));
    }
    public void setThermalPolicy(String id,double min,double max,int minutes,AuthenticatedUser actor){
        if(!actor.supervisor())throw new com.refrio.platform.shared.domain.ForbiddenOperationException("Solo un Supervisor puede configurar rangos térmicos.");
        if(!Double.isFinite(min)||!Double.isFinite(max)||min< -100||max>100||min>=max||minutes<1||minutes>1440)throw new DomainException("El mínimo debe ser menor que el máximo, entre -100 y 100 °C; la exposición debe ser de 1 a 1440 minutos.");
        ObjectNode product=store.get("inventory",id);
        product.set("thermalPolicy",store.object().put("min",min).put("max",max).put("exposureMinutes",minutes));store.put("inventory",product);
        event("Política térmica configurada",id,"Configuración académica: "+min+" a "+max+" °C; "+minutes+" min. Responsable: "+actor.username(),"Storage & Telemetry","SUCCESS","Supervisor","THERMAL_POLICY_CHANGED");
    }
    public void startShipment(String id,AuthenticatedUser actor){
        ObjectNode shipment=store.get("shipments",id);ObjectNode policies=store.object();
        for(JsonNode a:shipment.path("allocations")){
            String productId=str(a,"productId");var product=store.find("inventory",productId);
            if(product.isEmpty())continue;
            ThermalPolicy p=policy(product.get());policies.set(str(a,"batchId"),store.object().put("min",p.min()).put("max",p.max()).put("exposureMinutes",p.exposureMinutes()));
        }
        shipment.set("thermalPolicies",policies);store.put("shipments",shipment);
        configureShipment(id,"normal",actor);
    }
    private static String str(JsonNode n,String key){return n.path(key).asText("");}
    private static double number(String raw){try{return Double.parseDouble(raw.replace("°C","").replace("°","").replace(",",".").trim());}catch(Exception e){return Double.NaN;}}
    private static String now(){return Instant.now().toString();}
    private static boolean activeShipment(JsonNode s){return Set.of("Preparing","In Transit","Delayed","Awaiting Receipt").contains(str(s,"status"));}
    private static boolean overdue(String eta,Instant at){
        try{return Instant.parse(eta).isBefore(at);}catch(Exception ignored){}
        try{return OffsetDateTime.parse(eta).toInstant().isBefore(at);}catch(Exception ignored){}
        try{return LocalDateTime.parse(eta).atZone(LIMA).toInstant().isBefore(at);}catch(Exception ignored){}
        return false;
    }
    private static String key(String rule,String audience,String subject){
        return UUID.nameUUIDFromBytes((rule+"|"+audience+"|"+subject).getBytes(StandardCharsets.UTF_8)).toString();
    }
    private void event(String name,String subject,String detail,String context,String outcome,String audience,String rule){
        events.append(new OperationalEventAggregate("EVT-"+UUID.randomUUID(),name,subject,detail,context,now(),"Refrio","SYSTEM",outcome,audience,rule));
    }
    private void risk(String rule,String subject,String scope,String severity,String type,String message,String recommendation,String location,boolean present){
        String riskKey=key(rule,scope,subject);
        ObjectNode existing=null;
        for(JsonNode a:store.all("alerts"))if(riskKey.equals(str(a,"riskKey"))&&a.path("riskActive").asBoolean(false)){existing=store.copy(a);break;}
        if(!present){
            if(existing!=null){existing.put("riskActive",false);existing.put("normalizedAt",now());store.put("alerts",existing);}
            return;
        }
        if(existing!=null){
            if(!message.equals(str(existing,"message"))||!severity.equals(str(existing,"severity"))){existing.put("message",message);existing.put("severity",severity);store.put("alerts",existing);}return;
        }
        String id="ALT-SRV-"+UUID.randomUUID();
        ObjectNode a=store.object().put("id",id).put("type",type).put("time",now()).put("location",location)
            .put("severity",severity).put("aggregateId",subject).put("audience",scope).put("status","OPEN")
            .put("message",message).put("recommendedAction",recommendation).put("generatedAt",now()).put("automatic",true)
            .put("ruleId",rule).put("riskKey",riskKey).put("riskActive",true);
        store.put("alerts",a);
        // Critical and warning episodes are retained until reviewed, even if readings recover.
        ObjectNode incident=store.object().put("id",id).put("status","IN_REVIEW").put("actor","Refrio")
            .put("cause","").put("action","").put("decision","inspect").put("openedAt",now()).put("updatedAt",now())
            .put("audience",scope).put("subjectId",subject);
        store.put("incidents",incident);
        event(type,subject,message+" "+recommendation,"Alerting","WARNING",scope,rule);
    }
    public void evaluateTemperature(String productId,String scope,double value){
        String table="Supervisor".equals(scope)?"inventory":"bodeguero-inventory";
        var product=store.get(table,productId);Range r=policy(product).range();
        boolean bad=!r.contains(value);
        risk("TEMPERATURE_OUT_OF_RANGE",productId,scope,"Critical","Temperatura fuera de rango",
            str(product,"name")+" registra "+value+" °C; rango de referencia: "+r.min()+" a "+r.max()+" °C.",
            "Inspeccionar el equipo y evaluar los lotes antes de liberarlos.",str(product,"warehouse"),bad);
        if(bad)hold(productId,scope);
    }
    public void hold(String subject,String scope){
        for(JsonNode raw:store.all("batches")){
            if(!scope.equals(raw.path("audience").asText("Supervisor"))||raw.path("quantity").asInt()<=0)continue;
            if(!subject.equals(str(raw,"id"))&&!subject.equals(str(raw,"productId")))continue;
            String status=str(raw,"status").toLowerCase(Locale.ROOT);
            if(status.matches(".*(inmovilizado|bloqueado|descartado|vencido|hold).*"))continue;
            ObjectNode b=store.copy(raw);b.put("status","Inmovilizado");store.put("batches",b);
            event("Lote inmovilizado",str(b,"id"),"No se permite su despacho hasta una evaluación autorizada.","Inventory & FEFO","BLOCKED",scope,"BATCH_HELD");
        }
    }
    public void verifyResolution(String alertId){
        var a=store.find("alerts",alertId);
        if(a.isEmpty())return;
        if(a.get().path("riskActive").asBoolean(false)&&Set.of("TEMPERATURE_OUT_OF_RANGE","SHIPMENT_TEMPERATURE","SHIPMENT_NO_SIGNAL","SHIPMENT_DELAYED","SHIPMENT_EXPOSURE").contains(str(a.get(),"ruleId")))
            throw new DomainException("La condición de riesgo continúa activa. Corrígela y vuelve a verificar antes de cerrar la incidencia.");
    }
    @Transactional public void evaluateAll(){
        lock.acquire();evaluateLocked();
    }
    public void evaluateLocked(){
        Instant at=Instant.now();LocalDate today=LocalDate.now(LIMA);
        Map<String,JsonNode> latest=new HashMap<>();
        for(JsonNode reading:store.all("telemetry")){
            if(!reading.path("value").isNumber()||reading.hasNonNull("shipmentId"))continue;
            String k=str(reading,"audience")+"|"+str(reading,"productId");
            JsonNode before=latest.get(k);if(before==null||str(reading,"at").compareTo(str(before,"at"))>0)latest.put(k,reading);
        }
        for(String scope:List.of("Supervisor","Minorista")){
            String table="Supervisor".equals(scope)?"inventory":"bodeguero-inventory";
            for(JsonNode item:store.all(table)){
                String id=str(item,"id");if(id.isBlank())continue;
                JsonNode reading=latest.get(scope+"|"+id);
                if(reading!=null)evaluateTemperature(id,scope,reading.path("value").asDouble());
                double stock=number(str(item,"stock"));
                risk("LOW_STOCK",id,scope,stock<=0?"Critical":"Medium","Stock insuficiente",
                    str(item,"name")+": "+str(item,"stock")+" unidades disponibles.","Planificar reposición.",str(item,"warehouse"),Double.isFinite(stock)&&stock<=20);
            }
        }
        for(JsonNode batch:store.all("batches")){
            String id=str(batch,"id"),scope=batch.path("audience").asText("Supervisor");
            if(id.isBlank()||!Set.of("Supervisor","Minorista").contains(scope))continue;
            try{
                long days=java.time.temporal.ChronoUnit.DAYS.between(today,LocalDate.parse(str(batch,"expirationDate")));
                boolean present=batch.path("quantity").asInt()>0&&days<=7;
                risk("EXPIRATION_WINDOW",id,scope,days<=3?"Critical":"Medium",days<0?"Lote vencido":"Lote próximo a vencer",
                    "Fecha de vencimiento: "+str(batch,"expirationDate"),days<=0?"Inmovilizar y evaluar disposición final.":"Priorizar salida FEFO si el producto sigue apto.",
                    str(batch,"location"),present);
                if(present&&days<=0)hold(id,scope);
            }catch(java.time.format.DateTimeParseException ignored){}
        }
        for(JsonNode alert:store.all("alerts")){
            if(!"Supervisor".equals(str(alert,"audience"))||!"Critical".equals(str(alert,"severity"))||alert.path("escalated").asBoolean(false))continue;
            var inc=store.find("incidents",str(alert,"id"));if(inc.isEmpty()||"RESOLVED".equals(str(inc.get(),"status")))continue;
            try{if(Duration.between(Instant.parse(str(alert,"generatedAt")),at).toMinutes()<5)continue;}catch(Exception e){continue;}
            ObjectNode escalated=store.copy(alert);escalated.put("escalated",true);escalated.put("escalatedAt",now());store.put("alerts",escalated);
            event("Incidencia crítica escalada",str(alert,"aggregateId"),"Pendiente de atención del Supervisor durante al menos cinco minutos.","Alerting","WARNING","Supervisor","INCIDENT_ESCALATED");
        }
        for(JsonNode s:store.all("shipments")){
            String id=str(s,"id");if(id.isBlank())continue;
            if(!activeShipment(s))risk("AMBIENT_HEAT",id,"Supervisor","Medium","Riesgo ambiental","","","",false);
            boolean delayed=activeShipment(s)&&("Delayed".equals(str(s,"status"))||overdue(str(s,"eta"),at));
            boolean paused=activeShipment(s)&&s.path("readingInterrupted").asBoolean(false);
            risk("SHIPMENT_NO_SIGNAL",id,"Supervisor","Medium","Lecturas interrumpidas","No se reciben lecturas del despacho.","Restablecer el simulador y verificar la temperatura.",str(s,"route"),paused);
            risk("SHIPMENT_DELAYED",id,"Supervisor","Medium","Despacho retrasado",
                "El despacho "+id+" superó su hora estimada o fue marcado como retrasado.",
                "Actualizar la llegada prevista y comprobar la cadena de frío.",str(s,"route"),delayed);
        }
    }
    public void configureShipment(String id,String mode,AuthenticatedUser actor){
        ObjectNode shipment=authorizedShipment(id,actor);
        if(!Set.of("normal","risk","offline","off","warming","cooling").contains(mode))throw new DomainException("Selecciona un escenario válido.");
        if(!"In Transit".equals(str(shipment,"status"))&&!"Delayed".equals(str(shipment,"status"))&&!"Awaiting Receipt".equals(str(shipment,"status")))throw new DomainException("La simulación de transporte se habilita al iniciar el despacho.");
        if("off".equals(mode)){
            if(store.find("shipment-simulations",id).isPresent())store.delete("shipment-simulations",id);
            shipment.put("simulationMode","off");store.put("shipments",shipment);return;
        }
        store.put("shipment-simulations",store.object().put("id",id).put("mode",mode));
        shipment.put("simulationMode",mode);shipment.put("readingInterrupted","offline".equals(mode));store.put("shipments",shipment);
        simulateShipment(id,mode);
    }
    public ObjectNode authorizedShipment(String id,AuthenticatedUser actor){
        if(!actor.warehouseStaff())throw new com.refrio.platform.shared.domain.ForbiddenOperationException("Solo el equipo de almacén puede actualizar el despacho.");
        ObjectNode shipment=store.get("shipments",id);
        String assigned=str(shipment,"trackingOperatorId");
        if(actor.operator()&&!assigned.isBlank()&&!assigned.equals(String.valueOf(actor.id())))throw new com.refrio.platform.shared.domain.ForbiddenOperationException("Este despacho pertenece a otro operario.");
        if(actor.operator()&&assigned.isBlank()){shipment.put("trackingOperatorId",String.valueOf(actor.id()));store.put("shipments",shipment);}
        return shipment;
    }
    private void simulateShipment(String id,String mode){
        var found=store.find("shipments",id);
        if(found.isEmpty()||!Set.of("In Transit","Delayed","Awaiting Receipt").contains(str(found.get(),"status"))){
            if(store.find("shipment-simulations",id).isPresent())store.delete("shipment-simulations",id);return;
        }
        ObjectNode s=found.get();
        if("offline".equals(mode))return;
        boolean bad=false;boolean prolonged=false;double sum=0;int count=0;
        long maxExposure=0;
        var shipmentReadings=store.all("telemetry");
        for(JsonNode a:s.path("allocations")){
            String productId=str(a,"productId"),batchId=str(a,"batchId");
            var product=store.find("inventory",productId);
            if(product.isEmpty())continue;
            ThermalPolicy fallback=policy(product.get());JsonNode frozen=s.path("thermalPolicies").path(batchId);
            ThermalPolicy configured=new ThermalPolicy(frozen.path("min").asDouble(fallback.min()),frozen.path("max").asDouble(fallback.max()),frozen.path("exposureMinutes").asInt(fallback.exposureMinutes()));
            Range r=configured.range();
            double midpoint=(r.min()+r.max())/2;
            JsonNode previous=null;
            for(JsonNode t:shipmentReadings)if(id.equals(str(t,"shipmentId"))&&batchId.equals(str(t,"batchId"))&&(previous==null||str(t,"at").compareTo(str(previous,"at"))>0))previous=t;
            double last=previous==null?midpoint:previous.path("value").asDouble(midpoint);
            double value=switch(mode){case "risk"->r.max()+3;case "warming"->Math.min(r.max()+10,last+1);case "cooling"->Math.max(midpoint,last-1);default->midpoint;};
            long exposure=previous==null?0:previous.path("exposureSeconds").asLong(0);
            if(previous!=null&&!previous.path("inRange").asBoolean(true))try{long gap=Duration.between(Instant.parse(str(previous,"at")),Instant.now()).getSeconds();if(gap>=0&&gap<=120)exposure+=gap;}catch(Exception ignored){}
            maxExposure=Math.max(maxExposure,exposure);prolonged|=!r.contains(value)&&exposure>=configured.exposureMinutes()*60L;
            bad|=!r.contains(value);sum+=value;count++;
            store.put("telemetry",store.object().put("id",UUID.randomUUID().toString()).put("shipmentId",id)
                .put("batchId",batchId).put("productId",productId).put("audience","Supervisor")
                .put("value",value).put("at",now()).put("source","SIMULATED").put("inRange",r.contains(value)).put("exposureSeconds",exposure).put("rangeMin",r.min()).put("rangeMax",r.max()));
        }
        if(count==0)return;
        s.put("temperature",Math.round(sum/count*10)/10.0+"°C");s.put("lastTemperatureAt",now());s.put("readingInterrupted",false);s.put("exposureSeconds",maxExposure);store.put("shipments",s);
        event("Lectura de despacho simulada",id,"Lecturas por lote registradas (simulación académica).","Storage & Telemetry","SUCCESS","Supervisor","SHIPMENT_READING");
        risk("SHIPMENT_TEMPERATURE",id,"Supervisor","Critical","Riesgo térmico del despacho",
            "Se detectó una lectura fuera del rango de referencia de la carga. Exposición estimada acumulada: "+(maxExposure/60)+" min.","Inspeccionar, corregir y verificar antes de certificar.",str(s,"route"),bad);
        risk("SHIPMENT_EXPOSURE",id,"Supervisor","Critical","Exposición térmica prolongada","Se superó el límite de exposición académico de uno o más lotes.","El Supervisor debe evaluar la carga y documentar la disposición.",str(s,"route"),prolonged);
    }
    public void reportDamage(String id,String reason,AuthenticatedUser actor){
        ObjectNode shipment=store.get("shipments",id);
        for(JsonNode a:store.all("alerts"))if(id.equals(str(a,"aggregateId"))&&"SHIPMENT_DAMAGE".equals(str(a,"ruleId"))&&a.path("riskActive").asBoolean(false)){
            var incident=store.find("incidents",str(a,"id"));
            if(incident.isPresent()&&"RESOLVED".equals(str(incident.get(),"status"))){ObjectNode closed=store.copy(a);closed.put("riskActive",false);store.put("alerts",closed);}
        }
        risk("SHIPMENT_DAMAGE",id,"Supervisor","Critical","Daño reportado por destinatario",
            reason,"Inspeccionar la recepción y acordar una disposición documentada.",str(shipment,"route"),true);
        event("Daño reportado",id,"Reporte de "+actor.username()+": "+reason,"Operations","WARNING","Supervisor","SHIPMENT_DAMAGE");
    }
    public void releaseBatch(String id,String justification,AuthenticatedUser actor){
        if(!actor.supervisor())throw new com.refrio.platform.shared.domain.ForbiddenOperationException("Solo un Supervisor puede liberar lotes.");
        if(justification==null||justification.isBlank())throw new DomainException("Describe la inspección que justifica la liberación.");
        ObjectNode b=store.get("batches",id);
        if(!"Supervisor".equals(str(b,"audience"))||!"Inmovilizado".equals(str(b,"status"))||b.path("quantity").asInt()<=0)throw new DomainException("El lote no está disponible para liberación.");
        if(!LocalDate.parse(str(b,"expirationDate")).isAfter(LocalDate.now(LIMA)))throw new DomainException("Un lote vencido no puede liberarse.");
        String product=str(b,"productId");
        for(JsonNode a:store.all("alerts")){
            if(!"Supervisor".equals(str(a,"audience"))||!Set.of(id,product).contains(str(a,"aggregateId"))||!"Critical".equals(str(a,"severity")))continue;
            var inc=store.find("incidents",str(a,"id"));
            if(a.path("riskActive").asBoolean(false)||inc.isPresent()&&!"RESOLVED".equals(str(inc.get(),"status")))throw new DomainException("Resuelve los riesgos críticos del lote antes de liberarlo.");
        }
        b.put("status","Disponible");b.put("releaseReason",justification.trim());b.put("releasedBy",actor.username());b.put("releasedAt",now());store.put("batches",b);
        event("Lote liberado",id,justification.trim(),"Inventory & FEFO","SUCCESS","Supervisor","BATCH_RELEASED");
    }
    public void configureSimulation(String id,String mode,AuthenticatedUser actor){
        if(!actor.warehouseStaff())throw new DomainException("La simulación está disponible para el equipo de almacén.");
        if(!Set.of("normal","risk","off").contains(mode))throw new DomainException("Selecciona un escenario válido.");
        store.get("inventory",id);
        if("off".equals(mode)){store.delete("temperature-simulations",id);return;}
        store.put("temperature-simulations",store.object().put("id",id).put("mode",mode).put("actor",actor.username()));
        simulateOne(id,mode);
    }
    private void simulateOne(String id,String mode){
        var item=store.find("inventory",id);if(item.isEmpty())return;
        Range r=policy(item.get()).range();double value="risk".equals(mode)?r.max()+3:(r.min()+r.max())/2;
        ObjectNode product=item.get();product.put("temp",value+"°C");store.put("inventory",product);
        ObjectNode reading=store.object().put("id",UUID.randomUUID().toString()).put("productId",id).put("audience","Supervisor")
            .put("value",value).put("at",now()).put("source","SIMULATED");store.put("telemetry",reading);
        event("Lectura simulada registrada",id,value+" °C (simulación académica)","Storage & Telemetry","SUCCESS","Supervisor","SIMULATED_TEMPERATURE");
        evaluateTemperature(id,"Supervisor",value);
    }
    @Transactional public void simulateAndEvaluate(){
        lock.acquire();
        for(JsonNode simulation:store.all("temperature-simulations"))simulateOne(str(simulation,"id"),str(simulation,"mode"));
        for(JsonNode simulation:store.all("shipment-simulations"))simulateShipment(str(simulation,"id"),str(simulation,"mode"));
        evaluateLocked();
    }
    @Transactional public void weather(String shipmentId,double latitude,double longitude,AmbientWeather weather){
        lock.acquire();
        var found=store.find("shipments",shipmentId);if(found.isEmpty())return;
        JsonNode s=found.get(),loc=s.path("location");
        if(!activeShipment(s)||loc.path("latitude").asDouble(Double.NaN)!=latitude||loc.path("longitude").asDouble(Double.NaN)!=longitude)return;
        // Ambient heat is a preventive signal, never a cargo temperature reading.
        risk("AMBIENT_HEAT",shipmentId,"Supervisor","Medium","Riesgo ambiental",
            "Temperatura exterior: "+weather.temperatureCelsius()+" °C. No corresponde a la carga.",
            "Revisar refrigeración y condiciones de traslado.",str(s,"route"),weather.temperatureCelsius()>=30);
    }
}
