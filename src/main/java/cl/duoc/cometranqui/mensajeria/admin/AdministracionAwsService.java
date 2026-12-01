package cl.duoc.cometranqui.mensajeria.admin;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import cl.duoc.cometranqui.mensajeria.admin.ErroresAdmin.RecursoEnConflicto;
import cl.duoc.cometranqui.mensajeria.admin.ErroresAdmin.RecursoNoEncontrado;
import cl.duoc.cometranqui.mensajeria.admin.ErroresAdmin.ServicioAwsNoDisponible;
import cl.duoc.cometranqui.mensajeria.admin.ErroresAdmin.SolicitudInvalida;
import cl.duoc.cometranqui.mensajeria.admin.Solicitudes.SolicitudCambioCola;
import cl.duoc.cometranqui.mensajeria.admin.Solicitudes.SolicitudCambioStream;
import cl.duoc.cometranqui.mensajeria.admin.Solicitudes.SolicitudCola;
import cl.duoc.cometranqui.mensajeria.admin.Solicitudes.SolicitudStream;
import cl.duoc.cometranqui.mensajeria.config.CatalogoMensajeria;
import cl.duoc.cometranqui.mensajeria.sqs.MetricasConsumo;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.kinesis.KinesisClient;
import software.amazon.awssdk.services.kinesis.model.ResourceInUseException;
import software.amazon.awssdk.services.kinesis.model.ScalingType;
import software.amazon.awssdk.services.kinesis.model.StreamDescriptionSummary;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.PurgeQueueInProgressException;
import software.amazon.awssdk.services.sqs.model.QueueAttributeName;
import software.amazon.awssdk.services.sqs.model.QueueDoesNotExistException;
import software.amazon.awssdk.services.sqs.model.QueueNameExistsException;

/**
 * Microservicio administrador de la mensajería AWS: mantiene colas SQS (crear con DLQ y redrive, modificar
 * atributos, purgar, eliminar) y streams de Kinesis (crear, cambiar shards y retención, eliminar). Los recursos del
 * catálogo están protegidos contra eliminación porque la aplicación depende de ellos.
 */
@Service
public class AdministracionAwsService {

    private static final Logger log = LoggerFactory.getLogger(AdministracionAwsService.class);
    private static final String PREFIJO = "ct-";

    public record ColaVista(String nombre, String url, String descripcion, boolean esDlq, boolean protegida,
                            long visibles, long enVuelo, long retrasados, int visibilityTimeout, int retencionHoras,
                            int esperaRecepcion, String dlq, Integer maxRecepciones, MetricasConsumo.Vista consumo) {
    }

    public record StreamVista(String nombre, String estado, String modo, int shardsAbiertos, int retencionHoras,
                              boolean protegido, String arn) {
    }

    private final SqsClient sqs;
    private final KinesisClient kinesis;
    private final CatalogoMensajeria catalogo;
    private final MetricasConsumo metricas;
    private final ObjectMapper mapper;
    private final String streamActividad;

    public AdministracionAwsService(SqsClient sqs, KinesisClient kinesis, CatalogoMensajeria catalogo,
                                    MetricasConsumo metricas, ObjectMapper mapper,
                                    @Value("${app.streaming.stream}") String streamActividad) {
        this.sqs = sqs;
        this.kinesis = kinesis;
        this.catalogo = catalogo;
        this.metricas = metricas;
        this.mapper = mapper;
        this.streamActividad = streamActividad;
    }

    // ── Colas SQS ─────────────────────────────────────────────────────────────

    public List<ColaVista> listarColas() {
        List<String> urls = aws("listar las colas", () -> sqs.listQueues(b -> b.queueNamePrefix(PREFIJO)).queueUrls());
        List<ColaVista> colas = new ArrayList<>();
        for (String url : urls) {
            try {
                colas.add(vista(url));
            } catch (QueueDoesNotExistException e) {
                // Recién eliminada: ListQueues tarda unos segundos en reflejarlo
            }
        }
        colas.sort(Comparator.comparing((ColaVista c) -> c.nombre().replace(CatalogoMensajeria.SUFIJO_DLQ, ""))
                .thenComparing(ColaVista::esDlq));
        return colas;
    }

