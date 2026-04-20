package com.hindsight

import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity

/**
 * Runs once per project on IDE start. Forces Hindsight's project service to
 * open its DB and apply migrations so the file shows up at
 * `~/.hindsight/<project_hash>.db` immediately — makes smoke testing obvious.
 */
class HindsightProjectActivity : ProjectActivity {
    override suspend fun execute(project: Project) {
        HindsightProjectService.getInstance(project).initialize()
    }
}
