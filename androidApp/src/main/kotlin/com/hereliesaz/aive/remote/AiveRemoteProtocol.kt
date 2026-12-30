package com.hereliesaz.aive.remote

/**
 * Wire contract of [AiveRemoteService], the bound service other apps signed with The Aive's key
 * (IDEaz) use to run prompts and launch workflows. Messages travel over [android.os.Messenger];
 * every field lives in the message's data Bundle. IDEaz keeps a copy of these constants
 * (`com.hereliesaz.ideaz.ai.aive.AiveRemoteProtocol`); change both together and bump [VERSION].
 * See docs/Remote-API.md.
 */
object AiveRemoteProtocol {
    /**
     * 2 added [KEY_LAUNCH_ID] and [MSG_LAUNCH_OUTCOME]; 3 added run events ([KEY_EVENTS],
     * [MSG_RUN_EVENT]). Older clients keep working: they never ask for events, so never get any.
     * 4 reports every live run instead of only the one on show, which [KEY_SHOWN] marks.
     */
    const val VERSION = 4

    /** Bind with this action and the target package set. */
    const val ACTION_BIND = "com.hereliesaz.aive.action.REMOTE"

    /**
     * Signature permission guarding the service; clients declare `uses-permission`. Both flavors
     * declare this same name, which Android allows only because both are signed with one key;
     * see docs/Remote-API.md before signing either flavor differently.
     */
    const val PERMISSION = "com.hereliesaz.aive.permission.REMOTE"

    // Requests (client -> Aive). Each carries KEY_REQUEST_ID and a replyTo Messenger.
    /** Run one prompt. Prompt text arrives through KEY_PROMPT_FD (a pipe), never the Bundle. */
    const val MSG_PROMPT = 1
    /**
     * Queue an orchestrated workflow; the client then opens Aive, which launches it. The RESULT
     * carries [KEY_LAUNCH_ID]; watchers later get a [MSG_LAUNCH_OUTCOME] for it.
     */
    const val MSG_LAUNCH_WORKFLOW = 2
    /**
     * Stream the status of every live workflow run until the client unbinds; [KEY_SHOWN] marks the
     * one Aive is showing. With [KEY_EVENTS] true it also streams their events ([MSG_RUN_EVENT]);
     * [KEY_RUN_ID] and [KEY_AFTER_SEQ] resume one run after the last event of it a client saw.
     */
    const val MSG_WATCH_RUN = 3

    // Replies (Aive -> client).
    const val MSG_RESULT = 101
    const val MSG_ERROR = 102
    const val MSG_RUN_STATUS = 103
    /** To watchers: a queued launch started ([KEY_LAUNCH_STARTED]) or failed ([KEY_ERROR]). */
    const val MSG_LAUNCH_OUTCOME = 104
    /**
     * To watchers that asked for [KEY_EVENTS]: one run event, its fields named by
     * [RemoteRunEventFields] (`type`, `runId`, `eventSeq`, `at`, ...). Read-only; gates are
     * decided on the device.
     */
    const val MSG_RUN_EVENT = 105

    const val KEY_VERSION = "version"
    const val KEY_REQUEST_ID = "requestId"
    /** ParcelFileDescriptor: read end of a pipe carrying the UTF-8 prompt. */
    const val KEY_PROMPT_FD = "promptFd"
    /** Optional Aive provider id (e.g. "kilo"); absent picks the first linked, then keyless. */
    const val KEY_PROVIDER_ID = "providerId"
    const val KEY_MODEL = "model"
    const val KEY_TEXT = "text"
    const val KEY_ERROR = "error"
    const val KEY_PROJECT_NAME = "projectName"
    const val KEY_OBJECTIVE = "objective"
    /** Optional `https://github.com/owner/name` the workflow works on. */
    const val KEY_REPOSITORY_URL = "repositoryUrl"
    /** Long: Aive's id for a queued launch, echoed in its [MSG_LAUNCH_OUTCOME]. */
    const val KEY_LAUNCH_ID = "launchId"
    /** Boolean: true when the launch started; false with [KEY_ERROR] when it failed or expired. */
    const val KEY_LAUNCH_STARTED = "launchStarted"
    const val KEY_RUN_ID = "runId"
    /** A [com.hereliesaz.geministrator.domain.WorkflowRunStatus] name. */
    const val KEY_RUN_STATUS = "runStatus"
    const val KEY_TASKS_TOTAL = "tasksTotal"
    const val KEY_TASKS_DONE = "tasksDone"
    const val KEY_PROGRESS_MESSAGE = "progressMessage"
    /** Boolean on [MSG_RUN_STATUS]: whether this is the run Aive is showing; the others go on in the background. */
    const val KEY_SHOWN = "shown"
    /** Boolean on [MSG_WATCH_RUN]: also stream run events. Absent (version 1 and 2 clients) is false. */
    const val KEY_EVENTS = "events"
    /** Long on [MSG_WATCH_RUN]: with [KEY_RUN_ID], send only that run's events after this `eventSeq`. */
    const val KEY_AFTER_SEQ = "afterSeq"

    /** Upper bound on a prompt read from the pipe. */
    const val MAX_PROMPT_BYTES = 4 * 1024 * 1024
}
