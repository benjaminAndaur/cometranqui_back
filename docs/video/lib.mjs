// Kit de grabación: abre cada perfil de Chrome (normal, sin automatización), se conecta por CDP, dibuja un cursor y
// rótulos en la página y graba SOLO la ventana de Chrome con ffmpeg (gdigrab). Nada de claves ni tokens se imprime.
import { pathToFileURL } from "node:url";
import { spawn, execFileSync } from "node:child_process";
import fs from "node:fs";
import path from "node:path";

const PW = "C:/Users/benja/AppData/Local/npm-cache/_npx/9833c18b2d85bc59/node_modules/playwright-core/index.mjs";
export const { chromium } = await import(pathToFileURL(PW).href);

export const BASE = "C:/Users/benja/cometranqui-video";
export const SITIO = "https://cometranqui.vercel.app";
const CHROME = "C:/Program Files/Google/Chrome/Application/chrome.exe";
const FFMPEG = "C:/Users/benja/AppData/Local/Microsoft/WinGet/Packages/Gyan.FFmpeg_Microsoft.Winget.Source_8wekyb3d8bbwe/ffmpeg-9.0.1-full_build/bin/ffmpeg.exe";

// rol de la app -> perfil de Chrome (las carpetas conservan los nombres del primer intento)
export const PERFILES = {
  admin: { dir: "perfiles/user1", port: 9223, cuenta: "<correo-admin>", version: 3 },
  user2: { dir: "perfiles/user2", port: 9222, cuenta: "<correo-user2>", version: 2 },
  user1: { dir: "perfiles/admin", port: 9224, cuenta: "<correo-user1>", version: 1 },
};

export const esperar = (ms) => new Promise((r) => setTimeout(r, ms));
const ps = (cmd) => execFileSync("powershell", ["-NoProfile", "-Command", cmd], { encoding: "utf8" });

async function vivo(port) {
  try { const r = await fetch(`http://127.0.0.1:${port}/json/version`, { signal: AbortSignal.timeout(1500) }); return r.ok; } catch { return false; }
}

/** Cierra los Chrome de OTROS perfiles de video para que haya una sola ventana visible. */
function cerrarOtros(rol) {
  const mantener = PERFILES[rol].dir.replace("perfiles/", "");
  ps(`Get-CimInstance Win32_Process | Where-Object { $_.Name -eq 'chrome.exe' -and $_.CommandLine -like '*cometranqui-video*perfiles*' -and $_.CommandLine -notlike '*perfiles\\${mantener}*' } | ForEach-Object { Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue }`);
}

const OVERLAY = `(() => {
  if (window.__ct) return;
  const init = () => {
    if (window.__ct || !document.body) return;
    const st = () => { try { return JSON.parse(sessionStorage.getItem("ct_state") || "{}"); } catch { return {}; } };
    const guardar = (o) => { try { sessionStorage.setItem("ct_state", JSON.stringify({ ...st(), ...o })); } catch {} };
    const css = document.createElement("style");
    css.textContent = \`
      #ct-cursor{position:fixed;z-index:2147483647;left:0;top:0;width:28px;height:28px;pointer-events:none;transition:transform .7s cubic-bezier(.22,.8,.3,1);filter:drop-shadow(0 2px 3px rgba(0,0,0,.45))}
      .ct-ring{position:fixed;z-index:2147483646;width:14px;height:14px;margin:-7px 0 0 -7px;border-radius:50%;border:3px solid #A46C54;pointer-events:none;animation:ctring .6s ease-out forwards}
      @keyframes ctring{to{transform:scale(4);opacity:0}}
      #ct-banner{position:fixed;z-index:2147483645;left:18px;bottom:18px;background:rgba(86,59,45,.94);color:#fff;font:600 15px/1.2 "Segoe UI",Arial,sans-serif;padding:9px 14px;border-radius:12px;pointer-events:none;box-shadow:0 4px 14px rgba(0,0,0,.3);display:none}
      #ct-sub{position:fixed;z-index:2147483645;left:50%;bottom:22px;transform:translateX(-50%);max-width:78vw;background:rgba(20,16,14,.88);color:#fff;font:500 18px/1.35 "Segoe UI",Arial,sans-serif;padding:10px 18px;border-radius:12px;pointer-events:none;text-align:center;display:none}\`;
    document.head.appendChild(css);
    const cur = document.createElement("div"); cur.id = "ct-cursor";
    cur.innerHTML = '<svg viewBox="0 0 24 24" width="28" height="28"><path d="M3 2l7.5 19 2.7-7.8L21 10.5z" fill="#fff" stroke="#222" stroke-width="1.6" stroke-linejoin="round"/></svg>';
    const ban = document.createElement("div"); ban.id = "ct-banner";
    const sub = document.createElement("div"); sub.id = "ct-sub";
    document.body.append(cur, ban, sub);
    const s = st();
    cur.style.transform = "translate(" + (s.x ?? 900) + "px," + (s.y ?? 500) + "px)";
    const pintar = () => { const t = st(); ban.textContent = t.banner || ""; ban.style.display = t.banner ? "block" : "none"; sub.textContent = t.sub || ""; sub.style.display = t.sub ? "block" : "none"; };
    pintar();
    window.__ct = {
      set(o) { guardar(o); pintar(); },
      mover(x, y) { guardar({ x, y }); cur.style.transform = "translate(" + x + "px," + y + "px)"; },
      pulso(x, y) { const r = document.createElement("div"); r.className = "ct-ring"; r.style.left = x + "px"; r.style.top = y + "px"; document.body.appendChild(r); setTimeout(() => r.remove(), 700); },
    };
  };
  if (document.readyState === "loading") document.addEventListener("DOMContentLoaded", init); else init();
})();`;

