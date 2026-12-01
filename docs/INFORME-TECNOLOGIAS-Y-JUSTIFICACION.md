<div class="portada" markdown="1">

# Come Tranqui

## Informe técnico: todo lo que usamos y por qué

**DSY1107 — Desarrollo Cloud Native I · Duoc UC**

Evaluación Final Transversal · Evaluaciones Parciales 5 y 6

Fecha de los datos: 1 de diciembre de 2026

Repositorios: `github.com/benjaminAndaur/cometranqui_back` · `github.com/michmelo/ComeTranqui-Frontend`
Sitio: `https://cometranqui.vercel.app`

</div>

<div class="salto"></div>

## Índice

1. Resumen
2. Inventario por capa (qué es, por qué, alternativa descartada, costo y riesgo, dónde está)
3. Decisiones de arquitectura
4. Flujos paso a paso
5. Seguridad
6. Costos y operación
7. Resultados verificables
8. Equivalencia con la rúbrica
9. Riesgos y límites
10. Insumos para el informe ejecutivo de la EP5
11. Borrador de mensaje al profesor
12. Pendientes y glosario

> **Cómo leer este documento.** Es el material de base: contiene todo el detalle y todas las cifras. El informe ejecutivo de la EP5
> (hasta 5 páginas) se arma desde la sección 10, que ya viene ordenada como lo pide la rúbrica. Todas las cifras de la sección 7
> salen de mediciones hechas el 1 de diciembre de 2026 sobre la aplicación desplegada; donde algo es una estimación, se dice.

<div class="salto"></div>

## 1. Resumen

**Qué es.** Come Tranqui ayuda a personas con celiaquía, APLV, intolerancia a la lactosa o dieta vegana a encontrar ofertas de
supermercados y locales seguros. Un scraper diario junta ofertas y locales, una API los sirve y avisa de bajas de precio, y un panel de
administración muestra en tiempo real lo que ocurre en la página.

**Tres versiones según el rol del usuario** (grupos de Cognito):

| Grupo | Versión | Qué ve |
|---|---|---|
| sin grupo o `user1` | v1 | Solo el login con Google y los datos protegidos por JWT |
| `user2` | v2 | v1 más ofertas, mapa y notificaciones del scraper |
| `admin` | v3 | Todo lo anterior más el dashboard en tiempo real (`/admin`) y el panel de ingeniería (`/ingenieria`) |

**La decisión principal.** Mensajería 100 % administrada de AWS: **SQS** para el trabajo que se procesa una vez (con reintentos y cola de
mensajes muertos) y **Kinesis Data Streams** para el flujo masivo de actividad (ordenado por usuario y releíble), con **Firehose → S3**
para el histórico. Antes usábamos Apache Kafka en una máquina propia; se eliminó (queda guardado en el tag `v2-kafka`).

**Arquitectura.**

```
 EventBridge (06:00) ─► Lambda scraper ──SendMessageBatch──► SQS ct-ofertas-ingesta / ct-locales-ingesta (cada una con su DLQ)
                                                                    │
                                          Consumidores del backend ─┴─► RDS PostgreSQL (UPSERT idempotente)
                                                  │ baja de precio ≥ 20 %
                                                  ▼
                                      SQS ct-alertas ─► reglas de distribución ─► notificaciones de usuarios

 Navegador (visitas, búsquedas, clics) ─┐
 Backend (ingesta, alertas, DLQ)       ─┴─PutRecords─► Kinesis ct-actividad (2 shards, clave = usuario)
                                                           ├─► Firehose ─► S3 (histórico en JSON Lines)
                                                           └─► Consumidor por shard ─► métricas en RDS ─► Dashboard
                                                                    └─ anomalías ─► SQS ct-alertas-admin ─► alertas del dashboard

 Navegador ─► Vercel / EC2 (Next.js) ─► API Gateway (JWT de Cognito) ─► API Spring Boot (EC2) ─► RDS · SQS · Kinesis
```

**Estado al 1 de diciembre de 2026.**

- ✅ Desplegado y verificado en una cuenta AWS nueva: 36 de 36 comprobaciones de punta a punta.
- ✅ Frontend en producción (Vercel) y en EC2; backend, RDS, Lambda, SQS, Kinesis y Firehose funcionando.
- 🟡 Falta cargar Google en Cognito (necesita un ID de cliente de Google Cloud). Mientras tanto se probó con usuarios temporales de Cognito.
- 🔴 La rúbrica nombra RabbitMQ, Kafka (3 Zookeeper + 3 brokers) y Kafka-UI; lo cubrimos con equivalentes (sección 8) y falta la confirmación escrita del profesor.

<div class="salto"></div>

## 2. Inventario por capa

Cada tabla responde cinco preguntas por herramienta. «Costo» son estimaciones con precios de lista (ver sección 6).

### 2.1 Identidad y acceso

| Herramienta y uso | Por qué la elegimos | Alternativa descartada | Costo y riesgo | Dónde está |
|---|---|---|---|---|
| **Amazon Cognito** (user pool `ComeTranquiUserPool`). Es el IDaaS / tenant: guarda usuarios, emite los JWT y hospeda la página de login (Hosted UI clásica) | La rúbrica pide un IDaaS; federa con Google sin código propio; trae grupos que usamos como roles | Auth0 o Keycloak: más trabajo y costo; contraseñas propias: inseguro | Gratis hasta 10.000 usuarios activos al mes. Riesgo: dependemos del proveedor | `infra/04-cognito.sh` |
| **Cliente de app** `ComeTranquiFrontendClient`: público (sin secreto), flujo de código, scopes `openid email profile`, tokens de 1 hora y refresco de 30 días | Una web no puede guardar un secreto; el flujo de código es el recomendado frente al flujo implícito | Flujo implícito (obsoleto); cliente con secreto (se filtraría en el navegador) | Sin costo. Límite: la web no usa PKCE ni el token de refresco (mejora pendiente) | `04-cognito.sh`, `ComeTranqui-Frontend/src/lib/auth.ts` |
| **Grupos** `admin`, `user1`, `user2`: definen las versiones v3, v1 y v2 mediante el claim `cognito:groups` | Roles sin tabla propia; viajan firmados dentro del token | Tabla de roles en la base: otra fuente de verdad que mantener sincronizada | Sin costo. Límite: cambian solo al volver a iniciar sesión | `04-cognito.sh`, `infra/asignar-grupo.sh`, `security/CognitoJwtAuthenticationConverter.java` |
| **Google como proveedor de identidad** | Es la cuenta que ya tiene la gente | Usuario y clave propios de Cognito | Gratis. **Pendiente**: faltan el ID de cliente y el secreto | `04-cognito.sh` (se activa con `GOOGLE_CLIENT_ID` y `GOOGLE_CLIENT_SECRET`) |
| **OAuth 2.0 (código) + OpenID Connect + JWT** | Estándares exigidos por la rúbrica; el token es verificable sin consultar a Cognito | Sesiones propias con cookie | — | `auth.ts`, `security/SecurityConfig.java` |
| **API Gateway HTTP API** (el API Manager): expone el backend, valida el JWT y maneja CORS | La rúbrica pide un API Manager; la HTTP API es más simple y cuesta cerca de 3,5 veces menos que la REST API (US$1 contra US$3,5 por millón de solicitudes); autorizador JWT nativo | REST API: más funciones (planes de uso, WAF) que no necesitamos; exponer la EC2 sin filtro | Casi cero. Riesgo: el backend también escucha en el puerto 8080 y se defiende validando el JWT por su cuenta; esta API no mantiene conexiones abiertas (por eso no usamos SSE ni WebSocket) | `infra/05-apigateway.sh` |

