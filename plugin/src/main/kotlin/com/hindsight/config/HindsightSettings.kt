package com.hindsight.config

import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.service
import com.intellij.util.xmlb.XmlSerializerUtil

/**
 * Persistent, application-level preferences. Plain (non-secret) fields only.
 * Secrets go in [HindsightSecrets] via `PasswordSafe`.
 */
@Service(Service.Level.APP)
@State(name = "Hindsight", storages = [Storage("hindsight.xml")])
class HindsightSettings : PersistentStateComponent<HindsightSettings.State> {

    class State {
        var displayName: String = System.getProperty("user.name") ?: "you"
        var supabaseUrl: String = ""
        var syncEnabled: Boolean = true
        var includeDiffBodies: Boolean = false
        var warnThreshold: Double = 0.70
        var semanticThreshold: Double = 0.72
        var toolWindowDefaultScope: String = "CURRENT_TASK"
    }

    private var state: State = State()

    override fun getState(): State = state
    override fun loadState(fromStorage: State) {
        XmlSerializerUtil.copyBean(fromStorage, state)
    }

    companion object {
        @JvmStatic fun getInstance(): HindsightSettings = service()
    }
}
