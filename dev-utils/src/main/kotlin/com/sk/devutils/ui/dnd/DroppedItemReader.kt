package com.sk.devutils.ui.dnd

import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.io.File

object DroppedItemReader {
    fun read(transferable: Transferable): DroppedItem = try {
        when {
            transferable.isDataFlavorSupported(DataFlavor.javaFileListFlavor) -> readFiles(transferable)
            transferable.isDataFlavorSupported(DataFlavor.stringFlavor) ->
                DroppedItem.Text(transferable.getTransferData(DataFlavor.stringFlavor) as String)
            else -> DroppedItem.Unsupported(transferable.transferDataFlavors.firstOrNull()?.humanPresentableName)
        }
    } catch (error: Exception) {
        DroppedItem.Unreadable(null, error)
    }

    private fun readFiles(transferable: Transferable): DroppedItem {
        val files = transferable.getTransferData(DataFlavor.javaFileListFlavor) as List<*>
        return DroppedItem.Files(files.filterIsInstance<File>().map(File::toPath))
    }
}
