package com.downloadmaster.feature.browser

data class Tab(
    val id: Long,
    val url: String = "",
    val title: String = "",
    val private: Boolean = false,
)

/** Immutable tab list. There is always at least one tab. */
data class Tabs(val items: List<Tab>, val activeId: Long) {
    val active: Tab get() = items.first { it.id == activeId }

    private val nextId: Long get() = items.maxOf { it.id } + 1

    fun open(url: String = "", private: Boolean = false, select: Boolean = true): Tabs {
        val tab = Tab(nextId, url, private = private)
        // A new tab sits next to the one it came from.
        val index = items.indexOfFirst { it.id == activeId } + 1
        val updated = items.toMutableList().apply { add(index, tab) }
        return Tabs(updated, if (select) tab.id else activeId)
    }

    fun select(id: Long): Tabs = if (items.any { it.id == id }) copy(activeId = id) else this

    fun close(id: Long): Tabs {
        val index = items.indexOfFirst { it.id == id }
        if (index < 0) return this
        val remaining = items.filter { it.id != id }
        if (remaining.isEmpty()) return Tabs(listOf(Tab(id + 1)), id + 1)
        val next = if (id != activeId) activeId else remaining[minOf(index, remaining.lastIndex)].id
        return Tabs(remaining, next)
    }

    fun closePrivate(): Tabs = items.filter { it.private }.fold(this) { tabs, tab -> tabs.close(tab.id) }

    fun update(id: Long, url: String? = null, title: String? = null): Tabs = copy(
        items = items.map { if (it.id == id) it.copy(url = url ?: it.url, title = title ?: it.title) else it },
    )

    companion object {
        val initial = Tabs(listOf(Tab(1)), 1)

        fun restore(saved: List<Tab>, activeId: Long?): Tabs =
            if (saved.isEmpty()) initial else Tabs(saved, saved.firstOrNull { it.id == activeId }?.id ?: saved.last().id)
    }
}
