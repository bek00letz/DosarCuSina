package com.ar.dosarcusina.ui.readiness

import com.ar.dosarcusina.core.documents.DocumentTypeCatalog
import com.ar.dosarcusina.core.readiness.ReadinessArgument
import com.ar.dosarcusina.core.readiness.ReadinessChecklist
import com.ar.dosarcusina.core.readiness.ReadinessPhrase
import com.ar.dosarcusina.core.readiness.ReadinessSituation
import com.ar.dosarcusina.core.readiness.ReadinessStatus
import com.ar.dosarcusina.core.readiness.ReadinessWords
import com.ar.dosarcusina.core.readiness.TravelRules
import com.ar.dosarcusina.core.readiness.TripPlan
import com.ar.dosarcusina.core.readiness.TripRegion
import com.ar.dosarcusina.core.values.CalendarDay
import com.ar.dosarcusina.core.values.Money
import com.ar.dosarcusina.core.wording.CalendarCount
import com.ar.dosarcusina.core.wording.DosarFormat
import com.ar.dosarcusina.core.wording.Word
import com.ar.dosarcusina.core.wording.formatted
import com.ar.dosarcusina.ui.ds.DSStatus
import com.ar.dosarcusina.ui.ds.DSSymbol
import java.math.BigDecimal
import java.util.UUID

/**
 * Renders every [ReadinessWords], [ReadinessSituation], and [TripRegion] into Romanian matching
 * iOS `ReadinessWords.swift` and `docs/COPY_MATRIX.md`.
 */
@Suppress("TooManyFunctions", "CyclomaticComplexMethod", "MaxLineLength")
object ReadinessWording {
    fun render(words: ReadinessWords): String {
        val phrase = words.phrase
        val args = words.arguments
        return when {
            phrase.ordinal <= ReadinessPhrase.PassportGoodForTravel.ordinal -> renderValidDocument(phrase, args)
            phrase.ordinal <= ReadinessPhrase.ResidencePermitEnds.ordinal -> renderExpiredDocument(phrase, args)
            phrase.ordinal <= ReadinessPhrase.Undated.ordinal -> renderMissingOrUndatedDocument(phrase, args)
            phrase.ordinal <= ReadinessPhrase.PetRulesDetail.ordinal -> renderTripExtras(phrase, args)
            phrase.ordinal <= ReadinessPhrase.SaleITPMissing.ordinal -> renderSaleDocuments(phrase, args)
            phrase.ordinal <= ReadinessPhrase.LoanDetail.ordinal -> renderSaleMoneyAndAfter(phrase, args)
            else -> renderClaim(phrase, args)
        }
    }

    private fun renderValidDocument(phrase: ReadinessPhrase, args: List<ReadinessArgument>): String = when (phrase) {
        ReadinessPhrase.Text -> argText(args, 0)
        ReadinessPhrase.DocumentType -> {
            val key = argText(args, 0)
            DocumentTypeCatalog.builtIn.label(key) ?: key
        }
        ReadinessPhrase.ValidUntil -> Word.app("Valabil până pe %@.", Word.text(argDay(args, 0))).written()
        ReadinessPhrase.ValidUntilFeminine -> Word.app("Valabilă până pe %@.", Word.text(argDay(args, 0))).written()
        ReadinessPhrase.UnfiledTraveller -> Word.app("Acte fără titular").written()
        ReadinessPhrase.IdentityOrPassport -> Word.app("Carte de identitate sau pașaport").written()
        ReadinessPhrase.IdCardValidPastReturn -> Word.app(
            "Valabilă până pe %@, și la %@ după ce te întorci, cât cer țările de acolo.",
            Word.text(argDay(args, 0)),
            Word.text(argMonths(args, 1)),
        ).written()
        ReadinessPhrase.IdCardValid ->
            Word.app("Valabilă până pe %@. Ajunge pentru toată UE.", Word.text(argDay(args, 0))).written()
        ReadinessPhrase.PassportInsteadPastReturn -> Word.app(
            "Valabil până pe %@. Ia-l pe el: cartea de identitate nu mai e valabilă la %@ după ce te întorci.",
            Word.text(argDay(args, 0)),
            Word.text(argMonths(args, 1)),
        ).written()
        ReadinessPhrase.PassportInstead -> Word.app(
            "Valabil până pe %@. Ia-l pe el: cartea de identitate nu mai e valabilă la întoarcere.",
            Word.text(argDay(args, 0)),
        ).written()
        ReadinessPhrase.PassportValidPastReturn -> Word.app(
            "Valabil până pe %@, și la %@ după ce te întorci, cât cer țările de acolo.",
            Word.text(argDay(args, 0)),
            Word.text(argMonths(args, 1)),
        ).written()
        ReadinessPhrase.PassportValidInEU ->
            Word.app("Valabil până pe %@. În UE ajunge și pașaportul.", Word.text(argDay(args, 0))).written()
        ReadinessPhrase.PassportGoodForTravel ->
            Word.app("Bun de călătorit până pe %@, după ce te întorci.", Word.text(argDay(args, 0))).written()
        else -> ""
    }

