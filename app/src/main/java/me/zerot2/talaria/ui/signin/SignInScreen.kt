package me.zerot2.talaria.ui.signin

import me.zerot2.talaria.ui.components.BrandMark
import me.zerot2.talaria.ui.theme.Spacing
import android.content.ActivityNotFoundException
import me.zerot2.talaria.auth.NoBrowserApp
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.material3.ExperimentalMaterial3Api
import me.zerot2.talaria.ui.components.AppBackButton
import me.zerot2.talaria.ui.components.AppTopBar
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.net.AddressException
import me.zerot2.talaria.net.ServerAddress
import androidx.lifecycle.compose.LifecycleResumeEffect
import android.content.Intent
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.material3.TextButton
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import me.zerot2.talaria.notify.SignInWaitService
import me.zerot2.talaria.MainActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import me.zerot2.talaria.R
import me.zerot2.talaria.ui.SecureWindow
import me.zerot2.talaria.ui.errorText
import me.zerot2.talaria.ui.theme.TalariaTheme

@Composable
fun SignInScreen(
    viewModel: SignInViewModel,
    sessionExpired: Boolean,
    /** Back to the previous screen or the saved dashboard list. */
    onBack: (() -> Unit)? = null,
    onAddDashboard: (() -> Unit)? = null,
    /** Reads a code with the camera; null where there is no scanning, or no new dashboard to add. */
    onScan: (() -> Unit)? = null,
    /** Fills the form from a link on the clipboard; null when no new dashboard is being added. */
    onPaste: (() -> Unit)? = null,
    /** Why the last scan or paste did nothing, for a moment after it. */
    missed: String? = null,
    /** Said under the other ways in, such as what the browser does not send. */
    note: String? = null,
    /** Help and the rarely used, along the bottom of the screen. */
    footer: @Composable RowScope.() -> Unit = {},
) {
    val context = LocalContext.current
    // Android 17, once the app targets it: a dashboard on the home network is out of reach until the user
    // allows the local network. Asked just before the first try; whatever the answer, the try is made, and
    // a refusal then reads as what it is: a server that cannot be reached.
    val askLocalNetwork = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { viewModel.submit() }
    val submit = {
        if (needsLocalNetworkPermission(context, viewModel.address)) askLocalNetwork.launch(LOCAL_NETWORK_PERMISSION) else viewModel.submit()
    }
    val refusedLocalNetwork = viewModel.error is HermesException.Unreachable && needsLocalNetworkPermission(context, viewModel.address)
    LifecycleResumeEffect(viewModel) {
        viewModel.returnedFromBrowser()
        onPauseOrDispose { viewModel.leftForBrowser() }
    }
    SignInContent(
        address = viewModel.address,
        onAddressChange = viewModel::changeAddress,
        onAddDashboard = onAddDashboard,
        onBack = onBack,
        onScan = onScan,
        onPaste = onPaste,
        missed = missed,
        note = note,
        footer = footer,
        username = viewModel.username,
        onUsernameChange = { viewModel.username = it },
        password = viewModel.password,
        onPasswordChange = { viewModel.password = it },
        busy = viewModel.busy,
        canSubmit = viewModel.canSubmit,
        onSubmit = submit,
        inBrowser = viewModel.inBrowser,
        onSubmitInBrowser = {
            viewModel.submitInBrowser(
                // A browser tab on top of the app, sharing the user's browser sign-ins.
                show = { url ->
                    // Android freezes the app once the browser has covered it for a while, and the
                    // result of the sign-in arrives through the app: keep it running meanwhile.
                    try {
                        CustomTabsIntent.Builder().build().launchUrl(context, url.toUri())
                    } catch (_: ActivityNotFoundException) {
                        throw NoBrowserApp()
                    }
                    SignInWaitService.start(context.applicationContext)
                },
                // Back to the app, which closes the tab.
                done = {
                    SignInWaitService.stop(context.applicationContext)
                    context.startActivity(
                        Intent(context, MainActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    )
                },
            )
        },
        onCancelBrowser = viewModel::cancelBrowser,
        message = if (refusedLocalNetwork) stringResource(R.string.error_local_network) else viewModel.error?.let { errorText(it) },
        // Once an attempt has failed, its error says more than "your session ended".
        notice = if (sessionExpired && viewModel.error == null) stringResource(R.string.signin_expired) else null,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
// Internal for SignInScreenTest, which renders the form without a view model.
internal fun SignInContent(
    address: String,
    onAddressChange: (String) -> Unit,
    username: String,
    onUsernameChange: (String) -> Unit,
    password: String,
    onPasswordChange: (String) -> Unit,
    busy: Boolean,
    canSubmit: Boolean,
    onSubmit: () -> Unit,
    inBrowser: Boolean,
    onSubmitInBrowser: () -> Unit,
    onCancelBrowser: () -> Unit,
    message: String?,
    notice: String?,
    onAddDashboard: (() -> Unit)? = null,
    onBack: (() -> Unit)? = null,
    onScan: (() -> Unit)? = null,
    onPaste: (() -> Unit)? = null,
    missed: String? = null,
    note: String? = null,
    footer: @Composable RowScope.() -> Unit = {},
) {
    SecureWindow()
    var passwordVisible by remember { mutableStateOf(false) }
    // The browser was asked for before there was an address to send it to.
    var browserNeedsAddress by remember { mutableStateOf(false) }
    val addressFocus = remember { FocusRequester() }

    Scaffold(
        topBar = {
            AppTopBar(
                title = {},
                navigationIcon = { if (onBack != null) AppBackButton(onBack) },
                actions = {
                    if (onAddDashboard != null) {
                        TextButton(onClick = onAddDashboard, enabled = !busy) {
                            Text(stringResource(R.string.dashboards_add))
                        }
                    }
                },
            )
        },
    ) { innerPadding ->
        // At least as tall as the screen, so that the help sits at the bottom and the form a little above the
        // middle; it scrolls only when it must, with the keyboard up or the text made large.
        BoxWithConstraints(Modifier.fillMaxSize().padding(innerPadding).imePadding()) {
            val viewport = maxHeight
            Column(
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 480.dp)
                        .fillMaxWidth()
                        .heightIn(min = viewport)
                        .padding(horizontal = Spacing.extraLarge),
                ) {
                    // Weights share out only the room left over, so a little more goes below than above.
                    Spacer(Modifier.weight(1f))
                    Column(verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
                        BrandMark(48.dp, Modifier.align(Alignment.CenterHorizontally))
                        Text(
                            text = stringResource(R.string.action_sign_in),
                            modifier = Modifier.fillMaxWidth().padding(bottom = Spacing.large).semantics { heading() },
                            style = MaterialTheme.typography.headlineMedium,
                            textAlign = TextAlign.Center,
                        )
                        if (notice != null) {
                            Text(
                                text = notice,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.tertiary,
                            )
                        }
                        OutlinedTextField(
                            value = address,
                            onValueChange = {
                                browserNeedsAddress = false
                                onAddressChange(it)
                            },
                            modifier = Modifier.fillMaxWidth().focusRequester(addressFocus),
                            enabled = !busy,
                            singleLine = true,
                            leadingIcon = { FieldIcon(R.drawable.ic_server_outline) },
                            label = { Text(stringResource(R.string.field_address)) },
                            placeholder = { Text(stringResource(R.string.field_address_placeholder)) },
                            supportingText = if (browserNeedsAddress) {
                                { Text(stringResource(R.string.signin_browser_needs_address)) }
                            } else {
                                null
                            },
                            keyboardOptions = KeyboardOptions(
                                capitalization = KeyboardCapitalization.None,
                                autoCorrectEnabled = false,
                                // Ascii rather than Uri: with a Chinese keyboard, Uri still opens the
                                // Zhuyin layout, where an address cannot be typed directly.
                                keyboardType = KeyboardType.Ascii,
                                imeAction = ImeAction.Next,
                            ),
                        )
                        OutlinedTextField(
                            value = username,
                            onValueChange = onUsernameChange,
                            modifier = Modifier
                                .fillMaxWidth()
                                .semantics { contentType = ContentType.Username },
                            enabled = !busy,
                            singleLine = true,
                            leadingIcon = { FieldIcon(R.drawable.ic_person_outline) },
                            label = { Text(stringResource(R.string.field_username)) },
                            keyboardOptions = KeyboardOptions(
                                capitalization = KeyboardCapitalization.None,
                                autoCorrectEnabled = false,
                                keyboardType = KeyboardType.Ascii,
                                imeAction = ImeAction.Next,
                            ),
                        )
                        OutlinedTextField(
                            value = password,
                            onValueChange = onPasswordChange,
                            modifier = Modifier
                                .fillMaxWidth()
                                .semantics { contentType = ContentType.Password },
                            enabled = !busy,
                            singleLine = true,
                            leadingIcon = { FieldIcon(R.drawable.ic_lock_outline) },
                            label = { Text(stringResource(R.string.field_password)) },
                            visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                IconButton(onClick = { passwordVisible = !passwordVisible }) {
                                    Icon(
                                        painter = painterResource(
                                            if (passwordVisible) R.drawable.ic_visibility_off_outline else R.drawable.ic_visibility_outline,
                                        ),
                                        contentDescription = stringResource(
                                            if (passwordVisible) R.string.password_hide else R.string.password_show,
                                        ),
                                    )
                                }
                            },
                            keyboardOptions = KeyboardOptions(
                                autoCorrectEnabled = false,
                                keyboardType = KeyboardType.Password,
                                imeAction = ImeAction.Done,
                            ),
                            keyboardActions = KeyboardActions(onDone = { onSubmit() }),
                        )
                        if (message != null) {
                            Text(
                                text = message,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        Button(
                            onClick = onSubmit,
                            modifier = Modifier.fillMaxWidth().padding(top = Spacing.small),
                            enabled = canSubmit,
                        ) {
                            if (busy && !inBrowser) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    color = LocalContentColor.current,
                                    strokeWidth = 2.dp,
                                )
                            } else {
                                Text(stringResource(R.string.action_sign_in))
                            }
                        }
                        if (inBrowser) {
                            // For dashboards that sign in through an identity provider instead of a password.
                            Text(
                                text = stringResource(R.string.sign_in_browser_waiting),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            TextButton(onClick = onCancelBrowser, modifier = Modifier.fillMaxWidth()) {
                                Text(stringResource(R.string.action_cancel))
                            }
                        } else {
                            OrDivider()
                            // The other ways in, side by side: each fills in or replaces the form above.
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                                if (onScan != null) WayIn(R.drawable.ic_camera_outline, stringResource(R.string.connect_scan), enabled = !busy, onClick = onScan)
                                if (onPaste != null) WayIn(R.drawable.ic_copy_outline, stringResource(R.string.connect_paste), enabled = !busy, onClick = onPaste)
                                // Always on offer: without an address it says where one goes, rather than sitting greyed out unexplained.
                                WayIn(R.drawable.ic_globe, stringResource(R.string.signin_browser), enabled = !busy) {
                                    if (address.isBlank()) {
                                        browserNeedsAddress = true
                                        addressFocus.requestFocus()
                                    } else {
                                        onSubmitInBrowser()
                                    }
                                }
                            }
                            if (missed != null) {
                                Text(
                                    missed,
                                    modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.error,
                                    textAlign = TextAlign.Center,
                                )
                            }
                            if (note != null) {
                                Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    Spacer(Modifier.weight(1.4f))
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = Spacing.large, bottom = Spacing.small),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                        content = footer,
                    )
                }
            }
        }
    }
}

/** A field's leading icon: drawn in outline and a size down, so that what is typed leads. */
@Composable
private fun FieldIcon(icon: Int) {
    Icon(painterResource(icon), null, Modifier.size(20.dp))
}

/** A line with "or" in the middle, between the form and the other ways in. */
@Composable
private fun OrDivider() {
    Row(Modifier.padding(vertical = Spacing.small), verticalAlignment = Alignment.CenterVertically) {
        HorizontalDivider(Modifier.weight(1f))
        Text(
            stringResource(R.string.signin_or),
            modifier = Modifier.padding(horizontal = Spacing.medium),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        HorizontalDivider(Modifier.weight(1f))
    }
}

/** Another way in: a round button with its name under it, read out as one button. */
@Composable
private fun WayIn(icon: Int, label: String, enabled: Boolean, onClick: () -> Unit) {
    val alpha = if (enabled) 1f else .38f
    Column(
        modifier = Modifier
            .widthIn(min = 88.dp)
            .clip(MaterialTheme.shapes.medium)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(Spacing.small),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.small),
    ) {
        Box(
            modifier = Modifier
                .size(52.dp)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(icon), null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha))
        }
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha))
    }
}

