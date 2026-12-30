package com.hereliesaz.aive

import android.content.Context
import android.content.Intent
import com.hereliesaz.geministrator.AI_OUTPUT_REPORT_SUBJECT
import com.hereliesaz.geministrator.AiOutputReport
import com.hereliesaz.geministrator.reportBody

/**
 * Google Play's AI-generated content policy asks for an in-app way to report offensive AI output. The log's Report link (on what a creature
 * said) hands the text to the share sheet, pre-filled: the keeper reads it and sends it where they choose. Nothing is sent by the app itself.
 */
internal object AiOutputReporting {
    const val isSupported: Boolean = true

    /** The support address the report is addressed to. The keeper can still change it before sending. */
    const val SUPPORT_EMAIL: String = "hereliesaz@gmail.com"

    fun intent(report: AiOutputReport): Intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, AI_OUTPUT_REPORT_SUBJECT)
        putExtra(Intent.EXTRA_TEXT, report.reportBody())
        putExtra(Intent.EXTRA_EMAIL, arrayOf(SUPPORT_EMAIL))
    }

    /** What the log's Report link calls. */
    fun handler(context: Context): (AiOutputReport) -> Unit = { report(context, it) }

    fun report(context: Context, report: AiOutputReport) {
        context.startActivity(Intent.createChooser(intent(report), AI_OUTPUT_REPORT_SUBJECT).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
