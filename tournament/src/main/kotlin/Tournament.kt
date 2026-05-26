import dev.robocode.tankroyale.runner.BattleRunner
import dev.robocode.tankroyale.runner.BattleSetup
import dev.robocode.tankroyale.runner.BotEntry
import dev.robocode.tankroyale.runner.ConnectedBot
import java.io.File
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicBoolean
import java.util.logging.Level
import java.util.logging.Logger

// ---------------------------------------------------------------------------
// Entry point
// ---------------------------------------------------------------------------

fun main() {
    suppressVerboseLogging()

    val config = TournamentConfig.fromEnv()
    config.print()

    BattleRunner.create {
        openServer(config.serverPort).serverTps(config.tps).suppressServerOutput()
    }.use { runner ->
        println("Server started at ws://localhost:${config.serverPort}\n")

        if (config.connectMode) {
            runConnectMode(runner, config)
        } else if (config.watchMode) {
            runWatchMode(runner, config)
        } else {
            val bots = discoverBots(config.botsDir!!)
            require(bots.size >= 2) { "Need at least 2 bots, found ${bots.size} in ${config.botsDir}" }
            println("Bots (${bots.size}): ${bots.joinToString(", ") { it.name }}\n")
            val scores: MutableMap<String, BotStats> =
                bots.associate { it.name to BotStats(it.name) }.toMutableMap()

            if (!config.autoStart) {
                print("Press [Enter] when ready to start...")
                System.out.flush()
                readLine()
            }
            println()
            when {
                config.melee -> {
                    val totalGames = if (config.games > 0) config.games else 1
                    println("Running $totalGames melee match(es) with all ${bots.size} bots...\n")
                    repeat(totalGames) { i ->
                        runMatch(runner, i + 1, totalGames, bots, config.rounds, config.tps, config.turnTimeoutMs, scores)
                    }
                }
                else -> {
                    val allPairs = roundRobin(bots)
                    val pairs = if (config.games > 0) allPairs.take(config.games) else allPairs
                    println("Running ${pairs.size} 1v1 matches (${config.rounds} round(s) each)...\n")
                    pairs.forEachIndexed { i, (a, b) ->
                        runMatch(runner, i + 1, pairs.size, listOf(a, b), config.rounds, config.tps, config.turnTimeoutMs, scores)
                    }
                }
            }

            printLeaderboard(scores, final = true)
            saveResults(scores, config.outFile)
        }
    }
}

// ---------------------------------------------------------------------------
// Configuration
// ---------------------------------------------------------------------------

data class TournamentConfig(
    val botsDir: File?,
    val serverPort: Int,
    val melee: Boolean,
    val rounds: Int,
    val tps: Int,
    val turnTimeoutMs: Int,
    val outFile: File,
    val autoStart: Boolean,
    val connectMode: Boolean,
    val watchMode: Boolean,
    val games: Int,      // 0 = unlimited
) {
    fun print() {
        println("=== Tank Royale Tournament ===")
        if (connectMode) {
            println("  Mode      : connect (bots self-connect)")
            println("  Games     : ${if (games <= 0) "unlimited" else games.toString()}")
        } else if (watchMode) {
            println("  Mode      : watch (upload bots to ${botsDir?.absolutePath})")
            println("  Games     : ${if (games <= 0) "unlimited" else games.toString()}")
        } else {
            println("  Bots dir  : $botsDir")
            println("  Mode      : ${if (melee) "melee (all vs all)" else "classic (1v1)"}")
            if (games > 0) println("  Games     : $games (cap)")
        }
        println("  Rounds    : $rounds")
        println("  Server    : ws://localhost:$serverPort (open — GUI can connect)")
        println("  TPS       : ${if (tps < 0) "unlimited" else tps.toString()}")
        println("  Turn tmout: ${turnTimeoutMs}ms")
        if (!connectMode && !watchMode) println("  Output    : $outFile")
        println()
    }

    companion object {
        fun fromEnv(): TournamentConfig {
            val connectMode = System.getenv("CONNECT_MODE")?.lowercase() == "true"
            val watchMode   = !connectMode && System.getenv("WATCH_MODE")?.lowercase() == "true"
            return TournamentConfig(
                botsDir        = if (connectMode) null else resolveBotsDir(),
                serverPort     = System.getenv("SERVER_PORT")?.toIntOrNull() ?: 7655,
                melee          = System.getenv("MELEE")?.lowercase() == "true",
                rounds         = System.getenv("ROUNDS")?.toIntOrNull()?.coerceAtLeast(1) ?: 1,
                tps            = System.getenv("TPS")?.toIntOrNull() ?: -1,
                turnTimeoutMs  = System.getenv("TURN_TIMEOUT_MS")?.toIntOrNull()?.coerceAtLeast(1) ?: 30,
                outFile        = File(System.getenv("OUT_FILE") ?: "tournament-results.json"),
                autoStart      = System.getenv("AUTO_START")?.lowercase() == "true",
                connectMode    = connectMode,
                watchMode      = watchMode,
                games          = System.getenv("GAMES")?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
            )
        }
    }
}

