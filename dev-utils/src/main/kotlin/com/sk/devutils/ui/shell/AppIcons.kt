package com.sk.devutils.ui.shell

import com.sk.cryptoutils.app.AppLogger
import java.awt.GraphicsEnvironment
import java.awt.Image
import java.awt.RenderingHints
import java.awt.Taskbar
import java.awt.Window
import java.awt.image.BaseMultiResolutionImage
import java.awt.image.BufferedImage
import java.io.IOException
import java.net.URL
import javax.imageio.ImageIO
import javax.swing.Icon
import javax.swing.ImageIcon
import javax.swing.JOptionPane

object AppIcons {

    const val RESOURCE = "/icons/app/devutils.png"
    const val TASKBAR_SIZE = 256
    const val ABOUT_SIZE = 64

    val WINDOW_SIZES: List<Int> = listOf(16, 20, 24, 32, 40, 48, 64, 128, 256)

    fun windowImages(resource: String = RESOURCE): List<Image> {
        val source = load(resource, STAGE_WINDOW_IMAGES) ?: return emptyList()
        return attempt(STAGE_WINDOW_IMAGES, resource) {
            WINDOW_SIZES.map { size -> scaled(source, size) }
        }.orEmpty()
    }

    fun install(window: Window, resource: String = RESOURCE): Boolean {
        val images = windowImages(resource)
        if (images.isEmpty()) return false
        attempt(STAGE_WINDOW, resource) { window.iconImages = images }
        attempt(STAGE_ROOT_FRAME, resource) { installRootFrame(window, images) }
        attempt(STAGE_TASKBAR, resource) { installTaskbar(images[WINDOW_SIZES.indexOf(TASKBAR_SIZE)]) }
        return true
    }

    fun aboutIcon(resource: String = RESOURCE): Icon? {
        val source = load(resource, STAGE_ABOUT_ICON) ?: return null
        return attempt(STAGE_ABOUT_ICON, resource) {
            val variants = ABOUT_SIZES.map { size -> scaled(source, size) }
            ImageIcon(BaseMultiResolutionImage(*variants.toTypedArray()))
        }
    }

    fun installTaskbar(image: Image): Boolean {
        if (!Taskbar.isTaskbarSupported()) return false
        val taskbar = Taskbar.getTaskbar()
        if (!taskbar.isSupported(Taskbar.Feature.ICON_IMAGE)) return false
        taskbar.iconImage = image
        return true
    }

    private fun installRootFrame(window: Window, images: List<Image>) {
        if (GraphicsEnvironment.isHeadless()) return
        val root = JOptionPane.getRootFrame()
        if (root !== window) root.iconImages = images
    }

    private fun locate(resource: String, stage: String): URL? {
        val url = AppIcons::class.java.getResource(resource)
        if (url == null) warn(stage, MISSING, resource)
        return url
    }

    private fun load(resource: String, stage: String): BufferedImage? {
        val url = locate(resource, stage) ?: return null
        val image = try {
            ImageIO.read(url)
        } catch (failure: IOException) {
            warn(stage, failure.javaClass.name, resource)
            return null
        }
        if (image == null) warn(stage, UNREADABLE, resource)
        return image
    }

    private fun scaled(source: BufferedImage, size: Int): BufferedImage {
        val image = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
        val graphics = image.createGraphics()
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
            graphics.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
            graphics.drawImage(source, 0, 0, size, size, null)
        } finally {
            graphics.dispose()
        }
        return image
    }

    private fun <T> attempt(stage: String, resource: String, block: () -> T): T? =
        try {
            block()
        } catch (failure: RuntimeException) {
            warn(stage, failure.javaClass.name, resource)
            null
        }

    private fun warn(stage: String, error: String, resource: String) {
        AppLogger.warn("component=icons error=$error stage=$stage resource=$resource")
    }

    private const val STAGE_WINDOW_IMAGES = "window-images"
    private const val STAGE_WINDOW = "window"
    private const val STAGE_ROOT_FRAME = "root-frame"
    private const val STAGE_TASKBAR = "taskbar"
    private const val STAGE_ABOUT_ICON = "about-icon"
    private val ABOUT_SIZES = listOf(ABOUT_SIZE, 80, 96, 112, 128, 160, 192, 256, 512)
    private const val MISSING = "missing-resource"
    private const val UNREADABLE = "unreadable-resource"
}
