"""Montaje final: recorta, quita el borde de la ventana, aplica fundidos, ralentiza el login y une las 15 escenas.
Genera salida/video-defensa.mp4 (mudo, 1080p, H.264) y salida/indice-escenas.json con el tiempo de inicio de cada escena."""
import json, subprocess, os, sys

BASE = "C:/Users/benja/cometranqui-video"
FFBIN = "C:/Users/benja/AppData/Local/Microsoft/WinGet/Packages/Gyan.FFmpeg_Microsoft.Winget.Source_8wekyb3d8bbwe/ffmpeg-9.0.1-full_build/bin"
os.makedirs(f"{BASE}/salida", exist_ok=True)

def dur(f):
    return float(subprocess.check_output([f"{FFBIN}/ffprobe.exe", "-v", "error", "-show_entries", "format=duration", "-of", "csv=p=0", f]).decode().strip())

# (id, archivo, inicio, fin | None=hasta el final-0.4, [(desde, hasta, velocidad)] tramos especiales)
ESC = [
    ("E00", "E00-apertura", 1.0, 24.0, None),
    ("E01", "E01-arquitectura", 1.0, 26.0, None),
    ("E02", "E02-dashboard-reposo", 1.0, None, None),
    ("E03", "E03-actividad-en-vivo", 1.0, None, None),
    ("E04", "E04-carga-masiva", 1.0, None, None),
    ("E05", "E05-dlq", 1.0, None, None),
    ("E06", "E06-administracion", 1.0, None, None),
    ("E07", "E07-evidencia-aws", 1.0, 25.0, None),
    ("E08", "E08-login-real", 1.0, None, [(7.0, 11.6, 0.4)]),
    ("E09", "E09-v1", 1.0, None, None),
    ("E10", "E10-v2", 1.0, None, None),
    ("E11", "E11-v3", 1.0, None, None),
    ("E12", "E12-seguridad", 1.0, 28.0, None),
    ("E13", "E13-api-idaas-despliegue", 1.0, None, None),
    ("E99", "E99-cierre", 1.0, 34.0, None),
]
FADE = 0.35
segs = []      # (archivo, ss, to, velocidad, es_primero, es_ultimo, id)
for id_, nombre, ss, to, esp in ESC:
    f = f"{BASE}/clips/{nombre}.mp4"
    to = to if to is not None else dur(f) - 0.4
    cortes = [(ss, to, 1.0)]
    if esp:
        cortes = []
        cur = ss
        for a, b, v in sorted(esp):
            if a > cur: cortes.append((cur, a, 1.0))
            cortes.append((a, b, v)); cur = b
        if to > cur: cortes.append((cur, to, 1.0))
    for i, (a, b, v) in enumerate(cortes):
        segs.append((f, a, b, v, i == 0, i == len(cortes) - 1, id_))

# índice de tiempos (duración de cada segmento tras la velocidad)
indice, t = {}, 0.0
for f, a, b, v, primero, ultimo, id_ in segs:
    d = (b - a) / v
    indice.setdefault(id_, {"inicio": round(t, 1), "fin": 0})
    t += d; indice[id_]["fin"] = round(t, 1)
total = t

filtros, entradas = [], []
for i, (f, a, b, v, primero, ultimo, id_) in enumerate(segs):
    entradas += ["-i", f]
    d = (b - a) / v
    cad = f"[{i}:v]trim=start={a}:end={b},setpts=(PTS-STARTPTS)/{v},crop=1920:1030:0:22,pad=1920:1080:0:25:black,fps=30"
    if primero: cad += f",fade=t=in:st=0:d={FADE}"
    if ultimo: cad += f",fade=t=out:st={max(0, d - FADE):.3f}:d={FADE}"
    filtros.append(cad + f",setsar=1[v{i}]")
union = "".join(f"[v{i}]" for i in range(len(segs))) + f"concat=n={len(segs)}:v=1:a=0[out]"
script = ";\n".join(filtros + [union])
open(f"{BASE}/salida/filtro.txt", "w", encoding="utf-8").write(script)

cmd = [f"{FFBIN}/ffmpeg.exe", "-y", "-hide_banner", "-loglevel", "error", "-stats", *entradas,
       "-/filter_complex", f"{BASE}/salida/filtro.txt", "-map", "[out]", "-an",
       "-c:v", "libx264", "-preset", "medium", "-crf", "20", "-pix_fmt", "yuv420p", "-movflags", "+faststart",
       f"{BASE}/salida/video-defensa.mp4"]
print(f"segmentos: {len(segs)} · duración esperada: {total:.0f} s = {int(total // 60)}:{int(total % 60):02d}")
json.dump({"total": round(total, 1), "escenas": indice}, open(f"{BASE}/salida/indice-escenas.json", "w"), indent=1)
if "--solo-plan" in sys.argv: sys.exit(0)
subprocess.run(cmd, check=True)
print("listo:", f"{BASE}/salida/video-defensa.mp4")
