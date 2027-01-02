/*
=====================================================
 TWINCORE BK COMPANION  (v2.7.0 — PC Monitor + BK AI Hub)
 CORE  : ILI9341 240x320 - VSPI   (PC stats / Clock+Weather / BK Hub / Music EQ)
 SOUL  : ST7789  240x240 - HSPI   (Javit robot, synced with BK AI + PC mood)
 LED   : WS2812 on GPIO4 (12 LEDs: Heartbeat / Neon Music Wave / AI Pulse / Alert / Night 10%)
 TOUCH : TTP223 on GPIO35 (1 tap = wave + switch page, 2 taps = BK Play/Pause/StopAlarm/Wake, hold = LED brightness)
 OLED  : SH1106  128x64  - I2C    (Wi-Fi, net speed, power/SAT, live BK AI status)
 BOARD : ESP32 DevKit V1 (Huge APP 3MB No OTA/1MB SPIFFS)

 DISPLAY & SENSOR WIRING IS 100% UNCHANGED!
 UDP PORTS:
   37021 = PC Companion telemetry (unchanged)
   37022 = BK Android Hub -> TWINCORE telemetry JSON
   37023 = TWINCORE -> BK Android Hub commands (ping + double_tap)
=====================================================
*/

#include <Arduino.h>
#include <SPI.h>
#include <Adafruit_GFX.h>
#include <Adafruit_ILI9341.h>
#include <Adafruit_ST7789.h>
#include <Wire.h>
#include <U8g2lib.h>
#include <WiFi.h>
#include <WiFiUdp.h>
#include <ArduinoJson.h>
#include <HTTPClient.h>
#include <WiFiClientSecure.h>
#include <time.h>
#include <Preferences.h>
#include "javit_frames.h"

// ---------------- SETTINGS YOU MAY EDIT ----------------
const char* WIFI_SSID = "YOUR_WIFI_SSID";
const char* WIFI_PASS = "YOUR_WIFI_PASSWORD";
const uint16_t PC_UDP_PORT = 37021;
const uint16_t BK_UDP_PORT = 37022;
const uint16_t BK_CMD_PORT = 37023;
const bool WEATHER_ENABLED = true;
const float WEATHER_LAT = 8.84;
const float WEATHER_LON = 99.86;

// ---------------- PIN CONFIG (100% UNCHANGED) ----------------
#define CORE_CS    27
#define CORE_DC    21
#define CORE_RST   22
#define CORE_SCK   18
#define CORE_MOSI  23

#define SOUL_SCK   14
#define SOUL_MOSI  13
#define SOUL_DC    25
#define SOUL_RST   32

#define OLED_SDA 26
#define OLED_SCL 33
#define OLED_I2C_ADDRESS 0x3C

U8G2_SH1106_128X64_NONAME_F_HW_I2C oledStatus(
  U8G2_R0, U8X8_PIN_NONE, OLED_SCL, OLED_SDA
);

SPIClass soulSPI(HSPI);

Adafruit_ILI9341 core(&SPI, CORE_DC, CORE_CS, CORE_RST);
Adafruit_ST7789 soul(&soulSPI, -1, SOUL_DC, SOUL_RST);

// ---------------- COLOR HELPERS ----------------
static inline uint16_t C565(uint8_t r, uint8_t g, uint8_t b) {
  return ((r & 0xF8) << 8) | ((g & 0xFC) << 3) | (b >> 3);
}

uint16_t mix565(uint16_t a, uint16_t b, uint8_t t) {
  uint16_t ra = (a >> 11) & 31, ga = (a >> 5) & 63, ba = a & 31;
  uint16_t rb = (b >> 11) & 31, gb = (b >> 5) & 63, bb = b & 31;
  uint16_t r = (ra * t + rb * (255 - t)) / 255;
  uint16_t g = (ga * t + gb * (255 - t)) / 255;
  uint16_t bl = (ba * t + bb * (255 - t)) / 255;
  return (r << 11) | (g << 5) | bl;
}

// CORE palette (bright neon on deep indigo)
const uint16_t BG    = C565(9, 14, 43);
const uint16_t PN    = C565(22, 34, 79);
const uint16_t TRK   = C565(27, 42, 102);
const uint16_t CY    = C565(0, 229, 255);
const uint16_t MG    = C565(255, 43, 214);
const uint16_t LM    = C565(124, 255, 79);
const uint16_t AMB   = C565(255, 184, 0);
const uint16_t LBL   = C565(142, 160, 255);
const uint16_t WHT   = 0xFFFF;
const uint16_t GRN   = C565(52, 245, 160);
const uint16_t ORG   = C565(255, 140, 0);
const uint16_t RED   = C565(255, 48, 64);
const uint16_t PILL_ON  = C565(15, 61, 53);
const uint16_t PILL_OFF = C565(60, 38, 0);
const uint16_t PILL_MG  = C565(72, 14, 62);
const uint16_t C_INTEL  = C565(45, 156, 255);
const uint16_t C_NVIDIA = C565(118, 213, 0);
const uint16_t C_AMD    = C565(237, 28, 36);

// SOUL palette
const uint16_t SV_VOID = C565(2, 5, 12);

// ---------------- DATA FROM PC ----------------
WiFiUDP pcUDP;
WiFiUDP bkUDP;
uint32_t lastPcPacket = 0, lastWifiRetry = 0, lastWeatherFetch = 0;
bool pcOnline = false, newPacket = false;
float cpuLoad = -1, cpuTemp = -1, gpuLoad = -1, gpuTemp = -1;
float cpuPower = -1, gpuPower = -1;
float ramUsed = -1, ramTotal = -1, fanRPM = -1;
float netDown = -1, netUp = -1;
float diskRead = -1, diskWrite = -1;
char cpuName[41] = "", gpuName[41] = "";
float cpuHist[30];
int histN = 0;

// ---------------- DATA FROM BK ANDROID HUB ----------------
bool bkOnline = false;
uint32_t lastBkPacket = 0;
uint32_t lastBkPing = 0;
IPAddress bkHubIP(0, 0, 0, 0);
String bkAiState = "READY";      // READY | LISTENING | SPEAKING | DANCING | ALERT | SLEEP
bool bkDnd = false;
bool bkMusic = false;
bool prevBkMusic = false;
bool prevBkActive = false;
uint32_t bkRestReturnAt = 0;
String bkTrack = "";
int bkGold = 0;
float bkGoldChg = 0.0f;
int bkBtc = 0;
float bkOil = 0.0f;
int bkTimerSec = 0;
String bkTimerLbl = "";
int bkSatOn = 0;
String bkTuya = "";
String bkToastText = "";
String lastToastSeen = "";
uint32_t bkToastUntil = 0;
bool bkToastActive = false;
bool bkDataDirty = true;

String aiStatus = "NOT LINKED";

// ---------------- CORE PAGES ----------------
// 0 = PC Stats (or Clock+Weather when PC offline)
// 1 = BK Hub (Gold / BTC / Oil / Tuya / Timer)
// 2 = BK Music (Now Playing + Neon Equalizer)
int corePage = 0;
bool coreNeedsFullRedraw = true;
uint32_t manualPageUntil = 0;
uint32_t lastAutoCycle = 0;
uint32_t lastEqFrame = 0;
uint32_t lastBkHubRefresh = 0;

// ---------------- WEATHER ----------------
String weatherText = "--";
float weatherTemp = NAN, weatherWind = NAN;
int weatherHum = -1, weatherIcon = -1;
bool weatherDirty = true;

// ---------------- MOODS (SOUL face) ----------------
enum Mood { MOOD_NORMAL = 0, MOOD_CONFIDENT, MOOD_LOAD, MOOD_HOT, MOOD_SLEEP, MOOD_HAPPY, MOOD_COUNT };
const char* moodNames[MOOD_COUNT] = { "NORMAL", "CONFIDENT", "HIGH LOAD", "OVERHEAT", "SLEEPING", "HAPPY" };
Mood currentMood = MOOD_SLEEP;
uint32_t happyUntil = 0;
bool dancingColorToggle = false;
uint32_t lastDanceFlip = 0;

uint16_t moodAccent(int m) {
  switch (m) {
    case MOOD_NORMAL:    return C565(34, 175, 255);
    case MOOD_CONFIDENT: return C565(25, 240, 168);
    case MOOD_LOAD:      return C565(255, 179, 0);
    case MOOD_HOT:       return C565(255, 48, 64);
    case MOOD_SLEEP:     return C565(58, 107, 214);
    default:             return C565(255, 210, 63);
  }
}

uint32_t lastOLEDUpdate = 0, lastFooterUpdate = 0, lastMoodCheck = 0;

// ---------------- TEXT & SHAPE HELPERS ----------------
void printCentered(Adafruit_GFX &g, int cx, int y, const char* s, int size) {
  g.setTextSize(size);
  g.setCursor(cx - (int)strlen(s) * 3 * size, y);
  g.print(s);
}
void printRight(Adafruit_GFX &g, int xr, int y, const char* s, int size) {
  g.setTextSize(size);
  g.setCursor(xr - (int)strlen(s) * 6 * size, y);
  g.print(s);
}
void thickLine(Adafruit_GFX &g, int x0, int y0, int x1, int y1, uint16_t c) {
  g.drawLine(x0, y0, x1, y1, c);
  g.drawLine(x0 + 1, y0, x1 + 1, y1, c);
  g.drawLine(x0, y0 + 1, x1, y1 + 1, c);
}
void drawZ(Adafruit_GFX &g, int x, int y, int s, uint16_t c) {
  thickLine(g, x, y, x + s, y, c);
  thickLine(g, x + s, y, x, y + s, c);
  thickLine(g, x, y + s, x + s, y + s, c);
}

void formatCommaInt(int val, char* out, size_t sz) {
  if (val >= 1000) snprintf(out, sz, "%d,%03d", val / 1000, val % 1000);
  else snprintf(out, sz, "%d", val);
}

