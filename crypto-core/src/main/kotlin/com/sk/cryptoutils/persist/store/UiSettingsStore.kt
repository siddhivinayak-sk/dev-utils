package com.sk.cryptoutils.persist.store

import java.sql.Connection
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.sql.Types

data class UiSettings(
    val themeKey: String = DEFAULT_THEME_KEY,
    val windowX: Int? = null,
    val windowY: Int? = null,
    val windowWidth: Int? = null,
    val windowHeight: Int? = null,
    val windowMaximized: Boolean = false,
    val lastToolWindowId: String? = null,
    val wordWrap: Boolean = false,
    val showLogPanel: Boolean = true
) {
    val hasWindowBounds: Boolean
        get() = windowX != null && windowY != null && windowWidth != null && windowHeight != null

    companion object {
        const val DEFAULT_THEME_KEY = "system"
        val DEFAULT = UiSettings()
    }
}

class UiSettingsStore(private val connection: Connection) {

    fun load(): UiSettings {
        connection.prepareStatement(SELECT_SETTINGS).use { statement ->
            statement.executeQuery().use { rows ->
                if (!rows.next()) return UiSettings.DEFAULT
                return readSettings(rows)
            }
        }
    }

    fun save(settings: UiSettings) {
        connection.prepareStatement(UPSERT_SETTINGS).use { statement ->
            bindSettings(statement, settings)
            statement.executeUpdate()
        }
    }

    fun saveTheme(themeKey: String) {
        save(load().copy(themeKey = themeKey))
    }

    fun saveWindowBounds(x: Int, y: Int, width: Int, height: Int) {
        save(load().copy(windowX = x, windowY = y, windowWidth = width, windowHeight = height))
    }

    fun saveWindowMaximized(maximized: Boolean) {
        save(load().copy(windowMaximized = maximized))
    }

    fun saveLastToolWindowId(toolWindowId: String?) {
        save(load().copy(lastToolWindowId = toolWindowId))
    }

    fun saveWordWrap(enabled: Boolean) {
        save(load().copy(wordWrap = enabled))
    }

    fun saveShowLogPanel(visible: Boolean) {
        save(load().copy(showLogPanel = visible))
    }

    private fun readSettings(rows: ResultSet): UiSettings =
        UiSettings(
            themeKey = rows.getString("theme"),
            windowX = nullableInt(rows, "window_x"),
            windowY = nullableInt(rows, "window_y"),
            windowWidth = nullableInt(rows, "window_w"),
            windowHeight = nullableInt(rows, "window_h"),
            windowMaximized = rows.getBoolean("window_maximized"),
            lastToolWindowId = rows.getString("last_tool_window"),
            wordWrap = rows.getBoolean("word_wrap"),
            showLogPanel = rows.getBoolean("show_log_panel")
        )

    private fun bindSettings(statement: PreparedStatement, settings: UiSettings) {
        statement.setString(1, settings.themeKey)
        bindNullableInt(statement, 2, settings.windowX)
        bindNullableInt(statement, 3, settings.windowY)
        bindNullableInt(statement, 4, settings.windowWidth)
        bindNullableInt(statement, 5, settings.windowHeight)
        statement.setBoolean(6, settings.windowMaximized)
        bindNullableString(statement, 7, settings.lastToolWindowId)
        statement.setBoolean(8, settings.wordWrap)
        statement.setBoolean(9, settings.showLogPanel)
    }

    private fun nullableInt(rows: ResultSet, column: String): Int? {
        val value = rows.getInt(column)
        return if (rows.wasNull()) null else value
    }

    private fun bindNullableInt(statement: PreparedStatement, index: Int, value: Int?) {
        if (value == null) statement.setNull(index, Types.INTEGER) else statement.setInt(index, value)
    }

    private fun bindNullableString(statement: PreparedStatement, index: Int, value: String?) {
        if (value == null) statement.setNull(index, Types.VARCHAR) else statement.setString(index, value)
    }

    companion object {
        private const val SELECT_SETTINGS =
            "SELECT theme, window_x, window_y, window_w, window_h, window_maximized, " +
                "last_tool_window, word_wrap, show_log_panel FROM ui_settings WHERE id = 1"

        private const val UPSERT_SETTINGS =
            "INSERT INTO ui_settings (id, theme, window_x, window_y, window_w, window_h, " +
                "window_maximized, last_tool_window, word_wrap, show_log_panel) " +
                "VALUES (1, ?, ?, ?, ?, ?, ?, ?, ?, ?) " +
                "ON CONFLICT (id) DO UPDATE SET " +
                "theme = excluded.theme, window_x = excluded.window_x, " +
                "window_y = excluded.window_y, window_w = excluded.window_w, " +
                "window_h = excluded.window_h, window_maximized = excluded.window_maximized, " +
                "last_tool_window = excluded.last_tool_window, word_wrap = excluded.word_wrap, " +
                "show_log_panel = excluded.show_log_panel"
    }
}
