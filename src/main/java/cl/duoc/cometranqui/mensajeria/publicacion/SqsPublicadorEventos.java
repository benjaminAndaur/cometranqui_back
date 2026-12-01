package cl.duoc.cometranqui.mensajeria.publicacion;

import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import cl.duoc.cometranqui.eventos.AlertaPrecio;
import cl.duoc.cometranqui.eventos.PublicadorEventos;
import cl.duoc.cometranqui.mensajeria.config.CatalogoMensajeria;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.MessageAttributeValue;

/**
 * Implementación SQS del puerto {@link PublicadorEventos}. El envío es síncrono: si SQS falla, la excepción sube al
 * consumidor de ofertas, que no borra su mensaje y SQS lo reintenta.
 */
@Component
class SqsPublicadorEventos implements PublicadorEventos {

    private static final Logger log = LoggerFactory.getLogger(SqsPublicadorEventos.class);

    private final SqsClient sqs;
    private final CatalogoMensajeria catalogo;
    private final ObjectMapper mapper;

    SqsPublicadorEventos(SqsClient sqs, CatalogoMensajeria catalogo, ObjectMapper mapper) {
        this.sqs = sqs;
        this.catalogo = catalogo;
        this.mapper = mapper;
    }

    @Override
    public void publicar(AlertaPrecio alerta) {
        String cuerpo;
        try {
            cuerpo = mapper.writeValueAsString(alerta);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("No se pudo serializar la alerta " + alerta.eventoId(), e);
        }
        sqs.sendMessage(b -> b.queueUrl(catalogo.url(CatalogoMensajeria.ALERTAS))
                .messageBody(cuerpo)
                .messageAttributes(Map.of("eventoId", MessageAttributeValue.builder()
                        .dataType("String").stringValue(alerta.eventoId()).build())));
        log.info("Alerta {} publicada en {}: {} bajó {}% ({} -> {})", alerta.eventoId(),
                catalogo.nombre(CatalogoMensajeria.ALERTAS), alerta.clave(), alerta.bajaPorcentaje(),
                alerta.precioAnterior(), alerta.precioNuevo());
    }
}
