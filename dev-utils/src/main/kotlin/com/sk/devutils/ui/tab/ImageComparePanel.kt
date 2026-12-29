package com.sk.devutils.ui.tab

import com.sk.devutils.i18n.Messages
import com.sk.devutils.ui.shell.ActionButtons
import com.sk.devutils.ui.shell.ActionIcons
import com.sk.devutils.util.spi.PreviewModel
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.GridLayout
import java.awt.Rectangle
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.IOException
import java.util.Locale
import javax.imageio.ImageIO
import javax.swing.BorderFactory
import javax.swing.ButtonGroup
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JScrollBar
import javax.swing.JScrollPane
import javax.swing.JToggleButton
import javax.swing.JViewport
import javax.swing.Scrollable
import javax.swing.SwingConstants
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

enum class ImageZoom { FIT, ACTUAL, CUSTOM }

class ImageCompareView(image: BufferedImage?) : JPanel(null), Scrollable {
    var image: BufferedImage? = image
        set(value) {
            field = value
            zoom = ImageZoom.FIT
        }
    var scale: Double = 1.0
        private set
    var zoom: ImageZoom = ImageZoom.FIT
        set(value) {
            field = value
            revalidate()
            repaint()
        }

    override fun getPreferredSize(): Dimension {
        val picture = image ?: return Dimension(0, 0)
        return when (zoom) {
            ImageZoom.ACTUAL -> Dimension(picture.width, picture.height)
            ImageZoom.FIT -> Dimension(min(picture.width, FIT_HINT), min(picture.height, FIT_HINT))
            ImageZoom.CUSTOM -> Dimension(scaled(picture.width, scale), scaled(picture.height, scale))
        }
    }

    fun displayedSize(): Dimension {
        val picture = image ?: return Dimension(0, 0)
        val scale = currentScale()
        return Dimension(scaled(picture.width, scale), scaled(picture.height, scale))
    }

    fun currentScale(): Double = image?.let {
        when (zoom) {
            ImageZoom.FIT -> fitScale(it.width, it.height, width, height)
            ImageZoom.ACTUAL -> 1.0
            ImageZoom.CUSTOM -> scale
        }
    } ?: 1.0

    fun zoomBy(multiplier: Double) {
        scale = (currentScale() * multiplier).coerceIn(0.05, 16.0)
        zoom = ImageZoom.CUSTOM
    }

    override fun paintComponent(graphics: Graphics) {
        super.paintComponent(graphics)
        val picture = image ?: return
        val size = displayedSize()
        val x = max(0, (width - size.width) / 2)
        val y = max(0, (height - size.height) / 2)
        val painter = graphics.create() as Graphics2D
        try {
            if (size.width != picture.width || size.height != picture.height) {
                painter.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
                painter.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
            }
            painter.drawImage(picture, x, y, size.width, size.height, null)
        } finally {
            painter.dispose()
        }
    }

    override fun getPreferredScrollableViewportSize(): Dimension = preferredSize

    override fun getScrollableUnitIncrement(visibleRect: Rectangle, orientation: Int, direction: Int): Int = UNIT_INCREMENT

    override fun getScrollableBlockIncrement(visibleRect: Rectangle, orientation: Int, direction: Int): Int =
        if (orientation == SwingConstants.VERTICAL) visibleRect.height else visibleRect.width

    override fun getScrollableTracksViewportWidth(): Boolean =
        zoom == ImageZoom.FIT || viewportSize().width > preferredSize.width

    override fun getScrollableTracksViewportHeight(): Boolean =
        zoom == ImageZoom.FIT || viewportSize().height > preferredSize.height

    private fun viewportSize(): Dimension = (parent as? JViewport)?.size ?: Dimension(0, 0)

    companion object {
        private const val FIT_HINT = 320
        private const val UNIT_INCREMENT = 16

        fun fitScale(imageWidth: Int, imageHeight: Int, areaWidth: Int, areaHeight: Int): Double {
            if (imageWidth <= 0 || imageHeight <= 0 || areaWidth <= 0 || areaHeight <= 0) return 1.0
            val scale = min(areaWidth.toDouble() / imageWidth, areaHeight.toDouble() / imageHeight)
            return min(1.0, scale)
        }

        private fun scaled(dimension: Int, scale: Double): Int = max(1, (dimension * scale).roundToInt())
    }
}