    private fun renderExpiredDocument(phrase: ReadinessPhrase, args: List<ReadinessArgument>): String = when (phrase) {
        ReadinessPhrase.ResidencePermitValid -> Word.app(
            "Valabil până pe %@. Ia-l cu tine: îți trebuie ca să intri înapoi în țară.",
            Word.text(argDay(args, 0)),
        ).written()
        ReadinessPhrase.IdCardExpired ->
            Word.app("A expirat pe %@. Fă-ți alta sau ia un pașaport valabil.", Word.text(argDay(args, 0))).written()
        ReadinessPhrase.IdCardWithoutChipEnds -> Word.app(
            "Fără cip, e bună de călătorit doar până pe %@. Fă-ți cartea electronică sau ia un pașaport valabil.",
            Word.text(argDay(args, 0)),
        ).written()
        ReadinessPhrase.IdCardEndsPastReturn -> Word.app(
            "Expiră pe %@, la mai puțin de %@ după ce te întorci, iar țările de acolo o cer valabilă cel puțin atât. Fă-ți alta sau ia un pașaport valabil.",
            Word.text(argDay(args, 0)),
            Word.text(argMonths(args, 1)),
        ).written()
        ReadinessPhrase.IdCardEnds -> Word.app(
            "Expiră pe %@, înainte să te întorci. Fă-ți alta sau ia un pașaport valabil.",
            Word.text(argDay(args, 0)),
        ).written()
        ReadinessPhrase.IdentityPassportExpired ->
            Word.app("A expirat pe %@. Fă-ți altul sau ia o carte de identitate valabilă.", Word.text(argDay(args, 0))).written()
        ReadinessPhrase.IdentityPassportEndsPastReturn -> Word.app(
            "Expiră pe %@, la mai puțin de %@ după ce te întorci, iar țările de acolo îl cer valabil cel puțin atât. Fă-ți altul sau ia o carte de identitate valabilă.",
            Word.text(argDay(args, 0)),
            Word.text(argMonths(args, 1)),
        ).written()
        ReadinessPhrase.IdentityPassportEnds -> Word.app(
            "Expiră pe %@, înainte să te întorci. Fă-ți altul sau ia o carte de identitate valabilă.",
            Word.text(argDay(args, 0)),
        ).written()
        ReadinessPhrase.PassportExpired ->
            Word.app("A expirat pe %@. Fă-ți altul înainte de plecare.", Word.text(argDay(args, 0))).written()
        ReadinessPhrase.PassportEnds ->
            Word.app("Expiră pe %@, înainte să te întorci. Fă-ți altul înainte de plecare.", Word.text(argDay(args, 0))).written()
        ReadinessPhrase.PassportCutoffPassed -> Word.app(
            "Era bun de călătorit doar până pe %@. Expiră pe %@, iar multe țări nu primesc un pașaport atât de aproape de expirare. Fă-ți altul înainte de plecare.",
            Word.text(argDay(args, 0)),
            Word.text(argDay(args, 1)),
        ).written()
        ReadinessPhrase.PassportCutoffBeforeReturn -> Word.app(
            "Bun de călătorit doar până pe %@. Expiră pe %@, iar multe țări nu primesc un pașaport atât de aproape de expirare. Fă-ți altul înainte de plecare.",
            Word.text(argDay(args, 0)),
            Word.text(argDay(args, 1)),
        ).written()
        ReadinessPhrase.ResidencePermitExpired -> Word.app(
            "A expirat pe %@. Fără un permis valabil nu poți intra înapoi în țară. Întreabă la Imigrări ce poți face înainte de plecare.",
            Word.text(argDay(args, 0)),
        ).written()
        ReadinessPhrase.ResidencePermitEnds -> Word.app(
            "Expiră pe %@, înainte să te întorci. Cere prelungirea cu cel puțin 30 de zile înainte să expire.",
            Word.text(argDay(args, 0)),
        ).written()
        else -> ""
    }

