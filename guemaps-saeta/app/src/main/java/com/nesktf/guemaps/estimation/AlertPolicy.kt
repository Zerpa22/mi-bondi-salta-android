package com.nesktf.guemaps.estimation

enum class ArrivalAlertStage(
    val triggerMaxSeconds: Long,
    val rearmMinSeconds: Long,
    val label: String
) {
    FIFTEEN_MINUTES(
        triggerMaxSeconds = 960L,   // ~15 min (up to 16 min)
        rearmMinSeconds = 1140L,    // 19 min hysteresis margin
        label = "15 minutos"
    ),
    FIVE_MINUTES(
        triggerMaxSeconds = 330L,   // ~5 min (up to 5m 30s)
        rearmMinSeconds = 450L,     // 7m 30s hysteresis margin
        label = "5 minutos"
    ),
    ARRIVING_SOON(
        triggerMaxSeconds = 120L,   // 1–2 min (up to 2 min)
        rearmMinSeconds = 210L,     // 3m 30s hysteresis margin
        label = "1–2 minutos"
    )
}

data class AlertDecision(
    val stageToTrigger: ArrivalAlertStage? = null,
    val rearmedStages: Set<ArrivalAlertStage> = emptySet(),
    val activeTriggeredStages: Set<ArrivalAlertStage> = emptySet(),
    val suppressedReason: String? = null
)

/**
 * Manages 15 min, 5 min, and 1–2 min arrival notification thresholds with:
 * - Strict deduplication (no repeated alerts while oscillating near a threshold)
 * - GPS jump tolerance (requires consecutive confirmation on sudden ETA drops or low confidence)
 * - Smart re-arming when ETA grows past hysteresis margins, bus loops around, or tracked bus changes
 */