// ===================================================================
//                         CORE : ONLINE (PC STATS)
// ===================================================================
const int CPU_CX = 64, GPU_CX = 176, RING_CY = 92;

int shownCpuPct = 0, shownGpuPct = 0;
int cacheCpuTxt = -2, cacheGpuTxt = -2, cacheCpuTemp = -999, cacheGpuTemp = -999, cacheRam = -999;
char shownCpuName[41] = "\x01", shownGpuName[41] = "\x01";
String footerKey = "";

GFXcanvas16 graphCv(224, 40);

void ringDot(int cx, int i, uint16_t col) {
  float a = (-90.0f + i * 3.6f) * DEG_TO_RAD;
  core.fillCircle(cx + lroundf(40 * cosf(a)), RING_CY + lroundf(40 * sinf(a)), 5, col);
}

void updateRing(int cx, int* shown, int target, uint16_t col) {
  if (target > *shown) {
    for (int i = *shown; i < target; i++) ringDot(cx, i, col);
  } else if (target < *shown) {
    for (int i = target; i < *shown; i++) ringDot(cx, i, TRK);
    for (int i = max(0, target - 3); i < target; i++) ringDot(cx, i, col);
    if (target > 2) for (int i = 0; i < 3; i++) ringDot(cx, i, col);
  }
  *shown = target;
}

void drawRingText(int cx, int pct, const char* label, uint16_t col) {
  core.fillRect(cx - 22, RING_CY - 14, 44, 30, BG);
  char b[8];
  if (pct < 0) strcpy(b, "--");
  else if (pct >= 100) strcpy(b, "100");
  else snprintf(b, sizeof(b), "%d%%", pct);
  core.setTextColor(WHT);
  printCentered(core, cx, RING_CY - 12, b, 2);
  core.setTextColor(col);
  printCentered(core, cx, RING_CY + 8, label, 1);
}

uint16_t tempColor(float t) { return t < 65 ? LM : (t < 80 ? AMB : RED); }

void drawTempTile(int x, const char* label, float t) {
  core.fillRoundRect(x, 174, 108, 40, 6, PN);
  uint16_t col = (t < 0) ? LBL : tempColor(t);
  core.fillRect(x, 178, 4, 32, col);
  core.setTextSize(1); core.setTextColor(LBL); core.setCursor(x + 12, 182); core.print(label);
  core.setTextSize(2); core.setCursor(x + 12, 194);
  if (t < 0) { core.setTextColor(LBL); core.print("--"); return; }
  core.setTextColor(col);
  core.print((int)lroundf(t)); core.write(247); core.print("C");
}

void drawChipIcon(int x, int y, uint16_t c) {
  core.fillRoundRect(x + 2, y + 2, 8, 8, 1, c);
  for (int i = 0; i < 3; i++) {
    core.drawFastVLine(x + 3 + i * 3, y, 2, c);
    core.drawFastVLine(x + 3 + i * 3, y + 10, 2, c);
    core.drawFastHLine(x, y + 3 + i * 3, 2, c);
    core.drawFastHLine(x + 10, y + 3 + i * 3, 2, c);
  }
}
void drawGpuIcon(int x, int y, uint16_t c) {
  core.fillRoundRect(x, y + 1, 12, 9, 1, c);
  core.fillCircle(x + 8, y + 5, 2, PN);
  core.fillRect(x + 1, y + 10, 10, 2, c);
}

uint16_t vendorColor(const char* full) {
  String f(full); f.toLowerCase();
  if (f.indexOf("nvidia") >= 0 || f.indexOf("geforce") >= 0 || f.indexOf("rtx") >= 0 || f.indexOf("gtx") >= 0) return C_NVIDIA;
  if (f.indexOf("intel") >= 0) return C_INTEL;
  if (f.indexOf("amd") >= 0 || f.indexOf("ryzen") >= 0 || f.indexOf("radeon") >= 0) return C_AMD;
  return CY;
}

String shortName(const char* in, const char* fallback) {
  String s(in);
  static const char* strip[] = {
    "NVIDIA ", "GeForce ", "Intel(R) ", "Core(TM) ", "(R)", "(TM)", "Intel ", "AMD ",
    "Radeon ", "Processor", "Graphics", "Core "
  };
  for (unsigned i = 0; i < sizeof(strip) / sizeof(strip[0]); i++) s.replace(strip[i], "");
  s.trim();
  if (s.length() == 0) s = fallback;
  if (s.length() > 12) { s = s.substring(0, 12); s.trim(); }
  return s;
}

void drawNameTile(int x, const char* full, bool isGpu) {
  core.fillRoundRect(x, 146, 108, 22, 5, PN);
  uint16_t vc = vendorColor(full);
  core.fillRect(x, 150, 4, 14, vc);
  if (isGpu) drawGpuIcon(x + 11, 151, vc); else drawChipIcon(x + 11, 151, vc);
  String n = shortName(full, isGpu ? "GPU" : "CPU");
  core.setTextSize(1); core.setTextColor(WHT); core.setCursor(x + 30, 153); core.print(n);
}

void drawRamTile() {
  core.fillRoundRect(8, 220, 224, 34, 6, PN);
  core.setTextSize(1); core.setTextColor(LBL); core.setCursor(20, 226); core.print("RAM");
  bool ok = (ramUsed >= 0 && ramTotal > 0);
  if (ok) {
    char b[24]; snprintf(b, sizeof(b), "%.1f / %.1f GB", ramUsed, ramTotal);
    core.setTextColor(WHT); printRight(core, 220, 226, b, 1);
  } else {
    core.setTextColor(LBL); printRight(core, 220, 226, "--", 1);
  }
  float f = ok ? ramUsed / ramTotal : 0; if (f > 1) f = 1;
  int on = (int)lroundf(f * 28);
  for (int i = 0; i < 28; i++) {
    int x = 20 + (int)(i * 7.2f);
    uint16_t c = (i < on) ? mix565(CY, MG, (uint8_t)(255 - (i * 255) / 27)) : TRK;
    core.fillRect(x, 242, 5, 8, c);
  }
}

void drawCpuGraph() {
  graphCv.fillScreen(BG);
  graphCv.fillRoundRect(0, 0, 224, 40, 6, PN);
  graphCv.setTextSize(1); graphCv.setTextColor(LBL); graphCv.setCursor(12, 4); graphCv.print("CPU 60s");
  char b[20];
  if (fanRPM > 0) snprintf(b, sizeof(b), "FAN %d RPM", (int)fanRPM); else strcpy(b, "FAN --");
  graphCv.setTextColor(WHT); printRight(graphCv, 212, 4, b, 1);
  const int base = 36;
  graphCv.drawFastHLine(12, base, 200, TRK);
  uint16_t fillC = mix565(CY, PN, 70);
  int px = 0, py = 0;
  for (int i = 0; i < histN; i++) {
    int x = 12 + (i * 199) / 29;
    int y = base - (constrain((int)cpuHist[i], 0, 100) * 24) / 100;
    if (i > 0) {
      for (int xx = px; xx <= x; xx++) {
        int yy = py + ((y - py) * (xx - px)) / max(1, x - px);
        graphCv.drawFastVLine(xx, yy, base - yy, fillC);
      }
    }
    px = x; py = y;
  }
  px = 0; py = 0;
  for (int i = 0; i < histN; i++) {
    int x = 12 + (i * 199) / 29;
    int y = base - (constrain((int)cpuHist[i], 0, 100) * 24) / 100;
    if (i > 0) { graphCv.drawLine(px, py, x, y, CY); graphCv.drawLine(px, py - 1, x, y - 1, CY); }
    px = x; py = y;
  }
  core.drawRGBBitmap(8, 260, graphCv.getBuffer(), 224, 40);
}

void updateCoreFooter() {
  uint32_t ago = (millis() - lastPcPacket) / 1000;
  String key = String(moodNames[currentMood]) + "|" + String((unsigned)ago) + "|" + String(bkTimerSec);
  if (key == footerKey) return;
  footerKey = key;
  core.fillRect(0, 304, 240, 16, BG);
  core.setTextSize(1);
  if (bkOnline && bkTimerSec > 0) {
    char tb[28];
    snprintf(tb, sizeof(tb), "TIMER %02d:%02d", bkTimerSec / 60, bkTimerSec % 60);
    core.setTextColor(AMB); core.setCursor(12, 308); core.print(tb);
  } else {
    core.setTextColor(MG); core.setCursor(12, 308);
    core.print(bkOnline ? "BK " : "MOOD ");
    core.print(bkOnline ? bkAiState.c_str() : moodNames[currentMood]);
  }
  char b[24]; snprintf(b, sizeof(b), "UPD %us", (unsigned)ago);
  core.setTextColor(LBL); printRight(core, 228, 308, b, 1);
}

void drawStyledHeader(const char* title, uint16_t barCol, const char* pillTxt, uint16_t pillBg, uint16_t pillFg) {
  core.fillRect(8, 8, 224, 28, PN);
  core.fillTriangle(8, 8, 17, 8, 8, 17, BG);
  core.fillTriangle(231, 35, 222, 35, 231, 26, BG);
  core.fillRect(8, 17, 5, 19, barCol);
  core.setTextSize(2); core.setTextColor(WHT); core.setCursor(22, 14); core.print(title);
  int pw = (int)strlen(pillTxt) * 6 + 24;
  if (pw < 64) pw = 64;
  if (pw > 106) pw = 106;
  int px = 228 - pw;
  core.fillRoundRect(px, 15, pw, 14, 7, pillBg);
  core.fillCircle(px + 10, 22, 4, pillFg);
  core.setTextSize(1); core.setTextColor(pillFg); core.setCursor(px + 19, 19); core.print(pillTxt);
}

