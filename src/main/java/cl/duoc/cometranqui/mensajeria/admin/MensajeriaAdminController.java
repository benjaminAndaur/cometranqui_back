package cl.duoc.cometranqui.mensajeria.admin;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import cl.duoc.cometranqui.mensajeria.admin.AdministracionAwsService.ColaVista;
import cl.duoc.cometranqui.mensajeria.admin.AdministracionAwsService.StreamVista;
import cl.duoc.cometranqui.mensajeria.admin.DlqService.MensajeDlq;
import cl.duoc.cometranqui.mensajeria.admin.ErroresAdmin.SolicitudInvalida;
import cl.duoc.cometranqui.mensajeria.admin.PruebasMensajeriaService.Llegada;
import cl.duoc.cometranqui.mensajeria.admin.PruebasMensajeriaService.ResultadoPrueba;
import cl.duoc.cometranqui.mensajeria.admin.ReglaDistribucionService.ReglaVista;
import cl.duoc.cometranqui.mensajeria.admin.Solicitudes.SolicitudCambioCola;
import cl.duoc.cometranqui.mensajeria.admin.Solicitudes.SolicitudCambioStream;
import cl.duoc.cometranqui.mensajeria.admin.Solicitudes.SolicitudCola;
import cl.duoc.cometranqui.mensajeria.admin.Solicitudes.SolicitudEstadoRegla;
import cl.duoc.cometranqui.mensajeria.admin.Solicitudes.SolicitudMensaje;
import cl.duoc.cometranqui.mensajeria.admin.Solicitudes.SolicitudPrueba;
import cl.duoc.cometranqui.mensajeria.admin.Solicitudes.SolicitudRegla;
import cl.duoc.cometranqui.mensajeria.admin.Solicitudes.SolicitudStream;
import cl.duoc.cometranqui.mensajeria.config.CatalogoMensajeria;
import cl.duoc.cometranqui.mensajeria.sqs.MetricasConsumo;
import jakarta.validation.Valid;

/**
 * API del panel de ingeniería ({@code /api/admin/**} exige rol ADMIN, grupo {@code admin} de Cognito).
 * No contiene lógica: traduce HTTP a llamadas de los servicios que encapsulan cada recurso.
 *
 * <pre>
 *  Recurso        Operaciones                                         Servicio
 *  colas (SQS)    listar, crear (+DLQ), modificar, purgar, eliminar  AdministracionAwsService
 *  DLQ            ver mensajes, reprocesar, descartar, redrive        DlqService
 *  streams        listar, crear, shards/retención, eliminar          AdministracionAwsService
 *  reglas         listar, crear, reemplazar, activar, borrar         ReglaDistribucionService
 *  pruebas        enviar alerta de prueba y seguirla                  PruebasMensajeriaService
 * </pre>
 */
@RestController
@RequestMapping("/api/admin/mensajeria")
public class MensajeriaAdminController {

    private final AdministracionAwsService aws;
    private final DlqService dlq;
    private final ReglaDistribucionService reglas;
    private final PruebasMensajeriaService pruebas;
    private final CatalogoMensajeria catalogo;
    private final MetricasConsumo metricas;

    public MensajeriaAdminController(AdministracionAwsService aws, DlqService dlq, ReglaDistribucionService reglas,
                                     PruebasMensajeriaService pruebas, CatalogoMensajeria catalogo,
                                     MetricasConsumo metricas) {
        this.aws = aws;
        this.dlq = dlq;
        this.reglas = reglas;
        this.pruebas = pruebas;
        this.catalogo = catalogo;
        this.metricas = metricas;
    }

    // ── Catálogo ──────────────────────────────────────────────────────────────

    @GetMapping("/catalogo")
    Map<String, Object> catalogo() {
        Map<String, Object> r = new LinkedHashMap<>();
        Map<String, Object> colas = new LinkedHashMap<>();
        catalogo.colas().forEach((clave, c) -> colas.put(clave, Map.of(
                "nombre", c.nombre(),
                "dlq", c.nombre() + CatalogoMensajeria.SUFIJO_DLQ,
                "descripcion", c.descripcion() == null ? "" : c.descripcion())));
        r.put("colas", colas);
        r.put("maxRecepciones", catalogo.maxRecepciones());
        r.put("consumidoresActivos", catalogo.consumidoresActivos());
        r.put("consumo", metricas.vistas());
        return r;
    }

    // ── Colas SQS ─────────────────────────────────────────────────────────────

    @GetMapping("/colas")
    List<ColaVista> listarColas() {
        return aws.listarColas();
    }

    @PostMapping("/colas")
    ResponseEntity<ColaVista> crearCola(@Valid @RequestBody SolicitudCola solicitud) {
        return ResponseEntity.status(HttpStatus.CREATED).body(aws.crearCola(solicitud));
    }

