package cl.duoc.cometranqui.streaming;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.ObjectMapper;

import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.kinesis.KinesisClient;
import software.amazon.awssdk.services.kinesis.model.ExpiredIteratorException;
import software.amazon.awssdk.services.kinesis.model.GetRecordsResponse;
import software.amazon.awssdk.services.kinesis.model.InvalidArgumentException;
import software.amazon.awssdk.services.kinesis.model.ProvisionedThroughputExceededException;
import software.amazon.awssdk.services.kinesis.model.Record;
import software.amazon.awssdk.services.kinesis.model.ResourceNotFoundException;
import software.amazon.awssdk.services.kinesis.model.Shard;
import software.amazon.awssdk.services.kinesis.model.ShardIteratorType;

/**
 * Lector del stream de actividad. Recorre cada shard con {@code GetRecords} una vez por segundo (el límite de
 * Kinesis es 5 lecturas/s por shard) y guarda en Postgres el último número de secuencia procesado de cada shard
 * (checkpoint). Si el backend se reinicia, continúa desde ahí ({@code AFTER_SEQUENCE_NUMBER}); la primera vez lee
 * desde lo más antiguo retenido ({@code TRIM_HORIZON}).
 *
 * <p>No se usa la KCL para no depender de DynamoDB en Learner Lab: con una sola instancia del backend basta con
 * el checkpoint en la base. {@code millisBehindLatest} de cada lectura es el lag: cuánto atrás de la punta del
 * stream va este consumidor.
 */
