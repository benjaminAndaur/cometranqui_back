#!/usr/bin/env bash
# Asigna a una persona a UNA versión (grupo de Cognito) buscándola por su correo de Google.
#   user1 → versión 1 · user2 → versión 2 · admin → versión 3 · ninguno → versión 1
#
# La persona debe haber iniciado sesión con Google al menos una vez: Cognito crea su usuario en el primer ingreso.
# Después de asignar el grupo, ella debe CERRAR SESIÓN y volver a entrar (los grupos viajan dentro del token).
#
# Uso:  bash infra/asignar-grupo.sh correo@gmail.com user2
#       bash infra/asignar-grupo.sh correo@gmail.com ninguno      (la quita de todos los grupos)
#       bash infra/asignar-grupo.sh --listar                      (muestra usuarios y sus grupos)
source "$(dirname "$0")/comun.sh"

POOL_ID="$(cfg cognito/pool-id)"
[[ -n "$POOL_ID" && "$POOL_ID" != "None" ]] || { echo "Falta Cognito: ejecuta antes 04-cognito.sh"; exit 1; }
GRUPOS=(admin user1 user2)

if [[ "${1:-}" == "--listar" ]]; then
  for u in $(aws cognito-idp list-users --user-pool-id "$POOL_ID" --query 'Users[].Username' --output text); do
    correo="$(aws cognito-idp admin-get-user --user-pool-id "$POOL_ID" --username "$u" \
      --query "UserAttributes[?Name=='email'].Value | [0]" --output text)"
    grupos="$(aws cognito-idp admin-list-groups-for-user --user-pool-id "$POOL_ID" --username "$u" \
      --query 'Groups[].GroupName' --output text)"
    printf '%-34s %-34s grupos: %s\n' "$correo" "${u:0:34}" "${grupos:-ninguno (versión 1)}"
  done
  exit 0
fi

CORREO="${1:?Uso: asignar-grupo.sh correo@gmail.com user1|user2|admin|ninguno}"
GRUPO="${2:?Falta el grupo: user1, user2, admin o ninguno}"
[[ "$GRUPO" == "ninguno" || " ${GRUPOS[*]} " == *" $GRUPO "* ]] || { echo "Grupo inválido: $GRUPO"; exit 1; }

USUARIOS="$(aws cognito-idp list-users --user-pool-id "$POOL_ID" --filter "email = \"$CORREO\"" --query 'Users[].Username' --output text)"
if [[ -z "$USUARIOS" ]]; then
  echo "No hay ningún usuario con el correo $CORREO."
  echo "Esa persona debe iniciar sesión con Google una vez (así Cognito crea su usuario) y luego repetir este comando."
  exit 1
fi
for u in $USUARIOS; do
  for g in "${GRUPOS[@]}"; do
    aws cognito-idp admin-remove-user-from-group --user-pool-id "$POOL_ID" --username "$u" --group-name "$g" >/dev/null 2>&1 || true
  done
  [[ "$GRUPO" != "ninguno" ]] && aws cognito-idp admin-add-user-to-group --user-pool-id "$POOL_ID" --username "$u" --group-name "$GRUPO"
  echo "  $CORREO (${u:0:30}) → $GRUPO"
done
echo "Listo. Debe cerrar sesión y volver a entrar para que el token traiga el grupo nuevo."