void drawCoreHeader(bool online) {
  if (online) drawStyledHeader("CORE", CY, "ONLINE", PILL_ON, GRN);
  else        drawStyledHeader("CORE", CY, "PC OFF", PILL_OFF, ORG);
}

void drawCoreUI() {
  core.fillScreen(BG); core.setTextWrap(false);
  drawCoreHeader(true);
  for (int i = 0; i < 100; i++) { ringDot(CPU_CX, i, TRK); ringDot(GPU_CX, i, TRK); }
  uint16_t inC = mix565(CY, BG, 70), inG = mix565(MG, BG, 70);
  core.drawCircle(CPU_CX, RING_CY, 26, inC); core.drawCircle(CPU_CX, RING_CY, 27, inC);
  core.drawCircle(GPU_CX, RING_CY, 26, inG); core.drawCircle(GPU_CX, RING_CY, 27, inG);
  shownCpuPct = shownGpuPct = 0;
  cacheCpuTxt = cacheGpuTxt = -2; cacheCpuTemp = cacheGpuTemp = cacheRam = -999;
  shownCpuName[0] = 1; shownCpuName[1] = 0; shownGpuName[0] = 1; shownGpuName[1] = 0;
  footerKey = "";
}

void refreshCoreOnline() {
  int cp = cpuLoad < 0 ? -1 : constrain((int)lroundf(cpuLoad), 0, 100);
  int gp = gpuLoad < 0 ? -1 : constrain((int)lroundf(gpuLoad), 0, 100);
  if (cp != cacheCpuTxt) { cacheCpuTxt = cp; updateRing(CPU_CX, &shownCpuPct, cp < 0 ? 0 : cp, CY); drawRingText(CPU_CX, cp, "CPU", CY); }
  if (gp != cacheGpuTxt) { cacheGpuTxt = gp; updateRing(GPU_CX, &shownGpuPct, gp < 0 ? 0 : gp, MG); drawRingText(GPU_CX, gp, "GPU", MG); }
  if (strcmp(cpuName, shownCpuName) != 0) { strlcpy(shownCpuName, cpuName, sizeof(shownCpuName)); drawNameTile(8, cpuName, false); }
  if (strcmp(gpuName, shownGpuName) != 0) { strlcpy(shownGpuName, gpuName, sizeof(shownGpuName)); drawNameTile(124, gpuName, true); }
  int ct = cpuTemp < 0 ? -1 : (int)lroundf(cpuTemp);
  int gt = gpuTemp < 0 ? -1 : (int)lroundf(gpuTemp);
  if (ct != cacheCpuTemp) { cacheCpuTemp = ct; drawTempTile(8, "CPU TEMP", cpuTemp); }
  if (gt != cacheGpuTemp) { cacheGpuTemp = gt; drawTempTile(124, "GPU TEMP", gpuTemp); }
  int rk = ramUsed < 0 ? -1 : (int)(ramUsed * 10) + (int)(ramTotal * 10) * 1000;
  if (rk != cacheRam) { cacheRam = rk; drawRamTile(); }
  drawCpuGraph();
  updateCoreFooter();
}

// ===================================================================
//                    CORE : OFFLINE (CLOCK + WEATHER)
// ===================================================================
int lastClockMin = -1, lastColon = -1;

void drawWeatherIcon(int t, int x, int y) {
  uint16_t gray = C565(160, 172, 214);
  if (t == 0) {
    core.fillCircle(x + 28, y + 24, 12, AMB);
    for (int a = 0; a < 8; a++) {
      float r = a * 0.785f;
      core.drawLine(x + 28 + lroundf(17 * cosf(r)), y + 24 + lroundf(17 * sinf(r)),
                    x + 28 + lroundf(23 * cosf(r)), y + 24 + lroundf(23 * sinf(r)), AMB);
    }
    return;
  }
  core.fillCircle(x + 16, y + 28, 10, gray);
  core.fillCircle(x + 32, y + 20, 14, gray);
  core.fillCircle(x + 48, y + 30, 9, gray);
  core.fillRect(x + 16, y + 28, 32, 11, gray);
  if (t == 2 || t == 3) {
    for (int i = 0; i < 3; i++) core.drawLine(x + 18 + i * 12, y + 42, x + 14 + i * 12, y + 50, CY);
  }
  if (t == 3) {
    core.drawLine(x + 34, y + 36, x + 28, y + 46, AMB);
    core.drawLine(x + 28, y + 46, x + 36, y + 46, AMB);
    core.drawLine(x + 36, y + 46, x + 30, y + 54, AMB);
  }
  if (t == 4) {
    for (int i = 0; i < 2; i++) core.drawFastHLine(x + 8, y + 43 + i * 6, 48, gray);
  }
}

void drawWeather() {
  core.fillRoundRect(8, 156, 224, 104, 10, PN);
  core.fillRect(8, 166, 4, 84, AMB);
  if (weatherIcon >= 0) drawWeatherIcon(weatherIcon, 24, 172);
  core.setTextColor(AMB);
  core.setCursor(104, 172);
  if (isnan(weatherTemp)) {
    core.setTextSize(4); core.print("--");
  } else {
    core.setTextSize(4); core.print((int)lroundf(weatherTemp));
    core.setTextSize(2); core.write(247); core.print("C");
  }
  core.setTextSize(2); core.setTextColor(LM); core.setCursor(104, 214); core.print(weatherText);
  core.setTextSize(1); core.setTextColor(LBL); core.setCursor(24, 242);
  if (weatherHum >= 0) { core.print("HUMIDITY "); core.print(weatherHum); core.print("%   "); }
  if (!isnan(weatherWind)) { core.print("WIND "); core.print((int)lroundf(weatherWind)); core.print(" km/h"); }
}

void drawOfflineCore() {
  core.fillScreen(BG); core.setTextWrap(false);
  drawCoreHeader(false);
  core.setTextSize(1); core.setTextColor(bkOnline ? GRN : LBL);
  printCentered(core, 120, 286, bkOnline ? "BK HUB LINKED - TAP TO SWITCH" : "PC resting - TWINCORE online", 1);
  lastClockMin = -1; lastColon = -1; weatherDirty = true;
}

void updateOfflineClock() {
  struct tm ti;
  bool ok = getLocalTime(&ti, 20) && ti.tm_year >= 124;
  if (!ok) {
    if (lastClockMin != -2) {
      lastClockMin = -2;
      core.setTextColor(LBL, BG); printCentered(core, 120, 70, "--:--", 3);
    }
    return;
  }
  if (ti.tm_min != lastClockMin) {
    lastClockMin = ti.tm_min;
    char b[8]; snprintf(b, sizeof(b), "%02d:%02d", ti.tm_hour, ti.tm_min);
    core.setTextSize(6); core.setTextColor(WHT, BG); core.setCursor(30, 52); core.print(b);
    char d[24]; strftime(d, sizeof(d), "%a %d %b %Y", &ti);
    for (char* p = d; *p; p++) *p = toupper(*p);
    core.setTextColor(CY, BG); printCentered(core, 120, 112, d, 2);
    lastColon = -1;
  }
  int on = ti.tm_sec % 2;
  if (on != lastColon) {
    lastColon = on;
    core.setTextSize(6); core.setTextColor(on ? MG : BG, BG); core.setCursor(102, 52); core.print(":");
  }
}

