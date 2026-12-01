package cl.duoc.cometranqui.streaming;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.ObjectMapper;

import cl.duoc.cometranqui.eventos.EventoSistema;
import software.amazon.awssdk.core.SdkBytes;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.kinesis.KinesisClient;
import software.amazon.awssdk.services.kinesis.model.PutRecordsRequestEntry;
import software.amazon.awssdk.services.kinesis.model.PutRecordsResponse;
import software.amazon.awssdk.services.kinesis.model.PutRecordsResultEntry;

/**
 * Productor del stream de actividad. Las peticiones HTTP solo encolan en memoria (no esperan a AWS) y cada segundo
 * se envía el buffer con {@code PutRecords} en lotes de hasta 500 registros, el máximo de la API.
 *
 * <p>Si Kinesis rechaza registros (por ejemplo, {@code ProvisionedThroughputExceeded} al superar 1000 registros/s
 * por shard), esos registros vuelven al buffer y se reintentan en el siguiente ciclo. Si el buffer se llena
 * (Kinesis caído mucho rato) se descartan eventos nuevos: la analítica no debe tumbar la aplicación.
 */
@Component
public class ActividadPublisher {

    private static final Logger log = LoggerFactory.getLogger(ActividadPublisher.class);
    private static final int MAX_BUFFER = 50_000;
    private static final int MAX_LOTE = 500;
    private static final long MAX_BYTES_LOTE = 4_500_000;

    public record Estado(String stream, boolean activo, long enviados, long rechazados, long descartados,
                         int pendientes, String ultimoEnvio, String ultimoError) {
    }

    private final KinesisClient kinesis;
    private final ObjectMapper mapper;
    private final StreamingProperties propiedades;

    private final ConcurrentLinkedQueue<EventoActividad> buffer = new ConcurrentLinkedQueue<>();
    private final AtomicInteger pendientes = new AtomicInteger();
    private final AtomicLong enviados = new AtomicLong();
    private final AtomicLong rechazados = new AtomicLong();
    private final AtomicLong descartados = new AtomicLong();
    private final AtomicReference<Instant> ultimoEnvio = new AtomicReference<>();
    private final AtomicReference<String> ultimoError = new AtomicReference<>();

    public ActividadPublisher(KinesisClient kinesis, ObjectMapper mapper, StreamingProperties propiedades) {
        this.kinesis = kinesis;
        this.mapper = mapper;
        this.propiedades = propiedades;
    }

    public void publicar(EventoActividad evento) {
        if (!propiedades.publicar()) {
            return;
        }
        if (pendientes.get() >= MAX_BUFFER) {
            descartados.incrementAndGet();
            return;
        }
        buffer.add(evento);
        pendientes.incrementAndGet();
    }

    /** Hechos del backend (ingesta, alertas, DLQ, scraper) también van al stream. */
    @EventListener
    public void alEventoSistema(EventoSistema e) {
        publicar(new EventoActividad(UUID.randomUUID().toString(), e.tipo(),
                e.usuario() == null ? EventoActividad.SISTEMA : e.usuario(), null, 0, null, null,
                e.datos() == null ? Map.of() : e.datos(), Instant.now()));
    }

    @Scheduled(fixedDelay = 1000)
    public void enviar() {
        while (!buffer.isEmpty()) {
            List<EventoActividad> lote = new ArrayList<>();
            List<PutRecordsRequestEntry> registros = new ArrayList<>();
            long bytes = 0;
            EventoActividad e;
            while (lote.size() < MAX_LOTE && bytes < MAX_BYTES_LOTE && (e = buffer.poll()) != null) {
                pendientes.decrementAndGet();
                SdkBytes datos;
                try {
                    datos = SdkBytes.fromUtf8String(mapper.writeValueAsString(e));
                } catch (Exception ex) {
                    descartados.incrementAndGet();
                    continue;
                }
                bytes += datos.asByteArray().length;
                lote.add(e);
                registros.add(PutRecordsRequestEntry.builder().partitionKey(e.claveParticion()).data(datos).build());
            }
            if (registros.isEmpty()) {
                return;
            }
            try {
                PutRecordsResponse r = kinesis.putRecords(b -> b.streamName(propiedades.stream()).records(registros));
                List<PutRecordsResultEntry> resultados = r.records();
                int fallidos = r.failedRecordCount() == null ? 0 : r.failedRecordCount();
                for (int i = 0; i < resultados.size() && fallidos > 0; i++) {
                    if (resultados.get(i).errorCode() != null) {
                        reencolar(lote.get(i));
                        ultimoError.set(resultados.get(i).errorCode());
                    }
                }
                rechazados.addAndGet(fallidos);
                enviados.addAndGet(registros.size() - fallidos);
                ultimoEnvio.set(Instant.now());
                if (fallidos > 0) {
                    log.warn("Kinesis rechazó {} de {} registros; se reintentan", fallidos, registros.size());
                    return;
                }
            } catch (SdkException ex) {
                lote.forEach(this::reencolar);
                ultimoError.set(ex.getMessage());
                log.warn("No se pudo enviar a Kinesis ({} eventos quedan en el buffer): {}", lote.size(), ex.getMessage());
                return;
            }
        }
    }

    private void reencolar(EventoActividad e) {
        buffer.add(e);
        pendientes.incrementAndGet();
    }

    public Estado estado() {
        Instant u = ultimoEnvio.get();
        return new Estado(propiedades.stream(), propiedades.publicar(), enviados.get(), rechazados.get(),
                descartados.get(), pendientes.get(), u == null ? null : u.toString(), ultimoError.get());
    }
}
