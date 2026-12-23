package com.ar.dosarcusina.app.forms

import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ActivityScenario
import com.ar.dosarcusina.app.MainActivity
import com.ar.dosarcusina.app.graph.OpenBinder
import com.ar.dosarcusina.app.paths.OnThePhone
import com.ar.dosarcusina.archive.v3.FieldValues
import com.ar.dosarcusina.catalog.BuiltInTemplates
import com.ar.dosarcusina.core.values.ObligationKind
import com.ar.dosarcusina.store.Tables
import com.ar.dosarcusina.store.schema.Asset
import com.ar.dosarcusina.store.schema.Obligation
import com.ar.dosarcusina.store.templates.byKey
import com.ar.dosarcusina.ui.shell.AppRoute
import com.ar.dosarcusina.ui.shell.DeepLink
import java.util.UUID

/** The forms' records in the app's own binder, placeholders each named once, and the app opened on a route. */
internal class FormRecords(private val binder: OpenBinder) {
    /** A placeholder car of its own name, so a list of sections shows it once. */
    fun car(): Asset {
        val vehicle = binder.snapshot.value.all(Tables.templates).byKey().getValue(BuiltInTemplates.Key.VEHICLE)
        val car = binder.assets.create("Dacia Logan ${unique()}", vehicle, FieldValues())
        binder.refreshSnapshot()
        return car
    }

    /** A deadline the person wrote on a car, long overdue, so it leads Urmează. */
    fun carWithDeadline(): Pair<Asset, Obligation> {
        val car = car()
        val due = OnThePhone.today().addingDays(-OVERDUE_DAYS)
        val deadline = binder.obligations.create("ITP ${unique()}", ObligationKind.LEGAL, due, car)
        binder.refreshSnapshot()
        return car to deadline
    }

    /** How many records of history [car] has. */
    fun visits(car: Asset): Int {
        binder.refreshSnapshot()
        return binder.snapshot.value.all(Tables.history).count { it.asset == car.pk }
    }

    /** How many times [deadline] was closed. */
    fun completions(deadline: Obligation): Int {
        binder.refreshSnapshot()
        return binder.snapshot.value.all(Tables.history).count { it.obligation == deadline.pk }
    }

    /** The app opened on [route], as a link opens it. */
    fun open(route: AppRoute): ActivityScenario<MainActivity> {
        val link = Intent(Intent.ACTION_VIEW, Uri.parse(DeepLink.url(route)), OnThePhone.app, MainActivity::class.java)
        return ActivityScenario.launch(link)
    }

    private fun unique(): String = UUID.randomUUID().toString().take(NAME_DIGITS)

    private companion object {
        const val OVERDUE_DAYS = 3_650
        const val NAME_DIGITS = 4
    }
}
