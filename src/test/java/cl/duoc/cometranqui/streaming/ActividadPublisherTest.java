package cl.duoc.cometranqui.streaming;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Map;
import java.util.function.Consumer;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import software.amazon.awssdk.services.kinesis.KinesisClient;
import software.amazon.awssdk.services.kinesis.model.KinesisException;
import software.amazon.awssdk.services.kinesis.model.PutRecordsRequest;
import software.amazon.awssdk.services.kinesis.model.PutRecordsResponse;
import software.amazon.awssdk.services.kinesis.model.PutRecordsResultEntry;

@SuppressWarnings("unchecked")
class ActividadPublisherTest {

    private KinesisClient kinesis;
    private ActividadPublisher publisher;

    @BeforeEach
    void preparar() {
        kinesis = mock(KinesisClient.class);
        publisher = new ActividadPublisher(kinesis, new ObjectMapper().registerModule(new JavaTimeModule()),
                new StreamingProperties("ct-actividad", true, false, 300, 7));
    }

    private static EventoActividad evento(String usuario, String sesion) {
        return new EventoActividad("e-" + usuario + sesion, "BUSQUEDA", usuario, sesion, 2, "SIN_GLUTEN",
                "Ñuñoa", Map.of(), Instant.now());
    }

    @Test
    void enviaEnLotesConElUsuarioComoClaveDeParticion() {
        when(kinesis.putRecords(any(Consumer.class))).thenReturn(PutRecordsResponse.builder().failedRecordCount(0)
                .records(PutRecordsResultEntry.builder().sequenceNumber("1").shardId("shardId-0").build(),
                        PutRecordsResultEntry.builder().sequenceNumber("2").shardId("shardId-1").build())
                .build());
        publisher.publicar(evento("sub-123", "s1"));
        publisher.publicar(evento(EventoActividad.ANONIMO, "pestana-9"));

        publisher.enviar();

        ArgumentCaptor<Consumer<PutRecordsRequest.Builder>> captor = ArgumentCaptor.forClass(Consumer.class);
        verify(kinesis).putRecords(captor.capture());
        PutRecordsRequest.Builder b = PutRecordsRequest.builder();
        captor.getValue().accept(b);
        PutRecordsRequest req = b.build();
        assertThat(req.streamName()).isEqualTo("ct-actividad");
        assertThat(req.records()).extracting(r -> r.partitionKey()).containsExactly("sub-123", "pestana-9");
        assertThat(publisher.estado().enviados()).isEqualTo(2);
        assertThat(publisher.estado().pendientes()).isZero();
    }

    @Test
    void losRegistrosRechazadosVuelvenAlBuffer() {
        when(kinesis.putRecords(any(Consumer.class))).thenReturn(PutRecordsResponse.builder().failedRecordCount(1)
                .records(PutRecordsResultEntry.builder().sequenceNumber("1").shardId("shardId-0").build(),
                        PutRecordsResultEntry.builder().errorCode("ProvisionedThroughputExceededException").build())
                .build());
        publisher.publicar(evento("a", "1"));
        publisher.publicar(evento("b", "2"));

        publisher.enviar();

        assertThat(publisher.estado().enviados()).isEqualTo(1);
        assertThat(publisher.estado().rechazados()).isEqualTo(1);
        assertThat(publisher.estado().pendientes()).isEqualTo(1);
    }

    @Test
    void siKinesisNoRespondeNadaSePierde() {
        when(kinesis.putRecords(any(Consumer.class))).thenThrow(KinesisException.builder().message("sin red").build());
        publisher.publicar(evento("a", "1"));

        publisher.enviar();

        assertThat(publisher.estado().pendientes()).isEqualTo(1);
        assertThat(publisher.estado().ultimoError()).contains("sin red");
    }

    @Test
    void desactivadoNoEncolaNiLlamaAKinesis() {
        ActividadPublisher apagado = new ActividadPublisher(kinesis, new ObjectMapper(),
                new StreamingProperties("ct-actividad", false, false, 300, 7));
        apagado.publicar(evento("a", "1"));
        apagado.enviar();
        verify(kinesis, never()).putRecords(any(Consumer.class));
        verify(kinesis, times(0)).putRecords(any(PutRecordsRequest.class));
    }
}
