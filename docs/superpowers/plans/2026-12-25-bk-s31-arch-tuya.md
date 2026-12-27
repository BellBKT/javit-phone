# BK Phone Main (ESP32-S31 Architecture Parity + Tuya Smart Home) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Refactor `javit-phone` (`com.javit.companion`) to match `esp32s31`'s 3-layer architecture + Unified Action Bus (`BkActionBus`) with voice-driven portrait screen summoning (`open_screen`), and implement full Tuya Smart Home control (Cloud OpenAPI HMAC-SHA256 + IR + Portrait `SmartHomeCenter`).

**Architecture:** Mirror `esp32s31`'s `board/ -> core/ -> ui/` separation as Android `storage/audio/security` → `core/{action,agent,ai,settings}` + `smarthome/` → `ui/{nav,home,centers}`. Both Compose UI interactions and Gemini function calls route through `BkActionBus`, mutating reactive `StateFlow` state (including `activeScreen: BkScreen`) from a single source of truth. Pure-Kotlin domain logic (`AtomicFileStore`, `BkActionBus`, `TuyaSign`, `TuyaCloudClient`) stays Android-free so every unit test runs on JVM in CI without an emulator.

**Tech Stack:** Kotlin 2.1.0, AGP 8.7.3, Gradle 8.11.1, JDK 17, Jetpack Compose BOM 2025.01.00, Material 3, Filament 1.56.0, JUnit 4.13.2, `org.json:json:20240303`, Android Keystore (`KeyVault`).

**Spec:** `docs/superpowers/specs/2026-12-25-bk-s31-architecture-design.md`

## Global Constraints

- Package ID MUST remain `com.javit.companion`; `compileSdk = 35`, `targetSdk = 35`, `minSdk = 26`.
- Legacy Companion mode (`JavitTcpClient`, `JavitDiscovery`, `JavitAudioEngine`, `JavitWakeListener`) and `chat_history.json` (`[{r,x,t}]`) MUST remain intact and functional.
- Satellite UDP protocol (`47810`/`47811`, HMAC-SHA256) and `firmware/` in `javit-robot-es3c28p` MUST NOT be altered.
- Zero secrets (Gemini API key, Tuya Access ID/Secret, tokens) in source, APK, logs, or plaintext backups; store all credentials via Android Keystore (`KeyVault`).
- Zero recurring-cost backend; phone calls Gemini API and Tuya Cloud OpenAPI directly.
- Keep BK 3D model (`bk_avatar.glb`, navy/white/black/cyan) and keep `BkHome` Filament surface alive underneath overlay screens to prevent Filament create/destroy crashes.
- Build & unit tests run via GitHub Actions (`gradle testDebugUnitTest compileReleaseKotlin --no-daemon`) because local Windows host lacks JDK/Android SDK; do NOT claim tests passed unless verified by CI output.
- Work on branch `phone-main/s31-arch` (branched from `phone-main/m0-m1`); never merge to `main` automatically.

## Review Focus

1. **Corrupted/partial writes on power loss or HyperOS process kill:** `AtomicFileStore.readText()` MUST automatically fall back to `.tmp` then `.bak` when the primary file is missing or unreadable, and `writeText()` MUST write `.tmp` first, rotate existing primary to `.bak`, then replace primary (pinned in Task 1).
2. **Thai & English voice aliases for screen navigation:** `BkScreen.parse()` MUST map natural Thai/English phrases (e.g., `"สวิตช์ไฟ"`, `"ไฟ"`, `"tuya"`, `"smart_home"`, `"สมาร์ทโฮม"`, `"ความจำ"`, `"งาน"`, `"แอป"`, `"แชท"`, `"ตั้งค่า"`, `"หน้าแรก"`) cleanly and return `null` with a list of valid screens on unknown names instead of crashing (pinned in Task 2).
3. **Tuya token expiry (`1010`/`1011`) and credential/clock errors (`1004`/`2009`/`1106`):** `TuyaCloudClient` MUST retry once with a fresh token on `1010`/`1011`, map auth/permission errors to clear Thai guidance, and NEVER include `accessSecret` or `accessToken` in any returned message or exception (pinned in Task 5).
4. **Tuya signing, multi-channel switches, v1/v2 light scaling, and IR AC fallback:** `TuyaSign` MUST match every worked example and scaling boundary from `firmware/host_tests/test_tuya.cpp`, and IR AC control MUST fall back from `/v2.0/infrareds/...` to `/v1.0/devices/{id}/commands` when Tuya returns `1106` (pinned in Tasks 4 & 5).
5. **Plaintext secret hygiene when importing `esp32s31`'s `tuya.json`:** `TuyaConfigImport` MUST extract `cloud.access_id`, `cloud.access_secret`, and `cloud.region` into `KeyVault` and persist only non-secret device metadata (`id`, `name`, `room`, `dp`, `via`) in `AtomicFileStore`, rejecting malformed JSON without overwriting existing config (pinned in Task 5).

---

## File Structure Map

