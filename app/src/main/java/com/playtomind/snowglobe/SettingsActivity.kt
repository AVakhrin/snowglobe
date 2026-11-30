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

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast

class SettingsActivity : Activity() {

    private var countVal = 800
    private var sizeVal = 9f
    private var speedVal = 140f

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val prefs = getSharedPreferences("snow_prefs", MODE_PRIVATE)
        countVal = prefs.getInt(SnowOverlayService.EXTRA_COUNT, 800)
        sizeVal = prefs.getFloat(SnowOverlayService.EXTRA_SIZE, 9f)
        speedVal = prefs.getFloat(SnowOverlayService.EXTRA_SPEED, 140f)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(64, 64, 64, 64)
        }

        val title = TextView(this).apply {
            text = "Snow Over All Windows"
            textSize = 22f
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 48)
        }
        root.addView(title)

        // 1. Snowflake count slider (100 .. 2000)
        val lblCount = TextView(this).apply { text = "Count: $countVal pcs." }
        val seekCount = SeekBar(this).apply {
            max = 1900
            progress = (countVal - 100).coerceIn(0, 1900)
            setOnSeekBarChangeListener(simpleSeekListener { p ->
                countVal = 100 + p
                lblCount.text = "Count: $countVal pcs."
                saveAndNotifyService()
            })
        }
        root.addView(lblCount)
        root.addView(seekCount)

        // 2. Snowflake size slider (4 .. 22 px)
        val lblSize = TextView(this).apply {
            setPadding(0, 32, 0, 0)
            text = "Snowflake Size: ${sizeVal.toInt()} px"
        }
        val seekSize = SeekBar(this).apply {
            max = 18
            progress = (sizeVal.toInt() - 4).coerceIn(0, 18)
            setOnSeekBarChangeListener(simpleSeekListener { p ->
                sizeVal = (4 + p).toFloat()
                lblSize.text = "Snowflake Size: ${sizeVal.toInt()} px"
                saveAndNotifyService()
            })
        }
        root.addView(lblSize)
        root.addView(seekSize)

        // 3. Fall speed slider (40 .. 340 px/s)
        val lblSpeed = TextView(this).apply {
            setPadding(0, 32, 0, 0)
            text = "Fall Speed: ${speedVal.toInt()}"
        }
        val seekSpeed = SeekBar(this).apply {
            max = 300
            progress = (speedVal.toInt() - 40).coerceIn(0, 300)
            setOnSeekBarChangeListener(simpleSeekListener { p ->
                speedVal = (40 + p).toFloat()
                lblSpeed.text = "Fall Speed: ${speedVal.toInt()}"
                saveAndNotifyService()
            })
        }
        root.addView(lblSpeed)
        root.addView(seekSpeed)

        // Start button
        val btnStart = Button(this).apply {
            text = "Start Snow Over Screen"
            setOnClickListener { checkPermissionAndStart() }
        }
        val btnParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = 56 }
        root.addView(btnStart, btnParams)

        // Stop button
        val btnStop = Button(this).apply {
            text = "Stop Snow"
            setOnClickListener {
                val intent = Intent(this@SettingsActivity, SnowOverlayService::class.java).apply {
                    action = SnowOverlayService.ACTION_STOP
                }
                startService(intent)
            }
        }
        val stopParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = 20 }
        root.addView(btnStop, stopParams)

        setContentView(root)
    }

    private fun checkPermissionAndStart() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Please allow display over other apps", Toast.LENGTH_LONG).show()
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
            return
        }

        savePrefs()
        val intent = Intent(this, SnowOverlayService::class.java).apply {
            action = SnowOverlayService.ACTION_UPDATE_PARAMS
            putExtra(SnowOverlayService.EXTRA_COUNT, countVal)
            putExtra(SnowOverlayService.EXTRA_SIZE, sizeVal)
            putExtra(SnowOverlayService.EXTRA_SPEED, speedVal)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
    }

    private fun saveAndNotifyService() {
        savePrefs()
        if (!Settings.canDrawOverlays(this)) return
        val intent = Intent(this, SnowOverlayService::class.java).apply {
            action = SnowOverlayService.ACTION_UPDATE_PARAMS
            putExtra(SnowOverlayService.EXTRA_COUNT, countVal)
            putExtra(SnowOverlayService.EXTRA_SIZE, sizeVal)
            putExtra(SnowOverlayService.EXTRA_SPEED, speedVal)
        }
        startService(intent)
    }

    private fun savePrefs() {
        getSharedPreferences("snow_prefs", MODE_PRIVATE).edit()
            .putInt(SnowOverlayService.EXTRA_COUNT, countVal)
            .putFloat(SnowOverlayService.EXTRA_SIZE, sizeVal)
            .putFloat(SnowOverlayService.EXTRA_SPEED, speedVal)
            .apply()
    }

    private fun simpleSeekListener(onChanged: (Int) -> Unit) = object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
            if (fromUser) onChanged(progress)
        }
        override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
        override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
    }
}
