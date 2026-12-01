package cl.duoc.cometranqui.mensajeria.admin;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import cl.duoc.cometranqui.mensajeria.admin.ErroresAdmin.RecursoNoEncontrado;
import cl.duoc.cometranqui.mensajeria.admin.ErroresAdmin.ServicioAwsNoDisponible;
import cl.duoc.cometranqui.mensajeria.admin.ErroresAdmin.SolicitudInvalida;
import cl.duoc.cometranqui.mensajeria.config.CatalogoMensajeria;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.MessageSystemAttributeName;

/**
 * Revisión de las DLQ: ver los mensajes muertos con su motivo, reprocesarlos (uno o todos con el redrive nativo de
 * SQS, {@code StartMessageMoveTask}) o descartarlos.
 *
 * <p>SQS no permite «mirar» sin recibir: para listar se reciben con visibilidad 0, así que el mensaje sigue disponible
 * y solo aumenta su contador de recepciones (en una DLQ eso no tiene efecto).
 */
@Service
public class DlqService {

    private static final Logger log = LoggerFactory.getLogger(DlqService.class);

    public record MensajeDlq(String id, String cuerpo, String error, String colaOrigen, String tipoFalla,
                             int recepciones, String enviadoEn) {
    }

    private final SqsClient sqs;
    private final AdministracionAwsService admin;

    public DlqService(SqsClient sqs, AdministracionAwsService admin) {
        this.sqs = sqs;
        this.admin = admin;
    }

    public List<MensajeDlq> listar(String dlq, int maximo) {
        validarDlq(dlq);
        String url = admin.urlExistente(dlq);
        Map<String, MensajeDlq> vistos = new LinkedHashMap<>();
        try {
            for (int intento = 0; intento < 3 && vistos.size() < maximo; intento++) {
                List<Message> lote = recibir(url, 0);
                if (lote.isEmpty()) {
                    break;
                }
                lote.forEach(m -> vistos.putIfAbsent(m.messageId(), vista(m)));
            }
        } catch (SdkException e) {
            throw new ServicioAwsNoDisponible("No se pudo leer la DLQ: " + e.getMessage(), e);
        }
        return new ArrayList<>(vistos.values()).subList(0, Math.min(maximo, vistos.size()));
    }

    /** Devuelve un mensaje a su cola de origen y lo borra de la DLQ. */
    public void reprocesar(String dlq, String id) {
        validarDlq(dlq);
        String url = admin.urlExistente(dlq);
        Message m = buscar(url, id).orElseThrow(() -> new RecursoNoEncontrado("El mensaje " + id + " ya no está en " + dlq));
        String origen = dlq.substring(0, dlq.length() - CatalogoMensajeria.SUFIJO_DLQ.length());
        String urlOrigen = admin.urlExistente(origen);
        try {
            sqs.sendMessage(b -> b.queueUrl(urlOrigen).messageBody(m.body()));
            sqs.deleteMessage(b -> b.queueUrl(url).receiptHandle(m.receiptHandle()));
        } catch (SdkException e) {
            throw new ServicioAwsNoDisponible("No se pudo reprocesar: " + e.getMessage(), e);
        }
        log.info("Mensaje {} reenviado de {} a {}", id, dlq, origen);
    }

    public void descartar(String dlq, String id) {
        validarDlq(dlq);
        String url = admin.urlExistente(dlq);
        Message m = buscar(url, id).orElseThrow(() -> new RecursoNoEncontrado("El mensaje " + id + " ya no está en " + dlq));
        try {
            sqs.deleteMessage(b -> b.queueUrl(url).receiptHandle(m.receiptHandle()));
        } catch (SdkException e) {
            throw new ServicioAwsNoDisponible("No se pudo descartar: " + e.getMessage(), e);
        }
        log.info("Mensaje {} descartado de {}", id, dlq);
    }

    /** Redrive nativo: SQS mueve todos los mensajes de la DLQ a su cola de origen. */
    public String redriveTodo(String dlq) {
        validarDlq(dlq);
        String arn = admin.arn(admin.urlExistente(dlq));
        try {
            String tarea = sqs.startMessageMoveTask(b -> b.sourceArn(arn)).taskHandle();
            log.info("Redrive iniciado en {} (tarea {})", dlq, tarea);
            return tarea;
        } catch (SdkException e) {
            throw new ServicioAwsNoDisponible("No se pudo iniciar el redrive: " + e.getMessage(), e);
        }
    }

    private Optional<Message> buscar(String url, String id) {
        try {
            for (int intento = 0; intento < 5; intento++) {
                List<Message> lote = recibir(url, 5);
                Optional<Message> encontrado = lote.stream().filter(m -> m.messageId().equals(id)).findFirst();
                // Los demás vuelven a quedar visibles de inmediato
                for (Message otro : lote) {
                    if (!otro.messageId().equals(id)) {
                        sqs.changeMessageVisibility(b -> b.queueUrl(url).receiptHandle(otro.receiptHandle()).visibilityTimeout(0));
                    }
                }
                if (encontrado.isPresent()) {
                    return encontrado;
                }
                if (lote.isEmpty()) {
                    break;
                }
            }
            return Optional.empty();
        } catch (SdkException e) {
            throw new ServicioAwsNoDisponible("No se pudo leer la DLQ: " + e.getMessage(), e);
        }
    }

    private List<Message> recibir(String url, int visibilidad) {
        return sqs.receiveMessage(b -> b.queueUrl(url).maxNumberOfMessages(10).waitTimeSeconds(1)
                .visibilityTimeout(visibilidad)
                .messageAttributeNames("All")
                .messageSystemAttributeNames(MessageSystemAttributeName.APPROXIMATE_RECEIVE_COUNT,
                        MessageSystemAttributeName.SENT_TIMESTAMP)).messages();
    }

    private static MensajeDlq vista(Message m) {
        String enviado = m.attributes().get(MessageSystemAttributeName.SENT_TIMESTAMP);
        return new MensajeDlq(m.messageId(), m.body(),
                atributo(m, "error", "Reintentos agotados (redrive de SQS)"),
                atributo(m, "colaOrigen", null),
                atributo(m, "tipoFalla", "TRANSITORIA"),
                Integer.parseInt(m.attributes().getOrDefault(MessageSystemAttributeName.APPROXIMATE_RECEIVE_COUNT, "0")),
                enviado == null ? null : Instant.ofEpochMilli(Long.parseLong(enviado)).toString());
    }

    private static String atributo(Message m, String nombre, String porDefecto) {
        var v = m.messageAttributes().get(nombre);
        return v == null ? porDefecto : v.stringValue();
    }

    private static void validarDlq(String nombre) {
        if (!nombre.endsWith(CatalogoMensajeria.SUFIJO_DLQ)) {
            throw new SolicitudInvalida("cola", "Solo se revisan colas DLQ (terminan en " + CatalogoMensajeria.SUFIJO_DLQ + ")");
        }
    }
}
