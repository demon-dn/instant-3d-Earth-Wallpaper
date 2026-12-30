package com.ecosystem.earthwallpaper.gl

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudShaderContractTest {

    private fun resolveShadersDir(): File {
        val candidates = listOf(
            File("src/main/assets/shaders"),
            File("app/src/main/assets/shaders"),
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Shaders directory not found (cwd=${File(".").absolutePath})")
    }

    private fun readShader(name: String): String =
        File(resolveShadersDir(), name).readText(Charsets.UTF_8).replace("\r\n", "\n")

    private fun stripGlslComments(source: String): String {
        val withoutBlock = source.replace(Regex("""/\*[\s\S]*?\*/"""), "")
        return withoutBlock.lines().joinToString("\n") { line ->
            val idx = line.indexOf("//")
            if (idx >= 0) line.substring(0, idx) else line
        }
    }

    private fun extractGlslFunction(source: String, signaturePrefix: String): String {
        val start = source.indexOf(signaturePrefix)
        assertTrue("Missing GLSL function `$signaturePrefix`", start >= 0)
        val openBrace = source.indexOf('{', start)
        assertTrue("Missing opening brace for `$signaturePrefix`", openBrace >= 0)
        var depth = 0
        for (i in openBrace until source.length) {
            when (source[i]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) {
                        return source.substring(start, i + 1).trim()
                    }
                }
            }
        }
        error("Unclosed GLSL function `$signaturePrefix`")
    }

    @Test
    fun shaderAssetDirectoryContainsStrictly38Glsles300Shaders() {
        val files = resolveShadersDir().listFiles()?.filter { it.isFile }?.sortedBy { it.name }.orEmpty()
        val names = files.map { it.name }
        assertEquals(
            "Expected strictly 38 shader files, found: $names",
            38,
            files.size,
        )
        assertTrue("Missing lightning_flash.vert", names.contains("lightning_flash.vert"))
        assertTrue("Missing lightning_flash.frag", names.contains("lightning_flash.frag"))
        for (file in files) {
            val firstLine = file.readText(Charsets.UTF_8)
                .removePrefix("\uFEFF")
                .lineSequence()
                .firstOrNull()
                ?.trim()
            assertEquals("First line of ${file.name} must be #version 300 es", "#version 300 es", firstLine)
        }
    }

    @Test
    fun rev29122CloudAndLightningUniformsAreDeclaredInMatchingShaders() {
        val sat = stripGlslComments(readShader("clouds_satellite.frag"))
        val proc = stripGlslComments(readShader("clouds_procedural.frag"))
        val earth = stripGlslComments(readShader("earth.frag"))
        val flashVert = stripGlslComments(readShader("lightning_flash.vert"))
        val flashFrag = stripGlslComments(readShader("lightning_flash.frag"))

        fun assertUniform(shaderName: String, code: String, glslType: String, name: String) {
            val pattern = Regex("""\buniform\s+$glslType\s+$name\s*;""")
            assertTrue("$shaderName must declare `uniform $glslType $name;`", pattern.containsMatchIn(code))
        }

        fun assertArrayUniform(shaderName: String, code: String, glslType: String, name: String, length: Int) {
            val pattern = Regex("""\buniform\s+$glslType\s+$name\s*\[\s*$length\s*\]\s*;""")
            assertTrue(
                "$shaderName must declare `uniform $glslType $name[$length];`",
                pattern.containsMatchIn(code),
            )
        }

        // clouds_satellite.frag
        assertUniform("clouds_satellite.frag", sat, "int", EarthCloudUniforms.U_CLOUD_DYNAMICS_ENABLED)
        assertUniform("clouds_satellite.frag", sat, "int", EarthCloudUniforms.U_CLOUD_STORMS_ENABLED)
        assertUniform("clouds_satellite.frag", sat, "float", EarthCloudUniforms.U_CLOUD_FLOW_PHASE)
        assertUniform("clouds_satellite.frag", sat, "int", EarthCloudUniforms.U_LIGHTNING_COUNT)
        assertArrayUniform("clouds_satellite.frag", sat, "vec4", EarthCloudUniforms.U_LIGHTNING_POS_RADIUS, MAX_LIGHTNING_LIGHTS)
        assertArrayUniform("clouds_satellite.frag", sat, "vec4", EarthCloudUniforms.U_LIGHTNING_INTENSITY, MAX_LIGHTNING_LIGHTS)

        // clouds_procedural.frag
        assertUniform("clouds_procedural.frag", proc, "int", EarthCloudUniforms.U_CLOUD_DYNAMICS_ENABLED)
        assertUniform("clouds_procedural.frag", proc, "int", EarthCloudUniforms.U_CLOUD_STORMS_ENABLED)
        assertUniform("clouds_procedural.frag", proc, "int", EarthCloudUniforms.U_LIGHTNING_COUNT)
        assertArrayUniform("clouds_procedural.frag", proc, "vec4", EarthCloudUniforms.U_LIGHTNING_POS_RADIUS, MAX_LIGHTNING_LIGHTS)
        assertArrayUniform("clouds_procedural.frag", proc, "vec4", EarthCloudUniforms.U_LIGHTNING_INTENSITY, MAX_LIGHTNING_LIGHTS)

        // earth.frag
        assertUniform("earth.frag", earth, "int", EarthCloudUniforms.U_CLOUD_SHADER_MODE)
        assertUniform("earth.frag", earth, "float", EarthCloudUniforms.U_CLOUD_COVERAGE)
        assertUniform("earth.frag", earth, "float", EarthCloudUniforms.U_CLOUD_MORPH_TIME)
        assertUniform("earth.frag", earth, "int", EarthCloudUniforms.U_CLOUD_OCTAVES)
        assertUniform("earth.frag", earth, "sampler2D", EarthCloudUniforms.U_SAT_CLOUD_PREV_TEX)
        assertUniform("earth.frag", earth, "sampler2D", EarthCloudUniforms.U_SAT_CLOUD_CURR_TEX)
        assertUniform("earth.frag", earth, "float", EarthCloudUniforms.U_CLOUD_CROSSFADE_ALPHA)
        assertUniform("earth.frag", earth, "int", EarthCloudUniforms.U_CLOUD_SHADOW_ENABLED)
        assertUniform("earth.frag", earth, "float", EarthCloudUniforms.U_CLOUD_DRIFT_RAD)
        assertUniform("earth.frag", earth, "int", EarthCloudUniforms.U_CLOUD_DYNAMICS_ENABLED)
        assertUniform("earth.frag", earth, "float", EarthCloudUniforms.U_CLOUD_FLOW_PHASE)
        assertUniform("earth.frag", earth, "int", EarthCloudUniforms.U_LIGHTNING_COUNT)
        assertArrayUniform("earth.frag", earth, "vec4", EarthCloudUniforms.U_LIGHTNING_POS_RADIUS, MAX_LIGHTNING_LIGHTS)
        assertArrayUniform("earth.frag", earth, "vec4", EarthCloudUniforms.U_LIGHTNING_INTENSITY, MAX_LIGHTNING_LIGHTS)
        assertFalse(
            "earth.frag must not declare uCloudStormsEnabled (Earth surface uses lightning only)",
            earth.contains(EarthCloudUniforms.U_CLOUD_STORMS_ENABLED),
        )

        // Legacy grid-lightning uniforms removed across all three fragment shaders
        val legacyUniforms = listOf(
            "uCloudLightningEnabled",
            "uLightningFreq",
            "uLightningAmount",
            "uStormTimeSec",
        )
        for ((name, code) in listOf(
            "clouds_satellite.frag" to sat,
            "clouds_procedural.frag" to proc,
            "earth.frag" to earth,
        )) {
            for (legacy in legacyUniforms) {
                assertFalse("$name must not retain legacy uniform $legacy", code.contains(legacy))
            }
        }

        // lightning_flash.vert
        assertTrue(
            "lightning_flash.vert must declare `layout(location = 0) in vec2 aQuadCorner;`",
            Regex("""layout\s*\(\s*location\s*=\s*0\s*\)\s*in\s+vec2\s+aQuadCorner\s*;""")
                .containsMatchIn(flashVert),
        )
        assertUniform("lightning_flash.vert", flashVert, "mat4", "uViewProjMatrix")
        assertUniform("lightning_flash.vert", flashVert, "vec3", "uWorldPos")
        assertUniform("lightning_flash.vert", flashVert, "vec3", "uCameraPos")
        assertUniform("lightning_flash.vert", flashVert, "float", "uHalfSizeWorld")

        // lightning_flash.frag
        assertUniform("lightning_flash.frag", flashFrag, "float", "uTime")
        assertUniform("lightning_flash.frag", flashFrag, "float", "uStrokePhase")
        assertUniform("lightning_flash.frag", flashFrag, "float", "uIntensity")
        assertUniform("lightning_flash.frag", flashFrag, "float", "uSeed")
        assertUniform("lightning_flash.frag", flashFrag, "float", "uAspect")
        assertUniform("lightning_flash.frag", flashFrag, "float", "uAngleRad")
        assertUniform("lightning_flash.frag", flashFrag, "float", "uBranching")
        assertUniform("lightning_flash.frag", flashFrag, "float", "uNightLimbMask")
    }

    @Test
    fun sharedGlslBlocksRemainByteIdenticalAcrossCloudAndEarthShaders() {
        val sat = readShader("clouds_satellite.frag")
        val proc = readShader("clouds_procedural.frag")
        val earth = readShader("earth.frag")

        // Shared discrete lightning glow across all 3 fragment shaders
        val earthGlow = extractGlslFunction(earth, "float discreteLightningGlow(")
        assertEquals(
            "discreteLightningGlow mismatch: clouds_satellite vs earth",
            earthGlow,
            extractGlslFunction(sat, "float discreteLightningGlow("),
        )
        assertEquals(
            "discreteLightningGlow mismatch: clouds_procedural vs earth",
            earthGlow,
            extractGlslFunction(proc, "float discreteLightningGlow("),
        )

        val openParen = earthGlow.indexOf('(')
        val closeParen = earthGlow.indexOf(')', openParen + 1)
        val params = earthGlow.substring(openParen + 1, closeParen)
            .split(',')
            .map { it.trim() }
        assertEquals(
            "Expected 2-arg discreteLightningGlow signature",
            listOf("vec3 worldDir", "int useCloudChannel"),
            params,
        )
        assertFalse("discreteLightningGlow must not call sin()", earthGlow.contains("sin("))
        assertFalse("discreteLightningGlow must not call acos()", earthGlow.contains("acos("))
        assertFalse("discreteLightningGlow must not call normalize()", earthGlow.contains("normalize("))

        // Legacy per-pixel grid lightning must be completely gone from all 3 fragment shaders
        for ((name, src) in listOf(
            "clouds_satellite.frag" to sat,
            "clouds_procedural.frag" to proc,
            "earth.frag" to earth,
        )) {
            assertFalse("$name must not retain orbitalLightningFlash", src.contains("orbitalLightningFlash"))
            assertFalse("$name must not retain STORM_BASIS", src.contains("STORM_BASIS"))
            assertFalse("$name must not retain CELL_SCALE = 11.5", src.contains("CELL_SCALE = 11.5"))
        }

        // Shared between clouds_satellite.frag and earth.frag
        for (sig in listOf(
            "vec2 satelliteCloudUv(vec2 uv, float driftRad)",
            "float satelliteDensity(float rawCloud, float coverage)",
            "vec3 uvToSphereDir(vec2 uv)",
            "vec2 planetaryWindField(vec2 uv)",
            "float sampleSatelliteAdvectedRaw(vec2 baseUv)",
        )) {
            assertEquals(
                "$sig mismatch: clouds_satellite vs earth",
                extractGlslFunction(earth, sig),
                extractGlslFunction(sat, sig),
            )
        }

        // Shared between clouds_procedural.frag and earth.frag
        for (sig in listOf(
            "uvec3 pcg3d(uvec3 v)",
            "vec3 hash33(ivec3 p)",
            "float gradNoise3(vec3 p)",
            "float fbm3(vec3 p, int octaves)",
            "vec3 cloudDriftRotate(vec3 dir, float driftRad)",
            "vec3 cloudWarp(vec3 p, float morphTime, int warpOct)",
            "float cloudField(vec3 p, vec3 q, int octaves)",
            "float coverageDensity(float field, float coverage)",
            "vec3 applyProceduralSwirl(vec3 p, float morphTime)",
        )) {
            assertEquals(
                "$sig mismatch: clouds_procedural vs earth",
                extractGlslFunction(earth, sig),
                extractGlslFunction(proc, sig),
            )
        }
    }

    @Test
    fun modifiedCloudEarthAndLightningShadersContainNoSinHashesOrUnguardedTranscendentals() {
        val targetShaders = listOf(
            "clouds_satellite.frag",
            "clouds_procedural.frag",
            "earth.frag",
            "lightning_flash.vert",
            "lightning_flash.frag",
        )
        val rawNormalizeRegex = Regex("""(?<![A-Za-z0-9_])normalize\s*\(""")
        val acosCallRegex = Regex("""(?<![A-Za-z0-9_])acos\s*\(([^)]*)\)""")
        val literalSmoothstepRegex = Regex(
            """smoothstep\s*\(\s*(-?\d+\.\d+)\s*,\s*(-?\d+\.\d+)\s*,""",
        )

        for (name in targetShaders) {
            val code = stripGlslComments(readShader(name))
            assertFalse("$name must not use fract(sin( hash", code.contains("fract(sin("))
            assertFalse("$name must use safeNormalize instead of raw normalize()", rawNormalizeRegex.containsMatchIn(code))
            assertFalse("$name must not retain legacy Cartesian grid cloudDir * 22.0", code.contains("cloudDir * 22.0"))

            for (match in acosCallRegex.findAll(code)) {
                val arg = match.groupValues[1]
                assertTrue("$name has unguarded acos($arg)", arg.contains("clamp("))
            }

            for (match in literalSmoothstepRegex.findAll(code)) {
                val edge0 = match.groupValues[1].toDouble()
                val edge1 = match.groupValues[2].toDouble()
                assertTrue(
                    "$name has inverted smoothstep($edge0, $edge1, ...) (undefined in GLSL ES 300 es)",
                    edge0 < edge1,
                )
            }
        }
    }
}
