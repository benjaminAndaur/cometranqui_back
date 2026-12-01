package cl.duoc.cometranqui.streaming;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import cl.duoc.cometranqui.mensajeria.admin.AdministracionAwsService;
import cl.duoc.cometranqui.mensajeria.config.CatalogoMensajeria;

/**
 * Consultas del dashboard del administrador. Las métricas agregadas salen de {@code metrica_minuto} y los rankings
 * y el feed de {@code actividad_evento} (ventanas cortas, con índices por fecha).
 */
@Service
public class DashboardService {

    private static final Logger log = LoggerFactory.getLogger(DashboardService.class);

    private final JdbcTemplate jdbc;
    private final ActividadPublisher publisher;
    private final ConsumidorKinesis consumidor;
    private final AdministracionAwsService aws;
    private final CatalogoMensajeria catalogo;
    private final StreamingProperties propiedades;

    public DashboardService(JdbcTemplate jdbc, ActividadPublisher publisher, ConsumidorKinesis consumidor,
                            AdministracionAwsService aws, CatalogoMensajeria catalogo, StreamingProperties propiedades) {
        this.jdbc = jdbc;
        this.publisher = publisher;
        this.consumidor = consumidor;
        this.aws = aws;
        this.catalogo = catalogo;
        this.propiedades = propiedades;
    }

    public Map<String, Object> resumen() {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("eventosUltimoMinuto", suma("minuto >= date_trunc('minute', now()) - interval '1 minute'"));
        r.put("eventos5Min", suma("minuto >= now() - interval '5 minutes'"));
        r.put("eventos60Min", suma("minuto >= now() - interval '60 minutes'"));
        r.put("eventosTotales", suma("true"));
        r.put("usuariosActivos5Min", jdbc.queryForObject("""
                SELECT COUNT(DISTINCT usuario) FROM actividad_evento
                WHERE ocurrido_en >= now() - interval '5 minutes' AND usuario NOT IN ('anonimo', 'sistema')
                """, Long.class));
        r.put("sesionesActivas5Min", jdbc.queryForObject("""
                SELECT COUNT(DISTINCT COALESCE(sesion, usuario)) FROM actividad_evento
                WHERE ocurrido_en >= now() - interval '5 minutes' AND usuario <> 'sistema'
                """, Long.class));
        r.put("porTipo60Min", pares("""
                SELECT tipo, SUM(cantidad) FROM metrica_minuto WHERE minuto >= now() - interval '60 minutes'
                GROUP BY tipo ORDER BY 2 DESC
                """));
        r.put("topRestricciones", pares("""
                SELECT restriccion, COUNT(*) FROM actividad_evento
                WHERE restriccion IS NOT NULL AND ocurrido_en >= now() - interval '60 minutes'
                GROUP BY restriccion ORDER BY 2 DESC LIMIT 5
                """));
        r.put("topComunas", pares("""
                SELECT comuna, COUNT(*) FROM actividad_evento
                WHERE comuna IS NOT NULL AND comuna <> '' AND usuario <> 'sistema'
                  AND ocurrido_en >= now() - interval '60 minutes'
                GROUP BY comuna ORDER BY 2 DESC LIMIT 5
                """));
        r.put("topProductos", pares("""
                SELECT datos->>'producto', COUNT(*) FROM actividad_evento
                WHERE tipo = 'CLICK_OFERTA' AND datos->>'producto' IS NOT NULL AND ocurrido_en >= now() - interval '60 minutes'
                GROUP BY 1 ORDER BY 2 DESC LIMIT 5
                """));
        r.put("usuariosPorVersion", pares("""
                SELECT 'v' || version, COUNT(DISTINCT usuario) FROM actividad_evento
                WHERE version > 0 AND ocurrido_en >= now() - interval '60 minutes'
                GROUP BY version ORDER BY version
                """));
        r.put("latenciaPipelineMs", jdbc.queryForObject("""
                SELECT COALESCE(ROUND(AVG(EXTRACT(EPOCH FROM (recibido_en - ocurrido_en)) * 1000)), 0)
                FROM actividad_evento WHERE recibido_en >= now() - interval '1 minute'
                """, Long.class));
        r.put("alertasPendientes", jdbc.queryForObject("SELECT COUNT(*) FROM alerta_admin WHERE NOT atendida", Long.class));
        r.put("umbralPicoPorMinuto", propiedades.umbralPicoPorMinuto());
        r.put("generadoEn", Instant.now().toString());
        return r;
    }

