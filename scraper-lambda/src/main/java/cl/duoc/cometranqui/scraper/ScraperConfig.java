package cl.duoc.cometranqui.scraper;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * Configuración por variables de entorno (las mismas en Lambda y en ejecución local).
 *
 * <ul>
 *   <li>AWS_REGION: región de las colas (en Lambda la define AWS; por defecto us-east-1)</li>
 *   <li>SQS_OFERTAS: cola de ofertas (por defecto ct-ofertas-ingesta)</li>
 *   <li>SQS_LOCALES: cola de locales (por defecto ct-locales-ingesta)</li>
 *   <li>FUENTES_ACTIVAS: códigos separados por coma (JUMBO, UNIMARC, DAORO, MOCK...) o los grupos
 *       SUPERMERCADOS, TIENDAS, TODAS (por defecto)</li>
 *   <li>LOCALES_ACTIVOS: fuentes de restaurantes/cafés (OSM por defecto; vacío para no ejecutarlas)</li>
 *   <li>SCRAPER_MAX_PAGINAS: páginas por búsqueda (1-5, por defecto 3)</li>
 *   <li>SCRAPER_PAUSA_MS: pausa entre requests al mismo sitio (por defecto 1500)</li>
 *   <li>MOCK_BAJA_PRECIO: true para que FuenteMock simule bajas de precio (demo de alertas de precio)</li>
 * </ul>
 */
public record ScraperConfig(
        String region,
        String colaOfertas,
        String colaLocales,
        List<String> fuentesActivas,
        List<String> localesActivos,
        int maxPaginas,
        long pausaMs,
        boolean mockBajaPrecio) {

    public static ScraperConfig desdeEntorno() {
        return desde(System.getenv());
    }

    static ScraperConfig desde(Map<String, String> env) {
        return new ScraperConfig(
                env.getOrDefault("AWS_REGION", "us-east-1"),
                env.getOrDefault("SQS_OFERTAS", "ct-ofertas-ingesta"),
                env.getOrDefault("SQS_LOCALES", "ct-locales-ingesta"),
                lista(env.getOrDefault("FUENTES_ACTIVAS", "TODAS")),
                lista(env.getOrDefault("LOCALES_ACTIVOS", "OSM")),
                Math.max(1, Math.min(5, Integer.parseInt(env.getOrDefault("SCRAPER_MAX_PAGINAS", "3")))),
                Long.parseLong(env.getOrDefault("SCRAPER_PAUSA_MS", "1500")),
                Boolean.parseBoolean(env.getOrDefault("MOCK_BAJA_PRECIO", "false")));
    }

    private static List<String> lista(String valor) {
        return Arrays.stream(valor.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
    }

}
