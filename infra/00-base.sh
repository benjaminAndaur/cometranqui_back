#!/usr/bin/env bash
# Base de la cuenta (lo que en EP1 se armó a mano en la consola): llave SSH, grupos de seguridad y las EC2.
# Idempotente. Cada recurso se busca por nombre antes de crearlo.
#
#   Llave SSH        cometranqui-key  (el .pem se guarda en $SSH_KEY; si había uno de otra cuenta se respalda)
#   SG backend       22 solo desde tu IP; 8080 público (API Gateway no tiene IP fija; el backend valida el JWT igual)
#   SG frontend      22 solo desde tu IP; 80 y 443 públicos
#   EC2 backend      t3.micro, Amazon Linux 2023, Java 17, rol LabInstanceProfile, IP elástica
#   EC2 frontend     (opcional, --con-frontend) Node + Nginx con certificado autofirmado, IP elástica
#
# La IP elástica evita que la IP pública cambie cada vez que el Learner Lab detiene las EC2.
# Uso: bash infra/00-base.sh [--con-frontend]
source "$(dirname "$0")/comun.sh"

CON_FRONTEND=false
[[ " $* " == *" --con-frontend "* ]] && CON_FRONTEND=true
TIPO="${INSTANCE_TYPE:-t3.micro}"

VPC_ID="$(aws ec2 describe-vpcs --filters Name=isDefault,Values=true --query 'Vpcs[0].VpcId' --output text)"
MI_IP="$(mi_ip)/32"
AMI="$(aws ec2 describe-images --owners amazon \
  --filters 'Name=name,Values=al2023-ami-2023.*-kernel-*-x86_64' 'Name=state,Values=available' \
  --query 'sort_by(Images,&CreationDate)[-1].ImageId' --output text)"
echo "VPC $VPC_ID · AMI $AMI · tu IP $MI_IP"

log "1/4 Llave SSH $KEY_NAME"
if aws ec2 describe-key-pairs --key-names "$KEY_NAME" >/dev/null 2>&1; then
  echo "  = ya existe en esta cuenta"
else
  mkdir -p "$(dirname "$SSH_KEY")"
  [[ -f "$SSH_KEY" ]] && mv "$SSH_KEY" "$SSH_KEY.cuenta-anterior" && echo "  (respaldado el .pem anterior como .cuenta-anterior)"
  aws ec2 create-key-pair --key-name "$KEY_NAME" --query KeyMaterial --output text > "$SSH_KEY"
  chmod 600 "$SSH_KEY"
  echo "  + creada; .pem en $SSH_KEY"
fi

crear_sg() {
  local nombre="$1" descripcion="$2" id
  id="$(sg_por_nombre "$nombre")"
  if [[ "$id" == "None" ]]; then
    id="$(aws ec2 create-security-group --group-name "$nombre" --vpc-id "$VPC_ID" --description "$descripcion" \
      --query GroupId --output text)"
    aws ec2 create-tags --resources "$id" --tags Key=Name,Value="$nombre" Key=Proyecto,Value=cometranqui
  fi
  echo "$id"
}

log "2/4 Grupos de seguridad"
BACKEND_SG="$(crear_sg cometranqui-backend-sg 'Backend Come Tranqui')"
FRONTEND_SG="$(crear_sg cometranqui-frontend-sg 'Frontend Come Tranqui')"
abrir_puerto "$BACKEND_SG" 22 "$MI_IP" "ssh-admin"
abrir_puerto "$BACKEND_SG" 8080 "0.0.0.0/0" "api-gateway-y-pruebas"
abrir_puerto "$FRONTEND_SG" 22 "$MI_IP" "ssh-admin"
abrir_puerto "$FRONTEND_SG" 80 "0.0.0.0/0" "http"
abrir_puerto "$FRONTEND_SG" 443 "0.0.0.0/0" "https"

USERDATA_BACKEND="$(mktemp)"
cat > "$USERDATA_BACKEND" <<'EOF'
#!/bin/bash
dnf install -y java-17-amazon-corretto-headless
mkdir -p /opt/cometranqui /etc/cometranqui
chown ec2-user:ec2-user /opt/cometranqui
if [ ! -f /swapfile ]; then fallocate -l 1G /swapfile && chmod 600 /swapfile && mkswap /swapfile && swapon /swapfile && echo '/swapfile none swap sw 0 0' >> /etc/fstab; fi
touch /var/lib/cometranqui-listo
EOF

