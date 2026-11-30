# RAWcam

App de cámara manual para Pixel 8, orientada a capturar RAW (DNG) para editar en darktable. El plan por releases está en `docs/plan-releases.md`.

## Estado: release 1 en desarrollo

La pantalla principal es la cámara: visor 3:4 sin nada encima salvo rejilla, nivel y recuadro de enfoque; debajo, EV, exposición, ISO y foco, cada uno en automático o manual; tocar en el visor enfoca y mide en ese punto; objetivos 0,5x, 1x y 2x y cámara frontal; disparo con los botones de volumen. Siempre guarda DNG en `Imágenes/RAWcam`, con el mapa de sombreado de lente y la orientación. Temporizador, rejilla y nivel están en Ajustes.

La app de diagnóstico de la release 0 sigue disponible desde Ajustes.

## Compilación

GitHub Actions compila el APK release en cada push a `main` y lo publica como `rawcam.apk` en la release `ultima` del repositorio (se sustituye en cada push). También se puede lanzar a mano desde la pestaña Actions sobre cualquier rama. En los pull requests solo compila, sin permisos de escritura ni acceso a secretos.

El APK se firma con una clave que no está en el repositorio. El workflow la toma de dos secretos del repositorio: `SIGNING_KEYSTORE_BASE64` (el almacén PKCS12 en base64) y `SIGNING_STORE_PASSWORD`. El alias de la clave es `rawcam`.
