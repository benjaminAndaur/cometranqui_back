// Escenas del video. Cada una: { rol, nombre, sinSesion?, run(ctx) }. Los rótulos/subtítulos son para quien narra.
import { rotulo, clic, desplazar, esperar, ir, SITIO, estadoSesion } from "./lib.mjs";
import { tarjeta, quitarTarjeta, T } from "./tarjetas.mjs";

const quien = { admin: "Rol: admin · Versión 3 · <correo-admin>", user2: "Rol: user2 · Versión 2 · <correo-user2>", user1: "Rol: user1 · Versión 1 · <correo-user1>" };

async function elegir(page, selector, valor, ms = 800) {
  const loc = page.locator(selector).first();
  await loc.waitFor({ state: "visible", timeout: 20000 });
  await loc.scrollIntoViewIfNeeded().catch(() => {});
  const b = await loc.boundingBox();
  await page.evaluate(([x, y]) => window.__ct?.mover(x, y), [Math.round(b.x + b.width / 2), Math.round(b.y + b.height / 2)]).catch(() => {});
  await esperar(ms);
  await loc.selectOption(valor);
  await esperar(500);
}
async function escribir(page, selector, texto, ms = 700) {
  const loc = page.locator(selector).first();
  await loc.scrollIntoViewIfNeeded().catch(() => {});
  const b = await loc.boundingBox();
  await page.evaluate(([x, y]) => window.__ct?.mover(x, y), [Math.round(b.x + b.width / 2), Math.round(b.y + b.height / 2)]).catch(() => {});
  await esperar(ms);
  await loc.click(); await loc.pressSequentially(texto, { delay: 90 });
  await esperar(400);
}
async function irA(page, id) { await page.evaluate((id) => document.getElementById(id)?.scrollIntoView({ behavior: "smooth", block: "start" }), id); await esperar(1500); }
async function verTexto(page, texto, timeout = 30000) { await page.getByText(texto).first().waitFor({ state: "visible", timeout }); }

// una tarjeta sobre la página actual (sin rótulos encima)
const conTarjeta = async (c, html, ms) => { await rotulo(c.page, "", ""); await tarjeta(c.page, html, ms); await quitarTarjeta(c.page); };

