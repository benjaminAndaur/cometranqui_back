package cl.duoc.cometranqui.streaming;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Convierte el stream en estado consultable por el dashboard:
 * <ol>
 *   <li>Guarda cada evento en {@code actividad_evento}; {@code ON CONFLICT DO NOTHING} por {@code eventoId} descarta
 *       los duplicados que trae la entrega at-least-once.</li>
 *   <li>Suma solo los eventos nuevos en {@code metrica_minuto} (conteo por minuto y tipo): las series y KPIs del
 *       dashboard leen esa tabla pequeña en vez de recorrer todos los eventos.</li>
 *   <li>Pasa los eventos nuevos al {@link DetectorAnomalias}.</li>
 * </ol>
 */
@Service
public class AgregadorMetricas {

    private record Clave(Instant minuto, String tipo) {
    }

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final DetectorAnomalias detector;

    public AgregadorMetricas(JdbcTemplate jdbc, ObjectMapper mapper, DetectorAnomalias detector) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.detector = detector;
    }

    @Transactional
    public void procesar(List<EventoActividad> eventos, String shardId) {
        if (eventos.isEmpty()) {
            return;
        }
        List<Object[]> filas = new ArrayList<>(eventos.size());
        for (EventoActividad e : eventos) {
            filas.add(new Object[]{e.eventoId(), recortar(e.tipo(), 30), recortar(e.usuario(), 80),
                    recortar(e.sesion(), 64), e.version(), recortar(e.restriccion(), 30), recortar(e.comuna(), 80),
                    json(e.datos()), Timestamp.from(e.ocurridoEn() == null ? Instant.now() : e.ocurridoEn()), shardId});
        }
        int[][] resultados = jdbc.batchUpdate("""
                INSERT INTO actividad_evento
                    (evento_id, tipo, usuario, sesion, version, restriccion, comuna, datos, ocurrido_en, shard_id)
                VALUES (?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb), ?, ?)
                ON CONFLICT (evento_id) DO NOTHING
                """, filas, 500, (ps, f) -> {
            for (int i = 0; i < f.length; i++) {
                ps.setObject(i + 1, f[i]);
            }
        });

        List<EventoActividad> nuevos = new ArrayList<>();
        int i = 0;
        for (int[] lote : resultados) {
            for (int filasAfectadas : lote) {
                if (filasAfectadas != 0) {
                    nuevos.add(eventos.get(i));
                }
                i++;
            }
        }
        Map<Clave, Long> conteos = new HashMap<>();
        for (EventoActividad e : nuevos) {
            Instant minuto = (e.ocurridoEn() == null ? Instant.now() : e.ocurridoEn()).truncatedTo(ChronoUnit.MINUTES);
            conteos.merge(new Clave(minuto, recortar(e.tipo(), 30)), 1L, Long::sum);
        }
        List<Object[]> sumas = conteos.entrySet().stream()
                .map(c -> new Object[]{Timestamp.from(c.getKey().minuto()), c.getKey().tipo(), c.getValue()})
                .toList();
        jdbc.batchUpdate("""
                INSERT INTO metrica_minuto (minuto, tipo, cantidad) VALUES (?, ?, ?)
                ON CONFLICT (minuto, tipo) DO UPDATE SET cantidad = metrica_minuto.cantidad + EXCLUDED.cantidad
                """, sumas);
        detector.revisar(nuevos, conteos.keySet().stream().map(Clave::minuto).distinct().toList());
    }

    private String json(Map<String, Object> datos) {
        try {
            return mapper.writeValueAsString(datos == null ? Map.of() : datos);
        } catch (Exception e) {
            return "{}";
        }
    }

    private static String recortar(String s, int max) {
        if (s == null) {
            return null;
        }
        return s.length() <= max ? s : s.substring(0, max);
    }
}
