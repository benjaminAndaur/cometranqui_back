# Guion de la defensa — Entrega final (EFT + EP6)

Video individual de 5 a 10 min. Hilo: **problema → decisión → evidencia → riesgos → siguiente paso**.
Se recorre la app con tres cuentas de Google, una por versión (grupos de Cognito `user1`, `user2`, `admin`).

## Antes de grabar (checklist)

- [ ] `bash infra/levantar.sh` (EC2, RDS, scraper). Si se borró el streaming: lo recrea solo.
- [ ] Cognito → User pool → Grupos: `user1`, `user2` y `admin`, con una cuenta en cada uno.
- [ ] Ventanas abiertas: consola SQS, Kinesis (`ct-actividad` → Monitoring), Firehose, S3, API Gateway, Cognito, EC2.
- [ ] Tres navegadores o perfiles (uno por cuenta) para no cerrar sesión entre versiones.
- [ ] Dashboard `/admin` abierto unos minutos antes, para que la serie tenga datos.

## 0:00 – 0:45 · Problema y decisión

- Come Tranqui: ofertas y locales seguros para restricciones alimentarias.
- Tres versiones según el rol: v1 autenticación, v2 scraper, v3 streaming y administración.
- Decisión: mensajería 100 % AWS administrada. **SQS** para trabajo que se procesa una vez y **Kinesis** para el flujo
  masivo (ver `docs/DECISION-SQS-KINESIS.md`).

## 0:45 – 2:00 · v1 — `user1` (IDaaS + API Manager)

1. Cognito: el tenant (user pool), sus usuarios, el IdP de Google y los grupos.
2. Iniciar sesión con Google (OAuth 2.0 / OIDC, código de autorización) → la insignia **v1**, la tarjeta de sesión
   con el grupo y los locales protegidos por JWT. No hay ofertas ni mapa.
3. API Gateway: rutas, integración con el backend en EC2 y el autorizador JWT.
4. Terminal: `curl $API/user/locales` sin token → **401**; con token → **200**.

## 2:00 – 3:30 · v2 — `user2` (scraper + colas)

1. Iniciar sesión con la cuenta `user2` → **v2**: ofertas, filtros, mapa y campana de notificaciones.
2. Explicar el flujo: EventBridge → Lambda → `SendMessageBatch` → `ct-ofertas-ingesta` → consumidor → RDS.
3. Mostrar `curl -H "Authorization: Bearer <token user2>" $API/admin/dashboard/resumen` → **403**: user2 no ve
   paneles (el control vive en el backend, no solo en la interfaz).

## 3:30 – 7:30 · v3 — `admin` (streaming + paneles)

1. **Dashboard `/admin`**: KPIs, eventos por minuto, rankings y feed en vivo.
   - En otra ventana, navegar como user2 (buscar «Sin Gluten» en Ñuñoa, clic en una oferta) → aparece en el feed en
     ~3 s, con el shard por el que llegó. *Rúbrica: el sistema reacciona a eventos nuevos.*
2. **Carga masiva**: botón «+10 000 eventos».
   - Eventos/min supera el umbral → alerta **PICO_TRAFICO** (llegó por SQS `ct-alertas-admin`).
   - *Salud del pipeline*: `millisBehindLatest` sube y vuelve a 0, y «Leídos» crece en ambos shards.
   - **Diagnóstico** (rúbrica offsets/lag): «si el atraso no vuelve a 0, el consumidor no da abasto → acción: subir
     shards o paralelizar la lectura; verifico que el atraso baje».
3. **Panel de ingeniería `/ingenieria`**:
   - *Colas SQS*: 4 colas + 4 DLQ, visibles / en vuelo, redrive tras 3 intentos y latencia de consumo.
   - *Enviar mensaje* inválido a `ct-ofertas-ingesta` → pestaña *DLQ*: aparece como **DEFINITIVA** con el motivo →
     **Reprocesar** o **Redrive de todo**. Explicar la falla transitoria (backoff 2, 4, 8 s y, tras 3, redrive automático).
   - *Streams Kinesis*: 2 shards; cambiar a 3 (resharding) y explicar el costo frente al paralelismo.
   - *Reglas* y *Probar*: alerta de prueba → reglas que coinciden → usuarios notificados.
   - Crear y eliminar una cola de prueba (`ct-demo` con DLQ): microservicio administrador.
4. **Consola AWS**: Kinesis → Monitoring (IncomingRecords, GetRecords.IteratorAgeMilliseconds); Firehose → S3
   `actividad/año/mes/día/hora/` con un archivo JSON Lines abierto.
5. **Despliegue**: EC2 del backend (`systemctl status cometranqui-api`) y del frontend, y Vercel.

## 7:30 – 9:00 · Riesgos, alternativa descartada y siguiente paso

- Alternativa descartada: mantener Kafka en EC2 (operación, puerto público y DLQ manual) o MSK (costo).
- Riesgos: lock-in de AWS, at-least-once (deduplicación por `eventoId`), límite de 1000 registros/s por shard y
  credenciales del laboratorio que expiran.
- Siguiente paso: Kinesis on-demand y Athena sobre S3 para reportes.

## Preguntas probables del docente (cambio de escenario)

| Escenario | Respuesta |
|---|---|
| «Se multiplica ×10 el tráfico» | Subir shards (`UpdateShardCount`) o pasar a on-demand; el productor ya reintenta el throttling |
| «Necesito orden estricto en la ingesta» | Cola SQS FIFO con `MessageGroupId` = tienda (con menos throughput) |
| «Varias instancias del backend» | Usar la KCL (leases en DynamoDB) o Enhanced Fan-Out para repartir shards |
| «Un mensaje envenenado» | Falla definitiva → DLQ al primer intento; no bloquea la cola |
| «Reprocesar el día de ayer» | Kinesis retiene 24 h: reiniciar el checkpoint (TRIM_HORIZON); más atrás, desde S3 |
| «¿Por qué no Kafka?» | Ver `docs/DECISION-SQS-KINESIS.md` §3-4 |
