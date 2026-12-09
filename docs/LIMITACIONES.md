# Limitaciones conocidas (StealthTranslate)

Documento honesto de lo que **no** hace la app o lo que hace con reservas.
Nada de esto está oculto ni se presenta como terminado si no lo es.

## Traducción (Modo 1 — NMT local)

- **Pivote por inglés**: las rutas que no existen en el catálogo de Mozilla
  se traducen `origen → inglés → destino`. Es exacto para la mayoría de
  casos, pero puede acumular errores en cadenas largas.
- **Tramos**: los textos se dividen en fragmentos (~1200 caracteres) con
  contexto reducido; frases muy largas o con referencias cruzadas pierden
  algo de coherencia.
- **Cobertura**: el catálogo trae 32 rutas oficiales. Para otros pares hay
  que importar modelos compatibles (formato Bergamot) o usar el Modo 2.
- **Sin detección perfecta**: la autodetección es estadística; en textos
  muy cortos puede fallar (se puede fijar el idioma a mano).

## LLM local (Modo 2 — llama.cpp / GGUF)

- **La calidad depende del modelo que importes.** No se descarga nada; un
  modelo pequeño traducirá peor que el NMT en pares directos.
- **Memoria**: en dispositivos con poca RAM, modelos de 7B+ no caben. Usa
  cuantizaciones Q4 y modelos pequeños.
- **Velocidad**: sin GPU (Vulkan/CLB) en CPUs mediocres, la traducción de
  párrafos puede tardar segundos.
- La ventana de contexto es finita: textos muy largos se recortan por la
  izquierda antes de truncar.

## Proveedores externos (Modo 3)

- Solo en **Hybrid Edition** y solo tras dos decisiones explícitas del
  usuario (permitir conexión + elegir motor Remoto). Nunca hay respaldo
  automático local→externo.
- La calidad y privacidad dependen del proveedor que elijas: **tu texto
  viaja a sus servidores**. La app lo señala en el resultado.
- Algunos proveedores bloquean claves desde móviles o exigen registro en su
  web: es responsabilidad suya, no de la app.

## Documentos

- **PDF**: el archivo se **regenera** con el texto traducido; se pierde el
  diseño vectorial original (imágenes, disposición exacta). Los PDF con
  fuentes CID/CJK no se pueden extraer.
- **Formatos Office/EPUB**: se conserva la estructura del contenedor y el
  marcado; el texto de las unidades se sustituye. Cambios complejos de
  formato en tablas anidadas pueden simplificarse.
- **CSV**: se respeta el dialecto detectado, pero traducir puede romper
  celdas si contienen separadores dentro de comillas no estándar.
- **Subtítulos (SRT/VTT)**: tiempos intactos; la longitud del texto
  traducido puede descuadrar respecto al hueco original.

## Voz (conversación y dictado)

- **ASR**: necesita un modelo Vosk importado por ti (ZIP). No se incluye
  ningún modelo por tamaño/licencia; sin modelo no hay dictado.
- La calidad del ASR depende del modelo y del ruido; en dispositivos sin
  permiso de micrófono o con otro app usando la cámara de audio, falla.
- **Turnos**: la detección de fin de frase usa silencio (~0,7 s) y el
  resultado interno de Vosk; en habla muy continua puede cortar pronto o
  tarde.
- **TTS**: usa el motor del sistema. Si no hay TTS instalado o no soporta
  el idioma, no leerá la respuesta (se avisa en pantalla).

## OCR (cámara)

- Re Tessdata del idioma importado (p. ej. `spa.traineddata`); sin datos de
  entrenamiento no hay OCR.
- La calidad depende de la iluminación y la nitidez; no es OCR
  estructurado (no preserva maquetación).

## Privacidad — lo que SÍ y lo que NO

- **Sí**: sin cuentas, sin telemetría, sin analytics, sin Firebase/Play
  Services, sin anuncios, sin SDK de terceros de recopilación.
- **Sí**: Offline Edition **no declara** el permiso `INTERNET` (lo verifica
  el CI en cada build).
- **NO es infalible**: la seguridad del PIN depende de la robustez del
  dispositivo; el cifrado Keystore no protege contra un dispositivo
  desbloqueado y con root. La protección de capturas (`FLAG_SECURE`) puede
  ser desactivada por ROMs modificadas.
- El **registro de conexiones** anota motor/bytes/tiempo/resultado, nunca
  el texto traducido.

## Distribución

- Los APK de CI se firman con **keystore de depuración**. Para publicar
  (F-Droid, tu propio sitio) hay que volver a firmar con tu clave
  (ver `docs/RELEASE.md`).
- No hay actualizador automático ni canales OTA (sería una conexión no
  solicitada).

## Plataformas

- Probado en compilación para `arm64-v8a` y `armeabi-v7a` (CI). `x86_64`
  emulador: los binarios nativos se compilan para las arquitecturas del
  Gradle; si usas emulador x86_64, compila con esa ABI.
- minSdk 28 (Android 9). En GrapheneOS/LineageOS funciona sin servicios de
  Google.