    private fun renderMissingOrUndatedDocument(
        phrase: ReadinessPhrase,
        args: List<ReadinessArgument>,
    ): String = when (phrase) {
        ReadinessPhrase.IdentityMissingPastReturn -> Word.app(
            "Nu sunt în dosar. Acolo merge oricare, dacă e valabil și la %@ după ce te întorci. Adaugă-l cu o poză și verific.",
            Word.text(argMonths(args, 0)),
        ).written()
        ReadinessPhrase.IdentityMissing ->
            Word.app("Nu sunt în dosar. Adaugă unul dintre ele cu o poză și verific până când e valabil.").written()
        ReadinessPhrase.PassportMissingForTravel ->
            Word.app("Nu e în dosar. Pentru drumul acesta ai nevoie de pașaport. Adaugă-l cu o poză și verific până când e bun.").written()
        ReadinessPhrase.PassportMissingInEU -> Word.app(
            "Nu e în dosar. Fără cetățenie europeană, ai nevoie de pașaport și în UE. Adaugă-l cu o poză și verific până când e valabil.",
        ).written()
        ReadinessPhrase.ResidencePermitMissing -> Word.app(
            "Nu e în dosar. Fără el nu poți intra înapoi în țară. Adaugă-l cu o poză și verific până când e valabil.",
        ).written()
        ReadinessPhrase.NotATravelDocument -> Word.app(
            "Cartea de identitate simplă nu e act de călătorie: e bună doar în țară. Ia un pașaport sau fă-ți cartea electronică.",
        ).written()
        ReadinessPhrase.Undated -> Word.app("Nu știu până când e valabil. Adaugă data de expirare.").written()
        else -> ""
    }

    private fun renderTripExtras(phrase: ReadinessPhrase, args: List<ReadinessArgument>): String = when (phrase) {
        ReadinessPhrase.CitizenshipTitle -> Word.app("Cetățenia").written()
        ReadinessPhrase.CitizenshipAsked -> Word.app("Spune-mi ce cetățenie are, ca să știu ce acte îi trebuie.").written()
        ReadinessPhrase.CitizenshipOfUnfiled -> Word.app(
            "Nu știu ce cetățenie are titularul. Mută actele la persoana lor și spune-mi ce cetățenie are.",
        ).written()
        ReadinessPhrase.VisaTitle -> Word.app("Viza pentru țara în care mergi").written()
        ReadinessPhrase.VisaDetail -> Word.app(
            "Unele țări cer viză sau o autorizație de călătorie, după cetățenie. Verifică ce cere țara înainte de plecare.",
        ).written()
        ReadinessPhrase.HealthCardMissing ->
            Word.app("Te ajută dacă ai nevoie de un medic în UE. Adaugă-l dacă îl ai.").written()
        ReadinessPhrase.HealthCardExpired ->
            Word.app("A expirat pe %@. Cere altul de la casa de asigurări de sănătate.", Word.text(argDay(args, 0))).written()
        ReadinessPhrase.HealthCardEnds -> Word.app(
            "Expiră pe %@, înainte să te întorci. Cere altul de la casa de asigurări de sănătate.",
            Word.text(argDay(args, 0)),
        ).written()
        ReadinessPhrase.RcaTitle -> Word.app("RCA").written()
        ReadinessPhrase.ItpTitle -> Word.app("ITP").written()
        ReadinessPhrase.GreenCardTitle -> Word.app("Carte verde (RCA)").written()
        ReadinessPhrase.VignetteTitle -> Word.app("Rovinietă").written()
        ReadinessPhrase.RcaEnds ->
            Word.app("Expiră pe %@, înainte să te întorci. Reînnoiește-l înainte de plecare.", Word.text(argDay(args, 0))).written()
        ReadinessPhrase.RcaExpired -> Word.app(
            "A expirat pe %@. Fără RCA valabil nu ai voie să ieși cu mașina. Reînnoiește-l înainte de plecare.",
            Word.text(argDay(args, 0)),
        ).written()
        ReadinessPhrase.RcaMissing ->
            Word.app("Nu e în dosar. Fără RCA valabil nu ai voie să ieși cu mașina.").written()
        ReadinessPhrase.ItpEnds ->
            Word.app("Expiră pe %@, înainte să te întorci. Fă-l înainte de plecare.", Word.text(argDay(args, 0))).written()
        ReadinessPhrase.ItpExpired ->
            Word.app("A expirat pe %@. Fă-l înainte de plecare.", Word.text(argDay(args, 0))).written()
        ReadinessPhrase.ItpMissing -> Word.app("Nu e în dosar. Adaugă data ca să verific.").written()
        ReadinessPhrase.GreenCardWithRCA ->
            Word.app("Inclusă în RCA. Ia-o cu tine, tipărită sau pe telefon.").written()
        ReadinessPhrase.GreenCardRCAExpired -> Word.app("Vine cu RCA-ul, care a expirat.").written()
        ReadinessPhrase.GreenCardRCAEnds ->
            Word.app("Vine cu RCA-ul, care expiră înainte să te întorci.").written()
        ReadinessPhrase.GreenCardNoRCA ->
            Word.app("Vine cu RCA-ul. Adaugă RCA-ul ca să verific.").written()
        else -> renderVehicleEndAndPet(phrase, args)
    }

