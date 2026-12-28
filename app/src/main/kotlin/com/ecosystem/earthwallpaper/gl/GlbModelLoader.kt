package com.ecosystem.earthwallpaper.gl

import android.content.Context
import android.opengl.GLES30
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Immutable CPU-side representation of a low-poly space station parsed from a Binary glTF 2.0
 * (`.glb`) asset. Contains zero OpenGL handles so it survives `EGLContext` loss and can be shared
 * safely across concurrent wallpaper engines.
 *
 * Interleaved vertex layout (`10` floats = `40` bytes per vertex):
 * - `[0..2]` `aPosition` (`vec3`)
 * - `[3..5]` `aNormal` (`vec3`)
 * - `[6..9]` `aColorMat` (`vec4`: `rgb` base albedo, `a` material class tag)
 */
class CpuStationMesh(
    val interleavedVertices: FloatArray,
    val indices: ShortArray,
    val vertexCount: Int,
    val indexCount: Int,
    val boundingRadius: Float,
    val minX: Float,
    val maxX: Float,
    val minY: Float,
    val maxY: Float,
    val minZ: Float,
    val maxZ: Float,
) {
    val triangleCount: Int
        get() = indexCount / 3
}

/**
 * Per-engine OpenGL ES 3.0 mesh handle (`VAO + VBO + IBO`) backed by a cached [CpuStationMesh].
 * GPU buffers are allocated lazily only when the station enters `LOD == MESH_3D` (`>= 6.5 px`)
 * and cleanly recreated after `release(contextLost = true)`.
 */
class GlStationMesh(
    private val assetPath: String,
) {
    private var cachedCpuMesh: CpuStationMesh? = null
    private var vaoId: Int = 0
    private var vboId: Int = 0
    private var iboId: Int = 0
    private var indexCount: Int = 0

    val isUploaded: Boolean
        get() = vaoId != 0 && indexCount > 0

    fun ensureUploaded(context: Context): Boolean {
        if (isUploaded) return true

        val mesh = cachedCpuMesh
            ?: GlbModelLoader.loadCpuMeshFromAssets(context, assetPath).also { cachedCpuMesh = it }
        if (mesh.vertexCount <= 0 || mesh.indexCount <= 0) return false

        val vertexBuffer = ByteBuffer
            .allocateDirect(mesh.interleavedVertices.size * GlbModelLoader.BYTES_PER_FLOAT)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                put(mesh.interleavedVertices)
                position(0)
            }

        val indexBuffer = ByteBuffer
            .allocateDirect(mesh.indices.size * GlbModelLoader.BYTES_PER_SHORT)
            .order(ByteOrder.nativeOrder())
            .asShortBuffer()
            .apply {
                put(mesh.indices)
                position(0)
            }

        val vaos = IntArray(1)
        GLES30.glGenVertexArrays(1, vaos, 0)
        val generatedVao = vaos[0]
        if (generatedVao == 0) return false

        val buffers = IntArray(2)
        GLES30.glGenBuffers(2, buffers, 0)
        val generatedVbo = buffers[0]
        val generatedIbo = buffers[1]
        if (generatedVbo == 0 || generatedIbo == 0) {
            GLES30.glDeleteVertexArrays(1, intArrayOf(generatedVao), 0)
            if (generatedVbo != 0) GLES30.glDeleteBuffers(1, intArrayOf(generatedVbo), 0)
            if (generatedIbo != 0) GLES30.glDeleteBuffers(1, intArrayOf(generatedIbo), 0)
            return false
        }

        GLES30.glBindVertexArray(generatedVao)

        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, generatedVbo)
        GLES30.glBufferData(
            GLES30.GL_ARRAY_BUFFER,
            mesh.interleavedVertices.size * GlbModelLoader.BYTES_PER_FLOAT,
            vertexBuffer,
            GLES30.GL_STATIC_DRAW,
        )

        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, generatedIbo)
        GLES30.glBufferData(
            GLES30.GL_ELEMENT_ARRAY_BUFFER,
            mesh.indices.size * GlbModelLoader.BYTES_PER_SHORT,
            indexBuffer,
            GLES30.GL_STATIC_DRAW,
        )

        GLES30.glEnableVertexAttribArray(GlbModelLoader.ATTR_POSITION)
        GLES30.glVertexAttribPointer(
            GlbModelLoader.ATTR_POSITION,
            3,
            GLES30.GL_FLOAT,
            false,
            GlbModelLoader.STRIDE_BYTES,
            GlbModelLoader.OFFSET_POSITION_BYTES,
        )

        GLES30.glEnableVertexAttribArray(GlbModelLoader.ATTR_NORMAL)
        GLES30.glVertexAttribPointer(
            GlbModelLoader.ATTR_NORMAL,
            3,
            GLES30.GL_FLOAT,
            false,
            GlbModelLoader.STRIDE_BYTES,
            GlbModelLoader.OFFSET_NORMAL_BYTES,
        )

        GLES30.glEnableVertexAttribArray(GlbModelLoader.ATTR_COLOR_MAT)
        GLES30.glVertexAttribPointer(
            GlbModelLoader.ATTR_COLOR_MAT,
            4,
            GLES30.GL_FLOAT,
            false,
            GlbModelLoader.STRIDE_BYTES,
            GlbModelLoader.OFFSET_COLOR_MAT_BYTES,
        )

        GLES30.glBindVertexArray(0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)

        vaoId = generatedVao
        vboId = generatedVbo
        iboId = generatedIbo
        indexCount = mesh.indexCount
        return true
    }

    fun draw(context: Context) {
        if (!ensureUploaded(context)) return
        GLES30.glBindVertexArray(vaoId)
        GLES30.glDrawElements(GLES30.GL_TRIANGLES, indexCount, GLES30.GL_UNSIGNED_SHORT, 0)
        GLES30.glBindVertexArray(0)
    }

    fun release(contextLost: Boolean) {
        if (!contextLost) {
            if (vaoId != 0) {
                GLES30.glDeleteVertexArrays(1, intArrayOf(vaoId), 0)
            }
            if (vboId != 0 || iboId != 0) {
                GLES30.glDeleteBuffers(2, intArrayOf(vboId, iboId), 0)
            }
        }
        vaoId = 0
        vboId = 0
        iboId = 0
        indexCount = 0
    }
}