**Create:**
- `javit-mobile/app/src/main/java/com/javit/companion/storage/AtomicFileStore.kt` — Atomic `.tmp` → `.bak` → primary file read/write with auto-recovery and thread synchronization.
- `javit-mobile/app/src/main/java/com/javit/companion/core/settings/BkSettingsStore.kt` — Persistent phone-main settings (`phoneMode`, `wakeMode`, `consolidate`, `tuyaRegion`, `favoritePackages`) backed by `AtomicFileStore`.
- `javit-mobile/app/src/main/java/com/javit/companion/ui/nav/BkScreen.kt` — Sealed/typed Portrait screen definitions (`Home`, `SmartHome`, `Memory`, `Tasks`, `Apps`, `Chat`, `System`, plus reserved post-MVP identifiers) and EN/TH alias parser.
- `javit-mobile/app/src/main/java/com/javit/companion/core/action/BkActionBus.kt` — Unified Action Bus (`StateFlow<BkScreen>`, navigation + domain action dispatch, `open_screen` & `go_home` Gemini `Tool` factories).
- `javit-mobile/app/src/main/java/com/javit/companion/data/audio/BkAudioCoordinator.kt` — Dedicated audio pipeline coordinator separating voice listen/TTS/wake-pause from `JavitViewModel`.
- `javit-mobile/app/src/main/java/com/javit/companion/smarthome/TuyaSign.kt` — Pure-Kotlin port of `TuyaSign.h` (HMAC-SHA256 signing, hosts, Thai categories, switch codes, light/color scaling, AC codes, capabilities).
- `javit-mobile/app/src/main/java/com/javit/companion/smarthome/SmartHomeModels.kt` — `SwitchTransport`, `SmartDevice`, `TuyaCredentials`, `SmartHomeState`, `TuyaConfigImport`.
- `javit-mobile/app/src/main/java/com/javit/companion/smarthome/TuyaCloudClient.kt` — `SmartHomeHttpTransport` interface + `HttpTuyaTransport` + `TuyaCloudClient` (token caching/retry, device list, IR hub enrichment, switch/light/AC/IR control, `smart_home` tool).
- `javit-mobile/app/src/main/java/com/javit/companion/smarthome/SmartHomeController.kt` — Reactive `StateFlow<SmartHomeState>` controller combining `TuyaCloudClient`, `KeyVault`, and cached device/room metadata for both UI and AI tool calls.
- `javit-mobile/app/src/main/java/com/javit/companion/ui/centers/SmartHomeCenter.kt` — Portrait Tuya Smart Home UI (room chips, 2-column switch/light cards, brightness/color-temp/AC controls, quick setup CTA, persistent Mic FAB).
- `javit-mobile/app/src/main/java/com/javit/companion/ui/centers/CenterPlaceholders.kt` — Portrait `MemoryCenter` and `TasksCenter` (clean ready-to-wire UI shells with persistent Mic button and roadmap status).
- `javit-mobile/app/src/test/java/com/javit/companion/AtomicFileStoreTest.kt`
- `javit-mobile/app/src/test/java/com/javit/companion/ActionBusTest.kt`
- `javit-mobile/app/src/test/java/com/javit/companion/TuyaSignTest.kt`
- `javit-mobile/app/src/test/java/com/javit/companion/TuyaClientTest.kt`

**Modify:**
- `javit-mobile/app/src/main/java/com/javit/companion/data/local/ChatHistoryStore.kt` — Delegate persistence to `AtomicFileStore` (keeping exact `[{r,x,t}]` JSON format).
- `javit-mobile/app/src/main/java/com/javit/companion/viewmodel/JavitViewModel.kt` — Thin orchestrator delegating to `BkActionBus`, `BkAudioCoordinator`, `BkSettingsStore`, and `SmartHomeController`; update system prompt to expose `open_screen` and `smart_home`.
- `javit-mobile/app/src/main/java/com/javit/companion/ui/home/BkHome.kt` — Add Portrait shortcut row/trigger for Smart Home (`ไฟ`), Apps, Chat, Settings without crowding BK 3D.
- `javit-mobile/app/src/main/java/com/javit/companion/MainActivity.kt` — Drive navigation from `vm.actionBus.screen` (`BkScreen`), render Portrait Centers (`SmartHome`, `Memory`, `Tasks`, `Chat`, `System`) + `AppDrawer` while keeping `BkHome` alive underneath; add Tuya credentials + `tuya.json` import in `SystemScreen`.
- `javit-mobile/app/build.gradle.kts` — Bump `versionCode` (13 → 14) and `versionName` (`"0.7.0"` → `"0.8.0"`).
- `docs/PHONE_MAIN_STATUS.md`, `docs/PHONE_MAIN_MIGRATION_MAP.md`, `docs/PHONE_MAIN_TASKS.md`, `docs/PHONE_MAIN_TESTS.md` — Record `esp32s31` audit, architecture parity, and new test cases.

---

### Task 1: Atomic File Storage & Settings (`esp32s31` Storage Safety)

**Files:**
- Create: `javit-mobile/app/src/main/java/com/javit/companion/storage/AtomicFileStore.kt`
- Create: `javit-mobile/app/src/main/java/com/javit/companion/core/settings/BkSettingsStore.kt`
- Modify: `javit-mobile/app/src/main/java/com/javit/companion/data/local/ChatHistoryStore.kt:13-57`
- Test: `javit-mobile/app/src/test/java/com/javit/companion/AtomicFileStoreTest.kt`

