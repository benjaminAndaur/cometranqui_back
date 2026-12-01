package cl.duoc.cometranqui.mensajeria.config;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Catálogo de colas SQS ({@code app.mensajeria} en application.yml). Cada cola de trabajo tiene su DLQ con el mismo
 * nombre y el sufijo {@code -dlq}; la política de redrive (maxReceiveCount) la crea {@code infra/01-mensajeria-aws.sh}.
 *
 * @param consumidoresActivos false en pruebas o cuando no hay credenciales AWS
 * @param maxRecepciones      intentos antes de que SQS mueva el mensaje a la DLQ (debe coincidir con el redrive)
 */
@ConfigurationProperties("app.mensajeria")
public record MensajeriaProperties(boolean consumidoresActivos, int maxRecepciones, Map<String, Cola> colas) {

    public record Cola(String nombre, String descripcion) {
    }

    public MensajeriaProperties {
        colas = colas == null ? Map.of() : new LinkedHashMap<>(colas);
        if (maxRecepciones < 1) {
            maxRecepciones = 3;
        }
    }
}
