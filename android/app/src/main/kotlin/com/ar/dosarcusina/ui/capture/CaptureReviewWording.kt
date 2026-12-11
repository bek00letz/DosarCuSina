@file:Suppress("TooManyFunctions", "MaxLineLength") // Mirror of iOS CaptureReviewWording.swift + KeepPhotoWording.swift.

package com.ar.dosarcusina.ui.capture

import com.ar.dosarcusina.app.ai.AIProvider
import com.ar.dosarcusina.core.attention.DueDate
import com.ar.dosarcusina.core.capture.CaptureDayMeaning
import com.ar.dosarcusina.core.capture.CaptureDocumentKind
import com.ar.dosarcusina.core.capture.CaptureFieldKeys
import com.ar.dosarcusina.core.capture.CaptureKindProfile
import com.ar.dosarcusina.core.capture.CaptureNoun
import com.ar.dosarcusina.core.capture.NounGender
import com.ar.dosarcusina.core.capture.NounSurface
import com.ar.dosarcusina.core.subscriptions.SubscriptionMatcher
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.wording.DosarFormat
import com.ar.dosarcusina.core.wording.DueWording
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.store.schema.CategoryTemplate

/** Shaped wording for [KeepPhotoChoice], driven by [CaptureKindProfile.photoIsOptIn]. */
enum class PhotoOnRequest {
    BANK_CARD,
    PAGE_WITH_CARD_NUMBER,
    ;

    val header: String
        get() = when (this) {
            BANK_CARD -> Word.app("Poza cardului").written()
            PAGE_WITH_CARD_NUMBER -> Word.app("Poza documentului").written()
        }

    val keep: String
        get() = when (this) {
            BANK_CARD -> Word.app("Păstrează și poza cardului").written()
            PAGE_WITH_CARD_NUMBER -> Word.app("Păstrează și poza documentului").written()
        }

    fun note(keepsPhoto: Boolean): String = when (this to keepsPhoto) {
        BANK_CARD to true ->
            Word.app("Poza arată numărul întreg al cardului. O păstrez în dosar, protejată ca restul documentelor.").written()
        BANK_CARD to false ->
            Word.app("Păstrez doar banca, tipul cardului, ultimele 4 cifre și data expirării. Poza și numărul întreg nu se păstrează.").written()
        PAGE_WITH_CARD_NUMBER to true ->
            Word.app("Poza arată numărul întreg al unui card. O păstrez în dosar, protejată ca restul documentelor.").written()
        else ->
            Word.app("Poza arată numărul întreg al unui card, așa că nu o păstrez. Păstrez ce am citit pe document, cu numărul cardului ascuns.").written()
    }

    companion object {
        fun of(kind: CaptureDocumentKind): PhotoOnRequest =
            if (kind.profile.photoIsOptIn) BANK_CARD else PAGE_WITH_CARD_NUMBER
    }
}

/** Noun-agreed review wording matching iOS `CaptureKindProfile.Noun` extensions. */
object CaptureNounWording {
    fun wherePutWords(noun: CaptureNoun): String = when (noun.gender) {
        NounGender.MASCULINE -> Word.app("Unde îl pun").written()
        NounGender.FEMININE -> Word.app("Unde o pun").written()
    }

    fun nothingReadWords(noun: CaptureNoun): String {
        val paper = noun.afterPreposition
        return when (noun.surface to noun.gender) {
            NounSurface.ON to NounGender.MASCULINE ->
                Word.app("Nu am găsit date pe %@. Îl păstrez oricum, cu numele de mai sus.", Word.text(paper)).written()
            NounSurface.ON to NounGender.FEMININE ->
                Word.app("Nu am găsit date pe %@. O păstrez oricum, cu numele de mai sus.", Word.text(paper)).written()
            NounSurface.INSIDE to NounGender.MASCULINE ->
                Word.app("Nu am găsit date în %@. Îl păstrez oricum, cu numele de mai sus.", Word.text(paper)).written()
            else ->
                Word.app("Nu am găsit date în %@. O păstrez oricum, cu numele de mai sus.", Word.text(paper)).written()
        }
    }

