#!/usr/bin/env bash
# Cognito (el IDaaS / tenant): user pool, dominio del Hosted UI, cliente público, grupos y, si hay credenciales,
# el proveedor de identidad Google. Idempotente. Guarda los IDs en SSM (/cometranqui/cognito/*) para que
# 03-deploy-backend.sh, 05-apigateway.sh y el frontend los lean sin escribirlos a mano.
#
#   User pool        ComeTranquiUserPool (login por correo)
#   Dominio          https://cometranqui-<últimos 6 dígitos de la cuenta>.auth.us-east-1.amazoncognito.com
#   Cliente          ComeTranquiFrontendClient: público (sin secreto), flujo de código, scopes openid email profile
#   Grupos           admin, user1, user2  (el grupo viaja en el token como cognito:groups)
#   Google           se crea solo si existen GOOGLE_CLIENT_ID y GOOGLE_CLIENT_SECRET (variables de entorno o el archivo
#                    ~/.cometranqui-google.env, fuera del repositorio). Las claves nunca se escriben en el repo.
#
# Google exige registrar en su consola (Credenciales → ID de cliente OAuth → URI de redireccionamiento autorizados):
#   https://<dominio>.auth.us-east-1.amazoncognito.com/oauth2/idpresponse      (el script imprime la URL exacta)
#
# Uso: bash infra/04-cognito.sh [--pruebas | --sin-pruebas]
#   --pruebas      habilita ADMIN_USER_PASSWORD_AUTH en el cliente (solo para verificar con usuarios temporales)
#   --sin-pruebas  lo deshabilita (estado normal; es el valor por defecto)
source "$(dirname "$0")/comun.sh"

POOL_NAME="ComeTranquiUserPool"
CLIENT_NAME="ComeTranquiFrontendClient"
DOMINIO="${COGNITO_DOMAIN_PREFIX:-cometranqui-${ACCOUNT_ID: -6}}"
PRUEBAS=false
[[ " $* " == *" --pruebas "* ]] && PRUEBAS=true

if [[ -z "${GOOGLE_CLIENT_ID:-}" && -f "$HOME/.cometranqui-google.env" ]]; then
  set -a; source "$HOME/.cometranqui-google.env"; set +a
fi

log "1/5 User pool $POOL_NAME"
POOL_ID="$(aws cognito-idp list-user-pools --max-results 60 --query "UserPools[?Name=='$POOL_NAME'].Id | [0]" --output text)"
if [[ -z "$POOL_ID" || "$POOL_ID" == "None" ]]; then
  POOL_ID="$(aws cognito-idp create-user-pool --pool-name "$POOL_NAME" \
    --username-attributes email --auto-verified-attributes email \
    --mfa-configuration OFF --user-pool-tags Proyecto=cometranqui \
    --query UserPool.Id --output text)"
  echo "  + creado: $POOL_ID"
else
  echo "  = existente: $POOL_ID"
fi

log "2/5 Dominio $DOMINIO (Hosted UI clásico)"
if aws cognito-idp describe-user-pool --user-pool-id "$POOL_ID" --query UserPool.Domain --output text | grep -qx "$DOMINIO"; then
  echo "  = existente"
else
  aws cognito-idp create-user-pool-domain --domain "$DOMINIO" --user-pool-id "$POOL_ID" --managed-login-version 1 >/dev/null
  echo "  + creado"
fi
DOMINIO_URL="https://$DOMINIO.auth.$AWS_REGION.amazoncognito.com"

log "3/5 Proveedor Google"
GOOGLE_OK=false
if aws cognito-idp describe-identity-provider --user-pool-id "$POOL_ID" --provider-name Google >/dev/null 2>&1; then
  GOOGLE_OK=true
  echo "  = ya configurado"
elif [[ -n "${GOOGLE_CLIENT_ID:-}" && -n "${GOOGLE_CLIENT_SECRET:-}" ]]; then
  DETALLES="$(mktemp)"
  umask 077
  printf '{"client_id":"%s","client_secret":"%s","authorize_scopes":"openid email profile"}' \
    "$GOOGLE_CLIENT_ID" "$GOOGLE_CLIENT_SECRET" > "$DETALLES"
  aws cognito-idp create-identity-provider --user-pool-id "$POOL_ID" --provider-name Google --provider-type Google \
    --provider-details "file://$(ruta_cli "$DETALLES")" \
    --attribute-mapping email=email,name=name,picture=picture,username=sub >/dev/null
  rm -f "$DETALLES"
  GOOGLE_OK=true
  echo "  + creado con las credenciales de Google"
