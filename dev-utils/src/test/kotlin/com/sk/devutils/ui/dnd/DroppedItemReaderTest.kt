package com.sk.devutils.ui.dnd

import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class DroppedItemReaderTest {

    private class FlavorTransferable(
        private val flavor: DataFlavor,
        private val data: () -> Any
    ) : Transferable {
        override fun getTransferDataFlavors(): Array<DataFlavor> = arrayOf(flavor)

        override fun isDataFlavorSupported(candidate: DataFlavor): Boolean = candidate == flavor

        override fun getTransferData(candidate: DataFlavor): Any {
            if (candidate != flavor) throw UnsupportedFlavorException(candidate)
            return data()
        }
    }

    @Test
    fun plainTextBecomesATextItem() {
        assertEquals(DroppedItem.Text("dropped"), DroppedItemReader.read(StringSelection("dropped")))
    }

    @Test
    fun fileListBecomesAFilesItemInDropOrder() {
        val first = File("first.txt")
        val second = File("second.bin")
        val transferable = FlavorTransferable(DataFlavor.javaFileListFlavor) { listOf(first, second) }
        assertEquals(DroppedItem.Files(listOf(first.toPath(), second.toPath())), DroppedItemReader.read(transferable))
    }

    @Test
    fun unknownFlavorIsUnsupportedAndNamed() {
        val flavor = DataFlavor("application/x-custom;class=java.lang.Object", "Custom Payload")
        val item = DroppedItemReader.read(FlavorTransferable(flavor) { Any() })
        assertEquals(DroppedItem.Unsupported("Custom Payload"), item)
    }

    @Test
    fun failingTransferIsUnreadable() {
        val transferable = FlavorTransferable(DataFlavor.stringFlavor) { throw java.io.IOException("gone") }
        val item = assertIs<DroppedItem.Unreadable>(DroppedItemReader.read(transferable))
        assertIs<java.io.IOException>(item.error)
    }
}
