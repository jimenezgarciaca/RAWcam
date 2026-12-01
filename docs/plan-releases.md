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

### Resultados (30 de noviembre de 2026, Pixel 8 con Android 17)

- Cámaras: lógica trasera 0 con tres físicas. La 2 es la principal (6,9 mm), la 3 la gran angular (1,95 mm) y la 4 usa la misma óptica sobre la mitad del sensor, lo que apunta a un recorte central 2x a resolución nativa (pendiente de confirmar con un DNG). La frontal 1 tiene las físicas 5 y 6 y una exposición máxima de 1 s.

- RAW de 10 bits (blanco 1023, negro 64) a 12,5 MP. No hay modo de 50 MP. Cada DNG sin comprimir ocupa 25 MB.

- Exposición de 1/37958 s a 16 s en la principal, aplicada con exactitud en la prueba de 16 s. ISO de 21 a 10666, con ganancia analógica hasta 666.

- Control por frame correcto: el horquillado aplica una exposición distinta en cada disparo.

- Ráfaga RAW sostenida a 30 por segundo, con 82 ms de latencia hasta la primera imagen.

- Preview, YUV de análisis y RAW a 30 fps a la vez, sin pérdida de frames.

- Curva de tono `CONTRAST_CURVE` disponible, con 65 puntos.

- Escritura de un DNG en unos 100 ms.

- Error de la app: la lectura de características se hizo antes de conceder el permiso de cámara, así que las matrices de color y las distancias de enfoque salieron vacías. Corregido; hay que repetir la lectura.

### Decisiones

- Release 2: el indicador de quemado se calcula sobre el RAW, a frecuencia reducida. El asistente ETTR es viable.

- Release 1: por encima de ISO 666 la ganancia es digital y no aporta nada al RAW frente a subir la exposición en darktable. La interfaz lo marca y el ETTR no propone valores por encima.

- Release 5 (ráfagas): el límite no es la captura sino la escritura (unos 10 DNG por segundo) y el espacio (25 MB por DNG). Las ráfagas largas se capturan al ritmo de escritura o hace falta comprimir el DNG.

- Mapa de sombreado de lente: se captura siempre activado. Con él, `DngCreator` incluye en el DNG la corrección de viñeteo y color (OpcodeList2, un GainMap de 25x33 puntos por canal CFA, con ganancia de hasta 1,59 en las esquinas) y darktable la aplica. Sin él, el RAW conserva el viñeteo (unos -0,75 EV en las esquinas medidos en la prueba) y un sombreado de color de alrededor del 4 % en B/G.

- Contenido del DNG (comprobado con la cámara física 4): matrices de color y de avance para iluminante A y D65, calibración, AsShotNeutral, perfil de ruido y corrección de distorsión (OpcodeList3, WarpRectilinear). Sin compresión: 25 MB, que un zip reduce a la mitad.

- Orientación: `DngCreator` escribe el valor 9 (desconocida) si no se le indica. En la release 1 hay que fijarla según la posición del móvil.

- Compresión sin pérdida del DNG: va al backlog. `DngCreator` no la ofrece y habría que escribir el DNG con otra librería.

- Cámara física 4: confirmado que es un recorte central 2x del sensor principal a resolución nativa (equivale a unos 49 mm, frente a 24 mm de la principal y 13 mm de la gran angular). La ganancia de su mapa en las esquinas (1,5) coincide con la de la principal a media distancia del centro (1,51), y sus coeficientes de distorsión son los de la principal escalados a un recorte de 1,9x. El selector de la release 1 ofrece 0,5x (física 3), 1x (física 2) y 2x (física 4).

- Viñeteo de la cámara principal: ganancia de 3,1 a 3,4 en las esquinas (1,76 EV). Al corregirlo en darktable, el ruido de las esquinas se multiplica por esa ganancia. El ETTR y el indicador de quemado trabajan sobre el RAW sin corregir.

## Release 1 — Captura manual básica (MVP)

Estado (30 de noviembre de 2026): cerrada y unida a `main`. Probado en el Pixel 8: visor derecho en las cuatro cámaras, enfoque con un toque en 0,5x, 1x y 2x, orientación del DNG en vertical y horizontal, exposición manual de 2 s y disparo con los botones de volumen. Pendiente: GPS en los metadatos.

