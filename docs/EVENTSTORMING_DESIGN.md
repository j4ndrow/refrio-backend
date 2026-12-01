# Design-level EventStorming — Refrio

Diagrama fuente documental: revisión propuesta, **no es evidencia de una sesión colaborativa**. La evidencia real del taller debe incorporarse al informe del equipo.

| Bounded context | Actor / comando | Evento de dominio | Aggregate root | Query / proyección | Invariante |
|---|---|---|---|---|---|
| IAM | Visitor `RegisterUser`, `SignIn` | UserRegistered, SessionIssued | UserAccount | GetCurrentUser | Contraseña BCrypt, rol validado |
| Inventory | Supervisor `RegisterBatch`, `RecordLoss`, `RecordTemperature` | BatchRegistered, LossRecorded, ReadingRecorded | StockBatch, InventoryProduct | GetProducts, GetBatchesFefo | Stock no negativo, FEFO real |
| Operations | Supervisor `CreateShipment`, `AdvanceShipment`; Recipient `ReceiveShipment` | ShipmentCreated, ShipmentAdvanced, ShipmentReceived | ShipmentAggregate | ListShipments, GetShipment | Estado/transición/propiedad válidos |
| Alerting | User `ReviewIncident`, `ResolveIncident` | IncidentReviewed, IncidentResolved | IncidentAggregate | GetAlerts/GetIncidents | Verificación para cierre |
| Traceability | User `IssueCertificate` | CertificateIssued | ColdChainCertificateAggregate | GetCertificate, FindByQr | Datos de temperatura de la entrega, no de otro periodo |
| Analytics | User `GenerateOperationalReport` | ReportGenerated (proyección; no necesariamente persistido) | AnalyticsReportAggregate | GetOperationalReport | Indicadores derivados de hechos, no valores inventados |
| Public Portal | Visitor `SubmitLead`; Supervisor `UpdateLeadStatus` | LeadSubmitted, LeadProgressed | LeadAggregate | GetLeads | Correo válido y transición monotónica |
| Events | System `PublishOperationalEvent` | OperationalEventStored | OperationalEventAggregate | ListOperationalEvents | Append-only y misma transacción |

```mermaid
flowchart LR
 A[Registrar un lote] --> B[BatchRegistered]
 B --> C[Stock disponible]
 C --> D[Planificar FEFO]
 D --> E{Picks validos?}
 E -->|No| F[Rechazar, no descontar]
 E -->|Sí| G[ShipmentCreated]
 G --> H[ShipmentAdvanced]
 H --> I[ShipmentReceived]
 I --> J[Emitir certificado]
 J --> K{Lecturas dentro del intervalo?}
 K -->|No| L[Rechazar certificación]
 K -->|Sí| M[CertificateIssued]
 G --> N[OperationalEventStored]
 I --> N
 M --> N
```

Conexiones entre contextos: las políticas `FefoPolicy`, `ShipmentPolicy`, `ShipmentTemperaturePolicy` se invocan desde casos de uso; el contrato de eventos pertenece al contexto `events`. Para evitar un acoplamiento temporal roto, la capa de compatibilidad heredada `/api/operations` y la API tipada `/api/v1` realizan las mismas mutaciones de negocio.

## Flujos de usuario e IoT simulado

- Las lecturas del transporte se asocian a `shipmentId` y `batchId` y se excluyen de la evaluación térmica de almacén. Escenarios: normal, riesgo, interrupción y detener. El servidor puede repetir lecturas cada minuto con `REFRIO_MONITORING_SCHEDULED=true`.
- La liberación de lotes requiere Supervisor, justificación, fecha vigente y ausencia de riesgos críticos activos o pendientes. No se libera automáticamente al recuperar la temperatura. La merma sigue el flujo existente.
- El Supervisor asigna al Operario por nombre de usuario. El Operario asignado actualiza ETA, posición y condiciones simuladas. Los avisos relacionados se muestran al destinatario, sin permitirle modificar las incidencias del transportista.
- Los nuevos inventarios y lotes de Minoristas llevan `ownerId`; recepción crea IDs por destinatario y por despacho. Los registros históricos sin propietario no se asignan automáticamente ni se muestran a otros Minoristas: requieren revisión y migración administrativa. El almacén de distribución sigue siendo compartido para la demostración, no un sistema multiempresa.
- El informe de trazabilidad exige evidencia del despacho y de cada lote; identifica desviaciones y origen simulado. No acredita inocuidad ni equivale a un certificado oficial.
- Para recuperación por correo en Render configurar `SMTP_HOST`, `SMTP_PORT`, `SMTP_USERNAME`, `SMTP_PASSWORD`, `SMTP_FROM`, `SMTP_AUTH`, `SMTP_STARTTLS` y `FRONTEND_PUBLIC_URL` (sin fragmento). No se simula el envío ni se expone el token al usuario. Si el proveedor no está disponible, se informa de ello. El servicio requiere credenciales y conectividad SMTP reales.

### Complementos finales

Cancelación solo antes de salida, con reposición transaccional de las reservas y auditoría; reporte de daño por destinatario; notificaciones leídas por cuenta; escenarios progresivos de calentamiento y enfriamiento. La exposición térmica es una estimación basada en intervalos observados de hasta 120 segundos, no mide periodos sin señal ni acredita inocuidad. Los datos simulados no equivalen a mediciones físicas.

### Configuración de IoT y escalamiento

Al iniciar un despacho se captura una política térmica por lote y se inicia una lectura normal simulada. Los límites personalizados (mínimo, máximo y minutos) son parámetros académicos, no normas de inocuidad. Se genera riesgo de exposición acumulada prolongada y se señala una incidencia crítica sin resolver a los cinco minutos. Las cuentas de Operarios se consultan mediante un catálogo autorizado para Supervisores.
