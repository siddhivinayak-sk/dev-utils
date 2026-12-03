package com.sk.devutils.util.text

object TextTransformActions {

    val all: List<TextAction> =
        CaseActions.actions +
            LineActions.actions +
            WhitespaceActions.actions +
            SortActions.actions +
            EncodeActions.actions +
            EscapeActions.actions +
            LineEndingActions.actions +
            CommentIndentActions.actions

    fun catalog(): TextActionCatalog = TextActionCatalog(all)
}