    private fun renderVehicleEndAndPet(phrase: ReadinessPhrase, args: List<ReadinessArgument>): String = when (phrase) {
        ReadinessPhrase.VignetteEndsDuringTrip -> Word.app(
            "Expiră pe %@, cât ești plecat. Cumpără alta pentru drumul înapoi, online sau la benzinărie.",
            Word.text(argDay(args, 0)),
        ).written()
        ReadinessPhrase.VignetteExpired -> Word.app(
            "A expirat pe %@. Ai nevoie de ea până la graniță. O cumperi online sau la benzinărie.",
            Word.text(argDay(args, 0)),
        ).written()
        ReadinessPhrase.VignetteEndsBeforeTrip -> Word.app(
            "Expiră pe %@, înainte să pleci. Ai nevoie de ea până la graniță. O cumperi online sau la benzinărie.",
            Word.text(argDay(args, 0)),
        ).written()
        ReadinessPhrase.VignetteMissing ->
            Word.app("Nu e în dosar. Ai nevoie de ea până la graniță și la întoarcere.").written()
        ReadinessPhrase.LicenceExpired ->
            Word.app("A expirat pe %@. Fă-ți altul înainte de plecare.", Word.text(argDay(args, 0))).written()
        ReadinessPhrase.LicenceEnds ->
            Word.app("Expiră pe %@, înainte să te întorci.", Word.text(argDay(args, 0))).written()
        ReadinessPhrase.LicenceMissing ->
            Word.app("Nu e în dosar pentru cine pleacă. Adaugă permisul celui care conduce.").written()
        ReadinessPhrase.PetPassportTitle -> Word.app("Pașaport european").written()
        ReadinessPhrase.PetPassportKept -> Word.app("Numărul e în dosar. Ia pașaportul cu tine.").written()
        ReadinessPhrase.PetPassportMissing ->
            Word.app("Adaugă numărul pașaportului. Fără el animalul nu trece granița.").written()
        ReadinessPhrase.RabiesTitle -> Word.app("Vaccin antirabic").written()
        ReadinessPhrase.RabiesExpired -> Word.app(
            "A expirat pe %@. Fă-l din nou cu cel puțin 21 de zile înainte de plecare.",
            Word.text(argDay(args, 0)),
        ).written()
        ReadinessPhrase.RabiesEnds -> Word.app(
            "Expiră pe %@, înainte să te întorci. Fă-l din nou înainte să expire, ca să fie valabil de îndată.",
            Word.text(argDay(args, 0)),
        ).written()
        ReadinessPhrase.RabiesBoosterOnTime -> Word.app(
            "Rapel făcut pe %@, înainte să expire cel vechi, deci e valabil de îndată. Valabil până pe %@.",
            Word.text(argDay(args, 0)),
            Word.text(argDay(args, 1)),
        ).written()
        ReadinessPhrase.RabiesAfterLapse -> Word.app(
            "Făcut pe %@, după ce expirase cel vechi. Trebuie făcut cu cel puțin 21 de zile înainte de plecare, adică până pe %@. Întreabă medicul veterinar.",
            Word.text(argDay(args, 0)),
            Word.text(argDay(args, 1)),
        ).written()
        ReadinessPhrase.RabiesTooClose -> Word.app(
            "Făcut pe %@, cu mai puțin de 21 de zile înainte de plecare. Un rapel făcut înainte să expire cel vechi e valabil de îndată. Altfel, întreabă medicul veterinar.",
            Word.text(argDay(args, 0)),
        ).written()
        ReadinessPhrase.RabiesUndated -> Word.app(
            "Valabil până pe %@. Verifică în pașaport că e făcut cu cel puțin 21 de zile înainte de plecare.",
            Word.text(argDay(args, 0)),
        ).written()
        ReadinessPhrase.RabiesMissing -> Word.app("Nu e în dosar. Adaugă data vaccinului ca să verific.").written()
        ReadinessPhrase.PetRulesTitle -> Word.app("Ce cere țara pentru animale").written()
        ReadinessPhrase.PetRulesDetail -> Word.app(
            "Unele țări din afara UE cer și un test de anticorpi, făcut cu luni înainte. Întreabă medicul veterinar.",
        ).written()
        else -> ""
    }

