# Servicio de voz PREX

Castellano · [English](README.en.md)

API local compatible con el cliente de voz existente. El modelo se carga en el mismo hilo persistente que procesa todas las síntesis. La cola HTTP rechaza peticiones simultáneas con 429. Una desconexión del navegador no libera prematuramente la exclusión de GPU.

La ruta de referencia debe estar bajo app/private_voices. Se conserva clonación por reference_wav_path, igual que la configuración anterior; prompt_text se acepta por compatibilidad pero no se usa para continuación de audio. No se permite escribir archivos arbitrarios ni se exponen rutas del sistema.

Se fija la revisión de VoxCPM en requirements-tts.txt y PyTorch/CUDA en install-tts.sh. Los paquetes transitivos se resuelven durante la instalación. PREX_VOXCPM_COMPILE=false evita inicialmente los árboles CUDA compilados que fallaron en el servidor anterior. Puede evaluarse true posteriormente; cambiarlo requiere reiniciar el servicio.

Los pesos, entornos y datos personales se excluyen del paquete portable. La primera descarga de pesos requiere Internet si no se configura una carpeta existente. /health indica loaded=false hasta completar una primera generación; no equivale a voz lista.
