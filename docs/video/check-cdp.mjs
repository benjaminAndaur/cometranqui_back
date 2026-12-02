// Se conecta a un Chrome normal ya abierto (puerto de depuración) y lee SOLO el correo y los grupos del token.
// Uso: node check-cdp.mjs 9222
import { pathToFileURL } from "node:url";
const PW = "C:/Users/benja/AppData/Local/npm-cache/_npx/9833c18b2d85bc59/node_modules/playwright-core/index.mjs";
const { chromium } = await import(pathToFileURL(PW).href);
const puerto = process.argv[2] ?? "9222";
const browser = await chromium.connectOverCDP(`http://127.0.0.1:${puerto}`);
for (const ctx of browser.contexts()) {
  for (const p of ctx.pages()) {
    const r = await p.evaluate(() => {
      const id = sessionStorage.getItem("cometranqui_id_token");
      const ins = document.querySelector("#insignia-version")?.innerText ?? null;
      if (!id) return { url: location.href, sesion: false, insignia: ins };
      const c = JSON.parse(atob(id.split(".")[1].replace(/-/g, "+").replace(/_/g, "/")));
      return { url: location.href, sesion: true, correo: c.email, grupos: c["cognito:groups"] ?? [], insignia: ins };
    }).catch((e) => ({ error: e.message }));
    console.log(JSON.stringify(r));
  }
}
await browser.close();
