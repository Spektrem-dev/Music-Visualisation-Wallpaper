## v2.7: instruments, phase A (analysis only)
Nothing the wallpaper draws has changed. This adds the analysis that the instrument effects will be built on:
- **Six bands** (40-130, 130-320, 320-1200 Hz, 1.2-4 kHz, 4-8 kHz, 8-16 kHz) from the same FFT, computed only while
  a recording runs or the sound check is open (`MilkAudio.wantSixBands`).
- **Instrument engine** (`InstrumentEngine.kt`): kick, snare and hi-hat detectors with hit envelopes, four levels
  (bass, mids, highs, energy), a build-up and a drop.
- **Sound check:** new "Instruments" card with nine live bars and hit counts.
- **Recording:** 15 new columns (the six bands and the nine values). The Aurora wallpaper runs the engine only while
  a recording is running, so it costs nothing otherwise.
- **Known limit:** the snare detector fires on kick and hi-hat onsets when the mix is quiet around them (the
  unwindowed FFT leaks them into the middle bands). Kicks and hi-hats are found reliably on the synthetic tests.
- **Known limit:** at very low input levels (peaks below about -25 dB) the 8-bit capture's noise squashes the
  levels, so they read lower than for the same music played louder.

# Spectrum (port of Spectrum 2.0, spectrum visualization)

Native Kotlin / OpenGL ES 2.0 live wallpaper that reproduces the "spectrum" (vis3) mode of the old
RenderScript-based Spectrum 2.0 wallpaper: a mirrored, filled FFT ribbon, white core and blue tips.

