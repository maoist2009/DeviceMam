// SPDX-License-Identifier: GPL-3.0-only
package com.rosan.installer.framework.provider

import androidx.core.content.FileProvider

/**
 * Distinct FileProvider subclass for InstallerX so Manifest Merger in :app
 * does not collide with Exclave's androidx.core.content.FileProvider entry.
 */
class InstallerFileProvider : FileProvider()
