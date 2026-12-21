package com.hereliesaz.aive.crash

import com.hereliesaz.geministrator.share.PersonalTextRedaction

/**
 * Scrubs a stack trace before it is persisted for the crash-report gateway, which turns it into a
 * public GitHub issue. Exception messages can echo a request URL, a header, a token or an address;
 * the rules are [PersonalTextRedaction]'s.
 */
internal fun redactCrashTrace(trace: String): String =
    PersonalTextRedaction.redact(trace)
        .lineSequence()
        .joinToString("\n") { it.take(MAX_LINE_CHARS) }

/** An exception message line is cut to this many characters; stack frames are far shorter. */
private const val MAX_LINE_CHARS = 300
