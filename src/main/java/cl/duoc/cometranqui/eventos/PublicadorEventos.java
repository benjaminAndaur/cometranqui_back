package cl.duoc.cometranqui.eventos;

/**
 * Puerto de salida del dominio: cómo los servicios de negocio emiten eventos sin conocer la tecnología de
 * mensajería. La implementación (SQS, cola, serialización) vive en {@code mensajeria.publicacion}.
 *
 * <p>Gracias a esta interfaz los servicios se prueban con un publicador en memoria, sin AWS, y cambiar
 * una cola o el servicio de mensajería no obliga a modificar la lógica de negocio.
 */
public interface PublicadorEventos {

    void publicar(AlertaPrecio alerta);
}
