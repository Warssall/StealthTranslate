# Decisiones técnicas

## min-SDK = 28 (Android 9)

- Cubre el parque real de dispositivos donde privacy-first importa
  (GrapheneOS/LineageOS siguen soportando versiones antiguas) sin pagar el
  coste de compat con Android 8.
- Permite `BiometricPrompt` sin código legado, `java.time` sin desugar
  completo y canales de notificación/permisos modernos.
- Las APIs por debajo de 28 que usamos (p. ej. `TextToSpeech`,
  `AudioRecord`, `AppWidgetManager`) existen desde API 15–21, así que el
  techo no es técnico sino de soporte/seguridad ( parches de seguridad ).
- `compileSdk 37 + minor 2` para Compose 1.12 (Requisito de la BOM
  2026.08); el `minSdk` se mantiene en 28 porque nada de la UI necesita
  más.

## Rendimiento

- **Bergamot**: modelos `base-memory` (~13–25 MB por par), inferencia CPU
  con threads del sistema; traducción por tramos de 1200 caracteres con
  pre/post-procesado para no materializar textos gigantes en memoria.
- **llama.cpp**: carga perezosa del GGUF; caché de UNA sola instancia por
  (ruta + contexto + hilos + capas GPU) para no recargar el modelo en cada
  traducción. Contexto por defecto 4096 (ajustable512–131072).
- **UI**: Compose con estado inmutable; listas con `LazyColumn`; el OCR
  decodifica imágenes con `inSampleSize` acotado a 2400 px para no
  desbordar heap.
- **Red**: solo en Modo 3/descargas; en Offline la pila de red no existe
  en el proceso (sin permiso), cero coste.
- Pruebas de regresión del núcleo en JVM (~117 checks, <30 s) para
  iterar sin compilar Android.

## Por qué NO se usó ONNX Runtime Mobile

La spec sugería ONNX Runtime Mobile como opción de inferencia. Tras
evaluarlo:

1. Los dos motores elegidos (Bergamot y llama.cpp) cubren los Modos 1 y 2
   con **mejor soporte móvil nativo** (JNI directo, sin capa extra) y
   licencias compatibles (MPL-2.0 / MIT).
2. Añadir ONNX significaba ~15–25 MB extra de `.so` en el APK y una segunda
   ruta de modelos sin ninguna ventaja para los pares del catálogo Mozilla
   (que son modelos Bergamot, no ONNX).
3. La regla del proyecto es incluir solo tecnología **valiosa y
   compatible**: ONNX quedaría como dependencia muerta.

Si en el futuro aparece un modelo traductor publicado solo en formato ONNX,
el punto de integración natural sería un `TranslationEngine` nuevo en
`engine/` sin tocar el resto.

## Otras exclusiones deliberadas

- **Room/Hilt/KSP**: persistencia JSON por archivo (auditable, sin
  migraciones opacas) y DI manual (~1 contenedor) — menos magia, mismas
  garantías para una app de este tamaño.
- **Retrofit/Gson**: `HttpTransport` propio (Okhttp plano + `core:json`)
  para control total de redirects, TLS y bytes enviados.
- **Play Services / Firebase / any analytics**: prohibidos por spec.
- **Modelos embebidos en el APK**: prohibidos por tamaño/licencia; todo
  modelo es importado o descargado con consentimiento.
