package org.purplei2p.i2pd.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle.State
import androidx.lifecycle.ProcessLifecycleOwner
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/** How often status and log are taken from the router process: the less of them can be seen, the rarer. */
object PollInterval {
    const val OPEN_MS = 1_000L
    const val BACKGROUND_MS = 3_000L
    const val SCREEN_OFF_MS = 5_000L

    fun of(appOpen: Boolean, screenOn: Boolean): Long = when {
        !screenOn -> SCREEN_OFF_MS
        appOpen -> OPEN_MS
        else -> BACKGROUND_MS
    }

    /** Follows the app and the screen while the process lives; call once, on any thread. */
    fun flow(context: Context): Flow<Long> {
        val screenOn = MutableStateFlow(true)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                screenOn.value = intent.action == Intent.ACTION_SCREEN_ON
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        ContextCompat.registerReceiver(context.applicationContext, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        screenOn.value = context.getSystemService(PowerManager::class.java).isInteractive
        return combine(ProcessLifecycleOwner.get().lifecycle.currentStateFlow, screenOn) { state, on ->
            of(appOpen = state.isAtLeast(State.STARTED), screenOn = on)
        }.distinctUntilChanged()
    }
}
