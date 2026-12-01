package cl.duoc.cometranqui.streaming;

import java.time.Instant;
import java.util.Map;
import java.util.Set;

/**
 * Mensaje de la cola {@code ct-alertas-admin}: algo que el administrador debería mirar.
 *
 * @param clave      identificador estable (tipo + minuto o eventoId): una alerta repetida no se duplica
 * @param severidad  INFO, MEDIA o ALTA
 */
public record AlertaAdmin(String clave, String tipo, String severidad, String mensaje, Map<String, Object> datos,
                          Instant detectadaEn) {

    public static final Set<String> SEVERIDADES = Set.of("INFO", "MEDIA", "ALTA");
}
