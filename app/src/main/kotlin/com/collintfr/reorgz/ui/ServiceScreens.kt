package com.collintfr.reorgz.ui

import android.annotation.SuppressLint
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.collintfr.reorgz.R
import com.collintfr.reorgz.agent.LinkFailure
import com.collintfr.reorgz.core.Act
import com.collintfr.reorgz.core.MailState

/** What the user's server is connected to. Today that is only email. */
@Composable
fun ServicesScreen() = ColumnPage(stringResource(R.string.services)) {
    val ui = LocalUi.current
    val link by ui.graph.thoughty.data.collectAsState()
    val problem by ui.graph.thoughty.problem.collectAsState()
    problem?.let { Text(ui.graph.explain(it), color = MaterialTheme.colorScheme.error) }
    Heading(R.string.email)
    val accounts = link.state.mail
    if (accounts.isEmpty()) return@ColumnPage Hint(R.string.no_accounts)
    Hint(R.string.email_about)
    accounts.forEach { AccountPart(it) }
    OutlinedButton({ ui.act(Act.CheckMail); ui.say(R.string.email_checking) }, enabled = problem == null) { Text(stringResource(R.string.check_email)) }
}

@Composable
private fun AccountPart(account: MailState) = Card(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
    val ui = LocalUi.current
    Column(Modifier.padding(16.dp), Arrangement.spacedBy(4.dp)) {
        Text(account.name, style = MaterialTheme.typography.titleMedium)
        if (account.address.isNotEmpty()) Text(account.address)
        account.last?.let { Hint(stringResource(R.string.email_checked, shortTime(it))) }
        if (account.problem.isNotEmpty()) Text(stringResource(R.string.email_problem, account.problem), color = MaterialTheme.colorScheme.error)
        // This works even if the last connection dropped, because the next one may not. The next screen explains a problem.
        if (account.canSignIn) Button({ ui.go(Place.SignIn(account.name)) }) { Text(stringResource(R.string.sign_in)) }
    }
}

/** Shows the sign-in page of the user's own server. What the user types goes there, and the app doesn't keep it. */
@Composable
fun SignInScreen(account: String) {
    val ui = LocalUi.current
    var address by remember { mutableStateOf<String?>(null) }
    var trouble by remember { mutableStateOf("") }
    LaunchedEffect(account) { try { address = ui.graph.thoughty.signIn(account) } catch (e: LinkFailure) { trouble = ui.graph.explain(e) } }
    DisposableEffect(account) { onDispose { if (address != null) ui.say(R.string.looks_soon) } }
    Page(stringResource(R.string.sign_in_to, account)) { inside ->
        Column(Modifier.padding(inside).fillMaxSize().imePadding()) {
            if (trouble.isNotEmpty()) Text(trouble, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error)
            address?.let { ServerPage(it) }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun ServerPage(address: String) = AndroidView({ context ->
    WebView(context).apply {
        settings.javaScriptEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        // Only the page itself opens here.
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = request.url.toString() != address
        }
        loadUrl(address)
    }
}, Modifier.fillMaxSize(), onRelease = { it.destroy() })