export async function abrirPerfil(rol) {
  const p = PERFILES[rol];
  cerrarOtros(rol);
  if (!(await vivo(p.port))) {
    spawn(CHROME, [
      `--user-data-dir=${path.resolve(BASE, p.dir)}`, `--remote-debugging-port=${p.port}`, "--start-maximized",
      "--no-first-run", "--no-default-browser-check", "--hide-crash-restore-bubble", "--disable-session-crashed-bubble",
      "--disable-features=Translate", "--disable-extensions", "--disable-sync", "--disable-signin-promo", "about:blank",
    ], { detached: true, stdio: "ignore" }).unref();
    for (let i = 0; i < 40 && !(await vivo(p.port)); i++) await esperar(500);
  }
  const browser = await chromium.connectOverCDP(`http://127.0.0.1:${p.port}`);
  const ctx = browser.contexts()[0];
  await ctx.addInitScript(OVERLAY);
  const page = ctx.pages()[0] ?? (await ctx.newPage());
  const cdp = await ctx.newCDPSession(page);
  const { windowId } = await cdp.send("Browser.getWindowForTarget");
  await cdp.send("Browser.setWindowBounds", { windowId, bounds: { windowState: "maximized" } }).catch(() => {});
  await page.bringToFront();
  return { browser, ctx, page, rol, ...p };
}

/** Rectángulo físico (píxeles) de la ventana principal del Chrome de este perfil. */
export function rectVentana(rol) {
  const dir = PERFILES[rol].dir.replace("perfiles/", "");
  const script = `
Add-Type @"
using System; using System.Runtime.InteropServices;
public class W { [DllImport("user32.dll")] public static extern bool SetProcessDPIAware();
 [DllImport("user32.dll")] public static extern bool GetWindowRect(IntPtr h, out R r);
 [StructLayout(LayoutKind.Sequential)] public struct R { public int L,T,Rt,B; } }
"@
[void][W]::SetProcessDPIAware()
$p = Get-CimInstance Win32_Process | Where-Object { $_.Name -eq 'chrome.exe' -and $_.CommandLine -like '*perfiles\\${dir}*' -and $_.CommandLine -notlike '*--type=*' } | Select-Object -First 1
$h = (Get-Process -Id $p.ProcessId).MainWindowHandle
$r = New-Object W+R; [void][W]::GetWindowRect($h, [ref]$r)
"$($r.L),$($r.T),$($r.Rt),$($r.B)"`;
  const [l, t, r, b] = ps(script).trim().split(",").map(Number);
  const X = Math.max(0, l), Y = Math.max(0, t);
  const W = Math.min(1920, r) - X, H = Math.min(1080, b) - Y;
  return { x: X, y: Y, w: W - (W % 2), h: H - (H % 2) };
}

