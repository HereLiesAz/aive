package com.hereliesaz.geministrator

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.licences_app
import com.hereliesaz.geministrator.resources.licences_layout
import com.hereliesaz.geministrator.resources.licences_notice
import com.hereliesaz.geministrator.resources.licences_third_party
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** The licence files the build packs into every app (`bundleAiveDocs` in shared/build.gradle.kts). */
internal enum class LicenceFile(val file: String, val title: StringResource) {
    ThirdParty("THIRD_PARTY_NOTICES.md", Res.string.licences_third_party),
    App("LICENSE", Res.string.licences_app),
    Notice("NOTICE", Res.string.licences_notice),
    Layout("LICENSING", Res.string.licences_layout);

    suspend fun read(): String = Res.readBytes("files/legal/$file").decodeToString()
}

/** Each licence file as its own screen, shown as written. */
@Composable
internal fun LicencesSection() {
    SubScreens(
        LicenceFile.entries.map { licence ->
            MenuScreen(stringResource(licence.title), null, "licences-open-${licence.name.lowercase()}") {
                val text by produceState("", licence) { value = licence.read() }
                // Paragraph by paragraph: one block of several hundred lines measures slowly.
                text.split("\n\n").forEach { paragraph ->
                    BasicText(paragraph + "\n", Modifier.fillMaxWidth(), style = TextStyle(fontFamily = AzphaltFonts.text, fontSize = 13.sp, lineHeight = 18.sp, color = HudDim))
                }
            }
        },
    )
}
