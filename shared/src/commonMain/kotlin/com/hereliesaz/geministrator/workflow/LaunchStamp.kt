package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.idTail

/**
 * The stamp a new launch's ids are made of (`run-<stamp>`, `workflow-<stamp>`, `project-<stamp>`): the clock's millisecond [now]
 * and a random tail. The clock alone repeats (two launches in one millisecond, a clock that stepped back, two devices), and the
 * stores replace a record that has the id they are given; with the tail no two launches share an id.
 */
internal fun launchStamp(now: Long): String = "$now-${idTail()}"