class AlertPolicy(
    private val abruptDropThresholdSeconds: Long = 240L,
    private val requiredJumpConfirmations: Int = 2,
    private val requiredRearmConfirmations: Int = 2,
    private val newTripDistanceJumpMeters: Double = 1500.0
) {
    private val triggeredStages = mutableSetOf<ArrivalAlertStage>()
    private var lastBusInterno: String? = null
    private var lastEtaSeconds: Long? = null
    private var lastDistanceMeters: Double? = null

    private var pendingStage: ArrivalAlertStage? = null
    private var pendingConfirmations: Int = 0

    private val rearmStreaks = mutableMapOf<ArrivalAlertStage, Int>()

    fun getTriggeredStages(): Set<ArrivalAlertStage> = triggeredStages.toSet()

    fun evaluate(estimate: ArrivalEstimate): AlertDecision {
        if (estimate.confidence == EstimationConfidence.NONE) {
            resetPending()
            return AlertDecision(
                activeTriggeredStages = triggeredStages.toSet(),
                suppressedReason = "no_confidence"
            )
        }

        val rearmedNow = mutableSetOf<ArrivalAlertStage>()
        val currentEta = estimate.estimatedSecondsRemaining
        val currentDist = estimate.distanceAlongRouteMeters

        // 1. Detect tracked bus switch or bus starting a new loop trip
        val busChanged = lastBusInterno != null && lastBusInterno != estimate.busInterno
        val newTripDetected = !busChanged &&
            lastDistanceMeters != null &&
            currentDist != null &&
            (currentDist - lastDistanceMeters!!) >= newTripDistanceJumpMeters

        if (busChanged || newTripDetected) {
            resetPending()
            rearmStreaks.clear()
            if (currentEta != null) {
                for (stage in triggeredStages.toList()) {
                    if (currentEta >= stage.rearmMinSeconds) {
                        triggeredStages.remove(stage)
                        rearmedNow.add(stage)
                    }
                }
            } else if (newTripDetected) {
                rearmedNow.addAll(triggeredStages)
                triggeredStages.clear()
            }
            lastEtaSeconds = null
        }

        lastBusInterno = estimate.busInterno
        if (currentDist != null) {
            lastDistanceMeters = currentDist
        }

        // Only APPROACHING and ARRIVED statuses can emit arrival alerts
        if (estimate.approachStatus != ApproachStatus.APPROACHING &&
            estimate.approachStatus != ApproachStatus.ARRIVED
        ) {
            resetPending()
            if (estimate.approachStatus == ApproachStatus.PASSED_OR_MOVING_AWAY) {
                rearmStreaks.clear()
            }
            return AlertDecision(
                rearmedStages = rearmedNow,
                activeTriggeredStages = triggeredStages.toSet(),
                suppressedReason = "status_${estimate.approachStatus.name.lowercase()}"
            )
        }

        if (currentEta == null) {
            resetPending()
            return AlertDecision(
                rearmedStages = rearmedNow,
                activeTriggeredStages = triggeredStages.toSet(),
                suppressedReason = "eta_unavailable"
            )
        }

        // 2. Hysteresis-based re-arming when ETA genuinely increases well past fired thresholds
        for (stage in ArrivalAlertStage.entries) {
            if (triggeredStages.contains(stage)) {
                if (currentEta >= stage.rearmMinSeconds && estimate.confidence != EstimationConfidence.LOW) {
                    val count = (rearmStreaks[stage] ?: 0) + 1
                    rearmStreaks[stage] = count
                    if (count >= requiredRearmConfirmations) {
                        triggeredStages.remove(stage)
                        rearmStreaks.remove(stage)
                        rearmedNow.add(stage)
                    }
                } else {
                    rearmStreaks.remove(stage)
                }
            }
        }

        // 3. Pick the single most urgent applicable stage for current ETA
        val candidateStage = selectMostUrgentStage(currentEta, estimate)
        if (candidateStage == null || triggeredStages.contains(candidateStage)) {
            resetPending()
            lastEtaSeconds = currentEta
            return AlertDecision(
                rearmedStages = rearmedNow,
                activeTriggeredStages = triggeredStages.toSet(),
                suppressedReason = if (candidateStage == null) "outside_thresholds" else "already_triggered"
            )
        }

        // 4. Anti-jump filter: require consecutive confirmation on abrupt ETA drops or low confidence
        val prevEta = lastEtaSeconds
        val isAbruptDrop = prevEta != null && (prevEta - currentEta) > abruptDropThresholdSeconds
        val isLowConfidence = estimate.confidence == EstimationConfidence.LOW
        val needsConfirmation = isAbruptDrop || isLowConfidence

        lastEtaSeconds = currentEta

        if (needsConfirmation) {
            if (pendingStage == candidateStage ||
                (pendingStage != null && candidateStage.triggerMaxSeconds <= pendingStage!!.triggerMaxSeconds)
            ) {
                pendingConfirmations++
            } else {
                pendingStage = candidateStage
                pendingConfirmations = 1
            }

            if (pendingConfirmations < requiredJumpConfirmations) {
                return AlertDecision(
                    rearmedStages = rearmedNow,
                    activeTriggeredStages = triggeredStages.toSet(),
                    suppressedReason = "awaiting_jump_confirmation"
                )
            }
        }

        // 5. Fire candidate stage and consume all coarser tiers so they never duplicate later
        resetPending()
        for (stage in ArrivalAlertStage.entries) {
            if (stage.triggerMaxSeconds >= candidateStage.triggerMaxSeconds) {
                triggeredStages.add(stage)
                rearmStreaks.remove(stage)
            }
        }

        return AlertDecision(
            stageToTrigger = candidateStage,
            rearmedStages = rearmedNow,
            activeTriggeredStages = triggeredStages.toSet()
        )
    }

    fun reset() {
        triggeredStages.clear()
        lastBusInterno = null
        lastEtaSeconds = null
        lastDistanceMeters = null
        resetPending()
        rearmStreaks.clear()
    }

    private fun resetPending() {
        pendingStage = null
        pendingConfirmations = 0
    }

    private fun selectMostUrgentStage(
        etaSeconds: Long,
        estimate: ArrivalEstimate
    ): ArrivalAlertStage? {
        return when {
            etaSeconds <= ArrivalAlertStage.ARRIVING_SOON.triggerMaxSeconds -> {
                // Guard against premature 1-2 min alert when route distance is implausibly far with low confidence
                val dist = estimate.distanceAlongRouteMeters
                if (estimate.confidence == EstimationConfidence.LOW && dist != null && dist > 1500.0) {
                    ArrivalAlertStage.FIVE_MINUTES
                } else {
                    ArrivalAlertStage.ARRIVING_SOON
                }
            }
            etaSeconds <= ArrivalAlertStage.FIVE_MINUTES.triggerMaxSeconds -> ArrivalAlertStage.FIVE_MINUTES
            etaSeconds <= ArrivalAlertStage.FIFTEEN_MINUTES.triggerMaxSeconds -> ArrivalAlertStage.FIFTEEN_MINUTES
            else -> null
        }
    }
}