class ImageComparePanel(val comparison: PreviewModel.ImageComparison) : JPanel(BorderLayout()) {
    val headerLabel = JLabel(header(comparison))
    val fitButton = JToggleButton(Messages.text("preview.compare.fit"))
    val actualButton = JToggleButton(Messages.text("preview.compare.actual"))
    val zoomInButton = ActionButtons.button("preview.image.zoomIn", ActionIcons.ZOOM_IN) { zoomBy(1.25) }
    val zoomOutButton = ActionButtons.button("preview.image.zoomOut", ActionIcons.ZOOM_OUT) { zoomBy(0.8) }
    val beforeCaption = JLabel(caption(BEFORE_KEY, comparison.before))
    val afterCaption = JLabel(caption(AFTER_KEY, comparison.after))
    val beforeView = ImageCompareView(decode(comparison.before.image.pngBytes))
    val afterView = ImageCompareView(decode(comparison.after.image.pngBytes))
    val beforeScroll = JScrollPane()
    val afterScroll = JScrollPane()
    private var syncing = false
    private val zoomGroup = ButtonGroup()

    var zoom: ImageZoom = ImageZoom.FIT
        private set

    init {
        getAccessibleContext().accessibleName = Messages.text("preview.compare.panel")
        headerLabel.putClientProperty(STYLE_CLASS, HEADING_STYLE)
        headerLabel.accessibleContext.accessibleName = headerLabel.text
        beforeCaption.accessibleContext.accessibleName = beforeCaption.text
        afterCaption.accessibleContext.accessibleName = afterCaption.text
        fitButton.accessibleContext.accessibleName = Messages.text("preview.compare.fit.accessible")
        actualButton.accessibleContext.accessibleName = Messages.text("preview.compare.actual.accessible")
        fitButton.toolTipText = Messages.text("preview.compare.fit.tooltip")
        actualButton.toolTipText = Messages.text("preview.compare.actual.tooltip")
        ActionButtons.configure(fitButton, ActionIcons.FIT)
        ActionButtons.configure(actualButton, ActionIcons.ACTUAL_SIZE)
        zoomGroup.add(fitButton)
        zoomGroup.add(actualButton)
        fitButton.isSelected = true
        fitButton.addActionListener { applyZoom(ImageZoom.FIT) }
        actualButton.addActionListener { applyZoom(ImageZoom.ACTUAL) }
        add(buildToolbar(), BorderLayout.NORTH)
        val sides = JPanel(GridLayout(1, 2, GAP * 2, 0))
        sides.add(side(BEFORE_KEY, beforeCaption, beforeView, beforeScroll))
        sides.add(side(AFTER_KEY, afterCaption, afterView, afterScroll))
        sides.border = BorderFactory.createEmptyBorder(0, GAP, GAP, GAP)
        add(sides, BorderLayout.CENTER)
        link(beforeScroll.horizontalScrollBar, afterScroll.horizontalScrollBar)
        link(beforeScroll.verticalScrollBar, afterScroll.verticalScrollBar)
    }

    fun applyZoom(mode: ImageZoom) {
        zoom = mode
        fitButton.isSelected = mode == ImageZoom.FIT
        actualButton.isSelected = mode == ImageZoom.ACTUAL
        beforeView.zoom = mode
        afterView.zoom = mode
        listOf(beforeScroll, afterScroll).forEach {
            it.viewport.revalidate()
            it.repaint()
        }
    }

    private fun zoomBy(multiplier: Double) {
        beforeView.zoomBy(multiplier)
        afterView.zoomBy(multiplier)
        zoom = ImageZoom.CUSTOM
        zoomGroup.clearSelection()
    }