Limitación conocida: con la exposición parcialmente manual, el parámetro automático se calcula con la última medición del AE, que queda fijada mientras no se vuelva a la exposición automática. Si ese parámetro llega a su límite (por ejemplo, 2 s con ISO automático en una escena interior pide un ISO por debajo del mínimo de 21), la foto sale sobreexpuesta; la etiqueta del valor automático lo avisa en ámbar con los EV de diferencia. En la prueba de 2 s, entre el 26 y el 36 % de los píxeles salieron quemados en el RAW.

Diseño del visor (lienzo "RAWcam — visor", pantalla "Visor · propuesta"): la imagen manda y nada la tapa salvo rejilla, nivel y el recuadro de enfoque.

- Visor OpenGL en 3:4 a todo el ancho.

- Debajo del visor, cuatro valores: EV, exposición, ISO y foco, cada uno en automático o manual por separado. Al tocar uno aparece su escala debajo, con AUTO a la izquierda. ISO por encima de 666 en ámbar (ganancia digital).

- Punto de enfoque siempre visible: con enfoque automático, el enfoque continuo trabaja sobre una zona que elige la app (el centro por defecto) y el visor la marca con unas esquinas: blancas mientras busca, verdes cuando ha enfocado, ámbar si no lo consigue. El Pixel no informa de dónde enfoca cuando decide él solo, así que esta es la única forma de saberlo; a cambio, el enfoque deja de priorizar caras por su cuenta.

- Tocar mueve el punto y el enfoque continuo sigue allí (si la exposición es automática, también mide ahí). Mantener pulsado fija el enfoque en ese punto ("FOCO · FIJO"). Doble toque o AUTO en el foco vuelven al centro.

- Sonido de obturador y destello del visor al empezar la exposición.

- Los valores mostrados son los aplicados de verdad (tiempo, ISO, distancia de enfoque), sacados del `CaptureResult`.

- Siempre DNG, con mapa de sombreado de lente y orientación. Balance de blancos siempre automático (en el DNG solo es un metadato).

- Abajo: 0,5x / 1x / 2x, disparador, cambio a cámara frontal y ajustes.

- En Ajustes: temporizador (2 y 10 s), rejilla, nivel y diagnóstico.

- Disparo con los botones de volumen.

- Guardado en Imágenes/RAWcam con MediaStore. GPS opcional pendiente.

- Ajustes persistentes entre sesiones.

Criterio de salida: sustituye a la cámara de Pixel para fotografía con trípode y control de exposición.

## Release 2 — Asistencia a la exposición

Estado (1 de diciembre de 2026): cerrada. Probado en el Pixel 8: el aviso de quemado coincide con las zonas saturadas (papel, mesa y pantalla en una toma forzada), y el DNG en automático sale con el brillo del visor (media del verde 0,101 frente al objetivo de 0,10; margen hasta la saturación de 1,6 EV en el DNG frente a +1,4 EV en el visor).

Todo se calcula sobre el RAW del preview, no sobre la imagen procesada: el preview pide un RAW de cada diez frames (3 por segundo) y se analiza una muestra de bloques 2x2 del patrón Bayer.

- Histograma del RAW debajo del visor, en EV por debajo de la saturación (8 EV, una línea por paso, saturación a la derecha, suavizado). Una sola curva: cada bloque 2x2 cuenta por su canal más alto, que es el primero en saturar; con el tamaño disponible, tres canales no aportaban lectura. A la izquierda, el porcentaje en negro; a la derecha, el margen hasta la saturación o el porcentaje quemado en rojo.

- Aviso de quemado sobre el visor: las zonas saturadas en el RAW parpadean en rojo. Se puede apagar en Ajustes. Sustituye a las cebras: marca lo que se quema en el DNG, no en la imagen procesada.

- Botón ETTR: lleva el 0,1 % más brillante a 0,3 EV de la saturación. Con algún parámetro automático mueve la compensación; con todo manual, la velocidad. Si ya hay zonas quemadas, baja 1 EV.