**Interfaces:**
- Consumes: `java.io.File`, `org.json.JSONObject`
- Produces:
  - `class AtomicFileStore(private val file: File)` with `fun writeText(content: String): Boolean`, `fun readText(validator: (String) -> Boolean = { true }): String?`, `fun deleteAll(): Boolean`
  - `data class BkSettings(val phoneMode: Boolean = true, val wakeMode: Int = 1, val consolidate: Boolean = false, val tuyaRegion: String = "sg", val favoritePackages: List<String> = emptyList())`
  - `class BkSettingsStore(private val store: AtomicFileStore)` with `fun load(): BkSettings`, `fun save(settings: BkSettings): Boolean`

- [ ] **Step 1: Write unit tests in `AtomicFileStoreTest.kt`**

```kotlin
class AtomicFileStoreTest {
    @Test fun writeCreatesBackupAndReadsLatest() {
        val dir = createTempDirectory("bk-atomic").toFile()
        val store = AtomicFileStore(File(dir, "state.json"))
        assertTrue(store.writeText("""{"v":1}"""))
        assertTrue(store.writeText("""{"v":2}"""))
        assertEquals("""{"v":2}""", store.readText())
        assertTrue(File(dir, "state.json.bak").exists())
        assertEquals("""{"v":1}""", File(dir, "state.json.bak").readText())
    }

    @Test fun recoversFromTmpThenBakWhenPrimaryCorrupt() {
        val dir = createTempDirectory("bk-recover").toFile()
        val primary = File(dir, "ltm.jsonl")
        val tmp = File(dir, "ltm.jsonl.tmp")
        val bak = File(dir, "ltm.jsonl.bak")
        primary.writeText("{broken")
        bak.writeText("""{"id":1}""")
        val store = AtomicFileStore(primary)
        val validJson: (String) -> Boolean = { runCatching { JSONObject(it) }.isSuccess }
        assertEquals("""{"id":1}""", store.readText(validJson))
        // .tmp takes precedence over .bak if valid
        primary.writeText("{broken")
        tmp.writeText("""{"id":2}""")
        assertEquals("""{"id":2}""", store.readText(validJson))
    }

    @Test fun settingsRoundTripAndDefaultsOnCorrupt() {
        val dir = createTempDirectory("bk-settings").toFile()
        val settingsStore = BkSettingsStore(AtomicFileStore(File(dir, "settings.json")))
        assertEquals(BkSettings(), settingsStore.load())
        val updated = BkSettings(phoneMode = false, wakeMode = 2, consolidate = true, tuyaRegion = "us", favoritePackages = listOf("com.example.a"))
        assertTrue(settingsStore.save(updated))
        assertEquals(updated, settingsStore.load())
    }
}
```

- [ ] **Step 2: Implement `AtomicFileStore` in `storage/AtomicFileStore.kt`**

Synchronize reads/writes per instance (`private val lock = Any()`). `writeText`: ensure parent dir exists, write UTF-8 to `File("${file.path}.tmp")`, copy/move existing primary to `File("${file.path}.bak")`, move/replace `.tmp` to `file` (on Windows/Android fallback to delete-then-rename if `renameTo` returns false, restoring `.bak` on failure). `readText(validator)`: try `file`, then `.tmp`, then `.bak`, returning the first existing file whose text passes `validator` (and promoting recovered `.tmp`/`.bak` back to primary).

- [ ] **Step 3: Implement `BkSettings` and `BkSettingsStore` in `core/settings/BkSettingsStore.kt`**

Serialize/deserialize via `org.json.JSONObject` with default values (`phoneMode = true`, `wakeMode = 1`, `consolidate = false`, `tuyaRegion = "sg"`, `favoritePackages = emptyList()`). Validate with `JSONObject(it)` validator when reading from `AtomicFileStore`.

- [ ] **Step 4: Update `ChatHistoryStore.kt` to use `AtomicFileStore`**

Replace direct `file.readText`/`file.writeText`/`file.delete` in `ChatHistoryStore` with `AtomicFileStore(file)` validating `JSONArray(it)`. Preserve exact `[{r,x,t}]` schema and 250-message cap.

- [ ] **Step 5: Commit**

```bash
git add javit-mobile/app/src/main/java/com/javit/companion/storage/AtomicFileStore.kt \
        javit-mobile/app/src/main/java/com/javit/companion/core/settings/BkSettingsStore.kt \
        javit-mobile/app/src/main/java/com/javit/companion/data/local/ChatHistoryStore.kt \
        javit-mobile/app/src/test/java/com/javit/companion/AtomicFileStoreTest.kt
git commit -m "feat(storage): add esp32s31-style atomic .tmp/.bak store and BkSettingsStore"
```

---

### Task 2: Portrait Navigation (`BkScreen`) & Unified Action Bus (`BkActionBus`)

**Files:**
- Create: `javit-mobile/app/src/main/java/com/javit/companion/ui/nav/BkScreen.kt`
- Create: `javit-mobile/app/src/main/java/com/javit/companion/core/action/BkActionBus.kt`
- Test: `javit-mobile/app/src/test/java/com/javit/companion/ActionBusTest.kt`

