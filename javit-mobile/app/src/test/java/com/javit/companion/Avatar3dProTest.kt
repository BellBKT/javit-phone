package com.javit.companion

import com.javit.companion.core.camera.MotionDiffDetector
import com.javit.companion.storage.AtomicFileStore
import com.javit.companion.ui.avatar3d.AvatarAnimState
import com.javit.companion.ui.avatar3d.AvatarAutoFit
import com.javit.companion.ui.avatar3d.AvatarLivingMotionEngine
import com.javit.companion.ui.avatar3d.AvatarTuning
import com.javit.companion.ui.avatar3d.BkAvatarCatalog
import com.javit.companion.ui.avatar3d.BkAvatarEntry
import com.javit.companion.ui.avatar3d.BkGodotBridge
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
        assertTrue("Arcee should fit hero height ~3.22, got $arceeWorldHeight", arceeWorldHeight in 2.8f..3.5f)

        // 2. Giant millimeter-scale model (Love Death Robot: 683 x 1486 x 725, minY=0.15..1486.69)
        val ldr = AvatarAutoFit.computeBasis(
            center = floatArrayOf(0f, 743.4f, 0f),
            halfExtent = floatArrayOf(341.7f, 743.27f, 362.85f),
            isMixamoBk = false,
            tuning = defaultTuning
        )
        val ldrWorldHeight = 1486.54f * ldr.scale
        assertTrue("Love Death Robot should fit hero height ~3.22, got $ldrWorldHeight", ldrWorldHeight in 2.8f..3.5f)

        // 3. Rotating 180 degrees around model's off-origin pivot keeps rendered center pinned at stageX=0, stageY=+0.06, stageZ=-3.72
        val rotatedLdr = ldr.copy(baseYawDeg = 180f)
        val m = AvatarAutoFit.composeModelMatrix(rotatedLdr, ProceduralPose())
        // Apply M to pivot point (0, 743.4, 0, 1)
        val px = m[0] * rotatedLdr.pivotX + m[4] * rotatedLdr.pivotY + m[8] * rotatedLdr.pivotZ + m[12]
        val py = m[1] * rotatedLdr.pivotX + m[5] * rotatedLdr.pivotY + m[9] * rotatedLdr.pivotZ + m[13]
        val pz = m[2] * rotatedLdr.pivotX + m[6] * rotatedLdr.pivotY + m[10] * rotatedLdr.pivotZ + m[14]
        assertEquals(0f, px, 1e-3f)
        assertEquals(0.06f, py, 1e-3f)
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

    @Test fun livingMotionEngineDiscoversMixamoBonesTracksTouchLookAtAndPreservesTranslation() {
        // 1. Bone discovery finds Mixamo Head/Neck/Spine2 and ignores HeadTop_End
        val rig = AvatarLivingMotionEngine.discoverBoneRig(
            listOf(
                10 to "Armature",
                11 to "mixamorig:HeadTop_End",
                12 to "mixamorig:Head",
                13 to "mixamorig:Neck",
                14 to "mixamorig:Spine",
                15 to "mixamorig:Spine1",
                16 to "mixamorig:Spine2"
            )
        )
        assertEquals(12, rig.headEntity)
        assertEquals(13, rig.neckEntity)
        assertEquals(16, rig.upperSpineEntity)
        assertTrue(rig.hasHeadRig)

        // 2. Local bone rotation post-multiply preserves translation untouched (joints never detach!)
        val localMat = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            0.12f, 1.45f, -0.04f, 1f
        )
        val rotated = AvatarLivingMotionEngine.postMultiplyLocalRotation(localMat, 10f, 20f, -5f)
        assertEquals(0.12f, rotated[12], 1e-5f)
        assertEquals(1.45f, rotated[13], 1e-5f)
        assertEquals(-0.04f, rotated[14], 1e-5f)
        assertTrue(abs(rotated[0] - 1f) > 0.01f)

        // 3. Touch Look-At turns head+neck toward right side smoothly and respects anatomical 65/35 split
        val engine = AvatarLivingMotionEngine()
        engine.onTouchLookAt(normX = 0.9f, normY = -0.5f, holdSec = 2.0f)
        var frame = engine.step(0.016f, AvatarAnimState.IDLE, 0f)
        repeat(45) {
            frame = engine.step(0.016f, AvatarAnimState.IDLE, 0f)
        }
        assertTrue("Head should turn right on right-side touch, got ${frame.head.yawDeg}", frame.head.yawDeg > 8f)
        assertTrue("Neck should follow head in same direction", frame.neck.yawDeg > 4f)
        assertTrue("Head should carry more yaw than neck", frame.head.yawDeg > frame.neck.yawDeg)

        // 4. SPEAKING with loud voice RMS boosts rim lighting & stage dolly-in vs IDLE
        val idleFrame = engine.step(0.016f, AvatarAnimState.IDLE, 0f)
        var speakFrame = idleFrame
        repeat(60) {
            speakFrame = engine.step(0.016f, AvatarAnimState.SPEAKING, 0.90f)
        }
        assertTrue("Stage should dolly closer while speaking", speakFrame.stagePose.dz > 0.12f)
        assertTrue("Rim lighting should brighten on voice RMS", speakFrame.lighting.rimIntensity > 180_000f)
        assertTrue("Jaw pitch should respond to voice RMS", speakFrame.jawPitchDeg > 10f)
    }

    @Test fun godotBridgeResolvesBuiltInAndExternalGlbPathsSafely() {
        val builtIn = BkAvatarCatalog.BUILT_IN.first()
        assertEquals("res://models/bk_avatar.glb", BkGodotBridge.resolveGodotModelPath(builtIn))

        val dir = Files.createTempDirectory("bk-godot-path").toFile()
        try {
            val realGlb = File(dir, "gundam_unicorn_animated.glb").apply { writeBytes(ByteArray(128) { 1 }) }
            val extEntry = BkAvatarEntry(
                id = "file:gundam_unicorn_animated.glb",
                displayName = "Gundam Unicorn",
                subtitle = "test",
                filePath = realGlb.absolutePath
            )
            assertEquals(realGlb.absolutePath, BkGodotBridge.resolveGodotModelPath(extEntry))

            val missingEntry = extEntry.copy(filePath = File(dir, "missing.glb").absolutePath)
            assertEquals("res://models/bk_avatar.glb", BkGodotBridge.resolveGodotModelPath(missingEntry))

            // Direct Mixamo .fbx files are also resolved natively by Godot 4.4 FBXDocument
            val realFbx = File(dir, "cyber_knight.fbx").apply {
                writeBytes(("Kaydara FBX Binary  \u0000" + "0".repeat(120)).toByteArray())
            }
            val fbxEntry = BkAvatarEntry(
                id = "file:cyber_knight.fbx",
                displayName = "Cyber Knight",
                subtitle = "Mixamo FBX",
                filePath = realFbx.absolutePath
            )
            assertEquals(realFbx.absolutePath, BkGodotBridge.resolveGodotModelPath(fbxEntry))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun avatarCatalogImportsMixamoFbxAndMapsFrontCameraFaceLookAt() {
        val dir = Files.createTempDirectory("bk-fbx").toFile()
        try {
            val internalDir = File(dir, "internal")
            val store = AtomicFileStore(File(dir, "avatar_catalog.json"))
            val cat = BkAvatarCatalog(internalDir, null, null, store)

            val fakeFbx = ("Kaydara FBX Binary  \u0000" + "X".repeat(160)).toByteArray()
            val imported = cat.importGlb("optimus_prime.fbx", ByteArrayInputStream(fakeFbx))
            assertEquals("Optimus Prime", imported.displayName)
            assertTrue(imported.filePath!!.endsWith(".fbx"))
            assertTrue(imported.subtitle.contains("FBX"))

            assertThrows(IllegalArgumentException::class.java) {
                cat.importGlb("corrupt.fbx", ByteArrayInputStream("PLAIN_GARBAGE_NOT_A_MODEL_".repeat(5).toByteArray()))
            }
        } finally {
            dir.deleteRecursively()
        }

        // Front camera (270 deg sensor) centered face -> (0, 0)
        val (cx, cy) = MotionDiffDetector.mapFaceBoundsToPortraitNorm(
            faceLeft = 400, faceTop = 300, faceRight = 600, faceBottom = 500,
            sensorWidth = 1000, sensorHeight = 800, sensorOrientationDeg = 270, isFrontCamera = true
        )
        assertEquals(0f, cx, 0.01f)
        assertEquals(0f, cy, 0.01f)

        // Face near upper-right in portrait mirror view -> positive nx, negative ny
        val (rx, ry) = MotionDiffDetector.mapFaceBoundsToPortraitNorm(
            faceLeft = 750, faceTop = 100, faceRight = 950, faceBottom = 260,
            sensorWidth = 1000, sensorHeight = 800, sensorOrientationDeg = 270, isFrontCamera = true
        )
        assertTrue("Expected face right nx > 0.3, got $rx", rx > 0.3f)
        assertTrue("Expected face top ny < -0.3, got $ry", ry < -0.3f)
    }
}
