// Abre Chrome (el instalado, no uno de prueba) con un perfil guardado por rol, para que TÚ inicies sesión con Google.
// No lee ni guarda claves: el perfil guarda las cookies de Google y de Cognito en esta carpeta (fuera de los repositorios).
// Cuando detecta la sesión, imprime solo el correo y los grupos (nunca el token).
//
// Uso: node login-perfil.mjs admin|user2|user1
import { pathToFileURL } from "node:url";
import path from "node:path";

const rol = process.argv[2];
if (!["admin", "user2", "user1"].includes(rol)) { console.error("Uso: node login-perfil.mjs admin|user2|user1"); process.exit(1); }

const PW = "C:/Users/benja/AppData/Local/npm-cache/_npx/9833c18b2d85bc59/node_modules/playwright-core/index.mjs";
const { chromium } = await import(pathToFileURL(PW).href);

const perfil = path.resolve("C:/Users/benja/cometranqui-video/perfiles", rol);
const ctx = await chromium.launchPersistentContext(perfil, {
  channel: "chrome",
  headless: false,
  viewport: { width: 1440, height: 900 },
});
const page = ctx.pages()[0] ?? (await ctx.newPage());
await page.goto("https://cometranqui.vercel.app");
// AUTOLOGIN=1: pulsa «Iniciar sesión» solo; si las cookies del perfil sirven, entra sin pedir contraseña
if (process.env.AUTOLOGIN === "1") {
  await page.locator("#btn-login").first().click({ timeout: 15000 }).catch(() => console.log("(no encontré el botón de login; quizá ya hay sesión)"));
}
console.log(`[${rol}] Chrome abierto. Inicia sesión con Google en esa ventana. NO la cierres hasta que aquí diga "SESIÓN OK".`);

let avisado = false;
const t = setInterval(async () => {
  try {
    for (const p of ctx.pages()) {
      const info = await p.evaluate(() => {
        const id = sessionStorage.getItem("cometranqui_id_token");
        if (!id) return null;
        try {
          const c = JSON.parse(atob(id.split(".")[1].replace(/-/g, "+").replace(/_/g, "/")));
          return { email: c.email, grupos: c["cognito:groups"] ?? [] };
        } catch { return null; }
      }).catch(() => null);
      if (info && !avisado) {
        avisado = true;
        console.log(`SESIÓN OK · correo: ${info.email} · grupos: ${info.grupos.join(",") || "(ninguno → versión 1)"}`);
        console.log("Ya puedes cerrar la ventana.");
      }
    }
  } catch { /* la ventana se cerró */ }
}, 1500);

ctx.on("close", () => { clearInterval(t); console.log(`[${rol}] ventana cerrada; el perfil quedó guardado.`); process.exit(0); });