### 2.2 Cómputo y hosting

| Herramienta y uso | Por qué la elegimos | Alternativa descartada | Costo y riesgo | Dónde está |
|---|---|---|---|---|
| **EC2 t3.micro × 2** (backend y frontend), Amazon Linux 2023, disco de 12 GB | La rúbrica pide desplegar en la nube; es lo que permite el laboratorio; t3.micro es algo más barata que t2.micro con los mismos 1 GB | Contenedores (ECS, Fargate): más piezas y costo; no se probaron en el laboratorio | ≈US$0,01 por hora cada una. Riesgo: 1 GB de memoria (Java con heap de 448 MB y swap) y una sola instancia, sin alta disponibilidad | `infra/00-base.sh`, `03-deploy-backend.sh` |
| **IP elástica × 2** | El laboratorio apaga las EC2 y la IP pública cambiaría; API Gateway necesita una IP fija | Nombre DNS propio con Route 53: otro costo | US$0,005 por hora cada una (AWS cobra toda IPv4 pública) | `00-base.sh` |
| **systemd + Nginx autofirmado** (frontend en EC2) | Los servicios arrancan solos al encender (se comprobó con un reinicio real); Nginx hace HTTPS y reenvía al puerto 3000 | Balanceador con certificado válido: ≈US$16 al mes | Certificado autofirmado: el navegador advierte. El sitio principal es Vercel | `00-base.sh`, `ComeTranqui-Frontend/scripts/deploy-ec2.sh` |
| **Lambda (Java 17, 1.024 MB, 300 s) + EventBridge Scheduler** (todos los días 06:00 hora de Santiago): el scraper | Corre una vez al día unos 2 minutos: se paga por uso en vez de tener un servidor encendido; va fuera de la VPC para salir a internet sin NAT (≈US$32 al mes) | Meter el scraper dentro del backend (ocupa memoria); una tarea en contenedores | Fracción de centavo por corrida. Límite: 15 minutos por ejecución; la corrida real tardó ≈113 s | `infra/deploy-lambda.sh`, `cometranqui_back/scraper-lambda/` |
| **Vercel**: frontend 24/7 en la URL pública, con datos de respaldo si el backend está apagado | Gratis, despliegue simple y sigue disponible aunque el laboratorio esté apagado | S3 + CloudFront o Amplify: más pasos | Gratis. Riesgo: es una cuenta externa a AWS y las variables `NEXT_PUBLIC_*` son visibles al público | `infra/06-frontend.sh`, `ComeTranqui-Frontend/` |

### 2.3 Datos y configuración

| Herramienta y uso | Por qué la elegimos | Alternativa descartada | Costo y riesgo | Dónde está |
|---|---|---|---|---|
| **RDS PostgreSQL 16.15** (db.t3.micro, 20 GB cifrado, privada, una zona): ofertas, locales, suscripciones, notificaciones, reglas, métricas y alertas | La rúbrica pide base de datos en la nube con entidades y repositorios; Postgres soporta JSONB (eventos) | DynamoDB: sin SQL, Flyway ni JPA; Aurora: más cara; Postgres dentro de la EC2: sin respaldos ni aislamiento | ≈US$0,43 al día más disco. Riesgo: sin Multi-AZ, respaldos de 1 día, y **sigue cobrando aunque se cierre el laboratorio** | `infra/02-rds.sh`, `src/main/resources/db/migration/V1…V5` |
| **Flyway + JPA/Hibernate** (`ddl-auto=validate`) | El esquema se versiona y se reproduce: al primer arranque en la cuenta nueva aplicó las 5 migraciones | `ddl-auto=update`: cambios sin control | — | `db/migration/` |
| **S3**: histórico de actividad que entrega Firehose | Barato y durable | Guardar todo en Postgres: crece sin límite (por eso allí solo se guardan 7 días) | ≈US$0,023 por GB al mes (hoy 2,7 MB). Límite: aún no se consulta (Athena sería el paso siguiente) | `01-mensajeria-aws.sh` |
| **SSM Parameter Store**: guarda los IDs que genera cada cuenta (Cognito, API, IPs) y la clave de la base (SecureString) | Gratis; evita IDs escritos a mano y claves en el repositorio | Secrets Manager: ≈US$0,40 por secreto al mes | Gratis. Límite: la clave de la base termina en un archivo con permisos 600 dentro de la EC2 | `infra/comun.sh` (función `cfg`) |

### 2.4 Mensajería y streaming

