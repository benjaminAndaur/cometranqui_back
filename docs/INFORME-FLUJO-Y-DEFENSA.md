# Come Tranqui — Informe de flujo por rol y guion de la defensa

> **Nota del repositorio:** aquí solo se incluyen las capturas 20 a 46. Las capturas 01 a 15 (Cognito, API Gateway, EC2 de la cuenta anterior) viven en la carpeta local `docs/capturas` y no se publican porque muestran datos de la cuenta AWS.

Entrega final (EP5 + EP6 + EFT, DSY1107). Este documento tiene dos partes:

- **Parte A — Flujo de los 3 roles:** qué apretar, en qué orden, y qué debería verse (con capturas).
- **Parte B — Guion del video:** qué decir para justificar cada herramienta y cada decisión.

Al final, la **Parte C** lista lo que falta.

---

## Cómo se tomaron las capturas (léelo antes de grabar)

Las capturas 20 a 46 son de la **aplicación desplegada de verdad**: la web en `https://cometranqui.vercel.app`, hablando con
API Gateway, el backend en EC2, RDS, SQS, Kinesis y Firehose de la cuenta AWS nueva. Los datos que ves son reales: 109 ofertas
de 7 tiendas y 123 locales cargados por la Lambda del scraper, 10.013 eventos que cruzaron Kinesis, las alertas de pico
detectadas y entregadas por SQS, y un mensaje inválido que terminó de verdad en la DLQ.

Hay **una sola diferencia con lo que harás tú**: el inicio de sesión. Google exige credenciales que aún no están cargadas en
Cognito, así que para las capturas usé usuarios temporales de Cognito (`capturas-user1@example.com`, etc.), cada uno en su
grupo, y puse su token real en el navegador. El token es de verdad: lo emitió Cognito y lo validan API Gateway y el backend.
Esos usuarios ya fueron eliminados. Por eso en la esquina superior aparece un correo `@example.com` y no el tuyo.

**Qué falta para que el video use tu Google:** cargar el ID de cliente y el secreto de Google en Cognito (ver Parte C, punto 1).
Después repites el recorrido con tus cuentas reales; las pantallas serán iguales.

Qué se verificó de verdad: `bash infra/verificar.sh` ejecuta **36 comprobaciones contra AWS** y todas pasan (roles, CORS,
SQS, Kinesis, DLQ, alertas y Firehose → S3). Además se reinició el servidor para comprobar que los servicios arrancan solos.

---

# PARTE A — Flujo de los 3 roles

## Antes de empezar

La infraestructura ya está creada y desplegada (ver `README.md`, sección «Despliegue en AWS»). Los grupos `user1`, `user2` y
`admin` existen y la ruta `POST /public/actividad` también. Lo que depende de ti:

1. **Cargar Google en Cognito** (Parte C, punto 1). Sin esto el botón «Iniciar Sesión con Google» vuelve al login con un error.
2. **Iniciar sesión una vez con cada cuenta de Google** (tres perfiles de Chrome o ventanas de incógnito, para no cerrar sesión
   entre roles). Cognito crea el usuario en el primer ingreso.
3. **Asignar cada cuenta a su versión** desde tu terminal:
   ```bash
   bash infra/asignar-grupo.sh cuenta1@gmail.com user1
   bash infra/asignar-grupo.sh cuenta2@gmail.com user2
   bash infra/asignar-grupo.sh cuenta3@gmail.com admin
   bash infra/asignar-grupo.sh --listar        # comprobar
   ```
4. **Cerrar sesión y volver a entrar** con cada cuenta: los grupos viajan dentro del token y solo se actualizan al iniciar
   sesión de nuevo.
5. Si el laboratorio estaba apagado: `bash infra/levantar.sh` (enciende todo y ejecuta el scraper).

## 0. Visitante sin sesión

![Visitante sin sesión](capturas-eft/20-visitante-sin-sesion.png)

Qué se ve: la página de inicio y el botón **Iniciar Sesión con Google**. Sin sesión no hay ofertas, ni mapa, ni paneles.

---

## 1. Usuario 1 — versión 1 (solo autenticación)

