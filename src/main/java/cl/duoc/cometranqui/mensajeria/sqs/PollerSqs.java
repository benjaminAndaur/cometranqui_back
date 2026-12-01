package cl.duoc.cometranqui.mensajeria.sqs;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.SmartLifecycle;
import org.springframework.dao.DataIntegrityViolationException;

import com.fasterxml.jackson.core.JsonProcessingException;

import cl.duoc.cometranqui.eventos.EventoSistema;
import cl.duoc.cometranqui.mensajeria.MensajeInvalidoException;
import cl.duoc.cometranqui.mensajeria.config.CatalogoMensajeria;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.MessageAttributeValue;
import software.amazon.awssdk.services.sqs.model.MessageSystemAttributeName;

/**
 * Consumidor SQS genérico: N hilos hacen long polling (20 s) sobre una cola y entregan cada mensaje a
 * {@link #procesar(String)}. La estrategia de error es proporcional a la falla:
 *
 * <ul>
 *   <li><b>Éxito</b>: se borra el mensaje (at-least-once: si el proceso muere antes de borrar, SQS lo reentrega,
 *       por eso los servicios son idempotentes).</li>
 *   <li><b>Falla definitiva</b> (JSON inválido, Bean Validation, integridad de datos): reintentar no sirve, así que se
 *       envía de inmediato a la DLQ con el motivo como atributo y se borra de la cola original.</li>
 *   <li><b>Falla transitoria</b> (base o servicio caído): no se borra; se alarga su visibilidad con backoff exponencial
 *       (2, 4, 8… s) y SQS lo vuelve a entregar. Al llegar a {@code maxReceiveCount} la política de redrive de SQS lo
 *       mueve sola a la DLQ.</li>
 * </ul>
 */
public abstract class PollerSqs implements SmartLifecycle {

    private final Logger log = LoggerFactory.getLogger(getClass());

    private final String claveCola;
    private final int hilos;
    protected final SqsClient sqs;
    protected final CatalogoMensajeria catalogo;
    private final MetricasConsumo metricas;
    private final ApplicationEventPublisher eventos;

    private volatile boolean corriendo;
    private ExecutorService executor;

    protected PollerSqs(String claveCola, int hilos, SqsClient sqs, CatalogoMensajeria catalogo,
                        MetricasConsumo metricas, ApplicationEventPublisher eventos) {
        this.claveCola = claveCola;
        this.hilos = hilos;
        this.sqs = sqs;
        this.catalogo = catalogo;
        this.metricas = metricas;
        this.eventos = eventos;
    }

    /** Lógica del consumidor. Lanzar {@link MensajeInvalidoException} marca el mensaje como fallo definitivo. */
    protected abstract void procesar(String cuerpo) throws Exception;

    @Override
    public void start() {
        if (!catalogo.consumidoresActivos()) {
            log.info("Consumidor de {} desactivado (app.mensajeria.consumidores-activos=false)", claveCola);
            return;
        }
        corriendo = true;
        AtomicInteger n = new AtomicInteger();
        executor = Executors.newFixedThreadPool(hilos, r -> {
            Thread t = new Thread(r, "sqs-" + claveCola + "-" + n.incrementAndGet());
            t.setDaemon(true);
            return t;
        });
        for (int i = 0; i < hilos; i++) {
            executor.submit(this::bucle);
        }
        log.info("Consumidor SQS de {} iniciado con {} hilos", catalogo.nombre(claveCola), hilos);
    }

