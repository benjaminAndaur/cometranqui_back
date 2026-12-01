package cl.duoc.cometranqui.streaming;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.ObjectMapper;

import cl.duoc.cometranqui.mensajeria.MensajeInvalidoException;
import cl.duoc.cometranqui.mensajeria.config.CatalogoMensajeria;
import cl.duoc.cometranqui.mensajeria.sqs.MetricasConsumo;
import cl.duoc.cometranqui.mensajeria.sqs.PollerSqs;
import software.amazon.awssdk.services.sqs.SqsClient;

/**
 * Cola {@code ct-alertas-admin}: guarda cada aviso en {@code alerta_admin}, que el dashboard muestra en su feed.
 * Idempotente por {@code clave}. Una alerta mal formada es un fallo definitivo y va a la DLQ.
 */
@Component
class ConsumidorAlertasAdmin extends PollerSqs {

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    ConsumidorAlertasAdmin(JdbcTemplate jdbc, ObjectMapper mapper, SqsClient sqs, CatalogoMensajeria catalogo,
                           MetricasConsumo metricas, ApplicationEventPublisher eventos) {
        super(CatalogoMensajeria.ALERTAS_ADMIN, 1, sqs, catalogo, metricas, eventos);
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    @Override
    protected void procesar(String cuerpo) throws Exception {
        AlertaAdmin a = mapper.readValue(cuerpo, AlertaAdmin.class);
        if (a.clave() == null || a.tipo() == null || a.mensaje() == null
                || !AlertaAdmin.SEVERIDADES.contains(a.severidad())) {
            throw new MensajeInvalidoException("Alerta sin clave, tipo, mensaje o con severidad desconocida");
        }
        jdbc.update("""
                INSERT INTO alerta_admin (clave, tipo, severidad, mensaje, datos, detectada_en)
                VALUES (?, ?, ?, ?, CAST(? AS jsonb), ?)
                ON CONFLICT (clave) DO NOTHING
                """, a.clave(), a.tipo(), a.severidad(), recortar(a.mensaje()),
                mapper.writeValueAsString(a.datos() == null ? Map.of() : a.datos()),
                Timestamp.from(a.detectadaEn() == null ? Instant.now() : a.detectadaEn()));
    }

    private static String recortar(String s) {
        return s.length() <= 500 ? s : s.substring(0, 499) + "…";
    }
}
