package com.example.spectrum.aurora.gl

import java.util.Locale

/**
 * Clean, single-responsibility GLSL shaders for "$$$ Royal - Mashup (197)" (Aurora).
 *
 * Compatible with OpenGL ES 3.0 (half-float `RGBA16F` FBOs & `GL_REPEAT`) and ES 2.0 fallback:
 *  - Explicit `[0.0, 2.0]` clamp in [WARP_FRAGMENT] prevents negative feedback accumulation in floating-point FBOs
 *    so OLED blacks stay pure zero while preserving 16-bit smooth trail gradients.
 *  - Single unified [COMPOSITE_FRAGMENT] replaces the three legacy duplicated comp shaders.
 */
object AuroraShaders {

    private const val PRECISION =
        "#ifdef GL_FRAGMENT_PRECISION_HIGH\n" +
            "precision highp float;\n" +
            "#else\n" +
            "precision mediump float;\n" +
            "#endif\n"

    const val MESH_WARP_VERTEX =
        "attribute vec2 aPos;\n" +
            "attribute vec2 aUv;\n" +
            "varying vec2 vUv;\n" +
            "void main() {\n" +
            "  gl_Position = vec4(aPos, 0.0, 1.0);\n" +
            "  vUv = aUv;\n" +
            "}\n"

    /**
     * Royal 197 reaction-diffusion warp pass:
     * `ret = tex(uv + (1/w, 0)) + tex(uv + (0, 1/w)) - tex((uv - 0.5)*0.9 + 0.5) - uTrailSub`
     * Note: Both offsets intentionally use `uTexSize.z` (`1.0 / texWidth`), matching the canonical MilkDrop preset.
     */
    const val WARP_FRAGMENT =
        PRECISION +
            "uniform sampler2D uMain;\n" +
            "uniform vec4 uTexSize;\n" +
            "uniform float uTrailSub;\n" +
            "varying vec2 vUv;\n" +
            "void main() {\n" +
            "  vec2 o1 = vec2(1.0, 0.0) * uTexSize.z;\n" +
            "  vec2 o2 = vec2(0.0, 1.0) * uTexSize.z;\n" +
            "  vec3 ret = texture2D(uMain, vUv + o1).xyz\n" +
            "           + texture2D(uMain, vUv + o2).xyz\n" +
            "           - texture2D(uMain, (vUv - 0.5) * 0.9 + 0.5).xyz;\n" +
            "  ret = clamp(ret - uTrailSub, 0.0, 1.5);\n" +
            "  gl_FragColor = vec4(ret, 1.0);\n" +
            "}\n"

    const val FULLSCREEN_QUAD_VERTEX =
        "attribute vec2 aPos;\n" +
            "varying vec2 vUv;\n" +
            "void main() {\n" +
            "  gl_Position = vec4(aPos, 0.0, 1.0);\n" +
            "  vUv = aPos * 0.5 + 0.5;\n" +
            "}\n"

    const val COLOR_GEOMETRY_VERTEX =
        "attribute vec2 aPos;\n" +
            "attribute vec4 aColor;\n" +
            "uniform vec2 uOffset;\n" +
            "varying vec4 vColor;\n" +
            "void main() {\n" +
            "  gl_Position = vec4(aPos + uOffset, 0.0, 1.0);\n" +
            "  vColor = aColor;\n" +
            "}\n"

    const val COLOR_GEOMETRY_FRAGMENT =
        PRECISION +
            "varying vec4 vColor;\n" +
            "void main() {\n" +
            "  gl_FragColor = vColor;\n" +
            "}\n"

    /**
     * Unified Kaleidoscope + BloomHalo + Warmth final compositor.
     * `uMainWeight` is `2.0` normally (canonical Royal 197) or `0.0` when soloing `BloomHalo` alone.
     */
    const val COMPOSITE_FRAGMENT =
        PRECISION +
            "uniform sampler2D uMain;\n" +
            "uniform sampler2D uBlur3;\n" +
            "uniform float uMirror;\n" +
            "uniform float uGlow;\n" +
            "uniform float uBright;\n" +
            "uniform float uWarmth;\n" +
            "uniform float uMainWeight;\n" +
            "varying vec2 vUv;\n" +
            "void main() {\n" +
            "  vec2 uv = vec2(vUv.x, 1.0 - vUv.y);\n" +
            "  vec2 m = vec2(1.0 - uv.x, 1.0 - uv.y);\n" +
            "  float k = 0.5 * uMirror;\n" +
            "  vec3 crisp = (texture2D(uMain, uv).xyz * (1.0 - k) + texture2D(uMain, m).xyz * k) * uMainWeight;\n" +
            "  vec3 halo  = (texture2D(uBlur3, uv).xyz * (1.0 - k) + texture2D(uBlur3, m).xyz * k) * (4.0 * uGlow);\n" +
            "  vec3 ret = (crisp + halo) * uBright;\n" +
            "  ret.r *= (1.0 + uWarmth);\n" +
            "  ret.b *= (1.0 - uWarmth);\n" +
            "  gl_FragColor = vec4(clamp(ret, 0.0, 1.0), 1.0);\n" +
            "}\n"

