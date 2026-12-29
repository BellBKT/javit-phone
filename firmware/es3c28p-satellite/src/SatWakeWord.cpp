/**
 * @file SatWakeWord.cpp
 * @brief ESP-SR AFE ("M", low-cost, PSRAM) + WakeNet9 สำหรับบอร์ดลูก
 */
#include "SatWakeWord.h"

#include <esp_heap_caps.h>
#include <string.h>

#include "esp_afe_config.h"
#include "esp_afe_sr_iface.h"
#include "esp_afe_sr_models.h"
#include "esp_wn_iface.h"
#include "esp_wn_models.h"
#include "model_path.h"

namespace {
constexpr size_t   kQueueBytes    = 16 * 1024;  // ~0.5 วิ @ 16kHz 16-bit ใน PSRAM
constexpr uint32_t kRefractoryMs  = 2000;
const esp_afe_sr_iface_t* iface(const void* p) { return static_cast<const esp_afe_sr_iface_t*>(p); }
srmodel_list_t* modelList(void* p) { return static_cast<srmodel_list_t*>(p); }
}  // namespace

const char* SatWakeWord::keyToModel(const char* key) {
    if (!key || !key[0]) return "wn9_hiesp";
    if (!strcasecmp(key, "hiesp") || !strcasecmp(key, "wn9_hiesp")) return "wn9_hiesp";
    if (!strcasecmp(key, "jarvis") || !strcasecmp(key, "wn9_jarvis_tts")) return "wn9_jarvis_tts";
    if (!strcasecmp(key, "alexa") || !strcasecmp(key, "wn9_alexa")) return "wn9_alexa";
    return key;
}

const char* SatWakeWord::modelToLabel(const char* model) {
    if (!model) return "-";
    if (!strcmp(model, "wn9_hiesp")) return "Hi ESP";
    if (!strcmp(model, "wn9_jarvis_tts")) return "Jarvis";
    if (!strcmp(model, "wn9_alexa")) return "Alexa";
    return model;
}

bool SatWakeWord::hasModel(const char* modelName) const {
    srmodel_list_t* m = modelList(_models);
    if (!m || !modelName) return false;
    for (int i = 0; i < m->num; i++) {
        if (m->model_name[i] && !strcmp(m->model_name[i], modelName)) return true;
    }
    return false;
}

esp_afe_sr_data_t* SatWakeWord::createAfe(const char* modelName) {
    srmodel_list_t* models = modelList(_models);
    afe_config_t* cfg = afe_config_init("M", models, AFE_TYPE_SR, AFE_MODE_LOW_COST);
    if (!cfg) return nullptr;
    cfg->wakenet_init = true;
    cfg->wakenet_model_name = const_cast<char*>(modelName);
    cfg->wakenet_model_name_2 = nullptr;
    cfg->aec_init = false;
    cfg->se_init = false;
    cfg->ns_init = false;
    cfg->vad_init = false;
    cfg->agc_init = false;
    cfg->memory_alloc_mode = AFE_MEMORY_ALLOC_MORE_PSRAM;
    cfg->afe_perferred_core = 1;
    cfg->afe_perferred_priority = 3;
    cfg = afe_config_check(cfg);
    const esp_afe_sr_iface_t* h = esp_afe_handle_from_config(cfg);
    esp_afe_sr_data_t* afe = h ? h->create_from_config(cfg) : nullptr;
    afe_config_free(cfg);
    if (afe) _iface = h;
    return afe;
}

bool SatWakeWord::begin(const char* prefer, float threshold) {
    if (_afe) return true;
    _threshold = threshold;
    srmodel_list_t* models = esp_srmodel_init("model");
    if (!models || models->num <= 0) {
        Serial.println("[Wake] ไม่พบ partition 'model' (ใช้ได้เฉพาะปุ่มกด)");
        return false;
    }
    _models = models;
    const char* want = keyToModel(prefer);
    const char* name = hasModel(want) ? want : esp_srmodel_filter(models, ESP_WN_PREFIX, nullptr);
    if (!name) {
        Serial.println("[Wake] ไม่พบโมเดล WakeNet ใน partition 'model'");
        return false;
    }

    esp_afe_sr_data_t* afe = createAfe(name);
    if (!afe) {
        Serial.println("[Wake] สร้าง AFE ไม่สำเร็จ (RAM ไม่พอ?)");
        return false;
    }

    const esp_afe_sr_iface_t* h = iface(_iface);
    _chunk = h->get_feed_chunksize(afe);
    const uint32_t caps = MALLOC_CAP_SPIRAM | MALLOC_CAP_8BIT;
    _frame = (int16_t*)heap_caps_malloc((size_t)_chunk * sizeof(int16_t), caps);
    uint8_t* qmem = (uint8_t*)heap_caps_malloc(kQueueBytes + 1, caps);
    if (qmem && _frame) {
        _queue = xStreamBufferCreateStatic(kQueueBytes, (size_t)_chunk * sizeof(int16_t), qmem, &_queueCtl);
    }
    _feedLock = xSemaphoreCreateMutex();
    _fetchLock = xSemaphoreCreateMutex();
    if (!_frame || !_queue || !_feedLock || !_fetchLock) {
        Serial.println("[Wake] จองบัฟเฟอร์ไม่สำเร็จ");
        h->destroy(afe);
        return false;
    }

    strncpy(_model, name, sizeof(_model) - 1);
    _model[sizeof(_model) - 1] = '\0';
    _afe = afe;
    _threshDirty = true;

    xTaskCreatePinnedToCore(feedTaskEntry,  "wake_feed",  4096, this, 3, nullptr, 1);
    xTaskCreatePinnedToCore(fetchTaskEntry, "wake_fetch", 6144, this, 3, nullptr, 1);

    Serial.printf("[Wake] พร้อมใช้งาน: \"%s\" (%s), threshold=%.2f, chunk=%d\n",
                  modelToLabel(_model), _model, _threshold, _chunk);
    return true;
}

