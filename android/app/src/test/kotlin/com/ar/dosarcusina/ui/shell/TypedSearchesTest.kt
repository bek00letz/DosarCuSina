package com.ar.dosarcusina.ui.shell

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * What the person typed into Caută and Agendă stays while they switch tabs, held by the open binder's
 * router, and a pushed screen's goes once that screen is taken off every tab.
 */
class TypedSearchesTest {
    private val router = ShellRouter()

    @Test
    fun cautasTextStaysWhileThePersonSwitchesTabs() {
        router.typed.at(AppTab.SEARCH).value = "rovinietă"
        router.select(AppTab.DOSAR)
        router.select(AppTab.SEARCH)
        router.select(AppTab.SEARCH)
        assertEquals("rovinietă", router.typed.at(AppTab.SEARCH).value)
    }

    @Test
    fun agendasTextStaysWhileItIsOpenAndGoesWhenItIsLeft() {
        router.open(AppRoute.Agenda)
        router.typed.at(AppRoute.Agenda).value = "instalator"
        router.select(AppTab.UPCOMING)
        router.select(AppTab.DOSAR)
        assertEquals("instalator", router.typed.at(AppRoute.Agenda).value, "a tab switch keeps it")

        router.pop()
        assertEquals("", router.typed.at(AppRoute.Agenda).value, "Agendă opened again starts empty")
    }

    @Test
    fun aScreenTakenOffEveryTabLetsGoOfItsText() {
        router.open(AppRoute.Agenda)
        router.typed.at(AppRoute.Agenda).value = "instalator"
        router.leave(AppRoute.Agenda)
        assertEquals("", router.typed.at(AppRoute.Agenda).value)
    }
}
