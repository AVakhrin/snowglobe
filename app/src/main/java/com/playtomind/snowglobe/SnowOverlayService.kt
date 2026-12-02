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

import android.R
import android.view.View
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.graphics.SurfaceTexture
import android.graphics.drawable.Icon
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.os.Build
import android.os.IBinder
import android.view.Choreographer
import android.view.Gravity
import android.view.TextureView
import android.view.WindowManager
import kotlin.math.abs

class SnowOverlayService : Service(), TextureView.SurfaceTextureListener,
    SensorEventListener, Choreographer.FrameCallback {

    companion object {
        const val ACTION_UPDATE_PARAMS = "com.playtomind.snowglobe.UPDATE_PARAMS"
        const val ACTION_STOP = "com.playtomind.snowglobe.STOP"
        const val EXTRA_COUNT = "count"
        const val EXTRA_SIZE = "size"
        const val EXTRA_SPEED = "speed"
        private const val CHANNEL_ID = "snow_overlay_channel"
        private const val NOTIF_ID = 1001
    }

    private lateinit var windowManager: WindowManager
    private var textureView: TextureView? = null
    private val renderer = SnowGLRenderer()
    private val choreographer = Choreographer.getInstance()

    private var snowCount = 800
    private var snowSize = 9f
    private var snowSpeed = 140f

    private var isScreenOn = true
    private var isRunning = false
    private var startTimeNs = 0L

    private var shakeTimeSec = -100f
    private var shakePower = 0f
    private var tiltX = 0f
    private var lastShakeTimeMs = 0L

    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var eglConfig: EGLConfig? = null

    private val sensorManager by lazy {
        getSystemService(SENSOR_SERVICE) as SensorManager
    }
    private val linearAccelSensor by lazy {
        sensorManager.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    isScreenOn = false
                    stopLoop()
                    sensorManager.unregisterListener(this@SnowOverlayService)
                }
                Intent.ACTION_SCREEN_ON -> {
                    isScreenOn = true
                    registerSensor()
                    renderSingleFrame()
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        val prefs = getSharedPreferences("snow_prefs", MODE_PRIVATE)
        snowCount = prefs.getInt(EXTRA_COUNT, 800)
        snowSize = prefs.getFloat(EXTRA_SIZE, 9f)
        snowSpeed = prefs.getFloat(EXTRA_SPEED, 140f)

        startForegroundNotification()
        setupOverlayView()
        registerSensor()

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        registerReceiver(screenReceiver, filter)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_UPDATE_PARAMS -> {
                snowCount = intent.getIntExtra(EXTRA_COUNT, snowCount)
                snowSize = intent.getFloatExtra(EXTRA_SIZE, snowSize)
                snowSpeed = intent.getFloatExtra(EXTRA_SPEED, snowSpeed)
                shakeTimeSec = (System.nanoTime() - startTimeNs) / 1_000_000_000f
                shakePower = 0.8f
                startLoop()
            }
        }
        return START_STICKY
    }

    private fun setupOverlayView() {
        val tv = object : TextureView(this) {
            private var isAttached = false

            override fun onAttachedToWindow() {
                super.onAttachedToWindow()
                isAttached = true
            }

            override fun onDetachedFromWindow() {
                super.onDetachedFromWindow()
                isAttached = false
            }

            override fun onWindowVisibilityChanged(visibility: Int) {
                super.onWindowVisibilityChanged(visibility)
                if (!isAttached) return
                if (visibility == VISIBLE && isScreenOn) {
                    registerSensor()
                    startLoop()
                } else {
                    stopLoop()
                    sensorManager.unregisterListener(this@SnowOverlayService)
                }
            }
        }.apply {
            isOpaque = false
            surfaceTextureListener = this@SnowOverlayService
        }
        textureView = tv

        val layoutFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            layoutFlag,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            alpha = 0.79f
        }

        windowManager.addView(tv, params)
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
        startTimeNs = System.nanoTime()
        initEGL(surface)
        EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)
        renderer.initGL(maxCount = 2000)
        renderer.resize(width, height)

        shakeTimeSec = 0f
        shakePower = 0.9f
        startLoop()
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
        if (eglSurface == EGL14.EGL_NO_SURFACE) return
        EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)
        renderer.resize(width, height)
        renderSingleFrame()
    }

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        stopLoop()
        releaseEGL()
        return true
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit

    private fun startLoop() {
        if (!isScreenOn || isRunning || eglSurface == EGL14.EGL_NO_SURFACE) return
        isRunning = true
        choreographer.postFrameCallback(this)
    }

    private fun stopLoop() {
        isRunning = false
        choreographer.removeFrameCallback(this)
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (!isScreenOn || eglSurface == EGL14.EGL_NO_SURFACE) {
            isRunning = false
            return
        }

        val timeSec = (frameTimeNanos - startTimeNs) / 1_000_000_000f
        renderer.drawFrame(timeSec, shakeTimeSec, shakePower, tiltX, snowCount, snowSize, snowSpeed)
        EGL14.eglSwapBuffers(eglDisplay, eglSurface)

        val maxFallDuration = (2400f / snowSpeed.coerceAtLeast(30f)) + 1.5f
        if (timeSec - shakeTimeSec > maxFallDuration) {
            isRunning = false
        } else {
            choreographer.postFrameCallbackDelayed(this, 18L)
        }
    }

    private fun renderSingleFrame() {
        if (eglSurface == EGL14.EGL_NO_SURFACE) return
        val timeSec = (System.nanoTime() - startTimeNs) / 1_000_000_000f
        renderer.drawFrame(timeSec, shakeTimeSec, shakePower, tiltX, snowCount, snowSize, snowSpeed)
        EGL14.eglSwapBuffers(eglDisplay, eglSurface)
    }

    private fun registerSensor() {
        linearAccelSensor?.let { sensor ->
            // Накапливаем события в аппаратном FIFO-буфере Sensor Hub до 250 мс (4 пробуждения CPU/сек вместо 16)
            sensorManager.registerListener(
                this,
                sensor,
                SensorManager.SENSOR_DELAY_UI,
                250_000
            )
        }
    }


    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type != Sensor.TYPE_LINEAR_ACCELERATION) return
        val ax = event.values.get(0)
        val ay = event.values.get(1)
        val az = event.values.get(2)

        val impulse = abs(ax) + abs(ay) + abs(az)
        val now = System.currentTimeMillis()
        if (impulse > 16.0f && now - lastShakeTimeMs > 400L) {
            lastShakeTimeMs = now
            shakeTimeSec = (System.nanoTime() - startTimeNs) / 1_000_000_000f
            shakePower = (impulse / 28.0f).coerceIn(0.65f, 1.45f)
            tiltX = (ax / 15.0f).coerceIn(-1.0f, 1.0f)
            startLoop()
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun startForegroundNotification() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "Snow Over Screen", NotificationManager.IMPORTANCE_LOW)
            val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }

        val stopIntent = Intent(this, SnowOverlayService::class.java).apply { action = ACTION_STOP }
        val stopPending = PendingIntent.getService(
            this, 0, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        val notification = builder
            .setContentTitle("Snow Globe Active")
            .setContentText("Shake phone for snowfall")
            .setSmallIcon(R.drawable.ic_dialog_info)
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, R.drawable.ic_menu_close_clear_cancel),
                    "Stop",
                    stopPending
                ).build()
            )
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun initEGL(surfaceTexture: SurfaceTexture) {
        eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        EGL14.eglInitialize(eglDisplay, version, 0, version, 1)
        val attribList = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_NONE
        )
        val configs = Array<EGLConfig?>(1) { null }
        val numConfigs = IntArray(1)
        EGL14.eglChooseConfig(eglDisplay, attribList, 0, configs, 0, 1, numConfigs, 0)
        eglConfig = configs.first()
        val contextAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
        eglContext = EGL14.eglCreateContext(eglDisplay, eglConfig, EGL14.EGL_NO_CONTEXT, contextAttribs, 0)
        val surfaceAttribs = intArrayOf(EGL14.EGL_NONE)
        eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, eglConfig, surfaceTexture, surfaceAttribs, 0)
    }

    private fun releaseEGL() {
        if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (eglSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(eglDisplay, eglSurface)
            if (eglContext != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(eglDisplay, eglContext)
            EGL14.eglTerminate(eglDisplay)
        }
        eglDisplay = EGL14.EGL_NO_DISPLAY
        eglContext = EGL14.EGL_NO_CONTEXT
        eglSurface = EGL14.EGL_NO_SURFACE
    }

    override fun onDestroy() {
        super.onDestroy()
        stopLoop()
        sensorManager.unregisterListener(this)
        unregisterReceiver(screenReceiver)
        textureView?.let { windowManager.removeView(it) }
        releaseEGL()
    }
}
