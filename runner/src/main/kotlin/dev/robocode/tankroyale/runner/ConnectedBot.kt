package dev.robocode.tankroyale.runner

/**
 * Represents a bot currently connected to the server.
 * Obtained via [BattleRunner.connectedBots].
 */
data class ConnectedBot(
    val name: String,
    val version: String,
    val host: String,
    val port: Int,
) {
    val displayText: String get() = "$name $version"
}
