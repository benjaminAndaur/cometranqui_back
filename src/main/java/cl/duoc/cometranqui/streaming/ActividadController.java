package cl.duoc.cometranqui.streaming;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import cl.duoc.cometranqui.ofertas.Restriccion;
import cl.duoc.cometranqui.security.VersionApp;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Entrada de la actividad del navegador ({@code POST /api/public/actividad}). Es pública para medir también a los
 * visitantes anónimos; si viene un JWT válido se usa su {@code sub} y su versión. El frontend envía lotes cada pocos
 * segundos y la respuesta no espera a Kinesis (202).
 */
@RestController
@RequestMapping("/api/public/actividad")
public class ActividadController {

    private static final Duration DESFASE_MAXIMO = Duration.ofMinutes(5);

    public record EventoEntrante(
            @NotBlank
            @Pattern(regexp = "PAGE_VIEW|BUSQUEDA|FILTRO|CLICK_OFERTA|VER_MAPA|LOGIN|LOGOUT|NOTIF_LEIDA",
                    message = "Tipo de evento no permitido")
            String tipo,
            @Size(max = 64) String sesion,
            @Size(max = 30) String restriccion,
            @Size(max = 80) String comuna,
            @Size(max = 10) Map<String, @Size(max = 200) String> datos,
            Instant ocurridoEn) {
    }

    public record LoteActividad(@NotEmpty @Size(max = 50) List<@Valid EventoEntrante> eventos) {
    }

    private final ActividadPublisher publisher;

    public ActividadController(ActividadPublisher publisher) {
        this.publisher = publisher;
    }

    @PostMapping
    ResponseEntity<Map<String, Object>> registrar(@Valid @RequestBody LoteActividad lote, Authentication auth) {
        String usuario = EventoActividad.ANONIMO;
        int version = 0;
        if (auth instanceof JwtAuthenticationToken jwt) {
            usuario = jwt.getToken().getSubject();
            version = VersionApp.desde(auth.getAuthorities());
        }
        Instant ahora = Instant.now();
        int aceptados = 0;
        for (EventoEntrante e : lote.eventos()) {
            if (("LOGIN".equals(e.tipo()) || "LOGOUT".equals(e.tipo())) && version == 0) {
                continue;
            }
            Instant cuando = e.ocurridoEn() == null || Duration.between(e.ocurridoEn(), ahora).abs().compareTo(DESFASE_MAXIMO) > 0
                    ? ahora : e.ocurridoEn();
            String restriccion = e.restriccion() == null ? null
                    : Restriccion.desde(e.restriccion()).map(Enum::name).orElse(e.restriccion());
            publisher.publicar(new EventoActividad(UUID.randomUUID().toString(), e.tipo(), usuario, e.sesion(),
                    version, restriccion, e.comuna(), e.datos() == null ? Map.of() : new LinkedHashMap<>(e.datos()),
                    cuando));
            aceptados++;
        }
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(Map.of("aceptados", aceptados));
    }
}