@Component
public class ConsumidorKinesis implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(ConsumidorKinesis.class);

    public record ShardEstado(String shardId, boolean abierto, boolean terminado, String ultimaSecuencia,
                              Long millisBehindLatest, long registrosLeidos, String ultimaLecturaEn) {
    }

    private static final class Lector {
        final String shardId;
        boolean abierto;
        boolean terminado;
        String iterador;
        String ultimaSecuencia;
        Long lag;
        long leidos;
        Instant ultimaLectura;

        Lector(String shardId) {
            this.shardId = shardId;
        }
    }

    private final KinesisClient kinesis;
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final AgregadorMetricas agregador;
    private final StreamingProperties propiedades;
    private final Map<String, Lector> lectores = new ConcurrentHashMap<>();

    private volatile boolean corriendo;
    private Thread hilo;
    private Instant ultimaLista = Instant.EPOCH;

    public ConsumidorKinesis(KinesisClient kinesis, JdbcTemplate jdbc, ObjectMapper mapper, AgregadorMetricas agregador,
                             StreamingProperties propiedades) {
        this.kinesis = kinesis;
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.agregador = agregador;
        this.propiedades = propiedades;
    }

    @Override
    public void start() {
        if (!propiedades.consumir()) {
            log.info("Consumidor de Kinesis desactivado (app.streaming.consumir=false)");
            return;
        }
        corriendo = true;
        hilo = new Thread(this::bucle, "kinesis-" + propiedades.stream());
        hilo.setDaemon(true);
        hilo.start();
    }

    @Override
    public void stop() {
        corriendo = false;
        if (hilo != null) {
            hilo.interrupt();
        }
    }

    @Override
    public boolean isRunning() {
        return corriendo;
    }

    public List<ShardEstado> estado() {
        return lectores.values().stream()
                .sorted(Comparator.comparing(l -> l.shardId))
                .map(l -> new ShardEstado(l.shardId, l.abierto, l.terminado, l.ultimaSecuencia, l.lag, l.leidos,
                        l.ultimaLectura == null ? null : l.ultimaLectura.toString()))
                .toList();
    }

    private void bucle() {
        while (corriendo && !Thread.currentThread().isInterrupted()) {
            try {
                if (Duration.between(ultimaLista, Instant.now()).toSeconds() >= 30) {
                    refrescarShards();
                }
                for (Lector l : lectores.values()) {
                    if (!l.terminado) {
                        leer(l);
                    }
                }
                dormir(1000);
            } catch (ResourceNotFoundException e) {
                // El stream se eliminó (apagar.sh --streaming): al recrearse se vuelven a descubrir sus shards
                log.warn("El stream {} no existe; reintento en 30 s", propiedades.stream());
                lectores.clear();
                ultimaLista = Instant.EPOCH;
                dormir(30_000);
            } catch (ProvisionedThroughputExceededException e) {
                dormir(2000);
            } catch (SdkException e) {
                log.warn("Error leyendo Kinesis: {}. Reintento en 5 s", e.getMessage());
                dormir(5000);
            } catch (RuntimeException e) {
                log.error("Error inesperado en el consumidor de Kinesis", e);
                dormir(5000);
            }
        }
    }

    /** Detecta shards nuevos (por ejemplo, tras un resharding desde el panel de ingeniería). */
    private void refrescarShards() {
        List<Shard> shards = kinesis.listShards(b -> b.streamName(propiedades.stream())).shards();
        for (Shard s : shards) {
            Lector l = lectores.computeIfAbsent(s.shardId(), Lector::new);
            l.abierto = s.sequenceNumberRange().endingSequenceNumber() == null;
            if (l.ultimaSecuencia == null) {
                l.ultimaSecuencia = checkpoint(s.shardId()).orElse(null);
            }
        }
        ultimaLista = Instant.now();
    }

    private void leer(Lector l) {
        if (l.iterador == null) {
            l.iterador = iterador(l);
        }
        GetRecordsResponse r;
        try {
            r = kinesis.getRecords(b -> b.shardIterator(l.iterador).limit(1000));
        } catch (ExpiredIteratorException e) {
            l.iterador = null;
            return;
        }
        List<Record> registros = r.records();
        if (!registros.isEmpty()) {
            List<EventoActividad> eventos = new ArrayList<>(registros.size());
            for (Record reg : registros) {
                try {
                    eventos.add(mapper.readValue(reg.data().asUtf8String(), EventoActividad.class));
                } catch (Exception e) {
                    log.warn("Registro {} del shard {} no es un evento válido; se omite", reg.sequenceNumber(), l.shardId);
                }
            }
            agregador.procesar(eventos, l.shardId);
            String ultima = registros.get(registros.size() - 1).sequenceNumber();
            guardarCheckpoint(l.shardId, ultima);
            l.ultimaSecuencia = ultima;
            l.leidos += registros.size();
        }
        l.lag = r.millisBehindLatest();
        l.ultimaLectura = Instant.now();
        l.iterador = r.nextShardIterator();
        if (l.iterador == null) {
            l.terminado = true;
            log.info("Shard {} cerrado y leído completo (resharding)", l.shardId);
        }
    }

    private String iterador(Lector l) {
        if (l.ultimaSecuencia != null) {
            try {
                return kinesis.getShardIterator(b -> b.streamName(propiedades.stream()).shardId(l.shardId)
                        .shardIteratorType(ShardIteratorType.AFTER_SEQUENCE_NUMBER)
                        .startingSequenceNumber(l.ultimaSecuencia)).shardIterator();
            } catch (InvalidArgumentException e) {
                // El checkpoint es de un stream anterior con el mismo nombre (se recreó): se empieza de cero
                log.warn("Checkpoint inválido para {} ({}); se lee desde TRIM_HORIZON", l.shardId, e.getMessage());
                jdbc.update("DELETE FROM kinesis_checkpoint WHERE stream = ? AND shard_id = ?", propiedades.stream(), l.shardId);
                l.ultimaSecuencia = null;
            }
        }
        return kinesis.getShardIterator(b -> b.streamName(propiedades.stream()).shardId(l.shardId)
                .shardIteratorType(ShardIteratorType.TRIM_HORIZON)).shardIterator();
    }

    private Optional<String> checkpoint(String shardId) {
        return jdbc.query("SELECT secuencia FROM kinesis_checkpoint WHERE stream = ? AND shard_id = ?",
                (rs, i) -> rs.getString(1), propiedades.stream(), shardId).stream().findFirst();
    }

    private void guardarCheckpoint(String shardId, String secuencia) {
        jdbc.update("""
                INSERT INTO kinesis_checkpoint (stream, shard_id, secuencia) VALUES (?, ?, ?)
                ON CONFLICT (stream, shard_id) DO UPDATE SET secuencia = EXCLUDED.secuencia, actualizado_en = now()
                """, propiedades.stream(), shardId, secuencia);
    }

    private static void dormir(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