**Cuenta:** sin grupo o en el grupo `user1`. **Qué demuestra:** el login con Cognito + Google y los datos protegidos por JWT (EP1).

| # | Qué apretar | Qué debería pasar |
|---|---|---|
| 1 | Entra a la web y aprieta **Iniciar Sesión con Google** | Te lleva al Hosted UI de Cognito y luego a Google |
| 2 | Elige la cuenta de `user1` | Vuelves a la web con sesión iniciada |
| 3 | Mira la esquina superior derecha | Insignia **v1** y tu avatar |

![v1 inicio](capturas-eft/21-v1-inicio.png)

El menú solo tiene **Inicio** y **Sobre Nosotros**. El aviso explica que las ofertas y el mapa llegan con la versión 2.

| # | Qué apretar | Qué debería pasar |
|---|---|---|
| 4 | Baja por la página | Aparece la tarjeta **Sesión (JWT de Cognito)** con tu nombre, correo, grupos y versión |
| 5 | Sigue bajando | Aparece **Locales verificados (datos protegidos por JWT)**: es la llamada autenticada al backend |

![v1 página completa](capturas-eft/22-v1-pagina-completa.png)

| # | Qué apretar | Qué debería pasar |
|---|---|---|
| 6 | Escribe `/admin` en la barra de direcciones | Mensaje: tu cuenta no pertenece al grupo `admin` |

![v1 bloqueado en /admin](capturas-eft/23-v1-admin-bloqueado.png)

**Prueba de que el backend también bloquea (no solo la pantalla).** Con un token de `user1`, en la terminal:

```bash
curl -i -H "Authorization: Bearer <access_token de user1>" $API/user/notificaciones   # debe dar 403
curl -i -H "Authorization: Bearer <access_token de user1>" $API/admin/dashboard/resumen # debe dar 403
curl -i $API/user/locales                                                                # sin token: 401
```

Para sacar el token: en Chrome, F12 → *Application* → *Session Storage* → `cometranqui_access_token`.

---

## 2. Usuario 2 — versión 2 (scraper)

**Cuenta:** grupo `user2`. **Qué demuestra:** el scraper y sus resultados (ofertas, mapa, notificaciones) y que **no** ve ningún panel de administración.

| # | Qué apretar | Qué debería pasar |
|---|---|---|
| 1 | Inicia sesión con la cuenta de `user2` | Insignia **v2** y aparece la campana de notificaciones |
| 2 | Mira el menú | Ahora hay **Ofertas** y **Mapa** |

![v2 inicio](capturas-eft/30-v2-inicio.png)

| # | Qué apretar | Qué debería pasar |
|---|---|---|
| 3 | Aprieta **Ofertas** en el menú | Tarjetas de ofertas de los supermercados scrapeados |
| 4 | Aprieta un filtro (por ejemplo **Sin Gluten**) y cambia la tienda | La lista se filtra |
| 5 | Haz clic en una oferta | Abre la tienda en otra pestaña (y registra un evento `CLICK_OFERTA` para el dashboard) |

![v2 ofertas](capturas-eft/31-v2-ofertas.png)

| # | Qué apretar | Qué debería pasar |
|---|---|---|
| 6 | Aprieta **Mapa** | Mapa de Leaflet con los locales y su nivel de seguridad |
| 7 | Aprieta la **campana** | Lista de bajas de precio y suscripción por restricción |

![v2 mapa](capturas-eft/32-v2-mapa.png)

**Lo que user2 NO debe ver** (pruébalo en vivo):

| # | Qué apretar | Qué debería pasar |
|---|---|---|
| 8 | Escribe `/admin` | Bloqueado |
| 9 | Escribe `/ingenieria` | Bloqueado |

![v2 bloqueado en /admin](capturas-eft/33-v2-admin-bloqueado.png)
![v2 bloqueado en /ingenieria](capturas-eft/34-v2-ingenieria-bloqueado.png)

Con un token de `user2`: `curl $API/user/notificaciones` → **200**; `curl $API/admin/dashboard/resumen` → **403**.

---

## 3. Administrador — versión 3 (streaming + paneles)

