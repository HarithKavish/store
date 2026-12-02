package com.harithkavish.store.update

import android.content.Context
import android.content.Intent
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Every install Store is running, for the whole process, so it carries on when the screen
 * goes away.
 *
 * - Up to [PARALLEL] apps download at once, like Google Play. A slot is held only while
 *   downloading: an install waiting on its dialog does not hold up the next download.
 * - Store updates itself last, after every other install has finished, because installing
 *   it ends this process.
 * - Android's confirmation dialogs queue in [confirmations]; the screen shows one at a time.
 */
object Installs {

    const val PARALLEL = 3

    /**
     * How long to wait for a committed session's final status. A dialog the user cancels or
     * backs out of ends at once: Android's installer reports STATUS_FAILURE_ABORTED. Only a
     * dialog never shown or never answered (the user left Store) runs into this limit.
     * Store's own update waits behind such an install until then.
     */
    private const val RESULT_TIMEOUT_MS = 30 * 60 * 1000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val downloadSlots = Semaphore(PARALLEL)
    private val lock = Any()
    private val jobs = mutableMapOf<String, Job>()
    private val results = ConcurrentHashMap<Int, CompletableDeferred<SessionResult>>()

    private val _states = MutableStateFlow<Map<String, InstallState>>(emptyMap())
    /** slug -> state, for every app with an install under way. */
    val states: StateFlow<Map<String, InstallState>> = _states.asStateFlow()

    private val _confirmations = MutableStateFlow<List<PendingConfirmation>>(emptyList())
    val confirmations: StateFlow<List<PendingConfirmation>> = _confirmations.asStateFlow()

    private val _batch = MutableStateFlow<BatchProgress?>(null)
    /** Progress of the current group of installs; null when none is running. */
    val batch: StateFlow<BatchProgress?> = _batch.asStateFlow()

    private val _outcomes = MutableSharedFlow<InstallOutcome>(extraBufferCapacity = 32)
    val outcomes: SharedFlow<InstallOutcome> = _outcomes.asSharedFlow()

    /** Starts installing [requests]; any app already under way is left alone. */
    fun start(context: Context, requests: List<InstallRequest>) {
        val app = context.applicationContext
        val self = app.packageName
        synchronized(lock) {
            val fresh = InstallPlan.order(requests, self).filter { jobs[it.slug]?.isActive != true }
            if (fresh.isEmpty()) return
            _batch.update { it?.copy(total = it.total + fresh.size) ?: BatchProgress(0, fresh.size) }
            for (request in fresh) {
                setState(request.slug, InstallState.Queued)
                // Store replaces itself only after every install already started has ended.
                val before = if (request.packageName == self) jobs.values.toList() else emptyList()
                jobs[request.slug] = scope.launch {
                    before.joinAll()
                    install(app, request)
                }
            }
        }
    }

    /** The next confirmation to show, removed from the queue; null when none is waiting. */
    fun takeNextConfirmation(): PendingConfirmation? {
        var taken: PendingConfirmation? = null
        _confirmations.update { queue ->
            taken = queue.firstOrNull()
            if (queue.isEmpty()) queue else queue.drop(1)
        }
        return taken
    }

    /** The screen opened [sessionId]'s dialog itself (its Confirm button), so the queue must not. */
    fun dropConfirmation(sessionId: Int) {
        _confirmations.update { queue -> queue.filterNot { it.sessionId == sessionId } }
    }

    internal fun onNeedsConfirmation(slug: String, sessionId: Int, intent: Intent) {
        setState(slug, InstallState.NeedsConfirmation(sessionId, intent))
        _confirmations.update { queue ->
            if (queue.any { it.sessionId == sessionId }) queue else queue + PendingConfirmation(slug, sessionId, intent)
        }
    }

    internal fun onFinished(slug: String, sessionId: Int, result: SessionResult) {
        _confirmations.update { queue -> queue.filterNot { it.sessionId == sessionId } }
        val waiting = results.remove(sessionId)
        if (waiting != null) {
            waiting.complete(result)
        } else {
            // A result for a session this process did not start (Store was restarted while
            // Android waited on the user): report it, so an open screen refreshes.
            clearState(slug)
            _outcomes.tryEmit(InstallOutcome(slug, slug, result))
        }
    }

    private suspend fun install(context: Context, request: InstallRequest) {
        val installer = ApkInstaller(context)
        var sessionId = -1
        val result = try {
            val done = CompletableDeferred<SessionResult>()
            downloadSlots.withPermit {
                sessionId = installer.createSession(request)
                results[sessionId] = done
                installer.download(sessionId, request) { bytes, total ->
                    setState(request.slug, InstallState.Downloading(bytes, total))
                }
                setState(request.slug, InstallState.Installing)
                installer.commit(sessionId, request.slug)
            }
            withTimeoutOrNull(RESULT_TIMEOUT_MS) { done.await() } ?: SessionResult.Unknown
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (sessionId >= 0) installer.abandon(sessionId)
            SessionResult.Failed(e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName)
        } finally {
            if (sessionId >= 0) results.remove(sessionId)
        }
        synchronized(lock) {
            jobs.remove(request.slug)
            clearState(request.slug)
            _batch.update { batch ->
                val next = batch?.copy(done = batch.done + 1)
                if (next == null || next.done >= next.total) null else next
            }
        }
        _outcomes.tryEmit(InstallOutcome(request.slug, request.name, result))
    }

    private fun setState(slug: String, state: InstallState) {
        _states.update { it + (slug to state) }
    }

    private fun clearState(slug: String) {
        _states.update { it - slug }
    }
}
