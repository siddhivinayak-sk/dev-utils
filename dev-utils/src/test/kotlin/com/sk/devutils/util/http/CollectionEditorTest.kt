package com.sk.devutils.util.http

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class CollectionEditorTest {
    private fun request(name: String) = CollectionItem.Request(HttpRequestModel(name = name))

    @Test
    fun `nested deletion removes only the selected duplicate`() {
        val duplicate = request("same")
        val collections = mutableListOf(HttpCollection("one", listOf(CollectionItem.Folder("outer",
            listOf(CollectionItem.Folder("inner", listOf(duplicate, duplicate, request("other"))))))))
        val editor = CollectionEditor(collections)
        editor.delete(CollectionLocation(0, listOf(0, 0, 1)))
        assertEquals(listOf("same", "other"), collections.single().requests().map { it.name })
        editor.delete(CollectionLocation(0, listOf(0, 0)))
        assertEquals(emptyList(), collections.single().requests())
    }

    @Test
    fun `create rename duplicate and export preserve sibling groups`() {
        val collections = mutableListOf(HttpCollection("one", listOf(CollectionItem.Folder("group"))))
        val editor = CollectionEditor(collections)
        val group = CollectionLocation(0, listOf(0))
        editor.add(group, request("first"))
        editor.replaceRequest(CollectionLocation(0, listOf(0, 0)), HttpRequestModel(name = "first", method = "POST"))
        assertEquals("POST", collections.single().requests().single().method)
        editor.replaceRequest(CollectionLocation(0, listOf(0, 0)), HttpRequestModel(name = "first"))
        editor.duplicate(CollectionLocation(0, listOf(0, 0)), "second")
        editor.rename(group, "renamed")
        assertEquals(HttpCollection("renamed", listOf(request("first"), request("second"))), editor.export(group))
        editor.duplicate(group, "copy")
        editor.delete(CollectionLocation(0, listOf(0, 0)))
        assertEquals(listOf("first", "second"), editor.export(CollectionLocation(0, listOf(1))).requests().map { it.name })
        editor.rename(CollectionLocation(0), "top")
        editor.duplicate(CollectionLocation(0), "another")
        assertEquals(listOf("top", "another"), collections.map { it.name })
    }

    @Test
    fun `moving into a later sibling adjusts the destination path`() {
        val collections = mutableListOf(HttpCollection("one", listOf(
            request("move"), CollectionItem.Folder("outer", listOf(CollectionItem.Folder("target"))))))
        val editor = CollectionEditor(collections)
        val moved = editor.move(CollectionLocation(0, listOf(0)), CollectionLocation(0, listOf(1, 0)))
        assertEquals(request("move"), editor.item(moved))
        assertEquals(listOf(request("move")), editor.children(CollectionLocation(0, listOf(0, 0))))
        editor.move(CollectionLocation(0, listOf(0, 0, 0)), CollectionLocation(0))
        assertEquals(listOf("outer", "move"), collections.single().items.map { it.name })
    }

    @Test
    fun `moving groups across collections preserves contents and rejects descendants`() {
        val group = CollectionItem.Folder("group", listOf(CollectionItem.Folder("child", listOf(request("test")))))
        val collections = mutableListOf(HttpCollection("one", listOf(group)), HttpCollection("two"))
        val editor = CollectionEditor(collections)
        assertFailsWith<IllegalArgumentException> {
            editor.move(CollectionLocation(0, listOf(0)), CollectionLocation(0, listOf(0, 0)))
        }
        assertEquals(listOf(group), collections[0].items)
        editor.move(CollectionLocation(0, listOf(0)), CollectionLocation(1))
        assertEquals(emptyList(), collections[0].items)
        assertEquals(listOf(group), collections[1].items)
    }
}