// ===================================================================
//       CORE PAGE 1 : BK SMART HUB (GOLD + BTC + OIL + TUYA + TIMER)
// ===================================================================
void drawBkHubPage() {
  core.fillScreen(BG); core.setTextWrap(false);
  drawStyledHeader("BK HUB", GRN, bkOnline ? "LINKED" : "WAIT", bkOnline ? PILL_ON : PILL_OFF, bkOnline ? GRN : ORG);

  // 1. Gold 96.5% Card (y=46..110)
  core.fillRoundRect(8, 46, 224, 64, 8, PN);
  core.fillRect(8, 52, 4, 52, AMB);
  core.setTextSize(1); core.setTextColor(LBL); core.setCursor(20, 54); core.print("THAI GOLD 96.5% (BAHT)");
  if (bkGold > 0) {
    char gb[20]; formatCommaInt(bkGold, gb, sizeof(gb));
    core.setTextSize(3); core.setTextColor(AMB); core.setCursor(20, 72); core.print(gb);
    core.setTextSize(1); core.setTextColor(WHT); core.print(" THB");
    char cb[16];
    snprintf(cb, sizeof(cb), "%+.2f%%", bkGoldChg);
    uint16_t cc = (bkGoldChg >= 0) ? GRN : RED;
    core.setTextSize(1); core.setTextColor(cc); printRight(core, 222, 54, cb, 1);
  } else {
    core.setTextSize(2); core.setTextColor(LBL); core.setCursor(20, 74); core.print("LOADING...");
  }

  // 2. BTC & Oil Row (y=118..168)
  core.fillRoundRect(8, 118, 108, 50, 7, PN);
  core.fillRect(8, 124, 4, 38, CY);
  core.setTextSize(1); core.setTextColor(LBL); core.setCursor(18, 125); core.print("BTC / USD");
  core.setTextSize(2); core.setTextColor(CY); core.setCursor(18, 142);
  if (bkBtc > 0) {
    char bb[16]; formatCommaInt(bkBtc, bb, sizeof(bb));
    core.print("$"); core.print(bb);
  } else {
    core.print("--");
  }

  core.fillRoundRect(124, 118, 108, 50, 7, PN);
  core.fillRect(124, 124, 4, 38, LM);
  core.setTextSize(1); core.setTextColor(LBL); core.setCursor(134, 125); core.print("OIL G95 (THB)");
  core.setTextSize(2); core.setTextColor(LM); core.setCursor(134, 142);
  if (bkOil > 0.1f) {
    char ob[16]; snprintf(ob, sizeof(ob), "%.2f", bkOil);
    core.print(ob);
  } else {
    core.print("--");
  }

  // 3. Smart Home Tuya Card (y=176..238)
  core.fillRoundRect(8, 176, 224, 62, 8, PN);
  core.fillRect(8, 182, 4, 50, MG);
  core.setTextSize(1); core.setTextColor(LBL); core.setCursor(20, 183); core.print("SMART HOME (TUYA)");
  if (bkTuya.length() == 0) {
    core.setTextColor(LBL); core.setCursor(20, 206); core.print("NO SWITCH DATA YET");
  } else {
    int idx = 0, pos = 0;
    while (pos < (int)bkTuya.length() && idx < 3) {
      int comma = bkTuya.indexOf(',', pos);
      if (comma < 0) comma = bkTuya.length();
      String item = bkTuya.substring(pos, comma);
      pos = comma + 1;
      int colon = item.indexOf(':');
      if (colon > 0) {
        String lbl = item.substring(0, colon);
        bool isOn = item.substring(colon + 1) == "1";
        int px = 18 + idx * 70;
        core.fillRoundRect(px, 198, 64, 32, 6, isOn ? PILL_ON : TRK);
        core.drawRoundRect(px, 198, 64, 32, 6, isOn ? GRN : LBL);
        core.setTextSize(1); core.setTextColor(WHT);
        printCentered(core, px + 32, 204, lbl.substring(0, 8).c_str(), 1);
        core.setTextColor(isOn ? GRN : LBL);
        printCentered(core, px + 32, 217, isOn ? "ON" : "OFF", 1);
        idx++;
      }
    }
  }

  // 4. Timer / AI Status Card (y=246..298)
  core.fillRoundRect(8, 246, 224, 52, 8, PN);
  if (bkTimerSec > 0) {
    core.fillRect(8, 252, 4, 40, AMB);
    core.setTextSize(1); core.setTextColor(AMB); core.setCursor(20, 253);
    core.print("TIMER: "); core.print(bkTimerLbl.length() ? bkTimerLbl : "COUNTDOWN");
    char tb[16]; snprintf(tb, sizeof(tb), "%02d:%02d", bkTimerSec / 60, bkTimerSec % 60);
    core.setTextSize(3); core.setTextColor(WHT); core.setCursor(20, 268); core.print(tb);
  } else {
    core.fillRect(8, 252, 4, 40, CY);
    core.setTextSize(1); core.setTextColor(LBL); core.setCursor(20, 254); core.print("BK AI ASSISTANT");
    core.setTextSize(2); core.setTextColor(GRN); core.setCursor(20, 270); core.print(bkAiState);
    char sb[20]; snprintf(sb, sizeof(sb), "SAT %d", bkSatOn);
    core.setTextSize(1); core.setTextColor(CY); printRight(core, 222, 276, sb, 1);
  }

  core.setTextSize(1); core.setTextColor(LBL);
  printCentered(core, 120, 306, "TAP: PAGE | DBL-TAP: PLAY/STOP", 1);
}

// ===================================================================
//       CORE PAGE 2 : NOW PLAYING + 16-BAR NEON EQUALIZER
// ===================================================================
uint8_t eqBarH[16] = { 10, 20, 35, 50, 42, 65, 78, 55, 62, 74, 48, 36, 58, 44, 28, 16 };

void drawMusicPageBase() {
  core.fillScreen(BG); core.setTextWrap(false);
  drawStyledHeader("MUSIC", MG, bkMusic ? "PLAYING" : "PAUSED", PILL_MG, MG);

  // Track card (y=46..118)
  core.fillRoundRect(8, 46, 224, 72, 8, PN);
  core.fillRect(8, 52, 4, 60, MG);
  core.setTextSize(1); core.setTextColor(CY); core.setCursor(20, 54); core.print("NOW PLAYING (YOUTUBE / AUDIO)");

  String tr = bkTrack.length() ? bkTrack : "BK AUDIO STREAM";
  String line1 = tr.substring(0, min((int)tr.length(), 16));
  String line2 = (tr.length() > 16) ? tr.substring(16, min((int)tr.length(), 32)) : "";
  core.setTextSize(2); core.setTextColor(WHT); core.setCursor(20, 70); core.print(line1);
  if (line2.length()) {
    core.setTextSize(1); core.setTextColor(LBL); core.setCursor(20, 96); core.print(line2);
  } else {
    core.setTextSize(1); core.setTextColor(GRN); core.setCursor(20, 96); core.print("DBL-TAP TOUCH TO PAUSE/PLAY");
  }

  // Equalizer frame (y=128..258)
  core.fillRoundRect(8, 128, 224, 130, 8, PN);
  core.drawRoundRect(8, 128, 224, 130, 8, mix565(MG, CY, 128));

  // Bottom mini info bar (y=266..300)
  core.fillRoundRect(8, 266, 224, 34, 6, PN);
  core.setTextSize(1); core.setTextColor(AMB); core.setCursor(18, 279);
  if (bkGold > 0) {
    char gb[20]; formatCommaInt(bkGold, gb, sizeof(gb));
    core.print("GOLD "); core.print(gb);
  } else {
    core.print("BK DANCING MODE");
  }
  core.setTextColor(CY);
  if (bkTimerSec > 0) {
    char tb[16]; snprintf(tb, sizeof(tb), "TMR %02d:%02d", bkTimerSec / 60, bkTimerSec % 60);
    printRight(core, 222, 279, tb, 1);
  } else {
    printRight(core, 222, 279, "TAP: SWITCH", 1);
  }
}

void animateMusicEqualizer() {
  uint32_t now = millis();
  if (now - lastEqFrame < 85) return;
  lastEqFrame = now;
  const int maxH = 104;
  const int baseY = 248;
  for (int i = 0; i < 16; i++) {
    int target;
    if (bkMusic) {
      float wave = 0.5f + 0.5f * sinf(now * 0.0085f + i * 0.62f);
      float beat = 0.5f + 0.5f * cosf(now * 0.014f - i * 0.35f);
      target = 14 + (int)((wave * 0.6f + beat * 0.4f) * (maxH - 18)) + random(-6, 7);
    } else {
      target = 6;
    }
    target = constrain(target, 4, maxH);
    int cur = eqBarH[i];
    int next = (cur * 2 + target) / 3;
    eqBarH[i] = (uint8_t)next;
    int x = 18 + i * 13;
    if (next < cur) {
      core.fillRect(x, baseY - cur, 9, cur - next, PN);
    }
    uint16_t barCol = mix565(MG, CY, (uint8_t)(255 - (i * 255) / 15));
    core.fillRect(x, baseY - next, 9, next, barCol);
    // Bright peak cap
    core.fillRect(x, baseY - next, 9, 3, WHT);
  }
}

// Transient 5.5s Toast Overlay Banner at top of CORE
void drawToastOverlay() {
  core.fillRoundRect(6, 6, 228, 34, 8, RED);
  core.drawRoundRect(6, 6, 228, 34, 8, AMB);
  core.setTextColor(WHT);
  printCentered(core, 120, 18, bkToastText.substring(0, 24).c_str(), 1);
}

// ===================================================================
//     SOUL : JAVIT ROBOT (shoulders up) - synced with BK AI + PC
// ===================================================================
#define SOUL_SPI_HZ  8000000
#define JV_OUT_W     240
#define JV_OUT_H     221
#define JV_OUT_Y     9
#define JV_FRAME_MS  160
#define WAVE_MS      2600

const uint8_t MOOD_RGB[MOOD_COUNT][3] = {
  {34, 175, 255},   // normal (cyan)
  {25, 240, 168},   // confident (emerald)
  {255, 179, 0},    // high load (amber)
  {255, 48, 64},    // overheat / alert (red)
  {58, 107, 214},   // sleeping (dim blue)
  {255, 210, 63}    // happy / speaking (gold)
};

static uint8_t  jvBuf[JV_W * JV_H];
static uint16_t jvPal[32];
static uint16_t jvLine[JV_OUT_W];
static uint8_t  jvXi[JV_OUT_W];
static uint8_t  jvXa[JV_OUT_W];

const uint8_t* const* jvFr  = JV_normal_FR;
const uint16_t*       jvLen = JV_normal_LEN;
int jvN = JV_normal_N, jvIdx = 0, jvSet = -1;
uint32_t jvNext = 0, waveUntil = 0;

void updateLED();

void jvInitTables() {
  for (int x = 0; x < JV_OUT_W; x++) {
    float sx = (x + 0.5f) * JV_W / JV_OUT_W - 0.5f;
    if (sx < 0) sx = 0;
    int x0 = (int)sx;
    if (x0 > JV_W - 2) x0 = JV_W - 2;
    float f = sx - x0; if (f > 1) f = 1;
    jvXi[x] = x0;
    jvXa[x] = (uint8_t)(f * 32 + 0.5f);
  }
}

static inline uint8_t jvClamp8(float v) { return v < 0 ? 0 : (v > 255 ? 255 : (uint8_t)(v + 0.5f)); }

void jvBuildPaletteRgb(float ar, float ag, float ab, float dim) {
  for (int i = 0; i < JV_NN; i++) jvPal[i] = pgm_read_word(&JV_NEUT[i]);
  for (int k = 0; k < JV_NA; k++) {
    float t = (k + 0.5f) / JV_NA;
    float f = t / 0.8f; if (f > 1) f = 1;
    float r = ar * 0.12f + (ar - ar * 0.12f) * f;
    float g = ag * 0.12f + (ag - ag * 0.12f) * f;
    float b = ab * 0.12f + (ab - ab * 0.12f) * f;
    if (t > 0.8f) {
      float u = 0.35f * (t - 0.8f) / 0.2f;
      r = ar + (255 - ar) * u; g = ag + (255 - ag) * u; b = ab + (255 - ab) * u;
    }
    jvPal[JV_NN + k] = C565(jvClamp8(r * dim), jvClamp8(g * dim), jvClamp8(b * dim));
  }
  for (int k = 0; k < JV_NG; k++) {
    float t = (k + 0.5f) / JV_NG;
    float hr = ar + (255 - ar) * 0.55f, hg = ag + (255 - ag) * 0.55f, hb = ab + (255 - ab) * 0.55f;
    float r = ar * 0.18f + (hr - ar * 0.18f) * t;
    float g = ag * 0.18f + (hg - ag * 0.18f) * t;
    float b = ab * 0.18f + (hb - ab * 0.18f) * t;
    jvPal[JV_NN + JV_NA + k] = C565(jvClamp8(r * dim), jvClamp8(g * dim), jvClamp8(b * dim));
  }
}

