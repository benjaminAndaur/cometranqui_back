// Tarjetas a pantalla completa que se superponen a la página (así no se pierde la sesión). Datos REALES de datos.json y matriz.json.
import fs from "node:fs";
import { BASE, esperar } from "./lib.mjs";

const D = () => JSON.parse(fs.readFileSync(`${BASE}/datos.json`, "utf8"));
const M = () => JSON.parse(fs.readFileSync(`${BASE}/matriz.json`, "utf8"));
const n = (x) => Number(x).toLocaleString("es-CL");

const CSS = `
#ct-card{position:fixed;inset:0;z-index:2147483644;background:#FAF8F5;color:#563B2D;font-family:"Segoe UI",Arial,sans-serif;display:flex;flex-direction:column;justify-content:center;padding:4vh 6vw;opacity:0;transition:opacity .5s}
#ct-card.on{opacity:1}
#ct-card h1{font-size:54px;margin:0 0 8px;font-weight:800}
#ct-card h2{font-size:38px;margin:0 0 18px;font-weight:800;border-bottom:4px solid #A46C54;padding-bottom:8px}
#ct-card h3{font-size:22px;margin:0 0 8px;color:#A46C54;text-transform:uppercase;letter-spacing:.08em}
#ct-card p,#ct-card li{font-size:24px;line-height:1.4;margin:6px 0}
#ct-card .sub{font-size:26px;color:#8a6a5a}
#ct-card .fila{display:flex;gap:22px;flex-wrap:wrap;margin-top:14px}
#ct-card .caja{background:#fff;border:2px solid #D1C9C5;border-radius:18px;padding:16px 22px;flex:1;min-width:230px}
#ct-card .num{font-size:60px;font-weight:800;color:#A46C54;line-height:1}
#ct-card .peq{font-size:19px;color:#8a6a5a}
#ct-card table{border-collapse:collapse;width:100%;font-size:22px;margin-top:10px}
#ct-card th{background:#563B2D;color:#fff;padding:10px 14px;text-align:left}
#ct-card td{border:1px solid #D1C9C5;padding:9px 14px;background:#fff}
#ct-card .ok{color:#2D7A4A;font-weight:800}#ct-card .no{color:#B42318;font-weight:800}#ct-card .av{color:#8B6914;font-weight:800}
#ct-card code{font-family:Consolas,monospace;background:#F1ECE8;padding:1px 7px;border-radius:6px;font-size:.92em}
#ct-card pre{background:#2b211c;color:#f4ede7;padding:18px 22px;border-radius:14px;font-size:21px;line-height:1.5;margin:10px 0;white-space:pre-wrap}
#ct-card .nodo{display:inline-block;background:#fff;border:3px solid #A46C54;border-radius:14px;padding:10px 16px;font-size:21px;font-weight:700;opacity:0;animation:ctin .6s forwards}
#ct-card .nodo.k{border-color:#563B2D;background:#F7EFEA}#ct-card .nodo.q{border-color:#2D7A4A}
#ct-card .flecha{font-size:30px;color:#A46C54;margin:0 8px;opacity:0;animation:ctin .6s forwards}
@keyframes ctin{from{opacity:0;transform:translateY(8px)}to{opacity:1;transform:none}}
#ct-card .carril{margin:12px 0;padding:14px 18px;border-radius:18px;background:#fff;border:2px dashed #D1C9C5}`;

export async function tarjeta(page, html, ms = 4000) {
  await page.evaluate(([css, html]) => {
    document.getElementById("ct-card")?.remove();
    let st = document.getElementById("ct-card-css");
    if (!st) { st = document.createElement("style"); st.id = "ct-card-css"; document.head.appendChild(st); }
    st.textContent = css;
    const cur = document.getElementById("ct-cursor"); if (cur) cur.style.display = "none";
    const d = document.createElement("div"); d.id = "ct-card"; d.innerHTML = html; document.body.appendChild(d);
    requestAnimationFrame(() => d.classList.add("on"));
  }, [CSS, html]);
  await esperar(ms);
}
export async function quitarTarjeta(page, fundido = 500) {
  await page.evaluate(() => document.getElementById("ct-card")?.classList.remove("on")).catch(() => {});
  await esperar(fundido);
  await page.evaluate(() => { document.getElementById("ct-card")?.remove(); const c = document.getElementById("ct-cursor"); if (c) c.style.display = ""; }).catch(() => {});
}

const cod = (v) => (v === 200 ? `<span class="ok">200</span>` : v === 401 ? `<span class="av">401</span>` : v === 403 ? `<span class="no">403</span>` : v);
const delay = (i) => `style="animation-delay:${(i * 0.9).toFixed(1)}s"`;

