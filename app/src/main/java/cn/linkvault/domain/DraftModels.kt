package cn.linkvault

/** 收藏编辑器草稿值对象。 */
data class Draft(
    val id: Long = 0,
    val url: String = "",
    val title: String = "",
    val notes: String = "",
    val tags: String = ""
)

/** 笔记编辑器草稿值对象。 */
data class NoteDraft(
    val id: Long = 0,
    val text: String = "",
    val secret: Boolean = false
)
