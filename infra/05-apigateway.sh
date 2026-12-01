#!/usr/bin/env bash
# API Gateway HTTP API (el API Manager): expone el backend de EC2 y valida el JWT de Cognito antes de dejar pasar.
# Idempotente: busca la API por nombre y vuelve a escribir rutas, integraciones y autorizador.
#
#   Ruta                     Autenticación        Destino en el backend
#   ANY /public/{proxy+}     ninguna              http://<IP backend>:8080/api/public/{proxy}
#   ANY /user/{proxy+}       JWT (Cognito)        http://<IP backend>:8080/api/user/{proxy}
#   ANY /admin/{proxy+}      JWT (Cognito)        http://<IP backend>:8080/api/admin/{proxy}
#   GET /me                  JWT (Cognito)        http://<IP backend>:8080/api/me
#   OPTIONS (user, admin, me) ninguna             preflight de CORS (el navegador no envía token)
#
# El backend vuelve a validar el JWT y el rol (ADMIN, USER2): API Gateway solo filtra la entrada.
# Necesita: 00-base.sh (IP del backend) y 04-cognito.sh (pool y cliente). Guarda /cometranqui/api/{id,url} en SSM.
# Uso: bash infra/05-apigateway.sh
source "$(dirname "$0")/comun.sh"

API_NAME="ComeTranquiApiGateway"
BACKEND_IP="$(cfg backend/ip)"
POOL_ID="$(cfg cognito/pool-id)"
CLIENT_ID="$(cfg cognito/client-id)"
FRONTEND_IP="$(cfg frontend/ip)"
for v in BACKEND_IP POOL_ID CLIENT_ID; do
  [[ -n "${!v}" && "${!v}" != "None" ]] || { echo "Falta $v: ejecuta antes 00-base.sh y 04-cognito.sh"; exit 1; }
done

ORIGENES='"https://cometranqui.vercel.app","http://localhost:3000"'
[[ -n "$FRONTEND_IP" && "$FRONTEND_IP" != "None" ]] && ORIGENES="$ORIGENES,\"https://$FRONTEND_IP\""
CORS="$(mktemp)"
cat > "$CORS" <<EOF
{"AllowOrigins":[$ORIGENES],
 "AllowMethods":["GET","POST","PUT","PATCH","DELETE","OPTIONS"],
 "AllowHeaders":["authorization","content-type"],
 "AllowCredentials":true,"MaxAge":3600}
EOF

log "1/4 API $API_NAME"
API_ID="$(aws apigatewayv2 get-apis --query "Items[?Name=='$API_NAME'].ApiId | [0]" --output text)"
if [[ -z "$API_ID" || "$API_ID" == "None" ]]; then
  API_ID="$(aws apigatewayv2 create-api --name "$API_NAME" --protocol-type HTTP \
    --cors-configuration "file://$(ruta_cli "$CORS")" --tags Proyecto=cometranqui --query ApiId --output text)"
  echo "  + creada: $API_ID"
else
  aws apigatewayv2 update-api --api-id "$API_ID" --cors-configuration "file://$(ruta_cli "$CORS")" >/dev/null
  echo "  = existente: $API_ID (CORS actualizado)"
fi
rm -f "$CORS"

log "2/4 Autorizador JWT (Cognito)"
AUTH_ID="$(aws apigatewayv2 get-authorizers --api-id "$API_ID" --query "Items[?Name=='CognitoAuthorizer'].AuthorizerId | [0]" --output text)"
ISSUER="https://cognito-idp.$AWS_REGION.amazonaws.com/$POOL_ID"
if [[ -z "$AUTH_ID" || "$AUTH_ID" == "None" ]]; then
  AUTH_ID="$(aws apigatewayv2 create-authorizer --api-id "$API_ID" --name CognitoAuthorizer --authorizer-type JWT \
    --identity-source '$request.header.Authorization' \
    --jwt-configuration "Audience=$CLIENT_ID,Issuer=$ISSUER" --query AuthorizerId --output text)"
  echo "  + creado: $AUTH_ID"
else
  aws apigatewayv2 update-authorizer --api-id "$API_ID" --authorizer-id "$AUTH_ID" \
    --jwt-configuration "Audience=$CLIENT_ID,Issuer=$ISSUER" >/dev/null
  echo "  = actualizado: $AUTH_ID"
fi

log "3/4 Rutas e integraciones hacia http://$BACKEND_IP:8080"
# Borra y recrea: más simple que reconciliar, y deja la API idéntica en cualquier cuenta
for r in $(aws apigatewayv2 get-routes --api-id "$API_ID" --query 'Items[].RouteId' --output text); do
  aws apigatewayv2 delete-route --api-id "$API_ID" --route-id "$r"
done
for i in $(aws apigatewayv2 get-integrations --api-id "$API_ID" --query 'Items[].IntegrationId' --output text); do
  aws apigatewayv2 delete-integration --api-id "$API_ID" --integration-id "$i"
done

ruta() {   # ruta "ANY /user/{proxy+}" "/api/user/{proxy}" jwt|none
  local clave="$1" destino="$2" auth="$3" integ
  integ="$(aws apigatewayv2 create-integration --api-id "$API_ID" --integration-type HTTP_PROXY \
    --integration-method ANY --integration-uri "http://$BACKEND_IP:8080$destino" \
    --payload-format-version 1.0 --timeout-in-millis 29000 --query IntegrationId --output text)"
  if [[ "$auth" == "jwt" ]]; then
    aws apigatewayv2 create-route --api-id "$API_ID" --route-key "$clave" --target "integrations/$integ" \
      --authorization-type JWT --authorizer-id "$AUTH_ID" >/dev/null
  else
    aws apigatewayv2 create-route --api-id "$API_ID" --route-key "$clave" --target "integrations/$integ" \
      --authorization-type NONE >/dev/null
  fi
  echo "  + $clave -> $destino ($auth)"
}
ruta "ANY /public/{proxy+}" "/api/public/{proxy}" none
ruta "ANY /user/{proxy+}"   "/api/user/{proxy}"   jwt
ruta "ANY /admin/{proxy+}"  "/api/admin/{proxy}"  jwt
ruta "GET /me"              "/api/me"             jwt
# Preflight de CORS: el navegador lo envía SIN token y exige un 2xx. Como «ANY» también captura OPTIONS (y exigiría JWT),
# se declaran rutas OPTIONS explícitas sin autenticación; son más específicas y tienen prioridad sobre ANY.
ruta "OPTIONS /user/{proxy+}"  "/api/user/{proxy}"  none
ruta "OPTIONS /admin/{proxy+}" "/api/admin/{proxy}" none
ruta "OPTIONS /me"             "/api/me"            none

log "4/4 Etapa \$default con despliegue automático"
if aws apigatewayv2 get-stage --api-id "$API_ID" --stage-name '$default' >/dev/null 2>&1; then
  echo "  = existente"
else
  aws apigatewayv2 create-stage --api-id "$API_ID" --stage-name '$default' --auto-deploy >/dev/null
  echo "  + creada"
fi
URL="https://$API_ID.execute-api.$AWS_REGION.amazonaws.com"
cfg_set api/id "$API_ID"
cfg_set api/url "$URL"

cat <<EOF

API Gateway listo: $URL
  Sin token:   curl -i $URL/user/locales      -> 401 (lo rechaza API Gateway)
  Público:     curl -i $URL/public/health     -> 200 (cuando el backend esté desplegado)
EOF
