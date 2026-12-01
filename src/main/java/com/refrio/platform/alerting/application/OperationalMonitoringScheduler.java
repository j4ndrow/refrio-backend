package com.refrio.platform.alerting.application;
import com.refrio.platform.operations.application.ExternalWeatherService;
import com.refrio.platform.shared.application.compatibility.DocumentRepository;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.util.Set;

@Component
@ConditionalOnProperty(name="app.monitoring.scheduled",havingValue="true")
public class OperationalMonitoringScheduler {
 private static final Logger log=LoggerFactory.getLogger(OperationalMonitoringScheduler.class);
 private final OperationalRiskService risks;private final DocumentRepository store;private final ExternalWeatherService weather;
 public OperationalMonitoringScheduler(OperationalRiskService risks,DocumentRepository store,ExternalWeatherService weather){this.risks=risks;this.store=store;this.weather=weather;}
 @Scheduled(initialDelay=60000,fixedDelay=60000)
 public void tick(){risks.simulateAndEvaluate();}
 @Scheduled(initialDelay=90000,fixedDelay=300000)
 public void weatherTick(){
  for(JsonNode s:store.all("shipments")){
   if(!Set.of("Preparing","In Transit","Delayed","Awaiting Receipt").contains(s.path("status").asText()))continue;
   JsonNode loc=s.path("location");
   if(!loc.path("latitude").isNumber()||!loc.path("longitude").isNumber())continue;
   double lat=loc.path("latitude").asDouble(),lon=loc.path("longitude").asDouble();
   try{risks.weather(s.path("id").asText(),lat,lon,weather.current(lat,lon));}
   catch(RuntimeException e){log.warn("No se pudo evaluar el clima del despacho {}",s.path("id").asText());}
  }
 }
}
