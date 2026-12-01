# Come Tranqui — Backend

Backend de **Come Tranqui** (DSY1107 — Desarrollo Cloud Native I, Duoc UC): ofertas de productos aptos y locales
seguros para personas con celiaquía, APLV, intolerancia a la lactosa o dieta vegana.

| Etapa | Qué agrega | Versión visible (grupo Cognito) |
|---|---|---|
| EP1 | API Spring Boot como OAuth2 Resource Server (JWT de Cognito con login de Google) detrás de API Gateway | **v1** — sin grupo / `user1` |
| EP2-EP3 | Scraper en AWS Lambda → mensajería → PostgreSQL (RDS); reglas de distribución y notificaciones | **v2** — `user2` |
| Final | Mensajería 100 % administrada: **SQS** (colas + DLQ) y **Kinesis Data Streams** (+ Firehose → S3); dashboard en tiempo real y panel de ingeniería | **v3** — `admin` |

Frontend: [ComeTranqui-Frontend](https://github.com/michmelo/ComeTranqui-Frontend), en producción en
https://cometranqui.vercel.app. Guion de la defensa: [`docs/DEMO-EFT.md`](docs/DEMO-EFT.md). Inventario de tecnologías y por qué: [`docs/INFORME-TECNOLOGIAS-Y-JUSTIFICACION.pdf`](docs/INFORME-TECNOLOGIAS-Y-JUSTIFICACION.pdf). Flujo por rol y capturas: [`docs/INFORME-FLUJO-Y-DEFENSA.md`](docs/INFORME-FLUJO-Y-DEFENSA.md). Por qué se reemplazó
Kafka: [`docs/DECISION-SQS-KINESIS.md`](docs/DECISION-SQS-KINESIS.md). La versión con Kafka queda en el tag `v2-kafka`.

## Arquitectura

```
 EventBridge (06:00) ─► Lambda cometranqui-scraper ─SendMessageBatch─► SQS ct-ofertas-ingesta ─┐ (DLQ ct-ofertas-ingesta-dlq)
                                                   └───────────────► SQS ct-locales-ingesta ─┤ (DLQ ct-locales-ingesta-dlq)
                                                                                            ▼
                                            ConsumidorOfertas / ConsumidorLocales ─► RDS PostgreSQL (UPSERT)
                                                    │ baja de precio ≥ 20 %
                                                    ▼
                                    SQS ct-alertas ─► EnrutadorAlertas (reglas) ─► notificaciones de usuarios

 Navegador (page views, búsquedas, clics) ─┐
 Backend (ingesta, alertas, DLQ, scraper) ─┴─PutRecords─► Kinesis ct-actividad (2 shards, clave = usuario)
                                                              ├─► Firehose ct-actividad-s3 ─► S3 actividad/ (histórico)
                                                              └─► ConsumidorKinesis (por shard, checkpoint en RDS)
                                                                     ├─► metrica_minuto / actividad_evento ─► /api/admin/dashboard
                                                                     └─► anomalías ─► SQS ct-alertas-admin ─► alerta_admin

 Navegador ─► Vercel / EC2 (Next.js) ─► API Gateway (JWT) ─► Spring Boot (EC2, LabInstanceProfile) ─► RDS / SQS / Kinesis
```

**Regla de diseño:** SQS para *trabajo discreto* que se procesa una vez (con reintentos y DLQ nativa); Kinesis para
el *flujo masivo* de actividad, ordenado por usuario, releíble y con varios lectores (dashboard + Firehose).

## Mensajería SQS (`mensajeria/`)

- **Catálogo** (`app.mensajeria` en `application.yml`): única fuente de verdad de los nombres de cola. Cada cola
  tiene su DLQ `<nombre>-dlq` con redrive `maxReceiveCount = 3`.
- **Consumidores** (`mensajeria/sqs/PollerSqs`): N hilos con long polling de 20 s. Estrategia proporcional a la falla:

  | Resultado | Qué pasa |
  |---|---|
  | Éxito | `DeleteMessage` (at-least-once; los servicios son idempotentes) |
  | Falla **definitiva** (JSON inválido, Bean Validation, integridad) | Se envía de inmediato a la DLQ con el motivo como atributo y se borra |
  | Falla **transitoria** (base o AWS caídos) | No se borra; visibilidad con backoff 2ⁿ s; al 3.er intento SQS la mueve sola a la DLQ |

- **Publicación**: el dominio emite por el puerto `eventos/PublicadorEventos`; `SqsPublicadorEventos` lo implementa.
- **Métricas** (`MetricasConsumo`): procesados, reintentos, enviados a DLQ y latencia en cola (equivalente al lag).

## Streaming Kinesis (`streaming/`)

| Pieza | Qué hace |
|---|---|
| `EventoActividad` | Contrato del evento: `eventoId` (dedupe), `tipo`, `usuario`, `sesion`, `version`, `restriccion`, `comuna`, `datos`, `ocurridoEn` |
| `ActividadPublisher` | Buffer en memoria → `PutRecords` cada 1 s en lotes de ≤ 500; reencola lo rechazado (throttling) |
| `ActividadController` | `POST /api/public/actividad`: lotes del navegador (≤ 50 eventos, tipos permitidos, JWT opcional) |
| `ConsumidorKinesis` | `GetRecords` por shard cada 1 s, checkpoint en `kinesis_checkpoint`, registra `millisBehindLatest` |
| `AgregadorMetricas` | Inserta idempotente en `actividad_evento` y suma en `metrica_minuto` |
| `DetectorAnomalias` | Pico de tráfico, mensaje en DLQ, baja destacada, scraper manual → `ct-alertas-admin` |
| `DashboardController` | `/api/admin/dashboard/{resumen,serie,feed,alertas,salud}` y `POST /simular?n=` (carga sintética) |

## Panel de ingeniería (`/api/admin/mensajeria`, rol ADMIN)

| Recurso | Endpoints |
|---|---|
| Colas | `GET/POST /colas`, `PATCH/DELETE /colas/{nombre}`, `POST /colas/{nombre}/purgar`, `POST /colas/{nombre}/mensajes` |
| DLQ | `GET /colas/{dlq}/mensajes`, `POST /colas/{dlq}/mensajes/{id}/reprocesar`, `DELETE /colas/{dlq}/mensajes/{id}`, `POST /colas/{dlq}/redrive` |
| Streams | `GET/POST /streams`, `PATCH /streams/{nombre}` (shards, retención), `DELETE /streams/{nombre}` |
| Reglas | `GET/POST /reglas`, `PUT/DELETE /reglas/{id}`, `PATCH /reglas/{id}/estado` |
| Pruebas | `POST /pruebas`, `GET /pruebas/{eventoId}?reglas=` |

Los recursos del catálogo están protegidos contra eliminación. Errores en Problem Details (RFC 9457).

## Otros endpoints

| Método | Ruta | Acceso |
|---|---|---|
| GET | `/api/public/health`, `/api/public/ofertas`, `/api/public/ofertas/supermercados`, `/api/public/locales` | Público |
| POST | `/api/public/actividad` | Público (JWT opcional) |
| GET | `/api/me` (incluye `version`), `/api/user/locales` | JWT |
| GET/PUT | `/api/user/suscripciones` · GET `/api/user/notificaciones` · POST `/api/user/notificaciones/{id}/leida` | JWT + `user2` o `admin` |
| POST | `/api/admin/scraper/run` · `/api/admin/**` | JWT + `admin` |

## Seguridad

- JWT de Cognito validado dos veces: autorizador JWT de API Gateway y `SecurityConfig` (issuer, firma, `token_use`,
  `client_id`). Grupos de Cognito → roles (`CognitoJwtAuthenticationConverter`); `VersionApp` calcula la versión.
- SQS, Kinesis, Firehose y Lambda con IAM (`LabRole` / `LabInstanceProfile`): sin puertos expuestos ni contraseñas
  propias. La clave de la base vive en SSM Parameter Store.

## Ejecutar en local

```bash
cp .env.example .env                 # completar COGNITO_*; AWS_PROFILE con credenciales del Learner Lab
docker compose up -d                 # Postgres :5432
bash infra/01-mensajeria-aws.sh      # colas, stream y Firehose (una vez)
mvn spring-boot:run                  # Flyway crea las tablas
# Sin AWS: MENSAJERIA_CONSUMIDORES=false STREAMING_PUBLICAR=false STREAMING_CONSUMIR=false mvn spring-boot:run
```

## Pruebas

```bash
mvn -B test                          # usar JDK 17 o 21 (Mockito aún no soporta JDK 24)
cd scraper-lambda && mvn -B test
```

## Despliegue en AWS (Learner Lab, us-east-1)

Todo se crea con el AWS CLI y es idempotente: sirve igual en una cuenta nueva (por ejemplo, cuando se agota el
presupuesto de un laboratorio). Los IDs que genera cada cuenta (Cognito, API Gateway, IP elásticas) se guardan en SSM
(`/cometranqui/*`) y los demás scripts los leen: no hay IDs escritos a mano.

```bash
# 1. Credenciales del laboratorio: Learner Lab → AWS Details → AWS CLI → pegar en ~/.aws/credentials (caducan en ~4 h)
bash infra/00-base.sh --con-frontend   # llave SSH, grupos de seguridad, EC2 backend y frontend con IP elástica
bash infra/02-rds.sh                   # PostgreSQL 16 (5-10 min)
bash infra/04-cognito.sh               # user pool, dominio, cliente, grupos admin/user1/user2 (+ Google si hay credenciales)
bash infra/05-apigateway.sh            # API Gateway: autorizador JWT, rutas y preflight de CORS
bash infra/01-mensajeria-aws.sh        # SQS + DLQ, Kinesis ct-actividad, S3 y Firehose
bash infra/03-deploy-backend.sh        # compila y despliega el backend (Flyway crea las tablas)
bash infra/deploy-lambda.sh            # Lambda del scraper + horario diario (06:00 Santiago)
bash infra/06-frontend.sh              # .env.local, EC2 del frontend y Vercel (producción)
bash infra/verificar.sh                # 36 comprobaciones de punta a punta (roles, CORS, SQS, Kinesis, DLQ, Firehose)
```

Día a día: `bash infra/levantar.sh` al iniciar el laboratorio (enciende todo y ejecuta el scraper) y
`bash infra/apagar.sh [--streaming]` al terminar (detiene la RDS; `--streaming` borra el stream y Firehose, que cobran por
hora). Las EC2 conservan su IP elástica y los servicios arrancan solos al encenderlas.

### Google como proveedor de identidad
Cognito necesita un ID de cliente OAuth de Google (no se puede crear con el AWS CLI):
1. Google Cloud → APIs y servicios → Credenciales → ID de cliente OAuth (aplicación web).
2. En «URI de redireccionamiento autorizados» agregar `https://<dominio de Cognito>/oauth2/idpresponse`
   (`04-cognito.sh` imprime la URL exacta).
3. Guardar `GOOGLE_CLIENT_ID` y `GOOGLE_CLIENT_SECRET` en `~/.cometranqui-google.env` (fuera del repositorio) y volver a
   ejecutar `bash infra/04-cognito.sh`.

### Asignar versiones a las cuentas
`bash infra/asignar-grupo.sh correo@gmail.com user2` (la persona debe haber iniciado sesión una vez y luego cerrar sesión
y volver a entrar). `--listar` muestra usuarios y grupos.

## Variables de entorno

Ver [`.env.example`](.env.example): `COGNITO_ISSUER_URI`, `COGNITO_CLIENT_ID`, `FRONTEND_ORIGIN`, `DB_URL`, `DB_USER`,
`DB_PASS`, `AWS_REGION`, `AWS_PROFILE` (solo local), `SQS_*`, `KINESIS_STREAM`, `MENSAJERIA_CONSUMIDORES`,
`STREAMING_PUBLICAR`, `STREAMING_CONSUMIR`, `UMBRAL_PICO`, `SCRAPER_LAMBDA_NAME`.
