package me.zerot2.talaria.ui.signin

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import me.zerot2.talaria.auth.BrowserSignInRefused
import me.zerot2.talaria.auth.BrowserSignInTimedOut
import me.zerot2.talaria.auth.NoBrowserApp
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.auth.ConnectLink
import me.zerot2.talaria.auth.Dashboards
import me.zerot2.talaria.auth.ExtraHeader
import me.zerot2.talaria.auth.Saved
import me.zerot2.talaria.net.AddressException
import me.zerot2.talaria.net.ServerAddress

/** A saved dashboard prefills the form. Another endpoint signs in independently. */
class SignInViewModel(private val dashboards: Dashboards, private val saved: Saved? = null) : ViewModel() {
    private val savedAddress = saved?.address?.let(ServerAddress::parseOrNull)
    internal val reconnecting: Boolean
        get() = savedAddress != null && ServerAddress.parseOrNull(address) == savedAddress

    private val into: Saved? get() = saved?.takeIf { reconnecting }

    /** The extra headers typed for a dashboard being added; a saved one keeps its own. */
    var headers by mutableStateOf<List<ExtraHeader>>(emptyList())
        private set

    var address by mutableStateOf(saved?.address.orEmpty())
        private set
    var username by mutableStateOf(saved?.username.orEmpty())
    var password by mutableStateOf("")

    var busy by mutableStateOf(false)
        private set

    /** The last failure, shown under the form until the next attempt. */
    var error by mutableStateOf<Throwable?>(null)
        private set

    fun changeAddress(next: String) {
        if (busy || address == next) return
        val old = ServerAddress.parseOrNull(address)
        val target = ServerAddress.parseOrNull(next)
        address = next
        error = null
        // Never carry credentials between saved and new forms, including a different proxy path.
        if (old == null || target?.sameOrigin(old) != true ||
            (savedAddress != null && (old == savedAddress) != (target == savedAddress))) {
            headers = emptyList()
            password = ""
        }
    }

    /** A link can change the form while the editor for the previous address is still open. */
    fun saveHeaders(owner: ServerAddress?, values: List<ExtraHeader>) {
        if (owner?.isHttps == true && ServerAddress.parseOrNull(address)?.sameOrigin(owner) == true) headers = values
    }

    /** Fills the form from a connect link the user has confirmed. Sends nothing. */
    fun fill(link: ConnectLink) {
        if (reconnecting || busy) return
        changeAddress(link.url)
        username = link.username.orEmpty()
        password = link.password.orEmpty()
        error = null
    }

    /** A sign-in is waiting for the user to finish in the browser. */
    var inBrowser by mutableStateOf(false)
        private set
    private var browserJob: Job? = null

    /**
     * Signs in through the dashboard's identity provider.
     *
     * @param show shows the sign-in page at the given address
     * @param done the browser is no longer needed, whatever the outcome
     */
    fun submitInBrowser(show: (String) -> Unit, done: () -> Unit) {
        if (busy || address.isBlank()) return
        val server = try {
            ServerAddress.parse(address)
        } catch (e: AddressException) {
            error = e
            return
        }
        busy = true
        error = null
        browserJob = viewModelScope.launch {
            try {
                dashboards.signInWithBrowser(server, headers.takeIf { into == null }, into?.id) {
                    inBrowser = true
                    show(it)
                }
            } catch (e: HermesException) {
                error = e
            } catch (e: BrowserSignInRefused) {
                error = e
            } catch (e: BrowserSignInTimedOut) {
                error = e
            } catch (e: NoBrowserApp) {
                error = e
            } finally {
                busy = false
                if (inBrowser) done()
                inBrowser = false
            }
        }
    }

    /** Gives up waiting for the browser. */
    fun cancelBrowser() {
        browserJob?.cancel()
    }

    private var givingUp: Job? = null

    /**
     * The app is on screen again while the sign-in was still open in the browser: the user
     * closed the page, or the provider refused them (the dashboard shows that in the browser and
     * does not tell the app). If the app stays on screen, waiting ends; a result on its way gets
     * a moment to arrive first.
     */
    fun returnedFromBrowser() {
        val waiting = browserJob ?: return
        if (!inBrowser) return
        givingUp?.cancel()
        givingUp = viewModelScope.launch {
            delay(RETURN_GRACE_MILLIS)
            if (browserJob === waiting) waiting.cancel()
        }
    }

    /**
     * The app left the screen again. Opening the browser can bring the app forward for an
     * instant on its way (a first-run screen, a hand-over between browser activities); that is
     * not the user coming back.
     */
    fun leftForBrowser() {
        givingUp?.cancel()
        givingUp = null
    }

    private companion object {
        const val RETURN_GRACE_MILLIS = 2_000L
    }

    val canSubmit: Boolean
        get() = !busy && address.isNotBlank() && username.isNotBlank() && password.isNotEmpty()

    fun submit() {
        if (!canSubmit) return
        val server = try {
            ServerAddress.parse(address)
        } catch (e: AddressException) {
            error = e
            return
        }
        busy = true
        error = null
        viewModelScope.launch {
            try {
                dashboards.signIn(server, username, password, headers.takeIf { into == null }, into?.id)
                password = ""
            } catch (e: HermesException) {
                error = e
            } finally {
                busy = false
            }
        }
    }
}