    private fun renderSaleDocuments(phrase: ReadinessPhrase, args: List<ReadinessArgument>): String = when (phrase) {
        ReadinessPhrase.SaleBuyerGroup -> Word.app("Pentru cumpărător").written()
        ReadinessPhrase.SaleMoneyGroup -> Word.app("De achitat înainte").written()
        ReadinessPhrase.SaleAfterGroup -> Word.app("După vânzare").written()
        ReadinessPhrase.RegistrationTitle -> Word.app("Certificatul de înmatriculare (talonul)").written()
        ReadinessPhrase.RegistrationDetail -> Word.app("Originalul îl dai cumpărătorului.").written()
        ReadinessPhrase.CivTitle -> Word.app("Cartea de identitate a vehiculului (CIV)").written()
        ReadinessPhrase.CivKept -> Word.app("Seria e în dosar. Originalul îl dai cumpărătorului.").written()
        ReadinessPhrase.VinTitle -> Word.app("Serie de șasiu (VIN)").written()
        ReadinessPhrase.VinKept -> Word.app("E în dosar, pentru contract.").written()
        ReadinessPhrase.FactMissing -> Word.app("Adaugă-o înainte de vânzare. O găsești pe talon.").written()
        ReadinessPhrase.SaleITPValid -> Word.app(
            "Valabil până pe %@. Cumpărătorul are nevoie de el ca să înmatriculeze mașina.",
            Word.text(argDay(args, 0)),
        ).written()
        ReadinessPhrase.SaleITPExpired -> Word.app(
            "A expirat pe %@. Fără ITP valabil, cumpărătorul nu poate înmatricula mașina.",
            Word.text(argDay(args, 0)),
        ).written()
        ReadinessPhrase.SaleITPMissing ->
            Word.app("Nu e în dosar. Cumpărătorul are nevoie de ITP valabil ca să înmatriculeze mașina.").written()
        else -> ""
    }

    private fun renderSaleMoneyAndAfter(phrase: ReadinessPhrase, args: List<ReadinessArgument>): String = when (phrase) {
        ReadinessPhrase.SaleRCAValid -> Word.app(
            "Valabil până pe %@. Nu trece la cumpărător: el își face polița lui.",
            Word.text(argDay(args, 0)),
        ).written()
        ReadinessPhrase.SaleRCAExpired -> Word.app(
            "A expirat pe %@. Până la vânzare nu ai voie să circuli cu mașina.",
            Word.text(argDay(args, 0)),
        ).written()
        ReadinessPhrase.SaleRCAMissing -> Word.app("Nu e în dosar. Cumpărătorul poate cere să-l vadă.").written()
        ReadinessPhrase.ServiceHistoryTitle -> Word.app("Istoric de service").written()
        ReadinessPhrase.ServiceHistoryCount ->
            Word.app("%lld intrări de arătat cumpărătorului.", Word.count(argNumber(args, 0))).written()
        ReadinessPhrase.ServiceHistoryMissing ->
            Word.app("Un istoric complet crește încrederea și prețul. Adaugă reviziile pe care le știi.").written()
        ReadinessPhrase.ServiceInvoicesTitle -> Word.app("Facturi de service").written()
        ReadinessPhrase.ServiceInvoicesKept -> Word.app("Sunt facturi în dosar.").written()
        ReadinessPhrase.ServiceInvoicesMissing ->
            Word.app("Dacă le ai, arată cumpărătorului cum a fost îngrijită mașina.").written()
        ReadinessPhrase.SaleContractTitle -> Word.app("Contractul de vânzare-cumpărare").written()
        ReadinessPhrase.SaleContractDetail -> Word.app(
            "Semnat de amândoi, câte un exemplar pentru tine, pentru cumpărător și pentru primărie.",
        ).written()
        ReadinessPhrase.OwnerIDTitle -> Word.app("Cartea ta de identitate").written()
        ReadinessPhrase.OwnerIDDetail -> Word.app("Pentru contract și la primărie.").written()
        ReadinessPhrase.DeregisterTitle -> Word.app("Scoate mașina de pe numele tău la primărie").written()
        ReadinessPhrase.DeregisterDetail ->
            Word.app("La biroul de taxe locale, cu contractul. Altfel plătești impozit pe ea mai departe.").written()
        ReadinessPhrase.CancelPolicy -> Word.app("Reziliază %@", Word.text(argText(args, 0))).written()
        ReadinessPhrase.CancelUnnamedPolicy ->
            Word.app("Reziliază %@", Word.text(Word.app("polița").written())).written()
        ReadinessPhrase.CancelPolicyDetail ->
            Word.app("Cu contractul de vânzare, la asigurător. Primești înapoi banii pe lunile rămase.").written()
        ReadinessPhrase.OwedWithAmount -> Word.app(
            "Trebuia plătit pe %@ · %@",
            Word.text(argDay(args, 0)),
            Word.text(argMoney(args, 1)),
        ).written()
        ReadinessPhrase.Owed -> Word.app("Trebuia plătit pe %@.", Word.text(argDay(args, 0))).written()
        ReadinessPhrase.CarTaxTitle -> Word.app("Impozitul pe mașină, plătit pe tot anul").written()
        ReadinessPhrase.CarTaxDetail ->
            Word.app("Primăria îți dă certificatul fiscal pentru vânzare doar fără datorii.").written()
        ReadinessPhrase.FinesTitle -> Word.app("Amenzile neplătite").written()
        ReadinessPhrase.FinesDetail -> Word.app("Tot pentru certificatul fiscal. Le vezi pe ghiseul.ro.").written()
        ReadinessPhrase.LoanTitle -> Word.app("Leasing sau credit pe mașină").written()
        ReadinessPhrase.LoanDetail -> Word.app(
            "Dacă mașina e încă în leasing sau garanție la bancă, o vinzi doar după ce e achitată.",
        ).written()
        else -> ""
    }

