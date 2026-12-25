# Módulo verificador de voz: instalación y recuperación

Entrega para el instalador PREX. CPU local, puerto 17498, supervisor PREX run.py.
El servicio escucha exclusivamente en 127.0.0.1. No publicar el puerto. Se instala
junto al servidor PREX; una futura imagen Docker debe colocar ambos en la misma
red de loopback (o adaptar y revisar el transporte), no basta publicar un puerto.

## Inventario

- Código: service.py, profiles.py, fallback.py; calibrate.py para evaluación aparte.
- Runtime: entorno Python aislado. requirements.txt fija dependencias principales;
  runtime-pc.lock.txt registra el entorno probado en Linux PC, no es un lock universal.
- Modelo: directorio privado local preaprovisionado ECAPA, separado de código/imagen.
  Conservar hyperparams.yaml, embedding_model.ckpt, classifier.ckpt,
  mean_var_norm_emb.ckpt y label_encoder.txt y su procedencia/checksums.
- Datos no reconstruibles: perfiles de PREX_VOICE_PROFILE_DIR, umbral y evidencia
  de calibración, configuración privada y token. Las muestras de voz de la campaña
  pertenecen al servidor PREX y necesitan su propia copia consistente.

## Instalación CPU

1. Conservar runtime, código y configuración funcionales anteriores; instalar en
   un directorio nuevo, nunca actualizar el entorno activo in situ.
2. Crear venv con Python compatible con las ruedas disponibles; instalar torch y
   torchaudio CPU compatibles y SpeechBrain según requirements.txt. Resolver y
   guardar lock de la plataforma. Linux PC está probado; Windows/WSL y macOS
   requieren prueba independiente. No prometer GPU NVIDIA en macOS.
3. Provisionar el modelo por separado. No descargar modelos al arrancar el servicio.
4. Configurar PREX_VOICE_TOKEN (>=32 ASCII), PREX_VOICE_MODEL_DIR,
   PREX_VOICE_PROFILE_DIR y PREX_VOICE_PORT=17498. DEVICE=cpu. Mantener
   PREX_VOICE_THRESHOLD sin definir hasta evaluación explícita. No imprimir token.
5. Ejecutar tests aislados desde el módulo: python -m unittest discover -v.
6. Arrancar service.py con el Python del nuevo entorno. Comprobar GET /health:
   loaded=true. Hacer prueba de inferencia sintética sin muestras personales.
7. Integrar el proceso en run.py, con reinicio supervisado y salida al detener PREX.
   Validar cierre y arranque; no iniciar un segundo listener en el mismo puerto.

## Backup y rollback

Detener coordinadamente el verificador antes de copiar perfiles/configuración;
conservar permisos privados, código/commit, lock y versión de Python, modelo con
checksums y configuración privada en almacenamiento protegido fuera de Git.
No copiar el token al informe ni incluir grabaciones en artefactos compartidos.
Registrar rutas, fecha y comando de restauración. Un extracto o modelo descargable
no sustituye el backup de perfiles personales y calibración.

Restaurar código y runtime previos, perfiles y configuración compatibles, arrancar
una sola instancia y comprobar health e inferencia. Ensayar restauración sobre
copia aislada con perfiles ficticios antes del cambio de producción. Retener backup
hasta verificar regresiones y arranque. No restaurar silenciosamente umbrales sin
su evidencia de calibración.

## Límites de aceptación

Health no demuestra identidad, calibración ni protección contra reproducciones.
Pruebas HTTP y vectores sintéticos no miden precisión con voz humana. No autorizar
acciones físicas del coche únicamente con una similitud de voz. Este documento no
certifica instalación en plataformas aún no probadas ni migración de voces privadas.
