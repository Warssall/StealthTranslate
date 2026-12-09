# Modelos NMT del catálogo (Modo 1)

Fuente: catálogo oficial de `mozilla/translations` (commit `8eada038`, licencia Apache-2.0), incluido en `scripts/data/mozilla-translation-catalog.json` y embebido en el APK. **Ninguna descarga es automática**: cada par se instala desde la pantalla Biblioteca (descarga con SHA-256 obligatorio en Hybrid, o importación de archivos).

**32 rutas** · versiones `3.x` · arquitecturas `base-memory` / `base` (en-pivot cuando no existe par directo).

| Origen | Destino | Arquitectura | Versión | Tamaño aprox. |
|---|---|---|---|---|
| `de` | `en` | base-memory | 3.0 | 24.3 MB |
| `en` | `de` | base-memory | 3.0 | 24.5 MB |
| `en` | `es` | base-memory | 3.0 | 24.2 MB |
| `en` | `fr` | base-memory | 3.0 | 24.6 MB |
| `en` | `hi` | tiny | 3.0 | 14.2 MB |
| `en` | `id` | tiny | 3.0 | 13.9 MB |
| `en` | `it` | base-memory | 3.0 | 25.3 MB |
| `en` | `ja` | base-memory | 3.0 | 34.6 MB |
| `en` | `ko` | base-memory | 3.1 | 36.3 MB |
| `en` | `nl` | base-memory | 3.0 | 24.7 MB |
| `en` | `pl` | base-memory | 3.0 | 23.7 MB |
| `en` | `pt` | base-memory | 3.0 | 24.7 MB |
| `en` | `ru` | base-memory | 3.1 | 22.7 MB |
| `en` | `th` | base-memory | 3.0 | 23.9 MB |
| `en` | `tr` | tiny | 3.0 | 14.4 MB |
| `en` | `vi` | base-memory | 3.0 | 25.6 MB |
| `en` | `zh-Hans` | base-memory | 3.0 | 35.0 MB |
| `es` | `en` | base-memory | 3.0 | 25.0 MB |
| `fr` | `en` | base-memory | 3.0 | 25.0 MB |
| `hi` | `en` | tiny | 3.0 | 14.8 MB |
| `id` | `en` | tiny | 3.0 | 14.5 MB |
| `it` | `en` | base-memory | 3.0 | 25.0 MB |
| `ja` | `en` | base-memory | 3.1 | 36.4 MB |
| `ko` | `en` | base-memory | 3.1 | 35.5 MB |
| `nl` | `en` | base-memory | 3.0 | 24.5 MB |
| `pl` | `en` | base-memory | 3.0 | 24.4 MB |
| `pt` | `en` | base-memory | 3.0 | 24.4 MB |
| `ru` | `en` | base-memory | 3.1 | 24.2 MB |
| `th` | `en` | base-memory | 3.0 | 24.5 MB |
| `tr` | `en` | tiny | 3.0 | 14.5 MB |
| `vi` | `en` | tiny | 3.0 | 14.5 MB |
| `zh-Hans` | `en` | base-memory | 3.1 | 36.5 MB |

## Otros modelos soportados

- **GGUF (llama.cpp)** — cualquier modelo compatible con `v1.1.1`; importado por el usuario desde Biblioteca → Importar GGUF.
- **Tesseract `.traineddata`** — pares de OCR desde `github.com/tesseract-ocr/tessdata_fast` (40 códigos mapeados en `Tessdata`); importados en pestaña OCR.
- **Vosk (ASR)** — ZIP de `alphacephei.com/vosk/models`; importado en pestaña Voz.

Todos ellos llevan verificación de integridad (SHA-256 en el catálogo NMT, cabecera/tamaño en `.traineddata`) y se almacenan solo en el dispositivo.
