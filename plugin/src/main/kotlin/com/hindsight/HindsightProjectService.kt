package com.hindsight

import com.hindsight.attempts.AttemptDeriver
import com.hindsight.attempts.CheckpointManager
import com.hindsight.events.EventBus
import com.hindsight.events.EventWriter
import com.hindsight.events.hooks.DocumentEditHook
import com.hindsight.events.hooks.FileSystemChangeHook
import com.hindsight.events.hooks.TestRunHook
import com.hindsight.events.hooks.VcsHook
import com.hindsight.retrieval.RemoteQuery
import com.hindsight.retrieval.SemanticQuery
import com.hindsight.retrieval.StructuredQuery
import com.hindsight.store.Db
import com.hindsight.store.Migrations
import com.hindsight.store.repositories.*
import com.hindsight.store.types.*
import com.hindsight.summarize.OpenAIClient
import com.hindsight.summarize.SummarizerJob
import com.hindsight.sync.OutboxProcessor
import com.hindsight.sync.ProjectIdentity
import com.hindsight.sync.SupabaseClient
import com.hindsight.sync.SyncWorker
import com.hindsight.tasks.TaskManager
import com.hindsight.warn.WarningManager
import com.hindsight.config.HindsightSettings
import com.intellij.execution.testframework.sm.runner.SMTRunnerEventsListener
import com.intellij.openapi.Disposable
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.thisLogger
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.project.Project
import git4idea.repo.GitRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.nio.file.Path
import java.nio.file.Paths

/**
 * Project-scoped integration point. Owns the DB + repositories + derivation
 * machinery + task manager + hooks + summarizer + warning subsystem.
 * Everything per-project lives here; app-level things live in [HindsightAppService].
 */
@Service(Service.Level.PROJECT)
class HindsightProjectService(private val project: Project) : Disposable {
    private val log = thisLogger()
    private val lock = Any()

    private val ioScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    @Volatile private var _projectId: ProjectId? = null
    @Volatile private var _db: Db? = null
    @Volatile private var hooksInstalled: Boolean = false

    val projectId: ProjectId
        get() = _projectId ?: synchronized(lock) {
            _projectId ?: deriveProjectId().also { _projectId = it }
        }

    val db: Db
        get() = _db ?: synchronized(lock) {
            _db ?: openDb(projectId).also { _db = it }
        }

    val dbPath: Path get() = db.path

    private val repos: Repos by lazy { Repos(db) }

    val eventBus: EventBus by lazy { EventBus() }

    private val openAILazy: Lazy<OpenAIClient> = lazy { OpenAIClient() }
    val openAI: OpenAIClient get() = openAILazy.value

    val summarizer: SummarizerJob by lazy {
        SummarizerJob(ioScope, openAI, repos.attempts, repos.fileTouches, repos.outcomes, repos.events)
    }

    val eventWriter: EventWriter by lazy {
        val deriver = AttemptDeriver(
            db = db,
            tasks = repos.tasks,
            attempts = repos.attempts,
            events = repos.events,
            fileTouches = repos.fileTouches,
            outcomes = repos.outcomes,
            onAttemptClosed = { attemptId -> summarizer.enqueue(attemptId) }
        )
        EventWriter(db, deriver, repos.events, eventBus)
    }

    val taskManager: TaskManager by lazy {
        TaskManager(
            projectId = projectId,
            branchProvider = { currentGitBranch() },
            tasks = repos.tasks,
            writer = eventWriter
        )
    }

    val checkpointManager: CheckpointManager by lazy { CheckpointManager(project) }

    val structuredQuery: StructuredQuery by lazy {
        StructuredQuery(repos.attempts, repos.fileTouches, repos.outcomes)
    }

    val semanticQuery: SemanticQuery by lazy { SemanticQuery(repos.attempts) }

    private val supabaseClientLazy: Lazy<SupabaseClient> = lazy { SupabaseClient() }
    private val supabaseClient: SupabaseClient get() = supabaseClientLazy.value

    val remoteQuery: RemoteQuery by lazy { RemoteQuery(supabaseClient, projectId) }

    val outboxProcessor: OutboxProcessor by lazy {
        OutboxProcessor(
            outbox = repos.syncOutbox,
            tasks = repos.tasks,
            attempts = repos.attempts,
            fileTouches = repos.fileTouches,
            outcomes = repos.outcomes,
            client = supabaseClient,
            projectIdProvider = { projectId },
            projectNameProvider = { project.name },
            repoUrlProvider = { gitRemoteUrl() },
            displayNameProvider = { HindsightSettings.getInstance().state.displayName }
        )
    }

    val syncWorker: SyncWorker by lazy { SyncWorker(ioScope, outboxProcessor) }

    val warningManager: WarningManager by lazy {
        WarningManager(
            project = project,
            scope = ioScope,
            projectId = projectId,
            structuredQuery = structuredQuery,
            semanticQuery = semanticQuery,
            remoteQuery = remoteQuery,
            openAI = openAI
        )
    }