**Interfaces:**
- Consumes: `com.javit.companion.core.agent.Tool`, `kotlinx.coroutines.flow.MutableStateFlow`, `kotlinx.coroutines.flow.StateFlow`
- Produces:
  - `sealed interface BkScreen` with `Home`, `SmartHome(val filterRoom: String? = null)`, `Memory(val query: String? = null)`, `Tasks`, `Apps(val query: String? = null)`, `Chat`, `System`
  - `object BkScreenParser` with `fun parse(raw: String, filter: String? = null): BkScreen?` and `val supportedNames: List<String>`
  - `class BkActionBus` with:
    - `val screen: StateFlow<BkScreen>`
    - `fun openScreen(target: BkScreen)`
    - `fun goHome()`
    - `fun openScreenTool(): Tool` (tool name `"open_screen"`, args `screen: String`, optional `filter: String`)
    - `fun goHomeTool(): Tool` (tool name `"go_home"`)

- [ ] **Step 1: Write unit tests in `ActionBusTest.kt`**

```kotlin
class ActionBusTest {
    @Test fun parsesThaiAndEnglishScreenAliases() {
        assertEquals(BkScreen.SmartHome("ห้องนอน"), BkScreenParser.parse("สวิตช์ไฟ", "ห้องนอน"))
        assertEquals(BkScreen.SmartHome(null), BkScreenParser.parse("tuya"))
        assertEquals(BkScreen.SmartHome(null), BkScreenParser.parse("smart_home"))
        assertEquals(BkScreen.Memory("กาแฟ"), BkScreenParser.parse("ความจำ", "กาแฟ"))
        assertEquals(BkScreen.Tasks, BkScreenParser.parse("งาน"))
        assertEquals(BkScreen.Apps("line"), BkScreenParser.parse("แอป", "line"))
        assertEquals(BkScreen.Chat, BkScreenParser.parse("แชท"))
        assertEquals(BkScreen.System, BkScreenParser.parse("ตั้งค่า"))
        assertEquals(BkScreen.Home, BkScreenParser.parse("หน้าแรก"))
        assertNull(BkScreenParser.parse("unknown_panel"))
    }

    @Test fun openScreenToolUpdatesReactiveState() {
        val bus = BkActionBus()
        assertEquals(BkScreen.Home, bus.screen.value)
        val res = bus.openScreenTool().run(JSONObject("""{"screen":"สวิตช์ไฟ Tuya","filter":"ห้องนั่งเล่น"}"""))
        assertEquals("smart_home", res.getString("opened"))
        assertEquals(BkScreen.SmartHome("ห้องนั่งเล่น"), bus.screen.value)
        val err = bus.openScreenTool().run(JSONObject("""{"screen":"spaceship"}"""))
        assertTrue(err.has("error"))
        assertEquals(BkScreen.SmartHome("ห้องนั่งเล่น"), bus.screen.value)
        bus.goHomeTool().run(JSONObject())
        assertEquals(BkScreen.Home, bus.screen.value)
    }
}
```

- [ ] **Step 2: Implement `BkScreen` & `BkScreenParser` in `ui/nav/BkScreen.kt`**

Normalize input (trim, lowercase, strip spaces/underscores/hyphens) and match EN + TH aliases including substring match for phrases like `"สวิตช์ไฟ tuya"`, `"เปิดไฟ"`, `"หน้าสวิตช์"`, `"สมาร์ทโฮม"`, `"ความจำ"`, `"เตือนความจำ"`, `"งาน"`, `"แอป"`, `"แชท"`, `"ตั้งค่า"`, `"ระบบ"`, `"หน้าหลัก"`, `"หน้าแรก"`. Return `null` for unrecognized names. Include `fun BkScreen.id(): String` returning canonical ID (`"home"`, `"smart_home"`, `"memory"`, `"tasks"`, `"apps"`, `"chat"`, `"system"`).

- [ ] **Step 3: Implement `BkActionBus` in `core/action/BkActionBus.kt`**

Hold `MutableStateFlow<BkScreen>(BkScreen.Home)` exposed as `StateFlow<BkScreen>`. Implement `openScreen(target)`, `goHome()`, `openScreenTool()`, and `goHomeTool()`. Ensure `openScreenTool()` returns `{"opened": target.id(), "filter": ...}` on success, or `{"error": "unknown screen", "available": [...]}` when `BkScreenParser.parse()` returns `null`, without mutating current screen.

- [ ] **Step 4: Commit**

```bash
git add javit-mobile/app/src/main/java/com/javit/companion/ui/nav/BkScreen.kt \
        javit-mobile/app/src/main/java/com/javit/companion/core/action/BkActionBus.kt \
        javit-mobile/app/src/test/java/com/javit/companion/ActionBusTest.kt
git commit -m "feat(action): add BkScreen portrait navigation and unified BkActionBus with open_screen tool"
```

---

### Task 3: Audio Pipeline Separation (`BkAudioCoordinator`)

**Files:**
- Create: `javit-mobile/app/src/main/java/com/javit/companion/data/audio/BkAudioCoordinator.kt`
- Modify: `javit-mobile/app/src/main/java/com/javit/companion/viewmodel/JavitViewModel.kt:50-145` (will be finalized with Task 6)

**Interfaces:**
- Consumes: `PhoneVoice`, `JavitWakeListener`
- Produces:
  - `class BkAudioCoordinator(val voice: PhoneVoice, private val pauseWake: (Boolean) -> Unit)` with:
    - `val listening: StateFlow<Boolean>`
    - `val speaking: StateFlow<Boolean>`
    - `fun toggleTalk(onRecognized: (String) -> Unit, onError: (String) -> Unit)`
    - `fun speakIfRequested(text: String)`
    - `fun stopAll()`
    - `fun release()`

