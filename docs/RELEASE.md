# Compilar y firmar para distribución

## Lo que publica el CI

Cada push a la rama genera la release automática **`ci-latest`** con:

- `app-offline-debug.apk` — Offline Edition, debug (sin permiso `INTERNET`)
- `app-hybrid-debug.apk` — Hybrid Edition, debug (permiso `INTERNET`
  presente, modo sin conexión por defecto)
- `app-offline-release-unsigned.apk` / `app-hybrid-release-unsigned.apk` —
  mismas ediciones compiladas con **R8** (minify + shrink), **sin firmar**
- `SHA256SUMS.txt` (los cuatro APK)

Los debug van firmados con la keystore de CI (instalables al momento);
para distribución usa los release y fírmalos (abajo).

Los APK de CI están firmados con la **keystore de depuración** de GitHub
Actions: sirven para probar en tus dispositivos, pero **no deben
distribuirse como release pública** (cualquiera puede regenerar esa clave).

## Firma propia (recomendada)

1. Crea una clave (guarda la contraseña fuera del repositorio, NUNCA la
   subas a git):

   ```bash
   keytool -genkeypair -v -keystore stealthtranslate.keystore \
     -alias stealthtranslate -keyalg RSA -keysize 4096 -validity 10000
   ```

2. Añade (en local, p. ej. `keystore.properties`, ya ignorado por git) y
   compila:

   ```bash
   ./gradlew assembleOfflineRelease assembleHybridRelease
   apksigner sign --ks stealthtranslate.keystore \
     --out StealthTranslate-offline-release.apk \
     app/build/outputs/apk/offline/release/app-offline-release.apk
   ```

3. Verifica: `apksigner verify --print-certs <apk>` y actualiza los hashes
   con `sha256sum <apk>`.

## Requisitos de compilación (idénticos al CI)

- JDK 17+; SDK con `platforms;android-37.2`, `build-tools;37.0.0`,
  `ndk;29.0.13113456`, `cmake;3.31.6`, `cmdline-tools;13114758`.
- `bash scripts/prepare-native.sh` antes del primer build (baja Bergamot
  `8eada038` + PCRE2 `pcre2-10.49`, aplica los7 parches y llama.cpp
  `v1.1.1`).
- `./gradlew assembleOfflineDebug assembleHybridDebug`.

## Verificación de variantes (automática en CI)

El workflow comprueba en cada build, con `aapt2` y `unzip`:

1. que el APK offline **no** declara `android.permission.INTERNET`;
2. que el APK hybrid **sí** lo declara;
3. que ambos contienen `libbergamot_jni`, `libstealth_llama_jni`,
   `liblept`, `libvosk` y `libjnidispatch`.