    fun initialize() {
        db
        if (hooksInstalled) return
        installHooks()
        summarizer.start()
        syncWorker.start()
        eventBus.subscribe(warningManager)
        eventBus.subscribe { _ -> syncWorker.onEntityChanged() }
        hooksInstalled = true
    }

    fun openAttempt(taskId: TaskId): Attempt? = repos.attempts.findOpenByTask(taskId)

    fun attemptFiles(attemptId: AttemptId) = repos.fileTouches.listByAttempt(attemptId)

    /** UI helpers — read-only views onto the repositories. */
    fun listAttemptsForProject(limit: Int = 100): List<Attempt> =
        repos.attempts.listByProject(projectId, limit)

    fun countPendingEmbeddings(): Int =
        repos.attempts.countByEmbeddingState(listOf(EmbeddingState.PENDING, EmbeddingState.FAILED))

    fun currentOngoingTask(): Task? = repos.tasks.findOngoingByProject(projectId)

    fun countEventsForTask(taskId: TaskId): Int = repos.events.listByTask(taskId).size

    fun rewriteLastEditActor(toAgent: Boolean): Boolean {
        val task = repos.tasks.findOngoingByProject(projectId) ?: return false
        val event = repos.events.findLatestEdit(task.id) ?: return false
        val newActor =
            if (toAgent) "agent:${event.actor.removePrefix("agent:").ifBlank { "unknown" }}"
            else com.hindsight.config.HindsightSettings.getInstance().state.displayName
        if (newActor == event.actor) return false
        repos.events.setActor(event.id, newActor)
        return true
    }

    private fun installHooks() {
        val busConn = project.messageBus.connect(this)

        // 1. Document-level edits (in-editor typing, debounced 5s). Misses tool-driven
        //    writes-to-disk — that's what FileSystemChangeHook covers below.
        val docHook = DocumentEditHook(project, this)
        EditorFactory.getInstance().eventMulticaster.addDocumentListener(docHook, this)

        // 2. VFS-level writes — catches Codex / Claude / any agent that writes
        //    directly to disk instead of via IntelliJ's Document API.
        val vfsHook = FileSystemChangeHook(project)
        busConn.subscribe(com.intellij.openapi.vfs.VirtualFileManager.VFS_CHANGES, vfsHook)

        // 3. Test runs (Jest, Vitest, pytest, JUnit via SMTRunner)
        val testHook = TestRunHook(project)
        busConn.subscribe(SMTRunnerEventsListener.TEST_STATUS, testHook)

        // 4. Git repo state changes (commits, branch switches)
        val vcsHook = VcsHook(project)
        busConn.subscribe(GitRepository.GIT_REPO_CHANGE, vcsHook)

        log.info("Hindsight hooks installed for project ${project.name}.")
    }

    private fun deriveProjectId(): ProjectId {
        val normalizedRemote = gitRemoteUrl()?.let(ProjectIdentity::normalizeGitRemote)
        val seed = normalizedRemote ?: project.basePath ?: project.name
        val id = ProjectIdentity.deriveProjectId(seed)
        val source = if (normalizedRemote != null) "git-remote" else "project-path"
        log.info("Hindsight project_id=${id.value} (seed: $source)")
        return id
    }

    private fun gitRemoteUrl(): String? = try {
        git4idea.repo.GitRepositoryManager.getInstance(project)
            .repositories.firstOrNull()
            ?.remotes?.firstOrNull()
            ?.firstUrl
    } catch (_: NoClassDefFoundError) {
        null
    } catch (_: Throwable) {
        null
    }

    internal fun currentGitBranch(): String? = try {
        git4idea.repo.GitRepositoryManager.getInstance(project)
            .repositories.firstOrNull()
            ?.currentBranchName
    } catch (_: Throwable) {
        null
    }

    private fun openDb(id: ProjectId): Db {
        val dbHash = ProjectIdentity.projectDbHash(id)
        val path: Path = Paths.get(System.getProperty("user.home"), ".hindsight", "$dbHash.db")
        val db = Db(path)
        db.open()
        Migrations.applyAll(db)
        log.info("Hindsight DB ready at $path")
        return db
    }

    override fun dispose() {
        synchronized(lock) {
            if (openAILazy.isInitialized()) runCatching { openAILazy.value.close() }
            if (supabaseClientLazy.isInitialized()) runCatching { supabaseClientLazy.value.close() }
            _db?.close()
            _db = null
        }
        ioScope.cancel()
        log.info("Hindsight project service disposed.")
    }

    companion object {
        @JvmStatic fun getInstance(project: Project): HindsightProjectService = project.service()
    }

    private class Repos(db: Db) {
        val syncOutbox = SyncOutboxRepository(db)
        val tasks = TaskRepository(db, syncOutbox)
        val attempts = AttemptRepository(db, syncOutbox)
        val events = EventRepository(db)        // events are not projected to Supabase
        val artifacts = ArtifactRepository(db)  // artifacts sync only when diff-bodies opted in (Stage 7+)
        val fileTouches = FileTouchRepository(db, syncOutbox)
        val outcomes = OutcomeRepository(db, syncOutbox)
        val taskLinks = TaskLinkRepository(db)  // local-only
    }
}
