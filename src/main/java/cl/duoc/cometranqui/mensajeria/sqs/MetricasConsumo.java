package cl.duoc.cometranqui.mensajeria.sqs;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import org.springframework.stereotype.Component;

/**
 * Contadores en memoria de cada consumidor SQS. La latencia es «ahora − SentTimestamp» del mensaje: cuánto esperó en la
 * cola antes de procesarse. Es el equivalente del lag de Kafka: si crece, el consumidor no da abasto.
 */
@Component
public class MetricasConsumo {

    public record Vista(String cola, long procesados, long reintentos, long enviadosDlq, long ultimaLatenciaMs,
                        long latenciaPromedioMs, String ultimoProcesadoEn) {
    }

    private static final class Contadores {
        final AtomicLong procesados = new AtomicLong();
        final AtomicLong reintentos = new AtomicLong();
        final AtomicLong dlq = new AtomicLong();
        final AtomicLong ultimaLatencia = new AtomicLong();
        final AtomicLong sumaLatencia = new AtomicLong();
        final AtomicReference<Instant> ultimo = new AtomicReference<>();
    }

    private final Map<String, Contadores> porCola = new ConcurrentHashMap<>();

    private Contadores de(String cola) {
        return porCola.computeIfAbsent(cola, c -> new Contadores());
    }

    public void procesado(String cola, long latenciaMs) {
        Contadores c = de(cola);
        c.procesados.incrementAndGet();
        c.ultimaLatencia.set(latenciaMs);
        c.sumaLatencia.addAndGet(latenciaMs);
        c.ultimo.set(Instant.now());
    }

    public void reintento(String cola) {
        de(cola).reintentos.incrementAndGet();
    }

    public void enviadoDlq(String cola) {
        de(cola).dlq.incrementAndGet();
    }

    public Map<String, Vista> vistas() {
        Map<String, Vista> r = new LinkedHashMap<>();
        porCola.forEach((cola, c) -> {
            long n = c.procesados.get();
            Instant u = c.ultimo.get();
            r.put(cola, new Vista(cola, n, c.reintentos.get(), c.dlq.get(), c.ultimaLatencia.get(),
                    n == 0 ? 0 : c.sumaLatencia.get() / n, u == null ? null : u.toString()));
        });
        return r;
    }
}
