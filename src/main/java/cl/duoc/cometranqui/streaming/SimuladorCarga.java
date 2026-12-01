package cl.duoc.cometranqui.streaming;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.springframework.stereotype.Component;

/**
 * Genera tráfico sintético realista (muchos usuarios navegando a la vez) para demostrar el comportamiento del
 * streaming bajo carga: sube el lag de los shards, se dispara la alerta de pico y el dashboard se actualiza solo.
 * Todos los eventos llevan {@code datos.simulado = true} para distinguirlos de los reales.
 */
@Component
public class SimuladorCarga {

    public static final int MAXIMO = 20_000;

    private static final List<String> RESTRICCIONES = List.of("SIN_GLUTEN", "SIN_LACTOSA", "APLV", "VEGANO");
    private static final List<String> COMUNAS = List.of("Providencia", "Ñuñoa", "Las Condes", "Santiago",
            "La Florida", "Maipú", "Vitacura", "Puente Alto");
    private static final List<String> PRODUCTOS = List.of("Pan de molde sin gluten", "Leche de almendras",
            "Yogur vegano", "Galletas de arroz", "Queso vegano", "Fideos de arroz", "Bebida de avena", "Hamburguesa vegetal");
    private static final List<String> PAGINAS = List.of("/", "/#ofertas", "/#mapa", "/#sobre-nosotros");

    private final ActividadPublisher publisher;

    public SimuladorCarga(ActividadPublisher publisher) {
        this.publisher = publisher;
    }

    public int generar(int cantidad) {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        int n = Math.min(Math.max(cantidad, 1), MAXIMO);
        for (int i = 0; i < n; i++) {
            int u = r.nextInt(120);
            String usuario = u < 30 ? EventoActividad.ANONIMO : "sim-usuario-" + u;
            String sesion = "sim-sesion-" + u;
            int version = usuario.equals(EventoActividad.ANONIMO) ? 0 : 1 + u % 3;
            int dado = r.nextInt(100);
            String tipo = dado < 40 ? "PAGE_VIEW" : dado < 60 ? "BUSQUEDA" : dado < 75 ? "FILTRO"
                    : dado < 90 ? "CLICK_OFERTA" : dado < 98 ? "VER_MAPA" : "LOGIN";
            if (tipo.equals("LOGIN") && version == 0) {
                tipo = "PAGE_VIEW";
            }
            String restriccion = tipo.equals("PAGE_VIEW") ? null : RESTRICCIONES.get(r.nextInt(RESTRICCIONES.size()));
            String comuna = tipo.equals("BUSQUEDA") || tipo.equals("VER_MAPA") ? COMUNAS.get(r.nextInt(COMUNAS.size())) : null;
            Map<String, Object> datos = switch (tipo) {
                case "CLICK_OFERTA" -> Map.of("simulado", true, "producto", PRODUCTOS.get(r.nextInt(PRODUCTOS.size())));
                case "PAGE_VIEW" -> Map.of("simulado", true, "pagina", PAGINAS.get(r.nextInt(PAGINAS.size())));
                default -> Map.of("simulado", true);
            };
            publisher.publicar(new EventoActividad(UUID.randomUUID().toString(), tipo, usuario, sesion, version,
                    restriccion, comuna, datos, Instant.now()));
        }
        return n;
    }
}
