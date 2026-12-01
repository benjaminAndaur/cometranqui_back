#!/usr/bin/env bash
# Prueba de humo de punta a punta contra la cuenta AWS actual (sin Google ni navegador).
#
# Crea 3 usuarios temporales en Cognito (uno por grupo: user1, user2, admin), obtiene sus tokens reales y verifica:
#   - API Gateway: ruta pública, rechazo 401 sin token, CORS (un solo encabezado Access-Control-Allow-Origin)
#   - Roles: lo que ve y lo que NO ve cada versión (200 / 403) y que /api/me informe la versión correcta
#   - SQS: el scraper ya cargó ofertas y locales, y las DLQ están vacías
#   - Kinesis: eventos simulados llegan al dashboard, los shards leen y el atraso se mide
#   - DLQ: un mensaje inválido termina en la DLQ como falla DEFINITIVA con su motivo
#   - Firehose: aparecen archivos JSON en S3
# Al terminar borra los usuarios temporales y vuelve a deshabilitar el flujo de pruebas del cliente de Cognito.
#
# Uso: bash infra/verificar.sh [--sin-s3]     (--sin-s3 omite la espera de Firehose, ~1-2 min)
source "$(dirname "$0")/comun.sh"

API="$(cfg api/url)"
POOL_ID="$(cfg cognito/pool-id)"
CLIENT_ID="$(cfg cognito/client-id)"
BUCKET="ct-actividad-$ACCOUNT_ID"
[[ -n "$API" && -n "$POOL_ID" && -n "$CLIENT_ID" ]] || { echo "Faltan API Gateway o Cognito (ejecuta 04 y 05)"; exit 1; }

OK=0; FALLOS=0
chequeo() {   # chequeo "descripción" esperado obtenido
  if [[ "$2" == "$3" ]]; then printf '  \033[32m✔\033[0m %s\n' "$1"; OK=$((OK+1))
  else printf '  \033[31m✘\033[0m %s  (esperado: %s, obtenido: %s)\n' "$1" "$2" "$3"; FALLOS=$((FALLOS+1)); fi
}
chequeo_mayor() {   # chequeo_mayor "descripción" mínimo obtenido
  if [[ "$3" =~ ^[0-9]+$ && "$3" -ge "$2" ]]; then printf '  \033[32m✔\033[0m %s (%s)\n' "$1" "$3"; OK=$((OK+1))
  else printf '  \033[31m✘\033[0m %s  (esperado ≥ %s, obtenido: %s)\n' "$1" "$2" "$3"; FALLOS=$((FALLOS+1)); fi
}
estado() { curl -s -m 25 -o /dev/null -w '%{http_code}' "$@"; }
json() { python -c "import json,sys; d=json.load(sys.stdin); print($1)" 2>/dev/null || echo "?"; }

USUARIOS=(user1 user2 admin)
declare -A TOKEN
limpiar() {
  log "Limpieza: usuarios temporales y flujo de pruebas"
  for g in "${USUARIOS[@]}"; do
    aws cognito-idp admin-delete-user --user-pool-id "$POOL_ID" --username "verificacion-$g@example.com" >/dev/null 2>&1 || true
  done
  bash "$INFRA_DIR/04-cognito.sh" --sin-pruebas >/dev/null 2>&1 && echo "  cliente de Cognito sin ADMIN_USER_PASSWORD_AUTH"
}
trap limpiar EXIT

log "0/7 Usuarios temporales con tokens reales de Cognito"
bash "$INFRA_DIR/04-cognito.sh" --pruebas >/dev/null
for g in "${USUARIOS[@]}"; do
  u="verificacion-$g@example.com"
  clave="Aa1!$(openssl rand -base64 18 | tr -dc 'A-Za-z0-9' | head -c 14)"
  aws cognito-idp admin-delete-user --user-pool-id "$POOL_ID" --username "$u" >/dev/null 2>&1 || true
  aws cognito-idp admin-create-user --user-pool-id "$POOL_ID" --username "$u" --message-action SUPPRESS \
    --user-attributes Name=email,Value="$u" Name=email_verified,Value=true >/dev/null
  aws cognito-idp admin-set-user-password --user-pool-id "$POOL_ID" --username "$u" --password "$clave" --permanent
  aws cognito-idp admin-add-user-to-group --user-pool-id "$POOL_ID" --username "$u" --group-name "$g"
  TOKEN[$g]="$(aws cognito-idp admin-initiate-auth --user-pool-id "$POOL_ID" --client-id "$CLIENT_ID" \
    --auth-flow ADMIN_USER_PASSWORD_AUTH --auth-parameters "USERNAME=$u,PASSWORD=$clave" \
    --query AuthenticationResult.AccessToken --output text)"
  echo "  + $g: token obtenido"
