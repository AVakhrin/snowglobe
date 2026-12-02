/*
 * MIT License
 *
 * Copyright (c) 2024 PlayToMind
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */

package com.playtomind.snowglobe

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.opengl.GLES20
import android.opengl.GLUtils
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

class SnowGLRenderer {

    private val snowVertexShader = """
        attribute vec2 aRestPos;    // x, y in snowbank (0..1)
        attribute vec2 aBurstVel;   // burst vector
        attribute vec2 aMeta;       // x = size multiplier, y = random phase (0..6.28)

        uniform vec2 uResolution;
        uniform float uTime;
        uniform float uShakeTime;
        uniform float uShakePower;
        uniform float uTiltX;
        uniform float uBaseSize;
        uniform float uFallSpeed;

        varying vec2 vAtlasOffset;
        varying float vAngle;
        varying float vAlpha;

        void main() {
            float dt = max(0.0, uTime - uShakeTime);
            float r = aMeta.x * uBaseSize;
            float phase = aMeta.y;

            vec2 restPx = aRestPos * uResolution;
            vec2 burstPx = aBurstVel * uResolution;

            // Viscous burst in glycerin
            float drag = 2.6;
            float burstFactor = (1.0 - exp(-drag * dt)) / drag;
            vec2 burstOffset = burstPx * burstFactor * uShakePower;

            // Slow fall
            float speed = uFallSpeed * (0.65 + aMeta.x * 0.45);
            float fallDist = speed * max(0.0, dt - 0.12);

            float airFactor = clamp(1.0 - dt * 0.15, 0.0, 1.0);
            float sway = sin(uTime * 2.2 + phase) * 28.0 * airFactor;

            vec2 pos = restPx + burstOffset;
            pos.x += sway + uTiltX * 45.0 * airFactor;
            pos.y += fallDist;

            // Reflection from left and right screen bounds
            float minX = r;
            float maxX = max(r + 1.0, uResolution.x - r);
            float spanX = maxX - minX;
            float normX = mod(pos.x - minX, 2.0 * spanX);
            if (normX < 0.0) normX += 2.0 * spanX;
            if (normX > spanX) normX = 2.0 * spanX - normX;
            pos.x = minX + normX;

            // Top of screen and bottom snowbank
            pos.y = max(r + 4.0, pos.y);
            pos.y = min(restPx.y - r, pos.y);

            vec2 clipSpace = (pos / uResolution) * 2.0 - 1.0;
            gl_Position = vec4(clipSpace.x, -clipSpace.y, 0.0, 1.0);
            gl_PointSize = r * 2.4;

            float idx = floor(mod(phase * 17.0, 16.0));
            float col = mod(idx, 4.0);
            float row = floor(idx / 4.0);
            vAtlasOffset = vec2(col * 0.25, row * 0.25);

            float isFalling = step(pos.y, restPx.y - r - 1.0);
            vAngle = phase + uTime * (1.1 + sin(phase)) * isFalling;
            vAlpha = 0.78 + 0.22 * sin(phase * 3.0);
        }
    """.trimIndent()

    private val snowFragmentShader = """
        precision mediump float;
        uniform sampler2D uAtlas;
        varying vec2 vAtlasOffset;
        varying float vAngle;
        varying float vAlpha;

        void main() {
            vec2 centered = gl_PointCoord - vec2(0.5);
            if (dot(centered, centered) > 0.25) discard;

            float c = cos(vAngle);
            float s = sin(vAngle);
            vec2 rotated = mat2(c, -s, s, c) * centered + vec2(0.5);

            vec2 uv = vAtlasOffset + clamp(rotated, 0.02, 0.98) * 0.25;
            vec4 tex = texture2D(uAtlas, uv);
            if (tex.a < 0.03) discard;

            gl_FragColor = vec4(0.96, 0.98, 1.0, tex.a * vAlpha);
        }
    """.trimIndent()

    private var snowProgram = 0
    private var snowVboId = 0
    private var atlasTextureId = 0

    private var aRestPos = 0
    private var aBurstVel = 0
    private var aMeta = 0
    private var uResSnow = 0
    private var uTimeSnow = 0
    private var uShakeTimeSnow = 0
    private var uShakePowerSnow = 0
    private var uTiltXSnow = 0
    private var uBaseSizeSnow = 0
    private var uFallSpeedSnow = 0
    private var uAtlasSnow = 0

