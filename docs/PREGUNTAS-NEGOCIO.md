# Preguntas probables del profesor — enfoque negocio y técnico

Complemento de `GUION-NARRACION.md`. Las respuestas están escritas para decirse en 20–40 segundos. Donde hay cifras, son las **medidas en nuestro despliegue** (no proyecciones); donde no tenemos dato, se dice explícitamente qué habría que medir.

**Regla de oro:** si no saben algo, no inventen. Digan «eso no lo medimos; lo haríamos así…». Es mejor que una cifra falsa.

## Datos reales que pueden citar
| Dato | Valor |
|---|---|
| Locales mapeados / ofertas activas / tipos de restricción | 123 / 109 / 4 |
| Tiendas con ofertas vigentes (scraper) | 7 (Jumbo, Unimarc, Da Oro, entre otras) |
| Eventos recibidos por Kinesis = entregados a S3 por Firehose | 61.396 = 61.396 (58 archivos), sin pérdidas |
| Prueba de carga | 10.000 eventos con un clic; el consumidor no se atrasó |
| Scraper | 1 ejecución, 0 errores, ~113 s, diario 06:00 (Santiago) |
| Reintentos / visibilidad / DLQ | 3 intentos, 60 s, DLQ por cola |
| Roles | 3 (user1, user2, admin) vía grupos de Cognito |

---

## A. Negocio: el problema y el valor

**1. ¿Qué problema de negocio resuelve Come Tranqui?**
Una persona con celiaquía, APLV, intolerancia a la lactosa o vegana pierde mucho tiempo verificando si un local u oferta es seguro. Come Tranqui junta en un solo lugar **locales clasificados por nivel de seguridad** y **ofertas reales de supermercados** filtradas por su restricción.

**2. ¿Quién es el cliente y quién paga?**
El usuario final es la persona con restricción alimentaria. Modelos de ingreso posibles (no implementados, son hipótesis): destacados pagados para locales certificados, comisión/afiliación por oferta, o datos agregados y anonimizados de demanda para tiendas. Hoy es un prototipo académico sin ingresos.

**3. ¿Cómo mejora el negocio lo que implementaron?**
- **Datos frescos sin trabajo manual:** el scraper diario deja ofertas y locales actualizados a las 06:00 sin intervención.
- **Confiabilidad:** si una carga falla, se reintenta y, si no se puede, queda en una DLQ visible; no se pierde en silencio.
- **Decisiones con datos:** el dashboard muestra qué restricciones y comunas se buscan más y qué ofertas se clican; sirve para decidir qué locales sumar y dónde.
- **Control de acceso por rol:** cada tipo de usuario ve solo lo que le corresponde.

**4. ¿Qué métricas de negocio puede ver el administrador hoy?**
Eventos por minuto, usuarios activos y por versión, restricciones y comunas más buscadas, ofertas más clicadas y alertas de tráfico. Con el histórico en S3 se podrían calcular retención, conversión de búsqueda a clic y horarios pico (siguiente paso con Athena).

**5. ¿Qué es el streaming aquí y por qué le sirve al negocio?**
Cada acción en la web es un evento. Verlos casi en tiempo real (≈3 s) permite **detectar un pico de tráfico o una caída de forma inmediata**, no al día siguiente. Para un negocio de ofertas diarias, saber *ahora* qué se busca permite reaccionar el mismo día.

**6. ¿Por qué separar el panel de administración del de ingeniería?**
Son públicos distintos. **Negocio** (dashboard) mira uso y alertas; **ingeniería** opera colas, DLQ y streams. Separarlos reduce el riesgo de que alguien de negocio toque la infraestructura por error y deja claro quién es responsable de qué.

**7. ¿Qué ganó el usuario con las versiones v1, v2 y v3?**
Es un **despliegue por niveles de acceso**: v1 entra con Google y ve locales; v2 suma ofertas, mapa y notificaciones; v3 es el administrador. Permite liberar funciones por grupo sin desplegar versiones distintas del sistema.

