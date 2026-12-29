package com.sk.devutils.persist

import com.sk.cryptoutils.app.AppLogger
import java.sql.Connection
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.sql.Timestamp
import java.sql.Types
import java.time.Instant

enum class RestoreOutcome { RESTORED, FRESH, FALLBACK }

data class SessionRestore(val state: SessionState, val outcome: RestoreOutcome)

class SessionService(
    private val database: Connection?,
    val policy: SessionPolicy = SessionPolicy(),
    private val schema: SessionSchema = SessionSchema(),
    secretFields: (String) -> SecretFields = { SecretFields.NONE }
) {

    private val codec = SessionCodec(policy.maxTabContentBytes, secretFields)
    private val lock = Any()
    private var schemaReady = false
    private var memoryState: SessionState? = null

    private val connection: Connection
        get() = database ?: throw IllegalStateException("The session has no database connection")

    val inMemory: Boolean get() = database == null

    fun preference(key: String): String? = synchronized(lock) {
        require(key.isNotBlank())
        if (database == null) return@synchronized null
        ensureSchema()
        connection.prepareStatement("SELECT preference_value FROM application_preference WHERE preference_key = ?").use { statement ->
            statement.setString(1, key)
            statement.executeQuery().use { rows -> if (rows.next()) rows.getString(1) else null }
        }
    }

    fun savePreference(key: String, value: String): Boolean = synchronized(lock) {
        require(key.isNotBlank())
        if (database == null) return@synchronized false
        ensureSchema()
        connection.prepareStatement(
            "INSERT INTO application_preference (preference_key, preference_value) VALUES (?, ?) " +
                "ON CONFLICT (preference_key) DO UPDATE SET preference_value = excluded.preference_value"
        ).use { statement ->
            statement.setString(1, key)
            statement.setString(2, value)
            statement.executeUpdate()
        }
        true
    }

    fun load(): SessionRestore =
        synchronized(lock) {
            if (database == null) return@synchronized loadFromMemory()
            try {
                ensureSchema()
                val state = readState()
                if (state == null) {
                    SessionRestore(policy.emptySession(), RestoreOutcome.FRESH)
                } else {
                    SessionRestore(state, RestoreOutcome.RESTORED)
                }
            } catch (failure: Exception) {
                AppLogger.warn("Session state could not be read; starting with one empty tab (${kindOf(failure)})")
                SessionRestore(policy.emptySession(), RestoreOutcome.FALLBACK)
            }
        }

    fun save(state: SessionState): Boolean =
        synchronized(lock) {
            val stored = codec.capState(codec.withoutSecrets(state))
            if (database == null) {
                memoryState = stored
                return@synchronized true
            }
            try {
                ensureSchema()
                writeState(stored)
                true
            } catch (failure: Exception) {
                AppLogger.warn("Session state could not be saved (${kindOf(failure)})")
                false
            }
        }

    fun update(transform: (SessionState) -> SessionState): Boolean =
        synchronized(lock) {
            save(transform(load().state))
        }

    private fun loadFromMemory(): SessionRestore {
        val state = memoryState
        return if (state == null) {
            SessionRestore(policy.emptySession(), RestoreOutcome.FRESH)
        } else {
            SessionRestore(state, RestoreOutcome.RESTORED)
        }
    }

    private fun ensureSchema() {
        if (!schemaReady) {
            schema.apply(connection)
            schemaReady = true
        }
    }

    private fun readState(): SessionState? {
        val header = readHeader() ?: return null
        return SessionState(
            windowBounds = header.windowBounds,
            windowMaximized = header.windowMaximized,
            appearance = header.appearance,
            tabs = readTabs(),
            activeTabIndex = header.activeTabIndex,
            favorites = readStrings(SELECT_FAVORITES),
            recentFiles = readRecentFiles(),
            dismissedSecurityNotices = readStrings(SELECT_DISMISSED),
            recipes = readRecipes(),
            recentUtilities = readStrings(SELECT_RECENT_UTILITIES)
        )
    }

    private fun readRecipes(): List<Recipe> {
        val steps = readRecipeSteps()
        return connection.prepareStatement(SELECT_RECIPES).use { statement ->
            statement.executeQuery().use { rows ->
                val recipes = ArrayList<Recipe>()
                while (rows.next()) {
                    recipes.add(
                        Recipe(
                            id = rows.getString("recipe_id"),
                            name = rows.getString("name"),
                            steps = steps[rows.getInt("ordinal")].orEmpty()
                        )
                    )
                }
                recipes
            }
        }
    }

    private fun readRecipeSteps(): Map<Int, List<PipelineStep>> =
        connection.prepareStatement(SELECT_RECIPE_STEPS).use { statement ->
            statement.executeQuery().use { rows ->
                val steps = LinkedHashMap<Int, MutableList<PipelineStep>>()
                while (rows.next()) {
                    val step = PipelineStep(
                        utilityId = rows.getString("utility_id"),
                        options = codec.decodeStringMap(rows.getString("options_json"))
                    )
                    steps.getOrPut(rows.getInt("recipe_ordinal")) { ArrayList() }.add(step)
                }
                steps
            }
        }

    private fun readHeader(): StateHeader? =
        connection.prepareStatement(SELECT_STATE).use { statement ->
            statement.executeQuery().use { rows ->
                if (rows.next()) readHeaderRow(rows) else null
            }
        }

    private fun readHeaderRow(rows: ResultSet): StateHeader =
        StateHeader(
            windowBounds = readBounds(rows),
            windowMaximized = rows.getBoolean("window_maximized"),
            activeTabIndex = rows.getInt("active_tab_index"),
            appearance = PersistedAppearance(codec.decodeStringMap(rows.getString("appearance_json")))
        )

    private fun readBounds(rows: ResultSet): WindowBounds? {
        val x = nullableInt(rows, "window_x")
        val y = nullableInt(rows, "window_y")
        val width = nullableInt(rows, "window_w")
        val height = nullableInt(rows, "window_h")
        if (x == null || y == null || width == null || height == null) return null
        return WindowBounds(x, y, width, height)
    }

    private fun readTabs(): List<PersistedTab> =
        connection.prepareStatement(SELECT_TABS).use { statement ->
            statement.executeQuery().use { rows ->
                val tabs = ArrayList<PersistedTab>()
                while (rows.next()) {
                    tabs.add(readTab(rows))
                }
                tabs
            }
        }

    private fun readTab(rows: ResultSet): PersistedTab =
        PersistedTab(
            utilityId = rows.getString("utility_id"),
            title = rows.getString("title"),
            options = codec.decodeStringMap(rows.getString("options_json")),
            inputContent = codec.decodeContent(
                rows.getString("content_kind"),
                rows.getString("content_text"),
                nullableLong(rows, "original_bytes")
            ),
            charset = rows.getString("charset"),
            lineEnding = codec.decodeLineEnding(rows.getString("line_ending")),
            presetId = codec.decodeUuid(rows.getString("preset_id")),
            secondaryText = rows.getString("secondary_text"),
            autoRun = nullableBoolean(rows, "auto_run")
        )

    private fun readStrings(query: String): List<String> =
        connection.prepareStatement(query).use { statement ->
            statement.executeQuery().use { rows ->
                val values = ArrayList<String>()
                while (rows.next()) {
                    values.add(rows.getString(1))
                }
                values
            }
        }

    private fun readRecentFiles(): List<RecentFile> =
        connection.prepareStatement(SELECT_RECENT_FILES).use { statement ->
            statement.executeQuery().use { rows ->
                val files = ArrayList<RecentFile>()
                while (rows.next()) {
                    files.add(
                        RecentFile(
                            path = rows.getString("path"),
                            charset = rows.getString("charset"),
                            lastUsedAt = codec.decodeInstant(rows.getString("last_used_at"))
                        )
                    )
                }
                files
            }
        }

    private fun writeState(state: SessionState) {
        SqlTransaction.run(connection) {
            connection.createStatement().use { statement ->
                CLEAR_STATEMENTS.forEach { statement.execute(it) }
            }
            insertHeader(state)
            if (state.tabs.isNotEmpty()) {
                connection.prepareStatement(INSERT_TAB).use { statement ->
                    state.tabs.forEachIndexed { ordinal, tab -> insertTab(statement, ordinal, tab) }
                }
            }
            insertStrings(INSERT_FAVORITE, state.favorites)
            if (state.recentFiles.isNotEmpty()) {
                connection.prepareStatement(INSERT_RECENT_FILE).use { statement ->
                    state.recentFiles.forEachIndexed { ordinal, file -> insertRecentFile(statement, ordinal, file) }
                }
            }
            insertStrings(INSERT_DISMISSED, state.dismissedSecurityNotices)
            if (state.recipes.isNotEmpty()) {
                connection.prepareStatement(INSERT_RECIPE).use { recipeStatement ->
                    connection.prepareStatement(INSERT_RECIPE_STEP).use { stepStatement ->
                        state.recipes.forEachIndexed { ordinal, recipe ->
                            insertRecipe(recipeStatement, stepStatement, ordinal, recipe)
                        }
                    }
                }
            }
            insertStrings(INSERT_RECENT_UTILITY, state.recentUtilities)
        }
    }

    private fun insertRecipe(
        recipeStatement: PreparedStatement,
        stepStatement: PreparedStatement,
        ordinal: Int,
        recipe: Recipe
    ) {
        recipeStatement.setInt(1, ordinal)
        recipeStatement.setString(2, recipe.id)
        recipeStatement.setString(3, recipe.name)
        recipeStatement.executeUpdate()
        recipe.steps.forEachIndexed { stepOrdinal, step ->
            stepStatement.setInt(1, ordinal)
            stepStatement.setInt(2, stepOrdinal)
            stepStatement.setString(3, step.utilityId)
            stepStatement.setString(4, codec.encodeStringMap(step.options))
            stepStatement.executeUpdate()
        }
    }

    private fun insertHeader(state: SessionState) {
        connection.prepareStatement(INSERT_STATE).use { statement ->
            val bounds = state.windowBounds
            bindNullableInt(statement, 1, bounds?.x)
            bindNullableInt(statement, 2, bounds?.y)
            bindNullableInt(statement, 3, bounds?.width)
            bindNullableInt(statement, 4, bounds?.height)
            statement.setBoolean(5, state.windowMaximized)
            statement.setInt(6, state.activeTabIndex)
            statement.setString(7, codec.encodeStringMap(state.appearance.entries))
            statement.setTimestamp(8, Timestamp.from(Instant.now()))
            statement.executeUpdate()
        }
    }

    private fun insertTab(statement: PreparedStatement, ordinal: Int, tab: PersistedTab) {
        statement.setInt(1, ordinal)
        statement.setString(2, tab.utilityId)
        statement.setString(3, tab.title)
        statement.setString(4, codec.encodeStringMap(tab.options))
        statement.setString(5, codec.contentKind(tab.inputContent))
        bindNullableString(statement, 6, codec.contentText(tab.inputContent))
        bindNullableLong(statement, 7, codec.originalBytes(tab.inputContent))
        statement.setString(8, tab.charset)
        statement.setString(9, tab.lineEnding.name)
        bindNullableString(statement, 10, tab.presetId?.toString())
        bindNullableString(statement, 11, tab.secondaryText)
        if (tab.autoRun == null) statement.setNull(12, Types.BOOLEAN) else statement.setBoolean(12, tab.autoRun)
        statement.executeUpdate()
    }

    private fun insertRecentFile(statement: PreparedStatement, ordinal: Int, file: RecentFile) {
        statement.setInt(1, ordinal)
        statement.setString(2, file.path)
        statement.setString(3, file.charset)
        statement.setString(4, codec.encodeInstant(file.lastUsedAt))
        statement.executeUpdate()
    }

    private fun insertStrings(insert: String, values: List<String>) {
        connection.prepareStatement(insert).use { statement ->
            values.forEachIndexed { ordinal, value ->
                statement.setInt(1, ordinal)
                statement.setString(2, value)
                statement.executeUpdate()
            }
        }
    }

    private fun nullableInt(rows: ResultSet, column: String): Int? {
        val value = rows.getInt(column)
        return if (rows.wasNull()) null else value
    }

    private fun nullableBoolean(rows: ResultSet, column: String): Boolean? {
        val value = rows.getBoolean(column)
        return if (rows.wasNull()) null else value
    }

    private fun nullableLong(rows: ResultSet, column: String): Long? {
        val value = rows.getLong(column)
        return if (rows.wasNull()) null else value
    }

    private fun bindNullableInt(statement: PreparedStatement, index: Int, value: Int?) {
        if (value == null) statement.setNull(index, Types.INTEGER) else statement.setInt(index, value)
    }

    private fun bindNullableLong(statement: PreparedStatement, index: Int, value: Long?) {
        if (value == null) statement.setNull(index, Types.BIGINT) else statement.setLong(index, value)
    }

    private fun bindNullableString(statement: PreparedStatement, index: Int, value: String?) {
        if (value == null) statement.setNull(index, Types.VARCHAR) else statement.setString(index, value)
    }

    private fun kindOf(failure: Exception): String = failure.javaClass.simpleName

    private data class StateHeader(
        val windowBounds: WindowBounds?,
        val windowMaximized: Boolean,
        val activeTabIndex: Int,
        val appearance: PersistedAppearance
    )

    companion object {
        private const val SELECT_STATE =
            "SELECT window_x, window_y, window_w, window_h, window_maximized, active_tab_index, " +
                "appearance_json FROM session_state WHERE id = 1"
        private const val SELECT_TABS =
            "SELECT utility_id, title, options_json, content_kind, content_text, original_bytes, " +
                "charset, line_ending, preset_id, secondary_text, auto_run FROM session_tab ORDER BY ordinal"
        private const val SELECT_FAVORITES = "SELECT utility_id FROM session_favorite ORDER BY ordinal"
        private const val SELECT_RECENT_UTILITIES =
            "SELECT utility_id FROM session_recent_utility ORDER BY ordinal"
        private const val INSERT_RECENT_UTILITY =
            "INSERT INTO session_recent_utility (ordinal, utility_id) VALUES (?, ?)"
        private const val SELECT_DISMISSED = "SELECT utility_id FROM session_dismissed_notice ORDER BY ordinal"
        private const val SELECT_RECENT_FILES =
            "SELECT path, charset, last_used_at FROM session_recent_file ORDER BY ordinal"
        private const val INSERT_STATE =
            "INSERT INTO session_state (id, window_x, window_y, window_w, window_h, window_maximized, " +
                "active_tab_index, appearance_json, saved_at) VALUES (1, ?, ?, ?, ?, ?, ?, ?, ?)"
        private const val INSERT_TAB =
            "INSERT INTO session_tab (ordinal, utility_id, title, options_json, content_kind, " +
                "content_text, original_bytes, charset, line_ending, preset_id, secondary_text, auto_run) " +
                "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)"
        private const val INSERT_FAVORITE = "INSERT INTO session_favorite (ordinal, utility_id) VALUES (?, ?)"
        private const val INSERT_DISMISSED =
            "INSERT INTO session_dismissed_notice (ordinal, utility_id) VALUES (?, ?)"
        private const val INSERT_RECENT_FILE =
            "INSERT INTO session_recent_file (ordinal, path, charset, last_used_at) VALUES (?, ?, ?, ?)"
        private const val SELECT_RECIPES = "SELECT ordinal, recipe_id, name FROM session_recipe ORDER BY ordinal"
        private const val SELECT_RECIPE_STEPS =
            "SELECT recipe_ordinal, utility_id, options_json FROM session_recipe_step " +
                "ORDER BY recipe_ordinal, step_ordinal"
        private const val INSERT_RECIPE = "INSERT INTO session_recipe (ordinal, recipe_id, name) VALUES (?, ?, ?)"
        private const val INSERT_RECIPE_STEP =
            "INSERT INTO session_recipe_step (recipe_ordinal, step_ordinal, utility_id, options_json) " +
                "VALUES (?, ?, ?, ?)"
        private val CLEAR_STATEMENTS = listOf(
            "DELETE FROM session_state",
            "DELETE FROM session_tab",
            "DELETE FROM session_favorite",
            "DELETE FROM session_recent_file",
            "DELETE FROM session_dismissed_notice",
            "DELETE FROM session_recipe",
            "DELETE FROM session_recipe_step",
            "DELETE FROM session_recent_utility"
        )
    }
}