| Herramienta y uso | Por qué la elegimos | Alternativa descartada | Costo y riesgo | Dónde está |
|---|---|---|---|---|
| **SQS estándar + DLQ**: 4 colas (`ct-ofertas-ingesta`, `ct-locales-ingesta`, `ct-alertas`, `ct-alertas-admin`), cada una con su DLQ. Visibilidad 60 s, retención 4 días (14 en las DLQ), long polling de 20 s, redrive tras 3 recepciones | El trabajo es discreto: cada mensaje se procesa una vez y no importa el orden. Reintentos y DLQ vienen incluidos (antes había que programarlos) | Seguir con Kafka: más operación y sin DLQ nativa. SQS FIFO: solo si hiciera falta orden estricto | El primer millón de solicitudes al mes es gratis. Riesgo: entrega «al menos una vez» y sin orden, por eso todo es idempotente; mensajes de hasta 256 KB | `01-mensajeria-aws.sh`, `mensajeria/sqs/PollerSqs.java` |
| **Kinesis Data Streams** `ct-actividad`: modo aprovisionado, 2 shards, retención 24 h, clave de partición = usuario | La actividad es un flujo continuo y masivo donde importa el orden por usuario, hay varios lectores (dashboard y Firehose) y se puede releer | Solo SQS: no conserva orden ni se puede releer, y Firehose no lee de SQS. MSK (Kafka administrado): costo por hora alto | **≈US$0,72 al día con 2 shards, aunque no haya tráfico.** Límite por shard: 1 MB/s o 1.000 registros/s de escritura | `01-mensajeria-aws.sh`, `streaming/` |
| **Firehose → S3** `ct-actividad-s3`: buffer de 60 s o 1 MiB, un evento por línea | Lee el mismo stream sin escribir código y archiva el histórico completo | Un consumidor propio que escriba en S3 | Centavos por GB. Límite: empieza a leer desde el momento de su creación | `01-mensajeria-aws.sh` |
| **Kafka (eliminado)**: antes una EC2 t3.small con KRaft, usuarios SCRAM y Kafka UI | Se retiró por encaje con la carga, costo operativo y seguridad (ver sección 3) | — | Ahora: sin broker que mantener ni puerto 9092 abierto | Tag `v2-kafka` en ambos repositorios |
| **RabbitMQ (nunca se usó)** | La rúbrica lo nombra; el proyecto no lo incluye | — | Ver sección 8 | — |

### 2.5 Backend (API) y scraper

| Herramienta y uso | Por qué la elegimos | Alternativa descartada | Costo y riesgo | Dónde está |
|---|---|---|---|---|
| **Java 17 + Spring Boot 3.3.3** (web, validación, JPA, seguridad) | La rúbrica pide microservicios Java con Spring Boot | Node o Python: no cumplen el formato | — | `cometranqui_back/src/main/java/cl/duoc/cometranqui/` (61 archivos, 4.823 líneas) |
| **Spring Security — OAuth2 Resource Server** | Valida el JWT (emisor, firma, `token_use=access` y `client_id`) y convierte los grupos en roles; es la segunda capa tras API Gateway | Un filtro escrito a mano | — | `security/SecurityConfig.java` |
| **AWS SDK para Java v2** (sqs, kinesis, lambda) 2.28.16 | Cliente oficial y el mismo estilo de los ejemplos del profesor | Spring Cloud AWS o Spring Cloud Stream: ocultan justo lo que hay que explicar | — | `aws/AwsConfig.java` |
| **Consumidores propios** con long polling (`PollerSqs`) y lector de Kinesis con checkpoint en la base | Control explícito de la estrategia de errores: falla definitiva a la DLQ de inmediato, falla transitoria con espera creciente | `@SqsListener` y la librería KCL (necesita DynamoDB, que el laboratorio puede restringir) | Límite: la concurrencia se maneja a mano y con una sola instancia del backend | `mensajeria/sqs/PollerSqs.java`, `streaming/ConsumidorKinesis.java` |
| **Lambda scraper**: Jsoup, Jackson, parsers por tienda, respeto de `robots.txt`, OpenStreetMap (Overpass) para los locales con un respaldo si no responde | Cada tienda publica distinto (HTML, Shopify, WooCommerce); se publica con `SendMessageBatch` de a 10 | Un solo parser genérico | Límite: Santa Isabel y Tasty Free devolvieron 0 ofertas en la última corrida; Overpass no respondió y se usó el respaldo | `cometranqui_back/scraper-lambda/` (24 archivos, 1.935 líneas) |
| **Maven + JDK 21** | Estándar de Spring Boot y lo que ya usaba el proyecto; se compila con `mvn package` | Gradle | Límite: el repositorio no incluye el wrapper `mvnw` (hay que tener Maven instalado) y con JDK 24 las pruebas con Mockito no corren | `pom.xml` |

### 2.6 Frontend

| Herramienta y uso | Por qué la elegimos | Alternativa descartada | Costo y riesgo | Dónde está |
|---|---|---|---|---|
| **Next.js 16.3.3 (App Router) + React 19.2.8 + TypeScript 5** | La rúbrica pide un frontend completo y modular; despliega directo en Vercel | Angular (lo pide el formato de la EP5, ver sección 9) | Riesgo: Next 16 tiene cambios incompatibles con versiones anteriores | `ComeTranqui-Frontend/src/` (26 archivos, 3.920 líneas) |
| **Tailwind CSS 4** | Estilos rápidos y consistentes | CSS a mano | — | `src/app/globals.css` |
| **Leaflet 1.9.4** | Mapa de locales con teselas de OpenStreetMap, sin llave de API | Google Maps: requiere tarjeta y llave | — | `src/app/components/MapaSection.tsx` |
| **Gráficos en SVG propio** (sin librería) | El dashboard solo necesita barras y rankings; evita sumar una dependencia | Recharts: más peso para un solo gráfico | — | `src/app/admin/components/graficos.tsx` |
| **Consulta cada 3 s** (polling) para el dashboard | API Gateway HTTP no mantiene conexiones abiertas; el retraso total es de unos segundos | SSE o WebSocket: exigirían otra arquitectura | Es «casi tiempo real», no instantáneo | `src/app/admin/page.tsx` |
| **Registro de actividad en lotes** cada 3 s | No frena la página y reduce las llamadas | Una llamada por evento | Si el navegador se cierra, se pierde lo pendiente | `src/lib/actividad.ts` |
| **Versiones por rol** | Una sola función decide v1, v2 o v3 a partir del grupo | Una página por rol | La web solo oculta; el backend vuelve a validar | `src/lib/versiones.ts` |

### 2.7 Infraestructura como código y calidad

