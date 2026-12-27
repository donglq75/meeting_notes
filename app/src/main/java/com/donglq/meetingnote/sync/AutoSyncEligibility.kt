package com.donglq.meetingnote.sync

/**
 * Automatic Vault synchronization is allowed only while enabled and while the
 * owning Activity is visible to the user. Manual sync is handled separately.
 */
internal fun shouldRunAutoSync(enabled: Boolean, foreground: Boolean): Boolean =
    enabled && foreground
