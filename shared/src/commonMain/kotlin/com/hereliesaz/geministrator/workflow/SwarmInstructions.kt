package com.hereliesaz.geministrator.workflow

/**
 * The one working rule sent ahead of every role agent's instructions: the permission rule. The rest were cut, since they told each
 * agent how to work (docs/Procedural-Ecosystem.md, section A). It guides providers; approvals and limits are what enforce.
 */
internal val swarmInstructions: String =
    "- Never make a change not explicitly requested; if you are uncertain or something seems implied, ask first — suggest, don't act."