| Herramienta y uso | Por qué la elegimos | Alternativa descartada | Costo y riesgo | Dónde está |
|---|---|---|---|---|
| **Scripts bash con AWS CLI**: 13 scripts, 1.273 líneas (`00-base` a `06-frontend`, `verificar`, `asignar-grupo`, `levantar`, `apagar`) | El laboratorio no permite crear roles IAM (lo que rompe CloudFormation y Terraform); los scripts son idempotentes y legibles | CloudFormation o Terraform | Límite: no son declarativos (no detectan cambios ni borran solos) y dependen de Git Bash en Windows | `cometranqui_back/infra/` |
| **Pruebas**: 11 unitarias en la API y 23 en la Lambda, más `verificar.sh` con 36 comprobaciones contra AWS | Las unitarias son rápidas; `verificar.sh` prueba lo que ninguna unitaria prueba (roles, CORS, colas, stream, DLQ, S3) | Pruebas de integración con Testcontainers: se borraron junto con Kafka | Límite: el frontend no tiene pruebas automáticas (solo `tsc`, `lint` y `build`) | `src/test/`, `infra/verificar.sh` |
| **Git y GitHub**: 31 commits en el backend y 16 en el frontend; PR con descripción; tag `v2-kafka` como respaldo | Lo exige la entrega («buenas prácticas de versionamiento») | — | El repositorio del frontend es de la compañera: el PR se mergea allí | `github.com/benjaminAndaur/cometranqui_back` |
| **Playwright** | Capturas de las pantallas de los 3 roles | Capturas manuales | — | `docs/capturas/` |

**Dependencias de prueba sin uso.** Tras borrar los tests de Kafka, el `pom.xml` aún declara `spring-boot-testcontainers`, `testcontainers` y
`awaitility`. No afectan el funcionamiento; conviene limpiarlas.

<div class="salto"></div>

## 3. Decisiones de arquitectura

**D1. De Kafka a SQS + Kinesis.**
*Contexto:* un broker propio en EC2 para una carga que es, en su mayoría, un lote diario. *Decisión:* SQS para el trabajo discreto y Kinesis
para el flujo masivo. *Razones:* (1) el scraper entrega un lote y cada oferta se guarda una vez con UPSERT: es trabajo de cola; (2) SQS trae
reintentos y DLQ, que con Kafka había que programar a mano; (3) Kinesis cubre el streaming: shards, orden por clave, retención, varios
lectores y medición del atraso; (4) sin EC2, disco ni usuarios propios que mantener; (5) la Lambda ya no publica a un puerto abierto a
internet con contraseñas: usa IAM. *Consecuencias:* dependencia de AWS; se pierde el «tópico por restricción» y se reemplaza por reglas en
la base de datos.

**D2. Consulta cada 3 s en vez de SSE o WebSocket.** API Gateway HTTP no mantiene conexiones abiertas. El dashboard se actualiza solo cada 3
segundos; el atraso real del pipeline es de ≈1-2 s más ese intervalo.

**D3. Checkpoint propio en la base en vez de KCL.** La librería KCL necesita una tabla en DynamoDB; el laboratorio puede restringirla. Con una
sola instancia del backend basta con guardar en Postgres el último número de secuencia por shard. *Límite:* con varias instancias habría que
repartir los shards.

**D4. HTTP API en vez de REST API.** Misma función de autorizador JWT, cerca de 3,5 veces más barata. Se pierden planes de uso y WAF, que no
usamos.

**D5. El backend vuelve a validar el JWT y el rol.** API Gateway filtra la entrada, pero el puerto 8080 de la EC2 es accesible. Por eso la
API valida emisor, firma, tipo de token y `client_id`, y exige roles por ruta. La web solo oculta pantallas.

**D6. Todo es idempotente.** SQS y Kinesis entregan «al menos una vez». Cada evento lleva un `eventoId`; las ofertas se guardan con UPSERT y
las notificaciones con una clave única por usuario y evento.

**D7. Clave de partición = usuario (o pestaña si es anónimo).** Los eventos de una misma persona caen en el mismo shard y conservan el orden;
distintas personas se reparten entre shards.

**D8. Scripts de AWS CLI en vez de CloudFormation.** El laboratorio no deja crear roles IAM. Los scripts guardan los IDs generados en SSM y
reproducen todo en una cuenta nueva (se hizo exactamente eso cuando se agotó el presupuesto de la anterior).

<div class="salto"></div>

## 4. Flujos paso a paso

**4.1 Del scraper a las ofertas.**
1. EventBridge Scheduler invoca la Lambda a las 06:00 (o el admin la ejecuta con `POST /api/admin/scraper/run`).
2. La Lambda scrapea las tiendas y OpenStreetMap, y publica en `ct-ofertas-ingesta` y `ct-locales-ingesta` con `SendMessageBatch` (lotes de 10).
3. Los consumidores de la API leen con long polling, validan cada mensaje y hacen UPSERT en RDS.
4. Si el precio bajó al menos 20 %, la API publica una alerta en `ct-alertas`.

**4.2 De la baja de precio a la notificación.** El enrutador lee `ct-alertas`, evalúa las reglas de distribución (restricción, descuento
mínimo y tienda) y crea una notificación por cada usuario suscrito a la restricción. La clave única `(usuario, evento)` impide duplicados.

**4.3 De la página al dashboard.**
1. El navegador junta visitas, búsquedas, filtros y clics y los envía cada 3 s a `POST /public/actividad`.
2. La API valida (tipos permitidos, máximo 50 eventos) y los pone en un buffer; cada segundo los envía a Kinesis con `PutRecords` (hasta 500 por lote).
3. El consumidor lee cada shard cada segundo, guarda los eventos (descartando duplicados) y suma las métricas por minuto.
4. El detector de anomalías manda a `ct-alertas-admin` los picos, los mensajes en DLQ y las bajas destacadas; otro consumidor los guarda para el feed.
5. En paralelo, Firehose lee el mismo stream y archiva el histórico en S3.

**4.4 Manejo de errores (DLQ).**

| Tipo de falla | Ejemplo | Qué hace el consumidor |
|---|---|---|
| **Definitiva** | JSON malformado, campos obligatorios vacíos | Reintentar no sirve: lo envía **de inmediato** a la DLQ con el motivo y lo borra de la cola |
| **Transitoria** | Base de datos o servicio caído | No lo borra; alarga la visibilidad con espera creciente (2, 4, 8… s); al tercer intento SQS lo mueve solo a la DLQ |

Desde `/ingenieria` se puede revisar cada mensaje muerto, reprocesarlo, descartarlo o pedir un *redrive* de toda la cola.

<div class="salto"></div>

## 5. Seguridad