- [ ] **Step 1: Implement `BkAudioCoordinator` in `data/audio/BkAudioCoordinator.kt`**

Encapsulate the phone-main listen/speak/barge-in toggle (`toggleTalk`): if already listening or speaking, stop and release wake-pause; otherwise pause wake listener, start `PhoneVoice.listen`, mark `speakNextReply = true` on valid recognition, invoke `onRecognized(text)`, and always restore wake-pause in callback. `speakIfRequested(text)` speaks via `PhoneVoice.speak(text)` only when `speakNextReply` was set and resets the flag.

- [ ] **Step 2: Commit**

```bash
git add javit-mobile/app/src/main/java/com/javit/companion/data/audio/BkAudioCoordinator.kt
git commit -m "refactor(audio): extract BkAudioCoordinator pipeline from ViewModel"
```

---

### Task 4: Tuya Signing, Scaling & Capabilities Parity (`TuyaSign.kt`)

**Files:**
- Create: `javit-mobile/app/src/main/java/com/javit/companion/smarthome/TuyaSign.kt`
- Test: `javit-mobile/app/src/test/java/com/javit/companion/TuyaSignTest.kt`

**Interfaces:**
- Consumes: `javax.crypto.Mac`, `javax.crypto.spec.SecretKeySpec`, `java.security.MessageDigest`
- Produces:
  - `data class TuyaColorSpec(val isWhite: Boolean = false, val tempPct: Int = 50, val h: Int = 0, val s: Int = 1000, val v: Int = 1000)`
  - `object TuyaSign` with exact Kotlin equivalents of `firmware/src/util/TuyaSign.h`:
    - `sha256Hex(body: String): String`
    - `sortedUrl(path: String, query: List<Pair<String, String>> = emptyList()): String`
    - `stringToSign(method: String, body: String, signatureHeaders: String, url: String): String`
    - `sign(clientId: String, secret: String, accessToken: String, t: String, nonce: String, toSign: String): String`
    - `hostFor(region: String): String?`
    - `categoryThai(code: String): String`
    - `switchCode(codes: List<String>, channel: Int): String`
    - `channelCount(codes: List<String>): Int`
    - `brightCode(codes: List<String>): String`, `tempCode(codes: List<String>): String`, `colourCode(codes: List<String>): String`
    - `isIrHubCat(c: String): Boolean`, `isIrAcCat(c: String): Boolean`, `isIrRemoteCat(c: String): Boolean`, `isWifiAcCat(c: String): Boolean`
    - `brightToRaw(pct: Int, v2: Boolean): Int`, `brightFromRaw(raw: Int, v2: Boolean): Int`
    - `tempToRaw(pct: Int, v2: Boolean): Int`, `tempFromRaw(raw: Int, v2: Boolean): Int`
    - `parseColor(input: String): TuyaColorSpec?`, `colourV1Hex(h: Int, s1000: Int, v1000: Int): String`
    - `acModeCode(input: String): Int`, `acModeName(mode: Int): String`, `acFanCode(input: String): Int`, `acFanName(fan: Int): String`
    - `capabilities(cat: String, codes: List<String>): List<String>`

- [ ] **Step 1: Write unit tests in `TuyaSignTest.kt`**

Port ALL 7 test groups verbatim from `firmware/host_tests/test_tuya.cpp`:
- `tuyaEmptyBodyHash` (`e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855`)
- `tuyaSignTokenRequest` (`9E48A3E93B302EEECC803C7241985D0A34EB944F40FB573C7B5C2A82158AF13E`)
- `tuyaSignBusinessRequest` (`AE4481C692AA80B25F3A7E12C3A5FD9BBF6251539DD78E565A1A72A508A88784`)
- `tuyaNoQueryNoSignatureHeaders`
- `tuyaHostsAndCategories` (`us`, `sg` = `openapi-sg.iotbing.com`, `mars` = null, Thai categories)
- `tuyaSwitchCodes` (3-gang, plug, bulb v2)
- `tuyaLightScalingAndColors` (v1/v2 bright/temp, `warm`, `วอร์มไวท์`, `2700K`, `6500k`, `red`, `เขียว`, `น้ำเงิน`, `#00FF00`, `007800ff00ff`)
- `tuyaAcAndCapabilities` (`cool`/`เย็น`, `ลดความชื้น`, `เบา`/`กลาง`/`แรง`, `wnykq`, `infrared_ac`, `dj`, `kg`)

- [ ] **Step 2: Implement `TuyaSign` in `smarthome/TuyaSign.kt`**

Use `MessageDigest.getInstance("SHA-256")` and `Mac.getInstance("HmacSHA256")`. Match integer arithmetic and lookup tables in `TuyaSign.h` line-for-line (including Thai words and `sg` → `openapi-sg.iotbing.com`).

- [ ] **Step 3: Commit**

```bash
git add javit-mobile/app/src/main/java/com/javit/companion/smarthome/TuyaSign.kt \
        javit-mobile/app/src/test/java/com/javit/companion/TuyaSignTest.kt
git commit -m "feat(smarthome): port TuyaSign HMAC-SHA256 signing and scaling with firmware test parity"
```

