# Guion de narración — Video de defensa ComeTranqui (9:17)

Video mudo, 1920×1080, `video-defensa.mp4`. Este guion se lee **mientras corre el video**: cada bloque trae el tiempo en que empieza la escena, qué se ve y el texto a decir (~140 palabras/min).
Parte 1 = **Evaluación 3 (streaming masivo)**. Parte 2 = **Examen EFT (los 3 usuarios)**.

> Consejo: ensayen una vez con el video. Si una escena se les hace corta, usen solo las frases en **negrita**.

## Cuentas que aparecen
| Versión | Cuenta | Grupo Cognito | Qué puede hacer |
|---|---|---|---|
| v1 | cuenta de prueba 1 (usuario v1) | `user1` | Login con Google y ver locales protegidos |
| v2 | cuenta de prueba 2 (usuario v2) | `user2` | Todo lo de v1 + ofertas del scraper, filtros, mapa, notificaciones |
| v3 | cuenta de prueba 3 (administrador v3) | `admin` | Todo + dashboard en tiempo real y panel de ingeniería |

---

# PARTE 1 — Evaluación 3: streaming masivo

## 0:00 · E00 Apertura (23 s) — tarjeta
"Somos el equipo de **Come Tranqui**, una web de ofertas y locales seguros para celiaquía, APLV, intolerancia a la lactosa y veganos. El problema de esta entrega: **mover datos de forma confiable y ver en tiempo real lo que pasa en la página sin operar un broker propio**. Decidimos usar **SQS para el trabajo que se procesa una vez, Kinesis para el flujo masivo y Firehose hacia S3 para el histórico**. Primero mostramos el streaming y después los tres tipos de usuario."

## 0:23 · E01 Arquitectura (25 s) — diagrama
"Hay dos naturalezas de datos. **Trabajo discreto**: el scraper diario, que corre en Lambda a las 06:00 con EventBridge, deja ofertas y locales en colas SQS; la API Spring Boot las consume y las guarda en PostgreSQL. Si fallan tres veces, van a una DLQ. **Flujo masivo**: cada acción del navegador es un evento que entra a Kinesis con dos shards, con el usuario como clave de partición. Un consumidor alimenta el dashboard, Firehose guarda todo en S3 y un detector de anomalías manda alertas por SQS."

## 0:48 · E02 Dashboard en reposo (28 s)
"Este es el **dashboard en tiempo real**, solo para administradores. Arriba, los indicadores: eventos por minuto, usuarios activos, alertas. Abajo, qué hacen los usuarios: tipos de evento, restricciones y comunas más buscadas y usuarios por versión. Se actualiza cada tres segundos."

## 1:16 · E03 Actividad en vivo (30 s)
"Ahora generamos actividad real: buscamos por restricción y comuna, y filtramos ofertas en la página. Cada acción se publica en Kinesis y, **en unos tres segundos, aparece en el feed del dashboard** indicando en qué shard cayó. Es el flujo completo: navegador, Kinesis, consumidor, pantalla."

## 1:46 · E04 Carga masiva (58 s)
"Para probar el volumen usamos el botón **+10.000 eventos**. El productor los envía por lotes con PutRecords. Se ve el **pico** sobre el umbral por minuto, y el detector genera una alerta de tráfico que viaja por SQS hasta el panel de alertas. En *Salud del pipeline* vemos el buffer del productor y el consumo por shard. **Con 10.000 eventos el consumidor no se atrasa**; si se atrasara, la respuesta es subir shards, y la clave de partición por usuario mantiene el orden. Los datos simulados están etiquetados como tal."

## 2:44 · E05 DLQ (53 s) — panel de ingeniería
"En el panel de ingeniería enviamos un mensaje inválido a la cola de ofertas. Falla **de forma definitiva**: no tiene sentido reintentarlo, así que va **directo a la DLQ** con su motivo. Distinguimos dos tipos de error: **transitorio** (la base no responde) se reintenta con espera; **definitivo** (JSON malformado) se aísla. Desde aquí el administrador puede **reprocesar o descartar**. Así un mensaje malo no bloquea la cola."

## 3:37 · E06 Administración (33 s)
"El mismo panel administra la infraestructura: colas SQS con visibilidad de 60 segundos, long polling y redrive de 3 intentos; streams de Kinesis con sus shards y retención de 24 horas; y las reglas de distribución. Cada acción se valida en el servidor y responde con el motivo si no se puede aplicar."

## 4:10 · E07 Evidencia en AWS (24 s) — tarjeta
"Evidencia medida con CLI y CloudWatch: **Kinesis recibió 61.396 registros y Firehose entregó exactamente 61.396 a S3**, en 58 archivos. Cada cola con sus mensajes y las DLQ en cero. Todo verificable con nuestro script de verificación."

---

# PARTE 2 — Examen: los tres usuarios