void jvBuildPalette(int mood) {
  if (bkOnline && bkMusic) {
    // Neon Pink <-> Cyan party glow while dancing!
    if (dancingColorToggle) jvBuildPaletteRgb(255, 43, 214, 1.0f);
    else                    jvBuildPaletteRgb(0, 229, 255, 1.0f);
    return;
  }
  float dim = (mood == MOOD_SLEEP || (bkOnline && bkDnd)) ? 0.55f : 1.0f;
  jvBuildPaletteRgb(MOOD_RGB[mood][0], MOOD_RGB[mood][1], MOOD_RGB[mood][2], dim);
}

void jvDecode(const uint8_t* p, uint16_t n) {
  uint8_t* o = jvBuf;
  uint8_t* e = jvBuf + JV_W * JV_H;
  for (uint16_t i = 0; i < n && o < e; i++) {
    uint8_t b = p[i];
    uint8_t idx = b >> 3;
    uint8_t run = (b & 7) + 1;
    while (run-- && o < e) *o++ = idx;
  }
}

static inline uint32_t jvSpread(uint16_t c) { return ((uint32_t)c | ((uint32_t)c << 16)) & 0x07E0F81FUL; }

void jvRender() {
  soul.startWrite();
  soul.setAddrWindow(0, JV_OUT_Y, JV_OUT_W, JV_OUT_H);
  for (int y = 0; y < JV_OUT_H; y++) {
    if ((y & 31) == 0) updateLED();
    float sy = (y + 0.5f) * JV_H / JV_OUT_H - 0.5f;
    if (sy < 0) sy = 0;
    int y0 = (int)sy;
    if (y0 > JV_H - 2) y0 = JV_H - 2;
    float fy = sy - y0; if (fy > 1) fy = 1;
    uint32_t ya = (uint32_t)(fy * 32 + 0.5f);
    const uint8_t* r0 = jvBuf + y0 * JV_W;
    const uint8_t* r1 = r0 + JV_W;
    for (int x = 0; x < JV_OUT_W; x++) {
      int xi = jvXi[x];
      uint32_t xa = jvXa[x];
      uint32_t top = ((jvSpread(jvPal[r0[xi]]) * (32 - xa) + jvSpread(jvPal[r0[xi + 1]]) * xa) >> 5) & 0x07E0F81FUL;
      uint32_t bot = ((jvSpread(jvPal[r1[xi]]) * (32 - xa) + jvSpread(jvPal[r1[xi + 1]]) * xa) >> 5) & 0x07E0F81FUL;
      uint32_t v   = ((top * (32 - ya) + bot * ya) >> 5) & 0x07E0F81FUL;
      jvLine[x] = (uint16_t)(v | (v >> 16));
    }
    soul.writePixels(jvLine, JV_OUT_W);
  }
  soul.endWrite();
}

void jvSelectSet(int s) {
  switch (s) {
    case 0:  jvFr = JV_normal_FR;    jvLen = JV_normal_LEN;    jvN = JV_normal_N;    break;
    case 1:  jvFr = JV_confident_FR; jvLen = JV_confident_LEN; jvN = JV_confident_N; break;
    case 2:  jvFr = JV_load_FR;      jvLen = JV_load_LEN;      jvN = JV_load_N;      break;
    case 3:  jvFr = JV_hot_FR;       jvLen = JV_hot_LEN;       jvN = JV_hot_N;       break;
    case 4:  jvFr = JV_sleep_FR;     jvLen = JV_sleep_LEN;     jvN = JV_sleep_N;     break;
    case 5:  jvFr = JV_happy_FR;     jvLen = JV_happy_LEN;     jvN = JV_happy_N;     break;
    default: jvFr = JV_wave_FR;      jvLen = JV_wave_LEN;      jvN = JV_wave_N;      break;
  }
}

void jvShowFrame() {
  jvDecode(jvFr[jvIdx], jvLen[jvIdx]);
  jvRender();
}

int soulWantedSet() {
  if ((int32_t)(waveUntil - millis()) > 0) return 6;
  return (int)currentMood;
}

void soulRefresh() {
  jvSet = soulWantedSet();
  jvSelectSet(jvSet);
  jvIdx = 0;
  jvBuildPalette((int)currentMood);
  jvShowFrame();
  jvNext = millis() + JV_FRAME_MS;
  if (jvSet == 4) {
    uint16_t z = mix565(moodAccent(MOOD_SLEEP), SV_VOID, 110);
    drawZ(soul, 190, 30, 14, z);  drawZ(soul, 210, 14, 10, z);
  }
}

void updateSoulAnimation() {
  uint32_t now = millis();
  if (bkOnline && bkMusic && now - lastDanceFlip >= 950) {
    lastDanceFlip = now;
    dancingColorToggle = !dancingColorToggle;
    jvBuildPalette((int)currentMood);
  }
  if (soulWantedSet() != jvSet) { soulRefresh(); return; }
  uint32_t frameInterval = (bkOnline && bkMusic) ? 120 : JV_FRAME_MS;
  if (jvN > 1 && now >= jvNext) {
    jvNext = now + frameInterval;
    jvIdx = (jvIdx + 1) % jvN;
    jvShowFrame();
  }
}

void setMood(int m) {
  if (m < 0 || m >= MOOD_COUNT) return;
  currentMood = (Mood)m;
  footerKey = "";
  soulRefresh();
}

void updateMood() {
  static uint32_t lastChange = 0;
  static String lastBkAi = "";
  uint32_t now = millis();
  Mood target;

  // Priority 1: Live BK AI Hub states
  if (bkOnline && (bkAiState == "ALERT" || bkAiState == "DANCING" || bkAiState == "SPEAKING" || bkAiState == "LISTENING")) {
    if (bkAiState == "ALERT") {
      target = MOOD_HOT;
      if (lastBkAi != "ALERT") waveUntil = now + WAVE_MS;
    } else if (bkAiState == "DANCING") {
      target = MOOD_HAPPY;
    } else if (bkAiState == "SPEAKING") {
      target = MOOD_HAPPY;
    } else {
      target = MOOD_CONFIDENT;
    }
    lastBkAi = bkAiState;
    if (target != currentMood) { lastChange = now; setMood(target); }
    return;
  }
  lastBkAi = bkOnline ? bkAiState : "";

  // Priority 2: PC Companion states (or Night DND sleep when PC is offline)
  if (!pcOnline) target = (bkOnline && !bkDnd) ? MOOD_NORMAL : MOOD_SLEEP;
  else if ((int32_t)(happyUntil - now) > 0) target = MOOD_HAPPY;
  else {
    float tmax = fmaxf(cpuTemp, gpuTemp);
    if (tmax >= 85) target = MOOD_HOT;
    else if (cpuLoad > 85 || gpuLoad > 90) target = MOOD_LOAD;
    else if (cpuLoad > 55 || gpuLoad > 60) target = MOOD_CONFIDENT;
    else target = MOOD_NORMAL;
  }
  if (target != currentMood) {
    bool urgent = (target == MOOD_SLEEP || target == MOOD_HOT || target == MOOD_HAPPY || currentMood == MOOD_HAPPY);
    if (urgent || now - lastChange > 3000) { lastChange = now; setMood(target); }
  }
}

// ===================================================================
//     WS2812 LED STRIP (GPIO4, 12 LEDs)
//     - BK Music: Neon Pink <-> Cyan running wave
//     - BK Alert: Red/Orange urgent pulse
//     - BK Listening/Speaking: Emerald / Gold breathing wave
//     - Night DND (23:00-06:00): Auto dim to ~10%
//     - PC Online: Classic lub-dub heartbeat synced to CPU/GPU load
// ===================================================================
#define LED_PIN 4
const uint8_t LED_LEVELS[4] = { 0, 25, 70, 160 };
uint8_t  ledLevel = 2;
uint32_t ledNext = 0, ledFlashUntil = 0;

#define LED_COUNT 12
static rmt_data_t ledSym[LED_COUNT * 24];
static uint8_t ledR[LED_COUNT], ledG[LED_COUNT], ledB[LED_COUNT];

void ledInit() {
  rmtInit(LED_PIN, RMT_TX_MODE, RMT_MEM_NUM_BLOCKS_1, 10000000);
}

void ledFlush() {
  int n = 0;
  for (int i = 0; i < LED_COUNT; i++) {
    uint32_t grb = ((uint32_t)ledG[i] << 16) | ((uint32_t)ledR[i] << 8) | ledB[i];
    for (int bit = 23; bit >= 0; bit--) {
      if (grb & (1UL << bit)) { ledSym[n].duration0 = 8; ledSym[n].level0 = 1; ledSym[n].duration1 = 4; ledSym[n].level1 = 0; }
      else                    { ledSym[n].duration0 = 4; ledSym[n].level0 = 1; ledSym[n].duration1 = 8; ledSym[n].level1 = 0; }
      n++;
    }
  }
  rmtWrite(LED_PIN, ledSym, n, RMT_WAIT_FOR_EVER);
}

void ledWriteAll(uint8_t r, uint8_t g, uint8_t b) {
  for (int i = 0; i < LED_COUNT; i++) { ledR[i] = r; ledG[i] = g; ledB[i] = b; }
  ledFlush();
}

