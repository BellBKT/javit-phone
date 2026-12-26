#pragma once

#include <stdint.h>
#include <string.h>
#include <mbedtls/md.h>

namespace satproto {

constexpr uint16_t kMainPort = 47810;   // BK Phone Main Hub UDP port
constexpr uint16_t kSatPort  = 47811;   // Satellite board UDP port

constexpr uint8_t kMagic0 = 'J';
constexpr uint8_t kMagic1 = 'V';
constexpr uint8_t kVersion = 1;

constexpr uint32_t kMicRate = 16000;
constexpr uint32_t kSpkRate = 24000;
constexpr size_t   kMicFrameSamples = 320;  // 20 ms = 640 bytes
constexpr size_t   kSpkFrameSamples = 480;  // 20 ms = 960 bytes
constexpr size_t   kMaxPayload      = 960;
constexpr size_t   kTagLen          = 8;

enum MsgType : uint8_t {
    MSG_HELLO     = 1,
    MSG_HELLO_ACK = 2,
    MSG_MIC       = 3,
    MSG_SPK       = 4,
    MSG_CTRL      = 5,
    MSG_PING      = 6,
    MSG_PONG      = 7,
};

enum CtrlCode : uint8_t {
    CTRL_START       = 1,
    CTRL_STOP        = 2,
    CTRL_INTERRUPT   = 3,
    CTRL_SPEAK_START = 4,
    CTRL_SPEAK_END   = 5,
    CTRL_ERROR       = 6,
};

struct __attribute__((packed)) Header {
    uint8_t  magic[2];
    uint8_t  ver;
    uint8_t  type;
    uint16_t seq;
    uint16_t len;
};

constexpr size_t kHeaderLen = sizeof(Header);
constexpr size_t kMaxPacket = kHeaderLen + kMaxPayload + kTagLen;

inline void computeTag(const char* key, const uint8_t* data, size_t dataLen, uint8_t outTag[kTagLen]) {
    if (!key || key[0] == '\0') {
        memset(outTag, 0, kTagLen);
        return;
    }
    uint8_t full[32];
    const mbedtls_md_info_t* info = mbedtls_md_info_from_type(MBEDTLS_MD_SHA256);
    mbedtls_md_hmac(info, (const unsigned char*)key, strlen(key), data, dataLen, full);
    memcpy(outTag, full, kTagLen);
}

inline size_t buildPacket(uint8_t* out, MsgType type, uint16_t seq, const void* payload, uint16_t len, const char* key) {
    if (len > kMaxPayload) len = kMaxPayload;
    Header h;
    h.magic[0] = kMagic0;
    h.magic[1] = kMagic1;
    h.ver  = kVersion;
    h.type = (uint8_t)type;
    h.seq  = seq;
    h.len  = len;
    memcpy(out, &h, kHeaderLen);
    if (len > 0 && payload) memcpy(out + kHeaderLen, payload, len);
    computeTag(key, out, kHeaderLen + len, out + kHeaderLen + len);
    return kHeaderLen + len + kTagLen;
}

inline bool parsePacket(const uint8_t* buf, size_t bufLen, Header& h, const uint8_t*& payload, const char* key) {
    if (bufLen < kHeaderLen + kTagLen) return false;
    memcpy(&h, buf, kHeaderLen);
    if (h.magic[0] != kMagic0 || h.magic[1] != kMagic1 || h.ver != kVersion) return false;
    if (h.len > kMaxPayload || bufLen != kHeaderLen + h.len + kTagLen) return false;
    uint8_t expected[kTagLen];
    computeTag(key, buf, kHeaderLen + h.len, expected);
    uint8_t diff = 0;
    const uint8_t* got = buf + kHeaderLen + h.len;
    for (size_t i = 0; i < kTagLen; i++) diff |= (uint8_t)(expected[i] ^ got[i]);
    if (diff != 0) return false;
    payload = buf + kHeaderLen;
    return true;
}

}  // namespace satproto
