package com.javit.companion

import com.javit.companion.storage.AtomicFileStore
import com.javit.companion.ui.avatar3d.AvatarAnimState
import com.javit.companion.ui.avatar3d.AvatarAutoFit
import com.javit.companion.ui.avatar3d.AvatarTuning
import com.javit.companion.ui.avatar3d.BkAvatarCatalog
import com.javit.companion.ui.avatar3d.ProceduralPose
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import kotlin.math.abs

class Avatar3dProTest {

    @Test fun autoFitNormalizesTinyAndGiantGlbsToHeroStageSize() {
        val defaultTuning = AvatarTuning()

        // 1. Small meter-scale model (Arcee Prime: 0.79 x 1.90 x 0.43)
        val arcee = AvatarAutoFit.computeBasis(
            center = floatArrayOf(0f, 0f, 0f),
            halfExtent = floatArrayOf(0.395f, 0.95f, 0.215f),
            isMixamoBk = false,
            tuning = defaultTuning
        )
        val arceeWorldHeight = 1.90f * arcee.scale
        assertTrue("Arcee should fit hero height ~2.65, got $arceeWorldHeight", arceeWorldHeight in 2.2f..3.0f)

        // 2. Giant millimeter-scale model (Love Death Robot: 683 x 1486 x 725, minY=0.15..1486.69)
        val ldr = AvatarAutoFit.computeBasis(
            center = floatArrayOf(0f, 743.4f, 0f),
            halfExtent = floatArrayOf(341.7f, 743.27f, 362.85f),
            isMixamoBk = false,
            tuning = defaultTuning
        )
        val ldrWorldHeight = 1486.54f * ldr.scale
        assertTrue("Love Death Robot should fit hero height ~2.65, got $ldrWorldHeight", ldrWorldHeight in 2.2f..3.0f)

        // 3. Rotating 180 degrees around model's off-origin pivot keeps rendered center pinned at stageX=0, stageY=-0.06, stageZ=-3.72
        val rotatedLdr = ldr.copy(baseYawDeg = 180f)
        val m = AvatarAutoFit.composeModelMatrix(rotatedLdr, ProceduralPose())
        // Apply M to pivot point (0, 743.4, 0, 1)
        val px = m[0] * rotatedLdr.pivotX + m[4] * rotatedLdr.pivotY + m[8] * rotatedLdr.pivotZ + m[12]
        val py = m[1] * rotatedLdr.pivotX + m[5] * rotatedLdr.pivotY + m[9] * rotatedLdr.pivotZ + m[13]
        val pz = m[2] * rotatedLdr.pivotX + m[6] * rotatedLdr.pivotY + m[10] * rotatedLdr.pivotZ + m[14]
        assertEquals(0f, px, 1e-3f)
        assertEquals(-0.06f, py, 1e-3f)
        assertEquals(-3.72f, pz, 1e-3f)
    }

    @Test fun proceduralPoseReactsToAllNineStatesAndVoiceRms() {
        val idle = AvatarAutoFit.computeProceduralPose(AvatarAnimState.IDLE, 1.0f, 0f)
        val speakQuiet = AvatarAutoFit.computeProceduralPose(AvatarAnimState.SPEAKING, 0.35f, 0.05f)
        val speakLoud = AvatarAutoFit.computeProceduralPose(AvatarAnimState.SPEAKING, 0.35f, 0.95f)
        assertTrue(speakLoud.scalePulse > speakQuiet.scalePulse)
        assertTrue(abs(idle.yawDeg) > 0.1f)

        AvatarAnimState.entries.forEach { st ->
            val p = AvatarAutoFit.computeProceduralPose(st, 0.7f, 0.6f)
            assertTrue(p.scalePulse in 0.9f..1.2f)
        }
        assertTrue(AvatarAnimState.entries.any { it == AvatarAnimState.WAVING })
    }

    @Test fun avatarCatalogImportsExternalAndPersistsPerAvatarTuning() {
        val dir = Files.createTempDirectory("bk-av").toFile()
        try {
            val internalDir = File(dir, "internal")
            val externalDir = File(dir, "external").apply { mkdirs() }
            val fakeGlb = ByteArray(128).apply {
                this[0] = 'g'.code.toByte()
                this[1] = 'l'.code.toByte()
                this[2] = 'T'.code.toByte()
                this[3] = 'F'.code.toByte()
            }
            // Simulate ADB-pushed Mixamo animated GLB in external folder
            File(externalDir, "iron_man_hulkbuster_animated.glb").writeBytes(fakeGlb)

            val store = AtomicFileStore(File(dir, "avatar_catalog.json"))
            val cat = BkAvatarCatalog(internalDir, externalDir, null, store)

            // 1 built-in (BK) + 1 external Hulkbuster
            assertEquals(2, cat.avatars.value.size)
            val hulk = cat.avatars.value.first { it.displayName == "Iron Man Hulkbuster" }
            assertTrue(hulk.subtitle.contains("7 ท่า"))
            cat.select(hulk.id)
            cat.updateTuning(hulk.id) { it.copy(scaleMultiplier = 1.25f, yawDeg = 180f, yOffset = -0.15f) }

            // Import another valid GLB via stream
            val imported = cat.importGlb("gundam_unicorn_animated.glb", ByteArrayInputStream(fakeGlb))
            assertEquals("Gundam Unicorn", imported.displayName)
            assertEquals(3, cat.avatars.value.size)

            // Reject non-GLB file
            assertThrows(IllegalArgumentException::class.java) {
                cat.importGlb("not_a_model.glb", ByteArrayInputStream("NOT_A_GLB_FILE_PAYLOAD_".repeat(5).toByteArray()))
            }

            // Reload from disk preserves selected avatar & Hulkbuster tuning
            val reloaded = BkAvatarCatalog(internalDir, externalDir, null, store)
            assertEquals(imported.id, reloaded.selectedId.value)
            reloaded.select(hulk.id)
            assertEquals(1.25f, reloaded.selectedTuning.value.scaleMultiplier, 0.001f)
            assertEquals(180f, reloaded.selectedTuning.value.yawDeg, 0.001f)
        } finally {
            dir.deleteRecursively()
        }
    }
}