float beatPulse(float x) {
  if (x < 0) return 0;
  if (x < 40) return x / 40.0f;
  return expf(-(x - 40) / 110.0f);
}

void updateLED() {
  uint32_t now = millis();
  if ((int32_t)(now - ledNext) < 0) return;
  ledNext = now + 22;

  float maxB = LED_LEVELS[ledLevel];
  if (maxB <= 0) { ledWriteAll(0, 0, 0); return; }

  // Night DND auto-dim to ~10% unless flashing feedback or urgent ALERT
  bool isFlash = (int32_t)(ledFlashUntil - now) > 0;
  bool isAlert = bkOnline && bkAiState == "ALERT";
  if (bkOnline && bkDnd && !isFlash && !isAlert) {
    maxB = min(maxB, 18.0f); // ~10% gentle night glow
  }

  if (isFlash) {
    float s = maxB / 255.0f;
    ledWriteAll((uint8_t)(0 * s), (uint8_t)(229 * s), (uint8_t)(255 * s));
    return;
  }

  // 1. Urgent Alert strobe (Timer done / Alarm / Sentry motion)
  if (isAlert) {
    float ph = (now % 360) / 360.0f;
    float p = (ph < 0.5f) ? 1.0f : 0.12f;
    float s = p * maxB / 255.0f;
    for (int i = 0; i < LED_COUNT; i++) {
      bool odd = ((i + (now / 180)) & 1) == 0;
      ledR[i] = (uint8_t)(255 * s);
      ledG[i] = (uint8_t)((odd ? 20 : 120) * s);
      ledB[i] = 0;
    }
    ledFlush();
    return;
  }

  // 2. YouTube Music Neon Pink <-> Cyan wave
  if (bkOnline && bkMusic) {
    float base = now * 0.0055f;
    float s = maxB / 255.0f;
    for (int i = 0; i < LED_COUNT; i++) {
      float w = 0.5f + 0.5f * sinf(base + i * 0.55f);
      float r = 255.0f * w;
      float g = 43.0f * w + 229.0f * (1.0f - w);
      float b = 214.0f * w + 255.0f * (1.0f - w);
      float amp = 0.35f + 0.65f * (0.5f + 0.5f * cosf(base * 1.4f - i * 0.4f));
      ledR[i] = (uint8_t)(r * amp * s);
      ledG[i] = (uint8_t)(g * amp * s);
      ledB[i] = (uint8_t)(b * amp * s);
    }
    ledFlush();
    return;
  }

  // 3. AI Listening / Speaking smooth traveling wave
  if (bkOnline && (bkAiState == "LISTENING" || bkAiState == "SPEAKING")) {
    bool listen = (bkAiState == "LISTENING");
    float base = now * (listen ? 0.0045f : 0.007f);
    float s = maxB / 255.0f;
    for (int i = 0; i < LED_COUNT; i++) {
      float w = 0.2f + 0.8f * (0.5f + 0.5f * sinf(base + i * 0.52f));
      if (listen) {
        ledR[i] = (uint8_t)(20 * w * s);
        ledG[i] = (uint8_t)(240 * w * s);
        ledB[i] = (uint8_t)(168 * w * s);
      } else {
        ledR[i] = (uint8_t)(255 * w * s);
        ledG[i] = (uint8_t)(195 * w * s);
        ledB[i] = (uint8_t)(50 * w * s);
      }
    }
    ledFlush();
    return;
  }

  // 4. Classic PC Heartbeat / Dim Night Breathing
  int m = (int)currentMood;
  float lvl;
  if (!pcOnline) {
    float ph = (now % 4000) / 4000.0f;
    lvl = 0.05f + 0.16f * (0.5f - 0.5f * cosf(6.2832f * ph));
  } else {
    float act = fmaxf(cpuLoad, gpuLoad) / 100.0f;
    if (act < 0) act = 0;
    if (act > 1) act = 1;
    float T = 1800.0f - 1200.0f * act;
    if (m == MOOD_HOT) T = 500.0f;
    float t = (float)(now % (uint32_t)T);
    float dubAt = constrain(T * 0.30f, 180.0f, 340.0f);
    float p = fmaxf(beatPulse(t), 0.7f * beatPulse(t - dubAt));
    lvl = 0.05f + 0.95f * p;
  }
  float s = lvl * lvl * maxB / 255.0f;
  ledWriteAll((uint8_t)(MOOD_RGB[m][0] * s), (uint8_t)(MOOD_RGB[m][1] * s), (uint8_t)(MOOD_RGB[m][2] * s));
}

// ===================================================================
//     TWO-WAY BK COMMANDS & TTP223 TOUCH (GPIO35)
//     - Single tap  : wave + cycle CORE page (PC/Clock <-> BK Hub <-> Music)
//     - Double tap  : send {"cmd":"double_tap"} to BK Phone (Play/Pause/StopAlarm/Wake)
//     - Hold ~0.8s  : cycle LED brightness 4 levels (saved)
// ===================================================================
#define TOUCH_PIN 35

void sendBkCommand(const char* cmd) {
  if (WiFi.status() != WL_CONNECTED) return;
  IPAddress dst = (bkHubIP != IPAddress(0, 0, 0, 0)) ? bkHubIP : IPAddress(255, 255, 255, 255);
  char msg[96];
  snprintf(msg, sizeof(msg), "{\"cmd\":\"%s\",\"ip\":\"%s\"}", cmd, WiFi.localIP().toString().c_str());
  bkUDP.beginPacket(dst, BK_CMD_PORT);
  bkUDP.print(msg);
  bkUDP.endPacket();
}

bool isBkActiveForCore() {
  return bkOnline && (bkAiState == "LISTENING" || bkAiState == "SPEAKING" || bkAiState == "ALERT");
}

void cycleCorePage() {
  if (bkMusic) {
    corePage = (corePage + 1) % 3;
  } else {
    corePage = (corePage == 0) ? 1 : 0;
  }
  // When PC is online and user manually peeks at BK HUB, return to PC Stats after 15s
  manualPageUntil = millis() + (pcOnline ? 15000UL : 25000UL);
  coreNeedsFullRedraw = true;
}

void updateTouch() {
  static bool started = false, state = false, longDone = false;
  static uint32_t t0 = 0, lastEdge = 0;
  static uint8_t tapCount = 0;
  static uint32_t firstTapAt = 0;
  uint32_t now = millis();
  if (now < 1500) return;

  bool raw = digitalRead(TOUCH_PIN) == HIGH;
  if (!started) { started = true; state = raw; lastEdge = now; return; }

  if (raw != state && now - lastEdge > 40) {
    lastEdge = now; state = raw;
    if (state) {
      t0 = now;
      longDone = false;
    } else if (!longDone) {
      tapCount++;
      if (tapCount == 1) {
        firstTapAt = now;
      } else if (tapCount >= 2) {
        // Double-tap detected!
        tapCount = 0;
        waveUntil = now + WAVE_MS;
        ledFlashUntil = now + 450;
        sendBkCommand("double_tap");
        Serial.println("TOUCH: DOUBLE-TAP -> BK cmd");
      }
    }
  }

  // Single-tap confirmed after 340ms window
  if (tapCount == 1 && !state && now - firstTapAt >= 340) {
    tapCount = 0;
    waveUntil = now + WAVE_MS;
    cycleCorePage();
    Serial.printf("TOUCH: SINGLE-TAP -> wave + page=%d\n", corePage);
  }

  // Hold >= 800ms -> brightness step
  if (state && !longDone && now - t0 >= 800) {
    longDone = true;
    tapCount = 0;
    ledLevel = (ledLevel + 1) % 4;
    ledFlashUntil = now + 700;
    Preferences p; p.begin("twincore", false); p.putUChar("led", ledLevel); p.end();
    Serial.print("TOUCH: LED level "); Serial.println(ledLevel);
  }
}

// ---------------- SERIAL CONTROL ----------------
void processCommand(char command) {
  command = toupper(command);
  switch (command) {
    case 'N': case '0': setMood(MOOD_NORMAL); break;
    case 'C': case '1': setMood(MOOD_CONFIDENT); break;
    case 'L': case '2': setMood(MOOD_LOAD); break;
    case 'H': case '3': setMood(MOOD_HOT); break;
    case 'S': case '4': setMood(MOOD_SLEEP); break;
    case 'Y': case '5': setMood(MOOD_HAPPY); break;
    case 'W': case '6': waveUntil = millis() + WAVE_MS; break;
    case 'P': cycleCorePage(); break;
    default: return;
  }
}
void readSerialCommands() {
  while (Serial.available()) processCommand(Serial.read());
}

// ===================================================================
//                    WIFI / PC UDP / BK HUB UDP / WEATHER
// ===================================================================
void fetchWeather() {
  lastWeatherFetch = millis();
  if (WiFi.status() != WL_CONNECTED) return;
  WiFiClientSecure client; client.setInsecure();
  HTTPClient http; http.setTimeout(5000);
  String url = "https://api.open-meteo.com/v1/forecast?latitude=" + String(WEATHER_LAT, 2) +
               "&longitude=" + String(WEATHER_LON, 2) +
               "&current=temperature_2m,relative_humidity_2m,weather_code,wind_speed_10m&timezone=Asia%2FBangkok";
  if (http.begin(client, url)) {
    int code = http.GET();
    if (code == 200) {
      StaticJsonDocument<768> d;
      if (!deserializeJson(d, http.getString())) {
        weatherTemp = d["current"]["temperature_2m"] | NAN;
        weatherHum = d["current"]["relative_humidity_2m"] | -1;
        weatherWind = d["current"]["wind_speed_10m"] | NAN;
        int wc = d["current"]["weather_code"] | 0;
        if (wc == 0) { weatherText = "CLEAR"; weatherIcon = 0; }
        else if (wc <= 2) { weatherText = "PARTLY"; weatherIcon = 1; }
        else if (wc == 3) { weatherText = "CLOUDY"; weatherIcon = 1; }
        else if (wc == 45 || wc == 48) { weatherText = "FOG"; weatherIcon = 4; }
        else if (wc <= 57) { weatherText = "DRIZZLE"; weatherIcon = 2; }
        else if (wc <= 67) { weatherText = "RAIN"; weatherIcon = 2; }
        else if (wc <= 77) { weatherText = "SNOW"; weatherIcon = 1; }
        else if (wc <= 82) { weatherText = "SHOWERS"; weatherIcon = 2; }
        else { weatherText = "STORM"; weatherIcon = 3; }
        weatherDirty = true;
      }
    }
    http.end();
  }
}