| Capa | Qué hace |
|---|---|
| **Cognito** | Emite el JWT; el grupo viaja firmado en `cognito:groups` |
| **API Gateway** | Rechaza con 401 lo que no trae un JWT válido en `/user`, `/admin` y `/me`; `/public` es abierta; el preflight de CORS (OPTIONS) va sin token porque el navegador no lo envía |
| **API (Spring Security)** | Segunda validación del JWT y control de rol en cada ruta |
| **Red** | Grupos de seguridad: SSH solo desde la IP del administrador; el puerto 8080 abierto porque API Gateway no tiene IP fija; la base de datos solo acepta conexiones desde el grupo del backend |
| **IAM** | Todo con el rol del laboratorio: ya no hay contraseñas propias para mensajería ni puertos de broker expuestos |
| **Secretos** | La clave de la base está en SSM (SecureString); nada de claves en los repositorios |

**Matriz de roles.** Se comprobó con tokens reales de Cognito (`verificar.sh`); las celdas de `user1` en `/admin/mensajeria` no se probaron
una por una, pero siguen la misma regla `hasRole("ADMIN")` de `/api/admin/**` que sí se probó con `user1` en el dashboard.

| Ruta | sin token | user1 (v1) | user2 (v2) | admin (v3) |
|---|---|---|---|---|
| `GET /public/health` | 200 | 200 | 200 | 200 |
| `GET /user/locales` | 401 | 200 | 200 | 200 |
| `GET /user/notificaciones` | 401 | 403 | 200 | 200 |
| `GET /admin/mensajeria/colas` | 401 | 403 | 403 | 200 |
| `GET /admin/dashboard/resumen` | 401 | 403 | 403 | 200 |

**Origen no permitido:** un preflight desde otro sitio recibe 403. **Callback no registrada** en Cognito: `redirect_mismatch` (400).

**Lo que ya no existe:** el puerto 9092 público, los usuarios SCRAM y el broker en una EC2.

**Lo que sigue pendiente:** PKCE en el login, uso del token de refresco, certificado válido en la EC2 del frontend.

<div class="salto"></div>

## 6. Costos y operación

> **Importante.** Cost Explorer devolvió «0» en el laboratorio, que no es un dato creíble. Las cifras siguientes son **estimaciones con precios de
> lista** (us-east-1, 1 de diciembre de 2026). El saldo real se lee en el panel del Learner Lab («Used $X of $50»).

| Recurso encendido | Estimado por día |
|---|---|
| 2 EC2 t3.micro (≈US$0,0104/h cada una) | ≈US$0,50 |
| 2 discos de 12 GB | ≈US$0,06 |
| 2 IPv4 públicas (US$0,005/h cada una) | ≈US$0,24 |
| RDS db.t3.micro + 20 GB | ≈US$0,50 |
| Kinesis, 2 shards (US$0,015 por shard-hora) | ≈US$0,72 |
| SQS, Lambda, API Gateway, Cognito, S3, SSM, Firehose | ≈US$0 (dentro de los niveles gratuitos o centavos) |
| **Total, todo encendido** | **≈US$2,0 al día (≈US$60 al mes)** |
| **Total, apagado** (`apagar.sh --todo --streaming`) | **≈US$0,4 al día** (discos, IP y almacenamiento de la base) |

Con US$50 de presupuesto, todo encendido alcanza para unos 25 días. **Kinesis es el recurso más caro y cobra aunque no haya tráfico.**

**Operación diaria.**
- Al iniciar el laboratorio: `bash infra/levantar.sh` (enciende todo, recrea el stream si se borró y ejecuta el scraper).
- Al terminar: `bash infra/apagar.sh --todo --streaming` (la RDS no se apaga sola al cerrar el laboratorio).
- Las credenciales del laboratorio caducan a las ~4 horas; los recursos permanecen.
- Si un laboratorio se queda sin presupuesto, todo se reproduce en otra cuenta con los scripts de `infra/` (ver `README.md`, «Despliegue en AWS»).

<div class="salto"></div>

## 7. Resultados verificables

Mediciones del 1 de diciembre de 2026 sobre la aplicación desplegada.

### 7.1 Prueba de punta a punta (`bash infra/verificar.sh`): 36 de 36

| Grupo | Comprobaciones |
|---|---|
| API Gateway y CORS | 8 (ruta pública, 401 sin token, 401 con token falso, preflight 2xx, un solo `Access-Control-Allow-Origin`) |
| Roles por versión | 11 (`/me` informa la versión; 200 y 403 según el rol) |
| SQS | 4 (ofertas y locales en la base, 8 colas en el panel, DLQ vacía) |
| Kinesis | 7 (envío público, tipo no permitido, simulación de 500 eventos que llegan al dashboard, stream ACTIVE, ambos shards leyendo) |
| DLQ | 4 (mensaje inválido llega a la DLQ como falla DEFINITIVA con su motivo, y se descarta) |
| Alertas al administrador | 1 |
| Firehose → S3 | 1 (archivos JSON en el bucket) |

Durante la corrida, el atraso por shard fue de **0 ms en ambos shards**.

### 7.2 Datos reales

| Dato | Valor |
|---|---|
| Ofertas en la base | **109** en 7 tiendas (Jumbo 49, Unimarc 40, Da Oro 9, This Is Vegan 5, Arados 4, Globe Italia 1, Lireke 1) |
| Locales | **123** |
| Mensajes publicados por el scraper en SQS | 232 (0 fallidos) |
| Duración de la corrida de la Lambda | ≈113 s, 1 invocación, 0 errores |
| Archivos de histórico en S3 | 8 objetos, 2,76 MB |

### 7.3 Métricas de CloudWatch (ventana de 4 horas)

| Métrica | Valor | Lectura |
|---|---|---|
| Kinesis `IncomingRecords` | 10.751 | Eventos que entraron al stream (la mayoría generados con el simulador de carga) |
| Firehose `DeliveryToS3.Records` | **10.751** | Igual que lo que entró: **no se perdió ningún registro** |
| Kinesis `WriteProvisionedThroughputExceeded` | 0 | Nunca se superó la capacidad de los shards |
| Kinesis `GetRecords.IteratorAgeMilliseconds` (máximo) | 380.000 ms | El consumidor llegó a ir ≈6 minutos atrás. Coincide con una caída del backend durante una prueba de reinicio (hipótesis; luego se recuperó desde su checkpoint) |
| SQS mensajes enviados a `ct-ofertas-ingesta` | 111 | 109 ofertas reales más 2 mensajes inválidos de prueba |
| SQS mensajes enviados a la DLQ de ofertas | 2 | Los 2 mensajes inválidos de prueba |
| SQS mensajes enviados a `ct-alertas-admin` | 4 | Alertas de pico y de DLQ |
| API Gateway solicitudes | 216 (17 con 4xx, 30 con 5xx) | Los 4xx son pruebas negativas intencionales (401 y 403). Los 5xx son de la primera prueba de reinicio, cuando el backend no arrancaba solo; **se detectó y se corrigió** habilitando los servicios |