done
get() { local g="$1"; shift; curl -s -m 25 -H "Authorization: Bearer ${TOKEN[$g]}" "$@"; }
code() { local g="$1"; shift; estado -H "Authorization: Bearer ${TOKEN[$g]}" "$@"; }

log "1/7 API Gateway y CORS"
ORIGEN=https://cometranqui.vercel.app
chequeo "GET /public/health" 200 "$(estado "$API/public/health")"
chequeo "GET /user/locales sin token → 401 (lo rechaza API Gateway)" 401 "$(estado "$API/user/locales")"
chequeo "GET /admin/dashboard/resumen sin token → 401" 401 "$(estado "$API/admin/dashboard/resumen")"
chequeo "Token falso → 401" 401 "$(estado -H 'Authorization: Bearer abc.def.ghi' "$API/user/locales")"
chequeo "Preflight de /user desde Vercel → 2xx" 2 "$(estado -X OPTIONS -H "Origin: $ORIGEN" -H 'Access-Control-Request-Method: GET' -H 'Access-Control-Request-Headers: authorization' "$API/user/locales" | cut -c1)"
encabezados() { curl -s -m 25 -D - -o /dev/null "$@" 2>/dev/null | tr -d '' || true; }
cuenta_cors() { local n; n="$(grep -ci '^access-control-allow-origin' <<<"$1" || true)"; echo "${n:-0}"; }
chequeo "Un solo Access-Control-Allow-Origin en una respuesta normal" 1 "$(cuenta_cors "$(encabezados -H "Origin: $ORIGEN" "$API/public/health")")"
chequeo "Un solo Access-Control-Allow-Origin en el preflight" 1 "$(cuenta_cors "$(encabezados -X OPTIONS -H "Origin: $ORIGEN" -H 'Access-Control-Request-Method: GET' -H 'Access-Control-Request-Headers: authorization' "$API/admin/dashboard/resumen")")"
chequeo "Preflight de /admin desde Vercel → 2xx" 2 "$(estado -X OPTIONS -H "Origin: $ORIGEN" -H 'Access-Control-Request-Method: GET' -H 'Access-Control-Request-Headers: authorization' "$API/admin/dashboard/resumen" | cut -c1)"

log "2/7 Roles: qué ve cada versión"
chequeo "user1  GET /me → versión 1" 1 "$(get user1 "$API/me" | json "d['version']")"
chequeo "user1  GET /user/locales (v1) → 200" 200 "$(code user1 "$API/user/locales")"
chequeo "user1  GET /user/notificaciones (v2) → 403" 403 "$(code user1 "$API/user/notificaciones")"
chequeo "user1  GET /admin/dashboard/resumen → 403" 403 "$(code user1 "$API/admin/dashboard/resumen")"
chequeo "user2  GET /me → versión 2" 2 "$(get user2 "$API/me" | json "d['version']")"
chequeo "user2  GET /user/notificaciones → 200" 200 "$(code user2 "$API/user/notificaciones")"
chequeo "user2  GET /admin/mensajeria/colas → 403 (no ve colas)" 403 "$(code user2 "$API/admin/mensajeria/colas")"
chequeo "user2  GET /admin/dashboard/resumen → 403" 403 "$(code user2 "$API/admin/dashboard/resumen")"
chequeo "admin  GET /me → versión 3" 3 "$(get admin "$API/me" | json "d['version']")"
chequeo "admin  GET /admin/dashboard/resumen → 200" 200 "$(code admin "$API/admin/dashboard/resumen")"
chequeo "admin  GET /admin/mensajeria/colas → 200" 200 "$(code admin "$API/admin/mensajeria/colas")"

log "3/7 SQS: el scraper cargó datos y las DLQ están vacías"
chequeo_mayor "ofertas en la base" 1 "$(curl -s -m 25 "$API/public/ofertas?size=1" | json "d['totalElementos']")"
chequeo_mayor "locales en la base" 1 "$(curl -s -m 25 "$API/public/locales?size=1" | json "d['totalElementos']")"
chequeo "colas del panel (4 + 4 DLQ)" 8 "$(get admin "$API/admin/mensajeria/colas" | json "len(d)")"
chequeo "mensajes en DLQ de ofertas" 0 "$(get admin "$API/admin/mensajeria/colas" | json "[c['visibles'] for c in d if c['nombre']=='ct-ofertas-ingesta-dlq'][0]")"

