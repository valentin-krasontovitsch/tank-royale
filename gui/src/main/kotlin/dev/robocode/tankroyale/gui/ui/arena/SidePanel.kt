package dev.robocode.tankroyale.gui.ui.arena

import dev.robocode.tankroyale.client.model.GameStartedEvent
import dev.robocode.tankroyale.client.model.Participant
import dev.robocode.tankroyale.client.model.TickEvent
import dev.robocode.tankroyale.common.event.Event
import dev.robocode.tankroyale.gui.client.ClientEvents
import dev.robocode.tankroyale.gui.settings.ConfigSettings
import dev.robocode.tankroyale.gui.settings.TankColorMode
import dev.robocode.tankroyale.gui.ui.arena.ColorConstant.DEFAULT_BODY_COLOR
import dev.robocode.tankroyale.gui.ui.console.BotConsoleFrame
import dev.robocode.tankroyale.gui.ui.extensions.WindowExt.onClosing
import dev.robocode.tankroyale.gui.util.ColorUtil.Companion.fromString
import dev.robocode.tankroyale.gui.util.EDT
import java.awt.Dimension
import javax.swing.BoxLayout
import javax.swing.JButton
import javax.swing.JPanel

typealias BotIdentifier = String

object SidePanel : JPanel() {

    private const val WIDTH = 160

    private val buttonsMap = HashMap<BotIdentifier, JButton>()
    private val idToButton = HashMap<Int, BotButton>()
    private val coloredBotIds = mutableSetOf<Int>()
    private val consoleMap = HashMap<BotIdentifier, BotConsoleFrame>()
    private val buttonsEvent = Event<BotButton>() // shared between all buttons

    init {
        preferredSize = Dimension(WIDTH, Int.MAX_VALUE)

        layout = BoxLayout(this, BoxLayout.Y_AXIS)

        ClientEvents.onGameStarted.on(SidePanel) { onGameStarted(it) }
        ClientEvents.onTickEvent.on(SidePanel) { onTick(it) }

        buttonsEvent.on(SidePanel) { onBotButtonAction(it.bot) }
    }

    private fun onGameStarted(gameStartedEvent: GameStartedEvent) {
        EDT.enqueue {
            removeAll()
            buttonsMap.clear()
            idToButton.clear()
            coloredBotIds.clear()

            gameStartedEvent.participants.forEach { bot ->
                val button = BotButton(bot).apply {
                    addActionListener { buttonsEvent(this) }
                }
                buttonsMap[bot.displayName] = button
                idToButton[bot.id] = button
                add(button)
            }

            revalidate()
            repaint()
            parent?.revalidate()
        }
    }

    private fun onTick(tickEvent: TickEvent) {
        if (coloredBotIds.size == idToButton.size) return

        tickEvent.botStates.forEach { botState ->
            if (botState.id in coloredBotIds) return@forEach

            val button = idToButton[botState.id] ?: return@forEach

            when (ConfigSettings.tankColorMode) {
                TankColorMode.DEFAULT_COLORS -> {
                    coloredBotIds += botState.id
                    EDT.enqueue { button.setBodyColor(fromString(DEFAULT_BODY_COLOR)) }
                }
                TankColorMode.BOT_COLORS_WHEN_DEBUGGING -> {
                    coloredBotIds += botState.id
                    val raw = if (botState.isDebuggingEnabled) botState.bodyColor ?: DEFAULT_BODY_COLOR
                               else DEFAULT_BODY_COLOR
                    EDT.enqueue { button.setBodyColor(fromString(raw)) }
                }
                else -> {
                    // Wait until the bot has actually transmitted its body color.
                    // Locking in null would show the default blue for all bots forever.
                    val bodyColor = botState.bodyColor
                    if (bodyColor != null) {
                        coloredBotIds += botState.id
                        val color = fromString(bodyColor)
                        EDT.enqueue { button.setBodyColor(color) }
                    }
                    // If still null, leave the gray outline and retry next tick.
                }
            }
        }
    }

    private fun onBotButtonAction(bot: Participant) {
        // Key by sessionId (stable WebSocket UUID) rather than displayName (which includes bot ID
        // that may change between restarts), so the console frame — and its toggle states — survive.
        var console = consoleMap[bot.sessionId]
        if (console == null) {
            console = BotConsoleFrame(bot, consoleMap.size)
            consoleMap[bot.sessionId] = console

            console.onClosing {
                consoleMap.remove(bot.sessionId)
            }
        }
        console.isVisible = true
    }
}