    fun choosePlaceWords(noun: CaptureNoun): String = when (noun.gender) {
        NounGender.MASCULINE -> Word.app("Alege unde îl pui ca să te anunț din timp.").written()
        NounGender.FEMININE -> Word.app("Alege unde o pui ca să te anunț din timp.").written()
    }

    fun choosePlaceToPayWords(noun: CaptureNoun): String = when (noun.gender) {
        NounGender.MASCULINE -> Word.app("Alege abonamentul lui ca să îți amintesc să-l plătești.").written()
        NounGender.FEMININE -> Word.app("Alege abonamentul ei ca să îți amintesc s-o plătești.").written()
    }

    fun remindToPayWords(noun: CaptureNoun): String = when (noun.gender) {
        NounGender.MASCULINE -> Word.app("Amintește-mi să-l plătesc").written()
        NounGender.FEMININE -> Word.app("Amintește-mi să o plătesc").written()
    }

    fun directDebitWords(noun: CaptureNoun, statement: String): String {
        val clean = statement.trim().trimEnd('.', ';', ',')
        return when (noun.surface) {
            NounSurface.ON -> Word.app(
                "Pe %@ scrie: „%@”. Dacă e așa, nu îți mai amintesc să plătești facturile.",
                Word.text(noun.afterPreposition),
                Word.text(clean),
            ).written()
            NounSurface.INSIDE -> Word.app(
                "În %@ scrie: „%@”. Dacă e așa, nu îți mai amintesc să plătești facturile.",
                Word.text(noun.afterPreposition),
                Word.text(clean),
            ).written()
        }
    }

    fun printedWords(noun: CaptureNoun, value: String): String = when (noun.surface) {
        NounSurface.ON -> Word.app("Pe %@ scrie: %@", Word.text(noun.afterPreposition), Word.text(value)).written()
        NounSurface.INSIDE -> Word.app("În %@ scrie: %@", Word.text(noun.afterPreposition), Word.text(value)).written()
    }

    fun machineReadableWords(profile: CaptureKindProfile, value: String): String = if (profile.hasMachineReadableBack) {
        Word.app("Pe spatele documentului scrie: %@", Word.text(value)).written()
    } else {
        Word.app("În codul de jos al documentului scrie: %@", Word.text(value)).written()
    }

    fun sentToProviderWords(profile: CaptureKindProfile, providerName: String): String = if (profile.documentType != null) {
        Word.app("Poza documentului se trimite la %@, cu cheia ta.", Word.text(providerName)).written()
    } else {
        Word.app("Prima pagină se trimite la %@, cu cheia ta.", Word.text(providerName)).written()
    }
}

/** Day meaning openings for [CaptureReminderPreview]. */
object CaptureDayMeaningWording {
    fun opening(meaning: CaptureDayMeaning, date: String): String = when (meaning) {
        CaptureDayMeaning.EXPIRES -> Word.app("Expiră pe %@.", Word.text(date)).written()
        CaptureDayMeaning.INSPECTION_VALID_UNTIL -> Word.app("ITP-ul e valabil până pe %@.", Word.text(date)).written()
        CaptureDayMeaning.PAY_BY -> Word.app("De plătit până pe %@.", Word.text(date)).written()
        CaptureDayMeaning.MINIMUM_PERIOD_ENDS -> Word.app(
            "Perioada minimă se termină pe %@. De atunci poți, de regulă, renunța fără penalități.",
            Word.text(date),
        ).written()
        CaptureDayMeaning.WARRANTY_ENDS -> Word.app("Garanția se termină pe %@.", Word.text(date)).written()
        CaptureDayMeaning.NEXT_DOSE -> Word.app("Următoarea doză e pe %@.", Word.text(date)).written()
    }