void startNetwork() {
  WiFi.mode(WIFI_STA);
  WiFi.setSleep(false);
  WiFi.setAutoReconnect(true);
  WiFi.begin(WIFI_SSID, WIFI_PASS);
  uint32_t t = millis();
  while (WiFi.status() != WL_CONNECTED && millis() - t < 12000) { delay(250); Serial.print('.'); }
  if (WiFi.status() == WL_CONNECTED) {
    Serial.print("\n[WiFi] IP: "); Serial.println(WiFi.localIP());
    pcUDP.begin(PC_UDP_PORT);
    bkUDP.begin(BK_UDP_PORT);
    configTime(7 * 3600, 0, "pool.ntp.org", "time.google.com");
    sendBkCommand("ping");
    lastBkPing = millis();
  } else {
    Serial.println("\n[WiFi] Offline; local display remains active.");
  }
}

void updateAiStatusLabel() {
  if (!bkOnline) {
    aiStatus = "NOT LINKED";
    return;
  }
  if (bkTimerSec > 0) {
    char b[20]; snprintf(b, sizeof(b), "TMR %02d:%02d", bkTimerSec / 60, bkTimerSec % 60);
    aiStatus = String(b);
  } else if (bkAiState == "ALERT") {
    aiStatus = "ALERT!";
  } else if (bkMusic) {
    aiStatus = "MUSIC";
  } else if (bkAiState == "LISTENING") {
    aiStatus = "LISTENING";
  } else if (bkAiState == "SPEAKING") {
    aiStatus = "SPEAKING";
  } else if (bkDnd) {
    aiStatus = "DND NIGHT";
  } else {
    aiStatus = "BK READY";
  }
}

void updateNetwork() {
  uint32_t now = millis();
  if (WiFi.status() != WL_CONNECTED) {
    pcOnline = false;
    bkOnline = false;
    updateAiStatusLabel();
    if (now - lastWifiRetry > 10000) { lastWifiRetry = now; WiFi.reconnect(); }
    return;
  }

  // Periodic discovery ping to BK Hub (:37023) every 12s
  if (now - lastBkPing >= 12000) {
    lastBkPing = now;
    sendBkCommand("ping");
  }

  // 1. PC Companion UDP (:37021)
  int n = pcUDP.parsePacket();
  if (n > 0) {
    char buf[1100];
    int len = pcUDP.read(buf, min(n, (int)sizeof(buf) - 1));
    if (len < 0) len = 0;
    buf[len] = 0;
    StaticJsonDocument<1024> d;
    if (!deserializeJson(d, buf)) {
      bool fresh = !pcOnline || (now - lastPcPacket >= 1000);
      cpuLoad = d["cpu"] | -1.0; cpuTemp = d["cpu_temp"] | -1.0; cpuPower = d["cpu_power"] | -1.0;
      gpuLoad = d["gpu"] | -1.0; gpuTemp = d["gpu_temp"] | -1.0; gpuPower = d["gpu_power"] | -1.0;
      ramUsed = d["ram_used"] | -1.0; ramTotal = d["ram_total"] | -1.0; fanRPM = d["fan"] | -1.0;
      netDown = d["net_down"] | -1.0; netUp = d["net_up"] | -1.0;
      diskRead = d["disk_read"] | -1.0; diskWrite = d["disk_write"] | -1.0;
      strlcpy(cpuName, d["cpu_name"] | "", sizeof(cpuName));
      strlcpy(gpuName, d["gpu_name"] | "", sizeof(gpuName));
      if (fresh) {
        if (!pcOnline) happyUntil = now + 6000;
        lastPcPacket = now; pcOnline = true; newPacket = true;
        if (cpuLoad >= 0) {
          if (histN < 30) cpuHist[histN++] = cpuLoad;
          else { for (int i = 1; i < 30; i++) cpuHist[i - 1] = cpuHist[i]; cpuHist[29] = cpuLoad; }
        }
      }
    }
  }
  if (pcOnline && now - lastPcPacket > 10000) {
    pcOnline = false; histN = 0;
    cpuLoad = cpuTemp = gpuLoad = gpuTemp = cpuPower = gpuPower = -1;
    ramUsed = ramTotal = fanRPM = netDown = netUp = diskRead = diskWrite = -1;
  }

  // 2. BK Android Hub UDP (:37022)
  int bn = bkUDP.parsePacket();
  if (bn > 0) {
    char bbuf[640];
    int blen = bkUDP.read(bbuf, min(bn, (int)sizeof(bbuf) - 1));
    if (blen < 0) blen = 0;
    bbuf[blen] = 0;
    StaticJsonDocument<640> bd;
    if (!deserializeJson(bd, bbuf)) {
      bool wasBk = bkOnline;
      bkHubIP = bkUDP.remoteIP();
      bkOnline = true;
      lastBkPacket = now;

      String newAi = String(bd["ai"] | "READY");
      bool newDnd = bd["dnd"] | false;
      bool newMusic = bd["music"] | false;
      String newTrack = String(bd["track"] | "");
      int newGold = bd["gold"] | 0;
      float newGoldChg = bd["gold_chg"] | 0.0f;
      int newBtc = bd["btc"] | 0;
      float newOil = bd["oil"] | 0.0f;
      int newTimerSec = bd["timer_sec"] | 0;
      String newTimerLbl = String(bd["timer_lbl"] | "");
      int newSatOn = bd["sat_on"] | 0;
      String newTuya = String(bd["tuya"] | "");
      String newToast = String(bd["toast"] | "");

      bool changed = (newAi != bkAiState || newDnd != bkDnd || newMusic != bkMusic ||
                      newTrack != bkTrack || newGold != bkGold || newBtc != bkBtc ||
                      fabsf(newOil - bkOil) > 0.01f || newTimerSec != bkTimerSec ||
                      newSatOn != bkSatOn || newTuya != bkTuya || !wasBk);

      bkAiState = newAi;
      bkDnd = newDnd;
      bkMusic = newMusic;
      bkTrack = newTrack;
      if (newGold > 0) { bkGold = newGold; bkGoldChg = newGoldChg; }
      if (newBtc > 0) bkBtc = newBtc;
      if (newOil > 0.1f) bkOil = newOil;
      bkTimerSec = newTimerSec;
      bkTimerLbl = newTimerLbl;
      bkSatOn = newSatOn;
      bkTuya = newTuya;

      if (newToast.length() > 0 && newToast != lastToastSeen) {
        lastToastSeen = newToast;
        bkToastText = newToast;
        bkToastUntil = now + 5500UL;
        bkToastActive = true;
        drawToastOverlay();
      } else if (newToast.length() == 0) {
        lastToastSeen = "";
      }

      // Auto-switch CORE based on BK activity:
      // 1) Music playing -> Music Equalizer (Page 2)
      // 2) BK Listening/Speaking/Alert -> BK AI Hub (Page 1)
      // 3) BK returns to resting -> return to PC Stats (Page 0) after 2.5s grace
      bool bkActiveNow = isBkActiveForCore();
      if (bkMusic && !prevBkMusic) {
        corePage = 2;
        manualPageUntil = 0;
        coreNeedsFullRedraw = true;
      } else if (!bkMusic && prevBkMusic && corePage == 2) {
        corePage = bkActiveNow ? 1 : 0;
        coreNeedsFullRedraw = true;
      } else if (!bkMusic) {
        if (bkActiveNow && !prevBkActive) {
          corePage = 1;
          manualPageUntil = 0;
          bkRestReturnAt = 0;
          coreNeedsFullRedraw = true;
        } else if (!bkActiveNow && prevBkActive && pcOnline && corePage == 1) {
          bkRestReturnAt = now + 2500UL;
        }
      }
      prevBkMusic = bkMusic;
      prevBkActive = bkActiveNow;

      if (changed) bkDataDirty = true;
      if (!wasBk) {
        Serial.printf("[BK] Linked to Hub %s\n", bkHubIP.toString().c_str());
        sendBkCommand("ping");
        coreNeedsFullRedraw = true;
      }
      updateAiStatusLabel();
    }
  }
  if (bkOnline && now - lastBkPacket > 15000) {
    bkOnline = false;
    bkMusic = false;
    prevBkMusic = false;
    prevBkActive = false;
    bkRestReturnAt = 0;
    bkTimerSec = 0;
    if (corePage != 0) { corePage = 0; coreNeedsFullRedraw = true; }
    updateAiStatusLabel();
  }

  if (!pcOnline && WEATHER_ENABLED && (lastWeatherFetch == 0 || now - lastWeatherFetch > 900000)) {
    fetchWeather();
  }
}

String clockHM() {
  struct tm ti;
  if (!getLocalTime(&ti, 20) || ti.tm_year < 124) return "--:--";
  char b[8]; strftime(b, sizeof(b), "%H:%M", &ti);
  return String(b);
}

