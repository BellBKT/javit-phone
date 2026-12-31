# 🙏 Credits & Acknowledgments

**BK Phone Main (`javit-phone`)** builds upon and integrates 3D artwork, hardware references, protocols, and open-source tools from the following creators, projects, and communities:

## 🦾 3D Robot Avatar Models (Sketchfab & Mixamo)
- **Gundam Unicorn** — [Sketchfab (`1410ff9dd1c94807a00b8a0936170196`)](https://sketchfab.com/3d-models/gundam-unicorn-1410ff9dd1c94807a00b8a0936170196)
- **ARCEE PRIME // The Autobot Vanguard** by **Atahan3D** — [Sketchfab (`9053d6dc2a0745e0a00b35748ff7a9c0`)](https://sketchfab.com/3d-models/arcee-prime-the-autobot-vanguard-9053d6dc2a0745e0a00b35748ff7a9c0)
- **Adobe Mixamo** — Humanoid skeletal rigging and multi-clip full-body animation sets.
- **FBX2glTF & `@gltf-transform/core`** — Conversion, multi-clip merging, and bind-pose normalization pipeline into `.glb`.

## 🛠️ Hardware, Firmware & Reference Architectures
- **[PersonalAIBot-ESP32](https://github.com/skyliner2008/PersonalAIBot-ESP32)** (`skyliner2008`) — Reference hardware pinouts for the **ES3C28P** (ESP32-S3-N16R8 + ILI9341 + FT6336G + ES8311 + FM8002E), proven ES8311 anti-mute register initialization (`T208`), and inspiration for in-app Android USB-OTG/Wi-Fi ESP32 firmware flashing.
- **[javit-robot-es3c28p](https://github.com/BellBKT/javit-robot-es3c28p)** (`BellBKT`) — Original ES3C28P AI robot firmware, Classic LineArt renderer (`lineart.565`), **JAVIT Satellite** (`ESP32-S3 Super Mini` + `INMP441` + `MAX98357A` + `SSD1306`) UDP `:47810` / `:47811` voice protocol (`SatelliteProtocol.h`), and original companion app foundation.
- **[Espressif Systems](https://github.com/espressif/esp-sr)** — **ESP-SR WakeNet9** offline wake word models (`Jarvis`, `Hi ESP`, `Alexa`) and **esptool** ROM Bootloader SLIP flashing specification.
- **[pioarduino / platform-espressif32](https://github.com/pioarduino/platform-espressif32)** — Arduino-ESP32 3.3.x / ESP-IDF 5.5 PlatformIO build toolchain.
- **[LovyanGFX](https://github.com/lovyan03/LovyanGFX)** (`lovyan03`) — High-speed SPI display driver and built-in fonts (`Font7`/`Font4`/`Font2`) for the ES3C28P 2.8" ILI9341 LCD.

## 📱 Android App, AI & Cloud Services
- **Google Gemini Live API** — Real-time 24kHz multimodal audio + live portrait camera vision + tool calling.
- **[Capy Nano TTS v0.3](https://github.com/redeian/capy-nano-tts)** (`redeian/capy-nano-tts`, Apache-2.0 License) by **Asst. Prof. Chatchai Wangwiwattana, Ph.D. (ผศ. ดร.ชัชชัย หวังวิวัฒนา)** — University of the Thai Chamber of Commerce & Mark Digital Academy. Offline 24kHz Thai + English neural TTS engine (~1.99 MB, male & female voices) powering BK's offline fallback speech, smart-home/quota notices, and multi-room satellite voice broadcasts.
- **[Godot Engine 4.4](https://godotengine.org/)** (`org.godotengine:godot:4.4.1.stable`, MIT License) — Primary embedded 3D engine powering BK's AAA holographic robot stage (`AnimationTree`, `LookAtModifier3D`, ACES + HDR Glow/Bloom, `GPUParticles3D`, soft shadows, and seamless loop welding).
- **[Google Filament](https://github.com/google/filament)** — Lightweight fallback 3D glTF/GLB renderer for Android (`filament-android`, `gltfio-android`).
- **Android Jetpack Compose, Material 3, OkHttp, AndroidX DataStore & Android Keystore**.
- **Tuya IoT Cloud OpenAPI** — Smart home lighting & switch control.
- **Open-Meteo, Bangchak Oil API, GoldTraders / Thai Gold API, Wikipedia & Google News RSS** — Real-time local weather (both Phone GPS & ES3C28P desk clock), fuel, gold, and web knowledge tools.

## 📄 License
See [LICENSE](LICENSE) for repository licensing terms. Individual 3D models retain their respective Sketchfab / creator licenses.
