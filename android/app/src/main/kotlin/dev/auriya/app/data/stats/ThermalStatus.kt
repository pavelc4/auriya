package dev.auriya.app.data.stats

enum class ThrottlingStatus { ACTIVE, INACTIVE, UNAVAILABLE }

fun Boolean?.throttlingStatus(): ThrottlingStatus = when (this) {
    true -> ThrottlingStatus.ACTIVE
    false -> ThrottlingStatus.INACTIVE
    null -> ThrottlingStatus.UNAVAILABLE
}

fun Thermal.throttlingStatus(): ThrottlingStatus = when {
    throttling?.cpu_throttled == true || throttling?.gpu_throttled == true -> ThrottlingStatus.ACTIVE
    throttling?.cpu_throttled == false && throttling.gpu_throttled == false -> ThrottlingStatus.INACTIVE
    else -> ThrottlingStatus.UNAVAILABLE
}

fun Thermal.maxTemperatureC(): Float? =
    listOfNotNull(cpu_c, gpu_c, battery_c).filter { it.isFinite() }.maxOrNull()

fun Float?.thermalThresholdC(): Float? = this?.takeIf { it.isFinite() && it > 0f && it < 150f }

fun Thermal.headroomC(): Float? = listOfNotNull(
    thresholdMargin(cpu_c, throttling?.cpu_threshold_c),
    thresholdMargin(gpu_c, throttling?.gpu_threshold_c),
).minOrNull()

fun Thermal.thresholdProgress(): Float? = listOfNotNull(
    thresholdRatio(cpu_c, throttling?.cpu_threshold_c),
    thresholdRatio(gpu_c, throttling?.gpu_threshold_c),
).maxOrNull()

private fun thresholdMargin(temperature: Float?, threshold: Float?): Float? {
    val limit = threshold.thermalThresholdC() ?: return null
    return temperature?.takeIf { it.isFinite() }?.let { (limit - it).coerceAtLeast(0f) }
}

private fun thresholdRatio(temperature: Float?, threshold: Float?): Float? {
    val limit = threshold.thermalThresholdC() ?: return null
    return temperature?.takeIf { it.isFinite() }?.let { (it / limit).coerceIn(0f, 1f) }
}
