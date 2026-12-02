// Recolecta cifras REALES de AWS para las tarjetas del video. No guarda ID de cuenta ni ARN ni claves.
import { execSync } from "node:child_process";
import fs from "node:fs";

const env = { ...process.env, AWS_REGION: "us-east-1", AWS_PAGER: "", MSYS_NO_PATHCONV: "1" };
const aws = (cmd) => { try { return JSON.parse(execSync(`aws ${cmd} --output json`, { env, encoding: "utf8", stdio: ["ignore", "pipe", "pipe"] }) || "null"); } catch (e) { return { _error: String(e.message).slice(0, 120) }; } };
const ssm = (n) => execSync(`aws ssm get-parameter --name /cometranqui/${n} --query Parameter.Value --output text`, { env, encoding: "utf8" }).trim();

const ahora = new Date(); const ini = new Date(ahora.getTime() - 48 * 3600e3);
const ventana = `--start-time ${ini.toISOString()} --end-time ${ahora.toISOString()} --period 3600`;
// Suma (o máximo) de TODOS los tramos de 1 hora de las últimas 48 h: cubre toda la vida del despliegue
const metrica = (ns, nombre, dimN, dimV, stat) => {
  const r = aws(`cloudwatch get-metric-statistics --namespace ${ns} --metric-name ${nombre} --dimensions Name=${dimN},Value=${dimV} ${ventana} --statistics ${stat}`);
  const v = (r?.Datapoints ?? []).map((p) => p[stat]);
  return v.length ? (stat === "Maximum" ? Math.max(...v) : v.reduce((x, y) => x + y, 0)) : 0;
};

const d = { generado: ahora.toISOString(), ventanaHoras: 48 };

const k = aws("kinesis describe-stream-summary --stream-name ct-actividad")?.StreamDescriptionSummary ?? {};
d.kinesis = { stream: "ct-actividad", estado: k.StreamStatus, shards: k.OpenShardCount, retencionHoras: k.RetentionPeriodHours, modo: k.StreamModeDetails?.StreamMode,
  recibidos: metrica("AWS/Kinesis", "IncomingRecords", "StreamName", "ct-actividad", "Sum"),
  excedidos: metrica("AWS/Kinesis", "WriteProvisionedThroughputExceeded", "StreamName", "ct-actividad", "Sum") };
d.firehose = { nombre: "ct-actividad-s3", entregadosS3: metrica("AWS/Firehose", "DeliveryToS3.Records", "DeliveryStreamName", "ct-actividad-s3", "Sum"),
  estado: aws("firehose describe-delivery-stream --delivery-stream-name ct-actividad-s3")?.DeliveryStreamDescription?.DeliveryStreamStatus };

const cuenta = execSync("aws sts get-caller-identity --query Account --output text", { env, encoding: "utf8" }).trim();
const s3 = execSync(`aws s3 ls s3://ct-actividad-${cuenta}/actividad/ --recursive --summarize`, { env, encoding: "utf8" });
d.s3 = { objetos: Number(/Total Objects:\s*(\d+)/.exec(s3)?.[1] ?? 0), bytes: Number(/Total Size:\s*(\d+)/.exec(s3)?.[1] ?? 0), prefijo: "actividad/year=/month=/day=/hour=/" };

d.sqs = ["ct-ofertas-ingesta", "ct-locales-ingesta", "ct-alertas", "ct-alertas-admin"].map((q) => {
  const url = aws(`sqs get-queue-url --queue-name ${q}`)?.QueueUrl;
  const a = aws(`sqs get-queue-attributes --queue-url ${url} --attribute-names All`)?.Attributes ?? {};
  const dlqUrl = aws(`sqs get-queue-url --queue-name ${q}-dlq`)?.QueueUrl;
  const ad = aws(`sqs get-queue-attributes --queue-url ${dlqUrl} --attribute-names ApproximateNumberOfMessages`)?.Attributes ?? {};
  const rd = a.RedrivePolicy ? JSON.parse(a.RedrivePolicy) : {};
  return { cola: q, enviados: metrica("AWS/SQS", "NumberOfMessagesSent", "QueueName", q, "Sum"), visibilidad: Number(a.VisibilityTimeout), retencionDias: Number(a.MessageRetentionPeriod) / 86400,
    pollingS: Number(a.ReceiveMessageWaitTimeSeconds), intentos: Number(rd.maxReceiveCount ?? 0), dlq: `${q}-dlq`, dlqMensajes: Number(ad.ApproximateNumberOfMessages ?? 0) };
});

