package dev.robocode.tankroyale.runner.internal

import java.util.concurrent.TimeUnit
import java.util.logging.Logger

internal fun terminateProcess(
    process: Process,
    logger: Logger,
    processName: String,
    gracefulTimeoutMs: Long,
    forceTimeoutMs: Long,
): Boolean {
    try {
        if (process.waitFor(gracefulTimeoutMs, TimeUnit.MILLISECONDS)) {
            return true
        }
    } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
        return forceTerminateProcess(process, logger, processName, forceTimeoutMs)
    }

    return forceTerminateProcess(process, logger, processName, forceTimeoutMs)
}

private fun forceTerminateProcess(
    process: Process,
    logger: Logger,
    processName: String,
    forceTimeoutMs: Long,
): Boolean {
    process.destroyForcibly()

    try {
        if (process.waitFor(forceTimeoutMs, TimeUnit.MILLISECONDS)) {
            return true
        }
    } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
    }

    if (process.isAlive) {
        logger.severe("$processName did not terminate within ${forceTimeoutMs}ms after forceful shutdown")
        return false
    }
    return true
}