    /** Exact MilkDrop / Butterchurn 8-weight paired bilinear horizontal blur shader. */
    fun buildBlurHorizontalFragment(): String {
        val s = doubleArrayOf(4.0, 3.8, 3.5, 2.9, 1.9, 1.2, 0.7, 0.3)
        val hw = doubleArrayOf(s[0] + s[1], s[2] + s[3], s[4] + s[5], s[6] + s[7])
        val hd = doubleArrayOf(
            2.0 * s[1] / hw[0],
            2.0 + 2.0 * s[3] / hw[1],
            4.0 + 2.0 * s[5] / hw[2],
            6.0 + 2.0 * s[7] / hw[3]
        )
        val hDiv = 0.5 / (hw[0] + hw[1] + hw[2] + hw[3])
        fun f(d: Double) = String.format(Locale.US, "%.7f", d)
        val sb = StringBuilder()
        sb.append(PRECISION)
        sb.append("uniform sampler2D uTex;\nuniform vec4 uTexSize;\nvarying vec2 vUv;\nvoid main() {\n")
        sb.append("  vec3 blur = vec3(0.0);\n")
        for (i in 0 until 4) {
            sb.append("  blur += (texture2D(uTex, vUv + vec2(${f(hd[i])} * uTexSize.z, 0.0)).xyz + ")
            sb.append("texture2D(uTex, vUv - vec2(${f(hd[i])} * uTexSize.z, 0.0)).xyz) * ${f(hw[i])};\n")
        }
        sb.append("  gl_FragColor = vec4(blur * ${f(hDiv)}, 1.0);\n}\n")
        return sb.toString()
    }

    /** Exact MilkDrop / Butterchurn vertical blur shader with level-0 edge vignette darkening. */
    fun buildBlurVerticalFragment(): String {
        val s = doubleArrayOf(4.0, 3.8, 3.5, 2.9, 1.9, 1.2, 0.7, 0.3)
        val vw1 = s[0] + s[1] + s[2] + s[3]
        val vw2 = s[4] + s[5] + s[6] + s[7]
        val vd1 = (s[2] + s[3]) / vw1 * 2.0
        val vd2 = 2.0 + (s[6] + s[7]) / vw2 * 2.0
        val vDiv = 1.0 / (2.0 * (vw1 + vw2))
        fun f(d: Double) = String.format(Locale.US, "%.7f", d)
        return PRECISION +
            "uniform sampler2D uTex;\n" +
            "uniform vec4 uTexSize;\n" +
            "uniform float uEd1;\n" +
            "uniform float uEd2;\n" +
            "varying vec2 vUv;\n" +
            "void main() {\n" +
            "  vec3 blur = (texture2D(uTex, vUv + vec2(0.0, ${f(vd1)} * uTexSize.w)).xyz + " +
            "texture2D(uTex, vUv - vec2(0.0, ${f(vd1)} * uTexSize.w)).xyz) * ${f(vw1)}\n" +
            "            + (texture2D(uTex, vUv + vec2(0.0, ${f(vd2)} * uTexSize.w)).xyz + " +
            "texture2D(uTex, vUv - vec2(0.0, ${f(vd2)} * uTexSize.w)).xyz) * ${f(vw2)};\n" +
            "  blur *= ${f(vDiv)};\n" +
            "  float t = min(min(vUv.x, vUv.y), 1.0 - max(vUv.x, vUv.y));\n" +
            "  t = sqrt(max(t, 0.0));\n" +
            "  t = uEd1 + uEd2 * clamp(t * 5.0, 0.0, 1.0);\n" +
            "  gl_FragColor = vec4(blur * t, 1.0);\n" +
            "}\n"
    }
}