    @Override
    public void stop() {
        corriendo = false;
        if (executor != null) {
            executor.shutdownNow();
            try {
                executor.awaitTermination(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    @Override
    public boolean isRunning() {
        return corriendo;
    }

    private void bucle() {
        while (corriendo && !Thread.currentThread().isInterrupted()) {
            try {
                String url = catalogo.url(claveCola);
                var respuesta = sqs.receiveMessage(b -> b.queueUrl(url)
                        .maxNumberOfMessages(10)
                        .waitTimeSeconds(20)
                        .messageSystemAttributeNames(MessageSystemAttributeName.APPROXIMATE_RECEIVE_COUNT,
                                MessageSystemAttributeName.SENT_TIMESTAMP));
                for (Message m : respuesta.messages()) {
                    manejar(url, m);
                }
            } catch (SdkException e) {
                if (!corriendo) {
                    return;
                }
                log.warn("No se pudo leer {}: {}. Reintento en 5 s", claveCola, e.getMessage());
                dormir(Duration.ofSeconds(5));
            } catch (RuntimeException e) {
                log.error("Error inesperado en el consumidor de {}", claveCola, e);
                dormir(Duration.ofSeconds(1));
            }
        }
    }

    void manejar(String url, Message m) {
        String cola = catalogo.nombre(claveCola);
        try {
            procesar(m.body());
            sqs.deleteMessage(b -> b.queueUrl(url).receiptHandle(m.receiptHandle()));
            metricas.procesado(cola, latencia(m));
        } catch (MensajeInvalidoException | JsonProcessingException | DataIntegrityViolationException e) {
            enviarADlq(url, m, e);
        } catch (Exception e) {
            int recepcion = recepciones(m);
            metricas.reintento(cola);
            int espera = (int) Math.min(900, Math.pow(2, recepcion));
            log.warn("Falla transitoria en {} (recepción {}/{}): {}. Se reintenta en {} s", cola, recepcion,
                    catalogo.maxRecepciones(), e.getMessage(), espera);
            try {
                sqs.changeMessageVisibility(b -> b.queueUrl(url).receiptHandle(m.receiptHandle())
                        .visibilityTimeout(espera));
            } catch (SdkException ignorada) {
                // Si no se puede cambiar, vale el visibility timeout de la cola
            }
            if (recepcion >= catalogo.maxRecepciones()) {
                avisarDlq(cola, "reintentos agotados: " + e.getMessage());
            }
        }
    }

    private void enviarADlq(String url, Message m, Exception causa) {
        String cola = catalogo.nombre(claveCola);
        String motivo = recortar(causa.getClass().getSimpleName() + ": " + causa.getMessage(), 250);
        sqs.sendMessage(b -> b.queueUrl(catalogo.urlDlq(claveCola))
                .messageBody(m.body())
                .messageAttributes(Map.of(
                        "error", texto(motivo),
                        "colaOrigen", texto(cola),
                        "tipoFalla", texto("DEFINITIVA"))));
        sqs.deleteMessage(b -> b.queueUrl(url).receiptHandle(m.receiptHandle()));
        metricas.enviadoDlq(cola);
        log.warn("Mensaje {} de {} enviado a la DLQ (falla definitiva): {}", m.messageId(), cola, motivo);
        avisarDlq(cola, motivo);
    }

    private void avisarDlq(String cola, String motivo) {
        eventos.publishEvent(EventoSistema.de("MENSAJE_DLQ", Map.of("cola", cola, "motivo", recortar(motivo, 200))));
    }

    private static MessageAttributeValue texto(String valor) {
        return MessageAttributeValue.builder().dataType("String").stringValue(valor == null ? "-" : valor).build();
    }

    private static int recepciones(Message m) {
        try {
            return Integer.parseInt(m.attributes().getOrDefault(MessageSystemAttributeName.APPROXIMATE_RECEIVE_COUNT, "1"));
        } catch (NumberFormatException e) {
            return 1;
        }
    }

    private static long latencia(Message m) {
        try {
            long enviado = Long.parseLong(m.attributes().get(MessageSystemAttributeName.SENT_TIMESTAMP));
            return Math.max(0, System.currentTimeMillis() - enviado);
        } catch (RuntimeException e) {
            return 0;
        }
    }

    private static String recortar(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }

    private static void dormir(Duration d) {
        try {
            Thread.sleep(d.toMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
