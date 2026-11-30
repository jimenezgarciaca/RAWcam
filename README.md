# RAWcam

App de cámara manual para Pixel 8, orientada a capturar RAW (DNG) para editar en darktable. El plan por releases está en `docs/plan-releases.md`.

## Estado: release 0 (diagnóstico)

La app actual no hace fotos todavía. Lee las capacidades de la cámara y ejecuta pruebas para decidir qué funciones de las releases 2 y 4 son viables.

Al abrirla muestra las características de todas las cámaras (lógicas y físicas). Con la cámara seleccionada:

- Ejecutar pruebas: combinaciones de streams admitidas, frecuencia del preview con y sin RAW, ráfaga de 15 RAW, control por frame con un horquillado de 3 disparos y un disparo a la exposición máxima del sensor. Conviene apoyar el móvil.

- DNG de prueba: guarda en `Imágenes/RAWcam` dos DNG, con y sin mapa de sombreado de lente, para comparar viñeteo y dominantes en darktable. Apunta a una superficie uniforme y bien iluminada.

El informe se puede compartir o guardar en `Descargas/RAWcam` como Markdown.

## Compilación

GitHub Actions compila el APK de depuración en cada push a `main` y lo publica como `rawcam-diag.apk` en la release `diag` del repositorio (se sustituye en cada push). El APK se firma con `app/debug.keystore`, una clave de depuración versionada para que las nuevas versiones se instalen encima de las anteriores. No es una clave de publicación.
