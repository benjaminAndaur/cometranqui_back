package cl.duoc.cometranqui.scraper.publicacion;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import cl.duoc.cometranqui.scraper.ScraperConfig;
import cl.duoc.cometranqui.scraper.modelo.LocalDTO;
import cl.duoc.cometranqui.scraper.modelo.OfertaDTO;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.BatchResultErrorEntry;
import software.amazon.awssdk.services.sqs.model.SendMessageBatchRequestEntry;
import software.amazon.awssdk.services.sqs.model.SendMessageBatchResponse;

/**
 * Publica lo scrapeado en SQS con {@code SendMessageBatch} (10 mensajes por llamada, el máximo de la API): una
 * ejecución típica envía miles de ofertas y en lotes son 10 veces menos llamadas.
 *
 * <ul>
 *   <li>Ofertas → {@code ct-ofertas-ingesta}. Locales → {@code ct-locales-ingesta}.</li>
 *   <li>Las entradas que SQS rechaza dentro de un lote se reintentan una vez; las que vuelven a fallar se cuentan
 *       como fallidas y quedan en el log (la próxima ejecución diaria las vuelve a publicar).</li>
 *   <li>Credenciales: el rol de la Lambda (LabRole). Ya no hay broker público ni usuario/contraseña propios.</li>
 * </ul>
 */
public class SqsPublicador implements Publicador {

    private static final Logger log = LoggerFactory.getLogger(SqsPublicador.class);
    private static final int TAMANO_LOTE = 10;

    private final SqsClient sqs;
    private final String urlOfertas;
    private final String urlLocales;
    private final ObjectMapper mapper = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private final List<String> loteOfertas = new ArrayList<>();
    private final List<String> loteLocales = new ArrayList<>();
    private final AtomicInteger fallidos = new AtomicInteger();
    private final AtomicInteger enviados = new AtomicInteger();

    public SqsPublicador(ScraperConfig config) {
        this(SqsClient.builder()
                .region(Region.of(config.region()))
                .httpClient(UrlConnectionHttpClient.create())
                .build(), config);
    }

    SqsPublicador(SqsClient sqs, ScraperConfig config) {
        this.sqs = sqs;
        this.urlOfertas = sqs.getQueueUrl(b -> b.queueName(config.colaOfertas())).queueUrl();
        this.urlLocales = sqs.getQueueUrl(b -> b.queueName(config.colaLocales())).queueUrl();
    }

    @Override
    public void publicar(OfertaDTO oferta) {
        agregar(loteOfertas, urlOfertas, json(oferta, oferta.clave()));
    }

    @Override
    public void publicar(LocalDTO local) {
        agregar(loteLocales, urlLocales, json(local, local.id()));
    }

    private void agregar(List<String> lote, String url, String cuerpo) {
        lote.add(cuerpo);
        if (lote.size() == TAMANO_LOTE) {
            enviar(url, lote);
        }
    }

    private void enviar(String url, List<String> lote) {
        if (lote.isEmpty()) {
            return;
        }
        List<SendMessageBatchRequestEntry> entradas = new ArrayList<>();
        for (int i = 0; i < lote.size(); i++) {
            entradas.add(SendMessageBatchRequestEntry.builder().id(String.valueOf(i)).messageBody(lote.get(i)).build());
        }
        lote.clear();
        try {
            List<SendMessageBatchRequestEntry> rechazadas = enviarLote(url, entradas);
            if (!rechazadas.isEmpty()) {
                rechazadas = enviarLote(url, rechazadas);
            }
            fallidos.addAndGet(rechazadas.size());
        } catch (SdkException e) {
            fallidos.addAndGet(entradas.size());
            log.error("No se pudo enviar un lote de {} mensajes a {}: {}", entradas.size(), url, e.getMessage());
        }
    }

    private List<SendMessageBatchRequestEntry> enviarLote(String url, List<SendMessageBatchRequestEntry> entradas) {
        SendMessageBatchResponse r = sqs.sendMessageBatch(b -> b.queueUrl(url).entries(entradas));
        enviados.addAndGet(r.successful().size());
        List<SendMessageBatchRequestEntry> rechazadas = new ArrayList<>();
        for (BatchResultErrorEntry error : r.failed()) {
            log.warn("SQS rechazó el mensaje {} ({}): {}", error.id(), error.code(), error.message());
            entradas.stream().filter(e -> e.id().equals(error.id())).findFirst().ifPresent(rechazadas::add);
        }
        return rechazadas;
    }

    private String json(Object valor, String descripcion) {
        try {
            return mapper.writeValueAsString(valor);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("No se pudo serializar " + descripcion, e);
        }
    }

    @Override
    public int flush() {
        enviar(urlOfertas, loteOfertas);
        enviar(urlLocales, loteLocales);
        log.info("Publicados en SQS: {} mensajes ({} fallidos)", enviados.get(), fallidos.get());
        return fallidos.get();
    }

    @Override
    public void close() {
        sqs.close();
    }
}
