package org.purplei2p.i2pd

import android.annotation.SuppressLint
import android.webkit.HttpAuthHandler
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import org.purplei2p.i2pd.service.RouterController
import java.io.IOException

private val LOOPBACK_HOSTS = setOf("127.0.0.1", "localhost", "[::1]", "::1")

/** i2pd web console. Navigation outside loopback is blocked. A password set for it (http.auth) is entered from the config. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WebConsoleScreen(url: String, onBack: () -> Unit) {
    val config = RouterController.config(LocalContext.current)
    // Null until read: the page asks for the password at once
    val login by produceState<Login?>(null) {
        value = try {
            val started = config.loadStarted()
            Login(started.effectiveValue("http.user").orEmpty(), started.effectiveValue("http.pass").orEmpty())
        } catch (e: IOException) {
            Login("", "")
        }
    }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack) { Text(stringResource(R.string.action_back)) }
                Text(url, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val (user, password) = login ?: return@Column
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { context ->
                    WebView(context).apply {
                        settings.javaScriptEnabled = true
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        webViewClient = object : WebViewClient() {
                            /** Server of the page being shown: the console links to the torrents page on another port. */
                            private var server = url.toUri().authority

                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                if (request.url.host !in LOOPBACK_HOSTS) return true
                                // "Force shutdown" only sets a flag of the i2pd daemon that nobody reads here: stop the router as the app does.
                                // Only by a tap in the console itself, not from the torrents page
                                if (request.hasGesture() && server == url.toUri().authority && request.url.authority == server &&
                                    request.url.getQueryParameter("cmd") == "terminate"
                                ) {
                                    RouterController.stopNow(context)
                                    onBack()
                                    return true
                                }
                                if (request.isForMainFrame) server = request.url.authority
                                return false
                            }

                            override fun onReceivedHttpAuthRequest(view: WebView, handler: HttpAuthHandler, host: String, realm: String) {
                                // False after a refused password: do not repeat it
                                val first = handler.useHttpAuthUsernamePassword()
                                if (first && password.isNotEmpty() && server == url.toUri().authority) {
                                    handler.proceed(user, password)
                                } else {
                                    handler.cancel()
                                }
                            }
                        }
                        loadUrl(url)
                    }
                },
                onRelease = { it.destroy() },
            )
        }
    }
}

private data class Login(val user: String, val password: String)

/** True if [url] points to this device, so it may be shown in the web console. */
fun isLoopbackUrl(url: String): Boolean = url.toUri().host in LOOPBACK_HOSTS