**8. ¿Cómo escala el negocio si pasa de 100 a 100.000 usuarios?**
Los datos masivos van por Kinesis, que escala **agregando shards**; el trabajo discreto va por SQS, que escala solo. El cuello de botella probable es la base PostgreSQL y las instancias EC2 pequeñas. Lo escalaríamos con réplica de lectura, instancias más grandes o más de una instancia detrás de un balanceador. No medimos esa carga: solo probamos 10.000 eventos.

**9. ¿Qué riesgos de negocio ven?**
Dependencia del sitio de los supermercados (si cambian su HTML, el scraper se rompe), calidad y verificación de la información de seguridad alimentaria (un dato errado es un riesgo real para la salud), cumplimiento de términos de uso del scraping y protección de datos personales.

**10. ¿Hay un tema de salud o responsabilidad?**
Sí. La app informa, no certifica. Por eso los locales tienen **nivel de seguridad** y fuente. Recomendaríamos un aviso legal y un proceso de verificación de los locales antes de operar comercialmente.

---

## B. Costos y operación

**11. ¿Cuánto cuesta operarlo?**
No tenemos una factura real: usamos un laboratorio educativo con créditos. Los componentes que cobran por tiempo encendido son **Kinesis (por shard-hora), RDS y EC2**; SQS, Lambda y Firehose cobran por uso, que a este volumen es muy bajo. Una estimación seria se haría con la calculadora de precios de AWS y nuestro volumen real.

**12. ¿Cómo reducirían costos?**
Un solo shard si el tráfico lo permite, Kinesis en modo bajo demanda, instancias reservadas para EC2/RDS, apagar entornos de prueba y ciclo de vida en S3 para mover el histórico a almacenamiento barato.

**13. ¿Por qué servicios administrados y no un broker propio?**
Un broker propio (RabbitMQ o Kafka) exige servidores, parches, monitoreo y alta disponibilidad: **costo de personas**. Con SQS/Kinesis eso lo opera AWS; pagamos por uso y el equipo se centra en el producto. La contrapartida es dependencia del proveedor.

**14. ¿Cómo se despliega y quién lo puede operar?**
Con scripts en `infra/` (`levantar.sh`, `verificar.sh`, `apagar.sh`): infraestructura reproducible. En una cuenta nueva se replicó todo y verificó con 36 comprobaciones.

---

## C. Streaming y mensajería

**15. ¿Por qué SQS y Kinesis y no Kafka/RabbitMQ?**
Mismo rol, distinto producto. **SQS** reemplaza a RabbitMQ para trabajo que se procesa una vez (reintentos, DLQ). **Kinesis** reemplaza a Kafka para el flujo ordenado y masivo. Eliminamos Kafka por costo operativo; queda el tag `v2-kafka` de respaldo. *Límite honesto:* la rúbrica menciona RabbitMQ, Kafka, Kafka-UI y consumer groups; no los tenemos tal cual, y la equivalencia debe confirmarla el docente.

**16. ¿Cuándo usar cola y cuándo stream?**
**Cola** si cada mensaje es una tarea que se hace una vez (guardar una oferta). **Stream** si son muchos eventos que varios consumidores pueden leer, en orden y con retención (actividad de usuarios).

**17. ¿Qué es la clave de partición?**
Es lo que decide en qué shard cae un evento. Usamos el **usuario**, así los eventos de una persona quedan en orden.

**18. ¿Qué pasa si un mensaje es inválido?**
Si el error es **definitivo** (JSON malformado) va directo a la DLQ; si es **transitorio** (base caída) se reintenta con espera. Un administrador puede reprocesar o descartar.

**19. ¿Qué pasa si se cae el consumidor?**
Guarda un *checkpoint* en RDS y retoma desde ahí. Kinesis retiene 24 horas, así que no se pierden eventos si se recupera en ese plazo.