    private var width = 1080f
    private var height = 1920f

    fun initGL(maxCount: Int = 2000) {
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)

        snowProgram = createProgram(snowVertexShader, snowFragmentShader)

        aRestPos = GLES20.glGetAttribLocation(snowProgram, "aRestPos")
        aBurstVel = GLES20.glGetAttribLocation(snowProgram, "aBurstVel")
        aMeta = GLES20.glGetAttribLocation(snowProgram, "aMeta")
        uResSnow = GLES20.glGetUniformLocation(snowProgram, "uResolution")
        uTimeSnow = GLES20.glGetUniformLocation(snowProgram, "uTime")
        uShakeTimeSnow = GLES20.glGetUniformLocation(snowProgram, "uShakeTime")
        uShakePowerSnow = GLES20.glGetUniformLocation(snowProgram, "uShakePower")
        uTiltXSnow = GLES20.glGetUniformLocation(snowProgram, "uTiltX")
        uBaseSizeSnow = GLES20.glGetUniformLocation(snowProgram, "uBaseSize")
        uFallSpeedSnow = GLES20.glGetUniformLocation(snowProgram, "uFallSpeed")
        uAtlasSnow = GLES20.glGetUniformLocation(snowProgram, "uAtlas")

        val ids = IntArray(1)
        GLES20.glGenBuffers(1, ids, 0)
        snowVboId = ids.first()

        GLES20.glGenTextures(1, ids, 0)
        atlasTextureId = ids.first()

        uploadSnowflakeAtlas()
        uploadStaticParticlesToVBO(maxCount)