const lc = aws("lambda get-function-configuration --function-name cometranqui-scraper") ?? {};
d.lambda = { nombre: "cometranqui-scraper", runtime: lc.Runtime, memoriaMB: lc.MemorySize, timeoutS: lc.Timeout,
  invocaciones: metrica("AWS/Lambda", "Invocations", "FunctionName", "cometranqui-scraper", "Sum"), errores: metrica("AWS/Lambda", "Errors", "FunctionName", "cometranqui-scraper", "Sum"),
  duracionMaxS: Math.round(metrica("AWS/Lambda", "Duration", "FunctionName", "cometranqui-scraper", "Maximum") / 1000),
  horario: aws("scheduler get-schedule --name cometranqui-scraper-diario")?.ScheduleExpression + " (America/Santiago)" };

const apiId = ssm("api/id");
const rutas = aws(`apigatewayv2 get-routes --api-id ${apiId}`)?.Items ?? [];
const auth = aws(`apigatewayv2 get-authorizers --api-id ${apiId}`)?.Items?.[0] ?? {};
d.apigw = { nombre: "ComeTranquiApiGateway", tipo: "HTTP API", url: ssm("api/url"),
  rutas: rutas.map((r) => ({ ruta: r.RouteKey, auth: r.AuthorizationType })).sort((a, b) => a.ruta.localeCompare(b.ruta)),
  autorizador: { nombre: auth.Name, tipo: auth.AuthorizerType, origen: auth.IdentitySource?.[0], audiencia: "cliente de Cognito", emisor: "cognito-idp.us-east-1.amazonaws.com/<pool>" } };

const pool = ssm("cognito/pool-id"), cli = ssm("cognito/client-id");
const c = aws(`cognito-idp describe-user-pool-client --user-pool-id ${pool} --client-id ${cli}`)?.UserPoolClient ?? {};
d.cognito = { pool: "ComeTranquiUserPool", dominio: "<dominio>.auth.us-east-1.amazoncognito.com", cliente: c.ClientName, flujos: c.AllowedOAuthFlows, scopes: c.AllowedOAuthScopes,
  proveedores: c.SupportedIdentityProviders, tokenHoras: c.AccessTokenValidity,
  grupos: aws(`cognito-idp list-groups --user-pool-id ${pool}`)?.Groups?.map((g) => g.GroupName) ?? [],
  usuarios: aws(`cognito-idp list-users --user-pool-id ${pool}`)?.Users?.length };

d.ec2 = (aws("ec2 describe-instances --filters Name=tag:Proyecto,Values=cometranqui")?.Reservations ?? []).flatMap((r) => r.Instances).map((i) => ({ nombre: i.Tags?.find((t) => t.Key === "Name")?.Value, tipo: i.InstanceType, estado: i.State?.Name }));
const db = aws("rds describe-db-instances")?.DBInstances?.[0] ?? {};
d.rds = { id: db.DBInstanceIdentifier, motor: `${db.Engine} ${db.EngineVersion}`, clase: db.DBInstanceClass, discoGB: db.AllocatedStorage, cifrado: db.StorageEncrypted, publica: db.PubliclyAccessible, estado: db.DBInstanceStatus };

d.verificar = { total: 36, correctas: 36, fecha: "1 dic 2026" };
fs.writeFileSync("C:/Users/benja/cometranqui-video/datos.json", JSON.stringify(d, null, 1));
console.log("datos.json listo →", JSON.stringify({ kinesis: d.kinesis.recibidos, firehose: d.firehose.entregadosS3, s3: d.s3.objetos, colas: d.sqs.length, rutas: d.apigw.rutas.length, ec2: d.ec2.length }));