// ===================================================================
//   OLED : Wi-Fi, Net Speed, Power / BK Satellites, Live BK AI Status
// ===================================================================
int speedBars(float mbs) {
  if (mbs < 0) return 0;
  static const float th[6] = { 0.05f, 0.5f, 2.0f, 6.0f, 15.0f, 40.0f };
  int n = 0;
  for (int i = 0; i < 6; i++) if (mbs >= th[i]) n = i + 1;
  return n;
}

void oledSpeedRow(int base, bool down, float mbs) {
  if (down) oledStatus.drawTriangle(2, base - 8, 9, base - 8, 5, base - 2);
  else      oledStatus.drawTriangle(2, base - 2, 9, base - 2, 5, base - 8);
  char b[16];
  if (mbs < 0) strcpy(b, "--");
  else if (mbs >= 1.0f) snprintf(b, sizeof(b), "%.1f MB/s", mbs);
  else snprintf(b, sizeof(b), "%d KB/s", (int)lroundf(mbs * 1024));
  oledStatus.drawStr(14, base, b);
  int on = speedBars(mbs);
  oledStatus.drawFrame(94, base - 8, 32, 8);
  if (on > 0) oledStatus.drawBox(96, base - 6, (on * 28) / 6, 4);
}

void drawOLEDStatus() {
  oledStatus.clearBuffer();
  oledStatus.setFont(u8g2_font_6x10_tf);

  int bars = 0;
  char sig[12] = "NO WIFI";
  if (WiFi.status() == WL_CONNECTED) {
    int rssi = WiFi.RSSI();
    bars = rssi > -60 ? 4 : (rssi > -70 ? 3 : (rssi > -80 ? 2 : 1));
    snprintf(sig, sizeof(sig), "%ddBm", rssi);
  }
  for (int i = 0; i < 4; i++) {
    int h = 2 + i * 2;
    if (i < bars) oledStatus.drawBox(2 + i * 3, 10 - h, 2, h);
    else oledStatus.drawPixel(2 + i * 3, 9);
  }
  oledStatus.drawStr(16, 10, sig);
  String t = clockHM();
  oledStatus.drawStr(127 - oledStatus.getStrWidth(t.c_str()), 10, t.c_str());
  oledStatus.drawHLine(0, 13, 128);

  if (pcOnline) {
    oledSpeedRow(26, true, netDown);
    oledSpeedRow(38, false, netUp);
    char b[28];
    char c[8], r[16];
    if (cpuPower >= 0) snprintf(c, sizeof(c), "%dW", (int)lroundf(cpuPower)); else strcpy(c, "--");
    if (gpuPower >= 0) snprintf(r, sizeof(r), "GPU %dW", (int)lroundf(gpuPower));
    else if (diskRead >= 0 && diskWrite >= 0) {
      float dsk = diskRead + diskWrite;
      if (dsk >= 1.0f) snprintf(r, sizeof(r), "SSD %.1fM/s", dsk);
      else snprintf(r, sizeof(r), "SSD %dK/s", (int)lroundf(dsk * 1024));
    } else strcpy(r, "--");
    snprintf(b, sizeof(b), "CPU %s  %s", c, r);
    oledStatus.drawStr(2, 50, b);
  } else if (bkOnline) {
    // When PC is off and BK Hub is linked, show Gold + Satellites + Page info on OLED!
    char l1[26], l2[26], l3[26];
    if (bkGold > 0) {
      char gb[14]; formatCommaInt(bkGold, gb, sizeof(gb));
      snprintf(l1, sizeof(l1), "GOLD: %s THB", gb);
    } else {
      strcpy(l1, "BK HUB CONNECTED");
    }
    if (bkBtc > 0) {
      char bb[14]; formatCommaInt(bkBtc, bb, sizeof(bb));
      snprintf(l2, sizeof(l2), "BTC : $%s", bb);
    } else {
      snprintf(l2, sizeof(l2), "HUB : %s", bkHubIP.toString().c_str());
    }
    snprintf(l3, sizeof(l3), "SAT:%d  PG:%s", bkSatOn, corePage == 0 ? "CLK" : (corePage == 1 ? "HUB" : "MUS"));
    oledStatus.drawStr(2, 26, l1);
    oledStatus.drawStr(2, 38, l2);
    oledStatus.drawStr(2, 50, l3);
  } else {
    oledSpeedRow(26, true, -1);
    oledSpeedRow(38, false, -1);
    oledStatus.drawStr(2, 50, "PC OFFLINE");
  }

  // Bottom live BK AI status bar
  oledStatus.drawBox(0, 53, 128, 11);
  oledStatus.setDrawColor(0);
  String ai = "AI: " + aiStatus;
  oledStatus.drawStr(4, 62, ai.substring(0, 20).c_str());
  oledStatus.setDrawColor(1);
  oledStatus.sendBuffer();
}

// ---------------- SETUP ----------------
void setup() {
  Serial.begin(115200);
  delay(300);
  randomSeed(micros());

  Wire.begin(OLED_SDA, OLED_SCL);
  oledStatus.setI2CAddress(OLED_I2C_ADDRESS << 1);
  oledStatus.begin();
  oledStatus.setBusClock(100000);
  drawOLEDStatus();
  Serial.println("[3] OLED READY");

  Serial.println();
  Serial.println("========================================");
  Serial.println(" TWINCORE BK COMPANION v2.7.0");
  Serial.println("========================================");

  SPI.begin(CORE_SCK, -1, CORE_MOSI, CORE_CS);
  soulSPI.begin(SOUL_SCK, -1, SOUL_MOSI, -1);

  Serial.println("[1] Starting CORE...");
  core.begin(27000000);
  core.setRotation(0);
  drawOfflineCore();
  Serial.println("[OK] CORE READY");

  Serial.println("[2] Starting SOUL...");
  soul.init(240, 240, SPI_MODE3);
  soul.setSPISpeed(SOUL_SPI_HZ);
  soul.setRotation(0);
  soul.invertDisplay(true);
  soul.fillScreen(pgm_read_word(&JV_NEUT[1]));
  jvInitTables();
  currentMood = MOOD_SLEEP;
  soulRefresh();
  Serial.println("[OK] SOUL READY");

  pinMode(TOUCH_PIN, INPUT);
  { Preferences p; p.begin("twincore", true); ledLevel = p.getUChar("led", 2) % 4; p.end(); }
  ledInit();
  ledWriteAll(0, 0, 0);

  startNetwork();
  lastAutoCycle = millis();
}

// ---------------- MAIN LOOP ----------------
void loop() {
  uint32_t now = millis();

  readSerialCommands();
  updateNetwork();

  // Toast expiration -> cleanly redraw current page
  if (bkToastActive && (int32_t)(now - bkToastUntil) >= 0) {
    bkToastActive = false;
    coreNeedsFullRedraw = true;
  }

  // When PC is online and BK is resting: return to PC Stats automatically after grace/manual peek
  bool bkBusy = bkOnline && (bkMusic || isBkActiveForCore());
  if (pcOnline && !bkBusy && corePage == 1) {
    bool graceDone = (bkRestReturnAt > 0 && (int32_t)(now - bkRestReturnAt) >= 0);
    bool manualDone = (manualPageUntil > 0 && (int32_t)(now - manualPageUntil) >= 0);
    if (graceDone || manualDone || (bkRestReturnAt == 0 && manualPageUntil == 0)) {
      bkRestReturnAt = 0;
      manualPageUntil = 0;
      corePage = 0;
      coreNeedsFullRedraw = true;
    }
  }

  // Auto-cycle Clock+Weather <-> BK Hub every 12s when PC is offline & BK is resting
  if (!pcOnline && bkOnline && !bkBusy && (int32_t)(now - manualPageUntil) >= 0) {
    if (now - lastAutoCycle >= 12000UL) {
      lastAutoCycle = now;
      corePage = (corePage == 0) ? 1 : 0;
      coreNeedsFullRedraw = true;
    }
  }

  static bool lastPC = false;
  if (pcOnline != lastPC) {
    lastPC = pcOnline;
    newPacket = false;
    updateMood();
    if (pcOnline && !bkBusy) {
      corePage = 0;
      manualPageUntil = 0;
      bkRestReturnAt = 0;
      coreNeedsFullRedraw = true;
    } else if (corePage == 0) {
      coreNeedsFullRedraw = true;
    }
  }

  if (coreNeedsFullRedraw) {
    coreNeedsFullRedraw = false;
    if (corePage == 0) {
      if (pcOnline) { drawCoreUI(); refreshCoreOnline(); }
      else drawOfflineCore();
    } else if (corePage == 1) {
      drawBkHubPage();
      bkDataDirty = false;
      lastBkHubRefresh = now;
    } else {
      drawMusicPageBase();
      bkDataDirty = false;
    }
    if (bkToastActive) drawToastOverlay();
  }

  // Incremental page updates
  if (corePage == 0) {
    if (pcOnline) {
      if (newPacket) { newPacket = false; updateMood(); refreshCoreOnline(); }
      if (now - lastFooterUpdate >= 1000) { lastFooterUpdate = now; updateCoreFooter(); }
    } else {
      updateOfflineClock();
      if (weatherDirty) { weatherDirty = false; drawWeather(); }
    }
  } else if (corePage == 1) {
    if (bkDataDirty && now - lastBkHubRefresh >= 1200) {
      bkDataDirty = false;
      lastBkHubRefresh = now;
      drawBkHubPage();
      if (bkToastActive) drawToastOverlay();
    }
  } else if (corePage == 2) {
    if (bkDataDirty) {
      bkDataDirty = false;
      drawMusicPageBase();
      if (bkToastActive) drawToastOverlay();
    }
    animateMusicEqualizer();
  }

  if (now - lastMoodCheck >= 300) { lastMoodCheck = now; updateMood(); }

  updateTouch();
  updateSoulAnimation();
  updateLED();

  if (now - lastOLEDUpdate >= 1000) {
    lastOLEDUpdate = now;
    drawOLEDStatus();
  }
}
