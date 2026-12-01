package cl.duoc.cometranqui.streaming;

import java.time.Instant;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonIgnore;

/**
 * Evento del stream {@code ct-actividad}: lo que pasa en la página (navegación, búsquedas, clics) y en el backend
 * (ingesta del scraper, alertas, mensajes en DLQ). Cada campo responde a una pregunta del dashboard:
 *
 * <ul>
 *   <li>{@code eventoId}: UUID; Kinesis y SQS entregan at-least-once, la base lo usa para no contar dos veces.</li>
 *   <li>{@code tipo}: qué pasó (PAGE_VIEW, BUSQUEDA, CLICK_OFERTA, OFERTA_INGERIDA, MENSAJE_DLQ…).</li>
 *   <li>{@code usuario}: sub de Cognito, {@code anonimo} o {@code sistema}; mide usuarios activos.</li>
 *   <li>{@code sesion}: id de pestaña del navegador; reparte a los anónimos entre shards y cuenta sesiones.</li>
 *   <li>{@code version}: 1, 2 o 3 según el grupo (0 si es anónimo o del sistema); uso por versión.</li>
 *   <li>{@code restriccion} y {@code comuna}: qué buscan los usuarios (rankings del dashboard).</li>
 *   <li>{@code datos}: detalle libre (producto, supermercado, motivo del error…).</li>
 *   <li>{@code ocurridoEn}: cuándo pasó (UTC); con la hora de llegada da la latencia del pipeline.</li>
 * </ul>
 */
public record EventoActividad(
        String eventoId,
        String tipo,
        String usuario,
        String sesion,
        int version,
        String restriccion,
        String comuna,
        Map<String, Object> datos,
        Instant ocurridoEn) {

    public static final String ANONIMO = "anonimo";
    public static final String SISTEMA = "sistema";

    /**
     * Clave de partición de Kinesis: los eventos de un mismo usuario (o sesión) van al mismo shard y conservan su
     * orden; usuarios distintos se reparten entre shards.
     */
    @JsonIgnore
    public String claveParticion() {
        if (usuario != null && !ANONIMO.equals(usuario)) {
            return usuario;
        }
        return sesion != null && !sesion.isBlank() ? sesion : eventoId;
    }
}