### 7.4 Pruebas de robustez

- **Reinicio de las EC2:** tras la corrección, el backend y el frontend volvieron solos en ≈47 s y las 109 ofertas se conservaron.
- **Simulación de 10.000 eventos** (botón del dashboard): el minuto marcó más de 8.000 eventos, saltó la alerta de pico por SQS y el atraso por shard subió a ≈4 s y volvió a 0.

### 7.5 Capturas

![Dashboard con un pico de tráfico](capturas-eft/42-v3-dashboard-pico.png)

![Colas SQS en el panel de ingeniería](capturas-eft/43-v3-ingenieria-colas.png)

![Mensaje fallido en la DLQ](capturas-eft/44-v3-ingenieria-dlq.png)

Las 16 capturas (visitante, v1, v2 y v3) están en `docs/capturas-eft/` del repositorio y se describen en `docs/INFORME-FLUJO-Y-DEFENSA.md`. Se tomaron con
tokens reales de usuarios temporales de Cognito (ya eliminados), porque el login con Google aún no está cargado.

<div class="salto"></div>

## 8. Equivalencia con la rúbrica

Las rúbricas de `docs` (EFT, EP5 y EP6) están escritas para **RabbitMQ y Kafka**. Los repositorios de ejemplo del profesor usan **Kinesis**, así que
es posible que la rúbrica esté desactualizada. Esta tabla dice qué cubrimos, con qué, y qué riesgo queda. **Nada de esto está confirmado por
el profesor.**

### 8.1 Examen (encargo y defensa)

| Pide la rúbrica | Estado | Equivalente y evidencia | Riesgo |
|---|---|---|---|
| Instancia de API Manager, rutas hacia el backend, el frontend consume por ahí, validación de JWT (rechaza y acepta) | ✅ | API Gateway con autorizador JWT; 401 y 200 verificados | Bajo |
| Tenant en IDaaS con usuarios; login OAuth 2.0 / OIDC con JWT | ✅ / 🟡 | Cognito; el login con Google falta cargarlo | Bajo (solo falta Google) |
| Backend y frontend desplegados e integrados | ✅ | EC2, Vercel, API Gateway, RDS | Bajo |
| Backend con JWT, base en la nube, frontend con IDaaS | ✅ | `SecurityConfig`, RDS, `auth.ts` | Bajo |
| **Clúster RabbitMQ de 2 nodos con docker-compose** | ❌ | No hay RabbitMQ. SQS es un servicio administrado, multi-zona, sin nodos que operar | **Alto** |
| **Exchanges direct y topic** | ❌ | SQS no tiene exchanges. Lo más cercano: las reglas de distribución enrutan por contenido (restricción, tienda, descuento) hacia canales | **Alto** |
| 3 colas con su DLQ funcionando | 🟡 | 4 colas con 4 DLQ en SQS; demostrado en `verificar.sh` y capturas 43 y 44 | Medio (la rúbrica dice RabbitMQ) |
| Administrador de RabbitMQ (colas, exchanges, bindings) | 🟡 | Crea, modifica, purga y elimina colas y DLQ; no hay exchanges ni bindings | Medio |
| **docker-compose con 3 Zookeeper + 3 brokers** | ❌ | No existe. Kinesis es administrado | **Alto** |
| Productores y consumidores Kafka; administrador de Kafka | 🟡 | Productor y consumidor de Kinesis y de SQS; administrador de streams (shards y retención) | Medio |
| 2 tópicos con 3 particiones y 3 réplicas | 🟡 | 1 stream de 2 shards; Kinesis replica de forma sincrónica en 3 zonas de disponibilidad. Si piden dos streams de 3 shards, se crean desde `/ingenieria` (cuesta más) | Medio |
| **Kafka-UI con docker-compose** | 🟡 | El panel `/ingenieria` y el dashboard `/admin` administran colas, DLQ, streams y atraso | Medio |

### 8.2 EP5 (encargo) y EP6 (defensa)

| Pide la rúbrica | Estado | Equivalente y evidencia | Riesgo |
|---|---|---|---|
| Cliente configurado y parámetros justificados | 🟡 | Tabla de parámetros en la sección 10 | Medio |
| Productores y consumidores con contrato de eventos | ✅ | `EventoActividad`, `AlertaPrecio`, `OfertaMensaje`; `ActividadPublisher`, `PollerSqs`, `ConsumidorKinesis` | Bajo |
| Manejo de errores (reintentos, registro, destino final, duplicados) | ✅ | Falla definitiva y transitoria demostradas; `eventoId` para duplicados | Bajo |
| Particiones, réplicas, retención y limpieza | 🟡 | Shards, retención de 24 h (y 14 días en las DLQ); las réplicas las gestiona AWS | Medio |
| **Consumer groups** (paralelismo, orden, recuperación) | 🔴 | Kinesis y SQS no tienen ese concepto. Equivalentes: el *checkpoint* por shard (como los offsets de un grupo), Firehose como segundo lector independiente del mismo stream, y los consumidores competidores de SQS (un mensaje lo procesa uno solo) | **Alto** |
| Offsets, lag y distribución para diagnosticar | 🟡 | `millisBehindLatest` y `IteratorAge` miden el atraso; el número de secuencia hace de offset; el dashboard lo muestra | Medio |
| Topología de Zookeeper y brokers ante una falla | ❌ | Kinesis no tiene Zookeeper ni brokers; se explica la replicación administrada | Alto |
| Flujo de eventos, cuándo usar streaming frente a otra integración, diseño de eventos, reacción en tiempo real, recomendación | ✅ | Secciones 3, 4 y 10; dashboard con eventos que aparecen en ~3 s | Bajo |
| Informe ejecutivo (≤5 páginas, PDF) | 🟡 | Lo escribe la compañera; la sección 10 es su material | Medio |

