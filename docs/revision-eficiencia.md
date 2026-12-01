# Revisión de eficiencia de RAWcam

Fecha: 1 de diciembre de 2026.

Alcance: código del repositorio `jimenezgarciaca/RAWcam` en la rama `r4` (commit `f153635`), revisado de forma estática. No se ha medido consumo en el móvil.

## Estado

Corregidos en el commit `f153635`: hallazgos 1 y 2. Los demás son informativos.

## Resumen

El coste principal es inherente a lo que hace la app: análisis de RAW en vivo y visor a 30 fotogramas por segundo. El único problema real estaba en el aviso de quemado, que rehacía todo su dibujo unas 60 veces por segundo mientras parpadeaba.

| Nº | Impacto | Hallazgo | Estado |
|---|---|---|---|
| 1 | Medio | Aviso de quemado redibujado en cada fotograma del parpadeo | Corregido |
| 2 | Bajo | Búsqueda de variables del shader en cada fotograma | Corregido |
| 3 | Informativo | RAW de 25 MB al analizador tres veces por segundo | Sin cambios |
| 4 | Informativo | Lector RAW de hasta 11 imágenes para el horquillado | Sin cambios |
| 5 | Informativo | GPS cada 10 segundos con la opción activa | Sin cambios |
| 6 | Informativo | Nivel y pantalla encendida | Sin cambios |

## Hallazgos

### 1. Medio: aviso de quemado redibujado en cada fotograma del parpadeo

Evidencia: el parpadeo se leía como estado en la composición. Cada fotograma de la animación (unos 60 por segundo) recomponía el aviso y recorría las 6.912 celdas de la máscara, con la conversión de coordenadas de cada una.

Impacto: trabajo continuo de CPU en el hilo principal siempre que hubiera algo quemado en la escena, que es justo cuando más se usa la app para ajustar.

Corrección aplicada: las posiciones de las celdas se calculan una vez por análisis (tres por segundo) y el parpadeo solo cambia la opacidad de la capa, que no recompone ni redibuja.

### 2. Bajo: búsqueda de variables del shader en cada fotograma

Evidencia: el visor buscaba por nombre dos atributos y seis uniformes del shader en cada fotograma.

Corrección aplicada: se buscan una vez al crear el programa.

### 3. Informativo: RAW de 25 MB al analizador tres veces por segundo

Evidencia: uno de cada diez fotogramas del preview pide también el RAW completo (4080 × 3072 a 16 bits), unos 75 MB por segundo de memoria movida por el procesador de imagen. El análisis solo lee una muestra de 192 × 144 bloques, así que su coste de CPU es pequeño.

Valoración: es el precio del histograma y el aviso de quemado medidos sobre el RAW. Si el consumo de batería preocupara, se puede bajar a dos análisis por segundo cambiando una constante.

### 4. Informativo: lector RAW de hasta 11 imágenes

Evidencia: el lector admite 11 imágenes para retener las 7 de un horquillado mientras se escriben los DNG. Solo se llenan durante un horquillado, unos 275 MB de memoria gráfica en ese momento. Con el preview normal se usan una o dos.

Valoración: comprobado con un horquillado de 7 en el Pixel 8, sin fallos.

### 5. Informativo: GPS cada 10 segundos con la opción activa

Evidencia: con "Guardar ubicación" activado, la app pide posición cada 10 segundos mientras está en primer plano, y deja de pedirla al salir.

Valoración: consumo moderado, desactivado por defecto.

### 6. Informativo: nivel y pantalla encendida

Evidencia: el nivel actualiza la interfaz con cambios de más de 0,2° al ritmo normal de los sensores. La pantalla no se apaga mientras la app está abierta.

Valoración: ambos son lo esperable en una app de cámara.

## Comprobado sin hallazgos

- Los valores aplicados por la cámara se envían a la interfaz como mucho unas seis veces por segundo, no en cada fotograma.

- El historial de exposiciones por fotograma está limitado a 32 entradas.

- Al salir de la app se cierran la cámara, los sensores y el GPS.

- Los DNG se escriben con un búfer de 1 MB, y añadir el XMP solo relee la cabecera.

- La miniatura sale de la imagen del visor al disparar, sin decodificar el DNG. Al abrir la app se pide a MediaStore, que guarda en caché sus miniaturas.

- El preview es como mucho de 1920 píxeles de ancho, y el focus peaking solo se calcula cuando está activo.
