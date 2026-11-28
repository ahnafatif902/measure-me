package com.measureme.app.ui.screens

/**
 * Pure math behind the result screen's measuring tape: the scale's top, the
 * axis labels for each display unit, and the Y fraction for any physical
 * height. No Compose or Android types, it runs in the JVM unit-test source
 * set, so the label positions and the marker mapping are proven before the
 * screen is ever rendered.
 *
 * The tape is always the same physical ruler: 0 cm at the bottom, [cmMaxTop]
 * at the top. The unit toggle changes which labels sit on that ruler, never
 * where anything physically is, 1 ft is at 30.48 cm, 6 ft at 182.88 cm, and
 * the measurement marker is at the measured height in both modes.
 */
internal object RulerScale {

    const val CM_PER_FOOT = 30.48

    /** One axis label: what it says, and the physical cm mark it sits at. */
    data class Label(val text: String, val cm: Double)

    /**
     * Scale top: the measured height plus headroom for the reading pill,
     * rounded up to the next 50 cm; never below 200 cm so ordinary people get
     * the same tape. The +50 cm is the pill's above-the-marker span, so on an
     * ordinary adult the marker sits far enough down the tape that the pill
     * never rides over the tape's start (the topmost tick stays clear).
     */
    fun cmMaxTop(heightCm: Int): Int {
        val needed = maxOf(heightCm + 50, 200)
        return ((needed + 49) / 50) * 50
    }

    /**
     * The fraction of the tape's height (from the top) for a physical [cm]
     * value on a tape whose top is [cmTop]: Canvas Y grows downward, so the
     * bottom (0 cm) is 1.0 and the top (cmTop cm) is 0.0.
     */
    fun fractionFromTop(cm: Double, cmTop: Int): Float = (1.0 - cm / cmTop).toFloat()

    /** Metric labels: every 50 cm from 50 up, excluding the bottom edge. */
    fun cmLabels(cmTop: Int): List<Label> =
        (50..cmTop step 50).map { Label(it.toString(), it.toDouble()) }

    /**
     * Imperial labels: whole feet exactly at their physical marks, never
     * converted centimetre landmarks. 200 cm of tape gives 1–6 ft
     * (30.48 … 182.88 cm); a taller scale gives more.
     */
    fun ftLabels(cmTop: Int): List<Label> {
        val maxWholeFeet = (cmTop / CM_PER_FOOT).toInt()
        return (1..maxWholeFeet).map { n -> Label("$n ft", n * CM_PER_FOOT) }
    }
}
