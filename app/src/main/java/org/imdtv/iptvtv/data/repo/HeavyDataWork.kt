package org.imdtv.iptvtv.data.repo

import kotlinx.coroutines.sync.Mutex

/** Serialize expensive catalogue writes and whole-guide refreshes on memory-constrained TV devices.
 * UI reads and playback do not take this lock. The network operations remain cancellable coroutine work. */
internal val HeavyDataWork = Mutex()