## 4:35 · E08 Login real (37 s)
"Empezamos con login **real con Google**, sin usuarios inventados. El botón nos lleva al Hosted UI de **Amazon Cognito**, que delega en Google (OAuth2/OIDC). Google autentica, Cognito emite el JWT y la web recibe la sesión. Esta tarjeta muestra el **payload decodificado**: correo y grupos. El grupo define la versión. Nunca se muestra la firma."

## 5:12 · E09 Versión 1 — usuario `user1` (41 s)
"Insignia **v1**: solo login con Google. Tiene su perfil y sesión, y los **locales protegidos**, datos que solo se piden con un JWT válido. Al intentar entrar a `/admin` o `/ingenieria`, la web lo bloquea y el backend también."

## 5:53 · E10 Versión 2 — usuario `user2` (58 s)
"Insignia **v2**: suma el scraper. Ofertas reales de Jumbo, Unimarc y Da Oro, con filtros por restricción y tienda; el mapa de locales por nivel de seguridad; y la campana de notificaciones para suscribirse a bajas de precio. Los paneles de administración siguen bloqueados: la web muestra que su cuenta no pertenece al grupo `admin`."

## 6:51 · E11 Versión 3 — usuario `admin` (46 s)
"Insignia **v3**: administrador. Es el único que ve el **dashboard en tiempo real** y el **panel de ingeniería** (colas, DLQ, streams, reglas, pruebas y catálogo) que vimos en la primera parte."

## 7:36 · E12 Seguridad (27 s)
"Matriz con **códigos HTTP reales**. Sin token o con token falso, API Gateway responde **401**. Con sesión válida pero sin permiso, el backend responde **403**: v1 no ve notificaciones ni paneles; v2 sí ve notificaciones; v3 recibe **200** en todo. La seguridad se aplica en el servidor, no solo en la interfaz."

## 8:03 · E13 API Manager, IDaaS y despliegue (41 s)
"**API Gateway** actúa como API Manager: rutas `/admin`, `/user`, `/me` con autorizador JWT, y `/public` más el preflight CORS sin autenticación. **Cognito** es el IDaaS: user pool, cliente público con flujo de código, grupos y Google como proveedor. Despliegue: dos instancias EC2 con IP elástica y systemd, RDS PostgreSQL, Lambda y la web en Vercel."

## 8:44 · E99 Cierre (33 s)
"Resumen: scraper, SQS, API y base de datos; Kinesis, dashboard y S3; sin pérdidas y con login real. **El límite, dicho con honestidad**: la rúbrica menciona RabbitMQ y Kafka; los reemplazamos por SQS y Kinesis, que cumplen el mismo rol de forma administrada, y lo consultamos con el docente. Riesgos: dependencia de AWS y un solo consumidor. Siguiente paso: consultar el histórico en S3 con Athena y repartir shards con KCL."

---

# Preguntas probables
- **¿Por qué no Kafka/RabbitMQ?** Eliminamos Kafka para no operar un broker propio (tag `v2-kafka` como respaldo). SQS cubre el trabajo discreto con reintentos y DLQ; Kinesis cubre el flujo ordenado por clave. Lo consultamos al docente.
- **¿Qué pasa si el consumidor falla?** Checkpoint en RDS; retoma desde el último. Kinesis retiene 24 h.
- **¿Cómo se evita perder mensajes?** Visibilidad 60 s, 3 reintentos y DLQ.
- **¿Por qué la clave es el usuario?** Mantiene el orden de los eventos de cada persona en un mismo shard.
- **¿Cómo se asigna la versión?** Por grupo de Cognito (`user1`, `user2`, `admin`); se asigna con `infra/asignar-grupo.sh`.
- **¿Qué costó?** Kinesis y RDS cobran mientras están activos; se apagan con `infra/apagar.sh`.

# Cruce rúbrica ↔ escena
| La rúbrica pide mostrar | Escena |
|---|---|
| Flujo de eventos / cuándo usar cola vs streaming | E01 |
| Tiempo casi real | E02, E03 |
| Volumen, particiones, diagnóstico | E04 |
| Manejo de errores y DLQ | E05 |
| Administración y retención | E06 |
| Evidencia verificable en la nube | E07 |
| OAuth2/OIDC con IDaaS | E08, E13 |
| Roles v1 / v2 / v3 | E09, E10, E11 |
| Seguridad por rol | E12 |
| API Manager y despliegue | E13 |
| RabbitMQ / Kafka / consumer groups | E99 (declarado: equivalencia pendiente de confirmar) |

# Clip opcional de consola AWS (60–90 s)
Si quieren sumar la consola (grabar con `Win+Alt+R`, sin mostrar el ID de cuenta): Cognito (pool, cliente, grupos, proveedor Google), API Gateway (rutas y autorizador), EC2, RDS, SQS (colas y DLQ), Kinesis (`ct-actividad`) y el bucket S3 con los archivos de Firehose.

---

# Preguntas del profesor
Ver `PREGUNTAS-NEGOCIO.md` (negocio, costos, streaming, seguridad y arquitectura) para ensayar las respuestas.