- Exposición automática propia, medida sobre el RAW: la media del verde se lleva a 0,10 del rango útil (unos 3,3 EV por debajo de la saturación), corregida por la compensación. El AE del Pixel solo da el punto de partida al abrir la cámara. Motivo: el AE del Pixel subexpone el RAW (en la prueba dejaba 2,5 EV de margen) y compensa con ganancia en la imagen procesada, así que el visor se veía bien y el DNG salía oscuro. Ahora la imagen del visor va sin ganancia extra (post-RAW boost a 100) y enseña lo que lleva el RAW. Programa: ISO mínimo hasta 1/60 s, ISO hasta el máximo analógico, velocidad hasta 1/15 s y, por último, ISO digital. Con un punto de enfoque elegido, mide alrededor de ese punto. Lo mismo vale para el parámetro automático con exposición parcialmente manual.

- Focus peaking por shader en el visor (bordes nítidos en verde; el rojo queda para el quemado): no, solo con foco manual o siempre.

- La curva de tono lineal en el preview se descarta: el análisis ya se hace sobre el RAW y el visor seguiría viéndose bien.

## Release 3 — Series, metadatos y flujo con darktable

Estado (1 de diciembre de 2026): cerrada y unida a `main`. Probado en el Pixel 8: DNG con etiquetas, descripción y GPS leídos por darktable; horquillado de 7 tomas con paso de 0,7 EV guardado en su carpeta, en el orden previsto.

Decisiones de implementación:

- Los metadatos (etiquetas, autor y copyright) van dentro del DNG, en un paquete XMP (etiqueta TIFF 700), y no en un fichero `.xmp` aparte: Android solo deja crear ficheros que no son imágenes en Descargas o Documentos, no junto a las fotos. darktable lee el XMP incrustado al importar (etiquetas, metadatos y GPS); comprobado que exiv2, la librería que usa, lo lee bien. DngCreator no permite añadirlo, así que se copia el IFD0 al final del fichero con la entrada nueva.

- Entre lo que darktable lee del XMP incrustado al importar no está la agrupación: cada serie lleva la etiqueta `RAWcam|horquillado|<fecha>` y cada toma su desplazamiento (`EV -1`), para filtrarlas en la colección.

- Horquillado en orden 0, −, +, −2, +2…, variando la velocidad; si llega a su límite, el resto va al ISO. Cada serie se guarda en `Imágenes/RAWcam/Serie_<fecha>/`.

- Con medición puntual, la exposición se mide alrededor del punto de enfoque; en los demás modos, tocar solo mueve el enfoque.

Funciones tomadas de una réflex (revisión del 1 de diciembre de 2026): se incluyen las que mejoran la exposición del RAW o el enfoque y son viables con la cámara del Pixel.

- Modos de medición: evaluativa (media de la escena, la actual), ponderada al centro, puntual (alrededor del punto de enfoque) y protección de altas luces (lleva las luces cerca de la saturación, como un ETTR continuo).

- Bloqueo de exposición (AE-L): congela la exposición medida para reencuadrar.

- Límites de la exposición automática: ISO máximo (por defecto el máximo analógico, 666) y velocidad mínima a pulso (por defecto 1/60).

- Horquillado de exposición en RAW (3, 5 o 7 disparos, paso configurable) con `captureBurst`.

- Cada serie se guarda en su carpeta, con nombres coherentes.

- Metadatos para darktable: etiquetas por serie, autor y copyright. El DNG que genera Android no admite autor ni copyright, así que van en XMP.

- GPS en los metadatos (pendiente desde la release 1).

- Focales en milímetros equivalentes en el selector de objetivo (13, 24 y 49 mm).

- Disparo silencioso como opción en Ajustes.

- Logo de la app (icono del lanzador).

- Ajustes de uso tras la primera prueba en horizontal (1 de diciembre de 2026): selector de objetivo dentro del visor, abajo en el centro; velocidad, ISO y EV con una rueda que se arrastra en tercios de paso, con toque háptico y números solo en los pasos completos (ISO: mínimo, 50, 100, 200, 400, máximo analógico y 1600, 3200 y 6400 en ámbar; velocidad: pasos completos hasta 16 s); ETTR sin cortes; barra de estado oculta.

