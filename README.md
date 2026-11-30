# ❄️ SnowGlobe Overlay for Android

> *A 1-hour lunch-break pet project built for fun ahead of the New Year — which accidentally turned into a deep-dive benchmark on Android graphics optimization (dropping CPU usage from 62% down to ~0% using GPU vertex shaders).*

![Android](https://shields.io)
![Kotlin](https://shields.io)
![OpenGL ES](https://shields.io)
![Zero Dependencies](https://shields.io)

## 🎄 What is this?

A lightweight, transparent screen overlay (`TYPE_APPLICATION_OVERLAY`) for Android that turns your display into a glass snow globe on top of **any** open app (home screen, browser, messengers, or navigation):

* **100% Touch-Through (`FLAG_NOT_TOUCHABLE`)** — type, scroll, and tap buttons seamlessly right through the falling snow.
* **Shake-to-Swirl Physics (`Sensor.TYPE_LINEAR_ACCELERATION`)** — shake your phone to burst the thin snowbank resting at the bottom edge of the screen into a swirling blizzard before it gently settles back down.
* **16 Procedural Snowflake Variations** — generated algorithmically into a single `4×4` texture atlas on startup with continuous rotation and depth variation.
* **Zero Third-Party Dependencies** — pure Android SDK (`android.app.Activity`, `EGL14`, `GLES20`). No `androidx`, no `Material3`, no Unity or heavy game engines.
* **Live Tuning** — adjust particle count (up to 2,000), flake size, and fall speed on the fly.

---

## 🚀 Engineering Deep-Dive & Benchmark Journey

What started as a quick 1-hour holiday toy immediately hit a classic Android performance wall: drawing 650 sprites on a standard `Canvas` ate **60% of a CPU core** and **227 MB of RAM**. The rest of the lunch break was spent pushing resource consumption down to the hardware floor.

### Architecture Evolution (Tested on FullHD+ 120Hz Hardware):

| Iteration | Rendering & Physics Approach | CPU (In-Flight) | CPU (Idle) | RAM (PSS) | Key Takeaway |
| :--- | :--- | :---: | :---: | :---: | :--- |
| **1. Naive Baseline** | Software `Canvas` + sprite loop | `55–62%` | `6.0%` | `227 MB` | CPU blitting 650 alpha-blended bitmaps at 60 FPS drains battery fast. |
| **2. Hardware Canvas** | `lockHardwareCanvas()` + `FloatBuffer` | `35–41%` | `9.0%` | `122 MB` | Bottlenecked by 650 per-frame JNI `drawBitmap` calls and HWUI display lists. |
| **3. OpenGL ES 2.0 (CPU)** | `EGL14` + `GL_POINTS` + CPU physics loop | `6–13%` | `0.0%` | `97 MB` | Single `glDrawArrays` call helps, but CPU still computes 800 particles + trig per frame. |
| **4. OpenGL ES 2.0 (GPU)** | **Static VBO + Vertex Shader Ballistics + 4×4 Atlas** | **`0–3%`** | **`0.0%`** | **`~93 MB*`** | **100% of physics (viscous drag, sway, wall bounce, snowbank) runs in parallel on the GPU.** |

*\*Out of ~93 MB total PSS, roughly 65–70 MB belongs to the system GPU driver and `SurfaceFlinger` compositor buffers for a full-screen translucent layer; the actual Java/Native heap footprint is under 5 MB.*

---

## 🛠 Under the Hood

1. **Zero-CPU Analytical Physics (Vertex Shader):**
   Instead of updating particle coordinates on the CPU every `dt` tick, a static buffer (`GL_STATIC_DRAW`) containing rest positions, burst vectors, size multipliers, and random phases is uploaded to VRAM once. During animation, the CPU only passes `uTime` and `uShakeTime` uniforms while the GPU computes viscous glycerin deceleration `(1.0 - exp(-drag * dt)) / drag`, sinusoidal air sway, and boundary reflections in parallel across all vertices.
2. **Procedural `4×4` Snowflake Atlas:**
   On EGL initialization, 16 distinct snowflake designs (6- and 8-pointed dendrites, crystalline stars, and soft snow puffs) are drawn onto a `512×512` offscreen bitmap, uploaded to a `GL_TEXTURE_2D` atlas, and immediately recycled (`bitmap.recycle()`) from system RAM.
3. **Smart Sleep:**
   Once all snowflakes settle into the thin snow rim at the bottom edge of the screen, the `Choreographer` frame loop halts completely (`0.0%` CPU). When the screen turns off (`ACTION_SCREEN_OFF`), accelerometer listeners are unregistered as well.

---

## 📦 Build & Run

1. Clone the repository and open it in **Android Studio**.
2. Build and install on a physical Android device (disconnect the JDWP debugger after installation for accurate CPU profiling).
3. Grant the **Display over other apps** (`SYSTEM_ALERT_WINDOW`) permission, tweak the sliders, and tap **Start Snow Overlay**.
4. Shake your phone!

---

## 📊 Profiling Script (`benchmark.sh`)

```bash
#!/bin/bash
PKG=\${1:-"com.playtomind.snowglobe"}
while true; do
    CPU=\$(adb shell top -n 1 -b | grep "\$PKG" | awk '{sum+=\$9} END {print sum+0}')
    RAM_KB=\$(adb shell dumpsys meminfo "\$PKG" | grep "TOTAL PSS:" | awk '{print \$3}')
    RAM_MB=\((awk "BEGIN {printf \"\%.1f\", \){RAM_KB:-0}/1024}")
    printf "[%s] CPU: %5.1f%% | RAM: %6s MB\n" "\$(date +%H:%M:%S)" "CPU" "RAM_MB"
    sleep 2
done
```

---

## 📄 License

MIT License — feel free to fork, tweak, and drop some holiday spirit onto your screen 🎅