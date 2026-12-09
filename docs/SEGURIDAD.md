# Auditoría de seguridad — StealthTranslate

Revisión manual de la superficie de seguridad del proyecto (spec §12 y §17).
No es una certificación externa; documenta el diseño, lo verificado y lo que
queda bajo responsabilidad del usuario.

## 1. Superficie de red

| Riesgo | Mitigation | Estado |
|---|---|---|
| Conexiones no deseadas | Offline Edition **no declara** `INTERNET`; el CI lo verifica con `aapt2 dump badging` en cada build | ✅ verificado por CI |
| Fallback silencioso local→remoto | `EnginePolicy.allowRemote=false` por defecto; el router solo puede elegir remoto con permiso explícito + «Modo sin conexión» apagado | ✅ código + tests |
| Cleartext | `network_security_config` solo permite cleartext a `10.0.2.2`/`localhost` (debug de proveedores locales); TLS con validación completa en el resto | ✅ |
| Redirecciones en proveedores remotos | `HttpTransport` rechaza redirecciones (`followRedirects=false`) | ✅ |
| Filtrado de texto por logs | El registro de conexiones almacena motor, bytes, duración y resultado — **nunca el texto** | ✅ |

## 2. Almacenamiento local

| Riesgo | Mitigation | Estado |
|---|---|---|
| Claves API en claro | Guardadas con `EncryptedFileStore` (AES-256-GCM, clave derivada del Keystore del dispositivo) | ✅ |
| PIN en claro | PBKDF2-HMAC-SHA256 con **600 000 iteraciones** + salt aleatorio por PIN; comparación en tiempo constante | ✅ tests JVM |
| Robo de copias de seguridad | `allowBackup=false` + `dataExtractionRules` excluye `files/` y `databases/` | ✅ manifiesto |
| Historial sensible | Modo incógnito no escribe historial; borrado individual y total | ✅ |
| Modelos falsificados | Instalación NMT exige SHA-256 del catálogo; `.traineddata` valida cabecera + tamaño (+ SHA opcional) | ✅ |

## 3. Interfaz y sistema

- **`FLAG_SECURE`** opcional (protección de capturas) conmutable en Ajustes.
- **PIN de arranque + biometría**: la app arranca bloqueada; el PIN nunca
  se muestra ni se registra; la biometría usa `BiometricPrompt` del sistema
  (la app no ve datos biométricos).
- **Ventana flotante**: permiso `SYSTEM_ALERT_WINDOW` otorgado por el
  usuario desde la UI del sistema; sin él el servicio no crea ventana.
- **FileProvider** de la cámara expone solo `cache-path ocr/` con
  `exported=false` + `grantUriPermissions`.
- **Zip-slip**: la importación de modelos Vosk valida rutas canónicas.

## 4. Inyección de prompts (LLM)

- Los textos a traducir se tratan como **datos**, no como instrucciones:
  van delimitados en la plantilla de prompt (`TranslationPrompt`) y el
  sistema añade la política de estilo por separado.
- Las «instrucciones personalizadas» son un parámetro explícito del
  usuario final, no contenido de terceros.

## 5. Dependencias

- Inventario completo en [`SBOM.md`](SBOM.md); todas las coordenadas van
  pineadas (sin rangos `+` ni `latest`).
- Wrapper de Gradle verificado por SHA-256.
- Sin SDK de analítica, sin Play Services, sin bibliotecas de anuncios.

## 6. Limitaciones (honestidad)

- Un dispositivo con **root** puede leer el almacenamiento privado; el
  cifrado Keystore no protege contra eso.
- La protección de capturas puede ser ignorada por ROMs modificadas.
- El PIN de 4–8 dígitos es un gate de conveniencia, no una barrera contra
  ataques forenses con el dispositivo desbloqueado.
- Los APK de CI usan keystore de depuración (ver `RELEASE.md`): para
  distribución, firma con tu clave.
- No hay bug bounty ni auditoría externa contratada; los hallazgos se
  publican como issues en el repositorio.

## 7. Cómo reportar un problema

Abre un **issue** en `github.com/Warssall/StealthTranslate` con la
etiqueta `security` y describe pasos de reproducción. No incluyas claves
API ni textos privados en el reporte.
