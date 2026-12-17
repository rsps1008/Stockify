package com.rsps1008.stockify.data

sealed interface AccountFilter {
    data object FollowHoldings : AccountFilter
    data object All : AccountFilter
    data class Selected(val accountIds: Set<Int>) : AccountFilter
}

enum class TransactionAccountFilterMode {
    FOLLOW_HOLDINGS,
    ALL,
    SELECTED
}

enum class TransactionDateFilterMode {
    ALL,
    THIS_MONTH,
    LAST_MONTH,
    THIS_YEAR,
    LAST_YEAR,
    CUSTOM
}

enum class TransactionGroupMode {
    NONE,
    YEAR,
    MONTH,
    DAY
}

enum class TransactionSortOrder {
    DATE_DESC,
    DATE_ASC
}

data class TransactionAccountFilterPreference(
    val mode: TransactionAccountFilterMode = TransactionAccountFilterMode.FOLLOW_HOLDINGS,
    val selectedAccountIds: Set<Int> = emptySet()
)
