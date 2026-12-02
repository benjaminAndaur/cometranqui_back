// Matriz REAL de códigos HTTP con el token de cada cuenta (solo se guardan códigos, nunca tokens).
import fs from "node:fs";
import { abrirPerfil, iniciarSesion, estadoSesion, BASE } from "./lib.mjs";

const datos = JSON.parse(fs.readFileSync(`${BASE}/datos.json`, "utf8"));
const API = datos.apigw.url;
const rutas = ["/public/health", "/me", "/user/locales", "/user/notificaciones", "/admin/mensajeria/colas", "/admin/dashboard/resumen"];
const sal = { generado: new Date().toISOString(), rutas, roles: {} };

for (const rol of ["user1", "user2", "admin"]) {
  const ses = await abrirPerfil(rol);
  const ok = await iniciarSesion(ses);
  const est = await estadoSesion(ses.page);
  console.log(rol, "sesión:", ok, est.correo, est.grupos?.filter((g) => !g.startsWith("us-east")).join(","), est.insignia);
  if (!ok) { await ses.browser.close(); continue; }
  sal.roles[rol] = { correo: est.correo, version: est.insignia, codigos: await ses.page.evaluate(async ([api, rutas]) => {
    const t = sessionStorage.getItem("cometranqui_access_token");
    const r = {};
    for (const ruta of rutas) r[ruta] = (await fetch(api + ruta, { headers: { Authorization: "Bearer " + t } })).status;
    return r;
  }, [API, rutas]) };
  if (rol === "user1") {
    sal.sinToken = await ses.page.evaluate(async ([api, rutas]) => { const r = {}; for (const x of rutas) r[x] = (await fetch(api + x)).status; return r; }, [API, rutas]);
    sal.tokenFalso = await ses.page.evaluate(async ([api, rutas]) => { const r = {}; for (const x of rutas) r[x] = (await fetch(api + x, { headers: { Authorization: "Bearer abc.def.ghi" } })).status; return r; }, [API, rutas]);
  }
  await ses.browser.close();
}
fs.writeFileSync(`${BASE}/matriz.json`, JSON.stringify(sal, null, 1));
console.log(JSON.stringify(sal.roles, null, 0));
console.log("sin token:", JSON.stringify(sal.sinToken), "· token falso:", JSON.stringify(sal.tokenFalso));
process.exit(0);
