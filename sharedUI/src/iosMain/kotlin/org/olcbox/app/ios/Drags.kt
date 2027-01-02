package org.olcbox.app.ios

import androidx.compose.foundation.ComposeFoundationFlags
import androidx.compose.foundation.ExperimentalFoundationApi
import platform.Foundation.NSProcessInfo

/**
 * What a finger drags is let go at the finger's own speed.
 *
 * Compose 1.13.0 takes that speed on an iPhone from the finger's place inside what it drags. A
 * sheet goes down with the finger, so the place does not change, the speed comes out as none, and
 * a short swipe sent the sheet back up. With these two off the way of the dragged thing itself is
 * counted in, as it was before 1.13.
 *
 * To go with Compose 1.14, which takes the finger's place on the screen (`originalEventPosition` in
 * its PlatformVelocityTracker.ios.kt): with both, the way would be counted twice.
 * `SheetSwipeTest` in scripts/ios-ui holds it on a simulator.
 *
 * Called before the first screen is made: the library reads both at every touch.
 */
@OptIn(ExperimentalFoundationApi::class)
internal fun countTheDraggedWay() {
    if (NSProcessInfo.processInfo.environment["GL_DRAGS_AS_BEFORE"] != null) return // lab only
    ComposeFoundationFlags.isDraggableVelocityTrackerFixEnabled = false
    ComposeFoundationFlags.isDragNodeOffsetDoubleCountingFixEnabled = false
}
