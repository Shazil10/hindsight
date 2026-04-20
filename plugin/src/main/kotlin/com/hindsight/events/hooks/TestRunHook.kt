package com.hindsight.events.hooks

import com.hindsight.HindsightProjectService
import com.hindsight.store.types.*
import com.intellij.execution.testframework.sm.runner.SMTRunnerEventsListener
import com.intellij.execution.testframework.sm.runner.SMTestProxy
import com.intellij.openapi.project.Project

/**
 * Spec §2.5 — subscribes to the IntelliJ Platform test runner framework (SMTRunner),
 * which covers Jest / Vitest / Mocha in WebStorm, pytest in PyCharm, JUnit in IDEA, etc.
 *
 * Writes one `test_run` event when the suite finishes.
 */
class TestRunHook(private val project: Project) : SMTRunnerEventsListener {

    private var suiteStartMs: Long = 0
    private val failing = mutableListOf<String>()
    private var passed: Int = 0
    private var failed: Int = 0
    private var framework: String = "unknown"

    override fun onTestingStarted(testsRoot: SMTestProxy.SMRootTestProxy) {
        suiteStartMs = System.currentTimeMillis()
        failing.clear()
        passed = 0
        failed = 0
        framework = testsRoot.presentation ?: "unknown"
    }

    override fun onTestFinished(test: SMTestProxy) {
        when {
            test.isPassed -> passed++
            else -> { failed++; failing += testId(test) }
        }
    }

    override fun onTestFailed(test: SMTestProxy) {
        // counted in onTestFinished via test.isPassed == false
    }

    override fun onTestingFinished(testsRoot: SMTestProxy.SMRootTestProxy) {
        val duration = System.currentTimeMillis() - suiteStartMs
        val svc = HindsightProjectService.getInstance(project)
        val task = svc.taskManager.currentOrStart(source = "human", actor = "system")

        svc.eventWriter.writeNew(
            taskId = task.id,
            kind = EventKind.TEST_RUN,
            actor = "system",
            payload = EventPayload.TestRun(
                framework = framework,
                passed = passed,
                failed = failed,
                failing = failing.toList(),
                durationMs = duration
            )
        )
    }

    override fun onTestsCountInSuite(count: Int) {}
    override fun onTestStarted(test: SMTestProxy) {}
    override fun onTestIgnored(test: SMTestProxy) {}
    override fun onSuiteStarted(suite: SMTestProxy) {}
    override fun onSuiteFinished(suite: SMTestProxy) {}
    override fun onSuiteTreeNodeAdded(testProxy: SMTestProxy) {}
    override fun onSuiteTreeStarted(suite: SMTestProxy) {}
    override fun onCustomProgressTestsCategory(categoryName: String?, testCount: Int) {}
    override fun onCustomProgressTestStarted() {}
    override fun onCustomProgressTestFinished() {}
    override fun onCustomProgressTestFailed() {}

    private fun testId(test: SMTestProxy): String {
        val cls = test.parent?.name?.takeIf { it.isNotBlank() }
        val name = test.name
        return if (cls != null) "$cls::$name" else name
    }
}
