package cl.duoc.cometranqui.mensajeria.consumidores;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.ObjectMapper;

import cl.duoc.cometranqui.eventos.AlertaPrecio;
import cl.duoc.cometranqui.eventos.EventoSistema;
import cl.duoc.cometranqui.eventos.NotificacionEvento;
import cl.duoc.cometranqui.mensajeria.MensajeInvalidoException;
import cl.duoc.cometranqui.mensajeria.config.CatalogoMensajeria;
import cl.duoc.cometranqui.mensajeria.enrutamiento.MotorReglas;
import cl.duoc.cometranqui.mensajeria.enrutamiento.MotorReglas.Evaluacion;
import cl.duoc.cometranqui.mensajeria.sqs.MetricasConsumo;
import cl.duoc.cometranqui.mensajeria.sqs.PollerSqs;
import cl.duoc.cometranqui.notificaciones.NotificacionService;
import software.amazon.awssdk.services.sqs.SqsClient;

/**
 * Cola {@code ct-alertas}: bajas de precio detectadas al guardar una oferta. Aplica las reglas de distribución y, por
 * cada regla que coincide, notifica a los usuarios suscritos al canal de la regla.
 *
 * <p>Si falla la base, el mensaje no se borra y SQS lo reentrega; las notificaciones son idempotentes por
 * {@code (usuario, eventoId|regla)}, así que un reintento no duplica avisos.
 */
@Component
class EnrutadorAlertas extends PollerSqs {

    private static final Logger log = LoggerFactory.getLogger(EnrutadorAlertas.class);

    private final MotorReglas motor;
    private final NotificacionService notificaciones;
    private final ObjectMapper mapper;
    private final ApplicationEventPublisher eventos;

    EnrutadorAlertas(MotorReglas motor, NotificacionService notificaciones, ObjectMapper mapper, SqsClient sqs,
                     CatalogoMensajeria catalogo, MetricasConsumo metricas, ApplicationEventPublisher eventos) {
        super(CatalogoMensajeria.ALERTAS, 1, sqs, catalogo, metricas, eventos);
        this.motor = motor;
        this.notificaciones = notificaciones;
        this.mapper = mapper;
        this.eventos = eventos;
    }

    @Override
    protected void procesar(String cuerpo) throws Exception {
        AlertaPrecio alerta = mapper.readValue(cuerpo, AlertaPrecio.class);
        if (alerta == null || alerta.eventoId() == null || alerta.restricciones() == null) {
            throw new MensajeInvalidoException("Alerta sin eventoId o sin restricciones");
        }
        List<Evaluacion> coincidencias = motor.evaluar(alerta).stream().filter(Evaluacion::coincide).toList();
        if (coincidencias.isEmpty()) {
            log.info("Alerta {} sin ruta: ninguna regla activa coincide", alerta.eventoId());
        }
        boolean prueba = alerta.eventoId().startsWith("prueba-");
        int usuarios = 0;
        for (Evaluacion e : coincidencias) {
            NotificacionEvento evento = new NotificacionEvento(alerta.eventoId() + "|" + e.regla(), e.regla(),
                    e.restriccion(), alerta, prueba, Instant.now());
            usuarios += notificaciones.registrar(evento, e.canalDestino());
        }
        eventos.publishEvent(EventoSistema.de("ALERTA_PRECIO", Map.of(
                "producto", alerta.nombre(),
                "supermercado", alerta.supermercado(),
                "baja", alerta.bajaPorcentaje(),
                "reglas", coincidencias.size(),
                "usuariosNotificados", usuarios,
                "prueba", prueba)));
    }
}
