package org.purplei2p.i2pd

import org.junit.Assert.assertTrue
import org.junit.Test
import org.purplei2p.i2pd.config.OptionOverlay
import org.purplei2p.i2pd.config.TunnelParams
import org.purplei2p.i2pd.config.TunnelType

/** Every field the user sees in basic settings and tunnel forms has a translated label, not an i2pd name. */
class LabelsTest {

    @Test
    fun `basic options have labels`() {
        val missing = OptionOverlay.basicNames.filter { optionLabelRes(it) == null }
        assertTrue("Basic options without a label: $missing", missing.isEmpty())
    }

    @Test
    fun `tunnel parameters have labels`() {
        val missing = TunnelType.entries.flatMap { type ->
            (TunnelParams.params(type) + TunnelParams.i2cp).map { it.key }.filter { tunnelParamLabelRes(it, type) == null }
        }.distinct()
        assertTrue("Tunnel parameters without a label: $missing", missing.isEmpty())
    }
}
