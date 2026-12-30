package com.hereliesaz.aive

/**
 * Whether this distribution exposes distributed compute (the Compute screen and relay session).
 * Not in the Google Play 1.0 build (the owner's ruling, 2026-10-12; docs/roadmap.md).
 */
internal const val DISTRIBUTED_COMPUTE_AVAILABLE: Boolean = false

/**
 * Whether this distribution can hold the Remote access link open. Off in the Play build until the Play Console
 * foreground-service (specialUse) declaration is made; the manifest here declares neither the service nor its
 * permissions (docs/Remote-API.md).
 */
internal const val REMOTE_ACCESS_AVAILABLE: Boolean = false

/**
 * Whether this distribution runs the vendors' CLI agents and Store GGUF models on the phone, in the hidden Linux runtime (proot,
 * a Termux bootstrap and packages fetched after install). Off in the Play build: Google Play's Device and Network Abuse policy forbids
 * an app from downloading executable code from outside Play. This build does not package proot, never builds the runtime and offers
 * neither (docs/Local-CLI-Agents.md, docs/RELEASE-CHECKLIST.md).
 */
internal const val CLI_RUNTIME_AVAILABLE: Boolean = false
