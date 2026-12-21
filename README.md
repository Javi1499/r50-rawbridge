# R50 RawBridge

Aplicación nativa para Android (**Kotlin + Jetpack Compose + Material 3**) optimizada para **Samsung Galaxy S24 Ultra** (Android 14/15/16+ y **Samsung DeX**) diseñada para transferir archivos RAW **`.CR3`** originales (y opcionalmente `.JPG` / `.MP4`) desde una **Canon EOS R50** por Wi-Fi usando **PTP/IP (ISO 15740, puerto TCP `15740`)** en modo **EOS Utility**.

No depende de SDKs propietarios cerrados de escritorio.

---

## Arquitectura Modular

| Módulo | Responsabilidad |
|---|---|
| `:app` | Punto de entrada (`RawBridgeApplication`, `MainActivity`), tema AMOLED oscuro, `AndroidManifest.xml` (permisos, `FileProvider`, `dataSync`, metadatos Samsung DeX y `<queries>` para Lightroom). |
| `:core-ptpip` | Codec binario PTP/IP little-endian (`PtpIpCodec`), modelos y constantes (`0xB108` CR3, opcodes estándar y Canon EOS), capa `CameraTransport`, cliente real `PtpIpClientTransport`, servidor local `MockPtpIpServer`, buffer circular de logs, `CameraNetworkManager` (`WifiNetworkSpecifier` + detección de VPN/Private DNS) y `SubnetScanner`. |
| `:core-media` | Base de datos **Room** (`TransferRecordEntity`, `TransferRecordDao`), deduplicación (`TransferDeduplicator`), escritura atómica a `.part` + commit a **MediaStore** (`Pictures/CanonR50/RAW` con `IS_PENDING`), copia opcional SAF y `EditorShareHelper` (Lightroom / `FileProvider`). |
| `:feature-transfer` | Motor de cola resiliente con reintentos y backoff exponencial (`TransferQueueEngine`), `TransferForegroundService` (`dataSync` + `onTimeout` API 35), `AppSettingsStore` (DataStore), `RawBridgeViewModel` y pantallas Compose adaptativas (móvil, tablet y DeX split-pane con atajos de teclado). |

---

## Requisitos y Compilación

- **JDK 17**
- **Android SDK 35** (`compileSdk = 35`, `targetSdk = 35`, `minSdk = 29`)
- **Gradle Wrapper 8.11.1** (incluido en `gradlew` y `gradle/wrapper/gradle-wrapper.jar`)

```bash
# Compilar APK de depuración
./gradlew assembleDebug

# Ejecutar todas las pruebas unitarias (codec PTP/IP, servidor mock, deduplicación y cola)
./gradlew testDebugUnitTest
```

> **Nota:** Los tests de `:core-ptpip` (`MockPtpIpServerIntegrationTest`) levantan un socket TCP real en `127.0.0.1` usando puerto efímero (`0`) para validar el handshake dual-channel, `GetObject`, `GetPartialObject`, verificación `ftypcrx ` + SHA-256 y recuperación ante fallos inyectados.

---

## Cómo usar el Servidor Mock PTP-IP (sin cámara física)

1. Abre **R50 RawBridge** y permanece en la pestaña **Conexión**.
2. Pulsa **Usar Mock R50**.
   - Se inicia `MockPtpIpServer` en `127.0.0.1:15741` (o un puerto libre automático).
   - Simula una **Canon EOS R50 (Mock)** con 8 `.CR3` (con cabecera ISO BMFF `ftypcrx ` real), 3 `.JPG`, 1 `.MP4`, miniaturas JPEG válidas y elementos marcados como favoritos/protegidos.
3. Ve a **Capturas** para probar filtros (`Todos`, `Solo CR3`, `Pendientes`, `Ya transferidos`), **Últimos N**, **Marcar favoritos** y transferencia por lotes.
4. Para probar el **aborto atómico y reintentos** en tiempo real:
   - Ve a **Ajustes → Simulador Mock / QA → Inyectar fallo en primer intento**.
   - La primera descarga falla tras enviar un paquete parcial, el motor aborta el archivo `.part` sin dejar basura en MediaStore y reintenta automáticamente hasta completar con SHA-256 válido.

---

## Checklist de verificación en hardware real (Canon EOS R50)

Las constantes y comandos marcados como `[VERIFY_ON_R50]` en `PtpConstants.kt` deben verificarse contra una **Canon EOS R50** real con la versión de firmware instalada:

