package cl.duoc.cometranqui.mensajeria.consumidores;

import java.util.Map;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.ObjectMapper;

import cl.duoc.cometranqui.eventos.EventoSistema;
import cl.duoc.cometranqui.eventos.LocalMensaje;
import cl.duoc.cometranqui.locales.LocalService;
import cl.duoc.cometranqui.mensajeria.config.CatalogoMensajeria;
import cl.duoc.cometranqui.mensajeria.sqs.MetricasConsumo;
import cl.duoc.cometranqui.mensajeria.sqs.PollerSqs;
import software.amazon.awssdk.services.sqs.SqsClient;

/**
 * Cola {@code ct-locales-ingesta}: estado de cada local scrapeado de OpenStreetMap. El UPSERT por id deja siempre el
 * último estado.
 */
@Component
class ConsumidorLocales extends PollerSqs {

    private final LocalService service;
    private final ValidadorMensajes validador;
    private final ObjectMapper mapper;
    private final ApplicationEventPublisher eventos;

    ConsumidorLocales(LocalService service, ValidadorMensajes validador, ObjectMapper mapper, SqsClient sqs,
                      CatalogoMensajeria catalogo, MetricasConsumo metricas, ApplicationEventPublisher eventos) {
        super(CatalogoMensajeria.LOCALES, 2, sqs, catalogo, metricas, eventos);
        this.service = service;
        this.validador = validador;
        this.mapper = mapper;
        this.eventos = eventos;
    }

    @Override
    protected void procesar(String cuerpo) throws Exception {
        LocalMensaje m = validador.validar(mapper.readValue(cuerpo, LocalMensaje.class));
        service.procesar(m);
        eventos.publishEvent(EventoSistema.de("LOCAL_INGERIDO", Map.of(
                "fuente", m.fuente(),
                "comuna", m.comuna() == null ? "" : m.comuna())));
    }
}