export const ESCENAS = {
  E00: { rol: "admin", nombre: "apertura", async run(c) { await ir(c.page, SITIO); await conTarjeta(c, T.portada(), 28000); } },

  E01: { rol: "admin", nombre: "arquitectura", async run(c) { await ir(c.page, SITIO); await conTarjeta(c, T.arquitectura(), 26000); } },

  E02: { rol: "admin", nombre: "dashboard-reposo", async run(c) {
    await ir(c.page, SITIO); await esperar(800);
    await rotulo(c.page, quien.admin, "Versión 3: el administrador ve el dashboard en tiempo real");
    await clic(c.page, "#link-admin", { ms: 1100 });
    await verTexto(c.page, "Salud del pipeline"); await esperar(1500);
    await rotulo(c.page, "Dashboard en tiempo real · se actualiza solo cada 3 s", "Indicadores: eventos por minuto, usuarios activos y latencia del pipeline");
    await esperar(4500);
    await rotulo(c.page, "Dashboard en tiempo real", "Eventos por minuto y umbral de pico (300/min)");
    await desplazar(c.page, 380, 12, 110); await esperar(3500);
    await rotulo(c.page, "Dashboard en tiempo real", "Qué buscan los usuarios: restricciones, comunas y ofertas más clicadas");
    await desplazar(c.page, 420, 12, 110); await esperar(4500);
    await rotulo(c.page, "Dashboard en tiempo real", "Salud del pipeline: shards de Kinesis y colas SQS");
    await desplazar(c.page, 900, 18, 110); await esperar(5500);
  } },

  E03: { rol: "admin", nombre: "actividad-en-vivo", async run(c) {
    await ir(c.page, SITIO);
    await rotulo(c.page, quien.admin, "Actividad real: el navegador envía cada acción a Kinesis");
    await esperar(1200);
    await elegir(c.page, "#select-restriccion", { label: "Sin Gluten" }).catch(async () => elegir(c.page, "#select-restriccion", "Sin Gluten"));
    await escribir(c.page, "#input-comuna", "Ñuñoa");
    await clic(c.page, "#btn-buscar-hero", { ms: 900 });
    await esperar(2200);
    await clic(c.page, "#filtro-oferta-vegano", { ms: 900 }); await esperar(1200);
    await clic(c.page, "#filtro-oferta-sin-lactosa", { ms: 900 }); await esperar(1500);
    await rotulo(c.page, quien.admin, "Ahora, el dashboard: esos eventos ya llegaron por Kinesis");
    await ir(c.page, SITIO + "/admin");
    await verTexto(c.page, "Feed en vivo");
    await esperar(1500);
    await irA(c.page, "nada").catch(() => {});
    await c.page.getByText("Feed en vivo").first().scrollIntoViewIfNeeded();
    await esperar(7000);
    await rotulo(c.page, "Feed en vivo · cada evento muestra su tipo, la versión del usuario y el shard", "");
    await esperar(5000);
  } },

  E04: { rol: "admin", nombre: "carga-masiva",
    // Fuera de cámara: esperar a que el pico de una prueba anterior salga de la ventana de 2 minutos (línea base tranquila)
    async preparar(c) {
      await ir(c.page, SITIO + "/admin"); await verTexto(c.page, "Salud del pipeline");
      await c.page.getByText(/Pico \(umbral/).first().waitFor({ state: "hidden", timeout: 240000 }).catch(() => {});
      await esperar(3000);
    },
    async run(c) {
    await ir(c.page, SITIO + "/admin"); await verTexto(c.page, "Salud del pipeline"); await esperar(1200);
    await rotulo(c.page, quien.admin, "Línea base: unos pocos eventos por minuto");
    await esperar(4500);
    await rotulo(c.page, quien.admin, "Simulamos tráfico masivo: +10.000 eventos hacia Kinesis");
    await esperar(3000);
    const antes = await c.page.evaluate(() => document.body.innerText.split("PICO_TRAFICO").length - 1);
    c.rec?.marca("click-simular");
    await clic(c.page, "#simular-10000", { ms: 1200 });
    await rotulo(c.page, "Carga masiva en curso", "Los eventos cruzan Kinesis y los lee el consumidor de cada shard");
    await esperar(2500);
    // Bajar a la salud del pipeline para ver el atraso por shard MIENTRAS corre la carga
    await desplazar(c.page, 2000, 22, 70);
    await rotulo(c.page, "Productor: el buffer pendiente se llena con los 10.000 eventos…", "Se envían a Kinesis con PutRecords, por lotes de hasta 500");
    c.rec?.marca("lag-inicio");
    await esperar(8000);
    await rotulo(c.page, "…y se vacía: los eventos pasan por los 2 shards (columna «Leídos»)", "Atraso por shard = cuánto va atrás el consumidor del final del stream");
    await esperar(9000);
    await rotulo(c.page, "El atraso se mantiene bajo: el consumidor alcanza al productor", "Si creciera sin bajar, faltaría capacidad de lectura: subir shards");
    await esperar(6000);
    c.rec?.marca("lag-fin");
    await c.page.getByText(/Pico \(umbral/).first().waitFor({ state: "attached", timeout: 90000 });
    await c.page.waitForFunction((n) => document.body.innerText.split("PICO_TRAFICO").length - 1 > n, antes, { timeout: 90000 });
    await c.page.evaluate(() => window.scrollTo({ top: 0, behavior: "smooth" })); await esperar(1800);
    await rotulo(c.page, "Pico detectado: eventos por minuto muy sobre el umbral de 300", "El indicador se pone en rojo");
    await esperar(6500);
    await desplazar(c.page, 1000, 16, 90);
    await c.page.evaluate(() => document.querySelectorAll("ul.overflow-y-auto").forEach((u) => { u.scrollTop = 0; }));
    await rotulo(c.page, "La alerta PICO_TRAFICO llegó por una cola SQS", "Es una tarea discreta que alguien debe atender: por eso va a SQS y no al stream");
    await esperar(9000);
  } },

  E05: { rol: "admin", nombre: "dlq", async run(c) {
    c.page.on("dialog", (d) => d.accept().catch(() => {}));
    await ir(c.page, SITIO + "/ingenieria"); await verTexto(c.page, "Nueva cola"); await esperar(1000);
    await rotulo(c.page, quien.admin, "Panel de ingeniería: colas SQS, cada una con su DLQ");
    await esperar(3500);
    await c.page.getByText("Enviar mensaje a una cola").first().scrollIntoViewIfNeeded(); await esperar(1500);
    await rotulo(c.page, "Enviamos un mensaje INVÁLIDO a ct-ofertas-ingesta", "Le faltan campos obligatorios: no tiene sentido reintentarlo");
    await esperar(3500);
    await elegir(c.page, "select", "ct-ofertas-ingesta", 900);
    await clic(c.page, "button", { texto: "Enviar", ms: 1100 });
    await esperar(1500);
    await rotulo(c.page, "El consumidor lo valida y lo aparta", "Falla DEFINITIVA → directo a la DLQ, sin reintentos");
    await esperar(11000);
    await c.page.evaluate(() => window.scrollTo({ top: 0, behavior: "smooth" })); await esperar(1200);
    await clic(c.page, "#tab-dlq", { ms: 900 });
    // esperar un mensaje REAL (no el texto fijo de la descripción); reintentar con «Actualizar»
    for (let i = 0; i < 8; i++) {
      if (await c.page.locator("li").getByText("DEFINITIVA").count()) break;
      await esperar(3000); await c.page.getByRole("button", { name: "Actualizar", exact: true }).first().click().catch(() => {});
    }
    await c.page.locator("li").getByText("DEFINITIVA").first().waitFor({ state: "visible", timeout: 20000 });
    await esperar(1500);
    await rotulo(c.page, "DLQ: mensaje DEFINITIVA con el motivo del error", "Se puede reprocesar, descartar o pedir un redrive completo");
    await esperar(6000);
    await rotulo(c.page, "Falla TRANSITORIA (por ejemplo, base caída)", "No se borra: espera 2, 4, 8 s y al 3.er intento SQS lo mueve solo a la DLQ");
    await esperar(7000);
    await clic(c.page, "button", { texto: "Descartar", ms: 900 }); await esperar(2500);
    await rotulo(c.page, "DLQ vacía: sin mensajes pendientes", ""); await esperar(2500);
  } },

  E06: { rol: "admin", nombre: "administracion", async run(c) {
    await ir(c.page, SITIO + "/ingenieria"); await verTexto(c.page, "ct-ofertas-ingesta-dlq"); await esperar(1000);
    await rotulo(c.page, quien.admin, "Microservicio administrador: crear, modificar, purgar y eliminar colas");
    await c.page.getByText("Colas SQS").nth(1).scrollIntoViewIfNeeded().catch(() => {}); await esperar(4500);
    await rotulo(c.page, "Parámetros: visibilidad 60 s · redrive a la DLQ tras 3 intentos · retención 4 días", ""); await desplazar(c.page, 350, 10, 120); await esperar(4000);
    await c.page.evaluate(() => window.scrollTo({ top: 0, behavior: "smooth" })); await esperar(1200);
    await clic(c.page, "#tab-streams", { ms: 900 }); await esperar(500);
    await rotulo(c.page, "Streams de Kinesis: shards (paralelismo) y retención (24 h)", "Clave de partición = usuario: conserva el orden por persona"); await esperar(6500);
    await clic(c.page, "#tab-reglas", { ms: 900 });
    await rotulo(c.page, "Reglas de distribución: qué alerta de precio va a qué canal", ""); await esperar(5000);
    await clic(c.page, "#tab-catalogo", { ms: 900 });
    await rotulo(c.page, "Catálogo: los flujos de la aplicación", ""); await esperar(4500);
  } },

  E07: { rol: "admin", nombre: "evidencia-aws", async run(c) { await ir(c.page, SITIO); await conTarjeta(c, T.evidencia(), 26000); } },

  E08: { rol: "user1", nombre: "login-real", sinSesion: true, async run(c) {
    await ir(c.page, SITIO);
    await c.page.evaluate(() => { sessionStorage.removeItem("cometranqui_id_token"); sessionStorage.removeItem("cometranqui_access_token"); });
    await ir(c.page, SITIO); await esperar(800);
    await rotulo(c.page, "Examen · Login real con Google (OAuth 2.0 / OpenID Connect)", "Cognito es el IDaaS: Google autentica y Cognito emite el JWT");
    await esperar(3500);
    c.rec?.marca("click-login");
    await clic(c.page, "#btn-login", { ms: 1300 });
    for (let i = 0; i < 80; i++) {
      const u = c.page.url();
      if (u.includes("accounts.google.com")) {
        const f = c.page.locator(`[data-identifier="<correo-user1>"], div[role="link"]:has-text("<correo-user1>")`).first();
        if (await f.count()) { await esperar(1800); await f.click().catch(() => {}); }
        const k = c.page.getByRole("button", { name: /continuar|continue/i }).first();
        if (await k.count()) await k.click().catch(() => {});
      }
      if (u.startsWith(SITIO) && (await c.page.locator("#insignia-version").count())) break;
      await esperar(700);
    }
    c.rec?.marca("login-ok");
    await esperar(1500);
    const e = await c.page.evaluate(() => { const id = sessionStorage.getItem("cometranqui_id_token"); const x = JSON.parse(atob(id.split(".")[1].replace(/-/g, "+").replace(/_/g, "/"))); return { email: x.email, grupos: (x["cognito:groups"] ?? []).filter((g) => !g.startsWith("us-east")), exp: x.exp }; });
    await rotulo(c.page, quien.user1, "Sesión iniciada: la web recibió el JWT");
    await esperar(2500);
    await conTarjeta(c, T.jwt({ email: e.email, grupos: e.grupos.length ? e.grupos : ["(sin grupo)"], exp: e.exp }), 15000);
  } },

  E09: { rol: "user1", nombre: "v1", async run(c) {
    await ir(c.page, SITIO); await esperar(1000);
    await rotulo(c.page, quien.user1, "Versión 1: solo autenticación y datos protegidos por JWT");
    await esperar(4500);
    await clic(c.page, "#btn-profile", { ms: 1000 }); await esperar(2500);
    await c.page.mouse.click(300, 600); await esperar(600);
    await irA(c.page, "sesion"); await rotulo(c.page, "Tarjeta de sesión: correo, grupos y versión (v1)", ""); await esperar(5000);
    await irA(c.page, "locales-protegidos"); await rotulo(c.page, "Locales protegidos: la API exige el JWT", "El menú no tiene Ofertas ni Mapa: llegan en la versión 2"); await esperar(5500);
    await c.page.evaluate(() => window.scrollTo({ top: 0, behavior: "smooth" })); await esperar(1500);
    await rotulo(c.page, "Intento entrar a /admin con la versión 1", ""); await esperar(1500);
    await ir(c.page, SITIO + "/admin"); await verTexto(c.page, "no pertenece al grupo"); await esperar(5000);
    await rotulo(c.page, "También bloqueado: /ingenieria", ""); await ir(c.page, SITIO + "/ingenieria"); await verTexto(c.page, "no pertenece al grupo"); await esperar(4000);
    await ir(c.page, SITIO); await esperar(1200);
  } },

  E10: { rol: "user2", nombre: "v2", async run(c) {
    await ir(c.page, SITIO); await esperar(1000);
    await rotulo(c.page, quien.user2, "Versión 2: scraper, ofertas, mapa y notificaciones");
    await esperar(4500);
    await elegir(c.page, "#select-restriccion", { label: "Vegano" }).catch(async () => elegir(c.page, "#select-restriccion", "Vegano"));
    await escribir(c.page, "#input-comuna", "Providencia");
    await clic(c.page, "#btn-buscar-hero", { ms: 900 }); await esperar(3500);
    await rotulo(c.page, "Ofertas reales del scraper (Jumbo, Unimarc, Da Oro…)", "Filtros por restricción y por tienda");
    await clic(c.page, "#filtro-oferta-sin-gluten", { ms: 900 }); await esperar(3000);
    await elegir(c.page, "#filtro-tienda", { index: 1 }).catch(() => {}); await esperar(3500);
    await rotulo(c.page, "Mapa de locales por nivel de seguridad", ""); await irA(c.page, "mapa"); await esperar(2500);
    await clic(c.page, "#filtro-mapa-vegano", { ms: 900 }).catch(() => {}); await esperar(5500);
    await c.page.evaluate(() => window.scrollTo({ top: 0, behavior: "smooth" })); await esperar(1500);
    await rotulo(c.page, "Notificaciones: bajas de precio según tus suscripciones", "");
    await clic(c.page, "#btn-notificaciones", { ms: 1000 }); await esperar(5500);
    await c.page.mouse.click(300, 700); await esperar(600);
    await rotulo(c.page, "Versión 2: sin acceso a los paneles de administración", ""); await esperar(1500);
    await ir(c.page, SITIO + "/admin"); await verTexto(c.page, "no pertenece al grupo"); await esperar(4500);
    await ir(c.page, SITIO + "/ingenieria"); await verTexto(c.page, "no pertenece al grupo"); await esperar(4000);
    await ir(c.page, SITIO); await esperar(1000);
  } },

  E11: { rol: "admin", nombre: "v3", async run(c) {
    await ir(c.page, SITIO); await esperar(1000);
    await rotulo(c.page, quien.admin, "Versión 3: todo lo anterior más los dos paneles de administración");
    await esperar(5000);
    await clic(c.page, "#link-admin", { ms: 1100 }); await verTexto(c.page, "Salud del pipeline");
    await rotulo(c.page, "Dashboard en tiempo real (streaming)", ""); await esperar(6500);
    await clic(c.page, "a", { texto: "Panel de ingeniería", ms: 1000 }); await verTexto(c.page, "Nueva cola");
    await rotulo(c.page, "Panel de ingeniería: colas, DLQ, streams y reglas", ""); await esperar(5000);
    await clic(c.page, "#tab-dlq", { ms: 800 }); await rotulo(c.page, "DLQ: mensajes que no se pudieron procesar", ""); await esperar(3500);
    await clic(c.page, "#tab-streams", { ms: 800 }); await rotulo(c.page, "Streams de Kinesis: shards y retención", ""); await esperar(4500);
    await clic(c.page, "#tab-reglas", { ms: 800 }); await rotulo(c.page, "Reglas de distribución de alertas de precio", ""); await esperar(4500);
    await clic(c.page, "#tab-pruebas", { ms: 800 }); await rotulo(c.page, "Probar: una alerta de prueba y su recorrido", ""); await esperar(4500);
    await clic(c.page, "#tab-colas", { ms: 800 }); await rotulo(c.page, "Colas SQS con sus DLQ", ""); await esperar(3000);
  } },

  E12: { rol: "admin", nombre: "seguridad", async run(c) { await ir(c.page, SITIO); await conTarjeta(c, T.matriz(), 30000); } },

  E13: { rol: "admin", nombre: "api-idaas-despliegue", async run(c) {
    await ir(c.page, SITIO);
    await conTarjeta(c, T.api(), 14000); await conTarjeta(c, T.idaas(), 12000); await conTarjeta(c, T.despliegue(), 12000);
  } },

  E99: { rol: "admin", nombre: "cierre", async run(c) { await ir(c.page, SITIO); await conTarjeta(c, T.cierre(), 40000); } },
};
