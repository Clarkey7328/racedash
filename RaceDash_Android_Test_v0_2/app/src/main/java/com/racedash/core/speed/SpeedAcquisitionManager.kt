package com.racedash.core.speed

import kotlin.math.abs

enum class SpeedSource { ECU_OBD, SUBARU_SSM, ABS, GPS, NONE }

data class SpeedState(
    val displayedKph: Double?,
    val source: SpeedSource,
    val rawEcuKph: Double?,
    val calibratedEcuKph: Double?,
    val gpsKph: Double?,
    val calibrationFactor: Double,
    val calibrationSamples: Int,
    val gpsAvailable: Boolean
)

/**
 * ECU-first speed selection and GPS comparison/calibration.
 * Call update with timestamps from the actual data collectors.
 */
class SpeedAcquisitionManager(initialCalibrationFactor: Double = 1.0) {
    private var factor = initialCalibrationFactor.coerceIn(0.85, 1.15)
    private val ratios = ArrayDeque<Double>()
    private var prevEcu: Double? = null
    private var prevGps: Double? = null
    private var prevTime: Long? = null

    fun setCalibrationFactor(value: Double) {
        factor = value.coerceIn(0.85, 1.15)
        ratios.clear()
    }
    fun resetCalibration() { factor = 1.0; ratios.clear() }
    fun calibrationFactor() = factor

    fun update(
        nowMs: Long,
        ecuKph: Double?, ecuTimestampMs: Long?,
        gpsKph: Double?, gpsAccuracyM: Double?, gpsTimestampMs: Long?,
        ssmKph: Double? = null, ssmTimestampMs: Long? = null,
        absWheelSpeedsKph: List<Double> = emptyList(), absTimestampMs: Long? = null
    ): SpeedState {
        fun fresh(ts: Long?, maxAge: Long) = ts != null && nowMs - ts in 0..maxAge
        val ecu = ecuKph?.takeIf { it in 0.0..300.0 && fresh(ecuTimestampMs, 2000) }
        val gps = gpsKph?.takeIf { it in 0.0..300.0 && fresh(gpsTimestampMs, 3000) }
        val ssm = ssmKph?.takeIf { it in 0.0..300.0 && fresh(ssmTimestampMs, 2000) }
        val absSpeed = absWheelSpeedsKph.filter { it in 0.0..300.0 }
            .takeIf { it.isNotEmpty() && fresh(absTimestampMs, 2000) }?.average()

        if (ecu != null && gps != null && gpsAccuracyM != null && gpsAccuracyM <= 5.0 &&
            ecu >= 20.0 && gps >= 20.0) {
            val pe = prevEcu
            val pg = prevGps
            val pt = prevTime
            if (pe != null && pg != null && pt != null) {
                val dt = nowMs - pt
                if (dt in 250..2000 && abs(ecu - pe) <= 1.5 && abs(gps - pg) <= 1.5) {
                    val ratio = gps / ecu
                    if (ratio in 0.85..1.15) {
                        ratios.addLast(ratio)
                        while (ratios.size > 15) ratios.removeFirst()
                        if (ratios.size >= 10) factor = median(ratios.toList()).coerceIn(0.85, 1.15)
                    }
                } else ratios.clear()
            }
            prevEcu = ecu; prevGps = gps; prevTime = nowMs
        } else {
            prevEcu = null; prevGps = null; prevTime = null
        }

        val calibrated = ecu?.times(factor)
        val (display, source) = when {
            calibrated != null -> calibrated to SpeedSource.ECU_OBD
            ssm != null -> ssm to SpeedSource.SUBARU_SSM
            absSpeed != null -> absSpeed to SpeedSource.ABS
            gps != null -> gps to SpeedSource.GPS
            else -> null to SpeedSource.NONE
        }
        return SpeedState(display, source, ecu, calibrated, gps, factor, ratios.size, gps != null)
    }

    private fun median(v: List<Double>): Double {
        val s = v.sorted(); val m = s.size / 2
        return if (s.size % 2 == 0) (s[m - 1] + s[m]) / 2 else s[m]
    }
}
