# Prysm — Music Visualisation Live Wallpaper

Native Kotlin and OpenGL ES 2.0 Android live wallpaper app (`com.example.spectrum`, version **2.9**) that reacts to whatever music or audio is playing on the device.

Prysm bundles **two live wallpaper looks** inside a single switchable engine:

1. **Spektrem** *(formerly "Spectrum", internally `Spectrum*`)* — a native OpenGL ES 2.0 port of the classic RenderScript *Spectrum 2.0* (`vis3`) wallpaper: a mirrored, filled 1024-column FFT ribbon with a white core, blue tips (`ice.png`), beat zoom pulse, and launcher-scroll rotation.
2. **Aurora** *(internally `Royal*`, formerly "Afterglow" / "Royal Mashup 197")* — a native OpenGL ES 2.0 port of the MilkDrop/Butterchurn preset `$$$ Royal - Mashup (197)`: flowing, glowing colour trails with kaleidoscopic mirroring, beat zoom bursts, automatic tempo scaling, and dim idle drift.

---

## Table of Contents

- [Requirements & Permissions](#requirements--permissions)
- [Build & Test](#build--test)
- [Architecture & How Switching Works](#architecture--how-switching-works)
- [Visualizers & Audio Pipeline](#visualizers--audio-pipeline)
  - [Spektrem](#spektrem)
  - [Aurora](#aurora)
  - [Instrument Analysis (v2.7 Phase A)](#instrument-analysis-v27-phase-a)
- [Battery & Power Saving](#battery--power-saving)
- [App Screens, Widget & Shortcuts](#app-screens-widget--shortcuts)
- [Sound Check & CSV Reaction Recording](#sound-check--csv-reaction-recording)
- [Crash Safety & Diagnostics](#crash-safety--diagnostics)
- [Project Layout](#project-layout)
- [Spectrum 2.0 Port Notes](#spectrum-20-port-notes)
- [Known Limits](#known-limits)
- [Changelog](#changelog)

---

## Requirements & Permissions

- **Android SDK:** `minSdk = 26` (Android 8.0), `targetSdk = 35`, `compileSdk = 35`
- **Toolchain:** Gradle `8.9`, Android Gradle Plugin `8.7.3`, Kotlin `2.0.21`, Java/JVM `17`
- **Dependencies:** Pure Android framework APIs + OpenGL ES 2.0 (no AndroidX or third-party runtime libraries; `junit:junit:4.13.2` for unit tests)
- **Hardware features (`AndroidManifest.xml`):**
  - `android.software.live_wallpaper`
  - OpenGL ES 2.0 (`0x00020000`)
- **Permissions:**
  - `RECORD_AUDIO` — required at runtime by Android's `Visualizer` API to read the output audio mix
  - `MODIFY_AUDIO_SETTINGS` — required alongside `RECORD_AUDIO` for `Visualizer(0)` on the global output mix
  - `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PROJECTION`, `POST_NOTIFICATIONS` — used only by the optional, off-by-default 16-bit `AudioPlaybackCapture` service (Android 10+)

---

## Build & Test

1. Open this folder in **Android Studio** (syncs using `gradle/wrapper`, Gradle 8.9).
2. Run the `app` configuration on a **physical Android device** (emulators generally do not expose a usable global audio mix via `Visualizer(0)`).
3. Launch **Prysm**, grant audio permission when prompted, and apply either **Spektrem** or **Aurora** in the system live wallpaper preview.

Run all pure-Kotlin unit tests with:

```bash
./gradlew test
```

Test suites in `app/src/test/kotlin/com/example/spectrum/`:
- `SpectrumCoreTest` — Spektrem Classic (bit-identical legacy overflow mode and saturated mode) and Spektrem Auto math, idle ribbon, fades, and transforms
- `TempoTrackerTest` — 60–180 BPM tracking across frame rates (30–120 fps), rejection of silence/noise/steady tones, tempo transitions
- `ReactionRecorderTest` — 50 Hz resampling grid, silence omission, 5-minute rolling cap, single-feeder lock
- `RestGovernorTest` — `ACTIVE` / `RESTING` / `SLEEPING` state transitions, `wake()`, and `poke()`
- `WaveDelayTest` — ring-buffer waveform delay (`0..400 ms`)
- `InstrumentEngineTest` — kick, snare, hi-hat, level, build-up, and drop detection
- `EffectMapTest` — mapping string round-trips, `(taken)` rule, hit-only filtering, and starter sets
- `EffectMixerTest` — strength scaling, clamps, flash rate limiter, reduce-motion guard, tempo-scaled Sway/Drift, and Phase D outputs
- `PlaybackCaptureHubTest` — 16-bit stereo-to-mono float ring buffer behaviour
- `MountainsSimulationTest` — end-to-end 3:39 *Mountains* tempo/build-up/drop simulation

---

## Architecture & How Switching Works

Android only allows system apps holding `SET_WALLPAPER_COMPONENT` to change the active `WallpaperService` programmatically without opening the system picker. To allow instant, picker-free switching:

- Prysm registers two picker entries — `SpectrumWallpaperService` ("Spektrem") and `AuroraWallpaperService` ("Aurora") — which share the same `SwitchableEngine` implementation (`SpectrumWallpaperService.kt`).
- Both entries display their own name, description, and preview thumbnail (`spectrum_thumb.png` / `royal_thumb.png`) in the system wallpaper picker.
- Once either entry is applied to the home screen, the active look is stored in `ModeStore` (`SharedPreferences` file `wallpaper_mode`). Changing `ModeStore` triggers an immediate render-thread swap (`RenderThread` <-> `RoyalRenderThread`) inside the running engine without reopening the picker.
- Applying the *other* picker entry explicitly resets the active mode to that entry's look; after that, `ModeStore` controls the running mode so the home-screen widget and app buttons continue switching instantly.

---

## Visualizers & Audio Pipeline

### Spektrem

- **Capture & Tick:** `FftCapture` attaches `android.media.audiofx.Visualizer(0)` to the global output mix (1024-sample capture in Auto mode for finer bass resolution, 512-sample capture in Classic mode), polled every `20 ms` (`50 Hz`). Simulation steps (fades, rotation easing) run at a fixed `60 Hz` so timings are independent of 60/90/120 Hz displays.
- **Renderer:** `SpectrumRenderer` draws a single 1024-column triangle strip (`2048` vertices) textured with the 64x1 `ice.png` gradient.
- **Modes (`TuningStore` / `DiagnosticsActivity`):**
  - **Auto (default):** Keeps the spiky bar look with **128 bars of 8 columns** laid out on a warped log frequency scale (`45 Hz` to `10 kHz`, `WARP_HZ = 150 Hz`): ~18% bass (`45–250 Hz`), ~59% vocals/mids (`250 Hz–4 kHz`), ~23% treble (`4–10 kHz`). Applies a `4.5 dB/octave` tilt around `1 kHz`, noise-floor gating (`GATE_MAG2 = 3`), automatic gain scaled to the loudest bars (`RAW_FLOOR = 25`), and user-tunable sliders (step size 5, height step 25):
    - **Bass height**, **Vocals height**, **Treble height** (`0–200%`, defaults: `30%`, `120%`, `115%`)
    - **Height** (`heightUnits`, default `425`)
    - **Contrast** (`40–100%`, default `60%`, `power^contrast`)
  - **Classic:** Reproduces the original Spectrum 2.0 math (linear bins `1..126`, tilt `(bin / 16) + 1`, decay `800` per `20 ms` tick, minimum half-height `1`). No sliders.
- **Idle & Transitions:** After `3 s` of silence, fades to the idle sine-wave ribbon and crossfades back when audio resumes.

### Aurora

- **Capture & Analysis:** `WaveCapture` reads `1024` unsigned 8-bit time-domain samples every rendered frame via `Visualizer(0)`. Optional `WaveDelay` buffers waveforms up to `400 ms` to compensate for Bluetooth/speaker audio latency. `MilkAudio` runs a Butterchurn-compatible 1024-point FFT (no window function, matching Butterchurn 2.6.7) producing `bass`, `mid`, `treb`, their smoothed `*_att` counterparts, and absolute band energies `bandDb` (`20–320 Hz`, `320–2800 Hz`, `2800+ Hz`).
- **Tempo Tracking (`TempoTracker`):** Always on for Aurora (no toggle). Measures positive dB rises in `bandDb` above `-45 dB` on a fixed `50 Hz` grid over an `8 s` rolling window (`400` steps) and autocorrelates `60–180 BPM` twice per second. Locks after 3 consistent readings, switches after 6 consistent new readings, and applies a smoothed speed factor `(BPM / 120)^0.7` clamped to `0.6..1.5` to colour cycling, zoom flow, and line speed (beat zoom bursts are unscaled).
- **Render Pipeline (`RoyalRenderer` + `RoyalPreset`):**
  1. **Warp pass:** Previous frame warped through a `32x24` mesh with per-frame/per-pixel equations and warp shader into an offscreen FBO.
  2. **Blur passes:** Three downsampled horizontal + vertical blur levels (`blur1`, `blur2`, `blur3`).
  3. **Overlay pass:** Custom black shape, three wandering custom waves, and center darkening drawn on top.
  4. **Composite pass:** Preset composite shader (kaleidoscope point mirror + `blur3`) drawn to the screen.
  5. *(Not ported because invisible in this preset: motion vectors, main waveform at alpha `0.001`, borders at alpha `0`.)*
- **Settings (`RoyalSettings` / `RoyalSettingsActivity`):**
  - **Presets:** `Default` (`100%` baseline, `130%` loud limit, `50%` trails), `Punchy`, `Calm`, and `Custom` (automatically remembers your custom tweaks while previewing presets).
  - **Music tab:** Bass, Voices and mids, Highs (`0–300%`), Beat pulse (`0–300%`), Line speed (`0–300%`), Loud-music limit (`105–295%` or `off` at `300`, default `130%` soft-caps `bass`/`bass_att` and caps beat pulse at `8x`), Sync delay (`0–400 ms`, kept across presets and Reset).
  - **Look tab:** Overall speed (`10–300%`), Trail length (`0–90%`, default `50%`), Glow (`0–300%`), Mirror (`0–100%`), Brightness (`20–200%`).
  - **Idle tab:** Idle speed (`0–100%`, default `25%`), Idle brightness (`5–100%`, default `65%`). Activates after ~`1 s` of silence.
  - **Quality tab:** Frame rate (`30 fps`, `60 fps` default, or opt-in `90 fps` — active only while music plays, Battery saver is off, and the display supports `>= 85 Hz`), Picture quality (`Poor 35%`, `Medium 50%`, `Sharp 75%` default — scaled via offscreen `internalScale`), **Automatic quality under load** (`QualityGovernor`, on by default — steps down resolution if frames run long or the device throttles thermally, and recovers once smooth), a one-tap **Battery saver (`30 fps` and `50%`)** button, and the optional **16-bit playback capture** toggle. Android Battery Saver forces `30 fps`.

### Instrument Analysis (v2.7 Phase A)

Added in v2.7 as **analysis-only** groundwork (does not yet alter what Aurora renders):
- **Six FFT bands (`MilkAudio.bandSixDb`):** `40–130 Hz`, `130–320 Hz`, `320–1200 Hz`, `1.2–4 kHz`, `4–8 kHz`, `8–16 kHz`. Computed **only** when `MilkAudio.wantSixBands` is true (while Sound Check is open or a reaction recording is running), adding zero cost during normal wallpaper operation.
- **`InstrumentEngine`:** Detects **kick**, **snare**, and **hi-hat** onsets with decay envelopes (`0..1`) and hit counters, computes four normalized song-relative levels (**bass**, **mids**, **highs**, **energy**), plus **build-up** and **drop** detectors.

---

## Battery & Power Saving

`RestGovernor` controls drawing and audio capture when nothing is playing (both Spektrem and Aurora):

| Quiet Duration | Stage | Frame Rate | Audio Capture | Behaviour |
|---|---|---|---|---|
| `< 30 s` | `ACTIVE` | Aurora: `30 fps` (idle)<br>Spektrem: `30 fps` (idle) / screen refresh (active) | Running | Immediate reaction to audio |
| `30 s – 5 min` | `RESTING` | `15 fps` | Released | Polls `AudioManager.isMusicActive()` every `0.5 s` |
| `> 5 min` | `SLEEPING` | `0 fps` (no drawing; last frame stays) | Released | Polls `AudioManager.isMusicActive()` every `0.5 s` |

- **Wake triggers:** Music playback starting or the wallpaper becoming visible again immediately resets the governor to `ACTIVE`.
- **Launcher scroll poke:** Scrolling home-screen pages while `RESTING` or `SLEEPING` pokes Spektrem for `3 s` at `30 fps` so the ribbon rotates smoothly without restarting audio capture.

---

## App Screens, Widget & Shortcuts

All UI screens are built with pure Android framework views using the shared dark-theme helper kit in `Ui.kt`.

- **Home (`ChooserActivity`):** Cards for Spektrem and Aurora (thumbnail, description, `ACTIVE` badge, Apply/Switch, Settings), audio permission banner when missing, quick-switch widget pin card, Sound Check card, and link to Help & diagnostics.
- **Spektrem Settings (`DiagnosticsActivity`):** Auto/Classic mode switch, balance/look sliders (visible in Auto mode), reset, and link to Help.
- **Aurora Settings (`RoyalSettingsActivity`):** Preset chips + 4 tabbed categories (`Music`, `Look`, `Idle`, `Quality`), live apply within ~0.5 s.
- **Picker Gear Target (`ModeSettingsActivity`):** Transparent dispatcher launched by the system wallpaper picker's settings icon; opens `DiagnosticsActivity` or `RoyalSettingsActivity` matching the current `ModeStore` mode.
- **Mode Switch Dispatcher (`SetupActivity`):** Transparent activity used by the widget, chooser cards, and app shortcuts (`target = "spectrum" | "aurora" | "toggle"`). Switches immediately if active, or requests `RECORD_AUDIO` and opens the system wallpaper preview once if not yet applied.
- **1x1 Home-Screen Widget (`SwitchWidgetProvider`):** Displays `"Switch to <next look>"` and `"now: <current>"` (or `"Set wallpaper"` before first apply); one tap toggles immediately.
- **Launcher Icon Shortcuts (`res/xml/shortcuts.xml`):** `Aurora`, `Spektrem`, `Aurora settings`, `Settings` (Spektrem settings).

---

## Sound Check & CSV Reaction Recording

- **Sound Check (`SoundCheckActivity`):** Runs the same `MilkAudio`, `WaveDelay`, `TempoTracker`, `InstrumentEngine`, and `RoyalPreset` pipeline with current Aurora settings:
  - **Energy card:** Absolute band dB meters (`-90` to `0 dB`) for Bass, Vocals/mids, and Treble.
  - **Instruments card:** Live bars (`0..1`) and hit counts for Kick, Snare, Hi-hats, 4 levels, Build-up, and Drop.
  - **Reaction card:** Normalized `bass`, `mid`, `treb` (`1.0x` = average), beat pulse, and line speed.
  - **Tempo card:** Detected BPM, confidence, and current speed factor.
  - **Sync check:** Delayed beat-flash bar and `-50` / `-10` / `+10` / `+50 ms` quick-adjust buttons that save `syncMs` immediately.
  - **Built-in Test Sounds (`TestTones`):** Plays synthesized 4-second loops through `AudioTrack` (`Bass only`, `Vocals only`, `Treble only`, `Bass + Vocals`, `Bass + Treble`, `Vocals + Treble`, `Bass + Vocals + Treble`, `Click (sync check)`, `Quiet, then loud`, `Silence`).
- **CSV Recording (`ReactionRecorder` & `ReactionExport`):**
  - Captures non-silent frames on a fixed `50 Hz` grid (up to `15,000` rows / `5 minutes` of music) fed by either Sound Check or the live Aurora wallpaper while visible.
  - Exports `prysm-reaction-<timestamp>.csv` to `Downloads/Prysm/` (via `MediaStore` on Android 10+, or app external files dir on Android 8–9) with `#` metadata header lines (app version, device, settings) and **34 columns**:
    `t_wall`, `t_music`, `source`, `db_bass`, `db_mid`, `db_treb`, `bass`, `mid`, `treb`, `bass_att`, `beat`, `line_speed`, `onset`, `bpm`, `raw_bpm`, `confidence`, `tempo_factor`, `frame_ms`, `wave_new`, `hz40_130`, `hz130_320`, `hz320_1200`, `hz1200_4000`, `hz4000_8000`, `hz8000_16000`, `env_kick`, `env_snare`, `env_hats`, `lvl_bass`, `lvl_mids`, `lvl_highs`, `lvl_energy`, `build_up`, `drop`.
  - Includes a **Share the file** action.

---

## Crash Safety & Diagnostics

`HelpActivity` and `RoyalLog` provide on-device troubleshooting and GPU crash protection:

- **Audio status & capture test:** Shows `RECORD_AUDIO` permission status, runs a live `Visualizer` capture check, and links to Android App Settings.
- **Breadcrumb stage tracking (`royal_stage.txt`):** Tracks start-up and the first 6 frames (`TRACE_FRAMES`). If a native/GPU crash or kill occurs during a skippable stage (`blur`, `shape`, `waves`, `darken`, `fixedsize`), that effect is automatically disabled on next launch (`fixedsize` falls back to in-app scaling) until **Re-enable all effects** is tapped.
- **Automatic fallback to Spektrem:** If Aurora crashes with an exception or leaves a pending crash stage, `SwitchableEngine` automatically reverts `ModeStore` to Spektrem so the user is never left in a crash loop or black wallpaper.
- **Rolling log (`royal_log.txt`):** Uncaught exception handler + diagnostic breadcrumbs (~30 KB retained), viewable and copyable from **Help & diagnostics**.

---

## Project Layout

```text
app/src/
├── main/
│   ├── AndroidManifest.xml
│   ├── kotlin/com/example/spectrum/
│   │   ├── SpectrumWallpaperService.kt  # SwitchableEngine + SpectrumWallpaperService + AuroraWallpaperService
│   │   ├── Wallpapers.kt                # Wallpapers.Kind & ModeStore (SPECTRUM / AURORA)
│   │   │
│   │   ├── SpectrumCore.kt              # Pure-Kotlin Spektrem Classic/Auto math, idle ribbon, fades, transforms
│   │   ├── SpectrumRenderer.kt          # GLES 2.0 1024-column triangle strip + ice.png gradient
│   │   ├── RenderThread.kt              # Spektrem EGL / 50 Hz audio / 60 Hz sim thread + RestGovernor
│   │   ├── FftCapture.kt                # Visualizer(0) FFT wrapper with retry & safe fallback
│   │   ├── TuningStore.kt               # Spektrem Auto/Classic & slider SharedPreferences
│   │   │
│   │   ├── RoyalPreset.kt               # MilkDrop "$$$ Royal - Mashup (197)" equations, waves, shape
│   │   ├── RoyalRenderer.kt             # GLES 2.0 warp -> 3x blur -> shape/waves/darken -> comp pipeline
│   │   ├── RoyalRenderThread.kt         # Aurora EGL / audio / tempo / recording thread + RestGovernor
│   │   ├── RoyalSettings.kt             # Aurora presets, sliders, quality, custom slot & sync delay prefs
│   │   ├── MilkAudio.kt                 # Butterchurn-compatible 1024-pt FFT + 3-band & 6-band dB analysis
│   │   ├── WaveCapture.kt               # Visualizer(0) 1024-sample waveform wrapper + new-frame tracking
│   │   ├── WaveDelay.kt                 # Pure-Kotlin ring buffer for 0..400 ms audio-visual sync delay
│   │   ├── TempoTracker.kt              # Pure-Kotlin 50 Hz onset autocorrelation BPM tracker & speed factor
│   │   ├── InstrumentEngine.kt          # Pure-Kotlin Phase A kick/snare/hi-hat, levels, build-up & drop
│   │   ├── RestGovernor.kt              # Pure-Kotlin 3-stage quiet power-saving governor
│   │   │
│   │   ├── ChooserActivity.kt           # Launcher home screen (cards, widget pin, sound check, help)
│   │   ├── DiagnosticsActivity.kt       # Spektrem settings screen (Auto/Classic, sliders)
│   │   ├── RoyalSettingsActivity.kt     # Aurora settings screen (presets + Music/Look/Idle/Quality tabs)
│   │   ├── SoundCheckActivity.kt        # Live energy/instrument/reaction/tempo meters, sync & recorder UI
│   │   ├── HelpActivity.kt              # Audio test, crash fallbacks, and copyable RoyalLog viewer
│   │   ├── ModeSettingsActivity.kt      # Picker gear-icon router to active mode's settings
│   │   ├── SetupActivity.kt             # Invisible permission / mode-switch / preview launcher
│   │   ├── SwitchWidgetProvider.kt      # 1x1 quick-switch home-screen widget
│   │   ├── TestTones.kt                 # Pure-Kotlin synthetic test loops for Sound Check
│   │   ├── ReactionRecorder.kt          # Pure-Kotlin 50 Hz, 5-min CSV reaction buffer
│   │   ├── ReactionExport.kt            # Exports CSV to Downloads/Prysm (MediaStore / app external files)
│   │   ├── RoyalLog.kt                  # Persistent log, uncaught exception handler & crash-stage disabling
│   │   └── Ui.kt                        # Shared framework-view dark UI kit (no AndroidX)
│   └── res/
│       ├── drawable-nodpi/              # ice.png, spectrum_thumb.png, royal_thumb.png
│       ├── layout/                      # widget_switch.xml
│       ├── values/                      # strings.xml
│       └── xml/                         # spectrum_wallpaper.xml, aurora_wallpaper.xml, shortcuts.xml, switch_widget_info.xml
└── test/kotlin/com/example/spectrum/
    ├── SpectrumCoreTest.kt
    ├── TempoTrackerTest.kt
    ├── ReactionRecorderTest.kt
    ├── RestGovernorTest.kt
    ├── WaveDelayTest.kt
    └── InstrumentEngineTest.kt
```

---

## Spectrum 2.0 Port Notes

### Why the original Classic mode looked lopsided (left busy, right quiet)
Its frequency axis is linear, so the left 30% of the screen holds everything below ~4 kHz while the right half only shows `5.5–10.8 kHz`, where music has little energy. Its tilt weights (`x1` to `x8`) only compensate ~9 dB of a 20–30 dB difference, and the 8-bit `Visualizer` FFT puts quiet treble near the noise floor.

### Fixed compared to the original Spectrum 2.0
1. **16-bit overflow:** The original stored `weight * (re^2 + im^2)` in a `short`, causing loud treble to wrap and dip/lag. Now saturates at `32767` (`Spectrum.LEGACY_OVERFLOW = true` restores the original overflow quirk; verified bit-identical in `SpectrumCoreTest`).
2. **Ribbon sizing on modern screens:** The original assumed roughly 1 column per pixel and cropped bass/treble on high-DPI displays. The ribbon now spans the full surface width while keeping bar height proportions.
3. **Frame-rate independent fades:** Animation steps at a fixed `60 Hz` instead of once per rendered frame (which ran 2x too fast on 120 Hz screens).
4. **Robust audio capture:** `Visualizer` errors safely fall back to the idle ribbon and retry every 3 s; audio capture is released when hidden or resting.
5. **Modern platform:** RenderScript replaced by OpenGL ES 2.0, `exported="true"` declarations, runtime `RECORD_AUDIO` request, clean EGL teardown, single-thread state ownership.
6. **Scroll rotation smoothing:** Launcher page offset rotation uses light easing instead of jumping.

### Intentionally unchanged in Classic mode
FFT bins `1..126` only (~86 Hz to 10.8 kHz at 44.1 kHz; no sub-bass), linear frequency axis, tilt weights `(bin / 16) + 1`, decay of at most `800` per `20 ms` tick, minimum bar half-height of `1`, four turns of rotation across the launcher scroll range, size pulse `1x` to `3x`, idle ribbon after `3 s` of silence.

---

## Known Limits

- **Global output mix (`Visualizer(0)`):** Not guaranteed on every OEM device or Android version; some players/DRM streams may block capture. If **Test audio** in **Help & diagnostics** reports a failure, the wallpaper stays on its idle animation.
- **Privacy indicator:** While `Visualizer` is active, Android may display the microphone privacy indicator in the status bar.
- **Instrument detectors (v2.7 Phase A):**
  - The snare detector can trigger falsely on kick and hi-hat onsets when the surrounding mix is quiet, because the unwindowed FFT leaks transients into the `1.2–4 kHz` and `4–8 kHz` bands. Kicks and hi-hats are detected reliably in synthetic tests. (A Hann window on the detector path is left for future work; the main Aurora FFT intentionally remains unwindowed to match Butterchurn.)
  - At very low input levels (peaks below roughly `-25 dB`), 8-bit quantization noise compresses the normalized instrument levels.
- **Tempo tracker:** Needs ~4–6 s of rhythmic music to lock on; tempos below `60 BPM` or above ~`170 BPM` may lock at double/half speed; non-percussive audio (ambient, pads, speech) leaves speed at `1.0x`.
- **90 fps Aurora mode is opt-in:** Off by default (`60 fps` default), disabled in Battery saver and during quiet/idle (`30 fps`), and capped at `60 fps` on 60 Hz panels.

---

## Changelog

### v2.9 — Instruments UI, Phase D shaders, tempo-scaled Sway/Drift & optional 16-bit capture
- **Phase C (`RoyalSettingsActivity`, `EffectMap`):** Added the **Instruments** tab with starter sets (**Off**, **Trial**, **Gentle**, **Punchy**), **Clear all**, per-source effect picker enforcing hit-only and `(taken)` rules, and 4-step strength controls (**Off / Subtle / Medium / Strong**).
- **Phase D (`RoyalRenderer`, `EffectMixer`, `EffectMap`):** Added lazy-compiled `compPhaseDProg` for **Shockwave ring** (hit), **Sparkle**, **Scatter** (hit), **Fog**, and **Light rays** (2 extra blurred reads), compiled and executed only when a Phase D effect is assigned and active. Respects Android's reduce-motion setting for Ring and Scatter.
- **Tempo-scaled Sway/Drift (`EffectMixer`):** Smoothly accumulates phase using detected BPM (`tempoScaleFor(bpm)`, clamped `0.5..1.8`, defaulting to `1.0` when unknown) so BPM transitions never jump.
- **Optional 16-bit `AudioPlaybackCapture` (`PlaybackCaptureHub`, `PlaybackCaptureService`, `PlaybackCaptureActivity`, `MilkAudio.updateFloat`):** Opt-in, off by default, enabled from **Aurora settings → Quality** (Android 10+ consent dialog + persistent notification with Stop action). Falls back cleanly to 8-bit `Visualizer(0)`.

### v2.8 — Device debug fixes, Hann detector FFT & *Mountains* tempo/build-up tuning
- Fixed startup `insetsController` crash, stale `STAGE loop 0` breadcrumb, unsupported `setFixedSize()` crash on wallpaper surfaces, 30 s 15 fps lag/wave folding, and `beat`/`q3` spikes after silence (`8x` cap).
- Added separate Hann-windowed FFT for `bandDb`/`bandSixDb` (leaving Butterchurn's unwindowed `freq[]` untouched) and improved `InstrumentEngine` floor gating and snare/hi-hat balance.
- Lowered `TempoTracker` minimum BPM to `45`, added 4 independent band onset windows, longer `25 s` lock retention, and harmonic confirmation to prevent `48 ↔ 96 BPM` flips.
- Added slow loudness and upper-band orchestral fullness trends for `build_up` detection.

### v2.7 — Instruments, Phase A (analysis only)
Nothing the wallpaper draws has changed. Adds the analysis groundwork for future instrument-driven effects:
- **Six bands** (`40–130`, `130–320`, `320–1200 Hz`, `1.2–4 kHz`, `4–8 kHz`, `8–16 kHz`) from the same FFT, computed only while a recording runs or Sound Check is open (`MilkAudio.wantSixBands`).
- **Instrument engine (`InstrumentEngine.kt`):** Kick, snare, and hi-hat detectors with hit envelopes, four song-relative levels (bass, mids, highs, energy), build-up, and drop.
- **Sound Check:** New "Instruments" card with 9 live bars and hit counts.
- **Recording:** 15 new CSV columns (the 6 bands and 9 instrument values). Aurora runs `InstrumentEngine` only while recording.

### v2.6 — Battery first, then sync
- **Power saving when nothing plays (`RestGovernor`):** Quiet <30 s = 30 fps idle with capture on; 30 s–5 min = 15 fps with capture released (`AudioManager.isMusicActive()` polled every 0.5 s); >5 min = no drawing. Launcher page scroll pokes Spectrum for 3 s at 30 fps without restarting capture.
- **Read audio every frame:** Aurora now reads fresh waveform data on every rendered frame at 60 fps instead of every other frame.
- **Sync delay (`WaveDelay`):** 0–400 ms delay slider in Aurora's Music tab (preserved across presets and Reset), plus Sound Check flash bar, `-50 / -10 / +10 / +50` quick buttons, and new `"Click (sync check)"` test tone.
- **Recording:** Added `frame_ms` and `wave_new` columns.
- **Tests:** 36 tests added/updated across `TempoTrackerTest` (13), `ReactionRecorderTest` (9), `RestGovernorTest` (7), and `WaveDelayTest` (7).

### v2.5 — Automatic tempo, Sound Check recorder, and dual picker names
- **Tempo (`TempoTracker`):** Always-on BPM detection (`60–180 BPM`) on a 50 Hz onset grid scaling Aurora's colour cycling, zoom flow, and line speed (`(BPM / 120)^0.7`, `0.6..1.5x`).
- **Sound Check > Tempo card & Record the reaction:** `ReactionRecorder` (50 Hz, non-silent music only, 5-min rolling window) + `ReactionExport` (`Downloads/Prysm/prysm-reaction-<date>.csv` + share). Fed by Sound Check and live Aurora wallpaper.
- **Picker names:** Restored two picker entries ("Spectrum" via `SpectrumWallpaperService`, "Aurora" via `AuroraWallpaperService`) backed by the same switchable engine.

### v2.3 — Renamed app to Prysm
- App renamed to **Prysm** (`Spectrum` and `Aurora` looks, `"Prysm switch"` widget). Package/application ID remains `com.example.spectrum` for seamless in-place updates.

### v2.2 — Aurora settings and Sound Check
- Renamed "Afterglow" to **Aurora** (old `"afterglow"`/`"royal"` keys remain compatible).
- Presets (`Default`, `Punchy`, `Calm`, `Custom`), step-5 sliders, Loud-music limit slider (`105–295%` or `300 = off`, default `130%`), beat pulse cap (`8x` when limiter is active).
- Quality defaults raised to `60 fps` and `Sharp 75%` (with `Battery saver: 30 fps and 50%` shortcut).
- Added `SoundCheckActivity` + `TestTones`.

### v2.1 — Aurora loud-music limiter
- Soft-limited bass and smoothed bass above `1.0` to `1.3` (`RoyalPreset.loudCap`) so loud sections keep crisp lines instead of smearing.

### v2.0 — Single switchable wallpaper engine & adaptive icon
- Consolidated into a single `SwitchableEngine` controlled by `ModeStore` so the home-screen widget and app switch looks instantaneously without reopening the system picker.
- Added automatic crash fallback from Aurora to Spectrum (`RoyalLog`).
- Added adaptive + monochrome launcher icon and `ModeSettingsActivity`.

### v1.9 — New dark UI front end
- Rebuilt all screens using a shared framework-view UI kit (`Ui.kt`): `ChooserActivity` cards, `RoyalSettingsActivity` presets/tabs, `DiagnosticsActivity` groups, and `HelpActivity`.

### v1.6 – v1.8 — Second wallpaper ("Royal Mashup 197"), chooser, widget, crash diagnostics
- Ported MilkDrop preset `$$$ Royal - Mashup (197)` to OpenGL ES 2.0 (`RoyalRenderer`, `RoyalPreset`, `MilkAudio`, `WaveCapture`, `RoyalSettings`).
- Added `ChooserActivity`, `SwitchWidgetProvider` (1x1 widget), launcher shortcuts, surface resolution scaling (`35% / 50% / 75%`), idle drift/dimming, and `RoyalLog` crash-stage fallback.

### v1.5 — Spectrum Auto volume normalization & contrast
- Scaled display to the loudest bars (top 4) with near-silence fade instead of blowing up 8-bit noise; added **Contrast** slider (default `70%`).

### v1.4 — Equal-width bars & height percentages
- Always **128 bars of 8 columns** on a warped log scale (`16%` bass, `54%` vocals, `30%` treble); sliders changed to height percentages (`Bass 25%`, `Vocals 100%`, `Treble 100%`).

### v1.3 — Spectrum Auto
- Introduced Spectrum Auto (`4.5 dB/octave` tilt around `1 kHz`, zone levels, automatic height, 1024-sample capture, settings sliders, and Auto/Classic switch). Removed v1.1 balanced waveform-like analyzer.

### v1.2 — Restored original Classic Spectrum default
- Restored original linear FFT (`1..126`, 512-sample capture, x1–x8 tilt, decay 800/tick) as default.

### v1.1 — Direct preview launch & audio test screen
- Launcher opens audio permission check and system wallpaper preview directly; moved audio test to settings/shortcut.
