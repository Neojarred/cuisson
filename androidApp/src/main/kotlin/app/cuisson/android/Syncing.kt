package app.cuisson.android

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import app.cuisson.data.SyncException
import app.cuisson.data.SyncFolder
import app.cuisson.data.SyncProblem
import app.cuisson.domain.RecipeId
import app.cuisson.sync.WebDavFolder
import app.cuisson.sync.normalAddress
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

internal data class SyncStatus(
    /** Where Cuisson syncs to, or null when it does not. */
    val address: String? = null,
    val user: String = "",
    val running: Boolean = false,
    val last: Long? = null,
    val problem: SyncProblem? = null,
    /** True from a Connect that did not work until one that does, so the form stays to be put right. */
    val settingUp: Boolean = false,
    /** A certificate nobody has accepted, waiting for the user to say whose it is. */
    val certificate: String? = null,
    /** True when another certificate had been accepted for this NAS before. */
    val changed: Boolean = false,
    /** Recipes kept twice by the last exchanges, until the user has seen it. */
    val copies: Int = 0,
    /** Pictures the NAS finds too large. */
    val tooLarge: Int = 0,
)

/**
 * When to sync, and what came of it.
 *
 * On opening Cuisson, on leaving it, and when asked. Nothing runs while the app is closed: a
 * change is already safe on the phone, and it goes out the next time.
 */
internal object Syncing {

    private val state = MutableStateFlow(SyncStatus())
    val status: StateFlow<SyncStatus> = state

    /** The recipe open in the editor, which sync leaves alone. See LibrarySync. */
    @Volatile
    var editing: RecipeId? = null

    /** Swapped in tests, which have neither a NAS nor, on the JVM, a phone's key store. */
    var sealer: Sealer = KeystoreSealer
    var reach: (Nas, NasConnection) -> SyncFolder = { nas, connection ->
        WebDavFolder(connection.client, nas.address, nas.user, nas.password.orEmpty())
    }

    /** An exchange with the NAS already remembered, or with [joining], which is not yet. */
    private data class Wish(val joining: Nas? = null)

    // All of these are only touched while holding this object.
    private var job: Job? = null
    private var next: Wish? = null
    private var waiting: Wish? = null
    private var unasked: Wish? = null

    /** Reads what is remembered. Cheap enough to call whenever the app comes forward. */
    fun look(context: Context) {
        val nas = NasStore(context, sealer).load()
        val last = if (nas == null) null else Cuisson.sync(context).lastSynced()
        state.update {
            it.copy(
                address = nas?.address, user = nas?.user.orEmpty(), last = last,
                problem = if (nas != null && nas.password == null) SyncProblem.REFUSED else it.problem,
            )
        }
    }

    fun now(context: Context) {
        // Somebody may have left to look up the fingerprint they are being asked about.
        if (state.value.certificate != null) return
        if (NasStore(context, sealer).load()?.password != null) ask(context, Wish())
    }

    /**
     * Holds on to a NAS to connect to while Android asks its question, which can take the screen
     * down and up again. [carryOn] goes ahead with it. False when that is no address at all.
     */
    fun prepare(address: String, user: String, password: String): Boolean {
        val whole = normalAddress(address)
        if (whole == null) state.update { it.copy(problem = SyncProblem.BAD_ADDRESS, certificate = null) }
        synchronized(this) { unasked = whole?.let { Wish(Nas(it, user.trim(), password)) } }
        return whole != null
    }

    /** Connects to what was prepared, or syncs when nothing was. */
    fun carryOn(context: Context) {
        val wish = synchronized(this) { unasked.also { unasked = null } }
        if (wish != null) ask(context, wish) else now(context)
    }

    /** The user said the certificate shown is their NAS's, so whatever it stopped goes on. */
    fun accept(context: Context) {
        val certificate = state.value.certificate ?: return
        val wish = synchronized(this) { waiting.also { waiting = null } } ?: return
        if (wish.joining != null) return ask(context, Wish(wish.joining.copy(certificate = certificate)))
        val store = NasStore(context, sealer)
        store.load()?.takeIf { it.password != null }?.let { store.save(it.copy(certificate = certificate)) }
        ask(context, wish)
    }

    fun distrust() {
        synchronized(this) { waiting = null }
        state.update { it.copy(certificate = null) }
    }

    fun sawCopies() = state.update { it.copy(copies = 0) }

    fun stop(context: Context) = synchronized(this) {
        job?.cancel()
        job = null
        next = null
        waiting = null
        unasked = null
        NasStore(context, sealer).forget()
        state.value = SyncStatus()
    }

    /**
     * One at a time, and what is asked for meanwhile comes after. An edit made while the first
     * was under way is not in it.
     */
    private fun ask(context: Context, wish: Wish) {
        val app = context.applicationContext
        synchronized(this) {
            if (next?.joining == null || wish.joining != null) next = wish
            state.update { it.copy(running = true, problem = null, certificate = null) }
            if (job == null) job = Cuisson.background.launch {
                while (true) {
                    val turn = synchronized(Syncing) {
                        ensureActive()
                        next.also { next = null } ?: run {
                            job = null
                            state.update { it.copy(running = false) }
                            return@launch
                        }
                    }
                    exchange(app, turn)
                }
            }
        }
    }

    /** Writes down what happened, unless the user pressed Stop in the meantime. */
    private suspend fun tell(write: () -> Unit) {
        val here = currentCoroutineContext()
        synchronized(this) { here.ensureActive(); write() }
    }

    private suspend fun exchange(context: Context, wish: Wish) {
        val store = NasStore(context, sealer)
        val known = store.load()
        val same = wish.joining == null || wish.joining.address == known?.address
        val nas = wish.joining?.let { if (same) it.copy(certificate = it.certificate ?: known?.certificate) else it }
            ?: known?.takeIf { it.password != null } ?: return
        val connection = NasConnection(nas.certificate, plain = nas.address.startsWith("http://"))
        try {
            val folder = reach(nas, connection)
            val sync = Cuisson.sync(context)
            if (wish.joining != null) {
                sync.connect(folder)
                // Remembered only now, when it is known to work.
                tell {
                    store.save(nas)
                    state.update { it.copy(address = nas.address, user = nas.user, settingUp = false) }
                }
            }
            val report = sync.sync(folder, System.currentTimeMillis(), receive = Cuisson.mayWrite(context))
            tell {
                state.update {
                    it.copy(last = sync.lastSynced(), problem = null, copies = it.copies + report.copies, tooLarge = report.tooLarge)
                }
            }
            ImageStore(context).sweep {
                Cuisson.repository(context).all().flatMap { listOfNotNull(it.imagePath, it.userImagePath) + it.pagePhotos.map { page -> page.path } }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            val problem = (error as? SyncException)?.problem ?: SyncProblem.OTHER
            val certificate = connection.refused.takeIf { problem == SyncProblem.UNTRUSTED }
            tell {
                waiting = wish.takeIf { certificate != null }
                state.update {
                    it.copy(
                        problem = problem,
                        certificate = certificate,
                        // It had been connected before, with this certificate or a better one.
                        changed = known != null && same,
                        settingUp = it.settingUp || wish.joining != null && store.load()?.address != nas.address,
                    )
                }
            }
        } finally {
            connection.client.close()
        }
    }

    /** New with Android 17, where nothing at home can be reached until the user agrees. */
    const val LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"

    fun mayReachHome(context: Context): Boolean =
        Build.VERSION.SDK_INT < 37 || context.checkSelfPermission(LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED
}