    public ColaVista cola(String nombre) {
        return vista(urlExistente(nombre));
    }

    public ColaVista crearCola(SolicitudCola s) {
        if (s.nombre().endsWith(CatalogoMensajeria.SUFIJO_DLQ)) {
            throw new SolicitudInvalida("nombre", "Las DLQ se crean solas al marcar «con DLQ»");
        }
        Map<QueueAttributeName, String> atributos = new HashMap<>();
        atributos.put(QueueAttributeName.VISIBILITY_TIMEOUT, String.valueOf(s.visibilityTimeout() == null ? 60 : s.visibilityTimeout()));
        atributos.put(QueueAttributeName.MESSAGE_RETENTION_PERIOD,
                String.valueOf((s.retencionHoras() == null ? 96 : s.retencionHoras()) * 3600));
        atributos.put(QueueAttributeName.RECEIVE_MESSAGE_WAIT_TIME_SECONDS, "20");
        try {
            if (Boolean.TRUE.equals(s.conDlq())) {
                String dlqUrl = sqs.createQueue(b -> b.queueName(s.nombre() + CatalogoMensajeria.SUFIJO_DLQ)
                        .attributes(Map.of(QueueAttributeName.MESSAGE_RETENTION_PERIOD, String.valueOf(14 * 24 * 3600))))
                        .queueUrl();
                atributos.put(QueueAttributeName.REDRIVE_POLICY,
                        redrive(arn(dlqUrl), s.maxRecepciones() == null ? 3 : s.maxRecepciones()));
            }
            String url = sqs.createQueue(b -> b.queueName(s.nombre()).attributes(atributos)).queueUrl();
            log.info("Cola creada: {} (DLQ: {})", s.nombre(), Boolean.TRUE.equals(s.conDlq()));
            return vista(url);
        } catch (QueueNameExistsException e) {
            throw new RecursoEnConflicto("Ya existe la cola " + s.nombre() + " con otros atributos");
        } catch (SdkException e) {
            throw new ServicioAwsNoDisponible("No se pudo crear la cola: " + e.getMessage(), e);
        }
    }

    public ColaVista modificarCola(String nombre, SolicitudCambioCola s) {
        String url = urlExistente(nombre);
        Map<QueueAttributeName, String> atributos = new HashMap<>();
        if (s.visibilityTimeout() != null) {
            atributos.put(QueueAttributeName.VISIBILITY_TIMEOUT, String.valueOf(s.visibilityTimeout()));
        }
        if (s.retencionHoras() != null) {
            atributos.put(QueueAttributeName.MESSAGE_RETENTION_PERIOD, String.valueOf(s.retencionHoras() * 3600));
        }
        if (s.maxRecepciones() != null) {
            String dlq = dlqActual(url);
            if (dlq == null) {
                throw new SolicitudInvalida("maxRecepciones", "La cola no tiene DLQ asociada");
            }
            atributos.put(QueueAttributeName.REDRIVE_POLICY, redrive(dlq, s.maxRecepciones()));
        }
        if (atributos.isEmpty()) {
            throw new SolicitudInvalida("visibilityTimeout", "Indica al menos un atributo a modificar");
        }
        aws("modificar la cola", () -> sqs.setQueueAttributes(b -> b.queueUrl(url).attributes(atributos)));
        log.info("Cola {} modificada: {}", nombre, atributos.keySet());
        return vista(url);
    }

    public void eliminarCola(String nombre) {
        if (catalogo.colasProtegidas().contains(nombre)) {
            throw new RecursoEnConflicto("La cola " + nombre + " es parte del catálogo de la aplicación y no se puede eliminar");
        }
        String url = urlExistente(nombre);
        String dlqArn = dlqActual(url);
        aws("eliminar la cola", () -> sqs.deleteQueue(b -> b.queueUrl(url)));
        catalogo.olvidarUrl(nombre);
        if (dlqArn != null && dlqArn.endsWith(":" + nombre + CatalogoMensajeria.SUFIJO_DLQ)) {
            String dlqNombre = nombre + CatalogoMensajeria.SUFIJO_DLQ;
            aws("eliminar la DLQ", () -> sqs.deleteQueue(b -> b.queueUrl(urlExistente(dlqNombre))));
            catalogo.olvidarUrl(dlqNombre);
        }
        log.info("Cola eliminada: {}", nombre);
    }