1. **Pairing / GUID en `INIT_COMMAND_REQUEST`:**
   - La app envía un GUID RFC-4122 determinístico (`R50RawBridge-S24U`) para que la cámara reconozca el dispositivo en reconexiones posteriores. En el primer emparejamiento en modo **EOS Utility**, confirma en la pantalla LCD de la R50 si solicita aceptar el equipo o mostrar un PIN/estado de espera.
2. **Comandos extendidos Canon EOS (`0x9114` / `0x9115`):**
   - Tras `OpenSession(1)`, `PtpIpClientTransport` envía `EOS_SetRemoteMode (0x9114, [1])` y `EOS_SetEventMode (0x9115, [1])` si la opción está activa en **Ajustes**.
   - Si tu firmware responde `OperationNotSupported (0x2005)` en el flujo Wi-Fi directo, la app **no aborta** la sesión y continúa con comandos ISO 15740 estándar. También puedes desactivarlos desde **Ajustes → Comandos extendidos Canon EOS**.
3. **Descarga de objetos (`0x1009` vs `0x101B` vs `0x9107`):**
   - Por defecto se usa `GetObject (0x1009)` streaming con verificación de tamaño y SHA-256.
   - Si el firmware de la R50 interrumpe descargas largas de `.CR3` (>25 MB), activa **Modo chunks (`GetPartialObject 0x101B`)** en **Ajustes**.
   - Si se requiere `EOS_GetObject (0x9107)` en un firmware específico, revisa la traza en **Logs → Exportar log** y compárala contra una captura Wireshark de EOS Utility.
4. **Código de formato `.CR3` (`0xB108`):**
   - El filtro detecta `.CR3` tanto por extensión como por `formatCode == 0xB108`.
5. **Favoritos / Rating:**
   - Actualmente se expone `isProtectedOrFavorite` a partir del bit de protección PTP (`protectionStatus & 0x0001`) y `keywords`. La calificación por estrellas (1–5) de Canon suele residir en metadata XMP/EXIF o eventos EOS extendidos (`0x9116`).
6. **Diagnóstico:**
   - Usa la pestaña **Logs** (buffer circular de 500 tramas con resumen HEX) y **Exportar log** (`FileProvider`) para compartir el archivo `.log` sin saturar memoria.

---

## Notas para Samsung Galaxy S24 Ultra y Samsung DeX

- **Red sin salida a internet:** Usa la sección **Vincular AP Wi-Fi de la cámara** en la pestaña **Conexión** (`WifiNetworkSpecifier` con `NET_CAPABILITY_INTERNET` removido) para evitar que One UI desvíe el socket PTP/IP por datos móviles 5G.
- **VPN / DNS privado:** Si hay una VPN activa o DNS privado estricto, la pantalla **Conexión** muestra una advertencia porque pueden bloquear el puerto local `15740`.
- **MediaStore y Lightroom:** Los archivos verificados se guardan en `Pictures/CanonR50/RAW` usando `IS_PENDING` (con fallback a `MediaStore.Files` si algún OEM rechaza `image/x-canon-cr3` en `Images`). El botón **Lightroom** apunta a `com.adobe.lrmobile` (declarado en `<queries>`).
- **Samsung DeX (pantalla ≥ 840 dp):** Cambia automáticamente a `PermanentNavigationDrawer` y vista dividida **Capturas + Cola**. Incluye `configChanges` en `MainActivity` para no perder sockets al redimensionar ventanas.
- **Atajos de teclado en DeX:**
  - `Ctrl+1` … `Ctrl+5`: Cambiar sección
  - `Ctrl+R`: Actualizar catálogo o reconectar
  - `Ctrl+A`: Seleccionar todas las capturas visibles
  - `Ctrl+Enter`: Iniciar transferencia de la selección
  - `Escape`: Limpiar selección

---

## Pruebas Unitarias Incluidas

- `core-ptpip`: `PtpIpCodecTest.kt` (serialización/deserialización de tramas, `ObjectInfo` `.CR3` y validación de paquetes corruptos/truncados).
- `core-ptpip`: `MockPtpIpServerIntegrationTest.kt` (handshake completo contra socket real, latencia, `GetObject`, `GetPartialObject`, miniatura JPEG, firma `ftypcrx ` e inyección de fallos).
- `core-media`: `TransferDeduplicatorTest.kt` (clave primaria, fingerprint secundario tras reinicio de cámara, cambio de tamaño y filtro de pendientes).
- `feature-transfer`: `TransferQueueEngineTest.kt` (reintentos con backoff, aborto atómico del temporal ante fallo, agotamiento sin commit corrupto y deduplicación).
