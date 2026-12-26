package com.collintfr.reorgz.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.collintfr.reorgz.R
import com.collintfr.reorgz.agent.LinkFailure
import com.collintfr.reorgz.core.*

/** What the user's server is connected to. Today that is only email. */
@Composable
fun ServicesScreen() = ColumnPage(stringResource(R.string.services)) {
    val ui = LocalUi.current
    val link by ui.graph.thoughty.data.collectAsState()
    val problem by ui.graph.thoughty.problem.collectAsState()
    problem?.let { Text(ui.graph.explain(it), color = MaterialTheme.colorScheme.error) }
    val state = link.state
    if (state.mail.isEmpty() && state.programs.isEmpty()) return@ColumnPage Hint(R.string.no_accounts)
    Hint(R.string.email_about)
    state.programs.forEach { p -> ProgramPart(p, state.mail.filter { it.program == p.program }, problem == null) }
    val others = state.mail.filter { it.program == null }
    if (others.isNotEmpty()) { Heading(R.string.other_email); others.forEach { AccountPart(it, false) } }
    if (state.mail.isNotEmpty()) OutlinedButton({ ui.act(Act.CheckMail); ui.say(R.string.email_checking) }, enabled = problem == null) { Text(stringResource(R.string.check_email)) }
}

private fun nameOf(program: MailProgram) = when (program) { MailProgram.PROTON -> R.string.proton; MailProgram.THUNDERBIRD -> R.string.thunderbird }

/** One email program on the server, and the accounts that the user signed in to there. */
@Composable
private fun ProgramPart(state: ProgramState, accounts: List<MailState>, isReachable: Boolean) {
    val ui = LocalUi.current
    val isThunderbird = state.program == MailProgram.THUNDERBIRD
    Heading(nameOf(state.program))
    val download = state.download
    if (!state.isReady) {
        Hint(stringResource(R.string.program_starts, stringResource(nameOf(state.program))))
        LinearProgressIndicator(Modifier.fillMaxWidth())
    } else when (download) {
        is Download.Running -> {
            val (percent, minutes) = download.percent.toInt() to download.minutes?.toInt()
            Text(if (minutes == null) stringResource(R.string.getting_email, percent) else pluralStringResource(R.plurals.getting_email_left, minutes, percent, minutes))
            LinearProgressIndicator({ percent / 100f }, Modifier.fillMaxWidth())
            Hint(R.string.getting_email_hint)
        }
        is Download.Done -> Hint(R.string.has_all_email)
        is Download.Failed -> Text(stringResource(R.string.getting_email_failed), color = MaterialTheme.colorScheme.error)
        is Download.Unknown -> if (accounts.isEmpty()) Hint(R.string.nobody_signed_in)
    }
    accounts.forEach { AccountPart(it, isReachable && !isThunderbird) }
    // Thunderbird has one window for everything.
    val isWindow = isThunderbird && accounts.isNotEmpty()
    OutlinedButton({ ui.go(Place.SignIn(state.program)) }, enabled = isReachable) { Text(stringResource(if (isWindow) R.string.open_thunderbird else R.string.add_account)) }
    if (isWindow) Hint(R.string.open_thunderbird_hint)
}

@Composable
private fun AccountPart(account: MailState, canSignOut: Boolean) = Card(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
    val ui = LocalUi.current
    var asks by remember { mutableStateOf(false) }
    var leaves by remember { mutableStateOf(false) }
    Column(Modifier.padding(16.dp), Arrangement.spacedBy(4.dp)) {
        Text(account.name, style = MaterialTheme.typography.titleMedium)
        if (account.address.isNotEmpty() && account.address != account.name) Text(account.address)
        if (account.problem.isEmpty()) Hint(account.last?.let { stringResource(R.string.email_checked, shortTime(it)) } ?: stringResource(R.string.email_not_checked))
        else Text(stringResource(R.string.email_problem, account.problem), color = MaterialTheme.colorScheme.error)
        if (leaves) Hint(R.string.signing_out) else if (canSignOut) TextButton({ asks = true }) { Text(stringResource(R.string.sign_out)) }
    }
    if (asks) Ask(stringResource(R.string.sign_out_of, account.name), stringResource(R.string.sign_out_about), R.string.sign_out, { asks = false }) {
        leaves = true
        ui.run {
            try { ui.graph.thoughty.act(Act.SignOut(account.name)); ui.say(R.string.signed_out) } catch (e: LinkFailure) { ui.tell(ui.graph.explain(e)) } finally { leaves = false }
        }
    }
}

/** Shows the server's page for an email program. What the user types goes there, and the app doesn't keep it. */
@Composable
fun SignInScreen(program: MailProgram) {
    val ui = LocalUi.current
    var address by remember { mutableStateOf<String?>(null) }
    var trouble by remember { mutableStateOf("") }
    LaunchedEffect(program) { try { address = ui.graph.thoughty.signIn(program) } catch (e: LinkFailure) { trouble = ui.graph.explain(e) } }
    Page(stringResource(nameOf(program))) { inside ->
        Column(Modifier.padding(inside).fillMaxSize().imePadding()) {
            if (trouble.isNotEmpty()) Text(trouble, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error)
            address?.let { ServerPage(it) { if (ui.here is Place.SignIn) ui.back() } }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun ServerPage(address: String, onDone: () -> Unit) = AndroidView({ context ->
    WebView(context).apply {
        // Without this, the page gets no height, and the window from the server doesn't show.
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        settings.javaScriptEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        // Only the page itself opens here. Proton's check for people opens in the phone's browser.
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url
                // The page goes there after the user signed in.
                if (url.toString() == "reorgz:done") onDone()
                if (url.scheme == "https" && url.host == "verify.proton.me") runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                return url.toString() != address
            }
        }
        loadUrl(address)
    }
}, Modifier.fillMaxSize(), onRelease = { it.destroy() })
