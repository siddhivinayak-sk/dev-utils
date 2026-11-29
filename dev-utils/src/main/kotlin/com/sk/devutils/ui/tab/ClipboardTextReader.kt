package com.sk.devutils.ui.tab

import java.awt.HeadlessException
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.UnsupportedFlavorException
import java.io.IOException

object ClipboardTextReader {

    fun read(source: ClipboardSource): String? =
        try {
            val transferable = source.contents()
            if (transferable == null || !transferable.isDataFlavorSupported(DataFlavor.stringFlavor)) {
                null
            } else {
                transferable.getTransferData(DataFlavor.stringFlavor) as? String
            }
        } catch (failure: IllegalStateException) {
            null
        } catch (failure: HeadlessException) {
            null
        } catch (failure: UnsupportedFlavorException) {
            null
        } catch (failure: IOException) {
            null
        }
}