    public void purgarCola(String nombre) {
        String url = urlExistente(nombre);
        try {
            sqs.purgeQueue(b -> b.queueUrl(url));
        } catch (PurgeQueueInProgressException e) {
            throw new RecursoEnConflicto("SQS permite purgar una cola cada 60 s; espera e intenta de nuevo");
        } catch (SdkException e) {
            throw new ServicioAwsNoDisponible("No se pudo purgar: " + e.getMessage(), e);
        }
        log.info("Cola purgada: {}", nombre);
    }

    /** Envía un mensaje tal cual (sirve para demostrar que uno inválido termina en la DLQ). */
    public String enviarMensaje(String nombre, String cuerpo) {
        String url = urlExistente(nombre);
        return aws("enviar el mensaje", () -> sqs.sendMessage(b -> b.queueUrl(url).messageBody(cuerpo)).messageId());
    }

    // ── Streams Kinesis ───────────────────────────────────────────────────────

    public List<StreamVista> listarStreams() {
        List<String> nombres = aws("listar los streams", () -> kinesis.listStreams(b -> b.limit(100)).streamNames());
        return nombres.stream().filter(n -> n.startsWith(PREFIJO)).map(this::stream).toList();
    }

    public StreamVista stream(String nombre) {
        try {
            StreamDescriptionSummary d = kinesis.describeStreamSummary(b -> b.streamName(nombre)).streamDescriptionSummary();
            return new StreamVista(d.streamName(), d.streamStatusAsString(),
                    d.streamModeDetails() == null ? "PROVISIONED" : d.streamModeDetails().streamModeAsString(),
                    d.openShardCount() == null ? 0 : d.openShardCount(),
                    d.retentionPeriodHours() == null ? 24 : d.retentionPeriodHours(),
                    nombre.equals(streamActividad), d.streamARN());
        } catch (software.amazon.awssdk.services.kinesis.model.ResourceNotFoundException e) {
            throw new RecursoNoEncontrado("No existe el stream " + nombre);
        } catch (SdkException e) {
            throw new ServicioAwsNoDisponible("No se pudo describir el stream: " + e.getMessage(), e);
        }
    }

    public StreamVista crearStream(SolicitudStream s) {
        try {
            kinesis.createStream(b -> b.streamName(s.nombre()).shardCount(s.shards()));
        } catch (ResourceInUseException e) {
            throw new RecursoEnConflicto("Ya existe el stream " + s.nombre());
        } catch (SdkException e) {
            throw new ServicioAwsNoDisponible("No se pudo crear el stream: " + e.getMessage(), e);
        }
        log.info("Stream creado: {} con {} shards", s.nombre(), s.shards());
        return stream(s.nombre());
    }

    /**
     * Resharding uniforme y/o cambio de retención. Kinesis solo admite una operación a la vez por stream (estado
     * UPDATING), por eso se informa 409 si ya hay una en curso.
     */
    public StreamVista modificarStream(String nombre, SolicitudCambioStream s) {
        StreamVista actual = stream(nombre);
        if (s.shards() == null && s.retencionHoras() == null) {
            throw new SolicitudInvalida("shards", "Indica shards o retención");
        }
        try {
            if (s.shards() != null && s.shards() != actual.shardsAbiertos()) {
                kinesis.updateShardCount(b -> b.streamName(nombre).targetShardCount(s.shards())
                        .scalingType(ScalingType.UNIFORM_SCALING));
            } else if (s.retencionHoras() != null && s.retencionHoras() > actual.retencionHoras()) {
                kinesis.increaseStreamRetentionPeriod(b -> b.streamName(nombre).retentionPeriodHours(s.retencionHoras()));
            } else if (s.retencionHoras() != null && s.retencionHoras() < actual.retencionHoras()) {
                kinesis.decreaseStreamRetentionPeriod(b -> b.streamName(nombre).retentionPeriodHours(s.retencionHoras()));
            }
        } catch (ResourceInUseException e) {
            throw new RecursoEnConflicto("El stream está ocupado (UPDATING); espera a que vuelva a ACTIVE");
        } catch (software.amazon.awssdk.services.kinesis.model.LimitExceededException e) {
            throw new RecursoEnConflicto("Límite de Kinesis: " + e.getMessage());
        } catch (SdkException e) {
            throw new ServicioAwsNoDisponible("No se pudo modificar el stream: " + e.getMessage(), e);
        }
        log.info("Stream {} modificado: shards={}, retención={}", nombre, s.shards(), s.retencionHoras());
        return stream(nombre);
    }

