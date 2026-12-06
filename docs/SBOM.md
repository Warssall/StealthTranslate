# SBOM — StealthTranslate (Bill of Materials)

Inventario de dependencias **declaradas** (fuente: `gradle/libs.versions.toml`
y los `build.gradle.kts` del repositorio). Generado y revisado manualmente;
el CI compila exactamente contra estas coordenadas. Todas son de licencia
Apache-2.0, MPL-2.0 o BSD-compatible (detalle por componente).

## Herramientas de compilación

| Componente | Versión | Licencia |
|---|---|---|
| Gradle | 9.6.0 (wrapper, SHA-256 `bbaeb2fe…529a01`) | Apache-2.0 |
| Android Gradle Plugin | 9.4.0 | Apache-2.0 |
| Kotlin | 2.5.0 | Apache-2.0 |
| Compose Compiler Plugin | 2.2.10 | Apache-2.0 |
| NDK | 29.0.13113456 | Apache-2.0 (herramientas) |
| CMake | 3.31.6 | BSD-3-Clause |

## Dependencias de la app (Maven)

| Coordenada | Versión | Licencia | Uso |
|---|---|---|---|
| `androidx.core:core-ktx` | 1.17.0 | Apache-2.0 | Compatibilidad |
| `androidx.activity:activity-compose` | 1.12.4 | Apache-2.0 | Activity + Compose |
| `androidx.lifecycle:lifecycle-runtime-compose` | 2.10.0 | Apache-2.0 | Ciclo de vida |
| `androidx.lifecycle:lifecycle-viewmodel-compose` | 2.10.0 | Apache-2.0 | ViewModel |
| `androidx.datastore:datastore-preferences` | 1.2.1 | Apache-2.0 | Preferencias |
| `androidx.biometric:biometric` | 1.1.0 | Apache-2.0 | Desbloqueo biométrico |
| `androidx.appcompat:appcompat` | 1.7.0 | Apache-2.0 | Tema base |
| `androidx.compose:compose-bom` | 2026.08.00 | Apache-2.0 | Fija versiones Compose |
| `androidx.compose.ui:ui` (+ tooling, material3, icons-extended) | vía BOM | Apache-2.0 | UI |
| `org.jetbrains.kotlinx:kotlinx-coroutines-core/-android/-test` | 1.10.2 | Apache-2.0 | Concurrencia |
| `com.squareup.okhttp3:okhttp` | 4.12.0 | Apache-2.0 | HTTP (solo descargas/remoto) |
| `org.jsoup:jsoup` | 1.18.1 | MIT | Extracción HTML |
| `com.tom-roush:pdfbox-android` | 2.0.27.0 | Apache-2.0 | PDF |
| `cz.adaptech.tesseract4android:tesseract4android` | 4.9.0 (JitPack) | Apache-2.0 | OCR Tesseract + leptonica |
| `com.alphacephei:vosk-android` | 0.3.75 (`@aar`) | Apache-2.0 | ASR sin conexión |
| `net.java.dev.jna:jna` | 5.18.1 (`@aar`) | Apache-2.0 | Enlace nativo de Vosk |
| `com.android.tools:desugar_jdk_libs` | 2.1.4 | Apache-2.0 | API 28+ |
| `junit:junit` | 4.13.2 | EPL-1.0 | Pruebas |
| `androidx.test.ext:junit` / `espresso-core` | 1.3.0 / 3.7.0 | Apache-2.0 | Pruebas |

## Código nativo (submódulos / third_party)

| Componente | Versión | Licencia | Uso |
|---|---|---|---|
| `mozilla/translations` (Bergamot) | commit `8eada038` | MPL-2.0 | NMT local (Modo 1) |
| `pcre2` | tag `pcre2-10.49` | BSD-3-Clause | Expresiones (vía Bergamot) |
| `llama.cpp` | tag `v1.1.1` (submódulo) | MIT | LLM local (Modo 2) |
| Ruy, sentencepiece, Eigen (prefijados por el parche de Bergamot) | según árbol Mozilla | Apache-2.0 / MIT | Matrices, tokenización |

Los binarios nativos se generan en CI con `scripts/prepare-native.sh`
(clonado exacto + parches verificados); **no** se empaquetan modelos ni
pesados multi-GB en el APK.

## Notas de integridad

- Gradle Wrapper verificado por SHA-256 en `gradle-wrapper.properties`.
- Modelos NMT: verificación **obligatoria** SHA-256 antes de instalar
  (`modelmanager`).
- Sin KSP, Room, Hilt, Retrofit, Gson, Play Services, Firebase ni
  bibliotecas de análisis.
- El APK offline **no contiene** código de red: sin permiso `INTERNET`,
  verificado en CI con `aapt2 dump badging`.

> Para un SBOM mecánico (CycloneDX) ejecuta
> `./gradlew :app:dependencies --configuration offlineRuntimeClasspath`
> y exporta el árbol; este documento refleja las fijaciones revisadas a
> mano en el repositorio.