### 8.3 «Microservicios»

La rúbrica habla de microservicios. Nuestra solución tiene **tres componentes desplegables de forma independiente**: la API Spring Boot (EC2), la
Lambda del scraper (Java) y el frontend. Dentro de la API, cuatro consumidores por cola trabajan con hilos y contratos de mensaje propios, y el
dominio solo conoce el puerto `PublicadorEventos`, no la tecnología. **Límite reconocido:** la API es un solo artefacto. Si el profesor lo
exige, separar los consumidores en una segunda aplicación Spring Boot es un cambio acotado (reutiliza las mismas clases).

<div class="salto"></div>

## 9. Riesgos y límites

| Riesgo | Efecto | Qué hacer |
|---|---|---|
| El profesor no acepta SQS + Kinesis como equivalentes | Se pierden los puntos de las filas rojas de la sección 8 | Pedir confirmación por escrito (sección 11); si la respuesta es no, recuperar lo necesario desde el tag `v2-kafka` |
| Dependencia de AWS (*lock-in*) | El código de mensajería queda atado a AWS | El dominio solo conoce el puerto `PublicadorEventos` |
| Entrega «al menos una vez» | Duplicados | Todo es idempotente (`eventoId`, UPSERT, clave única) |
| Capacidad por shard (1 MB/s o 1.000 registros/s) | `ProvisionedThroughputExceeded` | El productor reencola y reintenta; se puede subir shards o pasar a modo bajo demanda |
| Una sola instancia del backend | El consumidor de Kinesis no se reparte entre instancias | Con varias instancias hace falta KCL o *fan-out* mejorado |
| Credenciales del laboratorio caducan | Hay que pegar claves nuevas | Los recursos permanecen |
| Kinesis y la RDS cobran sin tráfico | El presupuesto se agota | `apagar.sh --todo --streaming` |
| Login con Google sin cargar | No se puede demostrar el login real | Cargar el ID de cliente (sección 12) |
| Formato Angular | La rúbrica de la EP5 dice «un componente Angular»; el frontend es Next.js (React) | Consultar al profesor si lo acepta |
| Pruebas | Solo unitarias y `verificar.sh`; el frontend no tiene pruebas automáticas | Aceptable para la entrega; mejora pendiente |

<div class="salto"></div>

## 10. Insumos para el informe ejecutivo de la EP5

La rúbrica pide hasta **5 páginas** (portada incluida) para alguien que debe decidir: problema y decisión al inicio, alternativas y por qué se
eligió cada configuración, resultados verificables, riesgos y límites, y una recomendación o siguiente paso. Debe **distinguir lo demostrado de
lo pendiente**, enlazar las evidencias y no convertirse en un inventario de clases ni de capturas (eso va en anexos).

### 10.1 Ficha lista para copiar

**Problema.** Mover datos de forma confiable entre el scraper, la API y los usuarios, y mostrar en tiempo real lo que ocurre en la página,
sin operar un broker propio.

**Decisión principal.** Usar mensajería administrada de AWS: SQS para el trabajo que se procesa una vez (con cola de mensajes muertos) y
Kinesis Data Streams para el flujo masivo de actividad, con Firehose hacia S3 para el histórico.

**Alternativas consideradas.**
- Mantener Kafka en una EC2: más operación, un puerto público con contraseñas propias y reintentos y DLQ programados a mano.
- Amazon MSK (Kafka administrado): costo por hora alto y poco práctico en el laboratorio.
- Solo SQS: no conserva el orden ni permite releer, y Firehose no puede leer de SQS.
- Solo Kinesis: no tiene DLQ ni borrado por mensaje; un mensaje malo bloquearía el shard.

**Por qué esta configuración.**

| Parámetro | Valor | Razón |
|---|---|---|
| Shards de Kinesis | 2 | 2 MB/s y 2.000 registros/s de escritura; suficiente para la carga y para demostrar el reparto |
| Clave de partición | usuario (o pestaña si es anónimo) | Orden por persona; los anónimos se reparten entre shards |
| Retención de Kinesis | 24 horas | Permite reprocesar un día; el histórico completo queda en S3 |
| Lectura | 1 vez por segundo por shard, con checkpoint | Bajo el límite de 5 lecturas por segundo; recuperable tras un reinicio |
| Visibilidad de SQS | 60 s | Mayor que el tiempo de proceso de un lote de 10 mensajes |
| `maxReceiveCount` | 3 | Tolera una falla transitoria corta; al tercer intento va a la DLQ |
| Long polling | 20 s | Menos solicitudes vacías (menos costo) y menos latencia |
| Retención de las DLQ | 14 días | Tiempo de sobra para revisar y reprocesar |
| Umbral de pico | 300 eventos por minuto | Dispara una alerta de nivel alto |

**Resultados verificables** (sección 7): 36 de 36 comprobaciones de punta a punta; Firehose entregó a S3 los 10.751 registros que entraron a
Kinesis, sin pérdidas; el mensaje inválido llegó a la DLQ como falla definitiva con su motivo; el atraso por shard subió a unos 4 segundos con
10.000 eventos y volvió a 0; los servicios volvieron solos tras reiniciar las máquinas.

**Riesgos y límites.** Dependencia de AWS; entrega «al menos una vez» (se resuelve con idempotencia); 1.000 registros por segundo por shard;
una sola instancia del consumidor; Kinesis cobra aunque no haya tráfico; el login con Google aún no está cargado.

**Siguiente paso recomendado.** Pasar Kinesis a modo bajo demanda para no pagar shards ociosos y consultar el histórico de S3 con Athena para
reportes; repartir los shards entre varias instancias con KCL si el tráfico crece.

### 10.2 Demostrado frente a pendiente

| Demostrado (con evidencia) | Pendiente |
|---|---|
| Flujo completo scraper → SQS → API → base | Login con Google cargado en Cognito |
| Streaming Kinesis → dashboard y → S3, sin pérdidas | Confirmación del profesor sobre la equivalencia |
| DLQ: falla definitiva y redrive | Consulta del histórico en S3 (Athena) |
| Roles por versión con tokens reales (200/403) | Pruebas automáticas del frontend |
| Reinicio de las EC2 sin intervención | Medición de costos reales (la estimación es de lista) |

### 10.3 Cómo repartir las 5 páginas