**20. ¿Hubo pérdida de datos?**
En la medición, 61.396 eventos en Kinesis = 61.396 en S3. La coincidencia es exacta tras el buffer de 60 s de Firehose.

**21. ¿Entrega exactamente una vez?**
No. SQS estándar y Kinesis son **al menos una vez**: un mensaje podría repetirse. Por eso el procesamiento debe ser idempotente.

**22. ¿Por qué el consumidor no se atrasó con 10.000 eventos?**
Porque el volumen es pequeño frente a la capacidad de dos shards. Si el atraso creciera, la medida es subir shards.

---

## D. Seguridad e identidad

**23. ¿Cómo se autentica el usuario?**
Login con Google a través de **Cognito** (OAuth2/OIDC, flujo de código). Cognito emite un JWT; API Gateway lo valida antes de llegar al backend.

**24. ¿Cómo se decide qué puede ver cada rol?**
Por **grupo de Cognito** dentro del JWT. La web oculta lo que no corresponde, pero **el backend también valida**: sin token o con token falso → 401; sin permiso → 403.

**25. ¿Qué datos personales guardan?**
Principalmente correo y grupo, que gestiona Cognito. Los eventos de actividad usan un identificador de usuario. Habría que definir política de privacidad y retención antes de operar.

**26. ¿Dónde están los secretos?**
En SSM Parameter Store, no en el código. El secreto de Google OAuth se pegó en una conversación de trabajo y se regenerará al terminar.

**27. ¿Qué mejorarían en seguridad?**
Aislar la base en subredes privadas, WAF en el API, rotación de secretos, MFA para administradores y registro de auditoría de las acciones del panel.

---

## E. Arquitectura y decisiones

**28. ¿Microservicios o monolito?**
Dos servicios Spring Boot sobre EC2 más una Lambda para el scraper. Defendemos la separación por **naturaleza de datos** (trabajo discreto vs flujo masivo) y por rol (usuario vs administración).

**29. ¿Por qué EC2 y no contenedores o serverless?**
Por el alcance del laboratorio y control simple con systemd. En producción evaluaríamos contenedores (ECS/Fargate) para despliegues y escalado más simples.

**30. ¿Qué es el API Manager aquí?**
API Gateway: rutas protegidas por JWT (`/admin`, `/user`, `/me`), rutas públicas y preflight CORS sin autenticación.

**31. ¿Qué limitaciones tiene lo hecho?**
Un solo consumidor Kinesis, un solo entorno, prueba de carga modesta, sin balanceador ni alta disponibilidad de la base, y la equivalencia con RabbitMQ/Kafka sin confirmar.

**32. ¿Qué haría falta para producción?**
Multi-AZ en RDS, balanceador, alarmas en CloudWatch con notificación, pruebas de carga mayores, CI/CD y plan de respaldo.

**33. ¿Cuál fue la decisión más difícil?**
Sacar Kafka. Perdíamos coincidencia literal con la rúbrica, pero ganábamos simplicidad, menor costo operativo y menos puntos de falla.

**34. ¿Qué aprendieron?**
Que elegir la herramienta según la naturaleza del dato importa más que el nombre; que lo que se muestra debe poder verificarse (por eso las cifras salen de CLI y CloudWatch); y que la seguridad hay que validarla en el servidor.

---

## F. Preguntas trampa (respuesta corta)
- **«¿Esto lo hizo todo una sola persona?»** Respondan según el reparto real del equipo: quién hizo qué y cada quien defiende su parte.
- **«¿Los datos del dashboard son reales?»** Los eventos de la sesión sí; los generados con el botón +10.000 están etiquetados «simulado».
- **«¿Funciona sin AWS?»** No; depende de AWS. Es una decisión consciente, con el riesgo de dependencia que ya mencionamos.
- **«¿Por qué no usaron X?»** «Evaluamos X; elegimos Y por [costo/simplicidad/rol]; el compromiso es Z.»