    fun passedOpening(meaning: CaptureDayMeaning, date: String): String = when (meaning) {
        CaptureDayMeaning.EXPIRES -> Word.app("A expirat pe %@.", Word.text(date)).written()
        CaptureDayMeaning.INSPECTION_VALID_UNTIL -> Word.app("ITP-ul a fost valabil până pe %@.", Word.text(date)).written()
        CaptureDayMeaning.PAY_BY -> Word.app("Era de plătit până pe %@.", Word.text(date)).written()
        CaptureDayMeaning.MINIMUM_PERIOD_ENDS -> Word.app(
            "Perioada minimă s-a terminat pe %@. De atunci poți, de regulă, renunța fără penalități.",
            Word.text(date),
        ).written()
        CaptureDayMeaning.WARRANTY_ENDS -> Word.app("Garanția s-a terminat pe %@.", Word.text(date)).written()
        CaptureDayMeaning.NEXT_DOSE -> Word.app("Următoarea doză era pe %@.", Word.text(date)).written()
    }
}

/** Preview line under "Când te anunț" on the review summary card. */
object CaptureReminderPreview {
    fun text(
        review: CaptureReviewState,
        day: CalendarDay?,
        template: CategoryTemplate?,
        today: CalendarDay,
    ): String? {
        val profile = review.kind.profile
        val resolvedDay = day ?: return null
        val meaning = profile.dayMeaning ?: return null
        val dateText = DueWording.date(DueDate.of(resolvedDay, today))
        val passed = resolvedDay < today
        val opening = if (passed) {
            CaptureDayMeaningWording.passedOpening(meaning, dateText)
        } else {
            CaptureDayMeaningWording.opening(meaning, dateText)
        }
        if (review.destination == CaptureDestination.None || template == null) {
            val needPlace = if (profile.isBill) {
                CaptureNounWording.choosePlaceToPayWords(profile.noun)
            } else {
                CaptureNounWording.choosePlaceWords(profile.noun)
            }
            return "$opening $needPlace"
        }
        if (profile.isBill && !review.remindsToPay) {
            return null
        }
        if (passed) {
            return if (meaning == CaptureDayMeaning.MINIMUM_PERIOD_ENDS) {
                "$opening ${Word.app("Contractul se încheie la cel mult o lună după ce anunți.").written()}"
            } else {
                "$opening ${Word.app("Data a trecut, așa că nu îți mai amintesc.").written()}"
            }
        }
        return opening
    }
}

/** Shared review wording matching iOS `CaptureReviewWording`. */
object CaptureReviewWording {
    val title: String get() = Word.app("Verifică documentul").written()
    val save: String get() = Word.app("Salvează").written()
    val notSaved: String get() = Word.app("Nu s-a salvat").written()
    val later: String get() = Word.app("Mai târziu").written()
    val removeFromInbox: String get() = Word.app("Șterge din De verificat").written()
    val discardFromInbox: String get() = Word.app("Ce ai schimbat nu se salvează. Documentul rămâne în De verificat.").written()
    val photoDidNotOpen: String get() = Word.app("Poza nu s-a putut deschide. Încearcă din nou.").written()

    val whenHeading: String get() = Word.app("Când te anunț").written()
    val seeLarge: String get() = Word.app("Vezi documentul mare").written()
    val seeLargeHint: String get() = Word.app("Se deschide pe tot ecranul. Poți mări sau roti pagina.").written()
    val whatKind: String get() = Word.app("Ce document e").written()
    val notThis: String get() = Word.app("Nu e asta? Schimbă").written()

    fun phoneSawKind(kind: String): String = Word.app("Pe telefon părea: %@", Word.text(kind)).written()
    fun checkedKind(kind: String): String = Word.app("Codul de jos al documentului arată: %@", Word.text(kind)).written()
    fun readWithProvider(shortName: String): String = Word.app("Citit și cu %@, cu cheia ta.", Word.text(shortName)).written()
    val readOnPhone: String get() = Word.app("Citit pe telefon. Nimic n-a plecat de aici.").written()

