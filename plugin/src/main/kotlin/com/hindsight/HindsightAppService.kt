package com.hindsight

import com.intellij.openapi.Disposable
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.thisLogger

/**
 * Application-level holder. Stage 1: lifecycle marker only.
 * Future stages: MCP subprocess handle, sync worker coroutine scope.
 */
@Service(Service.Level.APP)
class HindsightAppService : Disposable {
    private val log = thisLogger()

    init {
        log.info("Hindsight application service initialized.")
    }

    override fun dispose() {
        log.info("Hindsight application service disposed.")
    }

    companion object {
        @JvmStatic fun getInstance(): HindsightAppService = service()
    }
}
