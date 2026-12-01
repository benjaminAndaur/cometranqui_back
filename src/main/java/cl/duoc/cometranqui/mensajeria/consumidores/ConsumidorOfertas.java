package cl.duoc.cometranqui.mensajeria.consumidores;

import java.util.Map;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.ObjectMapper;

import cl.duoc.cometranqui.eventos.EventoSistema;
import cl.duoc.cometranqui.eventos.OfertaMensaje;
import cl.duoc.cometranqui.mensajeria.config.CatalogoMensajeria;
import cl.duoc.cometranqui.mensajeria.sqs.MetricasConsumo;
import cl.duoc.cometranqui.mensajeria.sqs.PollerSqs;
import cl.duoc.cometranqui.ofertas.OfertaService;
import software.amazon.awssdk.services.sqs.SqsClient;

/**
 * Cola {@code ct-ofertas-ingesta}: cada oferta que publica la Lambda del scraper. Valida, guarda (UPSERT idempotente)
 * y avisa al streaming. Tres hilos: el scraper envía miles de ofertas de una vez y no importa el orden entre ellas.
 */
@Component
class ConsumidorOfertas extends PollerSqs {

    private final OfertaService service;
    private final ValidadorMensajes validador;
    private final ObjectMapper mapper;
    private final ApplicationEventPublisher eventos;

    ConsumidorOfertas(OfertaService service, ValidadorMensajes validador, ObjectMapper mapper, SqsClient sqs,
                      CatalogoMensajeria catalogo, MetricasConsumo metricas, ApplicationEventPublisher eventos) {
        super(CatalogoMensajeria.OFERTAS, 3, sqs, catalogo, metricas, eventos);
        this.service = service;
        this.validador = validador;
        this.mapper = mapper;
        this.eventos = eventos;
    }

    @Override
    protected void procesar(String cuerpo) throws Exception {
        OfertaMensaje m = validador.validar(mapper.readValue(cuerpo, OfertaMensaje.class));
        service.procesar(m);
        eventos.publishEvent(EventoSistema.de("OFERTA_INGERIDA", Map.of(
                "supermercado", m.supermercado(),
                "descuento", m.descuentoCalculado(),
                "restricciones", m.restricciones().stream().map(Enum::name).sorted().toList())));
    }
}