/**
 * Self-contained pure-Kotlin Binary glTF 2.0 (`.glb`) parser and CPU mesh cache.
 * Uses a standalone recursive-descent JSON reader so [parseGlbBytes] runs identically on Android
 * devices and in plain JVM unit tests without external JSON stubs.
 */
object GlbModelLoader {

    const val FLOATS_PER_VERTEX: Int = 10
    const val BYTES_PER_FLOAT: Int = 4
    const val BYTES_PER_SHORT: Int = 2
    const val STRIDE_BYTES: Int = FLOATS_PER_VERTEX * BYTES_PER_FLOAT

    const val ATTR_POSITION: Int = 0
    const val ATTR_NORMAL: Int = 1
    const val ATTR_COLOR_MAT: Int = 2

    const val OFFSET_POSITION_BYTES: Int = 0
    const val OFFSET_NORMAL_BYTES: Int = 3 * BYTES_PER_FLOAT
    const val OFFSET_COLOR_MAT_BYTES: Int = 6 * BYTES_PER_FLOAT

    private const val GLB_MAGIC: Int = 0x46546C67
    private const val GLB_VERSION_2: Int = 2
    private const val CHUNK_TYPE_JSON: Int = 0x4E4F534A
    private const val CHUNK_TYPE_BIN: Int = 0x004E4942

    private const val COMPONENT_UNSIGNED_BYTE: Int = 5121
    private const val COMPONENT_UNSIGNED_SHORT: Int = 5123
    private const val COMPONENT_UNSIGNED_INT: Int = 5125
    private const val COMPONENT_FLOAT: Int = 5126
    private const val PRIMITIVE_MODE_TRIANGLES: Int = 4
    private const val MAX_UNSIGNED_SHORT_VERTICES: Int = 65_535

