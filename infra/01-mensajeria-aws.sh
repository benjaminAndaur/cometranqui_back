#!/usr/bin/env bash
# Crea (idempotente) la mensajería administrada que reemplaza a Kafka:
#
#   SQS (trabajo discreto, procesado una vez, con DLQ nativa):
#     ct-ofertas-ingesta  -> ct-ofertas-ingesta-dlq   Lambda scraper -> backend (ofertas)
#     ct-locales-ingesta  -> ct-locales-ingesta-dlq   Lambda scraper -> backend (locales)
#     ct-alertas          -> ct-alertas-dlq           bajas de precio -> enrutador de notificaciones
#     ct-alertas-admin    -> ct-alertas-admin-dlq     anomalías del stream -> feed del dashboard
#   Cada cola: long polling 20 s, visibility 60 s, retención 4 días, redrive maxReceiveCount=3.
#   Cada DLQ: retención 14 días (tiempo de sobra para revisar y reprocesar).
#
#   Kinesis Data Streams (actividad del sitio, volumen alto, ordenada por usuario, releíble):
#     ct-actividad: aprovisionado, 2 shards (2 MB/s y 2000 registros/s de escritura), retención 24 h.
#   Firehose ct-actividad-s3: lee ct-actividad y archiva JSON Lines en S3 (actividad/año/mes/día/hora/).
#
# Learner Lab: no se pueden crear roles, así que Firehose usa LabRole. Credenciales en ~/.aws/credentials.
# Uso: bash infra/01-mensajeria-aws.sh
source "$(dirname "$0")/comun.sh"

COLAS=(ct-ofertas-ingesta ct-locales-ingesta ct-alertas ct-alertas-admin)
MAX_RECEPCIONES=3

log "1/3 Colas SQS con DLQ y redrive"
for cola in "${COLAS[@]}"; do
  dlq="$cola-dlq"
  DLQ_URL="$(aws sqs create-queue --queue-name "$dlq" \
    --attributes MessageRetentionPeriod=1209600 --query QueueUrl --output text)"
  DLQ_ARN="$(aws sqs get-queue-attributes --queue-url "$DLQ_URL" --attribute-names QueueArn \
    --query Attributes.QueueArn --output text)"
  ATRIBUTOS="$(mktemp)"
  cat > "$ATRIBUTOS" <<EOF
{
  "VisibilityTimeout": "60",
  "MessageRetentionPeriod": "345600",
  "ReceiveMessageWaitTimeSeconds": "20",
  "RedrivePolicy": "{\"deadLetterTargetArn\":\"$DLQ_ARN\",\"maxReceiveCount\":\"$MAX_RECEPCIONES\"}"
}
EOF
  URL="$(aws sqs get-queue-url --queue-name "$cola" --query QueueUrl --output text 2>/dev/null || true)"
  if [[ -z "$URL" || "$URL" == "None" ]]; then
    URL="$(aws sqs create-queue --queue-name "$cola" --attributes "file://$(ruta_cli "$ATRIBUTOS")" \
      --query QueueUrl --output text)"
    echo "  + $cola (DLQ $dlq)"
  else
    aws sqs set-queue-attributes --queue-url "$URL" --attributes "file://$(ruta_cli "$ATRIBUTOS")"
    echo "  = $cola ya existía; atributos actualizados"
  fi
  rm -f "$ATRIBUTOS"
done

log "2/3 Kinesis Data Stream $KINESIS_STREAM"
if aws kinesis describe-stream-summary --stream-name "$KINESIS_STREAM" >/dev/null 2>&1; then
  echo "  = ya existe"
else
  aws kinesis create-stream --stream-name "$KINESIS_STREAM" --shard-count 2 \
    --stream-mode-details StreamMode=PROVISIONED
  echo "  + creado con 2 shards; esperando ACTIVE"
fi
aws kinesis wait stream-exists --stream-name "$KINESIS_STREAM"
STREAM_ARN="$(aws kinesis describe-stream-summary --stream-name "$KINESIS_STREAM" \
  --query StreamDescriptionSummary.StreamARN --output text)"
echo "  $STREAM_ARN"

log "3/3 Bucket S3 + Firehose $FIREHOSE_NAME"
BUCKET="${ACTIVIDAD_BUCKET:-ct-actividad-$ACCOUNT_ID}"
if aws s3api head-bucket --bucket "$BUCKET" 2>/dev/null; then
  echo "  = bucket $BUCKET ya existe"
else
  if [[ "$AWS_REGION" == "us-east-1" ]]; then
    aws s3api create-bucket --bucket "$BUCKET" >/dev/null
  else
    aws s3api create-bucket --bucket "$BUCKET" --create-bucket-configuration LocationConstraint="$AWS_REGION" >/dev/null
  fi
  aws s3api put-public-access-block --bucket "$BUCKET" --public-access-block-configuration \
    BlockPublicAcls=true,IgnorePublicAcls=true,BlockPublicPolicy=true,RestrictPublicBuckets=true
  aws s3api put-bucket-encryption --bucket "$BUCKET" --server-side-encryption-configuration \
    '{"Rules":[{"ApplyServerSideEncryptionByDefault":{"SSEAlgorithm":"AES256"}}]}'
  echo "  + bucket privado y cifrado: $BUCKET"
fi

if aws firehose describe-delivery-stream --delivery-stream-name "$FIREHOSE_NAME" >/dev/null 2>&1; then
  echo "  = Firehose ya existe"
else
  DESTINO="$(mktemp)"
  cat > "$DESTINO" <<EOF
{
  "RoleARN": "$LAB_ROLE_ARN",
  "BucketARN": "arn:aws:s3:::$BUCKET",
  "Prefix": "actividad/year=!{timestamp:yyyy}/month=!{timestamp:MM}/day=!{timestamp:dd}/hour=!{timestamp:HH}/",
  "ErrorOutputPrefix": "errores/!{firehose:error-output-type}/year=!{timestamp:yyyy}/month=!{timestamp:MM}/day=!{timestamp:dd}/",
  "BufferingHints": {"SizeInMBs": 1, "IntervalInSeconds": 60},
  "CompressionFormat": "UNCOMPRESSED",
  "ProcessingConfiguration": {
    "Enabled": true,
    "Processors": [{"Type": "AppendDelimiterToRecord",
                    "Parameters": [{"ParameterName": "Delimiter", "ParameterValue": "\\\\n"}]}]
  }
}
EOF
  aws firehose create-delivery-stream --delivery-stream-name "$FIREHOSE_NAME" \
    --delivery-stream-type KinesisStreamAsSource \
    --kinesis-stream-source-configuration "KinesisStreamARN=$STREAM_ARN,RoleARN=$LAB_ROLE_ARN" \
    --extended-s3-destination-configuration "file://$(ruta_cli "$DESTINO")" >/dev/null
  rm -f "$DESTINO"
  echo "  + Firehose creado (tarda ~1 min en quedar ACTIVE; lee desde LATEST)"
fi

cat <<EOF

Mensajería lista
  Colas:     ${COLAS[*]}  (+ sus -dlq)
  Stream:    $KINESIS_STREAM (2 shards)
  Archivo:   s3://$BUCKET/actividad/  vía $FIREHOSE_NAME
Siguiente:   bash infra/03-deploy-backend.sh  y  bash infra/deploy-lambda.sh
Costo:       Kinesis cobra por shard-hora aunque no haya tráfico; al terminar: bash infra/apagar.sh --streaming
EOF
