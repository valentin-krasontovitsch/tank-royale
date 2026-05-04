package dev.robocode.tankroyale.gui.ui.arena

import dev.robocode.tankroyale.client.model.Participant
import java.awt.Color
import java.awt.Component
import java.awt.Dimension
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import javax.swing.Icon
import javax.swing.JButton
import javax.swing.SwingConstants

class BotButton(val bot: Participant) : JButton(bot.displayName) {

    init {
        setHorizontalAlignment(SwingConstants.LEFT)
        horizontalTextPosition = SwingConstants.RIGHT
        toolTipText = bot.displayName
        icon = ColorSwatchIcon(null)
    }

    fun setBodyColor(color: Color) {
        icon = ColorSwatchIcon(color)
        repaint()
    }

    override fun getMaximumSize(): Dimension {
        val size = super.getMaximumSize()
        size.width = Int.MAX_VALUE
        return size
    }

    private class ColorSwatchIcon(private val color: Color?) : Icon {
        private val size = 14

        override fun getIconWidth() = size
        override fun getIconHeight() = size

        override fun paintIcon(c: Component?, g: Graphics, x: Int, y: Int) {
            val g2 = g.create() as Graphics2D
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                if (color != null) {
                    g2.color = color
                    g2.fillRoundRect(x, y, size, size, 4, 4)
                    g2.color = color.darker()
                    g2.drawRoundRect(x, y, size - 1, size - 1, 4, 4)
                } else {
                    g2.color = Color.GRAY
                    g2.drawRoundRect(x, y, size - 1, size - 1, 4, 4)
                }
            } finally {
                g2.dispose()
            }
        }
    }
}