- Uso en horizontal con disposición propia (rama `horizontal`; aprobado por el usuario el 1 de diciembre de 2026): visor 4:3 a la izquierda con los valores (EV, exposición, ISO, foco) superpuestos arriba; a la derecha, histograma con negros y quemado, y debajo una columna de botones (EV, EXP., ISO, FOCO, ETTR) con la rueda vertical a su lado, a toda la altura libre; disparador en el borde derecho. La app gira con el móvil sin cerrar la cámara; la imagen del visor, el enfoque al tocar y el aviso de quemado se adaptan al giro. Los valores tienen aspecto de botón (fondo y borde ámbar al estar abiertos) también en vertical.

Descartado (1 de diciembre de 2026), de las funciones de una réflex: prioridad de apertura y previsualización de profundidad de campo (el diafragma es fijo, f/1,68), exposición múltiple y estilos de imagen (son procesado), flash (el LED no lo sustituye) y rueda de modos PASM (duplica los AUTO de cada valor).

Descartado (30 de noviembre de 2026): modos personalizados C1-C3, porque añaden menús a una interfaz que se ha querido mínima, y disparo con mando Bluetooth, porque la mayoría de mandos se presentan como teclas de volumen y esas ya disparan.

## Release 4 — Enfoque manual, encuadre y homogeneización de la interfaz

Estado (1 de diciembre de 2026): cerrada y unida a `main`. Probados en el Pixel 8 la lupa, el disparador mantenido y los marcos de recorte. La miniatura abre la foto con la app que Android tenga para revisar fotos y avisa de cuál es; manteniéndola pulsada se elige la app. Revisiones de seguridad y eficiencia en `docs/revision-seguridad.md` y `docs/revision-eficiencia.md`, con sus correcciones aplicadas.

Decisiones de implementación:

- Lupa solo con enfoque manual: un toque en el visor amplía ×5 ese punto, otro toque desplaza la zona, doble toque la quita; en el panel de foco, el botón Lupa pasa por ×5, ×10 y sin ampliar. Recorta en el sensor si la cámara física acepta el recorte por petición; si no, amplía la imagen del visor y lo indica con "(visor)". Al disparar se quita. Con la lupa se ocultan el aviso de quemado, el recuadro de enfoque y el nivel, que no cuadrarían.

- Medio recorrido: mantener el disparador más de 0,35 s fija el enfoque en el punto y activa AE-L (borde ámbar); al soltar dispara y después vuelve a como estaba. Si el dedo sale del botón, se cancela sin disparar.

- Marcos de recorte: solo guía en el visor y etiqueta `RAWcam|recorte|3:2` en la foto; el DNG se guarda entero, porque darktable no aplica recortes desde los metadatos incrustados.

- Miniatura: es la imagen del visor en el momento de disparar (no se decodifica el DNG); al abrir la app se recupera la de la última foto de RAWcam. Al tocarla se abre con la acción de revisión de las apps de cámara y, si nadie la atiende, con la de ver.

- Ampliación del visor (5x y 10x) sobre una zona, para enfocar a mano. Con recorte en el sensor para no perder detalle.

- Medio recorrido del disparador: mantener pulsado bloquea enfoque y exposición; al soltar, dispara.

- Marcos de recorte 3:2, 1:1 y 16:9 sobre el visor.

- Miniatura de la última foto junto al disparador (a su derecha en vertical); al tocarla se abre en la galería del móvil y al mantenerla se elige la app. La app sigue sin galería propia: se delega en la del sistema.

- Misma disposición en vertical y en horizontal (petición del 1 de diciembre de 2026): en vertical, los valores pasan a ir sobre el visor, en la franja translúcida de arriba, como en horizontal; debajo del visor quedan los botones (EV, EXP., ISO, FOCO, ETTR, AE-L) y la rueda. Antes de escribirlo, maqueta en el lienzo "RAWcam — visor" con la nueva fila inferior (miniatura, disparador, cámara frontal, ajustes).

## Release 5 — Ráfagas para apilar, dark frame y ayudas de disparo

Estado (1 de diciembre de 2026): cerrada y unida a `main`. Probado en el Pixel 8: ráfagas (también de 16 sin cuelgues), dark frame, exposímetro, modo nocturno, disparo al estar quieto y cuenta atrás. Tras la prueba, la ráfaga se limita a 4 u 8 tomas y el exposímetro pasa a una escala ancha bajo la franja de valores.

