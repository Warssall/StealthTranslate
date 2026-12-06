# StealthTranslate — Manual de usuario

Traductor **100 % privado** para Android (GrapheneOS, LineageOS y AOSP sin
Google). Sin cuentas, sin telemetría, sin anuncios y sin rastreo. Todo el
texto que traduces se queda en tu dispositivo, salvo que actives
expresamente un proveedor externo.

Hay dos ediciones:

| Edición | Permiso `INTERNET` | Uso |
|---|---|---|
| **Offline Edition** | **No lo tiene** (ni siquiera declarado) | Traducción local total: imposible técnica que la app salga a red. |
| **Hybrid Edition** | Solo si tú lo habilitas | Local por defecto; proveedores externos y descargas de modelos quedan **deshabilitados** hasta que los actives. |

Ambas comparten el mismo código; solo cambia el manifiesto y los ajustes de
conexión.

---

## 1. Instalación

1. Descarga el APK correspondiente desde la página de **releases** del
   repositorio (`ci-latest`): `StealthTranslate-offline-debug.apk` o
   `StealthTranslate-hybrid-debug.apk`.
2. Comprueba el hash con `SHA256SUMS.txt`:
   ```bash
   sha256sum -c SHA256SUMS.txt
   ```
3. Instala con `adb install <apk>` o desde un gestor de archivos. Los APK de
   CI están firmados con la **keystore de depuración**; para distribución
   propia vuelve a firmarlos (ver `docs/RELEASE.md`).

## 2. Los cuatro modos de traducción

### Modo 1 — NMT sin conexión (Bergamot / Mozilla)
- **Biblioteca → Modelos**: verás las rutas del catálogo (p. ej. `en↔es`,
  `en↔ca`, `es↔gl`…). Ninguna descarga es automática:
  - **Descargar** (solo Hybrid y con «Modo sin conexión» desactivado) o
  - **Importar** los archivos `.traineddata`/`.gz`/`.spm` que ya tengas
    (por ejemplo desde otro dispositivo o desde el paquete de Mozilla).
- La app verifica el **SHA-256** de cada archivo antes de instalarlo.
- **Autodetección** de idioma, **cancelación** y traducción por tramos
  (el texto largo se divide automáticamente).

### Modo 2 — LLM local (llama.cpp + GGUF)
- **Biblioteca → Modelos → Importar GGUF…**: elige un archivo `.gguf`.
- El modelo queda activo. En **Ajustes** puedes decidir si el LLM local
  está permitido (por defecto sí, pero solo con texto local).
- Si el dispositivo no tiene suficiente RAM, el modelo puede no caber: usa
  uno más pequeño (3B/7B cuantizado) o activa solo el Modo 1.

### Modo 3 — Proveedores externos (solo Hybrid)
- **Ajustes → Proveedores externos**: añade la URL, el modelo y **tu propia
  clave API**. La clave se guarda cifrada con Keystore del dispositivo
  (nunca en claro, nunca en copias de seguridad).
- Está **deshabilitado por defecto**. La app **nunca** envía tu texto a un
  proveedor tras un fallo local: solo se envía si eliges el motor remoto a
  mano.
- El **registro local de conexiones** (Ajustes) anota motor, bytes, duración
  y resultado — **nunca el texto**.

### Modo 4 — Enrutador híbrido
- En **Traducir → Motor → Auto**, el enrutador decide según la política:
  con «Modo sin conexión» activo solo puede elegir motores locales.

## 3. Pantalla Traducir

1. Elige idioma de origen (o **Detectar**) y destino.
2. Escribe o pega el texto. Botones: **pegar**, **copiar**, **compartir**,
   **borrar**.
3. **Estilo**: Estándar, Formal, Informal, Literario, Técnico, Jurídico,
   Médico, Criptografía de marcas (los términos de glosario no se traducen).
4. **Motor**: Auto / NMT / LLM / Remoto (el remoto solo aparece si está
   permitido).
5. Se muestra el aviso si el resultado salió por red (`REMOTE_PROVIDER_USED`)
   o si hubo pivote por inglés.

## 4. Documentos

**Pestaña Docs** → *Elegir documento…*. Formatos: PDF, DOCX, TXT, MD, HTML,
ODT, EPUB, SRT, VTT, CSV, PPTX, XLSX.

