# StealthTranslate

Traductor Android **avanzado, open-source y privacy-first** — sin anuncios,
sin telemetría, sin analytics, sin cuentas, sin Play Services. Funciona en
GrapheneOS/LineageOS y es plenamente capaz de operar **sin conexión a
Internet**.

> **Estado**: funcional. Ambas ediciones compilan en CI y se publican como
> release automática ([`ci-latest`](https://github.com/Warssall/StealthTranslate/releases/tag/ci-latest))
> con verificación de variantes y SHA-256. El detalle de límites está en
> [`docs/LIMITACIONES.md`](docs/LIMITACIONES.md).

## Ediciones

| Edición | Permiso `INTERNET` | Comportamiento |
|---|---|---|
| **Offline Edition** | **No lo incluye** (verificado por CI con `aapt2`) | 100 % local: NMT + LLM + OCR + voz en dispositivo |
| **Hybrid Edition** | Incluido | Offline por defecto; proveedores remotos solo con decisión explícita del usuario |

Ambas ediciones comparten el máximo de código posible (flavors de Gradle).

## Modos de traducción

1. **NMT offline** (Bergamot / mozilla-translations) — paquetes por par de
   idiomas descargados o importados por el usuario, con verificación
   SHA-256, autodetección y cancelación (32 rutas en el catálogo: incluye
   catalán, gallego, vasco, latín…).
2. **LLM en el dispositivo** (llama.cpp `v1.1.1`) — importación de modelos
   GGUF, progreso, sin descargas automáticas.
3. **IA remota opcional** (OpenAI, Anthropic, Gemini, DeepSeek, Mistral,
   Groq, OpenRouter, Ollama, LM Studio, LibreTranslate autoalojado) —
   **deshabilitada por defecto**, claves cifradas en Keystore, nunca
   auto-fallback.
4. **Router híbrido** — limitado a motores locales salvo autorización
   explícita.

## Funciones

- **Texto**: estilos (estándar, formal, informal, literario, técnico,
  jurídico, médico, criptografía de marcas), glosarios, copiar/compartir.
- **Documentos**: PDF, DOCX, TXT, MD, HTML, ODT, EPUB, SRT, VTT, CSV,
  PPTX, XLSX — extracción → traducción → reconstrucción del archivo
  (el original nunca se modifica).
- **Cámara/OCR** (Tesseract con datos importados por el usuario).
- **Voz**: dictado con detección de turnos (Vosk importado), **modo
  conversación** con lectura de respuestas (TTS del sistema).
- **Compartir desde otras apps**, **widget** de última traducción y
  **ventana flotante**.
- **Centro de privacidad**: modo sin conexión, bloqueo de conexiones,
  registro local sin texto, PIN de arranque + huella/rostro, protección de
  capturas, modo incógnito, cifrado Keystore, exclusiones de backup.
- **UI**: Material 3, claro/oscuro/AMOLED/Material You, teléfono y
  tableta.

## Arquitectura

```
core/model · core/json · core/langdetect · core/domain · core/text   ← lógica pura (tests en JVM)
core/data · core/security                                           ← persistencia y cifrado locales
core/ui                                                            ← tema y componentes Compose
engine/bergamot · engine/llama · engine/remote · engine/router       ← motores
ocr · speech · documents · modelmanager                              ← servicios en dispositivo
app                                                                 ← UI Compose + M3 + navegación
```

- Kotlin · Coroutines · Jetpack Compose · Material 3 · Clean
  Architecture · estado por pantalla (ver `docs/DECISIONES.md`)
- NDK/JNI para Bergamot y llama.cpp (submódulo pineado a `v1.1.1`)
- Sin KSP/Room/Hilt: DI manual, persistencia en ficheros JSON atómicos

## Compilar

```bash
# Fuentes nativas (mozilla/translations@8eada038, pcre2-10.49, llama.cpp v1.1.1)
./scripts/prepare-native.sh

# APKs (requiere Android SDK + NDK; ver docs/RELEASE.md para versiones exactas)
./gradlew assembleOfflineDebug assembleHybridDebug

# Suite de tests del núcleo (solo JVM, sin SDK)
./scripts/local-test.sh
```

El CI ejecuta lo mismo, comprueba que el APK offline **no** declara
`INTERNET`, que el hybrid sí, que todos los `.so` nativos están presentes, y
publica los APK + `SHA256SUMS.txt` en la release `ci-latest`.

## Documentación

- [`docs/MANUAL_USUARIO.md`](docs/MANUAL_USUARIO.md) — guía completa en español
- [`docs/LIMITACIONES.md`](docs/LIMITACIONES.md) — límites conocidos (honesto)
- [`docs/SBOM.md`](docs/SBOM.md) — inventario de dependencias y licencias
- [`docs/RELEASE.md`](docs/RELEASE.md) — compilar y firmar para distribución
- [`docs/MODELOS.md`](docs/MODELOS.md) — catálogo de32 rutas NMT + demás modelos
- [`docs/SEGURIDAD.md`](docs/SEGURIDAD.md) — auditoría de seguridad
- [`docs/DECISIONES.md`](docs/DECISIONES.md) — min-SDK, rendimiento, por qué sin ONNX

## Privacidad (resumen)

- La edición Offline **no tiene permiso de red** en el manifiesto.
- El interruptor «solo offline» bloquea toda conexión saliente antes de
  enviar un byte.
- Nunca hay fallback automático local → remoto tras un fallo.
- El registro local de conexiones guarda tamaños y tiempos, **nunca el
  texto**.
- Claves API cifradas (AES-256-GCM en Keystore) · PIN con PBKDF2 (600 k
  iteraciones) · desbloqueo biométrico · exclusión de backups · bloqueo de
  capturas de pantalla.

## Licencia

Apache-2.0 — ver [`LICENSE`](LICENSE). Terceros (Bergamot MPL-2.0, llama.cpp
MIT, Vosk/Tesseract Apache-2.0, PCRE2 BSD…) conservan sus propias licencias;
el inventario completo está en [`docs/SBOM.md`](docs/SBOM.md).