export const T = {
  portada: () => `<h3>DSY1107 · Desarrollo Cloud Native I · Duoc UC</h3><h1>Come Tranqui</h1>
    <p class="sub">Ofertas y locales seguros para celiaquía, APLV, intolerancia a la lactosa y dieta vegana</p>
    <div class="fila"><div class="caja"><h3>El problema</h3><p>Mover datos de forma confiable y ver en tiempo real lo que pasa en la página, sin operar un broker propio.</p></div>
    <div class="caja"><h3>La decisión</h3><p><b>SQS</b> para el trabajo que se procesa una vez, <b>Kinesis</b> para el flujo masivo y <b>Firehose → S3</b> para el histórico.</p></div></div>
    <div class="fila"><div class="caja"><h3>Parte 1 · Evaluación 3</h3><p>Streaming masivo de datos</p></div><div class="caja"><h3>Parte 2 · Examen</h3><p>Los 3 usuarios: v1, v2 y v3</p></div></div>`,

  arquitectura: () => `<h2>Arquitectura: dos naturalezas de datos, dos servicios</h2>
    <div class="carril"><h3>SQS · trabajo discreto (se procesa una vez, con reintentos y DLQ)</h3>
      <span class="nodo" ${delay(0)}>EventBridge 06:00</span><span class="flecha" ${delay(1)}>→</span><span class="nodo" ${delay(1)}>Lambda scraper</span><span class="flecha" ${delay(2)}>→</span>
      <span class="nodo q" ${delay(2)}>SQS ofertas · locales (+ DLQ)</span><span class="flecha" ${delay(3)}>→</span><span class="nodo" ${delay(3)}>API Spring Boot</span><span class="flecha" ${delay(4)}>→</span><span class="nodo" ${delay(4)}>RDS PostgreSQL</span>
      <br><span class="peq" ${delay(4)}>Si el precio baja ≥ 20 %: SQS alertas → reglas → notificaciones a los usuarios</span></div>
    <div class="carril"><h3>Kinesis · flujo masivo (ordenado por usuario, releíble, varios lectores)</h3>
      <span class="nodo" ${delay(5)}>Navegador y backend</span><span class="flecha" ${delay(6)}>→</span><span class="nodo k" ${delay(6)}>Kinesis ct-actividad · 2 shards</span><span class="flecha" ${delay(7)}>→</span>
      <span class="nodo" ${delay(7)}>Consumidor por shard</span><span class="flecha" ${delay(8)}>→</span><span class="nodo" ${delay(8)}>Dashboard</span>
      <br><span class="nodo" style="margin-top:10px;animation-delay:9.5s">Firehose</span><span class="flecha" style="animation-delay:10s">→</span><span class="nodo" style="animation-delay:10.3s">S3 (histórico)</span>
      <span class="flecha" style="animation-delay:11s;margin-left:30px">anomalías →</span><span class="nodo q" style="animation-delay:11.3s">SQS alertas-admin</span></div>`,

  evidencia: () => { const d = D(); return `<h2>Resultados verificables en AWS</h2>
    <div class="fila"><div class="caja"><h3>Kinesis recibió</h3><div class="num">${n(d.kinesis.recibidos)}</div><p class="peq">registros · 0 con límite excedido</p></div>
    <div class="caja"><h3>Firehose entregó a S3</h3><div class="num">${n(d.firehose.entregadosS3)}</div><p class="peq">${d.kinesis.recibidos === d.firehose.entregadosS3 ? "registros · sin pérdidas" : `registros · ${n(d.kinesis.recibidos - d.firehose.entregadosS3)} aún en el buffer de 60 s`}</p></div>
    <div class="caja"><h3>Histórico en S3</h3><div class="num">${d.s3.objetos}</div><p class="peq">archivos JSON · ${(d.s3.bytes / 1e6).toFixed(1)} MB</p></div></div>
    <table><tr><th>Cola SQS</th><th>Mensajes enviados</th><th>Redrive</th><th>Visibilidad</th><th>DLQ</th></tr>
    ${d.sqs.map((q) => `<tr><td><code>${q.cola}</code></td><td>${n(q.enviados)}</td><td>${q.intentos} intentos</td><td>${q.visibilidad} s</td><td>${q.dlqMensajes} mensajes</td></tr>`).join("")}</table>
    <p class="peq">Lambda scraper: ${d.lambda.invocaciones} ejecución, ${d.lambda.errores} errores, ${d.lambda.duracionMaxS} s · Prueba de punta a punta: <b class="ok">${d.verificar.correctas} de ${d.verificar.total}</b> comprobaciones</p>`; },

  jwt: (c) => `<h2>Login OAuth 2.0 / OpenID Connect → JWT de Cognito</h2>
    <p>Google autentica; <b>Cognito</b> emite el token (código de autorización). Contenido del token (sin la firma):</p>
    <pre>{
  "email": "${c.email}",
  "cognito:groups": ${JSON.stringify(c.grupos)},
  "iss": "https://cognito-idp.us-east-1.amazonaws.com/&lt;pool&gt;",
  "token_use": "id",
  "exp": "${new Date(c.exp * 1000).toLocaleString("es-CL")}"
}</pre>
    <p>El grupo del token decide la versión: <b>sin grupo o user1 → v1</b> · <b>user2 → v2</b> · <b>admin → v3</b>. API Gateway y el backend validan este mismo token.</p>`,

  matriz: () => { const m = M(); const r = m.rutas.slice(1); const nom = { "/me": "GET /me", "/user/locales": "GET /user/locales", "/user/notificaciones": "GET /user/notificaciones", "/admin/mensajeria/colas": "GET /admin/mensajeria/colas", "/admin/dashboard/resumen": "GET /admin/dashboard/resumen" };
    return `<h2>Seguridad: quién puede qué (códigos HTTP reales)</h2>
    <table><tr><th>Ruta</th><th>Sin token</th><th>Token falso</th><th>v1 (user1)</th><th>v2 (user2)</th><th>v3 (admin)</th></tr>
    ${r.map((x) => `<tr><td><code>${nom[x]}</code></td><td>${cod(m.sinToken[x])}</td><td>${cod(m.tokenFalso[x])}</td><td>${cod(m.roles.user1.codigos[x])}</td><td>${cod(m.roles.user2.codigos[x])}</td><td>${cod(m.roles.admin.codigos[x])}</td></tr>`).join("")}</table>
    <p><span class="av">401</span> = sin sesión válida (lo rechaza API Gateway) · <span class="no">403</span> = sesión válida pero sin permiso (lo decide el backend) · <span class="ok">200</span> = permitido</p>
    <p class="peq">Medido con los tokens de las 3 cuentas reales. La web oculta lo que no corresponde, pero la seguridad la imponen API Gateway y el backend.</p>`; },

  api: () => { const d = D(); return `<h2>API Manager: API Gateway (HTTP API)</h2>
    <table><tr><th>Ruta</th><th>Autenticación</th></tr>
    ${d.apigw.rutas.map((r) => `<tr><td><code>${r.ruta}</code></td><td>${r.auth === "JWT" ? `<span class="ok">JWT de Cognito</span>` : `<span class="av">${r.auth === "NONE" ? "ninguna (pública / preflight CORS)" : r.auth}</span>`}</td></tr>`).join("")}</table>
    <p>Autorizador <code>${d.apigw.autorizador.nombre}</code> (${d.apigw.autorizador.tipo}) · origen: <code>${d.apigw.autorizador.origen}</code> · audiencia: el cliente de Cognito</p>`; },

  idaas: () => { const d = D(); return `<h2>IDaaS: Amazon Cognito (el tenant)</h2>
    <div class="fila"><div class="caja"><h3>User pool</h3><p><code>${d.cognito.pool}</code></p><p class="peq">${d.cognito.usuarios} usuarios registrados</p></div>
    <div class="caja"><h3>Cliente de la web</h3><p><code>${d.cognito.cliente}</code></p><p class="peq">público · flujo de código · scopes ${d.cognito.scopes.join(", ")}</p></div>
    <div class="caja"><h3>Proveedores</h3><p>${d.cognito.proveedores.join(" + ")}</p><p class="peq">Google federado con OIDC</p></div></div>
    <p>Grupos = roles: ${d.cognito.grupos.filter((g) => !g.startsWith("us-east")).map((g) => `<code>${g}</code>`).join(" · ")}</p>`; },

  despliegue: () => { const d = D(); return `<h2>Despliegue en la nube</h2>
    <div class="fila"><div class="caja"><h3>Frontend</h3><p>Vercel (24/7) y EC2 + Nginx</p><p class="peq">Next.js 16 · React 19</p></div>
    <div class="caja"><h3>Backend</h3><p>${d.ec2.map((e) => `<code>${e.nombre}</code> ${e.tipo} <span class="ok">${e.estado}</span>`).join("<br>")}</p></div>
    <div class="caja"><h3>Base de datos</h3><p>RDS ${d.rds.motor}</p><p class="peq">${d.rds.clase} · ${d.rds.discoGB} GB · cifrada · privada</p></div>
    <div class="caja"><h3>Scraper</h3><p>Lambda ${d.lambda.runtime}</p><p class="peq">${d.lambda.memoriaMB} MB · ${d.lambda.horario}</p></div></div>
    <p class="peq">Toda la infraestructura se crea con scripts de AWS CLI (<code>infra/00…06</code>): reproducible en una cuenta nueva.</p>`; },

  cierre: () => `<h2>Cierre: lo demostrado, el límite honesto y el siguiente paso</h2>
    <div class="fila"><div class="caja"><h3>Demostrado</h3><p>Scraper → SQS → API → RDS · Kinesis → dashboard y → S3 sin pérdidas · DLQ con falla definitiva · 3 versiones por rol con login real de Google</p></div>
    <div class="caja"><h3>Equivalencias con la pauta</h3><p>RabbitMQ → <b>SQS</b> · Kafka → <b>Kinesis</b> · Kafka-UI → panel <b>/ingenieria</b>.<br>Sin exchanges, sin docker-compose de brokers y sin consumer groups: sin confirmar con el docente.</p></div></div>
    <div class="fila"><div class="caja"><h3>Riesgos</h3><p>Dependencia de AWS · entrega «al menos una vez» (todo es idempotente) · 1.000 registros/s por shard · una sola instancia del consumidor</p></div>
    <div class="caja"><h3>Siguiente paso</h3><p>Kinesis bajo demanda y consulta del histórico en S3 con Athena; repartir shards con KCL si crece el tráfico</p></div></div>`,
};