    private fun renderClaim(phrase: ReadinessPhrase, args: List<ReadinessArgument>): String = when (phrase) {
        ReadinessPhrase.ClaimPolicyGroup -> Word.app("Polița").written()
        ReadinessPhrase.ClaimPhotosGroup -> Word.app("Ce fotografiezi").written()
        ReadinessPhrase.ClaimPapersGroup -> Word.app("Acte de avut la îndemână").written()
        ReadinessPhrase.WhenRCA -> Word.app(
            "Când ai lovit pe altcineva: îi dai lui datele poliței. Dacă te-a lovit altcineva, plătește RCA-ul lui.",
        ).written()
        ReadinessPhrase.WhenCASCO -> Word.app("Pentru mașina ta, oricine e de vină.").written()
        ReadinessPhrase.WhenPAD -> Word.app("Cutremur, inundație sau alunecare de teren.").written()
        ReadinessPhrase.WhenHomeInsurance ->
            Word.app("Apă de la vecini, incendiu, furt și ce mai scrie pe poliță.").written()
        ReadinessPhrase.PolicyNumberTitle -> Word.app("Număr poliță").written()
        ReadinessPhrase.PolicyNumberMissing ->
            Word.app("Îl cere asigurătorul la primul telefon. E scris pe poliță.").written()
        ReadinessPhrase.ClaimsPhoneTitle -> Word.app("Telefon pentru daune").written()
        ReadinessPhrase.ClaimsPhoneMissing ->
            Word.app("E pe poliță sau pe site-ul asigurătorului. Adaugă-l ca să suni dintr-o atingere.").written()
        ReadinessPhrase.PolicyValidityTitle -> Word.app("Valabilitatea poliței").written()
        ReadinessPhrase.PolicyExpired ->
            Word.app("A expirat pe %@. Sună totuși: asigurătorul îți spune ce acoperă.", Word.text(argDay(args, 0))).written()
        ReadinessPhrase.PolicyValidityUnknown ->
            Word.app("Nu știu până când e valabilă. Adaugă termenul poliței.").written()
        ReadinessPhrase.PolicyDocumentTitle -> Word.app("Polița").written()
        ReadinessPhrase.PolicyFiled -> Word.app("E în dosar, cu poză.").written()
        ReadinessPhrase.PolicyPhotoMissing -> Word.app("Fă o poză poliței, ca s-o ai la îndemână.").written()
        ReadinessPhrase.PhotoCarsTitle -> Word.app("Mașinile, cu numerele la vedere").written()
        ReadinessPhrase.PhotoCarsDetail ->
            Word.app("Din față, din spate și din lateral, înainte să le mutați.").written()
        ReadinessPhrase.PhotoDamageTitle -> Word.app("Fiecare avarie").written()
        ReadinessPhrase.PhotoDamageDetail -> Word.app("De aproape și de departe, ca să se vadă unde e.").written()
        ReadinessPhrase.PhotoPlaceTitle -> Word.app("Locul").written()
        ReadinessPhrase.PhotoPlaceDetail -> Word.app("Indicatoare, marcaje, urme pe carosabil.").written()
        ReadinessPhrase.PhotoOtherDriverTitle -> Word.app("Actele celuilalt șofer").written()
        ReadinessPhrase.PhotoOtherDriverDetail ->
            Word.app("Talonul, permisul și polița RCA, dacă e și altă mașină.").written()
        ReadinessPhrase.PhotoReportTitle -> Word.app("Constatarea amiabilă").written()
        ReadinessPhrase.PhotoReportDetail ->
            Word.app("După ce o semnați amândoi. Dacă nu vă înțelegeți, mergi la Poliție.").written()
        ReadinessPhrase.PaperDriverTitle -> Word.app("Permisul de conducere și cartea de identitate").written()
        ReadinessPhrase.PaperDriverDetail -> Word.app("Ale celui care conducea.").written()
        ReadinessPhrase.PaperCarTitle -> Word.app("Talonul și cartea de identitate a mașinii").written()
        ReadinessPhrase.PaperCarDetail -> Word.app("Le cere asigurătorul la constatare.").written()
        ReadinessPhrase.PaperReportTitle -> Word.app("Constatarea amiabilă sau procesul-verbal de la poliție").written()
        ReadinessPhrase.PaperReportDetail -> Word.app("Originalul, nu doar poza.").written()
        ReadinessPhrase.PhotoRoomsTitle -> Word.app("Fiecare zonă afectată").written()
        ReadinessPhrase.PhotoRoomsDetail -> Word.app("Întâi de departe, apoi avariile de aproape.").written()
        ReadinessPhrase.PhotoSourceTitle -> Word.app("De unde a pornit").written()
        ReadinessPhrase.PhotoSourceDetail -> Word.app("Țeava, acoperișul, geamul sau peretele.").written()
        ReadinessPhrase.PhotoGoodsTitle -> Word.app("Lucrurile stricate").written()
        ReadinessPhrase.PhotoGoodsDetail -> Word.app("Înainte să arunci ceva, cu bonurile dacă le ai.").written()
        ReadinessPhrase.PaperIDTitle -> Word.app("Cartea de identitate").written()
        ReadinessPhrase.PaperIDDetail -> Word.app("A celui care are polița.").written()
        ReadinessPhrase.PaperDeedTitle -> Word.app("Actul de proprietate").written()
        ReadinessPhrase.PaperDeedDetail -> Word.app("Contractul sau extrasul de carte funciară.").written()
        ReadinessPhrase.PaperOfficialReportTitle -> Word.app("Procesul-verbal, dacă a venit cineva").written()
        ReadinessPhrase.PaperOfficialReportDetail ->
            Word.app("De la pompieri, poliție sau administratorul blocului.").written()
        else -> ""
    }

