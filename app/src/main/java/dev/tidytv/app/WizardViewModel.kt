package dev.tidytv.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.tidytv.app.data.KnownTv
import dev.tidytv.app.data.Store
import dev.tidytv.app.data.Trace
import dev.tidytv.app.net.Backend
import dev.tidytv.app.net.DemoBackend
import dev.tidytv.core.flow.Attempt
import dev.tidytv.core.flow.ConnectEvent
import dev.tidytv.core.flow.ConnectMachine
import dev.tidytv.core.flow.ConnectState
import dev.tidytv.core.flow.FoundTv
import dev.tidytv.core.flow.Mode
import dev.tidytv.core.flow.Step
import dev.tidytv.core.flow.TvKind
import dev.tidytv.core.flow.Wizard
import dev.tidytv.core.flow.WizardEvent
import dev.tidytv.core.flow.WizardReducer
import dev.tidytv.core.lists.AppLabels
import dev.tidytv.core.lists.Candidate
import dev.tidytv.core.lists.DebloatList
import dev.tidytv.core.lists.Group
import dev.tidytv.core.lists.Grouping
import dev.tidytv.core.lists.HomeApp
import dev.tidytv.core.lists.Launchers
import dev.tidytv.core.lists.ListCatalog
import dev.tidytv.core.lists.ListEntry
import dev.tidytv.core.lists.ModelMatcher
import dev.tidytv.core.lists.Protected
import dev.tidytv.core.ops.ActionLog
import dev.tidytv.core.ops.ActionRecord
import dev.tidytv.core.ops.ApkFetcher
import dev.tidytv.core.ops.DebloatOutcome
import dev.tidytv.core.ops.Debloater
import dev.tidytv.core.ops.Finisher
import dev.tidytv.core.ops.HandoverOutcome
import dev.tidytv.core.ops.LauncherHandover
import dev.tidytv.core.ops.PkgResult
import dev.tidytv.core.ops.isOff
import dev.tidytv.core.ops.removedByUs
import dev.tidytv.core.ops.RestoreOutcome
import dev.tidytv.core.ops.Restorer
import dev.tidytv.core.ops.TvConnectionLost
import dev.tidytv.core.ops.TvReader
import dev.tidytv.core.ops.TvShell
import dev.tidytv.core.ops.TvSnapshot
import dev.tidytv.core.ops.WraithCheck
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

data class TvSummary(val title: String, val model: String, val host: String, val serial: String, val sdk: Int, val release: String)

sealed interface BackupStatus {
    data object Running : BackupStatus
    data object Saved : BackupStatus
    data class Failed(val message: String) : BackupStatus
}

data class ReviewState(
    val backup: BackupStatus = BackupStatus.Running,
    val listTitle: String? = null,
    /** False: a similar model's list, not tested on this exact TV. */
    val exact: Boolean = false,
    val candidates: List<Candidate> = emptyList(),
    val selected: Set<String> = emptySet(),
    /** Installed apps the list mentions that TidyTV will always leave on. */
    val kept: List<String> = emptyList(),
    /** No list matches this TV: backup only, nothing to turn off. */
    val noList: Boolean = false,
    /** Installed apps other TVs' lists turn off, offered behind "Show more apps" when [candidates] is short. */
    val moreAvailable: List<Candidate> = emptyList(),
    /** The extra apps once "Show more apps" is tapped. All start unselected. */
    val extra: List<Candidate> = emptyList(),
    /** The All apps view, once opened: every app on the TV in tiers. Null while closed. */
    val all: AllAppsState? = null,
    /** How the picked apps go: false turns them off (default), true uninstalls them for the TV's user. */
    val uninstall: Boolean = false,
    /** Apps the owner installed that are picked: uninstalling them is permanent, so it's confirmed first. */
    val confirmPermanent: List<String> = emptyList(),
    /** This TV's own model name, to compare with [listTitle] when the list is for a similar model. */
    val yourTv: String? = null,
    /** Model, brand and Android version (never the serial or address), to send us when no list matches. */
    val tvDetails: String = "",
) {
    /** Few apps from this TV's own list: say so and offer the others instead of looking finished. */
    val fewFound get() = !noList && candidates.size < FEW && extra.isEmpty() && moreAvailable.isNotEmpty()

    companion object { const val FEW = 5 }
}

data class AllAppsState(
    val loading: Boolean = true,
    val rows: List<dev.tidytv.core.lists.AppRow> = emptyList(),
    val facts: Map<String, dev.tidytv.core.ops.AppFacts> = emptyMap(),
)

/** "Free up space": the TV's storage and the apps with the biggest caches. */
data class SpaceState(
    val loading: Boolean = true,
    val storage: dev.tidytv.core.ops.StorageFacts? = null,
    /** Package to cache MB, biggest first. */
    val topCache: List<Pair<String, Int>> = emptyList(),
    val clearing: Boolean = false,
    /** MB freed so far while a clear is running, read from the TV's live free space. */
    val progressMb: Int = 0,
    /** The per-app cache numbers are Android's last daily count, not live; false after a clear sets them to zero. */
    val estimated: Boolean = true,
    val message: RestoreUi.Finished? = null,
)

/** What the My TV hub shows under the TV's name: free storage and free memory, read when the hub opens. */
data class HubFacts(val freeStorageMb: Int? = null, val freeRamMb: Int? = null) {
    val any get() = freeStorageMb != null || freeRamMb != null
}

/** The Apps tile: every app on the TV, with one-tap turn off or uninstall on a single app. */
data class AppsState(
    val loading: Boolean = true,
    val rows: List<dev.tidytv.core.lists.AppRow> = emptyList(),
    val facts: Map<String, dev.tidytv.core.ops.AppFacts> = emptyMap(),
    /** The app whose sheet is open. */
    val open: String? = null,
    /** The app being changed right now. */
    val busy: String? = null,
    val message: RestoreUi.Finished? = null,
)

/** "Block ads": what Private DNS is set to, and what the person is being asked. */
data class AdsState(
    val loading: Boolean = true,
    val dns: dev.tidytv.core.ops.DnsState? = null,
    /** Private DNS needs Android 9 or newer. */
    val supported: Boolean = true,
    val busy: Boolean = false,
    /** Another Private DNS is set; this is the provider the person picked, waiting for "Replace it". */
    val confirmReplace: dev.tidytv.core.ops.AdBlockProvider? = null,
    val message: RestoreUi.Finished? = null,
)

data class TidyState(
    val order: List<Candidate> = emptyList(),
    val results: Map<String, PkgResult> = emptyMap(),
    val saving: Boolean = false,
    val reconnecting: Boolean = false,
    val stopReason: String? = null,
    val finished: Boolean = false,
) {
    val disabledCount get() = results.values.count { it.isOff }
}

data class DockApp(val pkg: String, val label: String)

enum class HomeAction { REPLACE_COPY, TURN_OFF_SETUP_APP, RETRY }

sealed interface HomeState {
    data class Offer(
        val options: List<DockApp> = emptyList(),
        val chosen: List<String> = emptyList(),
        val app: HomeApp = HomeApp.SIMPLE,
        /** Home screens this TV can run (the styled one needs Android 8). */
        val available: List<HomeApp> = listOf(HomeApp.SIMPLE),
        /** The Apple TV style home screen is already Home, so its look can be changed. */
        val styledIsHome: Boolean = false,
        /** One of TidyTV's home screens is Home now, so how to move and remove its apps is shown. */
        val ourHome: HomeApp? = null,
        /** The TV's home app isn't a known stock launcher: the offer shows a note, and the old home screen is never turned off. */
        val untested: Boolean = false,
    ) : HomeState
    data object Running : HomeState
    data class Problem(val message: String, val worried: Boolean, val action: HomeAction? = null, val rescue: List<String> = emptyList()) : HomeState
    data class Installed(val app: HomeApp = HomeApp.SIMPLE) : HomeState
    /** Projectivy's Play Store page is open on the TV; waiting for the owner to press Install. */
    data class WaitingForPlayStore(val app: HomeApp) : HomeState
    /** Picking a look for the Apple TV style home screen; [back] is where Back returns. */
    data class Look(val look: LookState, val back: HomeState? = null) : HomeState
}

/** The looks TidyTV ships for the Apple TV style home screen (cleanyourtv themes/, MIT). */
enum class LookId(val id: String, val title: String, val blurb: String) {
    CLASSIC("default", "Classic", "Black and simple, the way it comes."),
    AURORA("aurora", "Aurora", "A dark night sky with teal and violet light."),
    GLASS("glass", "Glass", "A frosted dock, soft light and a glow in each app's colour."),
    SCENES("scenes", "Scenes", "14 painted landscapes, a new one every hour."),
}

data class LookState(
    /** A look id, or "photo", while it's being put on the TV. */
    val applying: String? = null,
    /** The look set in this session. */
    val current: String? = null,
    /** Send the owner's photo at 4K instead of full HD. */
    val sharp: Boolean = false,
    val message: RestoreUi.Finished? = null,
)

/** Check my TV. [rebooting] is the reboot test's progress line, null when it isn't running. */
data class CheckState(
    val running: Boolean = false,
    val report: dev.tidytv.core.ops.CheckReport? = null,
    val retidying: Boolean = false,
    val repairingHome: Boolean = false,
    val rebooting: String? = null,
    val message: RestoreUi.Finished? = null,
)

/** Boot-loop rescue: keep trying a saved TV and put everything back as soon as it answers. */
data class RescueState(
    val tv: dev.tidytv.app.data.KnownTv? = null,
    val attempts: Int = 0,
    val restoring: Boolean = false,
    val result: RestoreUi.Finished? = null,
    val gaveUp: Boolean = false,
)

enum class DebugCheck { UNKNOWN, CHECKING, STILL_ON, OFF }

sealed interface RestoreUi {
    data object Idle : RestoreUi
    data class Running(val count: Int) : RestoreUi
    data class Finished(val message: String, val ok: Boolean) : RestoreUi
}

data class DoneState(
    val freedMb: Int? = null,
    val newHome: Boolean = false,
    val debugging: DebugCheck = DebugCheck.UNKNOWN,
    val records: List<ActionRecord> = emptyList(),
    val restore: RestoreUi = RestoreUi.Idle,
    /** Apps being turned back on one at a time (GitHub #2). */
    val turningOn: Set<String> = emptySet(),
    /** One line about the last single app, e.g. "Netflix is back on." */
    val turnOnNote: RestoreUi.Finished? = null,
    /** The clean-up finished but the TV's home app is untested, so no home screen was offered. */
    val homeUntested: Boolean = false,
)

/** One app on the TV's home screen, for the remote's Apps sheet. */
data class RemoteApp(val pkg: String, val component: String, val label: String)

data class RemoteState(
    val apps: List<RemoteApp> = emptyList(),
    /** The owner's pinned apps for the bar, in order; null until they change it (then the well-known apps lead). */
    val pinned: List<String>? = null,
    val loadingApps: Boolean = false,
    /** The link dropped; the remote is getting it back. */
    val reconnecting: Boolean = false,
    /** A picture of the TV's screen is being made. */
    val shotBusy: Boolean = false,
    /** The finished picture, waiting for the screen to share it; cleared once taken. */
    val shot: ByteArray? = null,
    val message: String? = null,
)

/** The apps on the remote's shortcut bar. */
fun RemoteState.bar(): List<RemoteApp> {
    val by = apps.associateBy { it.pkg }
    return dev.tidytv.core.lists.RemoteBar.bar(apps.map { it.pkg }, pinned).mapNotNull { by[it] }
}

/** Every app, pinned ones first. */
fun RemoteState.ordered(): List<RemoteApp> {
    val by = apps.associateBy { it.pkg }
    return dev.tidytv.core.lists.RemoteBar.order(apps.map { it.pkg }, pinned).mapNotNull { by[it] }
}

/** A file picked on the phone, opened lazily so big videos are never loaded into memory. */
class PickedFile(val name: String, val size: Long, val open: () -> java.io.InputStream)

enum class SendStatus { WAITING, SENDING, SENT, NO_SPACE, FAILED, CANCELLED }

data class SendItem(
    val id: Int, val name: String, val size: Long, val sent: Long = 0, val status: SendStatus = SendStatus.WAITING, val savedAs: String? = null,
    /** N TV Design: for an APK, what happened when it was installed on the TV (null for other files). */
    val installNote: String? = null,
    val installOk: Boolean? = null,
)

data class FilesState(
    val items: List<SendItem> = emptyList(),
    val freeBytes: Long? = null,
    val folder: dev.tidytv.core.ops.SendFolder = dev.tidytv.core.ops.SendFolder.DOWNLOAD,
) {
    val busy get() = items.any { it.status == SendStatus.SENDING || it.status == SendStatus.WAITING }
}

/** N TV Design: one free wallpaper from Lorem Picsum (photos from Unsplash): its id and photographer. */
data class WebWall(val id: String, val author: String)