---

### Task 5: Tuya Cloud Client, Transport Abstraction, `tuya.json` Import & `SmartHomeController`

**Files:**
- Create: `javit-mobile/app/src/main/java/com/javit/companion/smarthome/SmartHomeModels.kt`
- Create: `javit-mobile/app/src/main/java/com/javit/companion/smarthome/TuyaCloudClient.kt`
- Create: `javit-mobile/app/src/main/java/com/javit/companion/smarthome/SmartHomeController.kt`
- Test: `javit-mobile/app/src/test/java/com/javit/companion/TuyaClientTest.kt`

**Interfaces:**
- Consumes: `TuyaSign`, `AtomicFileStore`, `KeyVault`, `com.javit.companion.core.agent.Tool`
- Produces:
  - `enum class SwitchTransport { TUYA_CLOUD, TUYA_LOCAL_LAN, HOME_ASSISTANT, ZIGBEE_DIRECT }`
  - `data class SmartDevice(val id: String, val name: String, val category: String, val room: String = "ทั่วไป", val online: Boolean = false, val state: Map<String, Any?> = emptyMap(), val irHubId: String = "", val irHubName: String = "", val irCategoryId: Int = 0, val brand: String = "", val acPower: Int = -1, val acMode: Int = -1, val acTemp: Int = -1, val acWind: Int = -1, val transport: SwitchTransport = SwitchTransport.TUYA_CLOUD)`
  - `data class TuyaCredentials(val accessId: String, val accessSecret: String, val region: String = "sg")`
  - `data class ImportedTuyaConfig(val credentials: TuyaCredentials?, val roomByDeviceId: Map<String, String>, val localMetadataCount: Int)`
  - `object TuyaConfigImport { fun parse(rawJson: String): ImportedTuyaConfig }`
  - `fun interface SmartHomeHttp { fun request(method: String, url: String, headers: Map<String, String>, body: String): Pair<Int, String> }`
  - `class TuyaCloudClient(private val http: SmartHomeHttp = HttpTuyaTransport, private val clockMs: () -> Long = { System.currentTimeMillis() })` with:
    - `fun listDevices(creds: TuyaCredentials, roomHints: Map<String, String> = emptyMap()): List<SmartDevice>`
    - `fun readDevice(creds: TuyaCredentials, device: SmartDevice): SmartDevice`
    - `fun sendSwitch(creds: TuyaCredentials, device: SmartDevice, on: Boolean, channel: Int = 1): Boolean`
    - `fun sendBrightness(creds: TuyaCredentials, device: SmartDevice, pct: Int): Boolean`
    - `fun sendColor(creds: TuyaCredentials, device: SmartDevice, colorInput: String): Boolean`
    - `fun sendAc(creds: TuyaCredentials, device: SmartDevice, power: Boolean? = null, temp: Int? = null, mode: String? = null, fan: String? = null): Boolean`
    - `fun sendRawCommand(creds: TuyaCredentials, device: SmartDevice, code: String, value: Any): Boolean`
  - `class SmartHomeController(private val vault: KeyVault, private val settingsStore: BkSettingsStore, private val metaStore: AtomicFileStore, private val client: TuyaCloudClient = TuyaCloudClient())` with:
    - `val state: StateFlow<SmartHomeState>`
    - `fun configured(): Boolean`
    - `fun saveCredentials(accessId: String, accessSecret: String, region: String)`
    - `fun clearCredentials()`
    - `fun importTuyaJson(rawJson: String): String`
    - `suspend fun refresh(): Result<List<SmartDevice>>`
    - `suspend fun toggleDevice(deviceId: String, channel: Int = 1): Result<Unit>`
    - `suspend fun setDevicePower(deviceId: String, on: Boolean, channel: Int = 1): Result<Unit>`
    - `suspend fun setBrightness(deviceId: String, pct: Int): Result<Unit>`
    - `suspend fun setAc(deviceId: String, power: Boolean? = null, temp: Int? = null, mode: String? = null, fan: String? = null): Result<Unit>`
    - `fun smartHomeTool(): Tool` (tool name `"smart_home"`, actions `list`, `read`, `set`, matching `firmware/src/agent/SmartHome.cpp`)

- [ ] **Step 1: Write unit tests in `TuyaClientTest.kt`**

Test with fake `SmartHomeHttp`:
1. `tokenFetchAndAutoRetryOn1010`: First call fetches `/v1.0/token?grant_type=1`, business call gets `{"success":false,"code":1010,"msg":"token invalid"}`, client clears cached token, fetches new token, retries business call, succeeds.
2. `errorMessagesNeverLeakSecrets`: Error responses (`1004`, `1106`, `2009`, HTTP 500) produce Thai guidance and NEVER contain `accessSecret` or `accessToken`.
3. `listFallsBackToV1DevicesAndEnrichesIrHub`: Empty `associated-users/devices` falls back to `/v1.0/devices?page_no=1&page_size=50`, links `wnykq` hub to `infrared_ac` child via `/v2.0/infrareds/{hub}/remotes`, and reads AC status.
4. `irAcFallsBackToV1CommandsOn1106`: `sendAc` tries `/v2.0/infrareds/{hub}/air-conditioners/{id}/scenes/command`; on Tuya code `1106`, falls back to `/v1.0/devices/{id}/commands` with `PowerOn`/`M`/`T`/`F`.
5. `importTuyaJsonExtractsCredsAndRoomHints`: Parses `esp32s31`'s `tuya.example.json` format, extracts `cloud` credentials and `devices[].room`, rejects invalid JSON cleanly without throwing uncaught corruption.

