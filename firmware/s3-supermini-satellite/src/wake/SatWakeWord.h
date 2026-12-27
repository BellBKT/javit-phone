/**
 * @file SatWakeWord.h
 * @brief โมดูลตรวจจับคำปลุกออฟไลน์ด้วย ESP-SR (WakeNet9) สำหรับบอร์ดลูก ESP32-S3 Super Mini
 */
#pragma once

#include <Arduino.h>
#include <freertos/FreeRTOS.h>
#include <freertos/semphr.h>
#include <freertos/stream_buffer.h>
#include <freertos/task.h>

struct esp_afe_sr_data_t;

class SatWakeWord {
public:
    bool begin(const char* modelName, float threshold = 0.55f);
    bool select(const char* modelName);
    bool setThreshold(float threshold);

    void feed(const int16_t* mic16k, size_t samples);
    void reset();
    bool takeDetection();

    bool ready() const { return _afe != nullptr; }
    const char* model() const { return _model; }
    float threshold() const { return _threshold; }
    uint32_t detections() const { return _detections; }

    static const char* keyToModel(const char* key);
    static const char* modelToLabel(const char* model);

private:
    static void feedTaskEntry(void* arg);
    static void fetchTaskEntry(void* arg);
    void feedLoop();
    void fetchLoop();
    esp_afe_sr_data_t* createAfe(const char* modelName);
    bool hasModel(const char* modelName) const;

    esp_afe_sr_data_t* _afe = nullptr;
    const void* _iface = nullptr;
    void* _models = nullptr;
    SemaphoreHandle_t _feedLock = nullptr;
    SemaphoreHandle_t _fetchLock = nullptr;
    StreamBufferHandle_t _queue = nullptr;
    StaticStreamBuffer_t _queueCtl{};
    int16_t* _frame = nullptr;
    int _chunk = 0;

    char _model[32] = "";
    float _threshold = 0.55f;
    volatile bool _threshDirty = false;
    volatile bool _flush = false;
    volatile bool _detected = false;
    volatile uint32_t _detections = 0;
    uint32_t _lastDetectMs = 0;
};