fun resolveBotsDir(): File {
    val envDir = System.getenv("BOTS_DIR")
    if (envDir != null) {
        val f = File(envDir)
        require(f.isDirectory) { "BOTS_DIR is not a directory: $envDir" }
        return f
    }
    // Walk up from cwd looking for sample-bots/python (works when run from repo root or subdir)
    var dir = File(".").canonicalFile
    repeat(4) {
        val candidate = File(dir, "sample-bots/python")
        if (candidate.isDirectory) return candidate
        dir = dir.parentFile ?: return@repeat
    }
    error(
        "Could not locate sample-bots/python. " +
        "Run from the repo root or set the BOTS_DIR environment variable."
    )
}

// ---------------------------------------------------------------------------
// Connect mode (bots self-connect; battles triggered interactively)
// ---------------------------------------------------------------------------

fun runConnectMode(runner: BattleRunner, config: TournamentConfig) {
    println("Connect your bots to ws://localhost:${config.serverPort}")
    println("Press [Enter] to start a battle with currently connected bots.")
    println("Press Ctrl+C to quit.\n")

    runner.start()

    val scores: MutableMap<String, BotStats> = mutableMapOf()
    val standingsPrinted = AtomicBoolean(false)

    Runtime.getRuntime().addShutdownHook(Thread {
        if (!standingsPrinted.getAndSet(true) && scores.isNotEmpty()) {
            println("\n⚡ Tournament stopped early — final standings:")
            printLeaderboard(scores, final = true)
            saveResults(scores, config.outFile)
        }
    })

    var battleNum = 1
    while (config.games <= 0 || battleNum <= config.games) {
        val connected = runner.connectedBots()
        if (connected.isEmpty()) {
            println("[No bots connected]")
        } else {
            println("[${connected.size} bot(s) connected: ${connected.joinToString(", ") { it.displayText }}]")
        }

        print("Battle #$battleNum — press [Enter] to start (Ctrl+C to quit)... ")
        System.out.flush()
        readLine() ?: break

        val bots = runner.connectedBots()
        if (bots.size < 2) {
            println("Need at least 2 bots connected (${bots.size} found). Please connect more bots.\n")
            continue
        }

        val setup = if (config.melee) {
            BattleSetup.melee {
                minNumberOfParticipants = 2
                arenaWidth = 800
                arenaHeight = 600
                numberOfRounds = config.rounds
                defaultTurnsPerSecond = config.tps
                turnTimeoutMicros = config.turnTimeoutMs * 1000
            }
        } else {
            BattleSetup.classic {
                numberOfRounds = config.rounds
                defaultTurnsPerSecond = config.tps
                turnTimeoutMicros = config.turnTimeoutMs * 1000
            }
        }

        println("── Game $battleNum ─────────────────────────────────────────────────")
        try {
            val results = runner.runBattleWithConnectedBots(setup)
            results.results.forEach { r ->
                scores.getOrPut(r.name) { BotStats(r.name) }.apply {
                    games++
                    wins += r.firstPlaces
                    secondPlaces += r.secondPlaces
                    thirdPlaces += r.thirdPlaces
                    totalScore += r.totalScore
                    survival += r.survival
                    lastSurvivorBonus += r.lastSurvivorBonus
                    bulletDamage += r.bulletDamage
                    bulletKillBonus += r.bulletKillBonus
                    ramDamage += r.ramDamage
                    ramKillBonus += r.ramKillBonus
                }
            }
            printGameResult(results.results)
            printLeaderboard(scores)
        } catch (e: Exception) {
            println("  ✗ FAILED: ${e.message}\n")
        }
        println("Bots may now update and reconnect. Ready for the next battle.\n")
        battleNum++
    }

    if (scores.isNotEmpty() && !standingsPrinted.getAndSet(true)) {
        printLeaderboard(scores, final = true)
        saveResults(scores, config.outFile)
    }

    println("\nTournament complete. Press [Enter] to shut down the server...")
    System.out.flush()
    readLine()
}