**Cuenta:** grupo `admin`. **Qué demuestra:** el streaming con Kinesis, las colas SQS con DLQ y los dos paneles.

| # | Qué apretar | Qué debería pasar |
|---|---|---|
| 1 | Inicia sesión con la cuenta `admin` | Insignia **v3** y dos botones nuevos: **Dashboard** e **Ingeniería** |

![v3 inicio](capturas-eft/40-v3-inicio.png)

### 3.1 Dashboard en tiempo real (`/admin`)

| # | Qué apretar | Qué debería pasar |
|---|---|---|
| 2 | Aprieta **Dashboard** | Se carga el dashboard; se actualiza solo cada 3 segundos |

![Dashboard en reposo](capturas-eft/41-v3-dashboard-normal.png)

Qué mirar (de arriba hacia abajo): los seis indicadores (eventos por minuto, usuarios activos, sesiones, eventos de 60 min, latencia del pipeline, alertas); el gráfico de **eventos por minuto** con la línea punteada del umbral de pico (300/min); los rankings (tipos de evento, restricciones, comunas, ofertas más clicadas, usuarios por versión); el **feed en vivo** con el shard por el que llegó cada evento; las **alertas** que llegan por SQS; y la **salud del pipeline** (productor, atraso por shard, colas SQS).

**Demostración de que reacciona en tiempo real** (rúbrica EP6: «el sistema responde a la llegada de nuevos eventos»):

| # | Qué apretar | Qué debería pasar |
|---|---|---|
| 3 | En **otra ventana**, entra como `user2`: busca «Sin Gluten», cambia un filtro y haz clic en una oferta | En el **feed en vivo** del admin aparecen esos eventos en unos 3 segundos, con su shard |

**Demostración de carga masiva y diagnóstico** (rúbrica EP6: «interpreta offsets, lag y distribución»):

| # | Qué apretar | Qué debería pasar |
|---|---|---|
| 4 | Aprieta **+10.000 eventos** | Mensaje «10.000 eventos encolados hacia Kinesis» |
| 5 | Observa 10 a 20 segundos | Eventos por minuto sube sobre 300 y el indicador se pone en rojo; aparece la alerta **PICO_TRAFICO**; el **atraso por shard** sube y luego baja |

![Dashboard con pico](capturas-eft/42-v3-dashboard-pico.png)

> La captura es real: tras +10.000 eventos, el minuto marcó más de 8.000 eventos y se disparó **PICO_TRAFICO** (la alerta llegó por la cola SQS). El atraso por shard subió a unos 4 segundos. En vivo, muestra que `millisBehindLatest` **sube y vuelve a cerca de 0** unos segundos después: eso prueba que el consumidor alcanza al productor. Si no volviera a bajar, el diagnóstico sería «falta capacidad de lectura» y la acción, subir shards.

### 3.2 Panel de ingeniería (`/ingenieria`)

| # | Qué apretar | Qué debería pasar |
|---|---|---|
| 6 | En el dashboard, aprieta **Panel de ingeniería** (arriba a la derecha) | Se abre el panel con seis pestañas |
| 7 | Pestaña **Colas SQS** | Las 4 colas y sus 4 DLQ, con mensajes visibles y en vuelo, la política de redrive («tras 3 intentos») y la latencia de consumo |

![Colas SQS](capturas-eft/43-v3-ingenieria-colas.png)

Aquí está el **microservicio administrador**: crear una cola (con DLQ opcional), editar sus atributos, purgar y eliminar. Las colas del catálogo no se pueden eliminar (por eso no tienen botón de eliminar).

| # | Qué apretar | Qué debería pasar |
|---|---|---|
| 8 | Abajo, en **Enviar mensaje a una cola**, deja `ct-ofertas-ingesta` y el JSON de ejemplo (le faltan campos) y aprieta **Enviar** | El consumidor lo rechaza como falla definitiva |
| 9 | Pestaña **DLQ** → elige `ct-ofertas-ingesta-dlq` | El mensaje aparece como **DEFINITIVA** con el motivo del error |

![DLQ](capturas-eft/44-v3-ingenieria-dlq.png)

