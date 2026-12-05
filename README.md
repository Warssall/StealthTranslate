# StealthTranslate

Traductor Android **avanzado, open-source y privacy-first** — sin anuncios, sin telemetría, sin analytics, sin cuentas, sin Play Services. Funciona en GrapheneOS/LineageOS y es plenamente capaz de operar **sin conexión a Internet**.

> **Estado**: en construcción por fases. El núcleo puro (Kotlin) y los dos motores nativos (Bergamot NMT + llama.cpp LLM) están implementados; las capas Android (UI, OCR, voz, documentos, gestión de modelos) siguen en desarrollo. Ver `CHANGELOG` para el detalle por fase.

## Ediciones

| Edición | Permiso `INTERNET` | Comportamiento |
|---|---|---|
| **Offline Edition** | **No lo incluye** | 100 % local: NMT + LLM + OCR + voz en dispositivo |
| **Hybrid Edition** | Incluido | Offline por defecto; proveedores remotos solo con decisión explícita del usuario |

Ambas ediciones comparten el máximo de código posible (flavors de Gradle).

## Modos de traducción

1. **NMT offline** (Bergamot / mozilla-translations) — paquetes por par de idiomas descargados o importados por el usuario, autodetección, cancelación.
2. **LLM en el dispositivo** (llama.cpp) — importación de modelos GGUF, gestor con hilos/contexto/GPU, progreso e interrupción.
3. **IA remota opcional** (OpenAI, Anthropic, Gemini, DeepSeek, Mistral, Groq, OpenRouter, Ollama, LM Studio, LibreTranslate autoalojado) — **deshabilitada por defecto**, claves cifradas en Keystore, nunca auto-fallback.
4. **Router híbrido** — limitado a motores locales salvo autorización explícita.

## Arquitectura

```
core/model · core/json · core/langdetect · core/domain · core/text   ← lógica pura (tests en JVM)
core/data · core/security                                           ← persistencia y cifrado locales
engine/bergamot · engine/llama · engine/remote · engine/router       ← motores
ocr · speech · documents · modelmanager                              ← servicios en dispositivo
features/* · app                                                     ← UI Jetpack Compose + Material 3
```

- Kotlin · Coroutines · Jetpack Compose · Material 3 · Clean Architecture · MVVM
- NDK/JNI para Bergamot y llama.cpp (submódulo pineado a `v1.1.1`)
- Sin KSP/Room/Hilt: DI manual, persistencia en ficheros JSON atómicos

## Compilar

```bash
# Fuentes nativas (mozilla/translations@8eada038, pcre2, llama.cpp)
./scripts/prepare-native.sh

# APKs (requiere Android SDK + NDK)
./gradlew :app:assembleOfflineDebug :app:assembleHybridDebug

# Suite de tests del núcleo (solo JVM, sin SDK)
./scripts/local-test.sh
```

## Privacidad (resumen)

- El modo offline **no tiene permiso de red** en el manifiesto de la edición Offline.
- El interruptor «solo offline» bloquea toda conexión saliente antes de enviar un byte.
- Nunca hay fallback automático local → remoto tras un fallo.
- El registro local de conexiones guarda tamaños y tiempos, **nunca el texto**.
- Claves API cifradas (AES-256-GCM) · PIN con PBKDF2 · exclusión de backups · bloqueo de capturas de pantalla opcional.

## Licencia

Apache-2.0 — ver [`LICENSE`](LICENSE). Terceros (motores, modelos) conservan sus propias licencias; ver `THIRD_PARTY_NOTICES` (en preparación).