    val cropped: String get() = Word.app("Am păstrat doar documentul, fără ce e în jur.").written()
    val wholePhotoKept: String get() = Word.app("Se păstrează poza întreagă.").written()
    val useWholePhoto: String get() = Word.app("Folosește poza întreagă").written()
    val onlyDocument: String get() = Word.app("Doar documentul").written()
    val chooseAnother: String get() = Word.app("Alege alta").written()
    val check: String get() = Word.app("Verifică").written()
    val changeDay: String get() = Word.app("Schimbă ziua").written()
    val directDebit: String get() = Word.app("Se plătește prin debit direct").written()
    val changeLater: String get() = Word.app("Poți schimba după, pe pagina termenului.").written()

    fun moreNotices(count: Int): String = Word.app("Mai sunt %lld observații", Word.count(count)).written()
    val samePhoto: String get() = Word.app("Ai mai adăugat poza asta").written()
    val samePhotoMessage: String get() = Word.app("Dacă salvezi, o pun la locul ales, împreună cu ce am citit.").written()
    val seeWhereItIs: String get() = Word.app("Vezi unde e acum").written()
    val backPage: String get() = Word.app("Ai și o poză cu spatele? Acolo e codul care confirmă datele.").written()
    val readingBack: String get() = Word.app("Citesc și spatele…").written()
    val photographBack: String get() = Word.app("Fotografiază spatele").written()
    val choosePhotos: String get() = Word.app("Alege din poze").written()
    val backNotRead: String get() = Word.app("Nu am putut citi spatele").written()
    val checkNumbers: String get() = Word.app("Verifică numărul și datele").written()
    val checkNumbersMessage: String get() = Word.app("Codul de jos al documentului nu s-a citit sigur.").written()

    fun providerDidNotRead(name: String): String = Word.app("%@ nu a citit documentul", Word.text(name)).written()
    val hardToRead: String get() = Word.app("Poza e greu de citit").written()
    val hardToReadMessage: String get() = Word.app("O poză nouă, dreaptă și fără reflexii, ajută.").written()
    fun firstPagesRead(count: Int): String = Word.app("Am citit primele %lld pagini", Word.count(count)).written()
    val longDocument: String get() = Word.app("E un document lung. Se păstrează tot, cu toate paginile.").written()

    fun sendPhotoQuestion(name: String): String = Word.app("Trimit poza la %@?", Word.text(name)).written()
    fun sendPhotoMessage(name: String): String = Word.app(
        "Nu sunt sigur ce am citit. %@ poate citi documentul mai bine, cu cheia ta. Fără un da, poza rămâne pe telefon.",
        Word.text(name),
    ).written()
    val sendPhoto: String get() = Word.app("Trimite poza").written()
    val keepOnPhone: String get() = Word.app("Nu, rămâne pe telefon").written()
    fun dataPolicy(name: String): String = Word.app("Cum folosește %@ ce trimiți", Word.text(name)).written()
    val ownServiceRules: String get() =
        Word.app("Serviciul ales are regulile lui pentru ce trimiți. Citește-le înainte să trimiți acte.").written()
    val cardsStayOnPhone: String get() = Word.app("Cardurile bancare se citesc doar pe telefon.").written()
    fun readingWith(shortName: String): String = Word.app("Citesc cu %@…", Word.text(shortName)).written()
    fun readBetter(shortName: String): String = Word.app("Citește mai bine cu %@", Word.text(shortName)).written()

    val whatWasRead: String get() = Word.app("Ce am citit").written()
    val checkMarked: String get() = Word.app("Verifică ce e marcat.").written()
    val documentName: String get() = Word.app("Numele documentului").written()
    val notFound: String get() = Word.app("Nu am găsit pe document:").written()
    fun add(field: String): String = Word.app("Adaugă: %@", Word.text(field)).written()
    fun fromDocument(source: String): String = Word.app("Din document: „%@”", Word.text(source)).written()
    fun readFrom(source: String): String = Word.app("Citit din: %@", Word.text(source)).written()
    fun phoneRead(value: String): String = Word.app("Pe telefon am citit: %@", Word.text(value)).written()
    val use: String get() = Word.app("Folosește").written()
    fun useThis(text: String): String = Word.app("Folosește: %@", Word.text(text)).written()