- [ ] **Step 2: Implement `SmartHomeModels.kt`**

Define `SwitchTransport`, `SmartDevice` (including helpers `isOn(channel)`, `brightnessPct()`, `isSwitchable()`, `isAc()`, `primarySwitchCode(channel)`), `TuyaCredentials`, `SmartHomeState`, and `TuyaConfigImport.parse(rawJson)`.

- [ ] **Step 3: Implement `TuyaCloudClient.kt`**

Port exact signed HTTP flow from `SmartHome.cpp`: headers `client_id`, `sign`, `t`, `sign_method=HMAC-SHA256`, `access_token` (omitted on token call); token cache with expiry margin; single retry on `1010`/`1011`; `associated-users/devices` fallback to `/v1.0/devices`; IR enrichment & AC status; switch/light/color/AC/IR commands. Never put `accessSecret` or `accessToken` into exceptions.

- [ ] **Step 4: Implement `SmartHomeController.kt`**

Store `tuya_id` and `tuya_secret` ONLY in `KeyVault` (`vault.put("tuya_id", ...)` / `vault.put("tuya_secret", ...)`), region in `BkSettingsStore`, and non-secret room hints / last device list snapshot in `AtomicFileStore` (`tuya_meta.json`). Implement `smartHomeTool()` supporting `action = "list" | "read" | "set"` with `name`, `value` (`on`/`off`/`toggle`), `channel`, `brightness`, `color`, `temperature`, `mode`, `fan`, `code`. When `set` succeeds, update `_state` immediately so the Portrait `SmartHomeCenter` UI reflects voice commands live.

- [ ] **Step 5: Commit**

```bash
git add javit-mobile/app/src/main/java/com/javit/companion/smarthome/SmartHomeModels.kt \
        javit-mobile/app/src/main/java/com/javit/companion/smarthome/TuyaCloudClient.kt \
        javit-mobile/app/src/main/java/com/javit/companion/smarthome/SmartHomeController.kt \
        javit-mobile/app/src/test/java/com/javit/companion/TuyaClientTest.kt
git commit -m "feat(smarthome): add TuyaCloudClient, SmartHomeController, tuya.json import and smart_home tool"
```

---

### Task 6: Portrait UI Centers, Voice-Summoned Smart Home & Thin `JavitViewModel`

**Files:**
- Create: `javit-mobile/app/src/main/java/com/javit/companion/ui/centers/SmartHomeCenter.kt`
- Create: `javit-mobile/app/src/main/java/com/javit/companion/ui/centers/CenterPlaceholders.kt`
- Modify: `javit-mobile/app/src/main/java/com/javit/companion/viewmodel/JavitViewModel.kt`
- Modify: `javit-mobile/app/src/main/java/com/javit/companion/ui/home/BkHome.kt`
- Modify: `javit-mobile/app/src/main/java/com/javit/companion/MainActivity.kt`
- Modify: `javit-mobile/app/build.gradle.kts:15-16`

**Interfaces:**
- Consumes: `BkActionBus`, `BkScreen`, `BkAudioCoordinator`, `BkSettingsStore`, `SmartHomeController`
- Produces: Complete Portrait UI wired to `BkActionBus` where both UI taps and Gemini voice/text calls (`open_screen`, `go_home`, `smart_home`, `calculate`, `open_app`) work seamlessly.

- [ ] **Step 1: Build Portrait `SmartHomeCenter.kt`**

Portrait layout (`Column` + `LazyRow` room filter chips + `LazyVerticalGrid(GridCells.Fixed(2))` or responsive cards):
- Top status / refresh button + room filter chips (`ทั้งหมด`, plus distinct device rooms, pre-selected when opened via `BkScreen.SmartHome(filterRoom)`).
- If `!state.configured`: clean onboarding card with button "ตั้งค่า Tuya ในเมนูระบบ" (calls `onOpenSystem()`).
- Device cards:
  - Switch/Plug/Light card: large tap target showing device name, Thai category, online dot, ON/OFF pill, optional brightness slider when `brightCode` exists; for multi-gang switches, show channel toggle chips (`ช่อง 1..N`).
  - AC card: ON/OFF button, `- / 25°C / +` stepper (`16..30`), mode chips (`เย็น`, `อัตโนมัติ`, `พัดลม`, `แห้ง`).
- Bottom Voice Bar: Mic button + last BK status/reply line so user can stay on the Tuya screen and keep speaking commands (e.g., *"ปิดไฟห้องนอน"*, *"กลับหน้าแรก"*).

- [ ] **Step 2: Build `CenterPlaceholders.kt` (`MemoryCenter`, `TasksCenter`)**

Clean Portrait cards matching the dark-navy/cyan BK theme (`#0A1424` / `#38BDF8`) showing current status (ready for R4 Memory BM25+GraphRAG & Tasks/Reminders) + persistent Mic button to talk to BK or navigate back.

- [ ] **Step 3: Refactor `JavitViewModel.kt` to delegate to `BkActionBus`, `BkAudioCoordinator`, `BkSettingsStore`, `SmartHomeController`**

