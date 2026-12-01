package com.refrio.platform.alerting.application;
import com.refrio.platform.alerting.domain.model.aggregates.*;
import com.refrio.platform.alerting.domain.model.repositories.*;
import com.refrio.platform.iam.domain.model.AuthenticatedUser;
import com.refrio.platform.shared.domain.DomainException;
import com.refrio.platform.shared.domain.ForbiddenOperationException;
import com.refrio.platform.shared.domain.repositories.UnitOfWorkLock;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

@Service
public class AlertingApplicationService {
    private final AlertRepository alerts;
    private final IncidentRepository incidents;
    private final UnitOfWorkLock mutex;
    @org.springframework.beans.factory.annotation.Autowired private com.refrio.platform.inventory.application.RetailOwnership ownership;
    @org.springframework.beans.factory.annotation.Autowired private com.refrio.platform.alerting.application.OperationalRiskService risks;
    @org.springframework.beans.factory.annotation.Autowired private com.refrio.platform.shared.application.compatibility.DocumentRepository documents;
    public AlertingApplicationService(AlertRepository alerts,IncidentRepository incidents,UnitOfWorkLock mutex){
        this.alerts=alerts;this.incidents=incidents;this.mutex=mutex;
    }
    @Transactional(readOnly=true) public List<AlertAggregate> alerts(AuthenticatedUser user){
        return alerts.findAll().stream().filter(a->a.visibleTo(user.inventoryAudience())&&(user.warehouseStaff()||ownership==null||ownership.subject(a.aggregateId()==null?"":a.aggregateId(),user))).toList();
    }
    @Transactional(readOnly=true) public List<IncidentAggregate> incidents(AuthenticatedUser user){
        return incidents.findAll().stream().filter(i->user.warehouseStaff()||((user.role().equals(i.audience())||user.username().equals(i.actor()))&&(ownership==null||ownership.subject(i.subjectId()==null?"":i.subjectId(),user)))).toList();
    }
    @Transactional public IncidentAggregate update(String id,String stage,String cause,String action,String decision,
                   String verification,String subjectId,String audience,AuthenticatedUser actor){
        if(!actor.supervisor()&&!actor.inventoryAudience().equals(audience))throw new ForbiddenOperationException("No autorizado para la audiencia");
        mutex.acquire();
        IncidentAggregate current=incidents.findById(id).orElseGet(()->IncidentAggregate.open(id,actor.username(),audience,subjectId));
        if(current.audience()!=null&&!current.audience().equals(audience))throw new DomainException("La audiencia no coincide");
        if(ownership!=null&&!actor.warehouseStaff()&&!ownership.subject(current.subjectId()==null?"":current.subjectId(),actor))throw new ForbiddenOperationException("La incidencia no pertenece a tu cuenta.");
        if(documents!=null){
            var stored=documents.find("alerts",id);
            if(stored.isPresent()){
                var a=stored.get();
                if(actor.operator()){
                    var shipment=documents.find("shipments",a.path("aggregateId").asText());
                    if(shipment.isPresent()){String responsible=shipment.get().path("trackingOperatorId").asText("");if(!responsible.isBlank()&&!responsible.equals(String.valueOf(actor.id())))throw new ForbiddenOperationException("El envío está asignado a otro operario");}
                }
                if(!audience.equals(a.path("audience").asText())&&!"ALL".equals(a.path("audience").asText()))throw new ForbiddenOperationException("No autorizado para esta alerta");
                if(a.hasNonNull("aggregateId")&&!a.path("aggregateId").asText().isBlank()&&!java.util.Objects.equals(current.subjectId(),a.path("aggregateId").asText()))throw new DomainException("La incidencia no corresponde al elemento afectado.");
            }
        }
        if(risks!=null&&"resolve".equals(stage))risks.verifyResolution(id);
        IncidentAggregate saved=incidents.save(current.transition(stage,cause,action,decision,verification,actor.username()));
        if(risks!=null&&"action".equals(stage)&&"hold".equals(saved.decision()))risks.hold(saved.subjectId(),saved.audience());
        return saved;
    }
}
