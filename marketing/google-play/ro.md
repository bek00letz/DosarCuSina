# Google Play: textul în română

The Android app's listing in the app's language, ready to paste into Play Console (Romanian, the default language). Every limit is Play Console's; the count beside each field is checked by `marketing/check-listing.py`. The words follow [docs/COPY_GUIDE.md](../../docs/COPY_GUIDE.md): the app speaks as „eu”, to „tu”, in sentence case, with no exclamation marks. It says only what the Android app does: no iCloud (the binder stays on the phone, with backups the person makes), no Siri or system search, and „deblocarea telefonului” (fingerprint, face or PIN) where the iPhone says Face ID. The full description is the App Store's, with what differs on Android: no iCloud, iPad, Siri or the iPhone's search, and the phone's own unlock for Face ID. [data-safety.md](data-safety.md) holds the Data safety answers.

## Numele aplicației (30)

```text
Dosar cu Șină
```

## Descriere scurtă (80)

```text
Actele și termenele casei, cu amintiri la timp. Fără cont și fără internet.
```

## Descriere completă (4000)

```text
Cutia cu acte din dulap, acum pe telefon, într-un Dosar cu Șină: actele, termenele și facturile casei, cu amintiri la timp.

ITP-ul și RCA-ul mașinii, pașaportul, revizia centralei, polița PAD, vaccinul pisicii, garanția mașinii de spălat sau orice alte hârtii importante. Toate au o dată, și toate vin când nu te aștepți. Le pui ușor în dosar și îți amintesc de fiecare cât de devreme trebuie.

FOTOGRAFIEZI, EU CITESC
Faci o poză talonului, poliței sau facturii, sau o trimiți din Gmail ori WhatsApp cu „Distribuie”. Citesc pe telefon datele, sumele și numerele și îți arăt unde le pun, înainte să salvez. Merge și cu PDF-uri. Dacă am greșit ceva, poți oricând să corectezi de mână.

URMEAZĂ: DOAR CE CONTEAZĂ
O listă scurtă cu ce urmează, oricât de multe ai în dosar. Când ai rezolvat, apeși „Am rezolvat” și trec la data următoare. ITP-ul ia data din raportul nou, polița din polița nouă.

O CUTIE PENTRU FIECARE
Mașina, locuința, oamenii casei cu actele lor, animalele, garanțiile, abonamentele. Fiecare are pagina ei: termenele, documentele, reviziile și reparațiile, cât ai cheltuit și cine s-a ocupat.

PLECI DIN ȚARĂ?
Îți spun ce acte îți trebuie pentru călătorie, pentru fiecare om și pentru mașină: buletinul sau pașaportul, cât mai e valabil, ce lipsește. La fel când vinzi mașina sau ai o daună.

AL TĂU, PE TELEFONUL TĂU
Nu ai nevoie de cont. Nu sunt reclame, nu urmăresc nimic din ce faci. Merge fără internet, iar ce pui în dosar stă doar pe telefonul tău. Actele și sănătatea pot sta în spatele deblocării telefonului: amprenta, fața sau codul PIN. Faci o copie de siguranță cu parolă oricând vrei, o păstrezi unde vrei (pe telefon, pe calculator sau în Google Drive) și o pui înapoi pe un telefon nou, Android sau iPhone.

ȘI MAI MULTE
• Caută în tot dosarul.
• Widget pe ecranul principal, cu „Gata” pentru ce ai rezolvat.
• Amintirile au „Am rezolvat” și „Amână”, chiar din notificare.
• Kilometrajul, indexul contoarelor și facturile, cu istoricul lor.
• Oamenii și firmele care au grijă de casă, cu telefonul la îndemână.

Opțional, dacă vrei, poți adăuga cheia ta de la un serviciu de AI (Google Gemini, OpenAI, Claude sau unul compatibil) ca să citesc mai bine documentele grele. Atunci pagina aleasă pleacă de pe telefon direct la serviciul ales de tine. Fără cheie, totul merge la fel: citirea pe telefon, amintirile, widgetul, copiile de siguranță.

E gratuită, fără reclame, abonament și fără nimic de cumpărat în aplicație.
```

## Ce e nou (500)

```text
Prima versiune pentru Android. Pune în dosar mașina, locuința, actele și animalele casei, și îți amintesc la timp de ce urmează. Copiile de siguranță se pun înapoi și pe iPhone.
```

## Adrese și contact

| Câmp | Valoare |
| :--- | :--- |
| Site | https://bek00letz.github.io/DosarCuSina/ |
| Politica de confidențialitate | https://bek00letz.github.io/DosarCuSina/confidentialitate/ |
| E-mail de contact (obligatoriu pe Play) | ar6development@gmail.com |
| Categorie | Productivitate |
| Etichete | Organizare, Productivitate (alegerea proprietarului, din lista Play) |
| Preț | Gratuit |
| Conține reclame | Nu |
| Achiziții în aplicație | Nu |

## Grafică

| Câmp | Ce trebuie | Unde |
| :--- | :--- | :--- |
| Pictograma aplicației | 512 × 512, PNG pe 32 de biți | Made from the app's launcher icon (`android/app/src/main/res/`) |
| Grafica recomandată (feature graphic) | 1024 × 500, fără cuvinte | Cut from [../app-store/header/header-3840x1646.png](../app-store/header/header-3840x1646.png), the same picture as the App Store's header |
| Capturi de ecran pe telefon | 2 – 8, între 320 și 3840 px pe latură, raport cel mult 2:1 | Not made yet: the owner's Pixel or an emulator, placeholder data only (the examples) |
| Capturi pe tabletă | Opțional | Not planned for the first release |

## Clasificarea conținutului (questionnaire IARC)

Every answer is **No**: no violence, sex, bad language, drugs, gambling, user-generated content shared with others, messaging, location shared, or purchases. The health category keeps the person's own check-up and vaccine dates; the app gives no medical advice. Expected rating: **3+ / PEGI 3**.

## Publicul țintă (Target audience)

18 and over. Not designed for children, no ads, so the Families policy doesn't apply.

## Acces la aplicație (App access)

„All functionality is available without special access”: there is no account or sign-in.

## Note pentru recenzie (English)

Play has no free-text notes field for every app; this is the text for *App access › instructions* if Play asks, and for any reply to review.

```text
Dosar cu Șină is a household binder for Romanian paperwork (car inspection and insurance, passports, boiler checks, warranties, pets' vaccines) with reminders. The app is in Romanian only. There is no account, no sign-in and no server of ours: everything is stored on the device. On first launch, tap "Vreau să văd cu exemple" to see it filled in with made-up examples. Setări > Citire cu AI lets a person add their own key for an AI provider (optional, off by default); the page then goes from the phone to the provider they chose, after the app asks. Nothing reaches us.
```