| # | Qué apretar | Qué debería pasar |
|---|---|---|
| 10 | **Reprocesar** (o **Redrive de todo**) | El mensaje vuelve a su cola de origen. Como sigue siendo inválido, volverá a caer en la DLQ: sirve para mostrar el ciclo completo |
| 11 | Pestaña **Streams Kinesis** | El stream `ct-actividad`: estado ACTIVE, 2 shards, retención 24 h y la capacidad de escritura |

![Streams Kinesis](capturas-eft/45-v3-ingenieria-streams.png)

Aquí puedes cambiar la cantidad de shards (resharding) y la retención. **Cuidado:** al cambiar shards el stream queda en estado UPDATING unos minutos; hazlo solo si quieres mostrarlo y espera a que vuelva a ACTIVE.

| # | Qué apretar | Qué debería pasar |
|---|---|---|
| 12 | Pestaña **Reglas** | Las 4 reglas de distribución (una por restricción): qué baja de precio se notifica por qué canal |
| 13 | Pestaña **Probar** | Envía una alerta de prueba y muestra por qué reglas pasa y si el enrutador la procesó |

![Reglas](capturas-eft/46-v3-ingenieria-reglas.png)

### 3.3 Evidencia en la consola de AWS

Ten estas ventanas abiertas, porque el profe pedirá verlas:

- **SQS:** las 4 colas y sus DLQ.
- **Kinesis → `ct-actividad` → Monitoring:** `IncomingRecords` y `GetRecords.IteratorAgeMilliseconds` (es el «lag» oficial de AWS).
- **Firehose → `ct-actividad-s3`** y **S3 → bucket → `actividad/`:** abre un archivo; cada línea es un evento en JSON. Tarda 1 a 2 minutos en aparecer.
- **API Gateway, Cognito y EC2:** ver capturas 03 a 13 como referencia.

---

# PARTE B — Guion del video de defensa (5 a 10 minutos)

La rúbrica pide un hilo ejecutivo: **problema → decisión → evidencia → riesgos → siguiente paso**. Habla en primera persona y muestra pantalla mientras hablas. Los tiempos suman unos 9 minutos.

> En el EP6 cada estudiante defiende **una decisión técnica propia**, explica **la alternativa que descartó** y reconoce **un riesgo o límite**. Si son dos, repártanse las decisiones (por ejemplo: uno defiende «Kinesis para el streaming» y otro «SQS para las colas») y no repitan la misma.

## 0:00 – 0:50 · Problema y decisión

> «Come Tranqui ayuda a personas con celiaquía, APLV, intolerancia a la lactosa o dieta vegana a encontrar ofertas y locales seguros. La aplicación tiene tres versiones según el rol del usuario: la versión 1 es solo autenticación, la 2 agrega el scraper y la 3 agrega el streaming de datos y la administración.
> El problema de esta entrega es mover datos de forma confiable y, además, mostrar en un dashboard lo que ocurre en la página en tiempo real. La decisión fue usar mensajería administrada de AWS: **SQS** para el trabajo que se procesa una sola vez y **Kinesis Data Streams** para el flujo masivo de actividad.»

## 0:50 – 2:20 · Identidad y API Manager (v1)

Muestra: Cognito (capturas 03 a 06), API Gateway (07 a 11) y el login en vivo.

> «El IDaaS es **Amazon Cognito**: creé el *user pool* que hace de tenant, con sus usuarios, tres grupos (`user1`, `user2`, `admin`) y Google como proveedor de identidad. El frontend usa OAuth 2.0 con OpenID Connect, flujo de código de autorización, y obtiene un JWT.
> El API Manager es **API Gateway**: expone los endpoints del backend y tiene un autorizador JWT conectado a Cognito. Sin token rechaza con 401 y con token válido deja pasar.»

Demo: `curl` sin token → 401; con token → 200.

> «El backend valida el JWT una segunda vez (emisor, firma, tipo de token y client id) y convierte los grupos de Cognito en roles. Así, aunque alguien llegara al backend sin pasar por API Gateway, el control de acceso se mantiene.»

## 2:20 – 3:30 · Versiones por rol (v1 y v2)