    private val cpuMeshCache = ConcurrentHashMap<String, CpuStationMesh>(4)

    fun loadCpuMeshFromAssets(context: Context, assetPath: String): CpuStationMesh =
        cpuMeshCache.getOrPut(assetPath) {
            val bytes = context.assets.open(assetPath).use { it.readBytes() }
            parseGlbBytes(bytes)
        }

    fun parseGlbBytes(bytes: ByteArray): CpuStationMesh {
        require(bytes.size >= 20) { "GLB file too short: ${bytes.size} bytes" }
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)

        val magic = buf.getInt(0)
        require(magic == GLB_MAGIC) {
            "Invalid GLB magic: 0x${magic.toUInt().toString(16)}"
        }
        val version = buf.getInt(4)
        require(version == GLB_VERSION_2) { "Unsupported GLB version: $version" }
        val totalLength = buf.getInt(8)
        require(totalLength in 20..bytes.size) {
            "Invalid GLB totalLength=$totalLength for buffer size=${bytes.size}"
        }

        var offset = 12
        var jsonText: String? = null
        var binOffset = -1
        var binLength = 0
        var chunkIndex = 0

        while (offset < totalLength) {
            require(offset + 8 <= totalLength) { "Truncated GLB chunk header at offset $offset" }
            val chunkLen = buf.getInt(offset)
            val chunkType = buf.getInt(offset + 4)
            require(chunkLen >= 0 && offset + 8 + chunkLen <= totalLength) {
                "GLB chunk length out of bounds: len=$chunkLen at offset=$offset"
            }
            val dataStart = offset + 8
            when (chunkType) {
                CHUNK_TYPE_JSON -> {
                    require(chunkIndex == 0) { "GLB JSON chunk must be the first chunk" }
                    jsonText = String(bytes, dataStart, chunkLen, Charsets.UTF_8)
                }
                CHUNK_TYPE_BIN -> {
                    if (binOffset < 0) {
                        binOffset = dataStart
                        binLength = chunkLen
                    }
                }
            }
            offset = dataStart + chunkLen
            chunkIndex++
        }

        val rawJson = requireNotNull(jsonText) { "GLB missing JSON chunk" }
        require(binOffset >= 0 && binLength > 0) { "GLB missing BIN chunk" }

        val root = MiniJsonReader(rawJson).parseObject()
        val bufferViews = root.array("bufferViews").map { node ->
            val obj = node.asObj()
            BufferViewDef(
                byteOffset = obj.optInt("byteOffset", 0),
                byteLength = obj.reqInt("byteLength"),
                byteStride = obj.optInt("byteStride", 0),
            )
        }
        val accessors = root.array("accessors").map { node ->
            val obj = node.asObj()
            AccessorDef(
                bufferView = obj.reqInt("bufferView"),
                byteOffset = obj.optInt("byteOffset", 0),
                componentType = obj.reqInt("componentType"),
                count = obj.reqInt("count"),
                type = obj.reqString("type"),
            )
        }

        val meshes = root.array("meshes")
        require(meshes.isNotEmpty()) { "GLB contains no meshes" }
        val primitives = meshes[0].asObj().array("primitives")
        require(primitives.isNotEmpty()) { "GLB mesh[0] contains no primitives" }

        var totalVertices = 0
        var totalIndices = 0
        val parsedPrims = ArrayList<PrimAccessors>(primitives.size)