    /** Eventos por minuto (total y por tipo), rellenando con ceros los minutos sin actividad. */
    public List<Map<String, Object>> serie(int minutos) {
        Instant desde = Instant.now().truncatedTo(ChronoUnit.MINUTES).minus(minutos - 1L, ChronoUnit.MINUTES);
        Map<Instant, Map<String, Long>> porMinuto = new TreeMap<>();
        for (int i = 0; i < minutos; i++) {
            porMinuto.put(desde.plus(i, ChronoUnit.MINUTES), new LinkedHashMap<>());
        }
        jdbc.query("SELECT minuto, tipo, cantidad FROM metrica_minuto WHERE minuto >= ? ORDER BY minuto",
                rs -> {
                    Instant m = rs.getTimestamp(1).toInstant();
                    porMinuto.computeIfAbsent(m, k -> new LinkedHashMap<>()).put(rs.getString(2), rs.getLong(3));
                }, Timestamp.from(desde));
        List<Map<String, Object>> serie = new ArrayList<>();
        porMinuto.forEach((m, tipos) -> {
            Map<String, Object> punto = new LinkedHashMap<>();
            punto.put("minuto", m.toString());
            punto.put("total", tipos.values().stream().mapToLong(Long::longValue).sum());
            punto.put("porTipo", tipos);
            serie.add(punto);
        });
        return serie;
    }

    public List<Map<String, Object>> feed(int limite) {
        return jdbc.queryForList("""
                SELECT evento_id AS "eventoId", tipo, usuario, version, restriccion, comuna, datos::text AS datos,
                       ocurrido_en AS "ocurridoEn", recibido_en AS "recibidoEn", shard_id AS "shardId"
                FROM actividad_evento ORDER BY recibido_en DESC, ocurrido_en DESC LIMIT ?
                """, limite);
    }

    public List<Map<String, Object>> alertas(int limite) {
        return jdbc.queryForList("""
                SELECT id, tipo, severidad, mensaje, datos::text AS datos, atendida,
                       detectada_en AS "detectadaEn", recibida_en AS "recibidaEn"
                FROM alerta_admin ORDER BY detectada_en DESC LIMIT ?
                """, limite);
    }

    public boolean atender(long id) {
        return jdbc.update("UPDATE alerta_admin SET atendida = TRUE WHERE id = ?", id) > 0;
    }

    /** Salud del pipeline: productor, shards (lag) y colas SQS. Cada parte falla por separado sin romper la vista. */
    public Map<String, Object> salud() {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("productor", publisher.estado());
        r.put("shards", consumidor.estado());
        try {
            r.put("stream", aws.stream(propiedades.stream()));
        } catch (RuntimeException e) {
            r.put("stream", Map.of("nombre", propiedades.stream(), "error", String.valueOf(e.getMessage())));
        }
        List<Object> colas = new ArrayList<>();
        catalogo.colas().values().forEach(c -> {
            for (String nombre : List.of(c.nombre(), c.nombre() + CatalogoMensajeria.SUFIJO_DLQ)) {
                try {
                    colas.add(aws.cola(nombre));
                } catch (RuntimeException e) {
                    colas.add(Map.of("nombre", nombre, "error", String.valueOf(e.getMessage())));
                }
            }
        });
        r.put("colas", colas);
        return r;
    }

    /** Postgres guarda una ventana corta para el dashboard; el histórico completo lo archiva Firehose en S3. */
    @Scheduled(cron = "0 15 4 * * *")
    public void limpiar() {
        int eventos = jdbc.update("DELETE FROM actividad_evento WHERE ocurrido_en < now() - make_interval(days => ?)",
                propiedades.retencionDias());
        int metricas = jdbc.update("DELETE FROM metrica_minuto WHERE minuto < now() - interval '30 days'");
        log.info("Limpieza de actividad: {} eventos y {} métricas antiguas eliminadas", eventos, metricas);
    }

    private long suma(String condicion) {
        Long v = jdbc.queryForObject("SELECT COALESCE(SUM(cantidad), 0) FROM metrica_minuto WHERE " + condicion, Long.class);
        return v == null ? 0 : v;
    }

    private List<Map<String, Object>> pares(String sql) {
        return jdbc.query(sql, (rs, i) -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("clave", rs.getString(1));
            m.put("cantidad", rs.getLong(2));
            return m;
        });
    }
}