// ---------------------------------------------------------------------------
// Watch mode — bot folder watching + interactive boot
// ---------------------------------------------------------------------------

enum class BotStatus { PENDING, BOOTING, RUNNING, FAILED }

data class WatchedBot(
    val dirName: String,
    val dir: File,
    val displayName: String,        // from JSON "name" field, or dirName
    var lastMtime: Long = 0L,
    var lastChanged: Long = 0L,
    var bootingAt: Long = 0L,
    var status: BotStatus = BotStatus.PENDING,
    var error: String? = null,
)

private const val DEBOUNCE_MS = 2_000L
private const val BOOT_TIMEOUT_MS = 20_000L
private const val WATCH_THREAD_JOIN_TIMEOUT_MS = 2_000L

fun runWatchMode(runner: BattleRunner, config: TournamentConfig) {
    val botsDir = config.botsDir!!
    botsDir.mkdirs()

    runner.start()

    val watched = LinkedHashMap<String, WatchedBot>()
    val scores = mutableMapOf<String, BotStats>()
    val standingsPrinted = AtomicBoolean(false)

    Runtime.getRuntime().addShutdownHook(Thread {
        if (!standingsPrinted.getAndSet(true) && scores.isNotEmpty()) {
            println("\n⚡ Tournament stopped early — final standings:")
            printLeaderboard(scores, final = true)
            saveResults(scores, config.outFile)
        }
    })

    val watchThread = Thread({
        while (!Thread.interrupted()) {
            try { Thread.sleep(1000) } catch (_: InterruptedException) { break }
            val now = System.currentTimeMillis()
            val dirs = (botsDir.listFiles() ?: emptyArray()).filter { it.isDirectory }

            synchronized(watched) {
                for (dir in dirs) {
                    val mtime = dir.walkTopDown().maxOfOrNull { it.lastModified() } ?: dir.lastModified()
                    val entry = watched.getOrPut(dir.name) {
                        WatchedBot(
                            dirName     = dir.name,
                            dir         = dir,
                            displayName = readBotDisplayName(dir),
                            lastMtime   = mtime,
                            lastChanged = now,
                        )
                    }

                    if (mtime != entry.lastMtime) {
                        entry.lastMtime = mtime
                        entry.lastChanged = now
                        if (entry.status == BotStatus.RUNNING || entry.status == BotStatus.FAILED) {
                            runner.stopBotsByPath(dir.toPath())
                            entry.status = BotStatus.PENDING
                            entry.error = null
                        }
                    }

                    // Stable long enough → boot
                    if (entry.status == BotStatus.PENDING && now - entry.lastChanged >= DEBOUNCE_MS) {
                        try {
                            runner.bootBot(dir.toPath())
                            entry.status = BotStatus.BOOTING
                            entry.bootingAt = now
                        } catch (e: Exception) {
                            entry.status = BotStatus.FAILED
                            entry.error = e.message
                        }
                    }
                }

                // Detect newly connected bots and boot timeouts
                val connectedNames = runner.connectedBots().map { it.name.lowercase() }.toSet()
                for (entry in watched.values) {
                    when (entry.status) {
                        BotStatus.BOOTING -> when {
                            entry.displayName.lowercase() in connectedNames ->
                                entry.status = BotStatus.RUNNING
                            now - entry.bootingAt > BOOT_TIMEOUT_MS -> {
                                entry.status = BotStatus.FAILED
                                entry.error = "Timed out waiting to connect (${BOOT_TIMEOUT_MS / 1000}s)"
                            }
                            else -> {}
                        }
                        else -> {}
                    }
                }
            }

            printWatchStatus(watched, botsDir, config.serverPort)
        }
    }, "watch-thread")
    watchThread.isDaemon = true
    watchThread.start()

    readLine()
    watchThread.interrupt()
    try {
        watchThread.join(WATCH_THREAD_JOIN_TIMEOUT_MS)
    } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
    }

    val ready = synchronized(watched) { watched.values.filter { it.status == BotStatus.RUNNING } }
    if (ready.isEmpty()) {
        println("No bots ready. Exiting.")
        return
    }

    println("\nStarting tournament with ${ready.size} bot(s): ${ready.joinToString(", ") { it.displayName }}\n")

    var battleNum = 1
    while (config.games <= 0 || battleNum <= config.games) {
        val setup = if (config.melee) {
            BattleSetup.melee {
                minNumberOfParticipants = 2
                arenaWidth = 800
                arenaHeight = 600
                numberOfRounds = config.rounds
                defaultTurnsPerSecond = config.tps
                turnTimeoutMicros = config.turnTimeoutMs * 1000
            }
        } else {
            BattleSetup.classic {
                numberOfRounds = config.rounds
                defaultTurnsPerSecond = config.tps
                turnTimeoutMicros = config.turnTimeoutMs * 1000
            }
        }

        println("── Game $battleNum ──────────────────────────────────────────────────")
        try {
            val results = runner.runBattleWithConnectedBots(setup)
            results.results.forEach { r ->
                scores.getOrPut(r.name) { BotStats(r.name) }.apply {
                    games++
                    wins += r.firstPlaces
                    secondPlaces += r.secondPlaces
                    thirdPlaces += r.thirdPlaces
                    totalScore += r.totalScore
                    survival += r.survival
                    lastSurvivorBonus += r.lastSurvivorBonus
                    bulletDamage += r.bulletDamage
                    bulletKillBonus += r.bulletKillBonus
                    ramDamage += r.ramDamage
                    ramKillBonus += r.ramKillBonus
                }
            }
            printGameResult(results.results)
            printLeaderboard(scores)
        } catch (e: Exception) {
            println("  ✗ FAILED: ${e.message}\n")
        }
        battleNum++
    }

    if (scores.isNotEmpty() && !standingsPrinted.getAndSet(true)) {
        printLeaderboard(scores, final = true)
        saveResults(scores, config.outFile)
    }

    println("\nTournament complete. Press [Enter] to shut down the server...")
    System.out.flush()
    readLine()
}

