package com.ar.dosarcusina.ui.locks

import androidx.compose.foundation.clickable
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import com.ar.dosarcusina.catalog.Catalog
import com.ar.dosarcusina.catalog.Role as CatalogRole
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.templates.behavior
import com.ar.dosarcusina.ui.ds.DS
import com.ar.dosarcusina.ui.ds.DSListRow
import com.ar.dosarcusina.ui.ds.DSSymbol
import com.ar.dosarcusina.ui.shell.AppRoute
import com.ar.dosarcusina.ui.shell.LocalShellRouter
import com.ar.dosarcusina.ui.shell.rememberBinderView

/**
 * A row naming another section from somewhere else (a person's documents, a home's subscriptions,
 * a firm's „Are grijă de”, a full list): draws [content] while open, else a [LockedRow] naming
 * nothing of it that opens the section behind its lock, matching iOS `SectionRowGate`.
 */
@Composable
fun SectionRowGate(
    asset: Asset,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    locked: @Composable (title: String) -> Unit = { title ->
        val router = LocalShellRouter.current
        LockedRow(
            title = title,
            modifier = modifier,
            onClick = onClick ?: { router.push(AppRoute.Asset(asset.id)) },
        )
    },
    content: @Composable () -> Unit,
) {
    val (snap, binderLocks) = rememberBinderView()
    val session = LocalUnlockSession.current
    val template = snap.all(com.ar.dosarcusina.store.Tables.templates).firstOrNull { it.key == asset.templateKey }
    val isLocked = !session.isUnlocked && binderLocks.isLocked(asset.templateKey)
    if (!isLocked) {
        content()
    } else {
        val role = template?.behavior?.role
            ?: Catalog.builtIn.definition(asset.templateKey)?.behavior?.role?.let { raw ->
                CatalogRole.entries.firstOrNull { it.raw == raw }
            }
        locked(LockedWording.rowTitle(role))
    }
}

/** A row for a locked section: lock symbol, locked title, chevron, and no details. */
@Composable
fun LockedRow(
    title: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit = {},
) {
    val hint = LockedWording.opensWith()
    DSListRow(
        title = title,
        symbol = DSSymbol.LOCK,
        tint = DS.colors.secondaryLabel,
        showsChevron = true,
        modifier = modifier
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { stateDescription = hint },
    )
}