Decisiones de implementación:

- Ráfaga para apilar de 4 u 8 tomas, en `Imágenes/RAWcam/Rafaga_<fecha>/` con la etiqueta `RAWcam|ráfaga|<fecha>`. Excluye el horquillado (una serie cada vez). Las series se lanzan en bloques de 8 tomas, lo que cabe en el lector RAW.

- Dark frame: con la opción activa, tras cada foto o serie aparece un aviso con la exposición e ISO aplicados; el siguiente disparo (pantalla o volumen) hace la toma con el objetivo tapado, con esos mismos valores. Se guarda como `<foto>_dark.dng` junto a la foto o en la carpeta de la serie, con la etiqueta `RAWcam|dark frame|<foto>`. Se puede omitir y se cancela al cambiar de objetivo.

- Exposímetro: con exposición e ISO manuales, debajo de la franja de valores aparece una escala ancha de réflex, de −3 a +3 EV con marcas cada tercio, y una barra ámbar desde el 0 hasta la diferencia con lo que pide el modo de medición elegido (flecha si se sale de la escala). El hueco del EV muestra el valor numérico.

- Modo nocturno: filtro de color sobre toda la interfaz, el visor en rojo desde su shader y el brillo de la pantalla al 5 %.

- Disparo al estar quieto: opción del temporizador; dispara cuando el giroscopio marca menos de 0,03 rad/s durante medio segundo, y a los 15 s dispara igualmente avisando.

- Cuenta atrás: en tomas de 1 s o más, "Exponiendo · quedan X s"; en series, "Toma N de M".

Elegidas el 1 de diciembre de 2026 tras comparar con Halide, ProShot, Expert RAW, la cámara de Lightroom y Photography Pro de Sony. Sin edición en la app: el apilado y la resta del dark frame se hacen fuera (Siril, Sequator; darktable no resta dark frames).

- Ráfaga de N RAW idénticos para promediar fuera y reducir ruido, en su carpeta, como el horquillado.

- Dark frame opcional: tras el disparo, la app pide tapar el objetivo y hace una toma con la misma exposición e ISO, guardada junto a la foto o la serie.

- Exposímetro en manual: con exposición e ISO manuales, cuánto se separa la exposición de lo que mide el modo de medición, en una escala de −3 a +3 EV.

- Modo nocturno de la pantalla: toda la interfaz y el visor en rojo tenue, con el brillo bajado, para no perder la visión nocturna.

- Disparo cuando el móvil está quieto: opción del temporizador que espera a que el giroscopio no detecte movimiento.

- Cuenta atrás durante las exposiciones largas, también en series.

## Backlog (sin release asignada)

- Exposiciones de más de 16 s mediante una serie de disparos para apilar fuera (simula un filtro ND, estelas de luz).

- Intervalómetro: intervalo, número de disparos y duración total, con la pantalla atenuada.

- Ráfaga continua al ritmo de escritura (unos 10 DNG por segundo). Mantener el disparador ya es el medio recorrido: haría falta un modo de disparo "Continuo".

- Abrir RAWcam desde la pantalla de bloqueo o con la doble pulsación del botón de encendido (declararla como app de cámara). Con el móvil bloqueado, la miniatura no debe dar acceso a otras fotos.

- Enfoque con prioridad a caras, con la detección de caras de Camera2.

- Bloqueo de la interfaz contra toques accidentales.

- Monitor de forma de onda.

- DNG comprimido sin pérdida (decidido en la release 0): reduce el tamaño a la mitad, pero obliga a escribir el DNG con otra librería.


- Horquillado de enfoque para apilar en macro. Aporta poco fuera de macro, porque el sensor ya da mucha profundidad de campo.

- Promediado de la ráfaga dentro de la app para generar un único DNG. Solo si las pruebas de rendimiento lo permiten y si apilar fuera resulta incómodo en la práctica.

## Fuera de alcance

- Procesado tipo HDR+ o Visión Nocturna, y alineado de fotos hechas a pulso.

- Vídeo.

- Galería, editor o filtros.

- Soporte para dispositivos que no sean el Pixel 8.
