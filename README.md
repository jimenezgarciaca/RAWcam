# RAWcam

App de cámara manual para Pixel 8, orientada a capturar RAW (DNG) para editar en darktable. El plan por releases está en `docs/plan-releases.md`.

## Estado: release 1 en desarrollo

La pantalla principal es la cámara: visor, exposición, ISO, compensación, enfoque y balance de blancos (cada uno en automático o manual), selector de objetivo (0,5x, 1x, 2x y frontal), DNG, DNG+JPEG o JPEG, temporizador, disparo con los botones de volumen, rejilla y nivel. Las fotos se guardan en `Imágenes/RAWcam`, con el mapa de sombreado de lente y la orientación en el DNG.

La app de diagnóstico de la release 0 sigue disponible desde el botón Diagnóstico.

## Compilación

GitHub Actions compila el APK de depuración en cada push a `main` y lo publica como `rawcam.apk` en la release `ultima` del repositorio (se sustituye en cada push). También se puede lanzar a mano desde la pestaña Actions sobre cualquier rama. El APK se firma con `app/debug.keystore`, una clave de depuración versionada para que las nuevas versiones se instalen encima de las anteriores. No es una clave de publicación.
