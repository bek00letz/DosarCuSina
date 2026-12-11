package com.ar.dosarcusina.ui.ds

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.material.icons.automirrored.rounded.RotateRight
import androidx.compose.material.icons.automirrored.rounded.StarHalf
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AddCircle
import androidx.compose.material.icons.rounded.AddCircleOutline
import androidx.compose.material.icons.rounded.Apartment
import androidx.compose.material.icons.rounded.Badge
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.CardGiftcard
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChildCare
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.CreditCard
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.DirectionsBoat
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.Eco
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.EventAvailable
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FitnessCenter
import androidx.compose.material.icons.rounded.FlightTakeoff
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Kitchen
import androidx.compose.material.icons.rounded.Laptop
import androidx.compose.material.icons.rounded.LocalCafe
import androidx.compose.material.icons.rounded.LocalLaundryService
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MedicalServices
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Park
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PedalBike
import androidx.compose.material.icons.rounded.People
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Pets
import androidx.compose.material.icons.rounded.Phone
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Report
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.School
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarOutline
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.VpnKey
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.Work
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * The symbols the app draws, each named for what it means and matched to the iPhone app's SF
 * Symbol ([systemName]) with Material's rounded icon of the same weight. Screens draw a [DSSymbol],
 * never an icon of their own, so one meaning has one picture everywhere. A category's symbol from
 * the catalog (an SF Symbol's name) is found with [of].
 */
enum class DSSymbol(val systemName: String, val vector: ImageVector) {
    OVERDUE("exclamationmark.circle.fill", Icons.Rounded.Error),
    SOON("clock.fill", Icons.Rounded.Schedule),
    REMINDERS("bell.badge.fill", Icons.Rounded.NotificationsActive),
    CALENDAR("calendar", Icons.Rounded.CalendarToday),
    CALENDAR_ADD("calendar.badge.plus", Icons.Rounded.EventAvailable),
    DONE("checkmark.circle.fill", Icons.Rounded.CheckCircle),
    UNCHECKED("circle", Icons.Rounded.RadioButtonUnchecked),
    WARNING("exclamationmark.triangle.fill", Icons.Rounded.Warning),
    INFO("info.circle.fill", Icons.Rounded.Info),
    ERROR("xmark.octagon.fill", Icons.Rounded.Report),
    LOCK("lock.fill", Icons.Rounded.Lock),
    ADD("plus", Icons.Rounded.Add),
    ADD_OUTLINE("plus.circle", Icons.Rounded.AddCircleOutline),
    ADD_SUGGESTED("plus.circle.dashed", Icons.Rounded.AddCircleOutline),
    FORWARD_CIRCLE("arrow.forward.circle", Icons.AutoMirrored.Rounded.ArrowForward),
    CHEVRON("chevron.forward", Icons.AutoMirrored.Rounded.KeyboardArrowRight),
    BACK("chevron.backward", Icons.AutoMirrored.Rounded.ArrowBack),
    MORE("ellipsis.circle", Icons.Rounded.MoreVert),
    CLOSE("xmark", Icons.Rounded.Close),
    CLEAR("xmark.circle.fill", Icons.Rounded.Cancel),
    TRASH("trash.fill", Icons.Rounded.Delete),
    SEARCH("magnifyingglass", Icons.Rounded.Search),
    BINDER("square.grid.2x2.fill", Icons.Rounded.GridView),
    ADD_CIRCLE("plus.circle.fill", Icons.Rounded.AddCircle),
    SETTINGS("gearshape.fill", Icons.Rounded.Settings),
    PEOPLE("person.2.fill", Icons.Rounded.People),
    PERSON("person.fill", Icons.Rounded.Person),
    SHOW("eye", Icons.Rounded.Visibility),
    HIDE("eye.slash", Icons.Rounded.VisibilityOff),
    DOCUMENT("doc.text.fill", Icons.Rounded.Description),
    FOLDER("folder", Icons.Rounded.FolderOpen),
    SHARE("square.and.arrow.up", Icons.Rounded.Share),
    ROTATE("rotate.right", Icons.AutoMirrored.Rounded.RotateRight),
    COPY("doc.on.doc", Icons.Rounded.ContentCopy),
    PHONE("phone.fill", Icons.Rounded.Phone),
    EDIT("pencil", Icons.Rounded.Edit),
    PAUSE("pause.fill", Icons.Rounded.Pause),
    PLAY("play.fill", Icons.Rounded.PlayArrow),
    AIRPLANE("airplane", Icons.Rounded.FlightTakeoff),
    REFRESH("arrow.clockwise", Icons.Rounded.Refresh),
    STAR("star.fill", Icons.Rounded.Star),
    STAR_HALF("star.leadinghalf.filled", Icons.AutoMirrored.Rounded.StarHalf),
    STAR_OUTLINE("star", Icons.Rounded.StarOutline),

    // Built-in & custom category SF Symbols
    CAR("car.fill", Icons.Rounded.DirectionsCar),
    HOME("house.fill", Icons.Rounded.Home),
    IDENTITY("person.text.rectangle.fill", Icons.Rounded.Badge),
    PAW("pawprint.fill", Icons.Rounded.Pets),
    HEALTH("heart.text.square.fill", Icons.Rounded.Favorite),
    SHIELD("shield.lefthalf.filled", Icons.Rounded.VerifiedUser),
    CREDIT_CARD("creditcard.fill", Icons.Rounded.CreditCard),
    BICYCLE("bicycle", Icons.Rounded.PedalBike),
    LEAF("leaf.fill", Icons.Rounded.Eco),
    PERSON_CIRCLE("person.crop.circle", Icons.Rounded.AccountCircle),
    ESPRESSO("cup.and.saucer.fill", Icons.Rounded.LocalCafe),
    BOAT("sailboat.fill", Icons.Rounded.DirectionsBoat),
    TENT("tent.fill", Icons.Rounded.Park),
    CAMERA("camera.fill", Icons.Rounded.PhotoCamera),
    MUSIC("guitars.fill", Icons.Rounded.MusicNote),
    LAPTOP("laptopcomputer", Icons.Rounded.Laptop),
    TV("tv.fill", Icons.Rounded.Tv),
    WASHER("washer.fill", Icons.Rounded.LocalLaundryService),
    FRIDGE("refrigerator.fill", Icons.Rounded.Kitchen),
    TREE("tree.fill", Icons.Rounded.Park),
    BUILDING("building.2.fill", Icons.Rounded.Apartment),
    BRIEFCASE("briefcase.fill", Icons.Rounded.Work),
    GRADUATION("graduationcap.fill", Icons.Rounded.School),
    MEDICAL("cross.case.fill", Icons.Rounded.MedicalServices),
    CHILD("figure.child", Icons.Rounded.ChildCare),
    DUMBBELL("dumbbell.fill", Icons.Rounded.FitnessCenter),
    GAME("gamecontroller.fill", Icons.Rounded.SportsEsports),
    KEY("key.fill", Icons.Rounded.VpnKey),
    WRENCH("wrench.and.screwdriver.fill", Icons.Rounded.Build),
    BOX("shippingbox.fill", Icons.Rounded.Inventory2),
    GIFT("gift.fill", Icons.Rounded.CardGiftcard),

    // What something shared from another app is made of (De verificat).
    PHOTO("photo", Icons.Rounded.Image),
    PDF("doc.richtext", Icons.Rounded.PictureAsPdf),
    TEXT("text.alignleft", Icons.AutoMirrored.Rounded.Notes),
    ;

    companion object {
        private val bySystemName = entries.associateBy { it.systemName }

        /**
         * The symbol for an SF Symbol's name, as the catalog stores a category's: the one matched to
         * it, else [FOLDER].
         */
        fun of(systemName: String?): DSSymbol = systemName?.let(bySystemName::get) ?: FOLDER
    }
}
