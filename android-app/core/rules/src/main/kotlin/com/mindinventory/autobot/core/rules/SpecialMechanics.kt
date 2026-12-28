package com.mindinventory.autobot.core.rules

import com.mindinventory.autobot.core.models.BoardState
import com.mindinventory.autobot.core.models.Edge
import com.mindinventory.autobot.core.models.SpecialType

enum class VerificationStatus { REQUIRES_VERIFICATION, VERIFIED }

/** Extension point for hearts, spiders, beetles and power-ups. */
interface SpecialMechanic {
    val type: SpecialType
    val status: VerificationStatus

    /** Where the rule is documented. Must be non-blank for a verified mechanic. */
    val documentation: String

    /** Adjusts the state that standard rules produced for [move]. */
    fun afterMove(before: BoardState, move: Edge, after: BoardState): BoardState
}

/** Only documented, verified mechanics can be enabled. None ship with the app. */
class MechanicRegistry {
    private val enabled = LinkedHashMap<SpecialType, SpecialMechanic>()

    fun enable(mechanic: SpecialMechanic) {
        check(mechanic.status == VerificationStatus.VERIFIED && mechanic.documentation.isNotBlank()) {
            "${mechanic.type} is not documented and verified"
        }
        enabled[mechanic.type] = mechanic
    }

    fun isEnabled(type: SpecialType): Boolean = type in enabled

    fun apply(before: BoardState, move: Edge, after: BoardState): BoardState =
        enabled.values.fold(after) { state, m -> m.afterMove(before, move, state) }
}
