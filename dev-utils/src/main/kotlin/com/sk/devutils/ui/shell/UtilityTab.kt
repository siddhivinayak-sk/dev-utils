package com.sk.devutils.ui.shell

import com.sk.devutils.persist.LineEnding
import com.sk.devutils.persist.PersistedTab
import com.sk.devutils.persist.TabContent
import com.sk.devutils.ui.tab.BinaryInput
import com.sk.devutils.util.spi.SecretOptions
import com.sk.devutils.util.spi.Utility
import com.sk.devutils.util.spi.UtilityResult
import java.util.UUID

class UtilityTab internal constructor(
    val id: Long,
    val utility: Utility,
    title: String,
    var inputText: String,
    var options: Map<String, String>,
    var charset: String,
    var lineEnding: LineEnding,
    val restoredTruncatedBytes: Long? = null
) {

    val utilityId: String get() = utility.descriptor.id

    var title: String = title
        internal set

    var output: UtilityResult? = null
    var binaryInput: BinaryInput? = null
    var secondaryText: String? = null

    var pendingSecrets: List<String> = emptyList()
        internal set

    var presetId: UUID? = null

    var autoRun: Boolean = utility.descriptor.autoRunDefault

    var titleRenamed: Boolean = false
        internal set

    val wasTruncatedOnRestore: Boolean get() = restoredTruncatedBytes != null

    val missingSecrets: List<String>
        get() = pendingSecrets.filter { role ->
            when (role) {
                SecretOptions.INPUT_ROLE -> inputText.isEmpty()
                SecretOptions.SECONDARY_ROLE -> secondaryText.isNullOrEmpty()
                else -> options[role].isNullOrEmpty()
            }
        }

    fun snapshot(): TabSnapshot =
        TabSnapshot(
            utility = utility,
            title = title,
            inputText = inputText,
            options = options.toMap(),
            charset = charset,
            lineEnding = lineEnding,
            output = output,
            secondaryText = secondaryText,
            pendingSecrets = missingSecrets,
            presetId = presetId,
            titleRenamed = titleRenamed,
            autoRun = autoRun
        )

    fun toPersisted(): PersistedTab {
        val descriptor = utility.descriptor
        return PersistedTab(
            utilityId = utilityId,
            title = title,
            options = SecretOptions.persistable(descriptor, options, inputText, missingSecrets, secondaryText),
            inputContent = TabContent.Stored(if (descriptor.sensitiveInput) "" else inputText),
            charset = charset,
            lineEnding = lineEnding,
            presetId = presetId,
            secondaryText = if (descriptor.sensitiveInput) null else secondaryText,
            autoRun = autoRun
        )
    }

    override fun toString(): String = "UtilityTab(id=$id, utility=$utilityId, title=$title)"
}