    fun readBy(provider: AIProvider, value: String): String = when (provider) {
        AIProvider.OPEN_AI_COMPATIBLE -> Word.app("Modelul tău a citit: %@", Word.text(value)).written()
        else -> Word.app("%@ a citit: %@", Word.text(provider.shortName), Word.text(value)).written()
    }

    fun placeCheck(check: SubscriptionMatcher.HouseCheck, addressKey: String): String =
        when (check to (addressKey == CaptureFieldKeys.INSURED_ADDRESS)) {
            SubscriptionMatcher.HouseCheck.ADDRESS_PARTLY_AGREES to false ->
                Word.app("Adresa locului de consum seamănă cu cea a locuinței, dar nu e chiar aceeași.").written()
            SubscriptionMatcher.HouseCheck.ADDRESS_DIFFERS to false ->
                Word.app("Adresa locului de consum nu e cea a locuinței.").written()
            SubscriptionMatcher.HouseCheck.ADDRESS_PARTLY_AGREES to true ->
                Word.app("Adresa din poliță seamănă cu cea a locuinței, dar nu e chiar aceeași.").written()
            else ->
                Word.app("Adresa din poliță nu e cea a locuinței.").written()
        }

    val keepOnly: String get() = Word.app("Doar păstrez documentul").written()
    val foundInSearch: String get() = Word.app("Îl găsești în Caută.").written()
    val keepOnlySubtitle: String get() = Word.app("Fără secțiune; îl găsești în Caută.").written()
    val sectionGone: String get() = Word.app("Secțiune ștearsă").written()

    /** Why the unlock session asks before saving into a locked section (iOS `CaptureFiler.openLockedSections`). */
    val openToSave: String get() = Word.app("Deschide secțiunea protejată ca să salvez documentul.").written()

    /** Why the unlock session asks when a locked section is chosen in "Unde îl pun". */
    val openLockedSection: String get() = Word.app("Deschide secțiunea protejată.").written()
    val withPersonsDocuments: String get() = Word.app("Documentul stă la documentele acestei persoane.").written()
    fun newPerson(name: String): String = Word.app("Persoană nouă: %@", Word.text(name)).written()
    fun newSection(inCategory: String): String = Word.app("Secțiune nouă în %@", Word.text(inCategory)).written()
    val addedToDocuments: String get() = Word.app("Se adaugă în Acte când salvezi.").written()
    val madeWhenSaved: String get() = Word.app("Se creează când salvezi.").written()
    val personName: String get() = Word.app("Numele persoanei").written()
    val newSectionName: String get() = Word.app("Numele secțiunii noi").written()
    val newPersonChoice: String get() = Word.app("Persoană nouă").written()
    val groupedByPerson: String get() = Word.app("Documentele stau grupate pe persoane.").written()
    fun newSectionChoice(inCategory: String): String = Word.app("Secțiune nouă în „%@”", Word.text(inCategory)).written()
    val thenFiled: String get() = Word.app("Completezi ce trebuie, apoi pun documentul acolo.").written()
    val otherSection: String get() = Word.app("Altă secțiune…").written()
    val everySectionSubtitle: String get() = Word.app("Toate secțiunile din dosar.").written()
    val close: String get() = Word.app("Închide").written()
    val everySection: String get() = Word.app("Toate secțiunile").written()
    val whatSection: String get() = Word.app("Ce fel de secțiune").written()
    val newSectionPlain: String get() = Word.app("Secțiune nouă").written()
    val chooseCategoryFirst: String get() = Word.app("Alegi ce fel de secțiune, apoi pun documentul acolo.").written()
    val example: String get() = Word.app("Exemplu").written()
    val chosen: String get() = Word.app("Ales").written()
    fun savedIn(place: String?): String = if (place != null) {
        Word.app("Salvat în %@.", Word.text(place)).written()
    } else {
        Word.app("Documentul e salvat.").written()
    }

    fun retryPhotoMessage(): String =
        Word.app("Încearcă o poză mai clară, cu documentul întins și fără umbre.").written()
}
