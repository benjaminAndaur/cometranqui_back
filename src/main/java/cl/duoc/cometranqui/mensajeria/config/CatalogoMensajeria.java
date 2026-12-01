package cl.duoc.cometranqui.mensajeria.config;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

import software.amazon.awssdk.services.sqs.SqsClient;

/**
 * Acceso único a los nombres y URLs de las colas: ningún nombre de cola queda escrito a mano en el código.
 * Las URLs se resuelven una vez con {@code GetQueueUrl} y quedan en memoria.
 */
@Component("catalogo")
@EnableConfigurationProperties(MensajeriaProperties.class)
public class CatalogoMensajeria {

    public static final String SUFIJO_DLQ = "-dlq";

    public static final String OFERTAS = "ofertas";
    public static final String LOCALES = "locales";
    public static final String ALERTAS = "alertas";
    public static final String ALERTAS_ADMIN = "alertas-admin";

    private final MensajeriaProperties propiedades;
    private final SqsClient sqs;
    private final Map<String, String> urls = new ConcurrentHashMap<>();

    public CatalogoMensajeria(MensajeriaProperties propiedades, SqsClient sqs) {
        this.propiedades = propiedades;
        this.sqs = sqs;
        for (String clave : List.of(OFERTAS, LOCALES, ALERTAS, ALERTAS_ADMIN)) {
            if (!propiedades.colas().containsKey(clave)) {
                throw new IllegalStateException("Falta la cola '" + clave + "' en app.mensajeria.colas");
            }
        }
    }

    public boolean consumidoresActivos() {
        return propiedades.consumidoresActivos();
    }

    public int maxRecepciones() {
        return propiedades.maxRecepciones();
    }

    public Map<String, MensajeriaProperties.Cola> colas() {
        return propiedades.colas();
    }

    public String nombre(String clave) {
        MensajeriaProperties.Cola c = propiedades.colas().get(clave);
        if (c == null) {
            throw new IllegalArgumentException("Cola no declarada en el catálogo: " + clave);
        }
        return c.nombre();
    }

    public String nombreDlq(String clave) {
        return nombre(clave) + SUFIJO_DLQ;
    }

    public String url(String clave) {
        return urlDeNombre(nombre(clave));
    }

    public String urlDlq(String clave) {
        return urlDeNombre(nombreDlq(clave));
    }

    public String urlDeNombre(String nombreCola) {
        return urls.computeIfAbsent(nombreCola, n -> sqs.getQueueUrl(b -> b.queueName(n)).queueUrl());
    }

    public void olvidarUrl(String nombreCola) {
        urls.remove(nombreCola);
    }

    /** Colas de las que depende la aplicación (y sus DLQ): no se pueden eliminar desde la administración. */
    public Set<String> colasProtegidas() {
        return propiedades.colas().values().stream()
                .flatMap(c -> Stream.of(c.nombre(), c.nombre() + SUFIJO_DLQ))
                .collect(Collectors.toSet());
    }

    /** Descripción de una cola del catálogo (o de su DLQ), si la tiene. */
    public String descripcionDe(String nombreCola) {
        for (MensajeriaProperties.Cola c : propiedades.colas().values()) {
            if (c.nombre().equals(nombreCola)) {
                return c.descripcion();
            }
            if ((c.nombre() + SUFIJO_DLQ).equals(nombreCola)) {
                return "DLQ de " + c.nombre() + ": mensajes inválidos o que fallaron " + maxRecepciones() + " veces";
            }
        }
        return null;
    }
}
