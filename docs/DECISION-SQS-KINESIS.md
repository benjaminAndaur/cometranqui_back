# Decisión de arquitectura: de Kafka a SQS + Kinesis

> Base para el informe ejecutivo (EP5, ≤ 5 páginas) y para defender la decisión ante el docente.
> Respaldo: la versión con Kafka queda en el tag `v2-kafka` de ambos repositorios.

## 1. Problema

Come Tranqui movía datos con un broker Kafka propio (EC2 t3.small, KRaft, SASL/SCRAM, Kafka UI). Para la entrega
final se pide además **streaming de datos masivos**: un dashboard que muestre en tiempo real lo que pasa en el sitio.
Había que decidir si seguir creciendo sobre el broker propio o pasar a servicios administrados.

## 2. Decisión

**Reemplazar Kafka por dos servicios administrados, cada uno en el trabajo que mejor hace:**

| Flujo | Naturaleza | Servicio |
|---|---|---|
| Scraper → backend (ofertas, locales) | Lote diario, cada mensaje se procesa una vez, sin orden | **SQS** + DLQ |
| Baja de precio → notificaciones | Tarea discreta con reintentos | **SQS** + DLQ |
| Actividad del sitio → dashboard | Flujo continuo y masivo, orden por usuario, varios lectores | **Kinesis Data Streams** |
| Histórico de la actividad | Archivo para analítica posterior | **Firehose → S3** |
| Anomalías del stream → administrador | Aviso que se atiende una vez | **SQS** + DLQ |

## 3. Argumentos

1. **Encaje con la carga real.** El scraper corre una vez al día y entrega un lote: es trabajo para una cola, no un
   flujo continuo. Cada oferta se guarda con UPSERT idempotente, así que no se necesitaba orden ni replay. SQS da
   reintentos y DLQ **nativos** (redrive, `maxReceiveCount`), que en Kafka había que programar a mano
   (`DefaultErrorHandler`, topic `ofertas.dlt`, tabla `mensaje_fallido`, reproceso manual).
2. **Donde sí hay streaming masivo, Kinesis ofrece lo mismo que Kafka**, administrado: shards ≈ particiones (orden por
   clave de partición), retención y replay, varios consumidores independientes, `millisBehindLatest` ≈ lag, y
   Firehose → S3 sin escribir código. Es el contenido de los laboratorios del curso.
3. **Operación y costo.** Kafka exigía una EC2 24/7, IP elástica, disco, actualizaciones, usuarios SCRAM, Kafka UI y
   scripts para levantarlo en cada sesión del Learner Lab. SQS cobra por uso (el primer millón de solicitudes al mes
   es gratis); Kinesis cobra ≈ USD 0,015 por shard-hora (2 shards ≈ USD 0,72/día) y se puede borrar y recrear con
   `apagar.sh --streaming` / `levantar.sh`.
4. **Seguridad.** La Lambda publicaba al puerto 9092 **abierto a Internet** con contraseñas guardadas en SSM. Ahora
   todo usa IAM (`LabRole`): ningún puerto expuesto, ninguna contraseña propia.
5. **Una sola nube y observabilidad integrada.** Cognito, API Gateway, RDS, Lambda y EC2 ya estaban en AWS. Las
   métricas salen en CloudWatch y en el panel propio (`/ingenieria`, `/admin`), sin depender de Kafka UI.

## 4. Alternativas descartadas

| Alternativa | Por qué no |
|---|---|
| Mantener Kafka y sumar el dashboard encima | Más carga sobre un broker de 2 GB y más operación; sin DLQ nativa |
| Amazon MSK (Kafka administrado) | Mínimo 2 brokers y costo por hora alto; no disponible / caro en Learner Lab |
| Solo SQS (también para el dashboard) | Sin orden ni replay ni varios lectores: Firehose no puede leer de SQS |
| Solo Kinesis (también para la ingesta) | Sin DLQ ni borrado por mensaje; reintentar un registro malo bloquea el shard |
| SSE/WebSocket para el dashboard | API Gateway HTTP API no mantiene conexiones abiertas; se usa polling de 3 s (cuasi real) |

## 5. Configuración y su porqué

| Parámetro | Valor | Razón |
|---|---|---|
| Kinesis shards | 2 | 2 MB/s y 2000 registros/s de escritura; el simulador de 10 000 eventos los estresa sin saturar el presupuesto |
| Clave de partición | `sub` del usuario (o id de pestaña si es anónimo) | Orden por usuario; los anónimos se reparten entre shards |
| Retención Kinesis | 24 h | Suficiente para reprocesar un día; el histórico completo está en S3 |
| Lectura | `GetRecords` 1/s por shard, checkpoint en RDS | Bajo el límite de 5 lecturas/s; sin KCL para no depender de DynamoDB |
| SQS visibility | 60 s | Mayor que el tiempo de proceso de un lote de 10 mensajes |
| `maxReceiveCount` | 3 | Tolera fallas transitorias cortas; tras 3 va a la DLQ |
| Long polling | 20 s | Menos solicitudes vacías (menos costo) y menos latencia |
| Retención DLQ | 14 días | Tiempo de sobra para revisar y reprocesar |
| Umbral de pico | 300 eventos/min | Alerta ALTA en el dashboard |

## 6. Resultados verificables (llenar con evidencia propia)

- [ ] Captura de las 4 colas + 4 DLQ en la consola SQS y en `/ingenieria`.
- [ ] Mensaje inválido enviado a `ct-ofertas-ingesta` → aparece en la DLQ con tipo DEFINITIVA → redrive.
- [ ] `POST /simular?n=10000` → eventos/min sobre el umbral, `millisBehindLatest` sube y vuelve a 0, alerta PICO_TRAFICO.
- [ ] Objetos JSON Lines en `s3://ct-actividad-<cuenta>/actividad/…`.
- [ ] Resharding 2 → 3 shards desde `/ingenieria` y el consumidor detecta los shards nuevos.
- [ ] Login con 3 cuentas: v1, v2 (sin paneles; 403 en `/api/admin/*`), v3.

## 7. Riesgos y límites (reconocidos)

- **Dependencia del proveedor (lock-in):** el código de mensajería queda atado a AWS. Mitigación: el dominio solo
  conoce el puerto `PublicadorEventos`.
- **SQS estándar es at-least-once y sin orden:** se deduplica por `eventoId` y se usa UPSERT.
- **Límites de tamaño:** 256 KB por mensaje SQS; 1 MB por registro Kinesis.
- **Capacidad por shard:** 1 MB/s o 1000 registros/s de escritura; superarla devuelve
  `ProvisionedThroughputExceeded` (el productor reencola y reintenta).
- **Un solo consumidor Kinesis:** con varias instancias del backend se necesitaría la KCL (lease en DynamoDB) o
  Enhanced Fan-Out.
- **Credenciales del Learner Lab expiran** y el laboratorio apaga las EC2: la web queda en modo respaldo.
- **Rúbrica:** el enunciado original menciona Kafka y RabbitMQ; la equivalencia debe validarla el docente.

## 8. Recomendación y siguiente paso

Mantener SQS + Kinesis. Siguiente paso viable: pasar Kinesis a modo **on-demand** si el tráfico real es
irregular (no pagar shards ociosos) y consultar el histórico de S3 con **Athena** para reportes semanales.
