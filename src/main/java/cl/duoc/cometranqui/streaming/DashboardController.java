package cl.duoc.cometranqui.streaming;

import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import cl.duoc.cometranqui.mensajeria.admin.ErroresAdmin.RecursoNoEncontrado;
import cl.duoc.cometranqui.mensajeria.admin.ErroresAdmin.SolicitudInvalida;

/**
 * Dashboard en tiempo real del administrador ({@code /api/admin/**}, rol ADMIN). El frontend consulta cada 3 s:
 * API Gateway HTTP API no mantiene conexiones abiertas (SSE/WebSocket), así que el «tiempo real» es cuasi real.
 */
@RestController
@RequestMapping("/api/admin/dashboard")
public class DashboardController {

    private final DashboardService service;
    private final SimuladorCarga simulador;

    public DashboardController(DashboardService service, SimuladorCarga simulador) {
        this.service = service;
        this.simulador = simulador;
    }

    @GetMapping("/resumen")
    Map<String, Object> resumen() {
        return service.resumen();
    }

    @GetMapping("/serie")
    List<Map<String, Object>> serie(@RequestParam(defaultValue = "30") int minutos) {
        if (minutos < 5 || minutos > 180) {
            throw new SolicitudInvalida("minutos", "Entre 5 y 180");
        }
        return service.serie(minutos);
    }

    @GetMapping("/feed")
    List<Map<String, Object>> feed(@RequestParam(defaultValue = "30") int limite) {
        return service.feed(Math.min(Math.max(limite, 1), 100));
    }

    @GetMapping("/alertas")
    List<Map<String, Object>> alertas(@RequestParam(defaultValue = "20") int limite) {
        return service.alertas(Math.min(Math.max(limite, 1), 100));
    }

    @PatchMapping("/alertas/{id}/atendida")
    ResponseEntity<Void> atender(@PathVariable long id) {
        if (!service.atender(id)) {
            throw new RecursoNoEncontrado("No existe la alerta " + id);
        }
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/salud")
    Map<String, Object> salud() {
        return service.salud();
    }

    @PostMapping("/simular")
    ResponseEntity<Map<String, Object>> simular(@RequestParam(defaultValue = "1000") int n) {
        if (n < 1 || n > SimuladorCarga.MAXIMO) {
            throw new SolicitudInvalida("n", "Entre 1 y " + SimuladorCarga.MAXIMO);
        }
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(Map.of("encolados", simulador.generar(n)));
    }
}