/** N TV Design: the Wallpapers screen. */
data class WallState(
    /** Whether the glass home screen is on the TV (null while checking). */
    val installed: Boolean? = null,
    /** The wallpapers N TV Design keeps on the TV, in the order the home screen shows them. */
    val names: List<String> = emptyList(),
    val thumbs: Map<String, androidx.compose.ui.graphics.ImageBitmap> = emptyMap(),
    /** What is running now, e.g. "Sending 1 of 3…"; null when nothing is. */
    val busy: String? = null,
    val message: String? = null,
    val web: List<WebWall> = emptyList(),
    val webPage: Int = 0,
    val webLoading: Boolean = false,
    val webError: Boolean = false,
    /** The TV's screen size; wallpapers are cut to it. Full HD until the TV has been asked. */
    val tvW: Int = 1920,
    val tvH: Int = 1080,
    /** How often the wallpaper changes, a Walls.ROTATIONS key ("off" for one that stays). */
    val rotate: String = "off",
    /** The wallpapers that take turns (or the one that shows); empty means all of them. */
    val pick: List<String> = emptyList(),
    /** Changes to [rotate] or [pick] not yet saved on the TV. */
    val edited: Boolean = false,
) {
    /** Whether [name] takes its turn in the slideshow. */
    fun ticked(name: String) = pick.isEmpty() || name in pick

    /** The wallpaper on the TV when it doesn't change; null in a slideshow. */
    val showing: String? get() = if (rotate != "off") null else pick.firstOrNull { it in names } ?: names.firstOrNull()

    /** The ticked ones, in the order the TV shows them. */
    val turns: List<String> get() = names.filter { ticked(it) }
}

data class UiState(
    val wizard: Wizard = Wizard(),
    val connect: ConnectState = ConnectState.Scanning(),
    val tv: TvSummary? = null,
    val review: ReviewState = ReviewState(),
    val tidy: TidyState = TidyState(),
    val home: HomeState = HomeState.Offer(),
    val done: DoneState = DoneState(),
    /** A plain-language message for something that went wrong outside a specific step. */
    val problem: String? = null,
    /** Friendly names from the list notes, so the activity list reads like the review screen. */
    val labels: Map<String, String> = emptyMap(),
    /** A newer TidyTV on GitHub, shown as a banner on the Welcome screen. */
    val update: dev.tidytv.app.data.UpdateInfo? = null,
    /** TVs this phone has connected to, newest first, for one-tap reconnect on Welcome. */
    val savedTvs: List<dev.tidytv.app.data.KnownTv> = emptyList(),
    /** Saved TVs that answered a quick check on the network just now, by address. */
    val online: Set<String> = emptySet(),
    val remote: RemoteState = RemoteState(),
    val files: FilesState = FilesState(),
    val walls: WallState = WallState(),
    val check: CheckState = CheckState(),
    val space: SpaceState = SpaceState(),
    val ads: AdsState = AdsState(),
    val apps: AppsState = AppsState(),
    val hubFacts: HubFacts = HubFacts(),
    val rescue: RescueState = RescueState(),
    /** The real app icons read from the TV, as PNG files on the phone, by package. */
    val icons: Map<String, String> = emptyMap(),
)

/**
 * Drives the whole flow. The screens only read [ui] and call the public functions; every TV
 * change goes through core (Debloater, LauncherHandover, Restorer), one at a time ([tvLock]).
 */