USERDATA_FRONTEND="$(mktemp)"
cat > "$USERDATA_FRONTEND" <<'EOF'
#!/bin/bash
dnf install -y nginx openssl nodejs20 nodejs20-npm || dnf install -y nginx openssl nodejs npm
if [ ! -f /swapfile ]; then fallocate -l 1536M /swapfile && chmod 600 /swapfile && mkswap /swapfile && swapon /swapfile && echo '/swapfile none swap sw 0 0' >> /etc/fstab; fi
mkdir -p /etc/nginx/ssl /home/ec2-user/cometranqui-frontend
openssl req -x509 -nodes -newkey rsa:2048 -days 365 -keyout /etc/nginx/ssl/key.pem -out /etc/nginx/ssl/cert.pem -subj "/CN=cometranqui"
cat > /etc/nginx/conf.d/cometranqui.conf <<'NGINX'
server { listen 80 default_server; return 301 https://$host$request_uri; }
server {
  listen 443 ssl default_server;
  ssl_certificate /etc/nginx/ssl/cert.pem;
  ssl_certificate_key /etc/nginx/ssl/key.pem;
  location / {
    proxy_pass http://127.0.0.1:3000;
    proxy_set_header Host $host;
    proxy_set_header X-Forwarded-Proto $scheme;
    proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
  }
}
NGINX
rm -f /etc/nginx/conf.d/default.conf
cat > /etc/systemd/system/cometranqui-frontend.service <<'UNIT'
[Unit]
Description=Come Tranqui Next.js
After=network-online.target
[Service]
User=ec2-user
WorkingDirectory=/home/ec2-user/cometranqui-frontend
ExecStart=/usr/bin/npm start -- -p 3000
Restart=always
RestartSec=5
[Install]
WantedBy=multi-user.target
UNIT
chown -R ec2-user:ec2-user /home/ec2-user/cometranqui-frontend
systemctl daemon-reload
systemctl enable --now nginx
# Arranca solo al encender la EC2 (el Learner Lab las apaga al cerrar la sesión); no se inicia aún: falta desplegar el código
systemctl enable cometranqui-frontend
touch /var/lib/cometranqui-listo
EOF

lanzar() {
  local nombre="$1" sg="$2" userdata="$3" id
  id="$(instancia_por_nombre "$nombre")"
  if [[ "$id" == "None" ]]; then
    id="$(aws ec2 run-instances --image-id "$AMI" --instance-type "$TIPO" --key-name "$KEY_NAME" \
      --security-group-ids "$sg" --iam-instance-profile Name="$INSTANCE_PROFILE" \
      --user-data "file://$(ruta_cli "$userdata")" \
      --block-device-mappings 'DeviceName=/dev/xvda,Ebs={VolumeSize=12,VolumeType=gp3}' \
      --tag-specifications "ResourceType=instance,Tags=[{Key=Name,Value=$nombre},{Key=Proyecto,Value=cometranqui}]" \
      --query 'Instances[0].InstanceId' --output text)"
    echo "  + $nombre ($id)" >&2
  else
    echo "  = $nombre ($id) ya existe" >&2
  fi
  echo "$id"
}

asociar_eip() {
  local id="$1" nombre="$2" ip
  ip="$(aws ec2 describe-addresses --filters "Name=tag:Name,Values=$nombre-eip" --query 'Addresses[0].PublicIp' --output text)"
  if [[ "$ip" == "None" ]]; then
    local alloc
    alloc="$(aws ec2 allocate-address --domain vpc --tag-specifications "ResourceType=elastic-ip,Tags=[{Key=Name,Value=$nombre-eip},{Key=Proyecto,Value=cometranqui}]" --query AllocationId --output text)"
    aws ec2 associate-address --instance-id "$id" --allocation-id "$alloc" >/dev/null
    ip="$(aws ec2 describe-addresses --allocation-ids "$alloc" --query 'Addresses[0].PublicIp' --output text)"
  fi
  echo "$ip"
}

log "3/4 Instancias EC2 ($TIPO)"
BACKEND_ID="$(lanzar "$BACKEND_NAME" "$BACKEND_SG" "$USERDATA_BACKEND")"
$CON_FRONTEND && FRONTEND_ID="$(lanzar "$FRONTEND_NAME" "$FRONTEND_SG" "$USERDATA_FRONTEND")"
rm -f "$USERDATA_BACKEND" "$USERDATA_FRONTEND"
aws ec2 wait instance-running --instance-ids "$BACKEND_ID" ${FRONTEND_ID:+$FRONTEND_ID}

log "4/4 IP elásticas"
BACKEND_IP="$(asociar_eip "$BACKEND_ID" "$BACKEND_NAME")"
cfg_set backend/ip "$BACKEND_IP"
echo "  backend:  $BACKEND_IP"
if $CON_FRONTEND; then
  FRONTEND_IP="$(asociar_eip "$FRONTEND_ID" "$FRONTEND_NAME")"
  cfg_set frontend/ip "$FRONTEND_IP"
  echo "  frontend: $FRONTEND_IP"
fi

cat <<EOF

Base lista. Siguiente:  bash infra/02-rds.sh   y   bash infra/04-cognito.sh
(el arranque de las EC2 instala Java/Node en ~2 min; 03-deploy-backend.sh espera a que terminen)
EOF