/** Empieza a grabar SOLO la ventana. Devuelve { parar() } y registra marcas de tiempo en <salida>.marcas.json. */
export function grabar(ses, nombre) {
  fs.mkdirSync(path.join(BASE, "clips"), { recursive: true });
  const salida = path.join(BASE, "clips", `${nombre}.mp4`);
  const r = rectVentana(ses.rol);
  const args = ["-y", "-hide_banner", "-loglevel", "error", "-f", "gdigrab", "-framerate", "30", "-draw_mouse", "0",
    "-offset_x", String(r.x), "-offset_y", String(r.y), "-video_size", `${r.w}x${r.h}`, "-i", "desktop",
    "-vf", "scale=1920:1080:force_original_aspect_ratio=decrease,pad=1920:1080:(ow-iw)/2:(oh-ih)/2:color=black",
    "-c:v", "libx264", "-preset", "veryfast", "-crf", "20", "-pix_fmt", "yuv420p", salida];
  const ff = spawn(FFMPEG, args, { stdio: ["pipe", "inherit", "inherit"] });
  const t0 = Date.now();
  const marcas = [];
  return {
    rect: r, salida,
    marca: (txt) => marcas.push({ ms: Date.now() - t0, txt }),
    async parar() {
      ff.stdin.write("q"); await new Promise((res) => ff.on("close", res));
      fs.writeFileSync(salida.replace(/\.mp4$/, ".marcas.json"), JSON.stringify({ rect: r, marcas }, null, 1));
      return salida;
    },
  };
}

// ── acciones con cursor visible ────────────────────────────────────────────
export async function rotulo(page, banner, sub) { await page.evaluate(([b, s]) => window.__ct?.set({ banner: b ?? "", sub: s ?? "" }), [banner, sub]).catch(() => {}); }

export async function clic(page, selector, { texto, ms = 900 } = {}) {
  const loc = texto ? page.locator(selector).filter({ hasText: texto }).first() : page.locator(selector).first();
  await loc.waitFor({ state: "visible", timeout: 20000 });
  await loc.scrollIntoViewIfNeeded().catch(() => {});
  const b = await loc.boundingBox();
  const x = Math.round(b.x + b.width / 2), y = Math.round(b.y + b.height / 2);
  await page.evaluate(([x, y]) => window.__ct?.mover(x, y), [x, y]).catch(() => {});
  await esperar(ms);
  await page.evaluate(([x, y]) => window.__ct?.pulso(x, y), [x, y]).catch(() => {});
  await page.mouse.click(x, y);
}

export async function desplazar(page, px, pasos = 14, ms = 90) {
  await page.mouse.move(24, 520); // la rueda actúa donde está el mouse real: llevarlo a un margen para no desplazar listas internas
  for (let i = 0; i < pasos; i++) { await page.mouse.wheel(0, px / pasos); await esperar(ms); }
}

export async function ir(page, url) { await page.goto(url, { waitUntil: "domcontentloaded" }); await esperar(700); }

/** Inicia sesión con Google usando las cookies del perfil (sin contraseña). Sirve para dejar la sesión lista fuera de cámara. */
export async function iniciarSesion(ses, { camara } = {}) {
  const { page, cuenta } = ses;
  await ir(page, SITIO);
  if (await page.locator("#insignia-version").count()) return true;
  if (camara) await clic(page, "#btn-login", { ms: 1100 }); else await page.locator("#btn-login").first().click();
  for (let i = 0; i < 80; i++) {
    const url = page.url();
    if (url.startsWith(SITIO) && (await page.locator("#insignia-version").count())) return true;
    if (url.includes("accounts.google.com")) {
      const ficha = page.locator(`[data-identifier="${cuenta}"], div[role="link"]:has-text("${cuenta}")`).first();
      if (await ficha.count()) { await esperar(camara ? 1500 : 200); await ficha.click().catch(() => {}); }
      const cont = page.getByRole("button", { name: /continuar|continue/i }).first();
      if (await cont.count()) await cont.click().catch(() => {});
    }
    await esperar(750);
  }
  return false;
}

export async function estadoSesion(page) {
  return page.evaluate(() => {
    const id = sessionStorage.getItem("cometranqui_id_token");
    if (!id) return { sesion: false };
    const c = JSON.parse(atob(id.split(".")[1].replace(/-/g, "+").replace(/_/g, "/")));
    return { sesion: true, correo: c.email, grupos: c["cognito:groups"] ?? [], insignia: document.querySelector("#insignia-version")?.innerText ?? null };
  });
}