class WizardViewModel(
    private val store: Store,
    private val trace: Trace,
    private val real: () -> Backend,
    private val demo: DemoBackend?,
    private val lists: () -> ListCatalog,
    private val launcherApk: (HomeApp) -> ByteArray?,
    /** Turns an APK fetched from the TV into a PNG of its icon; returns the file path. Android only. */
    private val iconFromApk: ((pkg: String, apk: ByteArray) -> String?)? = null,
    /** The app's own name from its APK (the same file as the icon). Android only. */
    private val labelFromApk: ((pkg: String, apk: ByteArray) -> String?)? = null,
    /** Once-a-day check for a newer release on GitHub. Null in tests. */
    private val updates: dev.tidytv.app.data.UpdateCheck? = null,
    /** A bundled look's files (assets/themes/<id>), or null when it isn't bundled. */
    private val looks: (String) -> dev.tidytv.core.ops.LookFiles? = { null },
    /** Shrinks a photo from the phone into a TV wallpaper. Android only. */
    private val photoWallpaper: (PickedFile, Boolean) -> dev.tidytv.app.data.WallpaperImage? = { _, _ -> null },
    /** Where photos are decoded and shrunk; tests pass their own. */
    private val imageWork: kotlinx.coroutines.CoroutineDispatcher = kotlinx.coroutines.Dispatchers.Default,
) : ViewModel() {
    private val _ui = MutableStateFlow(UiState())
    val ui: StateFlow<UiState> = _ui.asStateFlow()

    init {
        _ui.update { it.copy(savedTvs = runCatching { store.knownTvs() }.getOrDefault(emptyList()).sortedByDescending { t -> t.lastSeen }) }
        probeSaved()
        updates?.let { u ->
            viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                u.check()?.let { info -> _ui.update { it.copy(update = info) } }
            }
        }
    }

    /** "Not now" on the update banner: quiet until an even newer release. */
    fun dismissUpdate() {
        val v = _ui.value.update?.version ?: return
        _ui.update { it.copy(update = null) }
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) { updates?.dismiss(v) }
    }

    private var backend: Backend? = null
    private var shell: TvShell? = null
    private var snapshot: TvSnapshot? = null
    private var list: DebloatList? = null
    private var log: ActionLog? = null
    private var found: FoundTv? = null
    private val tvLock = Mutex()

    private var scanJob: Job? = null
    private var connectJob: Job? = null
    private var allowTimer: Job? = null

    // ---------- Wizard ----------

    private fun wizard(e: WizardEvent) {
        val before = _ui.value.wizard
        val next = WizardReducer.reduce(before, e) ?: return
        if (next == before) return
        trace.line("wizard ${before.step} -> ${next.step} (${e::class.simpleName})")
        _ui.update { it.copy(wizard = next) }
        if (before.step != next.step) onEnter(next.step, before.step)
    }

    private fun onEnter(step: Step, from: Step) {
        when (step) {
            Step.CONNECT -> pendingSaved?.let { saved -> pendingSaved = null; connect(ConnectEvent.Pick(saved)) } ?: connect(ConnectEvent.StartScan)
            Step.WELCOME -> disconnect()
            Step.DONE -> enterDone()
            Step.HOME_SCREEN -> enterHome()
            Step.HUB -> enterHub()
            Step.REVIEW -> if (from == Step.HUB) snapshot?.let(::prepareReview)
            Step.REMOTE -> enterRemote()
            Step.SEND_FILES -> enterFiles()
            Step.WALLPAPERS -> enterWallpapers()
            Step.CHECK -> recheck()
            Step.SPACE -> enterSpace()
            Step.ADS -> enterAds()
            Step.APPS -> loadApps()
            Step.RESCUE -> Unit
            else -> Unit
        }
    }

    fun choose(kind: dev.tidytv.core.flow.TvKind) = wizard(WizardEvent.Choose(kind))

    /**
     * "Connect a TV": an Android TV, straight to the scan once TidyTV has connected before. First time, the
     * get-ready steps show once. Fire TV, Samsung and LG are chosen from "Another kind of TV".
     */
    fun connectNew() {
        choose(dev.tidytv.core.flow.TvKind.ANDROID_TV)
        if (store.onboarded()) ready()
    }

    /** A quick, quiet check of which saved TVs answer on the network now, for the green dots on the first screen. */
    fun probeSaved() {
        val tvs = _ui.value.savedTvs.take(5)
        if (tvs.isEmpty()) return
        viewModelScope.launch {
            val b = runCatching { real() }.getOrNull() ?: return@launch
            val up = tvs.map { tv -> async { if (runCatching { b.portOpen(tv.host) }.getOrDefault(false)) tv.host else null } }.awaitAll().filterNotNull().toSet()
            _ui.update { it.copy(online = up) }
        }
    }
    fun restoreTapped() = wizard(WizardEvent.RestoreTapped)
    fun ready() = wizard(WizardEvent.Ready)
    fun startOver() = wizard(WizardEvent.StartOver)
    fun openTidy() = wizard(WizardEvent.OpenTidy)
    fun openRemote() = wizard(WizardEvent.OpenRemote)
    fun openFiles() = wizard(WizardEvent.OpenFiles)
    fun openWallpapers() = wizard(WizardEvent.OpenWallpapers)
    fun openHomeScreen() = wizard(WizardEvent.OpenHomeScreen)
    fun openRestore() = wizard(WizardEvent.OpenRestore)
    fun toHub() = wizard(WizardEvent.ToHub)
    fun openCheck() = wizard(WizardEvent.OpenCheck)
    fun openSpace() = wizard(WizardEvent.OpenSpace)
    fun openAds() = wizard(WizardEvent.OpenAds)
    fun openApps() = wizard(WizardEvent.OpenApps)

    private var pendingSaved: FoundTv? = null

    /** One tap on a saved TV: straight to connecting, no setup steps. The saved key means no Allow prompt. */
    fun connectSaved(tv: dev.tidytv.app.data.KnownTv) {
        pendingSaved = FoundTv(tv.host, name = tv.title, model = tv.model, legacyOpen = true)
        wizard(WizardEvent.ConnectSaved)
    }
    fun toDone() = wizard(WizardEvent.ToDone)
    fun dismissProblem() = _ui.update { it.copy(problem = null) }

    /** Returns false when Back should close the app. */
    fun back(): Boolean {
        val s = _ui.value
        if (s.wizard.step == Step.CONNECT && s.connect !is ConnectState.Scanning && s.connect !is ConnectState.Connected) {
            connect(ConnectEvent.Back); return true
        }
        if (s.wizard.step == Step.HOME_SCREEN && s.home is HomeState.Look) { closeLook(); return true }
        val next = WizardReducer.reduce(s.wizard, WizardEvent.Back) ?: return false
        wizard(WizardEvent.Back)
        return true
    }

    // ---------- Connect ----------

    fun connect(e: ConnectEvent) {
        val old = _ui.value.connect
        val new = ConnectMachine.reduce(old, e)
        if (new == old && e !is ConnectEvent.StartScan) return
        if (new::class != old::class) trace.line("connect ${old::class.simpleName} -> ${new::class.simpleName}")
        _ui.update { it.copy(connect = new) }

        if (new !is ConnectState.Scanning) scanJob?.cancel()
        if (new is ConnectState.Scanning && (e is ConnectEvent.StartScan || e is ConnectEvent.Back || old !is ConnectState.Scanning)) startScan()
        if (new is ConnectState.Connecting && (old !is ConnectState.Connecting || old.tv != new.tv)) startConnect(new.tv)
        if (new is ConnectState.Pairing && new.busy && !(old is ConnectState.Pairing && old.busy)) startPair(new.tv, (e as ConnectEvent.SubmitCode).code)
        if (new is ConnectState.PressAllow && old is ConnectState.Connecting) {
            allowTimer?.cancel()
            allowTimer = viewModelScope.launch { delay(30_000); connect(ConnectEvent.AllowRetryAvailable) }
        }
        if (new !is ConnectState.PressAllow) allowTimer?.cancel()
    }

    private fun startScan() {
        scanJob?.cancel()
        scanJob = viewModelScope.launch {
            launch { delay(3_500); connect(ConnectEvent.ScanDone) }
            demo?.let { d -> launch { d.scan().collect { connect(ConnectEvent.Found(it)) } } }
            withTimeoutOrNull(20_000) {
                runCatching { real().scan().collect { connect(ConnectEvent.Found(it)) } }
                    .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; trace.line("scan failed: ${it.message}") }
            }
        }
    }

    private fun backendFor(tv: FoundTv): Backend = if (demo != null && tv.host == DemoBackend.DEMO.host) demo else real()

    private fun startConnect(tv: FoundTv) {
        connectJob?.cancel()
        connectJob = viewModelScope.launch {
            val b = backendFor(tv)
            val link = b.connect(tv) { connect(ConnectEvent.AwaitingAllow) }
            if (link.attempt == Attempt.CONNECTED && link.shell != null) onLinked(b, tv, link.shell)
            connect(ConnectEvent.Result(link.attempt, link.message))
        }
    }

    private fun startPair(tv: FoundTv, code: String) {
        connectJob?.cancel()
        connectJob = viewModelScope.launch {
            val b = backendFor(tv)
            val link = b.pair(tv, code)
            if (link.attempt == Attempt.CONNECTED && link.shell != null) onLinked(b, tv, link.shell)
            connect(ConnectEvent.Result(link.attempt, link.message))
        }
    }

    private suspend fun onLinked(b: Backend, tv: FoundTv, s: TvShell) {
        backend = b
        shell = s
        found = tv
        // Right after "Allow" some TVs answer very slowly or drop the link once. A watchdog closes a link that says
        // nothing for 25 s (a blocked read can't be cancelled any other way), then it is reconnected and tried again.
        var current = s
        var snap: TvSnapshot? = null
        for (attempt in 1..5) {
            val watchdog = viewModelScope.launch { delay(SNAPSHOT_PATIENCE_MS); trace.line("no answer in ${SNAPSHOT_PATIENCE_MS / 1000} s, closing the link"); b.close(current) }
            snap = try {
                tvLock.withLock { TvReader.snapshot(current) }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                trace.line("snapshot try $attempt failed: $e")
                null
            } finally {
                watchdog.cancel()
            }
            if (snap != null || attempt == 5) break
            delay(3_000L * attempt)
            b.close(current)
            val link = b.connect(tv) {}
            if (link.attempt == Attempt.CONNECTED && link.shell != null) { current = link.shell; shell = current } else trace.line("reconnect for the snapshot: ${link.attempt}")
        }
        if (snap == null) {
            _ui.update { it.copy(problem = "Your TV connected but is slow to answer, so N TV Design couldn't read it. Keep the TV on and awake, then tap Connect again. If it keeps happening, tap Share logs.") }
            return
        }
        snapshot = snap
        log = store.actionLog(snap.info.serial)
        val summary = TvSummary(
            title = tv.name ?: snap.info.displayName, model = tv.model ?: snap.info.displayName, host = tv.host,
            serial = snap.info.serial, sdk = snap.info.sdk, release = snap.info.release,
        )
        store.remember(KnownTv(summary.serial, summary.title, summary.model, tv.host, System.currentTimeMillis()))
        store.markOnboarded()
        trace.line("tv ${snap.info.displayName} sdk ${snap.info.sdk} home ${snap.home}")
        _ui.update { it.copy(tv = summary) }
        val fire = snap.info.manufacturer.equals("Amazon", true) || snap.info.brand.equals("Amazon", true)
        loadLabels(snap)
        wizard(WizardEvent.Connected(fireOs = fire))
    }

    /** Restore mode skips the review, but the activity list should still use the list's names. */
    private fun loadLabels(snap: TvSnapshot) {
        val l = ModelMatcher.match(snap.info, lists().lists, installed = snap.installed).firstOrNull()?.list ?: return
        list = l
        val names = (l.entries + l.optional).associate { it.pkg to AppLabels.label(it.pkg, it.note) }
        _ui.update { it.copy(labels = it.labels + names) }
    }

    private fun disconnect() {
        scanJob?.cancel(); connectJob?.cancel(); allowTimer?.cancel()
        backend?.close(shell)
        shell = null
        snapshot = null
        remote?.close(); remote = null; remoteShell = null
        _ui.update { UiState(wizard = it.wizard, update = it.update, savedTvs = it.savedTvs, online = it.online) }
        probeSaved()
    }

    /**
     * Gets the session back after Wi-Fi blips. Tries the same address, then looks for the TV by
     * name in case the router gave it a new one. The saved key means no new Allow prompt.
     */
    private suspend fun reconnect(): Boolean {
        val b = backend ?: return false
        var tv = found ?: return false
        backend?.close(shell)
        shell = null
        trace.line("reconnecting to ${tv.host}")
        repeat(8) { attempt ->
            val link = b.connect(tv) {}
            if (link.attempt == Attempt.CONNECTED && link.shell != null) {
                shell = link.shell
                trace.line("reconnected after ${attempt + 1} tries")
                return true
            }
            if (attempt == 3 && tv.name != null) {
                val name = tv.name
                val moved = withTimeoutOrNull(6_000) { b.scan().first { f -> f.name == name && f.host != tv.host } }
                if (moved != null) { tv = tv.copy(host = moved.host); found = tv; trace.line("tv moved to ${tv.host}") }
            }
            delay(3_000)
        }
        trace.line("reconnect gave up")
        return false
    }

    // ---------- My TV hub ----------

    private fun enterHub() {
        viewModelScope.launch {
            // Two quick reads; anything the TV doesn't answer is simply not shown.
            val facts = withShell { s ->
                val freeKb = runCatching { dev.tidytv.core.ops.Parse.dfAvailableKb(s.run(dev.tidytv.core.ops.Commands.DF_DATA)) }.getOrNull()
                val ramKb = runCatching { dev.tidytv.core.ops.Parse.memAvailableKb(s.run(dev.tidytv.core.ops.Commands.MEMINFO)) }.getOrNull()
                HubFacts(freeKb?.let { (it / 1024).toInt() }, ramKb?.let { (it / 1024).toInt() })
            }
            if (facts != null) _ui.update { it.copy(hubFacts = facts) }
        }
        _ui.update { it.copy(done = it.done.copy(records = log?.records().orEmpty()), remote = RemoteState(apps = it.remote.apps, pinned = it.remote.pinned)) }
        _ui.update { it.copy(savedTvs = runCatching { store.knownTvs() }.getOrDefault(it.savedTvs).sortedByDescending { t -> t.lastSeen }) }
    }

    // ---------- Remote ----------

    private var remote: dev.tidytv.core.ops.Remote? = null
    private var remoteShell: TvShell? = null

    private fun remoteFor(s: TvShell): dev.tidytv.core.ops.Remote {
        if (remoteShell !== s) { remote?.close(); remote = dev.tidytv.core.ops.Remote(s); remoteShell = s }
        return remote!!
    }

    private fun enterRemote() {
        if (_ui.value.remote.apps.isNotEmpty()) return
        _ui.update { it.copy(remote = it.remote.copy(loadingApps = true)) }
        viewModelScope.launch {
            val apps = withRemote { r -> r.apps() }.orEmpty()
            val labels = _ui.value.labels
            val list = apps.map { a -> RemoteApp(a.pkg, a.component, labels[a.pkg] ?: AppLabels.label(a.pkg)) }.sortedBy { it.label.lowercase() }
            val saved = _ui.value.tv?.serial?.let { runCatching { store.pinnedApps(it) }.getOrNull() }
            _ui.update { it.copy(remote = it.remote.copy(apps = list, pinned = saved, loadingApps = false)) }
            fetchIcons(list.map { it.pkg })
        }
    }

    fun press(key: dev.tidytv.core.ops.RemoteKey) {
        viewModelScope.launch { withRemote { it.press(key) } }
    }

    /** Types into the focused field on the TV. Characters `input text` can't send are dropped and the user is told. */
    fun type(text: String) {
        if (dev.tidytv.core.ops.TextInput.unsupported(text)) {
            _ui.update { it.copy(remote = it.remote.copy(message = "Some characters (like emoji or accents) can't be typed on the TV and were left out.")) }
        }
        viewModelScope.launch { withRemote { it.type(text) } }
    }

    private fun setPinned(list: List<String>) {
        _ui.update { it.copy(remote = it.remote.copy(pinned = list)) }
        _ui.value.tv?.serial?.let { runCatching { store.savePinned(it, list) } }
    }

    /** Pin an app to the remote bar, or take it off. */
    fun togglePin(pkg: String) {
        val r = _ui.value.remote
        setPinned(dev.tidytv.core.lists.RemoteBar.toggle(r.apps.map { it.pkg }, r.pinned, pkg))
    }

    /** Move a pinned app earlier (-1) or later (+1) on the bar. */
    fun movePin(pkg: String, delta: Int) {
        val r = _ui.value.remote
        setPinned(dev.tidytv.core.lists.RemoteBar.move(r.apps.map { it.pkg }, r.pinned, pkg, delta))
    }

    fun launchApp(app: RemoteApp) {
        viewModelScope.launch { withRemote { it.launch(dev.tidytv.core.ops.TvApp(app.pkg, app.component)) } }
    }

    /** "Screenshot": what the TV is showing right now, handed to the phone's share sheet. */
    fun takeScreenshot() {
        if (_ui.value.remote.shotBusy) return
        _ui.update { it.copy(remote = it.remote.copy(shotBusy = true, message = null)) }
        viewModelScope.launch {
            val png = withRemoteShell { s -> dev.tidytv.core.ops.TvScreenshot.take(s) }
            trace.line("screenshot: ${png?.size ?: "none"}")
            _ui.update { it.copy(remote = it.remote.copy(shotBusy = false, shot = png,
                message = if (png == null) "The TV didn't give a picture. Some TVs block screenshots while a protected video plays." else null)) }
        }
    }

    fun screenshotShared() = _ui.update { it.copy(remote = it.remote.copy(shot = null)) }

    /** Runs [block] with the TV's shell under the lock, reconnecting once if the link dropped. */
    private suspend fun <T> withRemoteShell(block: suspend (TvShell) -> T): T? = withShell(block)

    fun dismissRemoteMessage() = _ui.update { it.copy(remote = it.remote.copy(message = null)) }

    /** Runs a remote action; on a dropped link, reconnects once (showing it) and tries again. */
    private suspend fun <T> withRemote(block: suspend (dev.tidytv.core.ops.Remote) -> T): T? {
        for (attempt in 0..1) {
            val s = shell ?: run {
                _ui.update { it.copy(remote = it.remote.copy(reconnecting = true)) }
                val ok = reconnect()
                _ui.update { it.copy(remote = it.remote.copy(reconnecting = false)) }
                if (ok) shell else null
            } ?: break
            try {
                return block(remoteFor(s))
            } catch (e: TvConnectionLost) {
                trace.line("remote: ${e.message}")
                remote?.close(); remote = null; remoteShell = null
                shell = null
            }
        }
        _ui.update { it.copy(remote = it.remote.copy(message = "The TV stopped answering. Check it's on and on the same network.")) }
        return null
    }

    // ---------- Check my TV ----------

    private fun runCheck() {
        val lg = log ?: return
        _ui.update { it.copy(check = it.check.copy(running = true)) }
        viewModelScope.launch {
            val report = withShell { s ->
                val snap = snapshot
                val serial = _ui.value.tv?.serial
                val l = list
                val listPkgs = l?.let { it.entries.map { e -> e.pkg } + it.optional.map { e -> e.pkg } }.orEmpty()
                val before = serial?.let { store.latestBackup(it) }?.packages?.toSet()
                dev.tidytv.core.ops.TvCheck(s, lg).run(listPkgs, before, snap?.liveProtected.orEmpty(), l?.keep.orEmpty())
            }
            trace.line("check: $report")
            _ui.update { it.copy(check = it.check.copy(running = false, report = report,
                message = if (report == null) RestoreUi.Finished("The TV stopped answering. Check it's on and on the same network.", ok = false) else it.check.message)) }
        }
    }

    /**
     * Some TVs (Haier and others) turn their own home screen back on at every restart, so Home goes back to Google's.
     * This puts TidyTV's home screen back as Home with the same careful handover as the first time, then checks again.
     */
    fun repairHome() {
        val app = _ui.value.check.report?.repairableHome ?: return
        val apk = launcherApk(app) ?: return
        val lg = log ?: return
        val sdk = _ui.value.tv?.sdk ?: 0
        if (_ui.value.check.repairingHome || _ui.value.check.running) return
        _ui.update { it.copy(check = it.check.copy(repairingHome = true, message = null)) }
        wizard(WizardEvent.Busy(true))
        viewModelScope.launch {
            val outcome = withShell { s -> LauncherHandover(s, lg, sleep = { _ -> delay(backend?.saveWaitMs ?: 0) }, app = app).run(apk, emptyList(), sdk) }
            trace.line("repair home (${app.name}): $outcome")
            val msg = when (outcome) {
                is HandoverOutcome.Done -> RestoreUi.Finished("Your home screen is back. If it goes back again after a restart, open Check my TV and tap Put my home screen back.", ok = true)
                null -> RestoreUi.Finished("The TV stopped answering. Check it's on, then try again.", ok = false)
                else -> RestoreUi.Finished("N TV Design couldn't put your home screen back this time. Open Home screen on My TV to try again, or share logs.", ok = false)
            }
            _ui.update { it.copy(check = it.check.copy(repairingHome = false, message = msg)) }
            wizard(WizardEvent.Busy(false))
            runCheck()
        }
    }

    /** Turns the voice assistant or a remote helper back on from Check my TV, then checks again. */
    fun turnOnRemoteHelper(pkg: String) {
        val lg = log ?: return
        if (_ui.value.check.running) return
        _ui.update { it.copy(check = it.check.copy(running = true)) }
        viewModelScope.launch {
            val outcome = withShell { s -> Restorer(s, lg).enableOnly(setOf(pkg)) }
            trace.line("turn on remote helper $pkg: $outcome")
            _ui.update { it.copy(check = it.check.copy(running = false)) }
            runCheck()
        }
    }

    /** Turns off again what a firmware update brought back, after a fresh backup, like any clean-up. */
    fun retidy() {
        val report = _ui.value.check.report ?: return
        val lg = log ?: return
        val snap = snapshot ?: return
        if (report.toTidy.isEmpty()) return
        wizard(WizardEvent.Busy(true))
        _ui.update { it.copy(check = it.check.copy(retidying = true, message = null)) }
        viewModelScope.launch {
            val outcome = withShell { s ->
                store.saveBackup(TvReader.backup(s, snap, System.currentTimeMillis()))
                val removed = lg.records().removedByUs()
                Debloater(s, lg, sleep = { delay(backend?.saveWaitMs ?: 0) })
                    .run(report.toTidy, snap.liveProtected, list?.keep.orEmpty(), remove = report.toTidy.filter { it in removed }.toSet())
            }
            trace.line("re-tidy: $outcome")
            val off = outcome?.results?.count { it.isOff } ?: 0
            _ui.update { it.copy(check = it.check.copy(retidying = false, message = when (outcome) {
                is dev.tidytv.core.ops.DebloatOutcome.Finished -> RestoreUi.Finished("Tidy again: $off ${if (off == 1) "app" else "apps"} turned off.", ok = true)
                is dev.tidytv.core.ops.DebloatOutcome.Stopped -> RestoreUi.Finished("Stopped: ${outcome.reason}", ok = false)
                else -> RestoreUi.Finished("The TV stopped answering. Check it's on, then try again.", ok = false)
            })) }
            wizard(WizardEvent.Busy(false))
            runCheck()
        }
    }

    /**
     * The reboot test: restart the TV, wait for it to come back (up to 3 min), then check that
     * everything TidyTV turned off is still off and Home is still right.
     */
    fun rebootTest() {
        val b = backend ?: return
        val tv = found ?: return
        wizard(WizardEvent.Busy(true))
        _ui.update { it.copy(check = it.check.copy(rebooting = "Restarting your TV…", message = null)) }
        viewModelScope.launch {
            shell?.let { s -> runCatching { tvLock.withLock { s.run(dev.tidytv.core.ops.Commands.REBOOT) } } }
            b.close(shell); shell = null
            trace.line("reboot test: restarting")
            delay(15_000)
            var back = false
            val deadline = 36 // 36 x 5 s = 3 minutes
            for (i in 1..deadline) {
                _ui.update { it.copy(check = it.check.copy(rebooting = "Waiting for your TV to start… ${(deadline - i) * 5 / 60 + 1} min left")) }
                val link = runCatching { b.connect(tv) {} }.getOrNull()
                if (link?.attempt == Attempt.CONNECTED && link.shell != null) { shell = link.shell; back = true; break }
                delay(5_000)
            }
            trace.line("reboot test: back=$back")
            if (back) runCatching { tvLock.withLock { shell?.let { s -> snapshot = TvReader.snapshot(s) } } }
            _ui.update { it.copy(check = it.check.copy(rebooting = null, message = if (back) null
                else RestoreUi.Finished("Your TV hasn't come back yet. Check it's on, then reconnect from the first screen.", ok = false))) }
            wizard(WizardEvent.Busy(false))
            if (back) runCheck()
        }
    }

    /** Runs [block] on the TV, reconnecting once if the link dropped. Null when the TV is gone. */
    private suspend fun <T> withShell(block: suspend (TvShell) -> T): T? {
        for (attempt in 0..1) {
            val s = shell ?: if (reconnect()) shell else null
            if (s == null) return null
            try {
                return tvLock.withLock { block(s) }
            } catch (e: TvConnectionLost) {
                trace.line("lost: ${e.message}")
                shell = null
            }
        }
        return null
    }

    // ---------- Rescue ----------

    private var rescueJob: Job? = null

    /**
     * For a TV stuck after a change: keep trying the saved TV every 5 s for up to 10 minutes, and the
     * moment it answers, turn everything TidyTV changed back on (the undo list on the TV is enough).
     */
    fun startRescue(saved: dev.tidytv.app.data.KnownTv) {
        wizard(WizardEvent.OpenRescue)
        rescueJob?.cancel()
        _ui.update { it.copy(rescue = RescueState(tv = saved)) }
        rescueJob = viewModelScope.launch {
            val ftv = FoundTv(saved.host, name = saved.title, model = saved.model, legacyOpen = true)
            val b = backendFor(ftv)
            for (i in 1..120) {
                _ui.update { it.copy(rescue = it.rescue.copy(attempts = i)) }
                val link = runCatching { b.connect(ftv) {} }.getOrNull()
                if (link?.attempt == Attempt.CONNECTED && link.shell != null) {
                    backend = b; shell = link.shell; found = ftv
                    val lg = store.actionLog(saved.serial)
                    log = lg
                    _ui.update { it.copy(rescue = it.rescue.copy(restoring = true)) }
                    val out = runCatching { tvLock.withLock { Restorer(link.shell, lg).run() } }.getOrNull()
                    trace.line("rescue: $out")
                    val msg = when (out) {
                        is RestoreOutcome.Done -> RestoreUi.Finished("Your TV answered and everything N TV Design changed is back on. Restart the TV if it still looks stuck.", ok = true)
                        is RestoreOutcome.Partial -> RestoreUi.Finished("${out.stillOff.size} apps wouldn't turn back on. Tap Try again.", ok = false)
                        else -> RestoreUi.Finished("The TV dropped off again. Tap Try again.", ok = false)
                    }
                    _ui.update { it.copy(rescue = it.rescue.copy(restoring = false, result = msg)) }
                    return@launch
                }
                delay(5_000)
            }
            _ui.update { it.copy(rescue = it.rescue.copy(gaveUp = true)) }
        }
    }

    /** Re-runs Check my TV (after the user fixed something on the TV). */
    fun recheck() {
        _ui.update { it.copy(check = it.check.copy(message = null)) }
        runCheck()
    }

    fun stopRescue() {
        rescueJob?.cancel()
        wizard(WizardEvent.Back)
    }

    // ---------- Send files ----------

    private var sendJob: Job? = null
    private var nextFileId = 0

    private fun enterFiles() {
        if (_ui.value.files.busy) return
        val saved = _ui.value.tv?.serial?.let { runCatching { store.sendFolder(it) }.getOrNull() }
        _ui.update { it.copy(files = it.files.copy(folder = dev.tidytv.core.ops.SendFolder.of(saved))) }
        viewModelScope.launch {
            val s = shell ?: return@launch
            val free = runCatching { tvLock.withLock { dev.tidytv.core.ops.FileSender(s).freeBytes() } }.getOrNull()
            _ui.update { it.copy(files = it.files.copy(freeBytes = free)) }
        }
    }

    /** Where files go on the TV. Not while a send is running; remembered for this TV. */
    fun setSendFolder(folder: dev.tidytv.core.ops.SendFolder) {
        if (_ui.value.files.busy) return
        _ui.update { it.copy(files = it.files.copy(folder = folder)) }
        _ui.value.tv?.serial?.let { runCatching { store.saveSendFolder(it, folder.name) } }
    }

    /** Queues picked files and sends them one at a time into the chosen folder's TidyTV folder on the TV. */
    fun sendFiles(picked: List<PickedFile>) {
        if (picked.isEmpty()) return
        val items = picked.map { p -> SendItem(nextFileId++, p.name, p.size) }
        val byId = items.zip(picked).associate { (i, p) -> i.id to p }
        _ui.update { it.copy(files = it.files.copy(items = it.files.items + items)) }
        if (sendJob?.isActive == true) { queued += byId; retryable += byId; return }
        queued += byId
        retryable += byId
        sendJob = viewModelScope.launch { drainQueue() }
    }

    private val queued = linkedMapOf<Int, PickedFile>()

    private suspend fun drainQueue() {
        while (queued.isNotEmpty()) {
            val (id, p) = queued.entries.first()
            queued.remove(id)
            if (_ui.value.files.items.firstOrNull { it.id == id }?.status == SendStatus.CANCELLED) continue
            setItem(id) { it.copy(status = SendStatus.SENDING) }
            var result: dev.tidytv.core.ops.SendResult = dev.tidytv.core.ops.SendResult.Disconnected
            for (attempt in 0..1) {
                val s = shell ?: if (reconnect()) shell else null
                if (s == null) break
                result = tvLock.withLock {
                    val sender = dev.tidytv.core.ops.FileSender(s, _ui.value.files.folder)
                    val taken = runCatching { sender.takenNames() }.getOrDefault(emptySet()).toMutableSet()
                    sender.send(p.name, p.size, p.open, taken) { sent -> setItem(id) { it.copy(sent = sent) } }
                }
                if (result !is dev.tidytv.core.ops.SendResult.Disconnected) break
                shell = null
            }
            trace.line("send ${p.size} bytes: $result")
            setItem(id) {
                when (val r = result) {
                    is dev.tidytv.core.ops.SendResult.Sent -> it.copy(status = SendStatus.SENT, sent = it.size, savedAs = r.remotePath.substringAfterLast('/'))
                    is dev.tidytv.core.ops.SendResult.NoSpace -> it.copy(status = SendStatus.NO_SPACE)
                    dev.tidytv.core.ops.SendResult.Disconnected -> it.copy(status = SendStatus.FAILED)
                }
            }
            val sent = result as? dev.tidytv.core.ops.SendResult.Sent
            if (sent != null && sent.remotePath.endsWith(".apk", ignoreCase = true)) installSentApk(id, sent.remotePath)
        }
        enterFiles()
    }

    /** N TV Design: an APK sent to the TV is installed right away, and the outcome is shown under the file. */
    private suspend fun installSentApk(id: Int, remotePath: String) {
        setItem(id) { it.copy(installNote = "Installing on the TV…", installOk = null) }
        val out = runCatching {
            val s = shell ?: if (reconnect()) shell else null
            s?.let { tvLock.withLock { it.run(dev.tidytv.core.ops.Commands.installSent(remotePath)) } }
        }.getOrNull().orEmpty()
        trace.line("install sent apk: ${out.lineSequence().lastOrNull { it.isNotBlank() }.orEmpty().take(200)}")
        val (note, ok) = when {
            out.contains("Success") -> "Installed on the TV" to true
            out.contains("UPDATE_INCOMPATIBLE") -> "Not installed: the TV has this app signed by someone else. Uninstall it on the TV first." to false
            out.contains("OLDER_SDK") -> "Not installed: this app needs a newer Android than the TV has." to false
            out.contains("VERSION_DOWNGRADE") -> "Not installed: the TV already has a newer version." to false
            out.contains("NO_MATCHING_ABIS") -> "Not installed: this APK isn't made for the TV's processor." to false
            out.contains("INSUFFICIENT_STORAGE") -> "Not installed: not enough space on the TV." to false
            out.isBlank() -> "Install didn't finish: the TV stopped answering. The file is still saved on the TV." to false
            else -> ("Not installed: " + out.lineSequence().lastOrNull { it.isNotBlank() }.orEmpty().take(120)) to false
        }
        setItem(id) { it.copy(installNote = note, installOk = ok) }
    }

    // ------------------------------------------------------------------ N TV Design: wallpapers

    private fun setWalls(f: (WallState) -> WallState) = _ui.update { it.copy(walls = f(it.walls)) }

    /** Runs a command on the TV, reconnecting once if needed; null when the TV can't be reached. */
    private suspend fun tvRun(command: String): String? = runCatching {
        val s = shell ?: if (reconnect()) shell else null
        s?.let { tvLock.withLock { it.run(command) } }
    }.getOrNull()

    private fun enterWallpapers() {
        setWalls { it.copy(message = null) }
        viewModelScope.launch {
            val installed = tvRun(dev.tidytv.core.ops.Walls.INSTALLED)?.contains("package:")
            setWalls { it.copy(installed = installed) }
            if (installed == true) {
                tvRun(dev.tidytv.core.ops.Walls.SCREEN)?.let { out ->
                    dev.tidytv.core.ops.Walls.parseSize(out)?.let { (w, h) -> setWalls { it.copy(tvW = w, tvH = h) } }
                }
                listWalls()
                tvRun(dev.tidytv.core.ops.Walls.READ_CONF)?.let { out ->
                    val show = dev.tidytv.core.ops.Walls.parseShow(out)
                    setWalls { it.copy(rotate = show.rotate, pick = show.pick.filter { n -> n in it.names }, edited = false) }
                }
            }
        }
        if (_ui.value.walls.web.isEmpty()) moreWebWalls()
    }

    /** Reads the wallpapers on the TV, then fetches small pictures of the new ones. */
    private suspend fun listWalls() {
        val out = tvRun(dev.tidytv.core.ops.Walls.LIST) ?: return
        val names = dev.tidytv.core.ops.Walls.parse(out)
        setWalls { w -> w.copy(names = names, thumbs = w.thumbs.filterKeys { it in names }) }
        for (n in names) {
            if (_ui.value.walls.thumbs.containsKey(n)) continue
            val bytes = runCatching {
                val s = shell ?: return@runCatching null
                tvLock.withLock { s.pull(dev.tidytv.core.ops.Walls.path(n)) }
            }.getOrNull() ?: continue
            val thumb = withContext(Dispatchers.Default) { thumbOf(bytes) } ?: continue
            setWalls { it.copy(thumbs = it.thumbs + (n to thumb)) }
        }
    }

    private fun thumbOf(bytes: ByteArray): androidx.compose.ui.graphics.ImageBitmap? = runCatching {
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= 320) sample *= 2
        val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.asImageBitmap()
    }.getOrNull()

    /**
     * Puts pictures from the phone (or the internet) on the TV as wallpapers, the last one first,
     * and shows it on the home screen at once. Each is a JPEG already sized for a TV.
     */
    fun addWallpapers(pictures: List<Pair<String, ByteArray>>) {
        if (pictures.isEmpty() || _ui.value.walls.busy != null) return
        viewModelScope.launch {
            var sent = 0
            val added = mutableListOf<String>()
            for ((i, pic) in pictures.withIndex()) {
                setWalls { it.copy(busy = "Sending ${i + 1} of ${pictures.size}…", message = null) }
                val name = dev.tidytv.core.ops.Walls.newName(System.currentTimeMillis() + i * 1000L, pic.first)
                val ok = runCatching {
                    val s = shell ?: if (reconnect()) shell else null
                    s ?: error("no TV")
                    tvLock.withLock {
                        s.run("mkdir -p ${dev.tidytv.core.ops.Walls.DIR}")
                        s.push(pic.second, dev.tidytv.core.ops.Walls.path(name))
                    }
                }.isSuccess
                if (ok) { sent++; added += name }
                trace.line("wallpaper push ${pic.second.size} bytes: $ok")
            }
            val before = _ui.value.walls
            val slideshow = before.rotate != "off"
            listWalls()
            if (sent > 0) {
                // One wallpaper: the newest (the last one sent) shows. A slideshow: the new ones join it.
                val pick = if (slideshow) (before.turns + added) else listOf(added.last())
                setWalls { it.copy(pick = pick) }
                pushShow(before.rotate, pick)
            }
            setWalls {
                it.copy(busy = null, edited = false, message = when {
                    sent == 0 -> "Couldn't send. Check that the TV is on and connected, then try again."
                    slideshow -> if (sent == 1) "Added. It takes its turn with the others." else "Added $sent wallpapers. They take turns with the others."
                    sent == 1 -> "Added. It's on your TV's home screen now."
                    else -> "Added $sent wallpapers. The last one is on your TV's home screen now."
                })
            }
        }
    }

    /** Tells the glass home screen which wallpapers to show and how often to change, and brings it to the front. */
    private suspend fun pushShow(rotate: String, pick: List<String>): Boolean = runCatching {
        val s = shell ?: if (reconnect()) shell else null
        s ?: error("no TV")
        tvLock.withLock {
            s.push(dev.tidytv.core.ops.Walls.conf(System.currentTimeMillis(), rotate, pick).toByteArray(), dev.tidytv.core.ops.Walls.CONF)
            s.run(dev.tidytv.core.ops.Walls.SHOW_HOME)
        }
    }.isSuccess

    /** Shows one wallpaper already on the TV, and stops any slideshow. */
    fun useWallpaper(name: String) {
        if (_ui.value.walls.busy != null) return
        viewModelScope.launch {
            setWalls { it.copy(busy = "Setting wallpaper…", message = null) }
            val ok = pushShow("off", listOf(name))
            setWalls {
                if (ok) it.copy(busy = null, rotate = "off", pick = listOf(name), edited = false, message = "It's on your TV's home screen now.")
                else it.copy(busy = null, message = "Couldn't reach the TV.")
            }
        }
    }

    /** How often the wallpaper changes; saved on the TV with [saveSlideshow]. */
    fun setRotation(rotate: String) = setWalls {
        // Starting a slideshow from one wallpaper: tick them all, then the owner unticks what they don't want.
        val pick = if (it.rotate == "off" && rotate != "off" && it.pick.size <= 1) emptyList() else it.pick
        it.copy(rotate = rotate, pick = pick, edited = true, message = null)
    }

    /** Ticks or unticks a wallpaper for the slideshow. One always stays ticked. */
    fun toggleWallpaper(name: String) = setWalls { w ->
        if (w.rotate == "off") return@setWalls w
        val now = w.turns
        when {
            name !in now -> w.copy(pick = w.names.filter { it in now || it == name }, edited = true, message = null)
            now.size == 1 -> w.copy(message = "Keep at least one ticked.")
            else -> w.copy(pick = now - name, edited = true, message = null)
        }
    }

    /** Saves the slideshow (or the one wallpaper) on the TV. */
    fun saveSlideshow() {
        val w = _ui.value.walls
        if (w.busy != null) return
        viewModelScope.launch {
            setWalls { it.copy(busy = "Saving on your TV…", message = null) }
            val pick = if (w.rotate == "off") listOfNotNull(w.showing) else w.turns
            val ok = pushShow(w.rotate, pick)
            val every = dev.tidytv.core.ops.Walls.ROTATIONS.firstOrNull { it.first == w.rotate }?.second ?: w.rotate
            setWalls {
                it.copy(busy = null, edited = !ok, pick = if (ok) pick else it.pick, message = when {
                    !ok -> "Couldn't reach the TV."
                    w.rotate == "off" -> "Saved. One wallpaper stays on."
                    pick.size == 1 -> "Saved. Only one is ticked, so it stays on. Tick more to have them take turns."
                    else -> "Saved. ${pick.size} wallpapers take turns, a new one every $every."
                })
            }
        }
    }

    fun deleteWallpaper(name: String) {
        if (_ui.value.walls.busy != null) return
        viewModelScope.launch {
            tvRun(dev.tidytv.core.ops.Walls.delete(name))
            listWalls()
            // The TV skips a picked wallpaper that is gone, so only the phone's copy needs it out.
            setWalls { it.copy(pick = it.pick - name) }
        }
    }

    /** The next page of free wallpapers from Lorem Picsum, landscape ones only. */
    fun moreWebWalls() {
        if (_ui.value.walls.webLoading) return
        val page = _ui.value.walls.webPage + 1
        setWalls { it.copy(webLoading = true, webError = false) }
        viewModelScope.launch {
            val found = withContext(Dispatchers.IO) {
                runCatching {
                    val body = httpGet("https://picsum.photos/v2/list?page=$page&limit=30").toString(Charsets.UTF_8)
                    val arr = org.json.JSONArray(body)
                    (0 until arr.length()).mapNotNull { i ->
                        val o = arr.optJSONObject(i) ?: return@mapNotNull null
                        val id = o.optString("id").takeIf { it.isNotEmpty() && it.all(Char::isDigit) } ?: return@mapNotNull null
                        if (o.optInt("width", 16) < o.optInt("height", 9)) return@mapNotNull null
                        WebWall(id, o.optString("author", "Unsplash"))
                    }
                }.getOrNull()
            }
            setWalls {
                if (found == null) it.copy(webLoading = false, webError = true)
                else it.copy(webLoading = false, webPage = page, web = it.web + found.filter { f -> it.web.none { w -> w.id == f.id } })
            }
        }
    }

    /** Downloads one free wallpaper at TV size and puts it on the TV. */
    fun sendWebWall(w: WebWall) {
        if (_ui.value.walls.busy != null) return
        viewModelScope.launch {
            setWalls { it.copy(busy = "Downloading…", message = null) }
            val bytes = withContext(Dispatchers.IO) {
                runCatching { httpGet("https://picsum.photos/id/${w.id}/${_ui.value.walls.tvW}/${_ui.value.walls.tvH}.jpg") }.getOrNull()
            }
            setWalls { it.copy(busy = null) }
            if (bytes == null || bytes.size < 1000) {
                setWalls { it.copy(message = "Couldn't download it. Check the phone's internet and try again.") }
                return@launch
            }
            addWallpapers(listOf("${w.author}-${w.id}.jpg" to bytes))
        }
    }

    private fun httpGet(url: String): ByteArray {
        val c = java.net.URL(url).openConnection() as java.net.HttpURLConnection
        c.connectTimeout = 10_000
        c.readTimeout = 20_000
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", "N-TV-Design")
        try {
            if (c.responseCode !in 200..299) error("HTTP ${c.responseCode}")
            return c.inputStream.use { it.readBytes() }
        } finally {
            c.disconnect()
        }
    }

    /** Skips a file that hasn't started yet. */
    fun cancelFile(id: Int) {
        queued.remove(id)
        setItem(id) { if (it.status == SendStatus.WAITING) it.copy(status = SendStatus.CANCELLED) else it }
    }

    fun retryFile(id: Int, file: PickedFile? = null) {
        val item = _ui.value.files.items.firstOrNull { it.id == id } ?: return
        val p = file ?: retryable[id] ?: return
        setItem(id) { item.copy(status = SendStatus.WAITING, sent = 0) }
        queued[id] = p
        if (sendJob?.isActive != true) sendJob = viewModelScope.launch { drainQueue() }
    }

    /** Picked files are kept so a failed one can be retried without picking it again. */
    private val retryable = mutableMapOf<Int, PickedFile>()

    private fun setItem(id: Int, f: (SendItem) -> SendItem) = _ui.update { u ->
        u.copy(files = u.files.copy(items = u.files.items.map { if (it.id == id) f(it) else it }))
    }

    // ---------- Review ----------

    private fun prepareReview(snap: TvSnapshot) {
        viewModelScope.launch {
            _ui.update { it.copy(review = ReviewState(backup = BackupStatus.Running)) }
            val s = shell ?: return@launch
            try {
                val backup = tvLock.withLock { TvReader.backup(s, snap, System.currentTimeMillis()) }
                store.saveBackup(backup)
                trace.line("backup saved: ${backup.packages.size} packages, ${backup.disabled.size} already off")
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                trace.line("backup failed: $e")
                _ui.update { it.copy(review = it.review.copy(backup = BackupStatus.Failed(
                    if (e is TvConnectionLost) "The TV stopped answering while saving the backup." else "The backup couldn't be saved.",
                ))) }
                return@launch
            }
            val match = ModelMatcher.match(snap.info, lists().lists, installed = snap.installed).firstOrNull()
            list = match?.list
            if (match == null) {
                trace.line("no list for ${snap.info.displayName}")
                // No list for this TV: offer what other TVs' lists turn off (all unticked, protections kept) and let the
                // owner tell us the model so a list can be added.
                val info = snap.info
                val details = "My TV isn't on a list yet.\nModel: ${info.model}\nBrand: ${info.brand}\nDevice: ${info.device}\nAndroid: ${info.release} (SDK ${info.sdk})\n"
                val more = Grouping.moreCandidates(lists().lists, snap.installed - snap.disabled, snap.liveProtected, emptySet(), emptySet())
                trace.line("no list: ${more.size} apps from other lists offered")
                fetchIcons(more.map { c -> c.pkg })
                _ui.update { it.copy(labels = it.labels + more.associate { c -> c.pkg to c.label },
                    review = it.review.copy(backup = BackupStatus.Saved, noList = true, extra = more, tvDetails = details)) }
                return@launch
            }
            trace.line("list ${match.list.id} score ${match.score} overlap ${match.overlap}")
            val candidates = Grouping.candidates(match.list, snap.installed - snap.disabled, snap.liveProtected)
            val kept = (match.list.entries + match.list.optional).asSequence()
                .filter { it.pkg in snap.installed }
                .filter { Protected.isProtected(it.pkg, snap.liveProtected, match.list.keep) || Launchers.isHomeApp(it.pkg) }
                .map { AppLabels.label(it.pkg, it.note) }.distinct().sorted().toList()
            val more = if (candidates.size >= ReviewState.FEW) emptyList() else Grouping.moreCandidates(
                lists().lists, snap.installed - snap.disabled, snap.liveProtected, match.list.keep,
                offered = (match.list.entries + match.list.optional).map { e -> e.pkg }.toSet(),
            )
            if (more.isNotEmpty()) trace.line("only ${candidates.size} on the list; ${more.size} more from other lists")
            fetchIcons(candidates.map { c -> c.pkg })
            _ui.update {
                it.copy(labels = it.labels + candidates.associate { c -> c.pkg to c.label }, review = ReviewState(
                    backup = BackupStatus.Saved, listTitle = match.list.title, yourTv = it.tv?.model?.takeIf { m -> m.isNotBlank() }, exact = match.exact,
                    candidates = candidates, selected = candidates.filter { c -> c.selected }.map { c -> c.pkg }.toSet(), kept = kept,
                    moreAvailable = more,
                ))
            }
        }
    }

    fun retryBackup() { snapshot?.let { prepareReview(it) } }

    private var iconJob: Job? = null

    /**
     * Reads each app's real icon from its APK on the TV, small APKs first-come, while the user reviews.
     * Runs between other TV work (one pull at a time under [tvLock]) and is simply skipped where it fails.
     */
    private fun fetchIcons(pkgs: List<String>) {
        val toIcon = iconFromApk ?: return
        iconJob?.cancel()
        iconJob = viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            for (pkg in pkgs.distinct()) {
                if (pkg in _ui.value.icons) continue
                store.cachedIcon(pkg)?.let { path -> _ui.update { it.copy(icons = it.icons + (pkg to path)) }; continue }
                val s = shell ?: return@launch
                val apk = tvLock.withLock { ApkFetcher(s).fetch(pkg) }
                if (apk == null) { trace.line("icon $pkg: no small APK on the TV"); continue }
                // The app's own name, when TidyTV has no better one: "TGuard" beats "Tcl guard".
                if (!dev.tidytv.core.lists.AppLabels.known(pkg)) labelFromApk?.let { read ->
                    runCatching { read(pkg, apk) }.getOrNull()?.takeIf { n -> n.isNotBlank() && !n.contains('.') && n.length <= 40 }
                        ?.let { name -> _ui.update { it.copy(labels = it.labels + (pkg to name)) } }
                }
                val path = runCatching { toIcon(pkg, apk) }.onFailure { trace.line("icon $pkg: ${it.javaClass.simpleName}") }.getOrNull()
                if (path == null) { trace.line("icon $pkg: no icon in the APK (${apk.size} bytes)"); continue }
                _ui.update { it.copy(icons = it.icons + (pkg to path)) }
            }
            trace.line("icons: ${_ui.value.icons.size} read from the TV")
        }
    }

    fun toggleApp(pkg: String) = _ui.update {
        val sel = it.review.selected
        it.copy(review = it.review.copy(selected = if (pkg in sel) sel - pkg else sel + pkg))
    }

    /** "Show more apps": the other lists' apps join the review, every one unselected. */
    fun showMoreApps() {
        val more = _ui.value.review.moreAvailable
        if (more.isEmpty()) return
        trace.line("show more apps: ${more.size}")
        _ui.update { it.copy(labels = it.labels + more.associate { c -> c.pkg to c.label }, review = it.review.copy(extra = more)) }
        fetchIcons(more.map { it.pkg })
    }

    fun toggleGroup(group: Group, on: Boolean) = _ui.update {
        val pkgs = it.review.candidates.filter { c -> c.group == group }.map { c -> c.pkg }.toSet()
        it.copy(review = it.review.copy(selected = if (on) it.review.selected + pkgs else it.review.selected - pkgs))
    }

    // ---------- Tidying ----------

    fun startTidy() = startTidy(confirmed = false)

    /** "Uninstall for good" on the confirmation for apps the owner installed. */
    fun confirmPermanent() = startTidy(confirmed = true)

    fun cancelPermanent() = _ui.update { it.copy(review = it.review.copy(confirmPermanent = emptyList())) }

    private fun startTidy(confirmed: Boolean) {
        // A second tap before the screen changes must not start a second clean-up.
        if (_ui.value.wizard.step != Step.REVIEW || _ui.value.wizard.busy) return
        val r = _ui.value.review
        if (r.backup != BackupStatus.Saved || r.selected.isEmpty()) return
        val rows = r.all?.rows.orEmpty()
        val yours = rows.filter { it.tier == dev.tidytv.core.lists.Tier.YOURS && it.pkg in r.selected }.map { it.pkg }
        if (yours.isNotEmpty() && !confirmed) {
            _ui.update { it.copy(review = it.review.copy(confirmPermanent = yours)) }
            return
        }
        iconJob?.cancel() // the clean-up comes first; missing icons keep their fallback
        val fromAll = rows.filterNot { it.locked }.map { Candidate(it.pkg, it.label, it.note, it.group, it.selected, optional = !it.selected) }
        val order = (r.candidates + r.extra + fromAll).distinctBy { it.pkg }.filter { it.pkg in r.selected }
        // Apps the owner installed can only be uninstalled; the rest follow the chosen method.
        val remove = (if (r.uninstall) r.selected else emptySet()) + yours
        // Apps this TV's list keeps on, which the owner picked in All apps ("Your call").
        val allowKept = rows.filter { it.keptByList && it.pkg in r.selected }.map { it.pkg }.toSet()
        trace.line("tidy: ${order.size} apps, uninstall ${remove.size}, kept-by-list picked ${allowKept.size}")
        _ui.update { it.copy(tidy = TidyState(order = order), done = it.done.copy(homeUntested = false), review = it.review.copy(confirmPermanent = emptyList())) }
        wizard(WizardEvent.StartTidy)
        viewModelScope.launch { runTidy(order.map { it.pkg }, remove, allowKept) }
    }

    // ---------- All apps ----------

    /** Every app on the TV in tiers, with what each costs (memory, boot, storage). Read-only. */
    fun openAllApps() {
        val snap = snapshot ?: return
        if (_ui.value.review.all != null) return
        _ui.update { it.copy(review = it.review.copy(all = AllAppsState())) }
        viewModelScope.launch {
            val facts = withShell { s -> dev.tidytv.core.ops.TvFacts.read(s) }
            val yours = facts?.apps?.filterValues { f -> f.yours }?.keys.orEmpty()
            val rows = dev.tidytv.core.lists.AllApps.build(list, lists().lists, snap.installed, snap.disabled, yours, snap.liveProtected)
            trace.line("all apps: ${rows.size}, ${rows.groupingBy { r -> r.tier }.eachCount()}")
            _ui.update {
                val names = rows.associate { r -> r.pkg to r.label } + it.labels
                it.copy(labels = names, review = it.review.copy(all = AllAppsState(false, rows, facts?.apps.orEmpty())))
            }
            fetchIcons(rows.filterNot { r -> r.locked }.map { r -> r.pkg })
        }
    }

    fun closeAllApps() = _ui.update { it.copy(review = it.review.copy(all = null)) }

    fun setUninstall(on: Boolean) = _ui.update { it.copy(review = it.review.copy(uninstall = on)) }

    // ---------- Apps tile ----------

    private fun loadApps(message: RestoreUi.Finished? = null) {
        val snap = snapshot ?: return
        _ui.update { it.copy(apps = AppsState(message = message)) }
        viewModelScope.launch {
            val fresh = withShell { s -> TvReader.snapshot(s) } ?: snap
            snapshot = fresh
            val facts = withShell { s -> dev.tidytv.core.ops.TvFacts.read(s) }
            val yours = facts?.apps?.filterValues { f -> f.yours }?.keys.orEmpty()
            val rows = dev.tidytv.core.lists.AllApps.build(list, lists().lists, fresh.installed, fresh.disabled, yours, fresh.liveProtected)
            _ui.update {
                val names = rows.associate { r -> r.pkg to r.label } + it.labels
                it.copy(labels = names, apps = AppsState(false, rows, facts?.apps.orEmpty(), message = message))
            }
            fetchIcons(rows.filterNot { r -> r.locked }.map { r -> r.pkg })
        }
    }

    fun openApp(pkg: String) = _ui.update { it.copy(apps = it.apps.copy(open = pkg, message = null)) }
    fun closeApp() = _ui.update { it.copy(apps = it.apps.copy(open = null)) }

    /**
     * Turns one app off, or uninstalls it for the TV's user, right away: a fresh backup first, the same
     * checks as the clean-up, and a log entry so Restore and Check my TV know about it.
     */
    fun changeApp(pkg: String, uninstall: Boolean) {
        val snap = snapshot ?: return
        val lg = log ?: return
        val row = _ui.value.apps.rows.firstOrNull { it.pkg == pkg } ?: return
        if (row.locked || _ui.value.apps.busy != null) return
        val remove = uninstall || row.tier == dev.tidytv.core.lists.Tier.YOURS
        val allowKept = if (row.keptByList) setOf(pkg) else emptySet()
        _ui.update { it.copy(apps = it.apps.copy(open = null, busy = pkg, message = null)) }
        viewModelScope.launch {
            val outcome = withShell { s ->
                store.saveBackup(TvReader.backup(s, snap, System.currentTimeMillis()))
                Debloater(s, lg, sleep = { _ -> delay(backend?.saveWaitMs ?: 0) })
                    .run(listOf(pkg), snap.liveProtected, list?.keep.orEmpty() - allowKept, remove = if (remove) setOf(pkg) else emptySet())
            }
            trace.line("app $pkg uninstall=$remove: $outcome")
            val name = _ui.value.labels[pkg] ?: row.label
            val ok = (outcome as? dev.tidytv.core.ops.DebloatOutcome.Finished)?.results?.firstOrNull()?.isOff == true
            val msg = when {
                outcome == null -> RestoreUi.Finished("The TV stopped answering. Check it's on and on the same network, then try again.", ok = false)
                ok && remove && row.tier == dev.tidytv.core.lists.Tier.YOURS -> RestoreUi.Finished("$name is uninstalled.", ok = true)
                ok && remove -> RestoreUi.Finished("$name is uninstalled for this TV. Restore brings it back.", ok = true)
                ok -> RestoreUi.Finished("$name is off. Turn it back on from Restore or the clean-up summary.", ok = true)
                else -> RestoreUi.Finished("$name wouldn't turn off, so it was left as it was.", ok = false)
            }
            loadApps(msg)
        }
    }

    // ---------- Block ads ----------

    private fun enterAds() {
        val sdk = _ui.value.tv?.sdk ?: 0
        if (sdk in 1 until dev.tidytv.core.ops.PrivateDns.MIN_SDK) {
            _ui.update { it.copy(ads = AdsState(loading = false, supported = false)) }
            return
        }
        _ui.update { it.copy(ads = AdsState()) }
        viewModelScope.launch {
            val lg = log
            val dns = if (lg == null) null else withShell { s -> dev.tidytv.core.ops.PrivateDns(s, lg).read() }
            trace.line("ads: read $dns")
            _ui.update { it.copy(ads = AdsState(loading = false, dns = dns,
                message = if (dns == null) RestoreUi.Finished("The TV stopped answering. Check it's on, then try again.", ok = false) else null)) }
        }
    }

    /** Turns on ad blocking. If someone else's Private DNS is set, the first tap only asks (see [AdsState.confirmReplace]). */
    fun blockAds(provider: dev.tidytv.core.ops.AdBlockProvider, confirmed: Boolean = false) {
        val a = _ui.value.ads
        if (a.busy) return
        if (a.dns?.someoneElses == true && !confirmed) {
            _ui.update { it.copy(ads = it.ads.copy(confirmReplace = provider)) }
            return
        }
        changeAds { dns -> dns.turnOn(provider) to provider }
    }

    fun cancelReplaceDns() = _ui.update { it.copy(ads = it.ads.copy(confirmReplace = null)) }

    fun unblockAds() = changeAds { dns -> dns.turnOff() to null }

    private fun changeAds(block: suspend (dev.tidytv.core.ops.PrivateDns) -> Pair<dev.tidytv.core.ops.DnsState, dev.tidytv.core.ops.AdBlockProvider?>) {
        val lg = log ?: return
        _ui.update { it.copy(ads = it.ads.copy(busy = true, confirmReplace = null, message = null)) }
        viewModelScope.launch {
            val r = withShell { s -> block(dev.tidytv.core.ops.PrivateDns(s, lg)) }
            trace.line("ads: $r")
            val (state, wanted) = r ?: (null to null)
            val msg = when {
                state == null -> RestoreUi.Finished("The TV stopped answering. Check it's on, then try again.", ok = false)
                wanted != null && state.provider != wanted -> RestoreUi.Finished("This TV didn't accept the change, so it was left as it was.", ok = false)
                wanted != null -> RestoreUi.Finished("Ad blocking is on. Open an app to see the difference.", ok = true)
                state.provider != null -> RestoreUi.Finished("Ad blocking is still on. This TV didn't take the change; turn Private DNS off in the TV's network settings.", ok = false)
                else -> RestoreUi.Finished("Ad blocking is off. Your TV's DNS is back as it was.", ok = true)
            }
            _ui.update { it.copy(ads = it.ads.copy(busy = false, dns = state ?: it.ads.dns, message = msg)) }
        }
    }

    // ---------- Free up space ----------

    private fun enterSpace() {
        _ui.update { it.copy(space = SpaceState()) }
        viewModelScope.launch { readSpace(message = null) }
    }

    private suspend fun readSpace(message: RestoreUi.Finished?, cleared: Boolean = false) {
        val facts = withShell { s -> dev.tidytv.core.ops.TvFacts.read(s) }
        // Android's per-app cache counts only refresh about once a day, so right after a clear they still show the
        // old numbers: show zero then, and mark them as estimates otherwise.
        val top = if (cleared) emptyList() else facts?.apps.orEmpty().filterValues { f -> f.cacheMb > 0 }.entries
            .sortedByDescending { e -> e.value.cacheMb }.take(6).map { e -> e.key to e.value.cacheMb }
        fetchIcons(top.map { p -> p.first })
        val storage = facts?.storage?.let { st -> if (cleared) st.copy(cacheMb = 0) else st }
        _ui.update { it.copy(space = SpaceState(loading = false, storage = storage, topCache = top, estimated = !cleared, message = message ?: if (facts == null)
            RestoreUi.Finished("The TV stopped answering. Check it's on, then try again.", ok = false) else null)) }
    }

    /** Runs each command under the TV lock on its own, so a long clear doesn't block the remote or anything else. */
    private inner class LockedShell(private val s: TvShell) : TvShell by s {
        override suspend fun run(command: String): String = tvLock.withLock { s.run(command) }
    }

    /**
     * Clears every app's cache on the TV (`pm trim-caches`): always safe, apps rebuild them. It runs in the
     * background on the TV; this shows what's been freed so far from the TV's live free space.
     */
    fun clearCaches() {
        if (_ui.value.space.clearing) return
        _ui.update { it.copy(space = it.space.copy(clearing = true, progressMb = 0, message = null)) }
        val freeAtStart = _ui.value.space.storage?.freeMb
        viewModelScope.launch {
            val s = shell ?: if (reconnect()) shell else null
            val r = s?.let {
                try {
                    dev.tidytv.core.ops.TvFacts.freeCaches(LockedShell(it), onProgress = { mb ->
                        _ui.update { u -> u.copy(space = u.space.copy(progressMb = mb,
                            storage = u.space.storage?.let { st -> if (freeAtStart != null) st.copy(freeMb = freeAtStart + mb) else st })) }
                    })
                } catch (e: TvConnectionLost) { null }
            }
            trace.line("free up space: $r")
            val msg = when {
                r == null -> RestoreUi.Finished("The TV stopped answering. Android may still be clearing in the background; check again in a minute.", ok = false)
                !r.finished -> RestoreUi.Finished("Still clearing in the background. Freed ${r.freedMb} MB so far.", ok = true)
                r.freedMb > 0 -> RestoreUi.Finished("Freed ${mbText(r.freedMb)} on your TV.", ok = true)
                else -> RestoreUi.Finished("Caches are already clear. Nothing more to free right now.", ok = true)
            }
            readSpace(msg, cleared = r?.finished == true)
        }
    }

    private fun mbText(mb: Int) = if (mb >= 1024) "%.1f GB".format(mb / 1024.0) else "$mb MB"

    private suspend fun runTidy(pkgs: List<String>, remove: Set<String> = emptySet(), allowKept: Set<String> = emptySet()) {
        val snap = snapshot ?: return
        val lg = log ?: return
        val b = backend ?: return
        while (true) {
            val s = shell ?: if (reconnect()) shell!! else null
            if (s == null) {
                _ui.update { it.copy(tidy = it.tidy.copy(reconnecting = false, stopReason = "N TV Design lost the connection to your TV and couldn't get it back. Everything done so far is saved, and Restore puts it back.")) }
                wizard(WizardEvent.TidyEnded(stopped = true, launcherPossible = false))
                return
            }
            _ui.update { it.copy(tidy = it.tidy.copy(reconnecting = false)) }
            val debloater = Debloater(s, lg, sleep = { _ ->
                _ui.update { it.copy(tidy = it.tidy.copy(saving = true)) }
                delay(b.saveWaitMs)
            })
            val outcome = tvLock.withLock {
                debloater.run(pkgs, snap.liveProtected, list?.keep.orEmpty() - allowKept, onResult = { r -> record(r) }, remove = remove)
            }
            trace.line("clean-up: ${outcome::class.simpleName}, ${outcome.disabledCount} off")
            when (outcome) {
                is DebloatOutcome.Finished -> {
                    val possible = launcherPossible()
                    val untested = !possible && _ui.value.wizard.kind != TvKind.FIRE_TV && !homeTested()
                    if (untested) trace.line("home ${snapshot?.home} untested: no home screen offered")
                    _ui.update { it.copy(tidy = it.tidy.copy(saving = false, finished = true), done = it.done.copy(homeUntested = untested)) }
                    wizard(WizardEvent.TidyEnded(stopped = false, launcherPossible = possible))
                    return
                }
                is DebloatOutcome.Stopped -> {
                    _ui.update { it.copy(tidy = it.tidy.copy(saving = false, stopReason = outcome.reason)) }
                    wizard(WizardEvent.TidyEnded(stopped = true, launcherPossible = false))
                    return
                }
                is DebloatOutcome.Disconnected -> {
                    // Resume: the Debloater re-reads the TV, so finished packages come back as AlreadyOff.
                    _ui.update { it.copy(tidy = it.tidy.copy(reconnecting = true)) }
                    shell = null
                }
            }
        }
    }

    /** A package that was turned off before a reconnect stays "turned off", not "was already off". */
    private fun record(r: PkgResult) = _ui.update {
        val prev = it.tidy.results[r.pkg]
        val keep = prev != null && prev.isOff && r is PkgResult.AlreadyOff
        it.copy(tidy = it.tidy.copy(results = if (keep) it.tidy.results else it.tidy.results + (r.pkg to r)))
    }

    private fun launcherPossible(): Boolean {
        val snap = snapshot ?: return false
        // N TV Design: every TV gets the offer. On a home app that isn't one of the known stock launchers, the
        // handover only sets Home and never turns the old home screen off (see LauncherHandover).
        return listOf(HomeApp.GLASS, HomeApp.STYLED, HomeApp.SIMPLE)
            .any { snap.info.sdk >= it.minSdk && launcherApk(it) != null }
    }

    /** Home is a stock launcher TidyTV has tested, or already one of its own home screens. */
    private fun homeTested(): Boolean {
        val homePkg = snapshot?.home?.substringBefore('/') ?: return false
        return homePkg in Launchers.KNOWN_STOCK || homePkg == "android" || HomeApp.of(homePkg) != null
    }

    // ---------- Home screen ----------

    private fun enterHome() {
        val snap = snapshot ?: return
        val options = (snap.installed - snap.disabled)
            .filter { Grouping.groupOf(ListEntry(it, "", "")) == Group.STREAMING }
            .filter { it !in _ui.value.tidy.results.filterValues { r -> r.isOff }.keys }
            .map { DockApp(it, AppLabels.label(it)) }
            .sortedBy { it.label.lowercase() }
        // N TV Design: the glass home screen first (the default), then CleanYourTV's.
        val styled = listOf(HomeApp.GLASS, HomeApp.STYLED).filter { a -> snap.info.sdk >= a.minSdk && launcherApk(a) != null }
        val available = styled.ifEmpty { listOf(HomeApp.SIMPLE).filter { a -> snap.info.sdk >= a.minSdk && launcherApk(a) != null } }
        val first = available.firstOrNull() ?: HomeApp.STYLED
        _ui.update { it.copy(home = HomeState.Offer(options, options.take(8).map { o -> o.pkg }, first, available, untested = !homeTested())) }
        fetchIcons(options.map { it.pkg })
        viewModelScope.launch {
            val home = withShell { s -> dev.tidytv.core.ops.Parse.component(s.run(dev.tidytv.core.ops.Commands.RESOLVE_HOME)) }
            val ours = HomeApp.of(home?.substringBefore('/'))
            if (ours != null) _ui.update { u ->
                (u.home as? HomeState.Offer)?.let { u.copy(home = it.copy(styledIsHome = ours == HomeApp.STYLED, ourHome = ours)) } ?: u
            }
        }
    }

    // ---------- Looks for the Apple TV style home screen ----------

    fun openLook() = _ui.update { it.copy(home = HomeState.Look(LookState(), back = it.home)) }

    fun closeLook() {
        val l = _ui.value.home as? HomeState.Look ?: return
        if (l.look.applying != null) return
        if (l.back != null) _ui.update { it.copy(home = l.back) } else enterHome()
    }

    fun applyLook(id: LookId) {
        val files = if (id == LookId.CLASSIC) dev.tidytv.core.ops.LookFiles("default", "{}") else looks(id.id)
        if (files == null) return setLook { it.copy(message = RestoreUi.Finished("That look isn't in this copy of N TV Design.", ok = false)) }
        putLook(id.id, "${id.title} is on your TV.") { files }
    }

    fun setSharp(on: Boolean) = setLook { it.copy(sharp = on) }

    /** The owner's own photo, made small on the phone first (see Wallpaper). */
    fun applyPhoto(file: PickedFile) = putLook("photo", null) {
        val img = photoWallpaper(file, (_ui.value.home as? HomeState.Look)?.look?.sharp == true) ?: return@putLook null
        lastPhoto = img
        dev.tidytv.core.ops.LookFiles("photo", PHOTO_CONFIG, wallpaper = img.jpeg)
    }

    private var lastPhoto: dev.tidytv.app.data.WallpaperImage? = null

    private fun putLook(id: String, done: String?, make: suspend () -> dev.tidytv.core.ops.LookFiles?) {
        if ((_ui.value.home as? HomeState.Look)?.look?.applying != null) return
        setLook { it.copy(applying = id, message = null) }
        wizard(WizardEvent.Busy(true))
        viewModelScope.launch {
            val files = withContext(imageWork) { runCatching { make() }.getOrNull() }
            val ok = files != null && withShell { s -> dev.tidytv.core.ops.LauncherLook(s).apply(files) } == true
            trace.line("look $id: ok=$ok")
            val msg = when {
                files == null -> RestoreUi.Finished("That photo couldn't be opened. Try another one.", ok = false)
                !ok -> RestoreUi.Finished("The TV didn't take the new look. Check it's on, then try again.", ok = false)
                done != null -> RestoreUi.Finished(done, ok = true)
                else -> RestoreUi.Finished(photoMessage(lastPhoto), ok = true)
            }
            setLook { it.copy(applying = null, current = if (ok) id else it.current, message = msg) }
            wizard(WizardEvent.Busy(false))
        }
    }

    private fun photoMessage(img: dev.tidytv.app.data.WallpaperImage?): String {
        if (img == null) return "Your photo is on your TV."
        fun size(b: Long) = if (b >= 1024 * 1024) "%.1f MB".format(b / 1048576.0) else "${(b + 1023) / 1024} KB"
        val was = if (img.originalBytes > 0) ", from ${size(img.originalBytes)}" else ""
        return "Your photo is on your TV. Sent at ${img.width}×${img.height}, ${size(img.jpeg.size.toLong())}$was."
    }

    private fun setLook(f: (LookState) -> LookState) = _ui.update { u ->
        (u.home as? HomeState.Look)?.let { u.copy(home = it.copy(look = f(it.look))) } ?: u
    }

    fun chooseHome(app: HomeApp) = _ui.update {
        val h = it.home as? HomeState.Offer ?: return@update it
        if (app in h.available) it.copy(home = h.copy(app = app)) else it
    }

    fun toggleDock(pkg: String) = _ui.update {
        val h = it.home as? HomeState.Offer ?: return@update it
        it.copy(home = h.copy(chosen = if (pkg in h.chosen) h.chosen - pkg else h.chosen + pkg))
    }

    fun skipHome() = wizard(WizardEvent.HomeScreenDone)

    fun installHome() {
        val offer = _ui.value.home as? HomeState.Offer
        lastDock = offer?.chosen ?: lastDock
        lastApp = offer?.app ?: lastApp
        val dock = lastDock
        if (lastApp.fromPlayStore) installFromPlayStore(lastApp) else runHome { h, apk, sdk -> h.run(apk, dock, sdk) }
    }

    private var playStoreJob: Job? = null

    /**
     * Projectivy: if it isn't on the TV yet, open its Play Store page there and wait (up to 5 min)
     * for the owner to press Install with the remote; then hand Home over as usual.
     */
    private fun installFromPlayStore(app: HomeApp) {
        playStoreJob?.cancel()
        playStoreJob = viewModelScope.launch {
            val s = shell ?: return@launch
            if (!isOnTv(app.pkg)) {
                runCatching { tvLock.withLock { s.run(dev.tidytv.core.ops.Commands.playStorePage(app.pkg)) } }
                _ui.update { it.copy(home = HomeState.WaitingForPlayStore(app)) }
                trace.line("waiting for ${app.pkg} from the Play Store")
                var ok = false
                for (i in 1..100) {
                    delay(3_000)
                    if (isOnTv(app.pkg)) { ok = true; break }
                }
                if (!ok) {
                    _ui.update { it.copy(home = HomeState.Problem("Projectivy isn't installed yet. Install it from the Play Store on your TV, then try again.", worried = false, action = HomeAction.RETRY)) }
                    return@launch
                }
            }
            runHome { h, apk, sdk -> h.run(apk, emptyList(), sdk) }
        }
    }

    /** True when [pkg] is installed on the TV; false on any error, including a dropped link. */
    private suspend fun isOnTv(pkg: String): Boolean = withShell { s ->
        pkg in dev.tidytv.core.ops.Parse.packages(s.run(dev.tidytv.core.ops.Commands.isInstalled(pkg)))
    } == true

    /** "Not now" while waiting on the Play Store: back to the choice. */
    fun cancelPlayStore() {
        playStoreJob?.cancel()
        enterHome()
    }

    private var lastDock: List<String> = emptyList()

    private companion object {
        const val SNAPSHOT_PATIENCE_MS = 25_000L
        /** A photo look: the photo full screen, with the frosted dock so the apps stay readable. */
        const val PHOTO_CONFIG = "{\"wallpaper\": true, \"background_color\": \"#000000\", \"dock_glass\": true}"
    }
    private var lastApp: HomeApp = HomeApp.SIMPLE

    fun homeAction(action: HomeAction, onEthernet: Boolean = false) {
        when (action) {
            HomeAction.RETRY -> if (lastApp.fromPlayStore) installFromPlayStore(lastApp) else runHome { h, apk, sdk -> h.run(apk, lastDock, sdk) }
            HomeAction.REPLACE_COPY -> runHome { h, apk, sdk ->
                if (h.removeConflictingCopy()) h.run(apk, lastDock, sdk)
                else HandoverOutcome.InstallFailed("The other copy couldn't be removed.")
            }
            // The handover now turns the setup app off itself when that's safe; this only adds "my TV is on a cable".
            HomeAction.TURN_OFF_SETUP_APP -> runHome { h, apk, sdk -> h.run(apk, lastDock, sdk, onEthernet = onEthernet) }
        }
    }

    private fun setupAppMessage(c: WraithCheck): String = when (c) {
        WraithCheck.OwnsWifi -> "Your TV's Wi-Fi was saved by Google TV's setup app, so N TV Design can't turn that app off without disconnecting the TV. Your old home screen stays. To fix it, on the TV open Settings > Network, choose your Wi-Fi, select Forget, then join it again with your password. Then tap Try again. (If your TV uses a network cable instead of Wi-Fi, tick the box below.)"
        WraithCheck.SetupIncomplete -> "Your TV hasn't finished its first setup, so Google TV's setup app has to stay on. Your old home screen stays."
        WraithCheck.Persistent -> "Google TV's setup app can't be turned off on this TV, so the Home button would keep going to it. Your old home screen stays."
        is WraithCheck.Unknown -> "N TV Design couldn't check Google TV's setup app safely (${c.why}), so it changed nothing. Your old home screen stays."
        WraithCheck.Ok -> ""
    }

    private fun runHome(block: suspend (LauncherHandover, ByteArray, Int) -> HandoverOutcome) {
        // Double taps: one handover at a time.
        if (_ui.value.home is HomeState.Running || _ui.value.wizard.busy) return
        val app = lastApp
        val apk = if (app.fromPlayStore) ByteArray(0) else launcherApk(app) ?: return
        val lg = log ?: return
        val b = backend ?: return
        val sdk = _ui.value.tv?.sdk ?: 0
        wizard(WizardEvent.Busy(true))
        _ui.update { it.copy(home = HomeState.Running) }
        viewModelScope.launch {
            val outcome = try {
                var result: HandoverOutcome
                while (true) {
                    val s = shell ?: if (reconnect()) shell!! else null
                    if (s == null) { result = HandoverOutcome.Disconnected; break }
                    val h = LauncherHandover(s, lg, sleep = { delay(b.saveWaitMs) }, app = app)
                    result = tvLock.withLock { block(h, apk, sdk) }
                    if (result != HandoverOutcome.Disconnected) break
                    shell = null
                    if (!reconnect()) break
                }
                result
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            }
            trace.line("home screen: $outcome")
            _ui.update { it.copy(home = homeState(outcome, app)) }
            wizard(WizardEvent.Busy(false))
        }
    }

    private fun homeState(o: HandoverOutcome, app: HomeApp): HomeState = when (o) {
        is HandoverOutcome.Done -> HomeState.Installed(app)
        HandoverOutcome.NotInstalled -> HomeState.Problem("Projectivy isn't installed yet. Install it from the Play Store on your TV, then try again.", worried = false, action = HomeAction.RETRY)
        is HandoverOutcome.NeedsChoice -> HomeState.Problem(
            "Your TV has another home screen app installed (${o.claimants.filterNot { it in Launchers.KNOWN_STOCK || it == Launchers.SETUPWRAITH || it == "com.android.tv.settings" }.joinToString { c -> _ui.value.labels[c] ?: dev.tidytv.core.lists.AppLabels.label(c) }.ifBlank { "more than one" }}). " +
                "Android would ask which to use every time you press Home, so N TV Design changed nothing. Remove the other one first, or keep your current home screen.",
            worried = false,
        )
        is HandoverOutcome.SetupAppBlocked -> HomeState.Problem(
            setupAppMessage(o.check), worried = false,
            action = if (o.check == WraithCheck.OwnsWifi) HomeAction.TURN_OFF_SETUP_APP else null,
        )
        is HandoverOutcome.UnknownHome -> HomeState.Problem("Your TV uses a home screen N TV Design doesn't know, so it left Home alone.", worried = false)
        HandoverOutcome.SignatureConflict -> HomeState.Problem(
            "Another copy of this home screen is already on your TV. Replace it with N TV Design's?", worried = false, action = HomeAction.REPLACE_COPY,
        )
        is HandoverOutcome.InstallBlocked -> HomeState.Problem("This TV doesn't allow extra home screens. The clean-up still worked.", worried = false)
        is HandoverOutcome.InstallFailed -> HomeState.Problem("The home screen didn't install, so nothing about Home changed.", worried = false, action = HomeAction.RETRY)
        is HandoverOutcome.StartFailed -> HomeState.Problem("The new home screen didn't open, so N TV Design left your old one on.", worried = false, action = HomeAction.RETRY)
        is HandoverOutcome.SetupWraithTookHome -> HomeState.Problem(
            if (o.rolledBack) "Google TV's setup app took the Home button once the old home screen was off, so N TV Design put everything back. Tap try again: it turns the setup app off first this time."
            else "Google TV's setup app grabbed Home and putting your old home screen back didn't finish. Tap Restore everything.",
            worried = !o.rolledBack, action = if (o.rolledBack) HomeAction.TURN_OFF_SETUP_APP else null,
        )
        is HandoverOutcome.RolledBack -> HomeState.Problem(
            "The new home screen opened, but the Home button still went to ${o.homeNow?.substringBefore('/')?.let { _ui.value.labels[it] ?: dev.tidytv.core.lists.AppLabels.label(it) } ?: "another app"}, so N TV Design put your old home screen back. Share logs if this keeps happening.",
            worried = false, action = HomeAction.RETRY,
        )
        is HandoverOutcome.RollbackFailed -> HomeState.Problem(
            "Home didn't switch over and putting the old one back didn't stick. Your TV still works; tap Restore everything, or share logs with us.",
            worried = true, rescue = o.rescue,
        )
        HandoverOutcome.Disconnected -> HomeState.Problem("The TV stopped answering. Check it's on, then try again.", worried = true, action = HomeAction.RETRY)
    }

    fun homeContinue() = wizard(WizardEvent.HomeScreenDone)

    // ---------- Done / My TVs ----------

    private fun enterDone() {
        val lg = log
        _ui.update { it.copy(done = it.done.copy(records = lg?.records().orEmpty(), newHome = it.home is HomeState.Installed)) }
        if (_ui.value.wizard.mode == Mode.CLEAN) viewModelScope.launch {
            val s = shell ?: return@launch
            val report = runCatching { tvLock.withLock { Finisher.measure(s, snapshot?.memAvailableKb) } }.getOrNull()
            _ui.update { it.copy(done = it.done.copy(freedMb = report?.freedMb)) }
        }
    }

    fun checkDebuggingOff() {
        val b = backend ?: return
        val host = found?.host ?: return
        _ui.update { it.copy(done = it.done.copy(debugging = DebugCheck.CHECKING)) }
        viewModelScope.launch {
            b.close(shell); shell = null
            val off = Finisher.debuggingOff { b.portOpen(host) }
            trace.line("debugging off: $off")
            _ui.update { it.copy(done = it.done.copy(debugging = if (off) DebugCheck.OFF else DebugCheck.STILL_ON)) }
        }
    }

    fun restoreEverything() {
        val lg = log ?: return
        if (_ui.value.done.restore is RestoreUi.Running) return
        wizard(WizardEvent.Busy(true))
        _ui.update { it.copy(done = it.done.copy(restore = RestoreUi.Running(0), turnOnNote = null)) }
        viewModelScope.launch {
            var count = 0
            var outcome: RestoreOutcome? = null
            for (attempt in 0..1) {
                val s = shell ?: if (reconnect()) shell!! else null
                if (s == null) break
                outcome = tvLock.withLock {
                    Restorer(s, lg).run { count++; _ui.update { it.copy(done = it.done.copy(restore = RestoreUi.Running(count))) } }
                }
                if (outcome !is RestoreOutcome.Disconnected) break
                shell = null
            }
            trace.line("restore: $outcome")
            val ui = when (outcome) {
                is RestoreOutcome.Done -> {
                    // The old launcher coming back is "old home screen back", not one more app.
                    val apps = outcome.enabled.count { !dev.tidytv.core.lists.Launchers.isHomeApp(it) }
                    val home = outcome.homeRestored
                    RestoreUi.Finished(
                        when {
                            apps == 0 -> "Nothing to put back: every app is already on" + if (home) " and your old home screen is set." else "."
                            else -> "Everything is back the way it was: $apps ${if (apps == 1) "app" else "apps"} on" + if (home) ", old home screen back." else "."
                        } + if (outcome.gone.isEmpty()) "" else {
                            val names = outcome.gone.joinToString(", ") { p -> _ui.value.labels[p] ?: dev.tidytv.core.lists.AppLabels.label(p) }
                            " You uninstalled $names yourself; get ${if (outcome.gone.size == 1) "it" else "them"} again from Google Play."
                        },
                        ok = true,
                    )
                }
                is RestoreOutcome.Partial -> RestoreUi.Finished(
                    "${outcome.stillOff.size} apps wouldn't turn back on, so N TV Design kept your current home screen. Tap Restore everything again.", ok = false,
                )
                else -> RestoreUi.Finished("The TV stopped answering. Check it's on and on the same network, then tap Restore everything again.", ok = false)
            }
            _ui.update { it.copy(done = it.done.copy(restore = ui, records = lg.records(), debugging = DebugCheck.UNKNOWN)) }
            wizard(WizardEvent.Busy(false))
        }
    }

    /** Turns one app TidyTV turned off back on, leaving everything else as it is (GitHub #2). */
    fun turnOn(pkg: String) {
        val lg = log ?: return
        val d = _ui.value.done
        if (pkg in d.turningOn || d.restore is RestoreUi.Running) return
        _ui.update { it.copy(done = it.done.copy(turningOn = it.done.turningOn + pkg, turnOnNote = null)) }
        viewModelScope.launch {
            var outcome: RestoreOutcome? = null
            for (attempt in 0..1) {
                val s = shell ?: if (reconnect()) shell!! else null
                if (s == null) break
                outcome = tvLock.withLock { Restorer(s, lg).enableOnly(setOf(pkg)) }
                if (outcome !is RestoreOutcome.Disconnected) break
                shell = null
            }
            trace.line("turn on $pkg: $outcome")
            val name = _ui.value.labels[pkg] ?: _ui.value.tidy.order.firstOrNull { it.pkg == pkg }?.label ?: dev.tidytv.core.lists.AppLabels.label(pkg)
            val note = when (outcome) {
                is RestoreOutcome.Done -> RestoreUi.Finished("$name is back on.", ok = true)
                is RestoreOutcome.Partial -> RestoreUi.Finished("$name wouldn't turn back on. Try again, or use Restore everything.", ok = false)
                else -> RestoreUi.Finished("The TV stopped answering. Check it's on and on the same network, then try again.", ok = false)
            }
            _ui.update { it.copy(done = it.done.copy(turningOn = it.done.turningOn - pkg, turnOnNote = note, records = lg.records())) }
        }
    }

    // ---------- Logs ----------

    /** A redacted text file for Share logs. */
    fun exportLogs(dir: File, appVersion: String): File {
        val tv = _ui.value.tv
        val header = buildString {
            appendLine("N TV Design $appVersion on Android ${android.os.Build.VERSION.RELEASE} (SDK ${android.os.Build.VERSION.SDK_INT})")
            if (tv != null) appendLine("TV: ${tv.model}, Android ${tv.release} (SDK ${tv.sdk}), list: ${list?.id ?: "none"}")
            appendLine("step: ${_ui.value.wizard.step}, connect: ${_ui.value.connect::class.simpleName}")
            _ui.value.problem?.let { appendLine("problem: $it") }
            (_ui.value.home as? HomeState.Problem)?.let { appendLine("home problem: ${it.message}") }
            val r = _ui.value.review
            if (r.backup != BackupStatus.Running) appendLine("review: list ${r.listTitle ?: "none"}, exact ${r.exact}, candidates ${r.candidates.size}, picked ${r.selected.size}")
        }
        val extra = linkedMapOf<String, String>()
        log?.records()?.let { r -> extra["actions"] = r.joinToString("\n") { "${it.ts} ${it.op} ${it.phase} ${it.target} ${it.detail.orEmpty()}" } }
        val text = trace.export(header, extra, secrets = listOfNotNull(tv?.serial, snapshot?.info?.serial))
        dir.mkdirs()
        return File(dir, "tidytv-log.txt").apply { writeText(text) }
    }

    override fun onCleared() {
        backend?.close(shell)
    }
}
