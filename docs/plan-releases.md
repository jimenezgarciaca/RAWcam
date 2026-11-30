# App de cámara manual para Pixel 8 — plan de releases

Objetivo: capturar RAW (DNG) con control manual completo y una interfaz cómoda, para editar en darktable. La app no hace procesado de imagen: captura series bien hechas y bien organizadas, y el procesado se hace fuera (darktable, Siril, Hugin).

## Antes de empezar: riesgos y decisiones abiertas

- Varias funciones dependen de capacidades del Pixel 8 que todavía no conocemos: tiempo máximo de exposición, RAW dentro del preview, ritmo de escritura de RAW en ráfaga y soporte de curva de tono lineal. Por eso la release 0 es una app de diagnóstico, y sus resultados pueden recortar las releases 2 y 4.

- Un RAW de un solo disparo es más ruidoso que el DNG de la cámara de Pixel, que fusiona una ráfaga. La app compensa cuando hace falta fijar el tiempo de exposición (larga exposición, movimiento, nocturna con trípode). Para el uso general, el RAW de Google seguirá siendo mejor material.

- Plataforma: aunque tus apps suelen ser multiplataforma, aquí la capa de cámara es nativa por fuerza (Camera2 en Android, AVFoundation en iOS) y solo tienes un Pixel para probar. Propongo Android primero. Si más adelante quieres iOS, la interfaz en Compose Multiplatform se podría compartir, pero el backend de cámara habría que escribirlo dos veces.

- Pila técnica: Kotlin, Compose y Camera2 directamente, sin CameraX. El visor se renderiza con OpenGL desde la release 1, aunque al principio no aplique efectos, porque las cebras y el focus peaking lo necesitan y cambiarlo después obliga a rehacer el visor.

- Alcance: solo Pixel 8. No se prueba ni se da soporte a las peculiaridades de otros fabricantes.

## Release 0 — App de diagnóstico

Una pantalla que lee las características de la cámara, ejecuta pruebas y exporta un informe en texto/JSON con la hoja de compartir de Android. Así no hace falta adb.

- Nivel de hardware (`INFO_SUPPORTED_HARDWARE_LEVEL`) y capacidades (`MANUAL_SENSOR`, `RAW`, `READ_SENSOR_SETTINGS`).

- Rangos de exposición e ISO, distancia mínima de enfoque y calibración del enfoque, por cada cámara física (principal, gran angular, frontal).

- Tamaños RAW disponibles por cámara y posibilidad de RAW a resolución completa (50 MP) en el sensor quad-bayer.

- Modos de curva de tono disponibles (`TONEMAP_AVAILABLE_TONE_MAP_MODES`).

- Prueba de combinaciones de streams: preview + YUV de análisis + RAW.

- Prueba de RAW dentro del preview: frecuencia que se mantiene de forma sostenida.

- Prueba de ráfaga RAW: disparos por segundo y tamaño del búfer antes de que se frene.

- DNG de prueba con `DngCreator` para revisar en darktable el viñeteo y las dominantes de color en las esquinas.

Criterio de salida: decidir si el indicador de quemado basado en RAW y el apilado en ráfaga son viables.

## Release 1 — Captura manual básica (MVP)

- Visor OpenGL a pantalla completa.

- Obturación, ISO, enfoque y balance de blancos, cada uno en manual o automático por separado. Compensación de exposición cuando el AE está activo.

- Lectura en pantalla de los valores aplicados de verdad (tiempo, ISO, distancia de enfoque), sacados del `CaptureResult`.

- Formato de salida: DNG, DNG + JPEG o JPEG.

- Cambio de cámara: principal, gran angular y frontal.

- Temporizador de 2 y 10 s, y disparo con los botones de volumen.

- Rejilla y nivel.

- Guardado en una carpeta propia con MediaStore, con metadatos EXIF y GPS opcional.

- Ajustes persistentes entre sesiones.

Criterio de salida: sustituye a la cámara de Pixel para fotografía con trípode y control de exposición.

## Release 2 — Asistencia a la exposición

- Histograma RGB calculado a partir de un stream YUV de baja resolución, a 10–15 Hz y suavizado.

- Curva de tono lineal en el preview, si la release 0 confirma que el Pixel la admite, para que el histograma se parezca al del RAW.

- Indicador de quemado por canal (no solo de luminancia).

- Cebras mediante un shader en el visor, con umbral configurable.

- Exposiciones largas: el preview usa un tiempo más corto con un ISO equivalente y avisa cuando la equivalencia deja de ser válida (ISO al máximo).

- Indicador de quemado basado en el RAW frente a `SENSOR_INFO_WHITE_LEVEL`, solo si la release 0 lo da por viable.

- Asistente ETTR: propone la exposición que deja las altas luces justo por debajo del quemado del RAW, con un margen configurable. Depende del punto anterior. Sin él, solo puede basarse en el preview y pierde gran parte de su sentido.

## Release 3 — Series y flujo con darktable

- Horquillado de exposición en RAW (3, 5 o 7 disparos, paso configurable) con `captureBurst`.

- Cada serie se guarda en su carpeta, con nombres coherentes.

- XMP sidecar (`archivo.dng.xmp`) con etiquetas y agrupación, para que darktable importe las series ya organizadas.

- Modos personalizados (C1, C2, C3) que guardan combinaciones de ajustes.

- Disparo con un mando Bluetooth.

## Release 4 — Ráfagas, apilado y exposiciones largas

Todo con trípode. El apilado se hace fuera de la app.

- Ráfaga de N RAW idénticos para promediar y reducir ruido.

- Exposiciones largas que superan el máximo del sensor mediante una serie de disparos para apilar fuera (simula un filtro ND, estelas de luz).

- Intervalómetro: intervalo, número de disparos y duración total, con la pantalla atenuada.

- Dark frame opcional para restar píxeles calientes. El usuario tapa la lente cuando la app se lo pide.

Si la release 0 da un ritmo de escritura bajo, este bloque se limita al intervalómetro y a ráfagas cortas.

## Backlog (sin release asignada)

- Focus peaking mediante un shader de bordes en el visor.

- Horquillado de enfoque para apilar en macro. Aporta poco fuera de macro, porque el sensor ya da mucha profundidad de campo.

- Promediado de la ráfaga dentro de la app para generar un único DNG. Solo si las pruebas de rendimiento lo permiten y si apilar fuera resulta incómodo en la práctica.

## Fuera de alcance

- Procesado tipo HDR+ o Visión Nocturna, y alineado de fotos hechas a pulso.

- Vídeo.

- Galería, editor o filtros.

- Soporte para dispositivos que no sean el Pixel 8.