@Preview(showBackground = true)
@Composable
private fun SignInPreview() {
    TalariaTheme {
        SignInContent(
            address = "http://100.64.0.1:9119",
            onAddressChange = {},
            username = "jesse",
            onUsernameChange = {},
            password = "secret",
            onPasswordChange = {},
            busy = false,
            canSubmit = true,
            onSubmit = {},
            inBrowser = false,
            onSubmitInBrowser = {},
            onCancelBrowser = {},
            message = stringResource(R.string.error_invalid_credentials),
            notice = null,
        )
    }
}

/** The permission Android 17 puts in front of addresses on the home network. */
private const val LOCAL_NETWORK_PERMISSION = "android.permission.ACCESS_LOCAL_NETWORK"
private const val ANDROID_17 = 37

/**
 * Whether the system would stop the app from reaching the dashboard at [typed]: Android 17 or
 * later, an app that targets it, an address on the local network, and no permission yet.
 */
private fun needsLocalNetworkPermission(context: Context, typed: String): Boolean {
    if (Build.VERSION.SDK_INT < ANDROID_17 || context.applicationInfo.targetSdkVersion < ANDROID_17) return false
    val address = try {
        ServerAddress.parse(typed)
    } catch (_: AddressException) {
        return false
    }
    return address.onLocalNetwork && ContextCompat.checkSelfPermission(context, LOCAL_NETWORK_PERMISSION) != PackageManager.PERMISSION_GRANTED
}
