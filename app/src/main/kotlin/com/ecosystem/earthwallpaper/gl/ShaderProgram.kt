package com.ecosystem.earthwallpaper.gl

import android.content.Context
import android.opengl.GLES30

class ShaderProgram private constructor(
    private var programId: Int,
) {
    private val uniformLocations = HashMap<String, Int>(16)

    val isValid: Boolean
        get() = programId != 0

    fun use() {
        GLES30.glUseProgram(programId)
    }

    fun uniformLocation(name: String): Int =
        uniformLocations.getOrPut(name) {
            if (programId == 0) -1 else GLES30.glGetUniformLocation(programId, name)
        }

    fun setInt(name: String, value: Int) {
        val loc = uniformLocation(name)
        if (loc >= 0) {
            GLES30.glUniform1i(loc, value)
        }
    }

    fun setFloat(name: String, value: Float) {
        val loc = uniformLocation(name)
        if (loc >= 0) {
            GLES30.glUniform1f(loc, value)
        }
    }

    fun setVec2(name: String, x: Float, y: Float) {
        val loc = uniformLocation(name)
        if (loc >= 0) {
            GLES30.glUniform2f(loc, x, y)
        }
    }

    fun setVec3(name: String, x: Float, y: Float, z: Float) {
        val loc = uniformLocation(name)
        if (loc >= 0) {
            GLES30.glUniform3f(loc, x, y, z)
        }
    }

    fun setVec4Array(name: String, count: Int, values: FloatArray, offset: Int = 0) {
        if (count <= 0 || offset < 0 || offset + count * 4 > values.size) return
        var loc = uniformLocation(name)
        if (loc < 0) {
            loc = uniformLocation("$name[0]")
            if (loc >= 0) {
                uniformLocations[name] = loc
            }
        }
        if (loc >= 0) {
            GLES30.glUniform4fv(loc, count, values, offset)
        }
    }

    fun setMat4(name: String, matrix: FloatArray, offset: Int = 0) {
        val loc = uniformLocation(name)
        if (loc >= 0) {
            GLES30.glUniformMatrix4fv(loc, 1, false, matrix, offset)
        }
    }

    fun release(contextLost: Boolean) {
        if (!contextLost && programId != 0) {
            GLES30.glDeleteProgram(programId)
        }
        programId = 0
        uniformLocations.clear()
    }

    companion object {
        fun fromAssets(
            context: Context,
            vertexAssetPath: String,
            fragmentAssetPath: String,
        ): ShaderProgram {
            val vertexSrc = readAssetText(context, vertexAssetPath)
            val fragmentSrc = readAssetText(context, fragmentAssetPath)
            return fromSources(
                vertexSource = vertexSrc,
                fragmentSource = fragmentSrc,
                debugLabel = "$vertexAssetPath+$fragmentAssetPath",
            )
        }

        fun fromSources(
            vertexSource: String,
            fragmentSource: String,
            debugLabel: String = "shader",
        ): ShaderProgram {
            val vertId = compileShader(GLES30.GL_VERTEX_SHADER, vertexSource, "$debugLabel:vert")
            val fragId = try {
                compileShader(GLES30.GL_FRAGMENT_SHADER, fragmentSource, "$debugLabel:frag")
            } catch (t: Throwable) {
                GLES30.glDeleteShader(vertId)
                throw t
            }

            val program = GLES30.glCreateProgram()
            if (program == 0) {
                GLES30.glDeleteShader(vertId)
                GLES30.glDeleteShader(fragId)
                throw IllegalStateException("glCreateProgram returned 0 for $debugLabel")
            }

            GLES30.glAttachShader(program, vertId)
            GLES30.glAttachShader(program, fragId)
            GLES30.glLinkProgram(program)

            GLES30.glDetachShader(program, vertId)
            GLES30.glDetachShader(program, fragId)
            GLES30.glDeleteShader(vertId)
            GLES30.glDeleteShader(fragId)

            val linkStatus = IntArray(1)
            GLES30.glGetProgramiv(program, GLES30.GL_LINK_STATUS, linkStatus, 0)
            if (linkStatus[0] == 0) {
                val infoLog = GLES30.glGetProgramInfoLog(program)
                GLES30.glDeleteProgram(program)
                throw IllegalStateException("Program link failed ($debugLabel): $infoLog")
            }

            return ShaderProgram(program)
        }

        private fun compileShader(type: Int, source: String, label: String): Int {
            val shader = GLES30.glCreateShader(type)
            if (shader == 0) {
                throw IllegalStateException("glCreateShader returned 0 ($label)")
            }
            GLES30.glShaderSource(shader, source)
            GLES30.glCompileShader(shader)

            val status = IntArray(1)
            GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, status, 0)
            if (status[0] == 0) {
                val infoLog = GLES30.glGetShaderInfoLog(shader)
                GLES30.glDeleteShader(shader)
                throw IllegalStateException("Shader compile failed ($label): $infoLog")
            }
            return shader
        }

        private fun readAssetText(context: Context, assetPath: String): String =
            context.assets.open(assetPath).bufferedReader(Charsets.UTF_8).use { it.readText() }
    }
}