        for (primNode in primitives) {
            val prim = primNode.asObj()
            val mode = prim.optInt("mode", PRIMITIVE_MODE_TRIANGLES)
            require(mode == PRIMITIVE_MODE_TRIANGLES) { "Unsupported glTF primitive mode: $mode" }
            val attrs = prim.reqObj("attributes")
            val posAcc = accessors.getOrNull(attrs.reqInt("POSITION"))
                ?: throw IllegalArgumentException("Invalid POSITION accessor index")
            val normAcc = accessors.getOrNull(attrs.reqInt("NORMAL"))
                ?: throw IllegalArgumentException("Invalid NORMAL accessor index")
            val colIdx = attrs.optInt("COLOR_0", -1)
            val colAcc = if (colIdx >= 0) {
                accessors.getOrNull(colIdx) ?: throw IllegalArgumentException("Invalid COLOR_0 accessor index")
            } else {
                null
            }
            val idxAcc = accessors.getOrNull(prim.reqInt("indices"))
                ?: throw IllegalArgumentException("Invalid indices accessor index")

            require(posAcc.componentType == COMPONENT_FLOAT && posAcc.type == "VEC3") {
                "POSITION must be FLOAT VEC3"
            }
            require(normAcc.componentType == COMPONENT_FLOAT && normAcc.type == "VEC3") {
                "NORMAL must be FLOAT VEC3"
            }
            require(posAcc.count > 0 && posAcc.count == normAcc.count) {
                "POSITION/NORMAL count mismatch: ${posAcc.count} vs ${normAcc.count}"
            }
            if (colAcc != null) {
                require(colAcc.count == posAcc.count && (colAcc.type == "VEC4" || colAcc.type == "VEC3")) {
                    "COLOR_0 must match vertex count and be VEC3 or VEC4"
                }
            }
            require(idxAcc.type == "SCALAR" && idxAcc.count > 0 && idxAcc.count % 3 == 0) {
                "Triangle indices must be SCALAR and divisible by 3"
            }

            totalVertices += posAcc.count
            totalIndices += idxAcc.count
            parsedPrims.add(PrimAccessors(posAcc, normAcc, colAcc, idxAcc))
        }

        require(totalVertices in 1..MAX_UNSIGNED_SHORT_VERTICES) {
            "Total vertex count $totalVertices exceeds UNSIGNED_SHORT limit ($MAX_UNSIGNED_SHORT_VERTICES)"
        }

        val interleaved = FloatArray(totalVertices * FLOATS_PER_VERTEX)
        val allIndices = ShortArray(totalIndices)

        var minX = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        var minZ = Float.POSITIVE_INFINITY
        var maxZ = Float.NEGATIVE_INFINITY
        var maxR2 = 0.0f

        var baseVertex = 0
        var indexCursor = 0