| Página | Contenido |
|---|---|
| 1 | Portada breve, problema y decisión principal |
| 2 | Alternativas consideradas y por qué cada configuración (tabla 10.1) |
| 3 | Resultados verificables y una imagen (dashboard con pico) |
| 4 | Riesgos, límites y qué está demostrado frente a pendiente (tabla 10.2) |
| 5 | Recomendación y siguiente paso |
| **Anexos** (no cuentan) | Inventario completo (este documento), capturas, flujo por rol, `verificar.sh`, enlaces a repositorios y PR |

### 10.4 Evidencias para enlazar

- Repositorio del backend: `github.com/benjaminAndaur/cometranqui_back` (PR #4)
- Repositorio del frontend: `github.com/michmelo/ComeTranqui-Frontend` (PR #3)
- Este informe y `docs/DECISION-SQS-KINESIS.md`
- `docs/INFORME-FLUJO-Y-DEFENSA.md` y las capturas de `docs/capturas-eft/`
- `infra/verificar.sh` (la prueba de punta a punta)

<div class="salto"></div>

## 11. Borrador de mensaje al profesor

> **Asunto:** Consulta de equivalencias para la entrega final (DSY1107, Come Tranqui)
>
> Estimado profesor:
>
> Escribimos para confirmar un cambio de tecnología en nuestro proyecto antes de la entrega. Las pautas de las evaluaciones nombran RabbitMQ y
> Kafka (con Zookeeper, Kafka-UI y docker-compose), pero en la unidad de streaming trabajamos con los ejemplos de Kinesis, así que
> implementamos la mensajería con **Amazon SQS** (colas con DLQ y redrive) y **Amazon Kinesis Data Streams** con Firehose hacia S3, todo
> desplegado en AWS con API Gateway y Cognito.
>
> Quisiéramos confirmar por escrito si aceptan estas equivalencias:
>
> 1. **SQS ↔ RabbitMQ:** cuatro colas con su DLQ, productores, consumidores y un microservicio administrador (crear, modificar, purgar y eliminar colas). ¿Es válido para los indicadores de colas y DLQ?
> 2. **Exchanges direct y topic:** SQS no los tiene; enrutamos por contenido con reglas de distribución. ¿Es aceptable o necesitan evidencia de exchanges?
> 3. **Kinesis ↔ Kafka:** un stream con 2 shards (la replicación en tres zonas la gestiona AWS) y un panel de administración. ¿Basta para los indicadores de tópicos, particiones y réplicas, o necesitan dos streams de 3 shards?
> 4. **Consumer groups:** Kinesis no los tiene; usamos checkpoint por shard y Firehose como segundo lector. ¿Lo aceptan como equivalente?
> 5. **docker-compose y Kafka-UI:** como los servicios son administrados, no hay docker-compose de brokers; el panel `/ingenieria` cumple el rol de Kafka-UI. ¿Qué evidencia prefieren?
> 6. **Formato:** el backend es una API Spring Boot más una Lambda Java, y el frontend es Next.js (React) en lugar de Angular. ¿Es aceptable?
>
> Adjuntamos el informe técnico con la tabla de equivalencias y las capturas. Quedamos atentos a su respuesta.
>
> Saludos cordiales,
> [Nombres y sección]

<div class="salto"></div>

## 12. Pendientes y glosario

### 12.1 Pendientes

1. **Cargar Google en Cognito.** En la consola de Google Cloud, en tu ID de cliente OAuth, agrega el URI de redireccionamiento autorizado
   `https://<dominio de Cognito>/oauth2/idpresponse` (el script lo imprime). Guarda `GOOGLE_CLIENT_ID` y `GOOGLE_CLIENT_SECRET` en
   `~/.cometranqui-google.env` (fuera del repositorio) y ejecuta `bash infra/04-cognito.sh`.
2. **Asignar las versiones:** `bash infra/asignar-grupo.sh correo@gmail.com user2` (la persona debe iniciar sesión una vez y luego volver a entrar).
3. **Enviar el mensaje de la sección 11** y guardar la respuesta por escrito.
4. **Informe ejecutivo de la EP5** (hasta 5 páginas, PDF), a cargo de la compañera, desde la sección 10.
5. **Video individual** de 5 a 10 minutos con el guion de `docs/INFORME-FLUJO-Y-DEFENSA.md` (Parte B).
6. **Entrega:** mergear los PR, pegar las URL de los repositorios en AVA y enviar copia al correo del docente.
7. **Al terminar:** `bash infra/apagar.sh --todo --streaming`.
8. *(Opcional)* limpiar las dependencias de prueba sin uso y habilitar PKCE en el login.

### 12.2 Glosario

| Término | Significado |
|---|---|
| **SQS** | Servicio de colas de AWS: guarda mensajes hasta que un consumidor los procesa y los borra |
| **DLQ** (cola de mensajes muertos) | Cola donde van los mensajes que no se pudieron procesar, para revisarlos o reprocesarlos |
| **Redrive** | Devolver los mensajes de una DLQ a su cola de origen |
| **Kinesis / stream** | Flujo continuo de eventos, ordenado por clave y que se puede volver a leer |
| **Shard** | Unidad de capacidad de un stream (≈ una partición de Kafka): 1 MB/s o 1.000 registros/s de escritura |
| **Clave de partición** | Valor que decide en qué shard cae un evento; los eventos con la misma clave conservan el orden |
| **Checkpoint** | Último punto leído de cada shard; permite continuar tras un reinicio |
| **Atraso / lag** | Cuánto va el lector detrás del final del stream (`millisBehindLatest`) |
| **Firehose** | Servicio que lee un stream y lo guarda en S3 sin código |
| **Idempotente** | Procesar el mismo mensaje dos veces da el mismo resultado que procesarlo una vez |
| **Al menos una vez** | Garantía de entrega que puede repetir mensajes pero no perderlos |
| **JWT** | Token firmado que prueba quién es el usuario y a qué grupos pertenece |
| **OAuth 2.0 / OIDC** | Estándares para iniciar sesión y obtener tokens sin compartir la contraseña |
| **IDaaS** | Identidad como servicio (aquí, Cognito) |
| **API Manager** | Puerta de entrada que expone, filtra y protege la API (aquí, API Gateway) |
| **IaC** | Infraestructura como código: crear los recursos con scripts repetibles |
| **UPSERT** | Insertar si no existe y actualizar si ya existe |
