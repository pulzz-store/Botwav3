package id.pulzzstore.asistenjp

enum class BotStep {
    IDLE,
    WAITING_WHATSAPP,
    SCAN_CHAT_LIST,
    SCROLLING_CHAT_LIST,
    WAIT_CHAT_OPEN,
    CHECK_CHAT_MESSAGES,
    LONG_CLICK_MESSAGE,
    CLICK_FORWARD_ICON,
    FORWARD_SEARCH_OPEN,
    FORWARD_TYPE_TARGET,
    FORWARD_WAIT_RESULTS,
    FORWARD_SELECT_TARGET,
    FORWARD_CLICK_SEND,
    RETURN_TO_CHAT_LIST,
    RESTING_INTERVAL,
    SCROLL_TO_TOP,
    RESTING_CYCLE
}

data class RuntimeSnapshot(
    val running: Boolean = false,
    val serviceConnected: Boolean = false,
    val step: BotStep = BotStep.IDLE,
    val badgeText: String = "SIAP",
    val detailText: String = "Menunggu perintah Mulai.",
    val checkedCount: Int = 0,
    val matchedCount: Int = 0,
    val forwardedCount: Int = 0,
    val cycleCount: Int = 0,
    val restRemainingSec: Int = 0
)
