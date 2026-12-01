package cl.duoc.cometranqui.streaming;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * Configuración del streaming de actividad ({@code app.streaming}).
 *
 * @param stream              stream de Kinesis Data Streams (ej. ct-actividad)
 * @param publicar            enviar eventos a Kinesis (false en pruebas)
 * @param consumir            leer el stream y alimentar el dashboard (false en pruebas)
 * @param umbralPicoPorMinuto eventos en un minuto a partir de los cuales se genera una alerta de pico de tráfico
 * @param retencionDias       días que se guardan los eventos crudos en Postgres (el histórico completo queda en S3)
 */
@ConfigurationProperties("app.streaming")
public record StreamingProperties(String stream, boolean publicar, boolean consumir, int umbralPicoPorMinuto,
                                  int retencionDias) {

    public StreamingProperties {
        if (umbralPicoPorMinuto < 1) {
            umbralPicoPorMinuto = 300;
        }
        if (retencionDias < 1) {
            retencionDias = 7;
        }
    }

    @Configuration
    @EnableConfigurationProperties(StreamingProperties.class)
    static class Config {
    }
}
