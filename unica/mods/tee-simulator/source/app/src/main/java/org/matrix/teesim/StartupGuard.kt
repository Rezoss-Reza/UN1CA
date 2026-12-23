// Copyright (c) 2026 Rezoss
// SPDX-License-Identifier: GPL-3.0-or-later
package org.matrix.teesim

import java.io.File

/**
 * Detects whether an enabled standalone TEE injector (a KernelSU/Magisk module) owns this boot.
 * When one does, the ROM daemon stays idle rather than fighting it for the keystore hook — the
 * caller keeps the process alive instead of exiting, so init never restart-loops us.
 *
 * No state writes: inspection only.
 */
object StartupGuard {
    private val MODULE_IDS = listOf("teesim", "unica_teesim_runtime_fix", "unica_teesim_runtime_hotfix")

    /**
     * True when a competing injector module is installed and enabled (present without a `disable`
     * or `remove` marker) under the root manager's modules directories. A directory we can see but
     * cannot read is treated as enabled — conservatively assume it owns the boot. A root-manager
     * tree we cannot inspect at all is treated as absent (the ROM is the default and should run).
     */
    fun blockedByCompetingInjector(data: File = File("/data")): Boolean {
        val adb = File(data, "adb")
        if (!adb.exists()) return false
        val entries = adb.list() ?: run {
            SystemLogger.warning("StartupGuard: cannot inspect root-manager dir; assuming no competing injector")
            return false
        }
        for (name in listOf("modules", "modules_update")) {
            if (name !in entries) continue
            val names = File(adb, name).list() ?: continue
            for (id in MODULE_IDS) {
                if (id !in names) continue
                val markers = File(adb, "$name/$id").list()
                if (markers == null || ("disable" !in markers && "remove" !in markers)) return true
            }
        }
        return false
    }
}