        for (p in parsedPrims) {
            val vCount = p.pos.count
            val posSlice = resolveAccessorSlice(p.pos, bufferViews, binOffset, binLength, 12)
            val normSlice = resolveAccessorSlice(p.norm, bufferViews, binOffset, binLength, 12)
            val colElemBytes = p.color?.let { colorElementBytes(it) } ?: 0
            val colSlice = p.color?.let { resolveAccessorSlice(it, bufferViews, binOffset, binLength, colElemBytes) }

            for (v in 0 until vCount) {
                val pOff = posSlice.baseOffset + v * posSlice.stride
                val px = buf.getFloat(pOff)
                val py = buf.getFloat(pOff + 4)
                val pz = buf.getFloat(pOff + 8)
                require(px.isFinite() && py.isFinite() && pz.isFinite()) {
                    "Non-finite vertex position at index $v"
                }

                val nOff = normSlice.baseOffset + v * normSlice.stride
                val rawNx = buf.getFloat(nOff)
                val rawNy = buf.getFloat(nOff + 4)
                val rawNz = buf.getFloat(nOff + 8)
                require(rawNx.isFinite() && rawNy.isFinite() && rawNz.isFinite()) {
                    "Non-finite vertex normal at index $v"
                }
                val nLen = sqrt(rawNx * rawNx + rawNy * rawNy + rawNz * rawNz)
                val nx: Float
                val ny: Float
                val nz: Float
                if (nLen > 1e-6f) {
                    nx = rawNx / nLen
                    ny = rawNy / nLen
                    nz = rawNz / nLen
                } else {
                    nx = 0.0f
                    ny = 1.0f
                    nz = 0.0f
                }

                var cr = 0.918f
                var cg = 0.937f
                var cb = 0.961f
                var ca = 0.15f
                val colAcc = p.color
                if (colSlice != null && colAcc != null) {
                    val cOff = colSlice.baseOffset + v * colSlice.stride
                    val isVec4 = colAcc.type == "VEC4"
                    when (colAcc.componentType) {
                        COMPONENT_FLOAT -> {
                            cr = buf.getFloat(cOff)
                            cg = buf.getFloat(cOff + 4)
                            cb = buf.getFloat(cOff + 8)
                            ca = if (isVec4) buf.getFloat(cOff + 12) else 0.15f
                        }
                        COMPONENT_UNSIGNED_BYTE -> {
                            cr = (bytes[cOff].toInt() and 0xFF) / 255.0f
                            cg = (bytes[cOff + 1].toInt() and 0xFF) / 255.0f
                            cb = (bytes[cOff + 2].toInt() and 0xFF) / 255.0f
                            ca = if (isVec4) (bytes[cOff + 3].toInt() and 0xFF) / 255.0f else 0.15f
                        }
                        else -> throw IllegalArgumentException(
                            "Unsupported COLOR_0 componentType: ${colAcc.componentType}",
                        )
                    }
                    require(cr.isFinite() && cg.isFinite() && cb.isFinite() && ca.isFinite()) {
                        "Non-finite vertex color at index $v"
                    }
                }

                val dst = (baseVertex + v) * FLOATS_PER_VERTEX
                interleaved[dst] = px
                interleaved[dst + 1] = py
                interleaved[dst + 2] = pz
                interleaved[dst + 3] = nx
                interleaved[dst + 4] = ny
                interleaved[dst + 5] = nz
                interleaved[dst + 6] = cr.coerceIn(0.0f, 1.0f)
                interleaved[dst + 7] = cg.coerceIn(0.0f, 1.0f)
                interleaved[dst + 8] = cb.coerceIn(0.0f, 1.0f)
                interleaved[dst + 9] = ca.coerceIn(0.0f, 1.0f)

                minX = min(minX, px)
                maxX = max(maxX, px)
                minY = min(minY, py)
                maxY = max(maxY, py)
                minZ = min(minZ, pz)
                maxZ = max(maxZ, pz)
                val r2 = px * px + py * py + pz * pz
                if (r2 > maxR2) maxR2 = r2
            }

            val idxElemBytes = when (p.indices.componentType) {
                COMPONENT_UNSIGNED_BYTE -> 1
                COMPONENT_UNSIGNED_SHORT -> 2
                COMPONENT_UNSIGNED_INT -> 4
                else -> throw IllegalArgumentException(
                    "Unsupported indices componentType: ${p.indices.componentType}",
                )
            }
            val idxSlice = resolveAccessorSlice(p.indices, bufferViews, binOffset, binLength, idxElemBytes)
            for (i in 0 until p.indices.count) {
                val iOff = idxSlice.baseOffset + i * idxSlice.stride
                val localIdx = when (p.indices.componentType) {
                    COMPONENT_UNSIGNED_BYTE -> bytes[iOff].toInt() and 0xFF
                    COMPONENT_UNSIGNED_SHORT -> buf.getShort(iOff).toInt() and 0xFFFF
                    COMPONENT_UNSIGNED_INT -> buf.getInt(iOff)
                    else -> -1
                }
                require(localIdx in 0 until vCount) {
                    "Triangle index $localIdx out of vertex bounds 0 until $vCount"
                }
                allIndices[indexCursor++] = (baseVertex + localIdx).toShort()
            }

            baseVertex += vCount
        }

