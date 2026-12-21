package com.hereliesaz.aive

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

/**
 * Prominent disclosure shown before the user is sent to Accessibility settings. Plain Material 3: the Azphalt screens it was
 * written with were removed with the old shell, and this must still compile for the GitHub flavor.
 */
@Composable
internal fun InstalledGeminiBridgeDisclosure(
    onAgree: () -> Unit,
    onBack: () -> Unit,
) {
    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.gemini_bridge_disclosure_title), style = MaterialTheme.typography.headlineSmall)
        Text(stringResource(R.string.gemini_bridge_disclosure_body))
        Text(stringResource(R.string.gemini_bridge_disclosure_settings))
        Button(onClick = onAgree, shape = RectangleShape) { Text(stringResource(R.string.gemini_bridge_disclosure_agree)) }
        TextButton(onClick = onBack, shape = RectangleShape, border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.onSurface)) { Text(stringResource(R.string.gemini_bridge_disclosure_back)) }
    }
}