    private fun argText(args: List<ReadinessArgument>, index: Int): String =
        (args.getOrNull(index) as? ReadinessArgument.Text)?.text.orEmpty()

    private fun argDay(args: List<ReadinessArgument>, index: Int): String =
        (args.getOrNull(index) as? ReadinessArgument.Day)?.day?.let(DosarFormat::longDay).orEmpty()

    private fun argMonths(args: List<ReadinessArgument>, index: Int): String =
        CalendarCount.months((args.getOrNull(index) as? ReadinessArgument.Number)?.number ?: 0)

    private fun argNumber(args: List<ReadinessArgument>, index: Int): Int =
        (args.getOrNull(index) as? ReadinessArgument.Number)?.number ?: 0

    private fun argMoney(args: List<ReadinessArgument>, index: Int): String =
        ((args.getOrNull(index) as? ReadinessArgument.Amount)?.money ?: Money(BigDecimal.ZERO)).formatted()
}

fun ReadinessWords.render(): String = ReadinessWording.render(this)

val ReadinessSituation.title: String
    get() = when (this) {
        ReadinessSituation.TRIP -> Word.app("Pleci din țară").written()
        ReadinessSituation.SALE -> Word.app("Vinzi mașina").written()
        ReadinessSituation.CLAIM -> Word.app("Ai avut o daună").written()
    }

