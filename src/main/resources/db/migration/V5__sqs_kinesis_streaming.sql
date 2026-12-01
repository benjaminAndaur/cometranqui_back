-- Entrega final: se elimina Kafka. La mensajería pasa a SQS (colas + DLQ nativas) y la actividad del sitio a
-- Kinesis Data Streams. Las reglas ya no enrutan a topics sino a canales de notificación.

ALTER TABLE regla_distribucion RENAME COLUMN topic_destino TO canal_destino;
ALTER TABLE entrega_notificacion RENAME COLUMN topic TO canal;

-- Los mensajes fallidos ahora viven en las DLQ de SQS (con su motivo como atributo del mensaje).
DROP TABLE mensaje_fallido;

-- Eventos crudos del stream ct-actividad (ventana corta; el histórico completo lo archiva Firehose en S3).
-- La clave primaria por evento_id descarta los duplicados de la entrega at-least-once.
CREATE TABLE actividad_evento (
    evento_id    VARCHAR(64)  PRIMARY KEY,
    tipo         VARCHAR(30)  NOT NULL,
    usuario      VARCHAR(80)  NOT NULL,
    sesion       VARCHAR(64),
    version      SMALLINT     NOT NULL DEFAULT 0,
    restriccion  VARCHAR(30),
    comuna       VARCHAR(80),
    datos        JSONB        NOT NULL DEFAULT '{}'::jsonb,
    ocurrido_en  TIMESTAMPTZ  NOT NULL,
    recibido_en  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    shard_id     VARCHAR(64)
);
CREATE INDEX idx_actividad_ocurrido ON actividad_evento (ocurrido_en DESC);
CREATE INDEX idx_actividad_recibido ON actividad_evento (recibido_en DESC);
CREATE INDEX idx_actividad_tipo ON actividad_evento (tipo, ocurrido_en DESC);

-- Conteo agregado por minuto y tipo: lo que leen las series y KPIs del dashboard.
CREATE TABLE metrica_minuto (
    minuto   TIMESTAMPTZ NOT NULL,
    tipo     VARCHAR(30) NOT NULL,
    cantidad BIGINT      NOT NULL,
    PRIMARY KEY (minuto, tipo)
);

-- Avisos para el administrador que llegan por la cola ct-alertas-admin (idempotentes por clave).
CREATE TABLE alerta_admin (
    id           BIGSERIAL    PRIMARY KEY,
    clave        VARCHAR(150) NOT NULL UNIQUE,
    tipo         VARCHAR(40)  NOT NULL,
    severidad    VARCHAR(10)  NOT NULL CHECK (severidad IN ('INFO', 'MEDIA', 'ALTA')),
    mensaje      VARCHAR(500) NOT NULL,
    datos        JSONB        NOT NULL DEFAULT '{}'::jsonb,
    atendida     BOOLEAN      NOT NULL DEFAULT FALSE,
    detectada_en TIMESTAMPTZ  NOT NULL,
    recibida_en  TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX idx_alerta_admin_fecha ON alerta_admin (detectada_en DESC);

-- Último número de secuencia procesado por shard: permite retomar la lectura tras un reinicio.
CREATE TABLE kinesis_checkpoint (
    stream         VARCHAR(128) NOT NULL,
    shard_id       VARCHAR(64)  NOT NULL,
    secuencia      VARCHAR(128) NOT NULL,
    actualizado_en TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (stream, shard_id)
);