        GLES20.glUseProgram(snowProgram)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, atlasTextureId)
        GLES20.glUniform1i(uAtlasSnow, 0)

        val strideBytes = 6 * 4
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, snowVboId)
        GLES20.glEnableVertexAttribArray(aRestPos)
        GLES20.glVertexAttribPointer(aRestPos, 2, GLES20.GL_FLOAT, false, strideBytes, 0)
        GLES20.glEnableVertexAttribArray(aBurstVel)
        GLES20.glVertexAttribPointer(aBurstVel, 2, GLES20.GL_FLOAT, false, strideBytes, 8)
        GLES20.glEnableVertexAttribArray(aMeta)
        GLES20.glVertexAttribPointer(aMeta, 2, GLES20.GL_FLOAT, false, strideBytes, 16)
    }

    fun resize(w: Int, h: Int) {
        width = w.toFloat().coerceAtLeast(1f)
        height = h.toFloat().coerceAtLeast(1f)
        GLES20.glViewport(0, 0, w, h)
    }

    private fun uploadSnowflakeAtlas() {
        val atlasSize = 512
        val cell = atlasSize / 4
        val bmp = Bitmap.createBitmap(atlasSize, atlasSize, Bitmap.Config.ALPHA_8)
        val canvas = Canvas(bmp)

        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }

        for (type in 0 until 16) {
            val col = type % 4
            val row = type / 4
            val cx = col * cell + cell * 0.5f
            val cy = row * cell + cell * 0.5f
            val maxR = cell * 0.44f

            canvas.save()
            canvas.translate(cx, cy)

            if (type >= 13) {
                val innerAlpha = if (type == 13) 255 else if (type == 14) 210 else 170
                fillPaint.shader = RadialGradient(
                    0f, 0f, maxR,
                    intArrayOf(Color.argb(innerAlpha, 255, 255, 255), Color.TRANSPARENT),
                    floatArrayOf(0.25f, 1f),
                    Shader.TileMode.CLAMP
                )
                canvas.drawCircle(0f, 0f, maxR, fillPaint)
                fillPaint.shader = null
            } else {
                val arms = if (type % 5 == 0) 8 else 6
                val stepDeg = 360f / arms
                linePaint.strokeWidth = 3.2f + (type % 3) * 1.1f

                if (type % 2 == 0) {
                    canvas.drawCircle(0f, 0f, maxR * 0.16f, linePaint)
                } else {
                    canvas.drawCircle(0f, 0f, maxR * 0.12f, fillPaint)
                }

                for (arm in 0 until arms) {
                    canvas.save()
                    canvas.rotate(arm * stepDeg)
                    canvas.drawLine(0f, 0f, maxR, 0f, linePaint)

                    val b1Pos = maxR * (0.35f + (type % 3) * 0.06f)
                    val b1Len = maxR * (0.32f + (type % 4) * 0.04f)
                    val branchAngle = 45f + (type % 3) * 10f
                    drawSymmetricBranches(canvas, b1Pos, b1Len, branchAngle, linePaint)

                    if (type % 4 != 1) {
                        drawSymmetricBranches(canvas, maxR * 0.70f, maxR * 0.22f, branchAngle, linePaint)
                    }
                    if (type % 3 == 0) {
                        canvas.drawCircle(maxR * 0.92f, 0f, 3.2f, fillPaint)
                    } else if (type % 3 == 1) {
                        drawSymmetricBranches(canvas, maxR * 0.52f, maxR * 0.18f, 75f, linePaint)
                    }
                    canvas.restore()
                }
            }
            canvas.restore()
        }

        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, atlasTextureId)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
        bmp.recycle()
    }

    private fun drawSymmetricBranches(c: Canvas, dist: Float, len: Float, angleDeg: Float, p: Paint) {
        val rad = angleDeg * (PI.toFloat() / 180f)
        val dx = cos(rad) * len
        val dy = sin(rad) * len
        c.drawLine(dist, 0f, dist + dx, -dy, p)
        c.drawLine(dist, 0f, dist + dx, dy, p)
    }

    private fun uploadStaticParticlesToVBO(maxCount: Int) {
        val strideFloats = 6
        val data = FloatArray(maxCount * strideFloats)
        for (i in 0 until maxCount) {
            val base = i * strideFloats
            val normX = Random.nextFloat()
            val normCenter = normX * 2f - 1f
            val hillCurve = (1f - normCenter * normCenter * 0.45f)
            val normY = 1f - Random.nextFloat() * 0.014f * hillCurve
            val angle = Random.nextFloat() * PI.toFloat()
            val speed = (0.35f + Random.nextFloat() * 0.95f) * 2.1f
            val vx = cos(angle) * speed * 0.85f
            val vy = -sin(angle) * speed
            data[base + 0] = normX
            data[base + 1] = normY
            data[base + 2] = vx
            data[base + 3] = vy
            data[base + 4] = 0.55f + Random.nextFloat() * 0.95f
            data[base + 5] = Random.nextFloat() * 6.283185f
        }
        val vboBuffer = ByteBuffer
            .allocateDirect(data.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                put(data)
                position(0)
            }
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, snowVboId)
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, data.size * 4, vboBuffer, GLES20.GL_STATIC_DRAW)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
    }

    fun drawFrame(
        timeSec: Float,
        shakeTimeSec: Float,
        shakePower: Float,
        tiltX: Float,
        count: Int,
        baseSize: Float,
        fallSpeed: Float
    ) {
        GLES20.glClearColor(0f, 0f, 0f, 0f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        val activeCount = count.coerceIn(50, 2000)
        GLES20.glUniform2f(uResSnow, width, height)
        GLES20.glUniform1f(uTimeSnow, timeSec)
        GLES20.glUniform1f(uShakeTimeSnow, shakeTimeSec)
        GLES20.glUniform1f(uShakePowerSnow, shakePower)
        GLES20.glUniform1f(uTiltXSnow, tiltX)
        GLES20.glUniform1f(uBaseSizeSnow, baseSize)
        GLES20.glUniform1f(uFallSpeedSnow, fallSpeed)
        GLES20.glDrawArrays(GLES20.GL_POINTS, 0, activeCount)
    }

    private fun createProgram(vSrc: String, fSrc: String): Int {
        val vs = compileShader(GLES20.GL_VERTEX_SHADER, vSrc)
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fSrc)
        return GLES20.glCreateProgram().also { prog ->
            GLES20.glAttachShader(prog, vs)
            GLES20.glAttachShader(prog, fs)
            GLES20.glLinkProgram(prog)
        }
    }

    private fun compileShader(type: Int, src: String): Int {
        return GLES20.glCreateShader(type).also { shader ->
            GLES20.glShaderSource(shader, src)
            GLES20.glCompileShader(shader)
        }
    }
}
