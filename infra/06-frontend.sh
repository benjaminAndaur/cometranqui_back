#!/usr/bin/env bash
# Conecta el frontend con la cuenta AWS actual. Los tres valores (API Gateway, dominio de Cognito, cliente de Cognito)
# se leen de SSM, donde los dejaron 04-cognito.sh y 05-apigateway.sh:
#   1. .env.local del frontend en tu PC (respaldando el anterior).
#   2. EC2 del frontend: escribe .env.local en el servidor y despliega el commit actual (scripts/deploy-ec2.sh).
#   3. Vercel: actualiza las variables NEXT_PUBLIC_* de producción y despliega (cometranqui.vercel.app).
#
# Requisitos: 00-base.sh --con-frontend, 04-cognito.sh, 05-apigateway.sh; el repo del frontend en ../../ComeTranqui-Frontend
# (o FRONTEND_DIR); para Vercel, la CLI con sesión iniciada. El código se despliega desde HEAD: haz commit antes.
#
# Uso: bash infra/06-frontend.sh [--sin-ec2] [--sin-vercel]
source "$(dirname "$0")/comun.sh"

FRONTEND_DIR="${FRONTEND_DIR:-$REPO_DIR/../ComeTranqui-Frontend}"
opcion() { local x="$1"; shift; [[ " $* " == *" $x "* ]]; }
ARGS=("$@")
[[ -d "$FRONTEND_DIR" ]] || { echo "No encuentro el repo del frontend en $FRONTEND_DIR (define FRONTEND_DIR)"; exit 1; }

API_URL="$(cfg api/url)"
COGNITO_DOMAIN="$(cfg cognito/domain-url)"
CLIENT_ID="$(cfg cognito/client-id)"
FRONTEND_IP="$(cfg frontend/ip)"
for v in API_URL COGNITO_DOMAIN CLIENT_ID; do
  [[ -n "${!v}" && "${!v}" != "None" ]] || { echo "Falta $v en SSM: ejecuta antes 04-cognito.sh y 05-apigateway.sh"; exit 1; }
done
ENV_CONTENIDO="NEXT_PUBLIC_API_URL=$API_URL
NEXT_PUBLIC_COGNITO_DOMAIN=$COGNITO_DOMAIN
NEXT_PUBLIC_COGNITO_CLIENT_ID=$CLIENT_ID"

log "1/3 .env.local en $FRONTEND_DIR"
[[ -f "$FRONTEND_DIR/.env.local" ]] && ! grep -q "$API_URL" "$FRONTEND_DIR/.env.local" \
  && cp "$FRONTEND_DIR/.env.local" "$FRONTEND_DIR/.env.local.cuenta-anterior" && echo "  (respaldado el anterior como .env.local.cuenta-anterior)"
printf '%s\n' "$ENV_CONTENIDO" > "$FRONTEND_DIR/.env.local"
echo "  API: $API_URL"

if ! opcion --sin-ec2 "${ARGS[@]}"; then
  log "2/3 Frontend en EC2 ($FRONTEND_IP)"
  for i in $(seq 1 30); do
    ssh_a "$FRONTEND_IP" 'test -f /var/lib/cometranqui-listo' 2>/dev/null && break
    sleep 10
  done
  printf '%s\n' "$ENV_CONTENIDO" | ssh_a "$FRONTEND_IP" 'cat > /home/ec2-user/cometranqui-frontend/.env.local'
  (cd "$FRONTEND_DIR" && FRONTEND_HOST="$FRONTEND_IP" SSH_KEY="$SSH_KEY" bash scripts/deploy-ec2.sh)
  echo "  https://$FRONTEND_IP  (certificado autofirmado: el navegador pedirá confirmar)"
fi

if ! opcion --sin-vercel "${ARGS[@]}"; then
  log "3/3 Vercel (producción)"
  command -v vercel >/dev/null 2>&1 || { echo "  Falta la CLI de Vercel (npm i -g vercel)"; exit 1; }
  (cd "$FRONTEND_DIR" && {
    for par in "NEXT_PUBLIC_API_URL=$API_URL" "NEXT_PUBLIC_COGNITO_DOMAIN=$COGNITO_DOMAIN" "NEXT_PUBLIC_COGNITO_CLIENT_ID=$CLIENT_ID"; do
      nombre="${par%%=*}"; valor="${par#*=}"
      vercel env rm "$nombre" production --yes >/dev/null 2>&1 || true
      printf '%s' "$valor" | vercel env add "$nombre" production >/dev/null
      echo "  $nombre actualizada"
    done
    node scripts/actualizar-respaldo.mjs || echo "  (sin respaldo nuevo: la API no respondió)"
    vercel deploy --prod --yes 2>&1 | tail -3
  })
fi

cat <<EOF

Frontend conectado a la cuenta actual
  Vercel:   https://cometranqui.vercel.app
  EC2:      https://$FRONTEND_IP
  Cognito:  $COGNITO_DOMAIN
EOF