## v1.5: reacts properly at normal volume
A simulation (a synthetic song with kicks, bass, chords, vocals, hi-hats and silence, run through the
real analysis code as Android's 8-bit FFT would deliver it) showed that v1.4 barely moved: its
automatic height had a noise floor that was far too high for the muted bass, so at realistic levels
the average bar was about 1% of full height. Fixed:
- **Real automatic height:** the display is scaled to the loudest bars (the loudest 4 may reach full
  height, so one spike cannot squash everything), at any volume. Near silence it fades in proportion
  instead of amplifying noise.
- **Contrast slider** (default 70%): heights follow power^contrast. 100% = pure power like the
  original (very spiky, quiet bars almost invisible), lower = fuller. Bass "25%" is still 25% as tall
  whatever the contrast.
- Result in the simulation: average bar height 30 instead of 4 (of 400), bars above 10% height 19%
  instead of 3%, kicks reach the bass bars within about 50 ms, vocal phrases lift the middle about 6x,
  silence turns into the idle animation after 3 s and the restart crossfades back to live.
- Hi-hats only show if the audio capture delivers them above the 8-bit noise: they appear when the
  input is stronger (the 2x row of the check image) but not at the weaker level.

## v1.4: equal-width bars, bass muted by height only
In v1.3 a bass slice was stretched over about 45 columns and a treble slice over about 1, so the bars
had very different widths. Now there are always **128 bars of exactly 8 columns** (the original
width). Which frequency a bar shows is chosen with a warped log scale: about 16% of the bars for bass
(45 to 250 Hz), 54% for vocals/mids (250 Hz to 4 kHz) and 30% for treble (4 to 15 kHz), bass left,
treble right. Bass bars narrower than one FFT bin read between the two neighbouring bins, so each
still gets its own height. The sliders are now **height percentages** (Bass 25% by default, Vocals
100%, Treble 100%, 0 to 200%): 25% means a quarter as tall, bar width never changes. Zone gains are
flat inside a zone with a short ramp between zones.

## v1.3: Spectrum Auto
Keeps the original look (spiky bars, same ribbon, rotation, pulse, ice colours) and changes only how
frequencies are laid out and levelled:
- **Layout, bass left, vocals middle, treble right** (zone shares are in v1.4 above).
- **One spiky bar per frequency slice:** each column shows the *peak* of its FFT bins, bars are never
  averaged or blended with neighbours, heights stay proportional to power (as in the original).
- **Balance:** a 4.5 dB/octave tilt around 1 kHz (what pro analyzers use) plus three zone levels
  (v1.4: bass 25%, vocals 100%, treble 100%) so the vocal range is most active and bass and treble
  still move.
- **Automatic height:** looks the same at any volume; bars rise instantly and fall by a quarter of
  full height per 20 ms.
- **Sliders:** gear icon in the wallpaper picker (or long-press the app icon, "Settings"): Bass
  height, Vocals height, Treble height (percent), Height, a reset button, and a switch between **Auto** and **Classic** (the
  original maths). Changes apply to the running wallpaper within half a second.
- Capture size is 1024 for Auto (finer bass), 512 for Classic. Bass has only a handful of FFT bins
  (about 43 Hz apart), so the lowest bars follow a gentle ramp between bins.

The v1.1 "balanced" analyzer was removed (it looked like the waveform wallpaper).

## v1.2: back to the original Spectrum look
The balanced analyzer of v1.1 made the ribbon smooth and wave-like, which is not what the Spectrum
wallpaper looks like. v1.2 uses the original analysis again by default (`Spectrum.BALANCED = false`):
FFT bins 1 to 126 on a linear axis, tilt weights x1 to x8, instant rise, fall of at most 800 per
20 ms tick, spiky bars about 8 columns wide, 512-sample capture. The balanced analyzer is still in
the code as an option but is off. (Replaced by Spectrum Auto in v1.3.)

## v1.1 changes
- **Opens straight into the live wallpaper preview.** Tapping the app asks for audio permission if
  it is missing (first launch only), then shows the system "Set wallpaper" preview for Spectrum.
- **Audio test moved out of the way:** wallpaper picker gear icon (wallpaper settings), or long-press
  the app icon and choose "Audio test". It has the audio test, a permission button and a shortcut
  to the app settings (useful if permission was denied twice).
- **Balanced spectrum** (v1.1, removed in v1.3): 128 log-spaced bands from 50 Hz to
  15 kHz so bass, mids and treble each get their share of the screen, a gentle treble tilt
  (3 dB/octave above 200 Hz), a gate for the 8-bit FFT noise floor, automatic gain (works at any
  volume, loudest band is tallest) and a smooth fall-off. Capture size is 1024 for finer bass.
  `Spectrum.BALANCED = false` brings back the original linear analyzer.

## Build and run
1. Open this folder in Android Studio (it will sync using the Gradle version in `gradle/wrapper`).
   If it offers to upgrade the Android Gradle Plugin or Gradle, accepting is fine.
2. Run the `app` configuration on a device (a real device is best, the emulator has no usable audio mix).
3. Open the app: allow audio, then press **Set wallpaper** in the preview. Play music.
   If nothing reacts, open the audio test (gear icon in the wallpaper picker, or long-press the icon).

`./gradlew test` runs the unit tests of the spectrum maths (`SpectrumCoreTest`).

## Layout
- `SpectrumCore.kt`: all the maths and state machines (pure Kotlin, unit tested): classic and Auto
  analyzers, idle ribbon, fade-out / crossfade, rotation and size pulse, projection matrix.
- `TuningStore.kt`: Auto/Classic switch and slider values (shared with the wallpaper service).
- `FftCapture.kt`: `Visualizer` on the output mix (session 0), never throws, retries every 3 s.
- `SpectrumRenderer.kt`: GLES 2.0, one 1024-column triangle strip + the 64x1 `ice` gradient.
- `RenderThread.kt`: EGL, audio ticks (20 ms), fixed 60 Hz animation steps, sleeps when hidden.
- `SpectrumWallpaperService.kt`: the wallpaper service.
- `SetupActivity.kt`: invisible launcher entry (permission, then wallpaper preview).
- `DiagnosticsActivity.kt`: settings screen (sliders, mode switch, audio test).

## Why the original looked lopsided (left busy, right quiet)
Its frequency axis is linear, so the left 30% of the screen already holds everything below about
4 kHz, while the right half only shows 5.5 to 10.8 kHz where music has little energy. Its tilt
weights (x1 to x8) only compensate about 9 dB of a 20 to 30 dB difference. The Visualizer FFT is
also computed from 8-bit audio, so real treble sits near its noise floor. In a synthetic
music-like test the classic right third was 3% as tall as the left third; the balanced one reaches 47%.

## What was fixed compared to the original
1. **16-bit overflow:** the original stored `weight * (re^2 + im^2)` in a `short`; loud treble wrapped
   and made bars dip/lag. Now saturates at 32767. Set `Spectrum.LEGACY_OVERFLOW = true` to get the
   original behaviour back (the unit tests prove legacy mode is bit-identical to the original maths).
2. **Ribbon size on modern screens:** the original sized the ribbon assuming roughly one column per
   pixel; on today's densities it ended up wider than the screen and cropped bass and treble. It now
   always spans exactly the full surface width. Bar height keeps the original proportion.
3. **Frame-rate independent fades:** the original counted fades per rendered frame (60 Hz era), so
   they ran twice as fast on 120 Hz screens. Animation now steps at a fixed 60 Hz.
4. **Robust audio:** every Visualizer failure becomes "no data" (idle ribbon) with retry; the setup
   screen shows the exact status. Audio is released completely while the wallpaper is hidden.
5. **Modern platform:** RenderScript replaced by GLES 2.0; `exported="true"`, runtime audio
   permission request, clean EGL teardown, race-free single render thread.
6. **Scroll rotation smoothing:** rotation follows the launcher offset with light easing instead of
   jumping.

## Intentionally unchanged (original behaviour)
FFT bins 1..126 only (about 86 Hz to 10.8 kHz at 44.1 kHz; no sub-bass), linear frequency axis,
tilt weights `(bin/16)+1`, decay of at most 800 per 20 ms tick, minimum bar half-height of 1,
four turns of rotation across the launcher scroll range, size pulse 1x to 3x, idle ribbon after
3 s of silence.

## Known limits / things to check on your phone
- The global output-mix `Visualizer(0)` is the same approach as the original but is not guaranteed
  on every device or Android version. If **Test audio capture** reports a failure, the wallpaper
  stays on its idle ribbon; a fallback (own player session or MediaProjection capture) would be next.
- While capturing, Android may show the microphone privacy indicator.
- Not compiled with Gradle here; the Kotlin sources were compiled against the Android 35 SDK jar and
  the core logic is unit-tested, but the manifest/resources/Gradle files are untested until you build.

## v1.6 - v1.8: second wallpaper "Royal Mashup 197", chooser screen, widget

A second live wallpaper entry ("Royal Mashup 197") sits next to Spectrum. It is the MilkDrop preset
`$$$ Royal - Mashup (197)` (from butterchurn-presets) ported to native OpenGL ES 2.0. The Spectrum
wallpaper looks and works exactly as before (its service only tells the widget when it becomes active).

Royal files: `RoyalWallpaperService`, `RoyalRenderThread`, `RoyalRenderer` (warp + blur + comp pipeline),
`RoyalPreset` (the preset's equations), `MilkAudio` (butterchurn-style FFT / bass-mid-treb levels),
`WaveCapture` (Visualizer waveform), `RoyalSettings` + `RoyalSettingsActivity` (sliders), `RoyalLog` (diagnostics).
Not ported (invisible in this preset): motion vectors, main waveform, borders.

v1.7: 60 fps default (30 fps in the settings, in Battery saver and, since v1.8, while nothing plays); the surface is
set to 35 / 50 / 75 % of the screen (`setFixedSize`) and scaled up by the system; shape drawn without a texture read.

v1.8:
- Launcher screen (`ChooserActivity`): choose Spectrum or Royal Mashup, open each one's settings, see which is active,
  read / copy the Royal diagnostic log. Icon shortcuts: Royal, Spectrum, Royal settings, Spectrum settings.
- 1x1 widget "Wallpaper switch" (`SwitchWidgetProvider`): shows the active wallpaper; tap opens the system preview of
  the other one (`ACTION_CHANGE_LIVE_WALLPAPER`), then tap "Set wallpaper". Android only lets system apps switch live
  wallpapers without that confirmation.
- Idle (nothing playing for about a second): slow drift (25 %), dim (65 %), 30 fps. Smooth transitions both ways.
- Settings sliders (100 % = original preset): bass / mid / treble reaction, beat punch, wave speed, motion speed,
  trail length, glow, mirror, brightness, idle speed, idle brightness.
- Audio read every 20 ms like Spectrum (50 Hz); 30 and 60 fps move at the same speed.
- Crash diagnostics: `RoyalLog` (log file, uncaught-exception handler, breadcrumbs for the first frames). If the app dies
  while drawing blur / shape / waves / darken or while resizing the surface, that effect is switched off at the next
  start (and the surface scaling falls back to in-app scaling); "Re-enable all effects" undoes it.

v1.9: new front end (framework views only, one shared kit in `Ui.kt`, dark theme, accent per wallpaper).
- Home (`ChooserActivity`): a card per wallpaper (thumbnail, description, ACTIVE badge, Apply, Settings), an audio banner
  only when permission is missing, a "Get started" hint only while neither is active, the quick-switch widget card
  ("Add to home screen" uses the pin-widget request, with a how-to dialog as fallback), link to Help.
- Royal settings: presets (Original, Punchy, Calm, Custom), tabs Music / Look / Idle / Speed, hint under every slider,
  Preview and Reset. Spectrum settings: same components, Auto/Classic switch, Balance and Look groups.
- Help & diagnostics (`HelpActivity`): audio status and test, what to do after a crash, crash fallbacks, log with Copy.
- The Royal wallpaper has its own picker thumbnail (`royal_thumb.png`, a simulated frame, not a screenshot).

v2.0: ONE wallpaper, two modes, new icon.
- `SpectrumWallpaperService` is now the only wallpaper ("Spectrum & Afterglow"). Its mode (`ModeStore`: Spectrum or Afterglow)
  is read by the running engine, which swaps its render thread when the mode changes. So the widget and the app switch
  instantly and never open the system picker; the picker is needed once, to apply the wallpaper to the HOME screen
  ("Home screen" in the dialog keeps the lock screen untouched). Android does not let normal apps apply a different live
  wallpaper without the picker (only system apps hold SET_WALLPAPER_COMPONENT), which is why it is one wallpaper.
- Afterglow (the MilkDrop preset port, formerly "Royal Mashup 197"; internal classes are still called Royal*). If Afterglow
  stops with an exception, or the app died in it last time, the wallpaper goes back to Spectrum by itself (`RoyalLog`).
- Widget: "Switch to / <name>" (name in that look's colour) and "now: <current>"; before the wallpaper is applied it says
  "Set wallpaper" and a tap opens the picker once.
- Home screen: the active card shows ACTIVE and has no Apply button; the other card says "Switch to ...".
- Spectrum settings: Classic has nothing to tune (no sliders); Auto sliders move in steps of 5 (height in steps of 25).
- New adaptive launcher icon (mirrored bars, cool blue to warm amber) with a monochrome layer for themed icons.
- The picker's gear opens the settings of the mode that is on (`ModeSettingsActivity`). `RoyalWallpaperService` was removed.

v2.1: Afterglow loud-music limiter. In the original preset the line speed grows with the smoothed bass without any limit,
so in loud passages the three lines scribble so fast that they melt into one fat smear. Bass and smoothed bass above 1 are
now soft-limited to 1.3 (`RoyalPreset.loudCap`, 0 = off = exactly the original). Quiet music is unchanged. Capping the zoom
pulse or shortening the trails did not help in the simulation; only the line speed did. Audio stays mono (the preset reads
only the right channel for a small phase nudge, and Android's Visualizer only delivers mono).

v2.2: Aurora settings and sound check.
- The second look is now called **Aurora** (was Afterglow, originally the MilkDrop preset "Royal Mashup 197"). Saved choices
  and old shortcuts that say "afterglow" or "royal" still work. Internal classes are still named Royal*.
- Aurora settings: presets Default / Punchy / Calm / Custom. Custom keeps your own look while you try the others (tap Custom to
  come back). Punchy reacts more to everything but keeps the same glow and brightness as Default. All sliders move in steps of 5,
  the default value is marked, new "Loud-music limit" slider (105-295 %, 300 = off = original; default 130).
- Quality: defaults are 60 fps and Sharp 75 %. "Battery saver" = 30 fps and 50 %. Poor 35 % stays available with a warning.
  A previously saved quality is reset once to the new default.
- Sound check (`SoundCheckActivity`): live meters for where the sound is (energy per band in dB) and how the wallpaper reacts
  (band levels, beat pulse, line speed), built-in test sounds (`TestTones`: bass, vocals, treble and mixes, quiet-then-loud,
  silence) played through the normal audio output, so the wallpaper reacts to them too. Works with any music.
- With the loud-music limit on, the beat pulse is capped at 8x (after near silence the preset can reach several hundred x and
  flash the picture).

v2.3: the app is called **Prysm** (launcher label, wallpaper picker entry, home screen title, widget "Prysm switch"). It holds
two live wallpapers: **Spectrum** (the original bars) and **Aurora** (the MilkDrop preset port). Only the display names changed:
`applicationId` and package stay `com.example.spectrum`, so installing over the old version updates it in place and the applied
wallpaper stays applied.

v2.5: automatic tempo, a recorder in the sound check, and a real name in the wallpaper picker (this also contains the tempo work of v2.4).
- **Tempo** (Aurora only, always on, no setting). `TempoTracker` finds the tempo of the music and the picture speeds up or slows down with it.
  - How: every analysis step the rises of the three band energies (`MilkAudio.bandDb`) are measured above an 8-bit noise floor
    (-45 dB, rises under 2 dB ignored) and collected on a fixed 50 Hz grid, so the result does not depend on the frame rate. Twice
    a second the last 8 seconds are autocorrelated over 60 to 180 BPM (with a mild preference for tempos near 125, so half and
    double speed are not mixed up). A tempo is accepted after 3 matching readings, followed smoothly, and replaced after 6 readings
    in a row that agree on a different one. Without a clear beat the tempo is dropped (BPM unknown = normal speed).
  - Speed: factor = (BPM / 120)^0.7, limited to 0.6 .. 1.5, eased in with a 1.5 s time constant. It multiplies the colour cycling,
    the zoom flow and the line speed. The beat pulse (zoom burst) is not changed by the tempo. Spectrum is untouched.
  - Known limits: needs about 6 s of music to lock on; below 60 BPM and above about 170 BPM it may read double or half; music with
    no drum-like hits (ambient, pads, speech) gives no tempo and the speed stays normal.
- **Sound check > Tempo card**: BPM found, how clear it is, speed factor. Its timing now uses the real time between ticks (before, a
  late tick made the tempo read wrong).
- **Sound check > Record the reaction**: Start, play music, Stop. `ReactionRecorder` keeps the last 5 minutes of music only (silence
  adds no rows) at 50 rows a second and `ReactionExport` writes `prysm-reaction-<date>.csv` to Downloads/Prysm (the app's own folder
  on Android 9 or older); "Share the file" sends it. Columns: t_wall, t_music, source, db_bass/mid/treb, bass, mid, treb, bass_att,
  beat, line_speed, onset, bpm, raw_bpm, confidence, tempo_factor, preceded by # lines with the version, phone and settings. It is fed
  by the sound check AND by the real wallpaper while it is visible, so music can be recorded while looking at the home screen.
- **Picker names**: the system wallpaper picker lists two entries, "Spectrum" and "Aurora" (`SpectrumWallpaperService` and
  `AuroraWallpaperService`, same engine), each with its own name, thumbnail and description; a preview shows the look of the entry
  previewed. Applying a different entry than before starts in its look; after that the stored mode rules, so the widget still
  switches the running wallpaper (the picker name then shows the entry that was applied, not the mode). An update of an older
  install keeps its mode.
- Tests: `TempoTrackerTest` (13) and `ReactionRecorderTest` (8). Synthetic songs 70 to 170 BPM at 30 to 120 fps: tempo within 4 %,
  no false tempo on noise, silence or a steady tone, follows a tempo change; the recorder keeps a 50 Hz grid at any frame rate,
  drops silence, keeps 5 minutes, and ignores a second feeder.

v2.6: **battery first, then sync.** Battery is a hard requirement of this project: no change may raise battery use.
- **Power saving when nothing plays** (`RestGovernor`, both looks). The everyday case is a wallpaper on the home screen with
  silence. Stages by seconds of quiet: under 30 s as before (Aurora 30 fps, Spectrum's idle ribbon now also 30 fps, audio capture
  on); 30 s to 5 min: 15 fps and the audio capture is released (it keeps an audio effect running in the system); over 5 min: no
  drawing, the last picture stays on screen. While the capture is off the wallpaper asks `AudioManager.isMusicActive()` every
  half second and wakes at once when music plays. Becoming visible again also wakes it. With music nothing changes: Aurora keeps its
  chosen 60 or 30 fps, Spectrum still draws every screen refresh. Spectrum's ribbon still turns with the home screen page: a page
  change wakes it for 3 s at 30 fps without restarting the capture (its simulation steps are 60 Hz, taken two or four at a time
  when throttled, up to 7 per frame).
- **Read the audio every frame.** Before, Aurora read only every other frame at 60 fps (the timer was reset after each read), so
  it reacted at 30 Hz and about 30 % of the sound was never looked at. Now every frame reads fresh data.
- **Sync delay** (Aurora, Music tab slider 0 to 400 ms, and Sync check in the sound check). The capture taps the sound before the
  speaker or earbuds play it (wireless earbuds delay it 100 to 300 ms), so the picture was early. `WaveDelay` holds the waveform back
  by the set time; the sound check applies the same delay, shows a bar that flashes on every hit the delayed picture sees, and has
  -50 / -10 / +10 / +50 buttons that save at once. New test sound "Click (sync check)": a click twice a second. The delay is not
  part of a look or a preset and Reset keeps it. Checked through the real analysis: the kick shows up 50, 150 and 300 ms later at
  60 fps (within one frame at 30 fps).
- **Recording:** two new columns, `frame_ms` (length of the drawn frame) and `wave_new` (different waveforms the capture delivered
  since the previous row), so frame pacing and the real capture rate can be read from a recording.
- Not done on purpose: a window function in the analysis (Butterchurn's own FFT applies none, so a window would change how the
  presets react); 90 or 120 fps (a battery cost, it would have to be opt-in).
- Tests: 36 (tempo 13, recorder 9, governor 7, delay 7). Not run on a phone; the battery saving is counted in frames (60 fps with
  music = 3600 frames a minute, quiet idle 1800, resting 900, asleep 0), not measured in battery percent.