fun readBotDisplayName(dir: File): String {
    val json = File(dir, "${dir.name}.json")
    if (!json.exists()) return dir.name
    return try {
        val match = Regex(""""name"\s*:\s*"([^"]+)"""").find(json.readText())
        match?.groupValues?.get(1) ?: dir.name
    } catch (_: Exception) {
        dir.name
    }
}

fun printWatchStatus(watched: Map<String, WatchedBot>, botsDir: File, serverPort: Int) {
    print("\u001B[2J\u001B[H") // clear screen
    println("=== Watching for bots ===")
    println("Upload server: see bot-upload-server.py  |  ws://localhost:$serverPort (GUI can connect)")
    println("Bot folder   : ${botsDir.absolutePath}\n")

    if (watched.isEmpty()) {
        println("  (no bots uploaded yet)")
    } else {
        synchronized(watched) {
            for (entry in watched.values) {
                val icon = when (entry.status) {
                    BotStatus.RUNNING  -> "✓"
                    BotStatus.FAILED   -> "✗"
                    BotStatus.BOOTING  -> "⟳"
                    BotStatus.PENDING  -> "·"
                }
                val statusText = when (entry.status) {
                    BotStatus.RUNNING  -> "ready"
                    BotStatus.BOOTING  -> "booting..."
                    BotStatus.PENDING  -> "waiting for files to settle..."
                    BotStatus.FAILED   -> "FAILED: ${entry.error}"
                }
                println("  $icon  ${entry.displayName.padEnd(24)} [$statusText]")
            }
        }
    }

    val ready = watched.values.count { it.status == BotStatus.RUNNING }
    val failed = watched.values.count { it.status == BotStatus.FAILED }
    println()
    print("  $ready bot(s) ready")
    if (failed > 0) print(", $failed FAILED")
    println(" — press [Enter] to start the tournament, Ctrl+C to quit")
}


fun discoverBots(botsDir: File): List<File> =
    (botsDir.listFiles() ?: emptyArray())
        .filter { it.isDirectory }
        .filter { File(it, "${it.name}.json").exists() }
        .filterNot { isTeamDirectory(it) }
        .sortedBy { it.name }

/** Returns true if the bot JSON has a `teamMembers` field (i.e. it's a team entry, not a bot). */
fun isTeamDirectory(dir: File): Boolean {
    val json = File(dir, "${dir.name}.json").readText()
    return "\"teamMembers\"" in json
}

// ---------------------------------------------------------------------------
// Match running
// ---------------------------------------------------------------------------

fun runMatch(
    runner: BattleRunner,
    matchNum: Int,
    totalMatches: Int,
    bots: List<File>,
    rounds: Int,
    tps: Int,
    turnTimeoutMs: Int,
    scores: MutableMap<String, BotStats>,
) {
    println("── Game $matchNum / $totalMatches ─────────────────────────────────────")

    val setup = if (bots.size == 2) {
        BattleSetup.classic {
            numberOfRounds = rounds
            defaultTurnsPerSecond = tps
            turnTimeoutMicros = turnTimeoutMs * 1000
        }
    } else {
        BattleSetup.melee {
            minNumberOfParticipants = 2
            arenaWidth = 800
            arenaHeight = 600
            numberOfRounds = rounds
            defaultTurnsPerSecond = tps
            turnTimeoutMicros = turnTimeoutMs * 1000
        }
    }
    val botEntries = bots.map { BotEntry.of(it.absolutePath) }

    try {
        val results = runner.runBattle(setup, botEntries)
        results.results.forEach { r ->
            scores.getOrPut(r.name) { BotStats(r.name) }.apply {
                games++
                wins += r.firstPlaces
                secondPlaces += r.secondPlaces
                thirdPlaces += r.thirdPlaces
                totalScore += r.totalScore
                survival += r.survival
                lastSurvivorBonus += r.lastSurvivorBonus
                bulletDamage += r.bulletDamage
                bulletKillBonus += r.bulletKillBonus
                ramDamage += r.ramDamage
                ramKillBonus += r.ramKillBonus
            }
        }
        printGameResult(results.results)
        println()
        printLeaderboard(scores)
    } catch (e: Exception) {
        println("  ✗ FAILED: ${e.message}\n")
    }
}

// ---------------------------------------------------------------------------
// Scoring
// ---------------------------------------------------------------------------

data class BotStats(
    val name: String,
    var games: Int = 0,
    var wins: Int = 0,           // 1st-place rounds across all games
    var secondPlaces: Int = 0,
    var thirdPlaces: Int = 0,
    var totalScore: Int = 0,
    var survival: Int = 0,
    var lastSurvivorBonus: Int = 0,
    var bulletDamage: Int = 0,
    var bulletKillBonus: Int = 0,
    var ramDamage: Int = 0,
    var ramKillBonus: Int = 0,
)

/** Primary ranking: most game wins, tiebreak by total score. */
fun rankComparator(): Comparator<BotStats> =
    compareByDescending<BotStats> { it.wins }
        .thenByDescending { it.totalScore }

fun roundRobin(bots: List<File>): List<Pair<File, File>> = buildList {
    for (i in bots.indices) {
        for (j in i + 1 until bots.size) {
            add(bots[i] to bots[j])
        }
    }
}

// ---------------------------------------------------------------------------
// Output
// ---------------------------------------------------------------------------

/** Compact per-game ranking printed immediately after each battle. */
fun printGameResult(results: List<dev.robocode.tankroyale.runner.BotResult>) {
    println("  #   Bot                   Score  1st 2nd 3rd  BulletDmg  RamDmg")
    println("  ─── ───────────────────── ────── ─── ─── ───  ─────────  ──────")
    results.forEach { r ->
        println("  %-3d %-25s %6d  %3d %3d %3d  %9d  %6d".format(
            r.rank, r.name.take(25), r.totalScore,
            r.firstPlaces, r.secondPlaces, r.thirdPlaces,
            r.bulletDamage + r.bulletKillBonus,
            r.ramDamage + r.ramKillBonus,
        ))
    }
}

/** Running / final leaderboard — ranked by game wins, tiebreak by total score. */
fun printLeaderboard(scores: Map<String, BotStats>, final: Boolean = false) {
    val ranked = scores.values.filter { it.games > 0 }.sortedWith(rankComparator())
    val header = if (final) "FINAL TOURNAMENT STANDINGS" else "STANDINGS"
    println()
    println("  ╔════╦═══════════════════════════╦═══════╦═════╦═════╦═════╦══════════╦════════╦════════╗")
    println("  ║ #  ║ Bot                       ║ Score ║ Win ║ 2nd ║ 3rd ║ BulletDmg║ RamDmg ║ Games  ║")
    println("  ║    ║                           ║       ║ Rnd ║ Rnd ║ Rnd ║ +Bonus   ║+Bonus  ║        ║")
    println("  ╠════╬═══════════════════════════╬═══════╬═════╬═════╬═════╬══════════╬════════╬════════╣")
    ranked.forEachIndexed { i, s ->
        println("  ║ %-2d ║ %-25s ║ %5d ║ %3d ║ %3d ║ %3d ║ %8d ║ %6d ║ %6d ║".format(
            i + 1, s.name.take(25), s.totalScore,
            s.wins, s.secondPlaces, s.thirdPlaces,
            s.bulletDamage + s.bulletKillBonus,
            s.ramDamage + s.ramKillBonus,
            s.games,
        ))
    }
    println("  ╚════╩═══════════════════════════╩═══════╩═════╩═════╩═════╩══════════╩════════╩════════╝")
    if (final) println("  Champion: ${ranked.firstOrNull()?.name ?: "—"} 🏆")
    println()
}

fun saveResults(scores: Map<String, BotStats>, outFile: File) {
    val ranked = scores.values.filter { it.games > 0 }.sortedWith(rankComparator())
    val json = buildString {
        appendLine("[")
        ranked.forEachIndexed { i, s ->
            val comma = if (i < ranked.size - 1) "," else ""
            appendLine("""  {
    "rank": ${i + 1},
    "name": "${s.name}",
    "games": ${s.games},
    "wins": ${s.wins},
    "secondPlaces": ${s.secondPlaces},
    "thirdPlaces": ${s.thirdPlaces},
    "totalScore": ${s.totalScore},
    "survival": ${s.survival},
    "lastSurvivorBonus": ${s.lastSurvivorBonus},
    "bulletDamage": ${s.bulletDamage},
    "bulletKillBonus": ${s.bulletKillBonus},
    "ramDamage": ${s.ramDamage},
    "ramKillBonus": ${s.ramKillBonus}
  }$comma""")
        }
        append("]")
    }
    outFile.writeText(json)
    println("Results saved → ${outFile.absolutePath}")
}

// ---------------------------------------------------------------------------
// Helpers
// ---------------------------------------------------------------------------

fun suppressVerboseLogging() {
    Logger.getLogger("dev.robocode.tankroyale").level = Level.WARNING
    Logger.getLogger("").level = Level.WARNING
}
