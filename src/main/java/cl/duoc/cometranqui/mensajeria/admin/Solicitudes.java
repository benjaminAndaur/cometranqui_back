package cl.duoc.cometranqui.mensajeria.admin;

import java.util.List;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Cuerpos de las solicitudes de administración. Primera capa de validación (formato y rangos, Bean Validation);
 * las reglas que dependen del estado (duplicados, protegidos, en uso) las valida cada servicio.
 */
public final class Solicitudes {

    private Solicitudes() {
    }

    /** Nombres de colas y streams del proyecto: prefijo {@code ct-}, minúsculas, números y guiones. */
    public static final String FORMATO_RECURSO = "^ct-[a-z0-9]+(-[a-z0-9]+)*$";
    public static final String FORMATO_CANAL = "^notificaciones\\.[a-z0-9]+(-[a-z0-9]+)*$";
    public static final String FORMATO_REGLA = "^[a-z0-9]+(-[a-z0-9]+)*$";

    /** Crear una cola SQS, opcionalmente con su DLQ y política de redrive. */
    public record SolicitudCola(
            @NotBlank(message = "El nombre es obligatorio")
            @Size(max = 76, message = "Máximo 76 caracteres")
            @Pattern(regexp = FORMATO_RECURSO, message = "Debe empezar con ct- y usar minúsculas, números y guiones")
            String nombre,
            @Min(value = 0, message = "Entre 0 y 43200 segundos") @Max(value = 43200, message = "Entre 0 y 43200 segundos")
            Integer visibilityTimeout,
            @Min(value = 1, message = "Entre 1 y 336 horas (14 días)") @Max(value = 336, message = "Entre 1 y 336 horas (14 días)")
            Integer retencionHoras,
            Boolean conDlq,
            @Min(value = 1, message = "Entre 1 y 10") @Max(value = 10, message = "Entre 1 y 10")
            Integer maxRecepciones) {
    }

    /** Modificar atributos de una cola. */
    public record SolicitudCambioCola(
            @Min(value = 0, message = "Entre 0 y 43200 segundos") @Max(value = 43200, message = "Entre 0 y 43200 segundos")
            Integer visibilityTimeout,
            @Min(value = 1, message = "Entre 1 y 336 horas (14 días)") @Max(value = 336, message = "Entre 1 y 336 horas (14 días)")
            Integer retencionHoras,
            @Min(value = 1, message = "Entre 1 y 10") @Max(value = 10, message = "Entre 1 y 10")
            Integer maxRecepciones) {
    }

    /** Crear un stream de Kinesis en modo aprovisionado. */
    public record SolicitudStream(
            @NotBlank(message = "El nombre es obligatorio")
            @Size(max = 128, message = "Máximo 128 caracteres")
            @Pattern(regexp = FORMATO_RECURSO, message = "Debe empezar con ct- y usar minúsculas, números y guiones")
            String nombre,
            @NotNull(message = "Los shards son obligatorios")
            @Min(value = 1, message = "Entre 1 y 4 shards") @Max(value = 4, message = "Entre 1 y 4 shards")
            Integer shards) {
    }

    /** Cambiar shards (resharding uniforme) y/o retención de un stream. */
    public record SolicitudCambioStream(
            @Min(value = 1, message = "Entre 1 y 4 shards") @Max(value = 4, message = "Entre 1 y 4 shards")
            Integer shards,
            @Min(value = 24, message = "Entre 24 y 168 horas") @Max(value = 168, message = "Entre 24 y 168 horas")
            Integer retencionHoras) {
    }

    /** Crear o reemplazar una regla de distribución. */
    public record SolicitudRegla(
            @NotBlank(message = "El nombre es obligatorio")
            @Size(max = 60, message = "Máximo 60 caracteres")
            @Pattern(regexp = FORMATO_REGLA, message = "Solo minúsculas, números y guiones (ej. alertas-celiacos)")
            String nombre,
            @NotBlank(message = "El origen es obligatorio")
            String destinoOrigen,
            String restriccion,
            @Min(value = 0, message = "Debe estar entre 0 y 100") @Max(value = 100, message = "Debe estar entre 0 y 100")
            Integer descuentoMinimo,
            @Pattern(regexp = "^[A-Z][A-Z_]{1,39}$", message = "Código de tienda en mayúsculas (ej. JUMBO, SANTA_ISABEL)")
            String tienda,
            @NotBlank(message = "El canal es obligatorio")
            @Pattern(regexp = FORMATO_CANAL, message = "Formato notificaciones.<nombre> (ej. notificaciones.sin-gluten)")
            String canalDestino,
            Boolean activa,
            @Min(value = 0, message = "Debe estar entre 0 y 1000") @Max(value = 1000, message = "Debe estar entre 0 y 1000")
            Integer prioridad) {
    }

    public record SolicitudEstadoRegla(@NotNull(message = "Indica si la regla queda activa") Boolean activa) {
    }

    /** Enviar una alerta de prueba para ver por qué reglas y a qué canales llega. */
    public record SolicitudPrueba(
            @NotBlank(message = "El nombre del producto es obligatorio")
            @Size(max = 200, message = "Máximo 200 caracteres")
            String producto,
            @NotBlank(message = "La tienda es obligatoria")
            @Pattern(regexp = "^[A-Z][A-Z_]{1,39}$", message = "Código de tienda en mayúsculas (ej. JUMBO)")
            String tienda,
            @NotEmpty(message = "Indica al menos una restricción")
            @Size(max = 4, message = "Máximo 4 restricciones")
            List<@NotBlank String> restricciones,
            @NotNull(message = "La baja de precio es obligatoria")
            @Min(value = 1, message = "Debe estar entre 1 y 99") @Max(value = 99, message = "Debe estar entre 1 y 99")
            Integer bajaPorcentaje) {
    }

    /** Enviar un mensaje arbitrario a una cola (por ejemplo, uno malformado para demostrar la DLQ). */
    public record SolicitudMensaje(
            @NotBlank(message = "El cuerpo es obligatorio")
            @Size(max = 10000, message = "Máximo 10000 caracteres")
            String cuerpo) {
    }
}
