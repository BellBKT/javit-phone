package com.javit.companion

import com.javit.companion.core.log.BkTelemetryLogPolicy
import com.javit.companion.core.media.AmbientSoundKind
import com.javit.companion.core.media.BkYouTubeSearch
import com.javit.companion.core.scheduler.BkClockAlarm
import com.javit.companion.core.scheduler.BkTimerAlarmHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BkV25FeaturesTest {

    @Test
    fun youtubeSearchParsesYtInitialDataAndDeduplicates() {
        val sampleHtml = """
            <html><script>var ytInitialData = {
              "contents": {
                "twoColumnSearchResultsRenderer": {
                  "primaryContents": {
                    "sectionListRenderer": {
                      "contents": [{
                        "itemSectionRenderer": {
                          "contents": [
                            {"videoRenderer": {"videoId": "dQw4w9WgXcQ", "title": {"runs": [{"text": "Never Gonna Give You Up"}]}, "ownerText": {"runs": [{"text": "Rick Astley"}]}, "lengthText": {"simpleText": "3:33"}}},
                            {"videoRenderer": {"videoId": "dQw4w9WgXcQ", "title": {"runs": [{"text": "Duplicate"}]}}},
                            {"videoRenderer": {"videoId": "abcDEF12345", "title": {"simpleText": "เพลงไทยเพราะๆ"}, "lengthText": {"simpleText": "4:12"}}}
                          ]
                        }
                      }]
                    }
                  }
                }
              }
            };</script></html>
        """.trimIndent()

        val tracks = BkYouTubeSearch.parseSearchHtml(sampleHtml, limit = 5)
        assertEquals(2, tracks.size)
        assertEquals("dQw4w9WgXcQ", tracks[0].videoId)
        assertEquals("Never Gonna Give You Up", tracks[0].title)
        assertEquals("Rick Astley", tracks[0].channel)
        assertEquals("3:33", tracks[0].duration)
        assertEquals("https://m.youtube.com/watch?v=dQw4w9WgXcQ", tracks[0].watchUrl)
        assertEquals("abcDEF12345", tracks[1].videoId)
        assertEquals("เพลงไทยเพราะๆ", tracks[1].title)
    }

    @Test
    fun youtubeSearchRegexFallbackFindsVideoId() {
        val html = """{"something":{"videoId":"XyZ98765432"}}"""
        val tracks = BkYouTubeSearch.parseSearchHtml(html, limit = 3)
        assertEquals(1, tracks.size)
        assertEquals("XyZ98765432", tracks[0].videoId)
    }

    @Test
    fun ambientSoundKindMatchesThaiAndEnglish() {
        assertEquals(AmbientSoundKind.RAIN, AmbientSoundKind.fromQuery("เปิดเสียงฝนตก"))
        assertEquals(AmbientSoundKind.OCEAN, AmbientSoundKind.fromQuery("เสียงคลื่นทะเล"))
        assertEquals(AmbientSoundKind.BROWN, AmbientSoundKind.fromQuery("เสียงกล่อมนอน"))
        assertEquals(AmbientSoundKind.LOFI_PAD, AmbientSoundKind.fromQuery("เปิดเพลง lofi ผ่อนคลาย"))
    }

    @Test
    fun timerAlarmHelperFormatsAndRoundTrips() {
        assertEquals("09:05", BkTimerAlarmHelper.formatCountdown(545))
        assertEquals("1:01:02", BkTimerAlarmHelper.formatCountdown(3662))
        assertEquals("15 นาที", BkTimerAlarmHelper.formatDurationThai(900))

        val alarms = listOf(BkClockAlarm(id = "a1", hour = 6, minute = 30, label = "ตื่นทำงาน", daily = true))
        val encoded = BkTimerAlarmHelper.encodeAlarmsJson(alarms)
        val decoded = BkTimerAlarmHelper.parseAlarmsJson(encoded)
        assertEquals(1, decoded.size)
        assertEquals("06:30", decoded[0].timeText)
        assertEquals("ตื่นทำงาน", decoded[0].label)
        assertTrue(decoded[0].daily)

        // Overnight DND window 23:00 -> 06:00
        assertTrue(BkTimerAlarmHelper.isInDndWindow(23, true, 23, 6))
        assertTrue(BkTimerAlarmHelper.isInDndWindow(2, true, 23, 6))
        assertFalse(BkTimerAlarmHelper.isInDndWindow(6, true, 23, 6))
        assertFalse(BkTimerAlarmHelper.isInDndWindow(14, true, 23, 6))
        assertFalse(BkTimerAlarmHelper.isInDndWindow(23, false, 23, 6))

        // Bell chimePCM non-empty
        assertTrue(BkTimerAlarmHelper.synthesizeBellChime24k().size > 20_000)
    }

    @Test
    fun nightStand4FpsDoesNotTriggerFalseLowFpsWarning() {
        val policy = BkTelemetryLogPolicy()
        val events = policy.evaluate(
            nowMs = 60_000L,
            cpuPct = 25,
            gpuPct = 2,
            fps = 4,
            tempC = 25.0f,
            freeRamGb = 2.6f,
            batteryPct = 100,
            wifiConnected = true,
            godotActive = false
        )
        assertTrue(events.none { it.level == "WARN" && it.message.contains("Low FPS") })
    }
}
