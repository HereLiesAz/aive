package com.hereliesaz.aive

import android.content.Context
import android.content.Intent

/** Offers [text] to the apps on this device through the system share sheet, under [title]. */
internal fun Context.shareText(text: String, title: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    startActivity(Intent.createChooser(send, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
