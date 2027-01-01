package com.harithkavish.store.update

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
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
    /** When each app was last committed, on the clock Android's own limit uses. */
    private val committedAt = ConcurrentHashMap<String, Long>()
    private val approvals = ConcurrentHashMap<Int, CompletableDeferred<Approval>>()
    /** Committed sessions this process was given Android's dialog for. */
    private val asked: MutableSet<Int> = ConcurrentHashMap.newKeySet()

    /** The users' chance to call off a second try, by slug. */
    private val stops = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
    /** Shortened by tests. */
    internal var silentGapMs = InstallPlan.SILENT_GAP_MS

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

    /** The answer to a question asked before the download. */
    internal fun onApproval(sessionId: Int, approval: Approval) {
        // With nobody waiting, Store was restarted meanwhile; it abandons such sessions as it starts.
        approvals[sessionId]?.complete(approval)
    }

    /** This phone's installer cannot show the up-front dialog: carry on and ask at the end. */
    fun skipApproval(sessionId: Int) = onApproval(sessionId, Approval.UNAVAILABLE)

    /** Calls off an install that is [InstallState.Finishing]. */
    fun stop(slug: String) {
        // The download may still have to end first; the button says so meanwhile.
        if (stops[slug]?.complete(Unit) == true) setState(slug, InstallState.Queued)
    }

    internal fun onNeedsConfirmation(slug: String, sessionId: Int, intent: Intent, beforeDownload: Boolean) {
        if (!beforeDownload) asked += sessionId
        setState(slug, InstallState.NeedsConfirmation(sessionId, intent, beforeDownload))
        _confirmations.update { queue ->
            if (queue.any { it.sessionId == sessionId }) queue else queue + PendingConfirmation(slug, sessionId, intent, beforeDownload)
        }
    }

    /**
     * Android reports an install it ended itself exactly like the user's no. Only an install
     * that is still waited for here, and never led to a dialog, is known not to be one.
     */
    internal fun tellApart(sessionId: Int, result: SessionResult): SessionResult =
        if (!asked.remove(sessionId) && result == SessionResult.Cancelled && results.containsKey(sessionId)) SessionResult.Unasked
        else result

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
        val upFront = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && installer.asksUpFront(request)
        var result = attempt(installer, request, upFront)
        // The APK carries another name than the catalogue: start over, asking at the end.
        if (upFront && InstallPlan.isApprovalMismatch(result)) {
            setState(request.slug, InstallState.Queued)
            result = attempt(installer, request, askUpFront = false)
        }
        // Android ended a silent update without asking anyone. Likely what the owner saw on
        // 2027-01-01 (not reproduced): the first tap on Update did nothing, the second brought
        // Android's question. Ask it now, for the tap already made.
        if (!upFront && result == SessionResult.Unasked) {
            val said = InstallNotes.of(context, request.slug)
            setState(request.slug, InstallState.Queued)
            result = attempt(installer, request, askUpFront = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
            if (result == SessionResult.Installed) InstallNotes.keep(context, request.slug, said?.let { "Worked the second time. First: $it" })
        }
        // Seen on the owner's phone (2026-12-24): Play Protect asked about a file it had not
        // seen, the user picked "Install without scanning", and the silent update still ended
        // there. Go through with it here instead of leaving the user to tap Update again. The
        // second try is checked by Play Protect like the first, so a refusal still stands.
        if (result == SessionResult.Blocked && installer.installsSilently(request.packageName)) {
            result = secondTry(installer, request)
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

    /**
     * Downloads again, then commits only once Android will take it silently again: any sooner
     * and it would ask the user a second question. Stopping it counts as the user's no.
     */
    private suspend fun secondTry(installer: ApkInstaller, request: InstallRequest): SessionResult {
        val firstCommitAt = committedAt[request.slug] ?: SystemClock.uptimeMillis()
        val stop = CompletableDeferred<Unit>()
        stops[request.slug] = stop
        setState(request.slug, InstallState.Finishing)
        return try {
            attempt(installer, request, askUpFront = false, quiet = true) {
                val wait = InstallPlan.waitForSilent(firstCommitAt, SystemClock.uptimeMillis(), silentGapMs)
                if (wait > 0) withTimeoutOrNull(wait) { stop.await() }
                stops.remove(request.slug)
                !stop.isCompleted
            }
        } finally {
            stops.remove(request.slug)
        }
    }

    /**
     * One install, from a new session to its final status. [quiet] leaves the shown state alone
     * while downloading. [mayCommit] is asked once the download is in; false ends it there.
     */
    private suspend fun attempt(
        installer: ApkInstaller,
        request: InstallRequest,
        askUpFront: Boolean,
        quiet: Boolean = false,
        mayCommit: suspend () -> Boolean = { true }
    ): SessionResult {
        var sessionId = -1
        return try {
            sessionId = installer.createSession(request)
            if (askUpFront) {
                when (askFirst(installer, sessionId, request)) {
                    Approval.GRANTED -> setState(request.slug, InstallState.Queued)
                    Approval.DECLINED -> {
                        installer.abandon(sessionId)
                        return SessionResult.Cancelled
                    }
                    Approval.UNAVAILABLE -> {
                        // A session that has asked cannot go back to not having asked.
                        installer.abandon(sessionId)
                        setState(request.slug, InstallState.Queued)
                        return attempt(installer, request, askUpFront = false)
                    }
                }
            }
            val done = CompletableDeferred<SessionResult>()
            results[sessionId] = done
            downloadSlots.withPermit {
                installer.download(sessionId, request) { bytes, total ->
                    if (!quiet) setState(request.slug, InstallState.Downloading(bytes, total))
                }
            }
            if (!mayCommit()) {
                installer.abandon(sessionId)
                return SessionResult.Cancelled
            }
            setState(request.slug, InstallState.Installing)
            committedAt[request.slug] = SystemClock.uptimeMillis()
            installer.commit(sessionId, request.slug)
            withTimeoutOrNull(RESULT_TIMEOUT_MS) { done.await() } ?: SessionResult.Unknown
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (sessionId >= 0) installer.abandon(sessionId)
            SessionResult.Failed(e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName)
        } finally {
            if (sessionId >= 0) results.remove(sessionId)
        }
    }

    /** Asks the user before the download and waits for the answer. Holds no download slot. */
    private suspend fun askFirst(installer: ApkInstaller, sessionId: Int, request: InstallRequest): Approval {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return Approval.UNAVAILABLE
        val answer = CompletableDeferred<Approval>()
        approvals[sessionId] = answer
        return try {
            installer.requestApproval(sessionId, request)
            // Never answered: treat it as a no rather than download something unasked.
            withTimeoutOrNull(RESULT_TIMEOUT_MS) { answer.await() } ?: Approval.DECLINED
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            Approval.UNAVAILABLE
        } finally {
            approvals.remove(sessionId)
            dropConfirmation(sessionId)
        }
    }

    private fun setState(slug: String, state: InstallState) {
        _states.update { it + (slug to state) }
    }

    private fun clearState(slug: String) {
        _states.update { it - slug }
    }
}
