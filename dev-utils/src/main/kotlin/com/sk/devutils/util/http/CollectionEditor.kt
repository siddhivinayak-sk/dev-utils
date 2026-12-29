package com.sk.devutils.util.http

data class CollectionLocation(val collection: Int, val items: List<Int> = emptyList()) {
    fun contains(other: CollectionLocation): Boolean =
        collection == other.collection && other.items.take(items.size) == items
}

class CollectionEditor(private val collections: MutableList<HttpCollection>) {
    fun item(location: CollectionLocation): CollectionItem {
        var items = collections[location.collection].items
        location.items.dropLast(1).forEach { items = (items[it] as CollectionItem.Folder).items }
        return items[location.items.last()]
    }

    fun children(location: CollectionLocation): List<CollectionItem> =
        if (location.items.isEmpty()) collections[location.collection].items else (item(location) as CollectionItem.Folder).items

    private fun update(location: CollectionLocation, change: (List<CollectionItem>) -> List<CollectionItem>) {
        fun visit(items: List<CollectionItem>, path: List<Int>): List<CollectionItem> =
            if (path.isEmpty()) change(items) else items.mapIndexed { index, value ->
                if (index != path.first()) value else (value as CollectionItem.Folder).copy(items = visit(value.items, path.drop(1)))
            }
        val collection = collections[location.collection]
        collections[location.collection] = collection.copy(items = visit(collection.items, location.items))
    }

    fun add(destination: CollectionLocation, value: CollectionItem) = update(destination) { it + value }

    fun replaceRequest(location: CollectionLocation, model: HttpRequestModel) {
        require(item(location) is CollectionItem.Request) { "Choose a request to update" }
        update(location.copy(items = location.items.dropLast(1))) { items ->
            items.mapIndexed { index, value ->
                if (index == location.items.last()) CollectionItem.Request(model) else value
            }
        }
    }

    fun delete(location: CollectionLocation) {
        if (location.items.isEmpty()) collections.removeAt(location.collection)
        else update(location.copy(items = location.items.dropLast(1))) { items ->
            items.filterIndexed { index, _ -> index != location.items.last() }
        }
    }

    fun rename(location: CollectionLocation, name: String) {
        if (location.items.isEmpty()) {
            collections[location.collection] = collections[location.collection].copy(name = name)
        } else {
            update(location.copy(items = location.items.dropLast(1))) { items ->
                items.mapIndexed { index, value ->
                    if (index != location.items.last()) value else renamed(value, name)
                }
            }
        }
    }

    private fun renamed(value: CollectionItem, name: String): CollectionItem = when (value) {
        is CollectionItem.Folder -> value.copy(name = name)
        is CollectionItem.Request -> value.copy(model = value.model.copy(name = name))
    }

    fun duplicate(location: CollectionLocation, name: String) {
        if (location.items.isEmpty()) collections.add(location.collection + 1, collections[location.collection].copy(name = name))
        else add(location.copy(items = location.items.dropLast(1)), renamed(item(location), name))
    }

    fun move(source: CollectionLocation, destination: CollectionLocation): CollectionLocation {
        require(source.items.isNotEmpty()) { "Choose a folder or request to move" }
        require(!source.contains(destination)) { "Cannot move a folder into itself" }
        val value = item(source)
        children(destination)
        delete(source)
        val removedIndex = source.items.last()
        val parent = source.items.dropLast(1)
        val adjusted = if (source.collection == destination.collection &&
            destination.items.size > parent.size && destination.items.take(parent.size) == parent &&
            destination.items[parent.size] > removedIndex
        ) destination.copy(items = destination.items.mapIndexed { index, item -> if (index == parent.size) item - 1 else item })
        else destination
        add(adjusted, value)
        return adjusted.copy(items = adjusted.items + children(adjusted).lastIndex)
    }

    fun destinations(): List<Pair<CollectionLocation, String>> = buildList {
        fun visit(location: CollectionLocation, label: String) {
            add(location to label)
            children(location).forEachIndexed { index, item ->
                if (item is CollectionItem.Folder) visit(location.copy(items = location.items + index), "$label / ${item.name}")
            }
        }
        collections.forEachIndexed { index, collection -> visit(CollectionLocation(index), collection.name) }
    }

    fun export(location: CollectionLocation): HttpCollection =
        if (location.items.isEmpty()) collections[location.collection] else item(location).let {
            HttpCollection(it.name, if (it is CollectionItem.Folder) it.items else listOf(it))
        }
}
