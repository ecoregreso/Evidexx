package com.example

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.ComposeTestRule

/** Scroll once, then advance the controlled animation clock before tapping a live UI. */
internal fun ComposeTestRule.scrollLiveNode(tag: String) {
    mainClock.advanceTimeBy(64)
    val target = onNodeWithTag(tag).fetchSemanticsNode()
    var parent = target.parent
    while (parent != null && !parent.config.contains(SemanticsActions.ScrollBy)) parent = parent.parent
    val scroller = parent
    if (scroller != null) {
        val delta = target.positionInRoot.y + target.size.height / 2f - (scroller.positionInRoot.y + scroller.size.height / 2f)
        onNode(SemanticsMatcher("live scroll container") { it.id == scroller.id })
            .performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, delta) }
        mainClock.advanceTimeBy(600)
    }
    onNodeWithTag(tag).assertIsDisplayed()
}

internal fun ComposeTestRule.clickLiveNode(tag: String) {
    scrollLiveNode(tag)
    onNodeWithTag(tag).performClick()
    mainClock.advanceTimeBy(64)
}