Muestra: capturas 21 a 34 en vivo, con las cuentas `user1` y `user2`.

> «Esto es lo que ve cada rol. `user1` solo ve su sesión y datos protegidos. `user2` ve además ofertas, mapa y notificaciones del scraper. Y fíjense que `user2` no puede entrar a los paneles: la pantalla lo bloquea, pero lo importante es que el **backend responde 403**, porque ocultar un botón no es seguridad.»

## 3:30 – 7:00 · Streaming y colas (v3): el corazón de la defensa

Muestra: dashboard, simulación de carga, DLQ, streams y consola AWS.

**Por qué dos servicios y no uno** (la decisión central):

> «Los datos tienen dos naturalezas distintas. El scraper corre una vez al día y entrega un lote: cada oferta se guarda una vez, el orden no importa, y si una falla hay que reintentarla o apartarla. Eso es trabajo para una **cola: SQS**, que trae reintentos y cola de mensajes muertos incorporados.
> La actividad del sitio es un flujo continuo y masivo: miles de eventos por minuto, donde importa el orden por usuario, varios lectores necesitan el mismo dato y quiero poder releerlo. Eso es un **stream: Kinesis**.»

**Demo 1 — carga masiva:**

> «Voy a apretar +10.000 eventos. Ven que los eventos por minuto superan el umbral de 300 y aparece la alerta de pico. Esa alerta llegó por una cola SQS, porque es una tarea que alguien debe atender una vez.
> Ahora el **atraso por shard**: es el equivalente al *lag*. Sube porque el productor escribe más rápido de lo que el consumidor lee, y luego baja a cerca de cero cuando el consumidor lo alcanza. Si no bajara, mi diagnóstico sería que falta capacidad de lectura, y mi acción sería subir los shards y verificar que el atraso baje.»

**Demo 2 — manejo de errores y DLQ:**

> «Mi estrategia de errores es proporcional a la falla. Si el mensaje es **inválido**, reintentar no sirve: lo mando de inmediato a la DLQ con el motivo. Si la falla es **transitoria**, por ejemplo la base de datos caída, no lo borro y lo reintento con espera creciente: 2, 4, 8 segundos. Al tercer intento SQS lo mueve solo a la DLQ.
> Envío este mensaje inválido… aparece aquí como falla definitiva con su motivo. Puedo reprocesarlo o descartarlo. Como el sistema entrega al menos una vez, un mensaje puede llegar duplicado, así que cada evento lleva un identificador único y la base de datos ignora los repetidos.»

**Demo 3 — administración:**

> «Este es el microservicio administrador: crea y elimina colas con su DLQ, cambia sus parámetros, y en Kinesis cambia los shards y la retención. Las colas de las que depende la aplicación están protegidas contra eliminación.»

**Evidencia en consola:** SQS con las colas y DLQ; Kinesis con sus métricas; S3 con el archivo JSON del histórico.

> «Firehose lee el mismo stream, sin código mío, y archiva todo en S3. Ese histórico sirve para analítica posterior.»

## 7:00 – 8:10 · Por qué elegí estas herramientas

Di esto de forma resumida (el detalle completo está en `cometranqui_back/docs/DECISION-SQS-KINESIS.md`):

> «Originalmente usaba Kafka en una máquina propia. Lo reemplacé por tres razones.
> **Primero, encaje con la carga:** el scraper entrega un lote diario, no un flujo continuo, y la DLQ de Kafka había que programarla a mano; en SQS es una configuración.
> **Segundo, operación y costo:** Kafka exigía mantener una máquina encendida, un disco, usuarios propios y scripts para levantarlo en cada sesión del laboratorio. SQS y Kinesis son administrados.
> **Tercero, seguridad:** el broker tenía el puerto 9092 abierto a internet con contraseñas propias; ahora todo usa IAM, sin puertos expuestos.
> Y Kinesis hace lo mismo que Kafka para este caso: los shards son como particiones, el orden se mantiene por clave, hay retención y se puede releer.»

**Alternativas descartadas** (di al menos una):

