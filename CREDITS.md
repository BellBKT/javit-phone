# 🙏 Credits & Acknowledgments

**BK Phone Main (javit-phone)** builds upon and integrates inspiration, protocols, and open-source tools from the following projects and communities:

## Hardware, Firmware & Reference Architectures
- **[PersonalAIBot-ESP32](https://github.com/skyliner2008/PersonalAIBot-ESP32)** (`skyliner2008`) — Reference hardware pinouts for the **ES3C28P** (ESP32-S3-N16R8 + ILI9341 + FT6336G + ES8311 + FM8002E), proven ES8311 anti-mute register initialization (`T208`), and inspiration for in-app Android USB-OTG/Wi-Fi ESP32 firmware flashing.
- **[javit-robot-es3c28p](https://github.com/BellBKT/javit-robot-es3c28p)** (`BellBKT`) — Original ES3C28P AI robot firmware, **JAVIT Satellite** (`ESP32-S3 Super Mini` + `INMP441` + `MAX98357A` + `SSD1306`) UDP `:47810` / `:47811` voice protocol (`SatelliteProtocol.h`), and original companion app foundation.
- **[Espressif Systems](https://github.com/espressif/esptool)** — ESP32-S3 ROM Bootloader SLIP serial flashing specification (`esptool`).
- **[pioarduino / platform-espressif32](https://github.com/pioarduino/platform-espressif32)** — Arduino-ESP32 3.3.x / ESP-IDF 5.5 PlatformIO build toolchain.
- **[LovyanGFX](https://github.com/lovyan03/LovyanGFX)** (`lovyan03`) — High-speed SPI display driver for the ES3C28P 2.8" ILI9341 LCD.

## Android App, AI, 3D & Cloud Services
- **Google Gemini Live API** — Real-time 24kHz multimodal audio + live camera vision + tool calling.
- **[Google Filament](https://github.com/google/filament)** — Real-time physically-based 3D glTF/GLB renderer for Android (`filament-android`, `gltfio-android`).
- **Adobe Mixamo** — Skeletal rigging and humanoid animation clips for `.glb` robot avatars.
- **FBX2glTF & glTF-Transform** — Pipeline for converting & merging multi-clip Mixamo `.fbx` animations into normalized `.glb` files.
- **Android Jetpack Compose, Material 3, OkHttp, AndroidX DataStore & Android Keystore**.
- **Tuya IoT Cloud OpenAPI** — Smart home lighting & switch control.
- **Open-Meteo, Bangchak Oil API, GoldTraders / Thai Gold API, Wikipedia & Google News RSS** — Real-time local weather, fuel, gold, and web knowledge tools.

## License
See [LICENSE](LICENSE) for full repository licensing terms.
