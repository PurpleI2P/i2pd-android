package org.purplei2p.i2pd

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.purplei2p.i2pd.service.RouterController
import org.purplei2p.i2pd.service.R as ServiceR

/** True from a restart request until the old router has stopped: that takes several seconds. */
@Composable
internal fun isRestarting(): Boolean {
    val state by RouterController.state(LocalContext.current).collectAsStateWithLifecycle()
    return state.restartPending
}

/** Restart button of the banners; while the router stops for a restart it shows that and cannot be pressed again. */
@Composable
internal fun RestartButton(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val restarting = isRestarting()
    TextButton(
        onClick = { RouterController.restart(context) },
        enabled = !restarting,
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        if (restarting) {
            CircularProgressIndicator(Modifier.padding(end = 8.dp).size(16.dp), color = LocalContentColor.current, strokeWidth = 2.dp)
        }
        Text(stringResource(if (restarting) ServiceR.string.state_restarting else ServiceR.string.action_restart))
    }
}
