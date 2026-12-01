package cl.duoc.cometranqui.mensajeria.sqs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Map;
import java.util.function.Consumer;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;

import cl.duoc.cometranqui.eventos.EventoSistema;
import cl.duoc.cometranqui.mensajeria.MensajeInvalidoException;
import cl.duoc.cometranqui.mensajeria.config.CatalogoMensajeria;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.ChangeMessageVisibilityRequest;
import software.amazon.awssdk.services.sqs.model.DeleteMessageRequest;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.MessageSystemAttributeName;
import software.amazon.awssdk.services.sqs.model.SendMessageRequest;

/** Estrategia de errores proporcional: éxito → borrar; definitiva → DLQ inmediata; transitoria → backoff. */
@SuppressWarnings("unchecked")
class PollerSqsTest {

    private static final String URL = "https://sqs/ct-ofertas-ingesta";
    private static final String DLQ = "https://sqs/ct-ofertas-ingesta-dlq";

    private SqsClient sqs;
    private CatalogoMensajeria catalogo;
    private MetricasConsumo metricas;
    private ApplicationEventPublisher eventos;

    @BeforeEach
    void preparar() {
        sqs = mock(SqsClient.class);
        catalogo = mock(CatalogoMensajeria.class);
        metricas = new MetricasConsumo();
        eventos = mock(ApplicationEventPublisher.class);
        when(catalogo.nombre("ofertas")).thenReturn("ct-ofertas-ingesta");
        when(catalogo.urlDlq("ofertas")).thenReturn(DLQ);
        when(catalogo.maxRecepciones()).thenReturn(3);
    }

    private PollerSqs poller(Exception falla) {
        return new PollerSqs("ofertas", 1, sqs, catalogo, metricas, eventos) {
            @Override
            protected void procesar(String cuerpo) throws Exception {
                if (falla != null) {
                    throw falla;
                }
            }
        };
    }

    private static Message mensaje(int recepcion) {
        return Message.builder().messageId("m-1").receiptHandle("rh-1").body("{\"sku\":\"1\"}")
                .attributes(Map.of(MessageSystemAttributeName.APPROXIMATE_RECEIVE_COUNT, String.valueOf(recepcion),
                        MessageSystemAttributeName.SENT_TIMESTAMP, String.valueOf(System.currentTimeMillis() - 1500)))
                .build();
    }

    @Test
    void exitoBorraElMensajeYMideLaLatencia() {
        poller(null).manejar(URL, mensaje(1));

        verify(sqs).deleteMessage(any(Consumer.class));
        verify(sqs, never()).sendMessage(any(Consumer.class));
        MetricasConsumo.Vista v = metricas.vistas().get("ct-ofertas-ingesta");
        assertThat(v.procesados()).isEqualTo(1);
        assertThat(v.ultimaLatenciaMs()).isGreaterThanOrEqualTo(1500);
    }

    @Test
    void fallaDefinitivaVaDirectoALaDlqConElMotivo() {
        poller(new MensajeInvalidoException("precioOferta debe ser menor que precioNormal")).manejar(URL, mensaje(1));

        ArgumentCaptor<Consumer<SendMessageRequest.Builder>> envio = ArgumentCaptor.forClass(Consumer.class);
        verify(sqs).sendMessage(envio.capture());
        SendMessageRequest.Builder b = SendMessageRequest.builder();
        envio.getValue().accept(b);
        SendMessageRequest req = b.build();
        assertThat(req.queueUrl()).isEqualTo(DLQ);
        assertThat(req.messageAttributes().get("tipoFalla").stringValue()).isEqualTo("DEFINITIVA");
        assertThat(req.messageAttributes().get("error").stringValue()).contains("precioOferta");

        ArgumentCaptor<Consumer<DeleteMessageRequest.Builder>> borrado = ArgumentCaptor.forClass(Consumer.class);
        verify(sqs).deleteMessage(borrado.capture());
        DeleteMessageRequest.Builder d = DeleteMessageRequest.builder();
        borrado.getValue().accept(d);
        assertThat(d.build().queueUrl()).isEqualTo(URL);

        assertThat(metricas.vistas().get("ct-ofertas-ingesta").enviadosDlq()).isEqualTo(1);
        verify(eventos).publishEvent(any(EventoSistema.class));
    }

    @Test
    void fallaTransitoriaNoBorraYAplicaBackoffExponencial() {
        poller(new IllegalStateException("base de datos caída")).manejar(URL, mensaje(2));

        verify(sqs, never()).deleteMessage(any(Consumer.class));
        verify(sqs, never()).sendMessage(any(Consumer.class));
        ArgumentCaptor<Consumer<ChangeMessageVisibilityRequest.Builder>> cambio = ArgumentCaptor.forClass(Consumer.class);
        verify(sqs).changeMessageVisibility(cambio.capture());
        ChangeMessageVisibilityRequest.Builder b = ChangeMessageVisibilityRequest.builder();
        cambio.getValue().accept(b);
        assertThat(b.build().visibilityTimeout()).isEqualTo(4);
        assertThat(metricas.vistas().get("ct-ofertas-ingesta").reintentos()).isEqualTo(1);
    }
}
