package com.ar.dosarcusina.ui.shell

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.util.UUID

/**
 * Where the person was in the shell comes back when Android closes the app in the background: the
 * places written into the activity's saved state read back the same, and a router and a keeper
 * started from them are where the person left.
 */
class ShellPlacesTest {
    private val pushed = Routes.all.filter(ShellRouting::isPushed)

    /** One of every sheet the shell presents, each in each of its forms. */
    private val sheets: List<ShellSheet> = listOf(
        ShellSheet.Settings(),
        ShellSheet.Settings(SettingsSection.BACKUP),
        ShellSheet.AddVisit(Routes.asset),
        ShellSheet.AddSection(AddSectionRequest.TopLevel),
        ShellSheet.AddSection(AddSectionRequest(parentId = Routes.asset, templateKey = "vehicle")),
        ShellSheet.AddSection(AddSectionRequest(templateKey = "custom key with spaces")),
        ShellSheet.AddPersonalDocument(null),
        ShellSheet.AddPersonalDocument(Routes.member),
        ShellSheet.AddDocument(Routes.member),
        ShellSheet.Completion(Routes.obligation, Routes.cycle),
    )

    @Test
    fun `every pushed route and every sheet reads back as it was written`() {
        val places = ShellPlaces(
            tab = AppTab.SEARCH,
            stacks = mapOf(AppTab.DOSAR to pushed, AppTab.SEARCH to pushed.reversed()),
            waitingRoute = AppRoute.Completion(Routes.obligation, Routes.cycle),
        )
        assertEquals(places, ShellPlaces.read(places.lines))
        for (sheet in sheets) {
            val withSheet = places.copy(sheet = sheet)
            assertEquals(withSheet, ShellPlaces.read(withSheet.lines), sheet.toString())
        }
    }

    @Test
    fun `nothing written is the first launch's start`() {
        assertEquals(ShellPlaces.START, ShellPlaces.read(emptyList()))
        assertEquals(ShellPlaces.START, ShellPlaces.read(ShellPlaces.START.lines))
    }

    @Test
    fun `a stack keeps its screens up to the first one that can't be read back`() {
        val asset = AppRoute.Asset(Routes.asset)
        val lines = listOf(
            "tab DOSAR",
            "push DOSAR ${DeepLink.url(asset)}",
            "push DOSAR dosarcusina://somewhere-new/${UUID.randomUUID()}",
            "push DOSAR ${DeepLink.url(AppRoute.Agenda)}",
            "push UPCOMING ${DeepLink.url(AppRoute.Obligation(Routes.obligation))}",
            "sheet something-new",
            "tab SOMEWHERE",
        )
        val read = ShellPlaces.read(lines)
        assertEquals(AppTab.DOSAR, read.tab, "a tab it doesn't know leaves the last it read")
        assertEquals(listOf(asset), read.stack(AppTab.DOSAR))
        assertEquals(listOf(AppRoute.Obligation(Routes.obligation)), read.stack(AppTab.UPCOMING))
        assertNull(read.sheet)
    }

    @Test
    fun `a tab's first screen or a sheet's route is never read back as a pushed screen`() {
        val read = ShellPlaces.read(
            listOf(
                "push DOSAR ${DeepLink.url(AppRoute.Settings(SettingsSection.BACKUP))}",
                "push DOSAR ${DeepLink.url(AppRoute.Asset(Routes.asset))}",
            ),
        )
        assertEquals(emptyList<AppRoute>(), read.stack(AppTab.DOSAR))
    }

    @Test
    fun `a router started from the places it kept is where the person left`() {
        val router = ShellRouter()
        router.open(AppRoute.Provider(Routes.provider))
        router.select(AppTab.UPCOMING)
        router.push(AppRoute.Obligation(Routes.obligation))
        router.open(AppRoute.Settings(SettingsSection.BACKUP))

        val again = ShellRouter(ShellPlaces.read(router.places.lines))
        assertEquals(AppTab.DOSAR, again.tab)
        for (tab in AppTab.entries) assertEquals(router.stack(tab), again.stack(tab), tab.name)
        assertEquals(ShellSheet.Settings(SettingsSection.BACKUP), again.sheets.shown)
        assertEquals(router.places, again.places)
    }

    @Test
    fun `a sheet waiting for the last to close is the one kept`() {
        val router = ShellRouter()
        router.sheets.present(ShellSheet.AddVisit(Routes.asset))
        router.sheets.didAppear()
        router.sheets.present(ShellSheet.AddDocument(Routes.member))
        assertNull(router.sheets.shown, "the first is closing")
        assertEquals(ShellSheet.AddDocument(Routes.member), router.places.sheet)
    }

    @Test
    fun `the keeper gives its places back before the binder opens, with the route still waiting`() {
        val places = ShellPlaces(
            tab = AppTab.UPCOMING,
            stacks = mapOf(AppTab.UPCOMING to listOf(AppRoute.Obligation(Routes.obligation))),
            sheet = ShellSheet.Settings(SettingsSection.BACKUP),
            waitingRoute = AppRoute.Document(Routes.document),
        )
        val keeper = ShellKeeper(places)
        assertEquals(AppRoute.Document(Routes.document), keeper.navigator.pendingRoute)
        assertEquals(places, keeper.places)
        assertEquals(ShellPlaces.START, ShellKeeper().places)
    }

    @Test
    fun `a backup another app opened waits through the places, and only an address another app gives`() {
        val backup = "content://com.example.files/document/copie%20dosar.dosar"
        val places = ShellPlaces(sheet = ShellSheet.Settings(SettingsSection.BACKUP), waitingBackup = backup)
        assertEquals(places, ShellPlaces.read(places.lines))
        val keeper = ShellKeeper(places)
        assertEquals(backup, keeper.navigator.pendingBackup)
        assertEquals(places, keeper.places)
        assertNull(ShellPlaces.read(listOf("backup https://example.com/copie.dosar")).waitingBackup)
    }

    @Test
    fun `a backup opened from another app opens Setari's restore, and waits while the app is locked`() {
        var locked = true
        val navigator = AppNavigator { locked }
        navigator.openBackup("content://com.example.files/document/1")
        assertEquals(AppRoute.Settings(SettingsSection.BACKUP), navigator.pendingRoute)
        assertNull(navigator.consumeBackup(), "nothing is handed out behind the lock")
        assertNull(navigator.consume())
        locked = false
        assertEquals(AppRoute.Settings(SettingsSection.BACKUP), navigator.consume())
        assertEquals("content://com.example.files/document/1", navigator.consumeBackup())
        assertNull(navigator.consumeBackup(), "handed out once")
    }
}
