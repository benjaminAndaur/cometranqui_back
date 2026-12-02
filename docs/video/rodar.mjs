// Uso: node rodar.mjs E04            (graba la escena E04)
//      node rodar.mjs E08 E09        (varias seguidas, comparten sesión si son del mismo rol)
//      node rodar.mjs E04 --seco     (la ejecuta SIN grabar, para depurar)
import { abrirPerfil, iniciarSesion, estadoSesion, grabar, rotulo, esperar, BASE } from "./lib.mjs";
import { ESCENAS } from "./escenas.mjs";
import { quitarTarjeta } from "./tarjetas.mjs";
import fs from "node:fs";

const ids = process.argv.slice(2).filter((a) => !a.startsWith("--"));
const seco = process.argv.includes("--seco");
const sesiones = {};
const log = [];
for (const id of ids) {
  const e = ESCENAS[id]; if (!e) { console.error("escena desconocida:", id); continue; }
  if (!sesiones[e.rol]) {
    for (const o of Object.values(sesiones)) await o.browser.close().catch(() => {});
    Object.keys(sesiones).forEach((k) => delete sesiones[k]);
    sesiones[e.rol] = await abrirPerfil(e.rol);
  }
  const ses = sesiones[e.rol];
  ses.page.on("dialog", () => {});
  ses.ctx.on("page", async (p) => { if (p !== ses.page) { await esperar(900); await p.close().catch(() => {}); await ses.page.bringToFront().catch(() => {}); } });
  if (!e.sinSesion) { const ok = await iniciarSesion(ses); if (!ok) { console.error(id, "no pude iniciar sesión"); continue; } }
  await rotulo(ses.page, "", ""); await quitarTarjeta(ses.page, 100);
  if (e.preparar) { console.log(`… preparando ${id} (fuera de cámara)`); await e.preparar({ page: ses.page, ctx: ses.ctx, ses }); }
  await esperar(1200);
  const rec = seco ? null : grabar(ses, `${id}-${e.nombre}`);
  const t0 = Date.now();
  await esperar(900);
  try { await e.run({ page: ses.page, ctx: ses.ctx, rec, ses }); console.log(`✔ ${id} ${e.nombre} (${((Date.now() - t0) / 1000).toFixed(1)} s)`); }
  catch (err) { console.error(`✘ ${id} ${e.nombre}:`, String(err.message).split("\n")[0]); }
  await esperar(900);
  if (rec) { const f = await rec.parar(); log.push({ id, archivo: f, seg: (Date.now() - t0) / 1000 }); }
  await rotulo(ses.page, "", ""); await quitarTarjeta(ses.page, 100);
}
for (const o of Object.values(sesiones)) await o.browser.close().catch(() => {});
fs.writeFileSync(`${BASE}/ultimo-rodaje.json`, JSON.stringify(log, null, 1));
process.exit(0);
