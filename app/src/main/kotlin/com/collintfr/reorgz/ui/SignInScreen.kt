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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.collintfr.reorgz.core.*

/** Shows the server's page for an email program. What the user types goes there, and the app doesn't keep it. */
@Composable
fun SignInScreen(program: MailProgram) {
    val ui = LocalUi.current
    var address by remember { mutableStateOf<String?>(null) }
    var trouble by remember { mutableStateOf("") }
    LaunchedEffect(program) { ui.ask({ trouble = it }) { address = ui.graph.thoughty.signIn(program) } }
    Page(stringResource(nameOf(program))) { inside ->
        Column(Modifier.padding(inside).fillMaxSize().imePadding()) {
            if (trouble.isNotEmpty()) Trouble(trouble, Modifier.padding(16.dp))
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
