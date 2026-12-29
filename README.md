# RAWcam

App de cámara manual para Pixel 8, orientada a capturar RAW (DNG) para editar en darktable.

## Qué hace

Guarda siempre DNG en `Imágenes/RAWcam`, con una sola rueda para el brillo, la velocidad, el ISO, el foco, las fotos por disparo (una, varias con distinta luz para HDR o varias iguales para quitar ruido) y la espera. Las series van en su propia carpeta para juntarlas después. Histograma y aviso de quemado calculados sobre el RAW, y visor de las fotos hechas.

## Compilación

GitHub Actions compila el APK release en cada push a `main` y lo publica como `rawcam.apk` en la release `ultima` del repositorio (se sustituye en cada push). También se puede lanzar a mano desde la pestaña Actions sobre cualquier rama. En los pull requests solo compila, sin permisos de escritura ni acceso a secretos.

El APK se firma con una clave que no está en el repositorio. El workflow la toma de dos secretos del repositorio: `SIGNING_KEYSTORE_BASE64` (el almacén PKCS12 en base64) y `SIGNING_STORE_PASSWORD`. El alias de la clave es `rawcam`.