    public void eliminarStream(String nombre) {
        if (nombre.equals(streamActividad)) {
            throw new RecursoEnConflicto("El stream " + nombre + " alimenta el dashboard y no se puede eliminar");
        }
        stream(nombre);
        aws("eliminar el stream", () -> kinesis.deleteStream(b -> b.streamName(nombre)));
        log.info("Stream eliminado: {}", nombre);
    }

    // ── Apoyo ─────────────────────────────────────────────────────────────────

    String urlExistente(String nombre) {
        try {
            return catalogo.urlDeNombre(nombre);
        } catch (QueueDoesNotExistException e) {
            throw new RecursoNoEncontrado("No existe la cola " + nombre);
        } catch (SdkException e) {
            throw new ServicioAwsNoDisponible("No se pudo consultar la cola: " + e.getMessage(), e);
        }
    }

    String arn(String url) {
        return sqs.getQueueAttributes(b -> b.queueUrl(url).attributeNames(QueueAttributeName.QUEUE_ARN))
                .attributes().get(QueueAttributeName.QUEUE_ARN);
    }

    private String dlqActual(String url) {
        String politica = sqs.getQueueAttributes(b -> b.queueUrl(url).attributeNames(QueueAttributeName.REDRIVE_POLICY))
                .attributes().get(QueueAttributeName.REDRIVE_POLICY);
        return leerRedrive(politica, "deadLetterTargetArn");
    }

    private ColaVista vista(String url) {
        Map<QueueAttributeName, String> a = aws("leer la cola",
                () -> sqs.getQueueAttributes(b -> b.queueUrl(url).attributeNames(QueueAttributeName.ALL)).attributes());
        String nombre = url.substring(url.lastIndexOf('/') + 1);
        String politica = a.get(QueueAttributeName.REDRIVE_POLICY);
        String dlqArn = leerRedrive(politica, "deadLetterTargetArn");
        String max = leerRedrive(politica, "maxReceiveCount");
        return new ColaVista(nombre, url, catalogo.descripcionDe(nombre),
                nombre.endsWith(CatalogoMensajeria.SUFIJO_DLQ), catalogo.colasProtegidas().contains(nombre),
                num(a.get(QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES)),
                num(a.get(QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES_NOT_VISIBLE)),
                num(a.get(QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES_DELAYED)),
                (int) num(a.get(QueueAttributeName.VISIBILITY_TIMEOUT)),
                (int) (num(a.get(QueueAttributeName.MESSAGE_RETENTION_PERIOD)) / 3600),
                (int) num(a.get(QueueAttributeName.RECEIVE_MESSAGE_WAIT_TIME_SECONDS)),
                dlqArn == null ? null : dlqArn.substring(dlqArn.lastIndexOf(':') + 1),
                max == null ? null : Integer.valueOf(max),
                metricas.vistas().get(nombre));
    }

    private String redrive(String dlqArn, int maxRecepciones) {
        return "{\"deadLetterTargetArn\":\"" + dlqArn + "\",\"maxReceiveCount\":\"" + maxRecepciones + "\"}";
    }

    private String leerRedrive(String politica, String campo) {
        if (politica == null || politica.isBlank()) {
            return null;
        }
        try {
            JsonNode n = mapper.readTree(politica).get(campo);
            return n == null ? null : n.asText();
        } catch (Exception e) {
            return null;
        }
    }

    private static long num(String v) {
        try {
            return v == null ? 0 : Long.parseLong(v);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static <T> T aws(String accion, Supplier<T> llamada) {
        try {
            return llamada.get();
        } catch (QueueDoesNotExistException e) {
            throw new RecursoNoEncontrado("La cola no existe");
        } catch (SdkException e) {
            throw new ServicioAwsNoDisponible("No se pudo " + accion + ": " + e.getMessage(), e);
        }
    }
}