@Suppress("MaxLineLength")
val ReadinessSituation.summary: String
    get() = when (this) {
        ReadinessSituation.TRIP -> Word.app("Actele, mașina și animalele, verificate pentru zilele în care pleci.").written()
        ReadinessSituation.SALE -> Word.app("Actele pentru cumpărător, ce anulezi după și ce mai ai de achitat.").written()
        ReadinessSituation.CLAIM -> Word.app("Numărul poliței, telefonul de daune și ce fotografiezi.").written()
    }

val ReadinessSituation.symbol: DSSymbol
    get() = when (this) {
        ReadinessSituation.TRIP -> DSSymbol.AIRPLANE
        ReadinessSituation.SALE -> DSSymbol.CAR
        ReadinessSituation.CLAIM -> DSSymbol.SHIELD
    }

fun ReadinessSituation.routeFor(assetId: UUID): com.ar.dosarcusina.core.readiness.ReadinessRoute = when (this) {
    ReadinessSituation.TRIP -> com.ar.dosarcusina.core.readiness.ReadinessRoute.Trip(assetId)
    ReadinessSituation.SALE -> com.ar.dosarcusina.core.readiness.ReadinessRoute.Sale(assetId)
    ReadinessSituation.CLAIM -> com.ar.dosarcusina.core.readiness.ReadinessRoute.Claim(assetId)
}

val TripRegion.title: String
    get() = when (this) {
        TripRegion.EUROPEAN_UNION -> Word.app("În UE sau în spațiul Schengen").written()
        TripRegion.MOLDOVA_AND_WESTERN_BALKANS -> Word.app("În Moldova sau în Balcanii de Vest").written()
        TripRegion.OUTSIDE_EU -> Word.app("În altă țară").written()
    }

@Suppress("MaxLineLength")
fun TripRegion.summary(rules: TravelRules): String = when (this) {
    TripRegion.EUROPEAN_UNION -> Word.app(
        "Și Elveția, Norvegia, Islanda și Liechtenstein. Cetățenilor UE le ajunge cartea de identitate sau pașaportul, valabile până te întorci.",
    ).written()
    TripRegion.MOLDOVA_AND_WESTERN_BALKANS -> {
        val months = rules.identityCards[TripRegion.MOLDOVA_AND_WESTERN_BALKANS]?.requirement?.monthsValidAfterReturn ?: 3
        Word.app(
            "Serbia, Muntenegru, Macedonia de Nord, Albania, Bosnia și Herțegovina. Cetățenilor români le ajunge cartea de identitate sau pașaportul, valabile și la %@ după ce te întorci.",
            Word.text(CalendarCount.months(months)),
        ).written()
    }
    TripRegion.OUTSIDE_EU ->
        Word.app("Ai nevoie de pașaport, bun de călătorit până te întorci.").written()
}

/** Verdict line for a [ReadinessChecklist], matching iOS `ReadinessSummaryLine`. */
object ReadinessSummaryWording {
    fun text(checklist: ReadinessChecklist): String {
        val attention = checklist.attentionCount
        val missing = checklist.missingCount
        return when {
            attention == 0 && missing == 0 -> Word.app("Totul e pregătit").written()
            missing == 0 -> Word.app("%lld lucruri de rezolvat", Word.count(attention)).written()
            attention == 0 -> Word.app("%lld lucruri nu sunt în dosar", Word.count(missing)).written()
            else -> {
                val a = Word.app("%lld lucruri de rezolvat", Word.count(attention)).written()
                val m = Word.app("%lld lucruri nu sunt în dosar", Word.count(missing)).written()
                "$a · $m"
            }
        }
    }

    fun status(checklist: ReadinessChecklist): DSStatus = when {
        checklist.items.any { it.status == ReadinessStatus.PROBLEM } -> DSStatus.OVERDUE
        checklist.isAllReady -> DSStatus.DONE
        else -> DSStatus.SOON
    }
}

/** Trip plan title and subtitle (`TripWording` in iOS). */
object TripWording {
    fun departure(plan: TripPlan): String {
        val day = Word.app("Pleci pe %@", Word.text(DosarFormat.dayMonth(plan.start))).written()
        val place = plan.destination.trim()
        return if (place.isEmpty()) day else "$day · $place"
    }

    fun back(plan: TripPlan): String = Word.app(
        "Te întorci pe %@ · %@",
        Word.text(DosarFormat.dayMonth(plan.end)),
        Word.text(plan.region.title),
    ).written()
}
