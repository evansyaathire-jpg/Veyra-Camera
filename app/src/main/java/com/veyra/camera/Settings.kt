package com.veyra.camera

import android.content.Context
import org.json.JSONObject

enum class ThemeMode { SYSTEM, DARK, LIGHT, AMOLED }
enum class CaptureMode { PHOTO, VIDEO }

const val DEFAULT_ACCENT = 0xFFFFD60A.toInt()

data class AppSettings(
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val grid: Boolean = false,
    val timer: Int = 0,
    val png: Boolean = true,
    val raw: Boolean = false,
    val lang: String = "en",
    val audioMeter: Boolean = true,
    val mic: Boolean = true,
    val front: Boolean = false,
    val resHeight: Int = 1080,
    val fps: Int = 30,
    val mode: CaptureMode = CaptureMode.VIDEO,
    val photoKey: String = "",
    val geotag: Boolean = false,
    val lowLight: Boolean = true,
    val glass: Boolean = false,
    val nr: Int = 0,
    val stab: Int = 0,
    val bitrate: Int = 0,
    val hevc: Boolean = false,
    val volShutter: Boolean = true,
    val level: Boolean = false,
    val histogram: Boolean = false,
    val zebra: Boolean = false,
    val peaking: Boolean = false,
    // tampilan & kustomisasi
    val edge: Int = 0,                 // 0 bawaan, 1 mati, 2 cepat, 3 tinggi
    val accent: Int = DEFAULT_ACCENT,
    val output: Int = 0,               // 0 dua file (9:16 atas), 1 dua file (16:9 atas), 2 hanya 9:16, 3 hanya 16:9
    val guide: Int = 0,                // 0 sepertiga, 1 tengah, 2 rasio emas, 3 diagonal
    val corner: Int = 16,              // dp
    val glassLevel: Int = 50,          // 0..100
    val shutterSound: Boolean = true,
    val recSound: Boolean = false,
    val infoPreview: Boolean = false,
    val mirrorFront: Boolean = false,  // cerminkan kamera depan (preview + foto + video)
    val uiSize: Int = 0                // ukuran UI: 0 bawaan, 1 kecil, 2 sedang, 3 besar
) {
    /** Hasil yang disimpan: 0 = dua file, 1 = hanya 9:16, 2 = hanya 16:9. */
    val outMode: Int get() = when (output) { 2 -> 1; 3 -> 2; else -> 0 }
}

/** Sumber nilai: SharedPreferences atau JSON hasil impor. */
private interface Src {
    fun b(k: String, d: Boolean): Boolean
    fun i(k: String, d: Int): Int
    fun s(k: String, d: String): String
}

private class PrefSrc(val p: android.content.SharedPreferences) : Src {
    override fun b(k: String, d: Boolean) = try { p.getBoolean(k, d) } catch (e: Exception) { d }
    override fun i(k: String, d: Int) = try { p.getInt(k, d) } catch (e: Exception) { d }
    override fun s(k: String, d: String) = try { p.getString(k, d) ?: d } catch (e: Exception) { d }
}

private class JsonSrc(val j: JSONObject) : Src {
    override fun b(k: String, d: Boolean) = if (j.has(k)) j.optBoolean(k, d) else d
    override fun i(k: String, d: Int) = if (j.has(k)) j.optInt(k, d) else d
    override fun s(k: String, d: String) = if (j.has(k)) j.optString(k, d) else d
}

class SettingsStore(context: Context) {
    private val p = context.getSharedPreferences("veyra", Context.MODE_PRIVATE)

    init {
        // kunci lama dari fitur yang sudah dihapus: bersihkan supaya tidak ada sisa data
        if (p.contains("previewRot")) p.edit().remove("previewRot").apply()
    }