        return CpuStationMesh(
            interleavedVertices = interleaved,
            indices = allIndices,
            vertexCount = totalVertices,
            indexCount = totalIndices,
            boundingRadius = sqrt(maxR2),
            minX = minX,
            maxX = maxX,
            minY = minY,
            maxY = maxY,
            minZ = minZ,
            maxZ = maxZ,
        )
    }

    private fun colorElementBytes(acc: AccessorDef): Int {
        val comps = if (acc.type == "VEC4") 4 else 3
        val compBytes = when (acc.componentType) {
            COMPONENT_FLOAT -> 4
            COMPONENT_UNSIGNED_BYTE -> 1
            else -> throw IllegalArgumentException("Unsupported COLOR_0 componentType: ${acc.componentType}")
        }
        return comps * compBytes
    }

    private fun resolveAccessorSlice(
        acc: AccessorDef,
        views: List<BufferViewDef>,
        binOffset: Int,
        binLength: Int,
        elemBytes: Int,
    ): AccessorSlice {
        val view = views.getOrNull(acc.bufferView)
            ?: throw IllegalArgumentException("Invalid bufferView index ${acc.bufferView}")
        require(view.byteOffset >= 0 && view.byteLength >= 0 && view.byteOffset + view.byteLength <= binLength) {
            "bufferView out of BIN chunk bounds"
        }
        val stride = if (view.byteStride > 0) view.byteStride else elemBytes
        require(stride >= elemBytes) { "bufferView byteStride ($stride) < element size ($elemBytes)" }
        val neededBytes = if (acc.count == 0) 0 else (acc.count - 1) * stride + elemBytes
        require(acc.byteOffset >= 0 && acc.byteOffset + neededBytes <= view.byteLength) {
            "Accessor exceeds bufferView bounds"
        }
        return AccessorSlice(
            baseOffset = binOffset + view.byteOffset + acc.byteOffset,
            stride = stride,
        )
    }

    private data class BufferViewDef(
        val byteOffset: Int,
        val byteLength: Int,
        val byteStride: Int,
    )

    private data class AccessorDef(
        val bufferView: Int,
        val byteOffset: Int,
        val componentType: Int,
        val count: Int,
        val type: String,
    )

    private data class PrimAccessors(
        val pos: AccessorDef,
        val norm: AccessorDef,
        val color: AccessorDef?,
        val indices: AccessorDef,
    )

    private data class AccessorSlice(
        val baseOffset: Int,
        val stride: Int,
    )

    // Minimal pure-Kotlin JSON AST & recursive-descent reader for glTF headers.
    private sealed interface JsonNode {
        fun asObj(): JsonObj = this as? JsonObj
            ?: throw IllegalArgumentException("Expected JSON object")
    }

    private class JsonObj(val fields: Map<String, JsonNode>) : JsonNode {
        fun array(key: String): List<JsonNode> =
            (fields[key] as? JsonArr)?.items
                ?: throw IllegalArgumentException("Missing JSON array '$key'")

        fun reqObj(key: String): JsonObj =
            (fields[key] as? JsonObj)
                ?: throw IllegalArgumentException("Missing JSON object '$key'")

        fun reqInt(key: String): Int =
            (fields[key] as? JsonNum)?.value?.toInt()
                ?: throw IllegalArgumentException("Missing JSON integer '$key'")

        fun optInt(key: String, default: Int): Int =
            (fields[key] as? JsonNum)?.value?.toInt() ?: default

        fun reqString(key: String): String =
            (fields[key] as? JsonStr)?.value
                ?: throw IllegalArgumentException("Missing JSON string '$key'")
    }

    private class JsonArr(val items: List<JsonNode>) : JsonNode
    private class JsonStr(val value: String) : JsonNode
    private class JsonNum(val value: Double) : JsonNode
    private class JsonBool(val value: Boolean) : JsonNode
    private data object JsonNull : JsonNode

    private class MiniJsonReader(private val src: String) {
        private var pos: Int = 0

        fun parseObject(): JsonObj {
            skipWs()
            val obj = readValue().asObj()
            skipWs()
            return obj
        }

        private fun readValue(): JsonNode {
            skipWs()
            require(pos < src.length) { "Unexpected end of glTF JSON" }
            return when (val ch = src[pos]) {
                '{' -> readObject()
                '[' -> readArray()
                '"' -> JsonStr(readString())
                't', 'f' -> readBoolean()
                'n' -> readNull()
                '-', in '0'..'9' -> readNumber()
                else -> throw IllegalArgumentException("Unexpected JSON char '$ch' at $pos")
            }
        }

        private fun readObject(): JsonObj {
            pos++ // '{'
            skipWs()
            if (pos < src.length && src[pos] == '}') {
                pos++
                return JsonObj(emptyMap())
            }
            val map = LinkedHashMap<String, JsonNode>(8)
            while (true) {
                skipWs()
                require(pos < src.length && src[pos] == '"') { "Expected JSON key at $pos" }
                val key = readString()
                skipWs()
                require(pos < src.length && src[pos] == ':') { "Expected ':' at $pos" }
                pos++
                map[key] = readValue()
                skipWs()
                require(pos < src.length) { "Unclosed JSON object" }
                when (src[pos]) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return JsonObj(map)
                    }
                    else -> throw IllegalArgumentException("Expected ',' or '}' at $pos")
                }
            }
        }

        private fun readArray(): JsonArr {
            pos++ // '['
            skipWs()
            if (pos < src.length && src[pos] == ']') {
                pos++
                return JsonArr(emptyList())
            }
            val list = ArrayList<JsonNode>(8)
            while (true) {
                list.add(readValue())
                skipWs()
                require(pos < src.length) { "Unclosed JSON array" }
                when (src[pos]) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return JsonArr(list)
                    }
                    else -> throw IllegalArgumentException("Expected ',' or ']' at $pos")
                }
            }
        }

        private fun readString(): String {
            pos++ // '"'
            val sb = StringBuilder()
            while (pos < src.length) {
                val ch = src[pos++]
                if (ch == '"') return sb.toString()
                if (ch == '\\') {
                    require(pos < src.length) { "Unterminated escape in JSON string" }
                    when (val esc = src[pos++]) {
                        '"', '\\', '/' -> sb.append(esc)
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            require(pos + 4 <= src.length) { "Invalid unicode escape" }
                            val code = src.substring(pos, pos + 4).toInt(16)
                            sb.append(code.toChar())
                            pos += 4
                        }
                        else -> throw IllegalArgumentException("Invalid JSON escape '\\$esc'")
                    }
                } else {
                    sb.append(ch)
                }
            }
            throw IllegalArgumentException("Unterminated JSON string")
        }

        private fun readNumber(): JsonNum {
            val start = pos
            if (src[pos] == '-') pos++
            while (pos < src.length && src[pos] in '0'..'9') pos++
            if (pos < src.length && src[pos] == '.') {
                pos++
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            if (pos < src.length && (src[pos] == 'e' || src[pos] == 'E')) {
                pos++
                if (pos < src.length && (src[pos] == '+' || src[pos] == '-')) pos++
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            val num = src.substring(start, pos).toDoubleOrNull()
                ?: throw IllegalArgumentException("Invalid JSON number at $start")
            return JsonNum(num)
        }

        private fun readBoolean(): JsonBool =
            if (src.startsWith("true", pos)) {
                pos += 4
                JsonBool(true)
            } else if (src.startsWith("false", pos)) {
                pos += 5
                JsonBool(false)
            } else {
                throw IllegalArgumentException("Invalid JSON boolean at $pos")
            }

        private fun readNull(): JsonNode {
            if (src.startsWith("null", pos)) {
                pos += 4
                return JsonNull
            }
            throw IllegalArgumentException("Invalid JSON token at $pos")
        }

        private fun skipWs() {
            while (pos < src.length) {
                val c = src[pos]
                if (c == ' ' || c == '\t' || c == '\r' || c == '\n') pos++ else break
            }
        }
    }
}
