package cl.duoc.cometranqui.eventos;

import java.util.Map;

/**
 * Hecho interno del backend que interesa al dashboard (oferta ingerida, alerta de precio, mensaje en DLQ, ejecución
 * del scraper…). Se emite con el {@code ApplicationEventPublisher} de Spring y el módulo {@code streaming} lo
 * reenvía a Kinesis: así la mensajería y el negocio no dependen del streaming.
 *
 * @param tipo    tipo de evento (ej. OFERTA_INGERIDA, MENSAJE_DLQ)
 * @param usuario quién lo originó, o {@code "sistema"}
 * @param datos   detalle libre, serializable a JSON
 */
public record EventoSistema(String tipo, String usuario, Map<String, Object> datos) {

    public static EventoSistema de(String tipo, Map<String, Object> datos) {
        return new EventoSistema(tipo, "sistema", datos);
    }
}