    private fun parse(x: Src): AppSettings {
        val d = AppSettings()
        return AppSettings(
            theme = runCatching { ThemeMode.valueOf(x.s("theme", d.theme.name)) }.getOrDefault(d.theme),
            grid = x.b("grid", d.grid),
            timer = x.i("timer", d.timer).takeIf { it in listOf(0, 3, 5, 10) } ?: 0,
            png = x.b("png", d.png),
            raw = x.b("raw", d.raw),
            lang = x.s("lang", d.lang).takeIf { it == "en" || it == "id" } ?: "en",
            audioMeter = x.b("audioMeter", d.audioMeter),
            mic = x.b("mic", d.mic),
            front = x.b("front", d.front),
            resHeight = x.i("resHeight", d.resHeight),
            fps = x.i("fps", d.fps),
            mode = runCatching { CaptureMode.valueOf(x.s("mode", d.mode.name)) }.getOrDefault(d.mode),
            photoKey = x.s("photoKey", d.photoKey),
            geotag = x.b("geotag", d.geotag),
            lowLight = x.b("lowLight", d.lowLight),
            glass = x.b("glass", d.glass),
            nr = x.i("nr", d.nr).coerceIn(0, 3),
            stab = x.i("stab", d.stab).coerceIn(0, 2),
            bitrate = x.i("bitrate", d.bitrate).coerceIn(0, 2),
            hevc = x.b("hevc", d.hevc),
            volShutter = x.b("volShutter", d.volShutter),
            level = x.b("level", d.level),
            histogram = x.b("histogram", d.histogram),
            zebra = x.b("zebra", d.zebra),
            peaking = x.b("peaking", d.peaking),
            edge = x.i("edge", d.edge).coerceIn(0, 3),
            accent = x.i("accent", d.accent) or (0xFF shl 24),
            output = x.i("output", d.output).coerceIn(0, 3),
            guide = x.i("guide", d.guide).coerceIn(0, 3),
            corner = x.i("corner", d.corner).coerceIn(0, 32),
            glassLevel = x.i("glassLevel", d.glassLevel).coerceIn(0, 100),
            shutterSound = x.b("shutterSound", d.shutterSound),
            recSound = x.b("recSound", d.recSound),
            infoPreview = x.b("infoPreview", d.infoPreview),
            mirrorFront = x.b("mirrorFront", d.mirrorFront),
            uiSize = x.i("uiSize", d.uiSize).coerceIn(0, 3)
        )
    }

    private fun toMap(s: AppSettings): LinkedHashMap<String, Any> = linkedMapOf(
        "theme" to s.theme.name, "grid" to s.grid, "timer" to s.timer, "png" to s.png, "raw" to s.raw,
        "lang" to s.lang, "audioMeter" to s.audioMeter, "mic" to s.mic, "front" to s.front,
        "resHeight" to s.resHeight, "fps" to s.fps, "mode" to s.mode.name,
        "photoKey" to s.photoKey, "geotag" to s.geotag, "lowLight" to s.lowLight, "glass" to s.glass,
        "nr" to s.nr, "stab" to s.stab, "bitrate" to s.bitrate, "hevc" to s.hevc,
        "volShutter" to s.volShutter, "level" to s.level, "histogram" to s.histogram,
        "zebra" to s.zebra, "peaking" to s.peaking, "edge" to s.edge, "accent" to s.accent,
        "output" to s.output, "guide" to s.guide,
        "corner" to s.corner, "glassLevel" to s.glassLevel, "shutterSound" to s.shutterSound,
        "recSound" to s.recSound, "infoPreview" to s.infoPreview, "mirrorFront" to s.mirrorFront, "uiSize" to s.uiSize
    )

    fun load(): AppSettings = parse(PrefSrc(p))

    fun save(s: AppSettings) {
        val e = p.edit()
        for ((k, v) in toMap(s)) {
            when (v) {
                is Boolean -> e.putBoolean(k, v)
                is Int -> e.putInt(k, v)
                is String -> e.putString(k, v)
            }
        }
        e.apply()
    }

    /** Teks JSON untuk ekspor pengaturan. */
    fun toJson(s: AppSettings): String {
        val j = JSONObject()
        j.put("app", "Veyra")
        j.put("version", 1)
        for ((k, v) in toMap(s)) j.put(k, v)
        return j.toString(2)
    }

    /** Baca JSON impor; null bila bukan file pengaturan Veyra. */
    fun fromJson(text: String): AppSettings? = try {
        val j = JSONObject(text)
        if (j.optString("app") != "Veyra") null else parse(JsonSrc(j))
    } catch (e: Exception) {
        null
    }
}