else
  echo "  - omitido: faltan GOOGLE_CLIENT_ID y GOOGLE_CLIENT_SECRET (ver el encabezado de este script)"
fi

log "4/5 Cliente $CLIENT_NAME"
FRONTEND_IP="$(cfg frontend/ip)"
CALLBACKS=("https://cometranqui.vercel.app/callback" "http://localhost:3000/callback")
LOGOUTS=("https://cometranqui.vercel.app" "http://localhost:3000")
if [[ -n "$FRONTEND_IP" && "$FRONTEND_IP" != "None" ]]; then
  CALLBACKS+=("https://$FRONTEND_IP/callback"); LOGOUTS+=("https://$FRONTEND_IP")
fi
IDPS=(COGNITO); $GOOGLE_OK && IDPS+=(Google)
FLUJOS=(ALLOW_REFRESH_TOKEN_AUTH ALLOW_USER_SRP_AUTH); $PRUEBAS && FLUJOS+=(ALLOW_ADMIN_USER_PASSWORD_AUTH)

CLIENT_ID="$(aws cognito-idp list-user-pool-clients --user-pool-id "$POOL_ID" --max-results 20 \
  --query "UserPoolClients[?ClientName=='$CLIENT_NAME'].ClientId | [0]" --output text)"
# update-user-pool-client reinicia lo que no se envíe: por eso se envían TODOS los parámetros en ambos casos
PARAMS=(--user-pool-id "$POOL_ID" --client-name "$CLIENT_NAME"
  --allowed-o-auth-flows code --allowed-o-auth-scopes openid email profile --allowed-o-auth-flows-user-pool-client
  --callback-urls "${CALLBACKS[@]}" --logout-urls "${LOGOUTS[@]}"
  --supported-identity-providers "${IDPS[@]}" --explicit-auth-flows "${FLUJOS[@]}"
  --access-token-validity 1 --id-token-validity 1 --refresh-token-validity 30
  --token-validity-units AccessToken=hours,IdToken=hours,RefreshToken=days
  --prevent-user-existence-errors ENABLED)
if [[ -z "$CLIENT_ID" || "$CLIENT_ID" == "None" ]]; then
  CLIENT_ID="$(aws cognito-idp create-user-pool-client "${PARAMS[@]}" --no-generate-secret \
    --query UserPoolClient.ClientId --output text)"
  echo "  + creado: $CLIENT_ID"
else
  aws cognito-idp update-user-pool-client "${PARAMS[@]}" --client-id "$CLIENT_ID" >/dev/null
  echo "  = actualizado: $CLIENT_ID"
fi
echo "  proveedores: ${IDPS[*]} · pruebas (ADMIN_USER_PASSWORD_AUTH): $PRUEBAS"

log "5/5 Grupos y configuración compartida"
for g in admin user1 user2; do
  if aws cognito-idp get-group --user-pool-id "$POOL_ID" --group-name "$g" >/dev/null 2>&1; then
    echo "  = $g"
  else
    aws cognito-idp create-group --user-pool-id "$POOL_ID" --group-name "$g" \
      --description "Come Tranqui: versión $([[ $g == admin ]] && echo 3 || echo ${g#user})" >/dev/null
    echo "  + $g"
  fi
done
cfg_set cognito/pool-id "$POOL_ID"
cfg_set cognito/client-id "$CLIENT_ID"
cfg_set cognito/domain-url "$DOMINIO_URL"
cfg_set cognito/issuer "https://cognito-idp.$AWS_REGION.amazonaws.com/$POOL_ID"

cat <<EOF

Cognito listo
  Pool:      $POOL_ID
  Cliente:   $CLIENT_ID
  Hosted UI: $DOMINIO_URL
EOF
if ! $GOOGLE_OK; then
  cat <<EOF

PENDIENTE — Google:
  1. Consola de Google Cloud → APIs y servicios → Credenciales → tu ID de cliente OAuth (aplicación web).
  2. En «URI de redireccionamiento autorizados» agrega EXACTAMENTE:
       $DOMINIO_URL/oauth2/idpresponse
  3. Guarda el ID de cliente y el secreto en $HOME/.cometranqui-google.env (fuera del repo):
       GOOGLE_CLIENT_ID=xxxx.apps.googleusercontent.com
       GOOGLE_CLIENT_SECRET=xxxx
  4. Vuelve a ejecutar:  bash infra/04-cognito.sh
EOF
fi