- Expose `val actionBus = BkActionBus()`, `val audio = BkAudioCoordinator(...)`, `val smartHome = SmartHomeController(...)`.
- Register all tools in `Agent`: `Calc.tool`, `openAppTool(application)`, `actionBus.openScreenTool()`, `actionBus.goHomeTool()`, `smartHome.smartHomeTool()`.
- Update BK system prompt: instruct BK to use `open_screen` whenever the user asks to open/show a screen (e.g., *"เปิดหน้าสวิตช์ไฟ Tuya"* → `open_screen(screen="smart_home")`, *"ดูไฟห้องนอน"* → `open_screen(screen="smart_home", filter="ห้องนอน")`, *"กลับหน้าแรก"* → `go_home`), and use `smart_home` when controlling or checking Tuya devices (and only claim memory/tasks once those tools exist).
- Keep all legacy Companion methods intact so Companion mode continues working unchanged.

- [ ] **Step 4: Update `BkHome.kt` and `MainActivity.kt`**

- `BkHome.kt`: Add Smart Home shortcut button (`Icons.Default.Lightbulb`, `"สวิตช์ไฟ"`) alongside Phone/Messages/Camera/Apps so the user can open Tuya switches with 1 tap OR voice.
- `MainActivity.kt`:
  - Replace local `var panel by remember { mutableStateOf<Int?>(null) }` with `val activeScreen by vm.actionBus.screen.collectAsState()`.
  - Keep `BkHome` mounted underneath when `activeScreen != BkScreen.Home` (preserving Filament 3D context).
  - Render `AppDrawer` when `activeScreen is BkScreen.Apps`.
  - Render Scaffold with back-to-Home (`vm.actionBus.goHome()`) and Portrait navigation bar (`ไฟบ้าน`, `แชท`, `ความจำ`, `ระบบ`) for `SmartHome`, `Chat`, `Memory`, `Tasks`, `System`. Keep legacy ESP32 Voice/Control accessible inside `SystemScreen` (board section) so Phone-Main is 100% primary.
  - In `SystemScreen`, add **Tuya Smart Home (Android Keystore)** card: Access ID, Access Secret (masked), Region selector (`sg` / `us` / `eu` / `cn` / `in`), Save/Clear buttons, and **"นำเข้า tuya.json จาก SD บอร์ด"** document picker button.
- Bump `versionCode = 14`, `versionName = "0.8.0"` in `app/build.gradle.kts`.

- [ ] **Step 5: Commit**

```bash
git add javit-mobile/app/src/main/java/com/javit/companion/ui/centers/SmartHomeCenter.kt \
        javit-mobile/app/src/main/java/com/javit/companion/ui/centers/CenterPlaceholders.kt \
        javit-mobile/app/src/main/java/com/javit/companion/viewmodel/JavitViewModel.kt \
        javit-mobile/app/src/main/java/com/javit/companion/ui/home/BkHome.kt \
        javit-mobile/app/src/main/java/com/javit/companion/MainActivity.kt \
        javit-mobile/app/build.gradle.kts
git commit -m "feat(ui): wire BkActionBus voice navigation and Portrait SmartHomeCenter (Tuya)"
```

---

### Task 7: Documentation Update & CI Verification

**Files:**
- Modify: `docs/PHONE_MAIN_STATUS.md`
- Modify: `docs/PHONE_MAIN_MIGRATION_MAP.md`
- Modify: `docs/PHONE_MAIN_TASKS.md`
- Modify: `docs/PHONE_MAIN_TESTS.md`

- [ ] **Step 1: Update status, migration map, tasks, and test docs**

- Mark `branch esp32s31` in `docs/PHONE_MAIN_STATUS.md` as **audited** with exact findings (3-layer structure, Unified `AgentTools`, atomic `.tmp/.bak`, stubbed Tuya/Memory/Gemini Live).
- Document the `esp32s31` → Android package mapping (`storage`, `core.action`, `core.settings`, `smarthome`, `ui.nav`, `ui.centers`) in `docs/PHONE_MAIN_MIGRATION_MAP.md`.
- Update `docs/PHONE_MAIN_TASKS.md` and `docs/PHONE_MAIN_TESTS.md` with new unit test suites (`AtomicFileStoreTest`, `ActionBusTest`, `TuyaSignTest`, `TuyaClientTest`) and device test steps for voice-summoned Tuya screen (`"เปิดหน้าสวิตช์ไฟ Tuya"`).

- [ ] **Step 2: Verify git cleanliness and secret scan**

Run in `C:\Users\BELL_BKT\.gemini\antigravity\scratch\javit-phone`:
- `git status -sb`
- Search all tracked files for any accidental hardcoded API keys / secrets.

- [ ] **Step 3: Commit docs**

```bash
git add docs/
git commit -m "docs: record esp32s31 audit, unified architecture map, and Tuya test plan"
```

- [ ] **Step 4: Push branch `phone-main/s31-arch` (with user approval) & verify GitHub Actions CI**

Verify `.github/workflows/android-companion.yml` passes `gradle testDebugUnitTest compileReleaseKotlin --no-daemon` and publishes `BK.apk`, then report clearly what was **tested in CI** vs **not yet tested on Xiaomi 11T Pro**.
