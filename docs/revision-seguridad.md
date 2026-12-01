# Revisión de ciberseguridad de RAWcam

Fecha: 1 de diciembre de 2026.

Alcance: código del repositorio `jimenezgarciaca/RAWcam` en la rama `r4` (commit `f153635`), APK release publicado en la release `ultima` (manifiesto final y permisos extraídos del APK) y el workflow de CI. No incluye pruebas dinámicas en el móvil.

## Estado

Corregidos en el commit `f153635` y anteriores de la rama `r4`: hallazgos 1, 2 y 3. Los hallazgos 4, 5 y 6 son informativos y no requieren cambios.

## Resumen

La superficie de ataque es pequeña. El APK no tiene permiso de Internet, así que la app no puede enviar fotos ni datos a ningún servidor. Solo exporta la actividad principal, que no lee datos de los intents. La clave de firma no está en el repositorio: vive en los secretos de GitHub y solo la recibe el job de publicación.

Lo más delicado son los datos que la propia app escribe en los DNG: la ubicación, si se activa, y el autor.

| Nº | Severidad | Hallazgo | Estado |
|---|---|---|---|
| 1 | Media | Acciones de GitHub referenciadas por etiqueta, no por commit | Corregido |
| 2 | Baja | Distribución de Gradle sin suma de verificación | Corregido |
| 3 | Baja | Autor del XMP sin sanear | Corregido |
| 4 | Informativo | La ubicación viaja dentro del DNG | Sin cambios |
| 5 | Informativo | La galería se abre con un intent implícito | Sin cambios |
| 6 | Informativo | Ejecución manual del CI desde cualquier rama | Sin cambios |

## Hallazgos

### 1. Media: acciones de GitHub referenciadas por etiqueta

Evidencia: `actions/checkout@v7`, `actions/setup-java@v6` y `gradle/actions/setup-gradle@v6` en `.github/workflows/build.yml`.

Impacto: una etiqueta puede moverse a otro commit. Si el repositorio de una acción se compromete, su código se ejecutaría en el job de publicación, que tiene permiso de escritura y recibe la clave de firma.

Corrección aplicada: cada acción fijada por el SHA de su commit, con la versión en un comentario (checkout v7.0.1, setup-java v6.3.0, setup-gradle v6.4.1). Dependabot ya estaba activo para las acciones y propondrá las actualizaciones.

### 2. Baja: distribución de Gradle sin suma de verificación

Evidencia: `gradle-wrapper.properties` no tenía `distributionSha256Sum`.

Impacto: el wrapper aceptaría una distribución de Gradle alterada en la descarga. El JAR del wrapper sí lo valida `setup-gradle`.

Corrección aplicada: `distributionSha256Sum` fijado con la suma oficial de Gradle 9.9.3. El CI descarga en cada ejecución la suma publicada por Gradle para la versión del wrapper y falla si no coincide con la fijada, así que una actualización de Gradle sin actualizar la suma no pasa.

### 3. Baja: autor del XMP sin sanear

Evidencia: el autor que se escribe en Ajustes se metía en el XMP del DNG escapando solo `& < > "`.

Impacto: un carácter de control (por ejemplo, pegado desde otra app) hace el XMP inválido, y darktable ignoraría todos los metadatos de la foto, etiquetas incluidas. Un texto muy largo agranda cada DNG sin necesidad. No hay inyección posible: el XML se escapa y el texto solo lo escribe el propio usuario.

Corrección aplicada: se eliminan los caracteres de control y el autor se limita a 120 caracteres.

### 4. Informativo: la ubicación viaja dentro del DNG

Evidencia: con "Guardar ubicación (GPS)" activado, cada DNG lleva latitud y longitud en el EXIF. Está desactivado por defecto y pide el permiso solo al activarlo.

Impacto: si compartes un DNG, o una exportación de darktable que conserve los metadatos, compartes dónde se hizo la foto. En casa, eso es tu domicilio.

Recomendación: al publicar fotos, desactivar las etiquetas geográficas en las preferencias de metadatos del módulo de exportación de darktable, o no activar el GPS en fotos hechas en casa.

### 5. Informativo: la galería se abre con un intent implícito

Evidencia: la miniatura abre la foto con `ACTION_REVIEW` (y, si nadie lo atiende, `ACTION_VIEW`) y concede permiso de lectura sobre esa foto a la app que responda.

Impacto: la app que responda (normalmente Google Fotos) puede leer esa foto, con su ubicación si la tiene. El permiso es solo para esa foto y solo apps instaladas en el móvil pueden recibirlo.

### 6. Informativo: ejecución manual del CI desde cualquier rama

Evidencia: el job de publicación se ejecuta con `push` a `main` o con `workflow_dispatch`, que acepta cualquier rama.

Impacto: es lo que permite probar ramas como `r4` antes de unirlas. Solo pueden lanzarlo usuarios con permiso de escritura en el repositorio. La consecuencia práctica es operativa: la release `ultima` puede contener una rama sin probar, y su título indica de qué rama y commit sale.

## Comprobado sin hallazgos

- Permisos del APK final: `CAMERA`, `ACCESS_COARSE_LOCATION`, `ACCESS_FINE_LOCATION` y el permiso de firma que AndroidX genera para receptores no exportados. Sin `INTERNET`. Sin permisos de almacenamiento: los DNG se guardan con MediaStore en Imágenes/RAWcam.

- La ubicación se pide en tiempo de ejecución solo al activar la opción. Si solo se concede la aproximada, se usa esa.

- Componentes exportados:
  - `MainActivity`: obligatoria para el lanzador. No lee datos de los intents.
  - `ProfileInstallReceiver` de AndroidX: protegido por el permiso `DUMP`, que solo tienen el shell y el sistema.
  - No exportados: `DiagnosticsActivity` e `InitializationProvider`.

- `allowBackup="false"`: las preferencias (con el autor) no salen del móvil.

- Release sin `debuggable` y con R8.

- El código no usa WebView, ejecución de procesos ni almacenamiento fuera de MediaStore.

- El retoque del DNG para añadir el XMP solo se hace sobre ficheros que la app acaba de escribir. Si falla la escritura, el fichero pendiente se borra.

- El registro solo emite avisos con excepciones de la cámara, sin datos personales.

- El informe de diagnóstico se genera solo a petición, en Descargas/RAWcam, y no incluye identificadores del dispositivo.

- Firma: la clave está en los secretos `SIGNING_KEYSTORE_BASE64` y `SIGNING_STORE_PASSWORD`. El job de pull requests no recibe secretos y tiene permiso de solo lectura. El job de publicación decodifica la clave en un fichero temporal del runner y lo borra al terminar, también si falla la compilación.