| Alternativa | Por qué la descarté |
|---|---|
| Mantener Kafka y sumar el dashboard encima | Más carga sobre un servidor chico, más operación y sin DLQ nativa |
| Amazon MSK (Kafka administrado) | Costo por hora alto y poco práctico en el laboratorio |
| Usar solo SQS también para el dashboard | SQS no conserva el orden ni permite releer, y Firehose no puede leer de SQS |
| Usar solo Kinesis también para la ingesta | No tiene DLQ ni borrado por mensaje: un mensaje malo bloquearía el shard |
| SSE o WebSocket para el dashboard | API Gateway HTTP no mantiene conexiones abiertas; usé consultas cada 3 s (casi tiempo real) |

## 8:10 – 9:00 · Riesgos y siguiente paso

> «Reconozco estos límites: dependo de AWS, es decir, hay *lock-in*; SQS estándar puede entregar duplicados y sin orden, por eso mi base es idempotente; cada shard de Kinesis tolera 1.000 registros por segundo, y si lo supero el productor reencola y reintenta; y las credenciales del laboratorio expiran.
> El siguiente paso es pasar Kinesis a modo *on-demand* para no pagar shards ociosos, y consultar el histórico de S3 con Athena para reportes.»

## Preguntas probables del profesor (cambio de escenario)

| Si pregunta… | Responde… |
|---|---|
| «El tráfico se multiplica por 10» | Subo los shards (`UpdateShardCount`) o paso a on-demand; el productor ya reintenta cuando hay límite de capacidad |
| «Necesito orden estricto en la ingesta» | Cola SQS FIFO con un grupo por tienda (con menos rendimiento) |
| «Hay varias instancias del backend» | Hay que repartir los shards entre instancias con la KCL (que guarda el estado en DynamoDB) o usar fan-out mejorado |
| «Llega un mensaje envenenado» | Falla definitiva: va a la DLQ en el primer intento y no bloquea la cola |
| «Quiero reprocesar lo de ayer» | Kinesis retiene 24 horas: reinicio el punto de lectura; más atrás, desde S3 |
| «¿Por qué no Kafka?» | Las tres razones de la sección anterior |
| «¿Y los exchanges, el clúster de RabbitMQ y Kafka-UI de la rúbrica?» | Ver Parte C: **prepara una respuesta honesta**; no los implementamos |

---

# PARTE C — Qué falta y qué hay que decidir

## C.1 Cobertura de la rúbrica de presentación (EFT)

| Pide la rúbrica | Estado | Evidencia o comentario |
|---|---|---|
| Instancia de API Manager en la nube | ✅ Cubierto | API Gateway (capturas 07, 08) |
| Configuración que llama a los endpoints del backend | ✅ Cubierto | Rutas e integraciones (08, 11) |
| El frontend consume los endpoints por el API Manager | ✅ Cubierto | `NEXT_PUBLIC_API_URL` apunta a API Gateway (14, 15) |
| El API Manager valida JWT: rechaza inválidos, acepta válidos | ✅ Cubierto | Autorizador JWT (10) y pruebas 401/200 (01, 02) |
| Tenant en IDaaS con usuarios | ✅ Cubierto | Cognito (03, 04, 05) |
| Frontend con OAuth 2.0 / OpenID Connect y JWT válido | ✅ Cubierto | Login en vivo, IdP Google (06), JWKS (03b) |
| Backend y frontend desplegados e integrados | ✅ Cubierto | EC2 y Vercel (12, 14) |
| Tres colas con sus DLQ funcionando | 🟡 **Equivalente** | SQS: 4 colas con 4 DLQ. Cubre el fondo, pero la rúbrica dice «RabbitMQ» |
| Dos nodos RabbitMQ y clúster | 🔴 **No cubierto** | No hay RabbitMQ en el proyecto |
| Exchanges de tipo *direct* y *topic* | 🔴 **No cubierto** | SQS no tiene exchanges. Las reglas de distribución enrutan por contenido, pero no es lo mismo |
| docker-compose levantando RabbitMQ o Kafka en la nube | 🔴 **No cubierto** | El `docker-compose.yml` ahora solo levanta PostgreSQL |
| Kafka-UI con 2 tópicos de 3 particiones y 3 réplicas | 🔴 **No cubierto** | Lo más cercano: el stream Kinesis de 2 shards (Kinesis replica en 3 zonas de disponibilidad automáticamente) |