bool SatWakeWord::select(const char* key) {
    if (!_afe) return false;
    const char* target = keyToModel(key);
    if (!hasModel(target)) {
        Serial.printf("[Wake] ไม่พบโมเดล %s (มี: hiesp, jarvis, alexa)\n", key);
        return false;
    }
    if (!strcmp(target, _model)) return true;

    xSemaphoreTake(_feedLock, portMAX_DELAY);
    xSemaphoreTake(_fetchLock, portMAX_DELAY);
    iface(_iface)->destroy(_afe);
    _afe = nullptr;

    esp_afe_sr_data_t* afe = createAfe(target);
    if (!afe) {
        afe = createAfe(_model);
    } else {
        strncpy(_model, target, sizeof(_model) - 1);
        _model[sizeof(_model) - 1] = '\0';
        _threshDirty = true;
    }
    _afe = afe;
    xSemaphoreGive(_fetchLock);
    xSemaphoreGive(_feedLock);

    if (_afe) {
        reset();
        Serial.printf("[Wake] เปลี่ยนคำปลุกเป็น: \"%s\" (%s)\n", modelToLabel(_model), _model);
        return true;
    }
    return false;
}

bool SatWakeWord::setThreshold(float threshold) {
    if (threshold < 0.20f) threshold = 0.20f;
    if (threshold > 0.95f) threshold = 0.95f;
    _threshold = threshold;
    _threshDirty = true;
    return true;
}

void SatWakeWord::feed(const int16_t* mic16k, size_t samples) {
    if (!_afe || !_queue || !mic16k || !samples) return;
    xStreamBufferSend(_queue, mic16k, samples * sizeof(int16_t), 0);
}

void SatWakeWord::reset() {
    _flush = true;
    _detected = false;
}

bool SatWakeWord::takeDetection() {
    if (!_detected) return false;
    _detected = false;
    return true;
}

void SatWakeWord::feedTaskEntry(void* arg) {
    static_cast<SatWakeWord*>(arg)->feedLoop();
}

void SatWakeWord::fetchTaskEntry(void* arg) {
    static_cast<SatWakeWord*>(arg)->fetchLoop();
}

void SatWakeWord::feedLoop() {
    const size_t frameBytes = (size_t)_chunk * sizeof(int16_t);
    size_t have = 0;

    while (true) {
        if (_flush) {
            xStreamBufferReset(_queue);
            have = 0;
            xSemaphoreTake(_feedLock, portMAX_DELAY);
            if (_afe) iface(_iface)->reset_buffer(_afe);
            xSemaphoreGive(_feedLock);
            _flush = false;
        }

        const size_t got = xStreamBufferReceive(
            _queue, ((uint8_t*)_frame) + have, frameBytes - have, pdMS_TO_TICKS(50));
        if (got == 0) continue;
        have += got;
        if (have < frameBytes) continue;
        have = 0;

        xSemaphoreTake(_feedLock, portMAX_DELAY);
        if (_afe) iface(_iface)->feed(_afe, _frame);
        xSemaphoreGive(_feedLock);
    }
}

void SatWakeWord::fetchLoop() {
    while (true) {
        xSemaphoreTake(_fetchLock, portMAX_DELAY);
        if (!_afe) {
            xSemaphoreGive(_fetchLock);
            vTaskDelay(pdMS_TO_TICKS(50));
            continue;
        }
        const esp_afe_sr_iface_t* h = iface(_iface);
        if (_threshDirty) {
            _threshDirty = false;
            float eff = _threshold;
            // wn9_jarvis_tts outputs lower confidence scores on natural/Thai accents than wn9_hiesp;
            // apply -0.18 auto-calibration so "Jarvis" wakes effortlessly at standard 0.45-0.55 settings!
            if (!strcmp(_model, "wn9_jarvis_tts")) {
                eff -= 0.18f;
                if (eff < 0.15f) eff = 0.15f;
            }
            h->set_wakenet_threshold(_afe, 1, eff);
            Serial.printf("[Wake] threshold=%.2f (effective=%.2f for %s)\n", _threshold, eff, _model);
        }
        afe_fetch_result_t* res = h->fetch_with_delay(_afe, pdMS_TO_TICKS(100));
        xSemaphoreGive(_fetchLock);
        vTaskDelay(pdMS_TO_TICKS(5)); // yield cleanly so other tasks never starve on _fetchLock

        if (res && res->wakeup_state == WAKENET_DETECTED) {
            const uint32_t now = millis();
            if (now - _lastDetectMs >= kRefractoryMs) {
                _lastDetectMs = now;
                _detections = _detections + 1;
                _detected = true;
            }
        }
    }
}
