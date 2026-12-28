package com.mindinventory.autobot.service

import com.mindinventory.autobot.automation.session.SessionStatus
import kotlinx.coroutines.flow.MutableStateFlow

/** In-process link between the session service, the UI and the accessibility service. */
object SessionBus {
    val running = MutableStateFlow(false)
    val status = MutableStateFlow(SessionStatus())

    /** Set only while a session is running. */
    @Volatile var stop: ((String) -> Unit)? = null
    @Volatile var emergencyStop: (() -> Unit)? = null
}