    @PatchMapping("/colas/{nombre}")
    ColaVista modificarCola(@PathVariable String nombre, @Valid @RequestBody SolicitudCambioCola solicitud) {
        return aws.modificarCola(nombre, solicitud);
    }

    @DeleteMapping("/colas/{nombre}")
    ResponseEntity<Void> eliminarCola(@PathVariable String nombre) {
        aws.eliminarCola(nombre);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/colas/{nombre}/purgar")
    ResponseEntity<Void> purgar(@PathVariable String nombre) {
        aws.purgarCola(nombre);
        return ResponseEntity.accepted().build();
    }

    @PostMapping("/colas/{nombre}/mensajes")
    ResponseEntity<Map<String, String>> enviarMensaje(@PathVariable String nombre,
                                                      @Valid @RequestBody SolicitudMensaje solicitud) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(Map.of("messageId", aws.enviarMensaje(nombre, solicitud.cuerpo())));
    }

    // ── DLQ ───────────────────────────────────────────────────────────────────

    @GetMapping("/colas/{nombre}/mensajes")
    List<MensajeDlq> mensajesDlq(@PathVariable String nombre, @RequestParam(defaultValue = "20") int max) {
        if (max < 1 || max > 50) {
            throw new SolicitudInvalida("max", "Entre 1 y 50");
        }
        return dlq.listar(nombre, max);
    }

    @PostMapping("/colas/{nombre}/mensajes/{id}/reprocesar")
    ResponseEntity<Void> reprocesar(@PathVariable String nombre, @PathVariable String id) {
        dlq.reprocesar(nombre, id);
        return ResponseEntity.accepted().build();
    }

    @DeleteMapping("/colas/{nombre}/mensajes/{id}")
    ResponseEntity<Void> descartar(@PathVariable String nombre, @PathVariable String id) {
        dlq.descartar(nombre, id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/colas/{nombre}/redrive")
    ResponseEntity<Map<String, String>> redrive(@PathVariable String nombre) {
        return ResponseEntity.accepted().body(Map.of("tarea", dlq.redriveTodo(nombre)));
    }

    // ── Streams Kinesis ───────────────────────────────────────────────────────

    @GetMapping("/streams")
    List<StreamVista> listarStreams() {
        return aws.listarStreams();
    }

    @PostMapping("/streams")
    ResponseEntity<StreamVista> crearStream(@Valid @RequestBody SolicitudStream solicitud) {
        return ResponseEntity.status(HttpStatus.CREATED).body(aws.crearStream(solicitud));
    }

    @PatchMapping("/streams/{nombre}")
    StreamVista modificarStream(@PathVariable String nombre, @Valid @RequestBody SolicitudCambioStream solicitud) {
        return aws.modificarStream(nombre, solicitud);
    }

    @DeleteMapping("/streams/{nombre}")
    ResponseEntity<Void> eliminarStream(@PathVariable String nombre) {
        aws.eliminarStream(nombre);
        return ResponseEntity.noContent().build();
    }

    // ── Reglas de distribución ────────────────────────────────────────────────

    @GetMapping("/reglas")
    List<ReglaVista> listarReglas() {
        return reglas.listar();
    }

    @PostMapping("/reglas")
    ResponseEntity<ReglaVista> crearRegla(@Valid @RequestBody SolicitudRegla solicitud) {
        return ResponseEntity.status(HttpStatus.CREATED).body(reglas.crear(solicitud));
    }

    @PutMapping("/reglas/{id}")
    ReglaVista modificarRegla(@PathVariable Long id, @Valid @RequestBody SolicitudRegla solicitud) {
        return reglas.modificar(id, solicitud);
    }

    @PatchMapping("/reglas/{id}/estado")
    ReglaVista cambiarEstado(@PathVariable Long id, @Valid @RequestBody SolicitudEstadoRegla solicitud) {
        return reglas.cambiarEstado(id, solicitud.activa());
    }

    @DeleteMapping("/reglas/{id}")
    ResponseEntity<Void> eliminarRegla(@PathVariable Long id) {
        reglas.eliminar(id);
        return ResponseEntity.noContent().build();
    }

    // ── Pruebas ───────────────────────────────────────────────────────────────

    @PostMapping("/pruebas")
    ResultadoPrueba enviarPrueba(@Valid @RequestBody SolicitudPrueba solicitud) {
        return pruebas.enviar(solicitud);
    }

    @GetMapping("/pruebas/{eventoId}")
    List<Llegada> seguirPrueba(@PathVariable String eventoId, @RequestParam List<String> reglas) {
        return pruebas.seguimiento(eventoId, reglas);
    }
}
