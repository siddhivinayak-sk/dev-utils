package com.sk.devutils.persist

class DismissedNoticeStore(private val sessionService: SessionService) {

    fun dismissed(): List<String> = sessionService.load().state.dismissedSecurityNotices.distinct()

    fun isDismissed(utilityId: String): Boolean =
        utilityId in sessionService.load().state.dismissedSecurityNotices

    fun dismiss(utilityId: String): Boolean {
        require(utilityId.isNotBlank()) { "A dismissed notice must name a utility" }
        return sessionService.update { state ->
            state.copy(dismissedSecurityNotices = (state.dismissedSecurityNotices + utilityId).distinct())
        }
    }

    fun restore(utilityId: String): Boolean =
        sessionService.update { state ->
            state.copy(dismissedSecurityNotices = state.dismissedSecurityNotices.filter { it != utilityId }.distinct())
        }

    fun clear(): Boolean = sessionService.update { it.copy(dismissedSecurityNotices = emptyList()) }
}
