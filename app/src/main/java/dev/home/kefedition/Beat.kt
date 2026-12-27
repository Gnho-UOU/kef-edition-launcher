package dev.home.kefedition

import android.media.audiofx.Visualizer
import kotlin.math.hypot

/** How strong the bass is that the TV is playing now. It reads levels only; nothing is recorded or kept. */
class Beat {
    private var ear: Visualizer? = null
    private val bands = ByteArray(SIZE)

    fun start() {
        if (ear != null) return
        ear = try {
            Visualizer(0).apply { captureSize = SIZE; scalingMode = Visualizer.SCALING_MODE_AS_PLAYED; enabled = true }
        } catch (e: RuntimeException) { // no permission, or this TV does not offer it
            android.util.Log.i("KefEdition", "no sound levels: $e")
            null
        }
    }

    fun stop() { ear?.release(); ear = null }

    /** 0 to 1. */
    fun bass(): Float {
        if (ear?.getFft(bands) != Visualizer.SUCCESS) return 0f
        var sum = 0f
        for (i in 1..3) sum += hypot(bands[2 * i].toFloat(), bands[2 * i + 1].toFloat()) // about 45 to 150 Hz
        return (sum / 3 / 128).coerceIn(0f, 1f)
    }

    private companion object { const val SIZE = 1024 }
}