    private fun buildToolbar(): JPanel {
        val buttons = JPanel(WrapLayout(FlowLayout.TRAILING, GAP, 0))
        buttons.isOpaque = false
        buttons.add(fitButton)
        buttons.add(actualButton)
        buttons.add(zoomOutButton)
        buttons.add(zoomInButton)
        buttons.getAccessibleContext().accessibleName = Messages.text("preview.compare.zoom")
        val toolbar = JPanel(BorderLayout(GAP * 2, 0))
        toolbar.border = BorderFactory.createEmptyBorder(GAP, GAP, GAP, GAP)
        toolbar.add(headerLabel, BorderLayout.CENTER)
        toolbar.add(buttons, BorderLayout.EAST)
        return toolbar
    }

    private fun side(labelKey: String, caption: JLabel, view: ImageCompareView, scroll: JScrollPane): JPanel {
        val name = Messages.text("preview.compare.view", Messages.text(labelKey))
        view.accessibleContext.accessibleName = name
        scroll.accessibleContext.accessibleName = name
        if (view.image != null) {
            scroll.setViewportView(view)
        } else {
            val unavailable = JLabel(Messages.text("preview.compare.unavailable"), SwingConstants.CENTER)
            unavailable.accessibleContext.accessibleName = unavailable.text
            scroll.setViewportView(unavailable)
        }
        caption.border = BorderFactory.createEmptyBorder(0, 0, GAP, 0)
        val panel = JPanel(BorderLayout())
        panel.add(caption, BorderLayout.NORTH)
        panel.add(scroll, BorderLayout.CENTER)
        return panel
    }

    private fun link(first: JScrollBar, second: JScrollBar) {
        first.addAdjustmentListener { mirror(first, second) }
        second.addAdjustmentListener { mirror(second, first) }
    }

    private fun mirror(from: JScrollBar, to: JScrollBar) {
        if (syncing) return
        syncing = true
        try {
            to.value = from.value
        } finally {
            syncing = false
        }
    }

    companion object {
        const val MINUS_SIGN = "\u2212"
        const val PLUS_SIGN = "+"
        private const val BEFORE_KEY = "preview.compare.before"
        private const val AFTER_KEY = "preview.compare.after"
        private const val STYLE_CLASS = "FlatLaf.styleClass"
        private const val HEADING_STYLE = "h4"
        private const val GAP = 6
        private const val PERCENT = 100.0
        private const val SMALLEST_SHOWN = 0.1
        private const val ROUNDS_TO_WHOLE = 0.95

        fun header(comparison: PreviewModel.ImageComparison): String {
            val before = comparison.before.byteSize
            val after = comparison.after.byteSize
            val beforeText = ByteSizes.human(before)
            val afterText = ByteSizes.human(after)
            val percent = percentChange(before, after)
                ?: return Messages.text("preview.compare.header.sizes", beforeText, afterText)
            return Messages.text("preview.compare.header", percent, beforeText, afterText)
        }

        fun percentChange(before: Long, after: Long): String? {
            require(before >= 0 && after >= 0) { "A size cannot be negative" }
            if (before == after) return Messages.text("preview.compare.percent", "", "0")
            if (before == 0L) return null
            val magnitude = abs((after - before) * PERCENT / before)
            val number = if (magnitude >= ROUNDS_TO_WHOLE) {
                magnitude.roundToLong().toString()
            } else {
                String.format(Locale.ROOT, "%.1f", max(magnitude, SMALLEST_SHOWN))
            }
            val sign = if (after < before) MINUS_SIGN else PLUS_SIGN
            return Messages.text("preview.compare.percent", sign, number)
        }

        fun caption(labelKey: String, side: PreviewModel.ImageSide): String = Messages.text(
            "preview.compare.caption",
            Messages.text(labelKey),
            side.image.format,
            side.image.width.toString(),
            side.image.height.toString(),
            ByteSizes.describe(side.byteSize)
        )

        private fun decode(bytes: ByteArray): BufferedImage? =
            try {
                ImageIO.read(ByteArrayInputStream(bytes))
            } catch (unreadable: IOException) {
                null
            }
    }
}