La rúbrica del **encargo** también evalúa explícitamente: productores y consumidores Kafka (10 %), docker-compose con 3 Zookeeper y 3 brokers (15 %), microservicio administrador de Kafka (5 %), y clúster RabbitMQ con su administrador (8 % + 6 %).

> **Importante:** quitar Kafka fue decisión tuya y este informe documenta los argumentos, pero **las filas rojas valen puntos**. Antes de grabar, escríbele al profesor y pregunta si acepta SQS + Kinesis como equivalentes de RabbitMQ + Kafka. Guarda la respuesta por escrito. Si la respuesta es no, hay que decidir qué recuperar: la versión con Kafka sigue guardada en el tag `v2-kafka` de ambos repositorios.

## C.2 Pendientes técnicos

| Qué | Estado |
|---|---|
| **1. Google en Cognito** | 🔴 **Pendiente (depende de ti).** No se puede crear con el AWS CLI. Pasos abajo |
| Primera prueba real en AWS | ✅ Hecha: `bash infra/verificar.sh` → 36 de 36 comprobaciones |
| Grupos `user1`, `user2`, `admin` en Cognito | ✅ Creados por `infra/04-cognito.sh` |
| Ruta `POST /public/actividad` y preflight de CORS | ✅ Creados por `infra/05-apigateway.sh` |
| Backend, frontend (EC2 y Vercel), Lambda, SQS, Kinesis, Firehose | ✅ Desplegados; los servicios arrancan solos al encender |
| **Informe ejecutivo de la EP5** (hasta 5 páginas, PDF) | 🟡 La base está en `cometranqui_back/docs/DECISION-SQS-KINESIS.md`; falta darle formato y completar los resultados con tus capturas |
| Pruebas automáticas | 🟡 Quedan 11 pruebas unitarias (se borraron las de integración con Kafka). `infra/verificar.sh` cubre la prueba de punta a punta. Para `mvn test` usa JDK 17 o 21 |
| **Costos** | 🟡 Todo sigue encendido y cobrando: Kinesis (2 shards ≈ US$0,72/día), RDS y las EC2. Al terminar: `bash infra/apagar.sh --todo --streaming` |
| **Credenciales del laboratorio** | 🟡 Caducan a las ~4 horas. Cada sesión nueva exige pegar claves nuevas en `~/.aws/credentials`. Los recursos permanecen |
| Cuenta anterior | ⚪ Sin acceso (presupuesto agotado): sus datos se perdieron; las ofertas y locales se regeneraron con el scraper |

### Cómo cargar Google (punto 1)
1. Consola de Google Cloud → APIs y servicios → Credenciales → tu ID de cliente OAuth de tipo «Aplicación web».
2. En **URI de redireccionamiento autorizados** agrega exactamente:
   `https://cometranqui-933786.auth.us-east-1.amazoncognito.com/oauth2/idpresponse`
3. Crea el archivo `C:/Users/benja/.cometranqui-google.env` con dos líneas (fuera del repositorio):
   ```
   GOOGLE_CLIENT_ID=xxxx.apps.googleusercontent.com
   GOOGLE_CLIENT_SECRET=xxxx
   ```
4. Ejecuta `bash infra/04-cognito.sh`. Crea el proveedor «Google» en Cognito y lo habilita en el cliente de la web.

## C.3 Orden sugerido para los próximos pasos

1. Confirmar con el profesor la equivalencia (C.1).
2. Cargar Google en Cognito (C.2, punto 1).
3. Iniciar sesión con las 3 cuentas y asignarlas con `asignar-grupo.sh` (Parte A, «Antes de empezar»).
4. Recorrer la Parte A con las cuentas reales y reemplazar las capturas por las tuyas (opcional: las actuales ya son reales).
5. Dar formato al informe ejecutivo (PDF).
6. Grabar el video siguiendo la Parte B.
7. Al terminar: `bash infra/apagar.sh --todo --streaming`.
