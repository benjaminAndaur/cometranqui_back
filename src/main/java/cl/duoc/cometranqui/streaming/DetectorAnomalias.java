package cl.duoc.cometranqui.streaming;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.ObjectMapper;

import cl.duoc.cometranqui.mensajeria.config.CatalogoMensajeria;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.sqs.SqsClient;

/**
 * Reglas que convierten el flujo continuo de Kinesis en avisos discretos para el administrador. Cada aviso es una
 * tarea que debe atenderse una vez, por eso va a una cola SQS ({@code ct-alertas-admin}, con DLQ) y no al stream.
 *
 * <ul>
 *   <li>PICO_TRAFICO (ALTA): los eventos de un minuto superan {@code app.streaming.umbral-pico-por-minuto}.</li>
 *   <li>MENSAJE_DLQ (ALTA): un mensaje terminó en una DLQ.</li>
 *   <li>BAJA_DESTACADA (MEDIA): una alerta de precio real con baja ≥ 40 %.</li>
 *   <li>SCRAPER_RUN (INFO): alguien ejecutó el scraper a mano.</li>
 * </ul>
 */
@Component
public class DetectorAnomalias {

    private static final Logger log = LoggerFactory.getLogger(DetectorAnomalias.class);

    private final JdbcTemplate jdbc;
    private final SqsClient sqs;
    private final CatalogoMensajeria catalogo;
    private final ObjectMapper mapper;
    private final StreamingProperties propiedades;
    private final Set<String> yaAvisadas = ConcurrentHashMap.newKeySet();

    public DetectorAnomalias(JdbcTemplate jdbc, SqsClient sqs, CatalogoMensajeria catalogo, ObjectMapper mapper,
                             StreamingProperties propiedades) {
        this.jdbc = jdbc;
        this.sqs = sqs;
        this.catalogo = catalogo;
        this.mapper = mapper;
        this.propiedades = propiedades;
    }

    void revisar(List<EventoActividad> nuevos, List<Instant> minutos) {
        for (Instant minuto : minutos) {
            Long total = jdbc.queryForObject("SELECT COALESCE(SUM(cantidad), 0) FROM metrica_minuto WHERE minuto = ?",
                    Long.class, java.sql.Timestamp.from(minuto));
            if (total != null && total >= propiedades.umbralPicoPorMinuto()) {
                avisar(new AlertaAdmin("PICO_TRAFICO|" + minuto, "PICO_TRAFICO", "ALTA",
                        "Pico de tráfico: " + total + " eventos en el minuto " + minuto + " (umbral "
                                + propiedades.umbralPicoPorMinuto() + ")",
                        Map.of("eventos", total, "minuto", minuto.toString()), Instant.now()));
            }
        }
        for (EventoActividad e : nuevos) {
            Map<String, Object> d = e.datos() == null ? Map.of() : e.datos();
            switch (e.tipo()) {
                case "MENSAJE_DLQ" -> avisar(new AlertaAdmin("DLQ|" + e.eventoId(), "MENSAJE_DLQ", "ALTA",
                        "Mensaje en DLQ de " + d.getOrDefault("cola", "?") + ": " + d.getOrDefault("motivo", ""), d,
                        e.ocurridoEn()));
                case "SCRAPER_RUN" -> avisar(new AlertaAdmin("SCRAPER|" + e.eventoId(), "SCRAPER_RUN", "INFO",
                        "Scraper ejecutado manualmente por " + e.usuario(), d, e.ocurridoEn()));
                case "ALERTA_PRECIO" -> {
                    int baja = d.get("baja") instanceof Number n ? n.intValue() : 0;
                    if (baja >= 40 && !Boolean.TRUE.equals(d.get("prueba"))) {
                        avisar(new AlertaAdmin("BAJA|" + e.eventoId(), "BAJA_DESTACADA", "MEDIA",
                                "Baja de " + baja + "% en " + d.getOrDefault("producto", "un producto"), d, e.ocurridoEn()));
                    }
                }
                default -> {
                    // Los demás tipos solo alimentan métricas
                }
            }
        }
    }

    private void avisar(AlertaAdmin alerta) {
        if (!yaAvisadas.add(alerta.clave())) {
            return;
        }
        if (yaAvisadas.size() > 10_000) {
            yaAvisadas.clear();
        }
        try {
            String cuerpo = mapper.writeValueAsString(alerta);
            sqs.sendMessage(b -> b.queueUrl(catalogo.url(CatalogoMensajeria.ALERTAS_ADMIN)).messageBody(cuerpo));
            log.info("Alerta para el administrador: {}", alerta.mensaje());
        } catch (SdkException | com.fasterxml.jackson.core.JsonProcessingException ex) {
            yaAvisadas.remove(alerta.clave());
            log.warn("No se pudo enviar la alerta {}: {}", alerta.clave(), ex.getMessage());
        }
    }
}