log "4/7 Kinesis: actividad → dashboard"
chequeo "POST /public/actividad anónimo → 202" 202 "$(estado -X POST -H 'Content-Type: application/json' -d '{"eventos":[{"tipo":"PAGE_VIEW","sesion":"verificar","datos":{"pagina":"/"}}]}' "$API/public/actividad")"
chequeo "Login falso rechazado (tipo LOGIN sin sesión no se registra) → 202" 202 "$(estado -X POST -H 'Content-Type: application/json' -d '{"eventos":[{"tipo":"LOGIN","sesion":"verificar"}]}' "$API/public/actividad")"
chequeo "Tipo no permitido → 400" 400 "$(estado -X POST -H 'Content-Type: application/json' -d '{"eventos":[{"tipo":"HACK","sesion":"x"}]}' "$API/public/actividad")"
ANTES="$(get admin "$API/admin/dashboard/resumen" | json "d['eventosTotales']")"
chequeo "POST /admin/dashboard/simular?n=500 → 202" 202 "$(code admin -X POST "$API/admin/dashboard/simular?n=500")"
echo "  esperando a que los eventos crucen Kinesis → consumidor → base (hasta 60 s)…"
for i in $(seq 1 12); do
  DESPUES="$(get admin "$API/admin/dashboard/resumen" | json "d['eventosTotales']")"
  [[ "$DESPUES" =~ ^[0-9]+$ && "$ANTES" =~ ^[0-9]+$ && $((DESPUES - ANTES)) -ge 500 ]] && break
  sleep 5
done
chequeo_mayor "eventos nuevos en el dashboard" 500 "$(( ${DESPUES:-0} - ${ANTES:-0} ))"
SALUD="$(get admin "$API/admin/dashboard/salud")"
chequeo "stream ct-actividad ACTIVE" ACTIVE "$(echo "$SALUD" | json "d['stream']['estado']")"
chequeo "shards con lectura" 2 "$(echo "$SALUD" | json "len([s for s in d['shards'] if s['registrosLeidos']>0])")"
echo "  atraso por shard (ms): $(echo "$SALUD" | json "[s['millisBehindLatest'] for s in d['shards']]")"

log "5/7 DLQ: mensaje inválido → falla definitiva"
chequeo "enviar mensaje inválido a ct-ofertas-ingesta → 201" 201 "$(code admin -X POST -H 'Content-Type: application/json' -d '{"cuerpo":"{\"supermercado\":\"JUMBO\",\"sku\":\"verificar\"}"}' "$API/admin/mensajeria/colas/ct-ofertas-ingesta/mensajes")"
echo "  esperando al consumidor (hasta 40 s)…"
for i in $(seq 1 8); do
  DLQ="$(get admin "$API/admin/mensajeria/colas/ct-ofertas-ingesta-dlq/mensajes")"
  [[ "$(echo "$DLQ" | json "len(d)")" -ge 1 ]] 2>/dev/null && break
  sleep 5
done
chequeo "mensaje en la DLQ" 1 "$(echo "$DLQ" | json "len(d)")"
chequeo "clasificado como DEFINITIVA" DEFINITIVA "$(echo "$DLQ" | json "d[0]['tipoFalla']")"
echo "  motivo: $(echo "$DLQ" | json "d[0]['error'][:110]")"
ID="$(echo "$DLQ" | json "d[0]['id']")"
chequeo "descartar el mensaje de prueba → 204" 204 "$(code admin -X DELETE "$API/admin/mensajeria/colas/ct-ofertas-ingesta-dlq/mensajes/$ID")"

log "6/7 Alertas al administrador (SQS ct-alertas-admin)"
chequeo_mayor "alertas registradas por el detector" 1 "$(get admin "$API/admin/dashboard/alertas" | json "len(d)")"

if [[ " $* " != *" --sin-s3 "* ]]; then
  log "7/7 Firehose → S3 (hasta 150 s)"
  N=0
  for i in $(seq 1 15); do
    N="$(aws s3 ls "s3://$BUCKET/actividad/" --recursive 2>/dev/null | wc -l | tr -d ' ')"
    [[ "$N" -ge 1 ]] && break
    sleep 10
  done
  chequeo_mayor "archivos JSON en s3://$BUCKET/actividad/" 1 "$N"
fi

echo
if [[ $FALLOS -eq 0 ]]; then printf '\033[1;32mTodo bien: %d comprobaciones correctas.\033[0m\n' "$OK"
else printf '\033[1;31m%d comprobación(es) fallaron, %d correctas.\033[0m\n' "$FALLOS" "$OK"; fi
exit $((FALLOS > 0))
