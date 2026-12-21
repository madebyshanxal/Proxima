// SPDX-License-Identifier: GPL-3.0-or-later
package dev.shanxal.proxima.shizuku;

interface IShellService {
    /** Runs one of Proxima's fixed, read-mostly commands as the shell user; returns stdout. */
    String run(int command, String argument) = 1;
    /** Shizuku's reserved transaction for destroying a user service. */
    void destroy() = 16777114;
}