- Se extraen las unidades de texto, se traducen con el mismo servicio local
  y se **reconstruye una copia**; el archivo original no se toca.
- *Guardar copia traducida…* elige dónde escribir el resultado (SAF).
- **Limitación honesta (PDF):** el PDF se regenera con el texto traducido
  (layout simplificado); el diseño vectorial original no se conserva. Los
  PDF con fuentes CID/CJK no se pueden extraer.

## 5. Conversación (voz)

**Pestaña Voz**:

1. *Importar modelo ASR…* — un ZIP de [Vosk](https://alphacephei.com/vosk/)
   (p. ej. `vosk-model-small-es-0.15.zip`). **No se descarga nada solo.**
2. Elige «Tú hablas» (autodetect o fijo) y «Responder en».
3. *Hablar* → concede el permiso de micrófono. Hablas; la app detecta el
   final de tu frase (silencio ~0,7 s), traduce y **lee la respuesta en voz
   alta** con el TTS del sistema.
4. *Detener* libera el micrófono y el modelo.

Requiere que el dispositivo tenga un motor TTS instalado.

## 6. Historial, favoritos y glosarios

- **Historial**: solo local; se guarda salvo **Modo incógnito** (no se
  registra nada). Puedes borrar entradas o todo.
- **Favoritos**: marca traducciones con ⭐ para conservarlas.
- **Glosarios**: `término=traducción`, una por línea. En la pestaña Docs
  puedes aplicarlos; en los estilos «Criptografía de marcas» los términos
  nunca se traducen.

## 7. Centro de Privacidad y Seguridad (Ajustes)

| Control | Qué hace |
|---|---|
| **Modo sin conexión** (activado por defecto) | Bloquea cualquier conexión saliente; el enrutador solo puede elegir motores locales. |
| **Permitir LLM local** | Habilita el Modo 2. |
| **Permitir conexión externa** (Hybrid) | Requisito además de elegir motor remoto. |
| **Registro de conexiones** | Eventos locales sin texto; botón para borrarlo. |
| **PIN de arranque** (4–8 dígitos) | PBKDF2-HMAC-SHA256 (600 000 iteraciones); la app queda bloqueada al inicio. |
| **Desbloqueo con huella/rostro** | Alternativa biométrica al PIN (BiometricPrompt del sistema). |
| **Protección de capturas** (`FLAG_SECURE`) | Impide capturas de pantalla en la app. |
| **Modo incógnito** | No escribe historial. |
| **Tema** | Claro / oscuro / AMOLED / Material You, con dinámico si el SO lo ofrece. |

Las **claves API** no aparecen en logs, en el registro de conexiones ni en
las copias de seguridad (la carpeta de datos está excluida de backup).

## 8. Compartir, widget y ventana flotante

- **Compartir desde otras apps**: el texto llega a Traducir automáticamente.
- **Widget**: muestra la última traducción; toca para abrir la app.
- **Ventana flotante**: ventana superpuesta para traducir sin salir de otra
  app (requiere el permiso «Mostrar sobre otras apps»).

## 9. Preguntas frecuentes

**¿Se envía mi texto a algún servidor?**
No, en modo normal. Solo si cambias el motor a *Remoto* en una edición
Hybrid con las conexiones externas permitidas; entonces lo verás indicado
en el resultado.

**¿Por qué Offline no tiene permiso de INTERNET?**
Es la única garantia verificable: el sistema operativo impide que el proceso
abra conexiones. El CI comprueba este punto en cada build.

**¿Puedo usarlo en GrapheneOS?**
Sí. No depende de Google Play Services ni de ninguna biblioteca de Google
propietaria.

**¿Faltan idiomas?**
El catálogo cubre ~32 rutas (incluye catalán, gallego, vasco, latín…). Si
falta un par, importa sus archivos de modelo (Modo 1) o usa un LLM local.

**¿Dónde están los datos?**
En el almacenamiento privado de la app: `files/` y `databases/`. Puedes
borrarlas desde Ajustes del sistema; la app no tiene copias en la nube.

## 10. Limitaciones conocidas

Consulta `docs/LIMITACIONES.md` para la lista completa y honesta
(traducción automática por tramos, PDF reconstruido, modelos del usuario,
dependencia del TTS/ASR del sistema, etc.).
