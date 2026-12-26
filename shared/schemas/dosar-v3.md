# `.dosar` archive format, version 3

The household backup and transfer format shared by every platform. It is a
plain ZIP file (DEFLATE or STORE entries) with JSON inside, readable with
`java.util.zip` and `org.json` on Android and with any `unzip`.

- **File extension:** `.dosar`
- **Type identifier:** `com.ar.dosarcusina.dossier` (conforms to `public.zip-archive`)
- **MIME type:** `application/vnd.dosarcusina.dossier+zip`
- **JSON Schema:** [`dosar-v3.schema.json`](dosar-v3.schema.json)
- **Golden fixtures:** [`../fixtures/dosar-v3/household`](../fixtures/dosar-v3/household) (v3) and [`../fixtures/dosar-v2/ios-export`](../fixtures/dosar-v2/ios-export) (v2, still importable). Every implementation must import both. What each app's own writer makes is in [`../fixtures/golden`](../fixtures/golden) (an iOS export and an Android export, each with and without a password, and their contents unpacked); each app imports the other's.
- **With a password:** the same ZIP, encrypted whole; see [Password-protected archives](#password-protected-archives).
- **Container test vectors:** [`../test-vectors/archive`](../test-vectors/archive): archives each app made, plain and with a password, and crafted ones every reader refuses, with the kind of error.

## Layout

| Path | Contents |
| :--- | :--- |
| `manifest.json` | Format, version, counts and checksums. Read first. |
| `data/templates.json` | Categories: built-in ones (with the household's preferences) and custom ones (in full). |
| `data/assets.json` | Assets and their field values. |
| `data/obligations.json` | Deadlines, recurrence and reminder profiles. |
| `data/history.json` | History entries: visits, repairs, purchases, inspections, completed obligations. |
| `data/service_items.json` | Line items of history entries, keyed by component. |
| `data/providers.json` | People and businesses, with trades and the assets they look after. |
| `data/measurements.json` | Meter readings, lab values, weights, odometer readings. |
| `data/attachments.json` | Document metadata. |
| `data/issuer_lessons.json` | What capture learned of each issuer's papers: the label it prints a value under. |
| `data/secrets.json` | The codes (PIN codes, secret rows): only in a password-protected archive and in a copy kept on the device. See [Codes](#codes-datasecretsjson). |
| `vault/<id>.<ext>` | An attachment's original file. |
| `vault/<id>/page-<n>.heic` or `.jpg` | Scanned pages of an attachment, from 1: HEIC, or JPEG where the phone can't write HEIC. |
| `vault/<id>/thumbnail.heic` or `.jpg` | An attachment's thumbnail, HEIC or JPEG the same way. |
| `vault/photos/<assetId>.jpg` | An asset's photo. |
| `opis.pdf` | Optional printable table of contents. |

Every `data/*.json` file is a JSON array. Writers always write the first nine data
files, even when empty, and `data/secrets.json` only when it holds a code. Readers
treat a missing data file as an empty array: archives from before
`data/issuer_lessons.json` have none. A reader checks a listed data file it doesn't
know against its checksum and leaves it out, so a reader from before
`data/secrets.json` restores everything but the codes.

## Value conventions

- **Identifiers:** UUID strings, written lowercase; compare case-insensitively.
- **Timestamps** (`createdAt`, `updatedAt`, `occurredAt`, `recordedAt`, `exportedAt`, `snoozedUntil`): ISO 8601 in UTC, such as `2026-03-01T07:30:00Z`. Writers write whole seconds; readers accept fractional seconds and offsets.
- **Calendar days** (`dueDate`, `cycleDueDate`, `documentDate`, date field values): `yyyy-MM-dd`, with no time zone. A day is the same day everywhere. Readers keep the numbers as written, even for a day the Gregorian calendar doesn't have ("2567-02-29", written by an older iOS build on a phone set to the Buddhist calendar), and write them back unchanged; they never roll one over into the next month.
- **Month-days** (fixed yearly dates): `MM-dd`.
- **Money:** `{"amount": "175.50", "currency": "RON"}`. The amount is a decimal string with a dot; the currency is ISO 4217. Amounts in different currencies are never added together.
- **Optional values** are omitted rather than written as `null`. Readers accept either.
- **Enumerations** are lowercase-camel strings. A reader that meets an unknown value keeps the record and falls back: unknown field types read as `text`, unknown kinds read as the generic one (`note`, `other`, `custom`; an obligation's as `legal`, the loudest), unknown trades are kept as text. The value itself is kept as written and written back unchanged (see [Values from a newer version](#values-from-a-newer-version)).
- **Units** (a field's `unit`, a metric recurrence's `unit`, a measurement's `unit`) are keys, never display text. A reader shows its own label for each.

  | Key | Unit | Label in Romanian |
  | :--- | :--- | :--- |
  | `km` | kilometres | km |
  | `h` | engine hours | h |
  | `kwh` | kilowatt-hours | kWh |
  | `m3` | cubic metres | m³ |
  | `gcal` | gigacalories | Gcal |
  | `kg` | kilograms | kg |
  | `mgdl` | milligrams per decilitre | mg/dL |
  | `mmhg` | millimetres of mercury | mmHg |
  | `dpt` | dioptres | dpt |
  | `cm3` | cubic centimetres | cm³ |
  | `hp` | horsepower | CP |
  | `m2` | square metres | m² |
  | `months` | months | luni |
  | `shots` | coffees made by an espresso machine | cafele |

  - **Older archives** wrote the Romanian label instead (`m³`, `mc`, `kWh`, `Gcal`, `luni`, `cafele`, `CP`, `m²`, `cm³`). Readers match a unit against the keys and labels above ignoring case, diacritics and superscripts (`m³` is `m3`), and keep the key.
  - **A unit of the person's own** (a custom category's "ore motor") isn't in the table: it is written as typed, and read and shown as written.
  - **No unit** is an empty string for a measurement, and a missing key for a field.
  - Readers older than this table show a key as it is (`m3` instead of `m³`); the number and its unit are unchanged.

## Integrity

`manifest.checksums` maps every file in the archive except `manifest.json` to
the lowercase hex SHA-256 of its bytes. On import:

1. Every listed file must exist and match its checksum.
2. Every file in the archive (other than `manifest.json`) must be listed.
3. Every path an attachment or asset refers to must exist.

This detects damaged or incomplete archives. It is not a signature: anyone
can rewrite the manifest, so it says nothing about who made the archive.

Entry paths must be relative, use `/`, and contain no empty, `.` or `..`
components, no `\`, and no `:`.

Writers and readers keep to the same limits, so whatever a writer makes, a
reader on the same platform takes. The iOS app writes and reads at most
65 534 entries, 128 MB per entry once read back, entry names of up to 1 024
bytes, a compressed (DEFLATE) entry at most 200 times its stored size
once it is past 1 MiB, and 8 GiB for every entry together once read back. Its
writer stores an entry as it is rather than compress it beyond that, and
refuses a household that would break a limit before handing out any file.
Each entry's bytes (its local header, name and data) are its own: a reader
refuses an archive whose central directory places two entries on the same
bytes, or one past the start of the next, or into the central directory. A
reader checks the whole central directory against these limits before it
reads any entry.

Archives are plain ZIP, never ZIP64: fewer than 65 535 entries and 4 GB
(65 535 entries, or a size or offset of all ones, marks a ZIP64 archive). A
writer refuses a household larger than that rather than write a damaged
file; a reader refuses an archive marked as ZIP64.

`manifest.json` can be anywhere in the ZIP, which readers find through its
central directory; the iOS writer writes it last, after every file it lists,
so it can work out the checksums as it writes. Entry dates run from 1980
to 2107; a writer puts an earlier or later date at the nearest end (the real
export time is `manifest.exportedAt`).

## `manifest.json`

```json
{
  "format": "com.ar.dosarcusina.dossier",
  "schemaVersion": 3,
  "appVersion": "1.0",
  "platform": "iOS",
  "exportedAt": "2026-03-02T08:00:00Z",
  "counts": { "templates": 2, "assets": 2, "obligations": 2, "historyEntries": 2,
              "serviceItems": 1, "providers": 2, "measurements": 1, "attachments": 3,
              "issuerLessons": 1, "secrets": 2 },
  "checksums": { "data/assets.json": "e720…" }
}
```

A reader refuses a `schemaVersion` higher than it knows, with a message asking
to update the app, and imports version 2 through a converter.

## Records

### Template (`data/templates.json`)

`key`, `name`, `summary`?, `symbol` (SF Symbol name), `tint`
(`blue|orange|pink|brown|indigo|teal|purple|green|red|yellow|mint|cyan|gray`),
`heroStyle` (`vehicle|home|document|pet|standard`), `isBuiltIn`, `version`,
`homeOrder`, `isOnHome`, `isSensitive`, `sections`, `blueprints`,
`components`?, `pockets`?, `behavior`?, `boxGrouping`?, `createdAt`, `updatedAt`.

`boxGrouping` is the household's choice of one box on the binder for the category's sections
(`grouped`) or one each (`separate`). Missing, nobody chose, and the category starts as its
`behavior.defaultGrouping` says. A value a reader doesn't know is kept as written and read as
missing.

`pockets` lists the parts a section page shows. The values are
`upcoming|tenants|products|subscriptions|plants|documents|history|people|money|keyFacts`,
always shown in that order. When the key is missing, readers use
`upcoming, documents, history, people, money, keyFacts`.

`behavior` says what the category does in the binder, so a custom category can
behave like a built-in one: `{"box": "wholeCategory", "listing": "byHolder", "role":
"personalDocument"}`. All keys are optional; a missing key, or a value a reader
doesn't know, reads as the default.

- **`box`:** `perSection` (one box per top-level section, the default), `wholeCategory` (one box for the category: Acte, Garanții, Abonamente) or `insideOther` (no box: its sections live inside another). A custom category's one box is the household's `boxGrouping`: readers turn an older custom `wholeCategory` whose behaviour says nothing else (beside a `home` role) into `perSection` with `boxGrouping` `grouped` when none is chosen; one that also says a `listing`, words or another part keeps it.
- **`listing`:** what the category's page lists: `plain` (the default), `byHolder`, `byWarranty` or `byMonthlyCost`.
- **`role`:** the part it plays for other categories: `holder` (people documents are filed under), `personalDocument`, `subscription` (ongoing contracts bills file into), `home` (where contracts tied to an address live) or `vehicle` (a car; from catalog 18). `home`, `vehicle` and `holder` hold sections of other categories (`mayBelongTo`).
- **`parentPocket`:** the pocket of a parent's page its sections show in (`tenants`, `products`, `subscriptions`, `plants`).
- **`addedOnlyUnderParent`:** its sections are only added under another section (a tenancy).
- **`defaultGrouping`:** for a `perSection` box, whether its sections start in one box together (`grouped`, plants) or one each (`separate`, the default). The household's `boxGrouping` wins.
- **`sectionNoun`:** what its sections are called when a box counts them: `car`, `home`, `pet`, `bike`, `plant` or `espressoMachine`. Missing or unknown, they are counted as sections.
- **`mayBelongTo`:** a `role` whose sections its own may be filed under, or stand on their own (`home`: a subscription, a plant; `home`, `vehicle` or `holder` for a custom category, its „Ține de…”). Without a `parentPocket`, they show on the parent's page in a pocket named after the category.
- **`goesUnderTheOnlyOne`:** a new section goes under the household's only section of the `mayBelongTo` part by itself (a plant into the only home).
- **`visit`:** what its visits are, which says what the visit form asks and in which words: `"service"` (a car's or a bike's service), `"job"` (a tradesperson's job), `"repair"` (something bought, repaired), `"upkeep"` (an espresso machine's), `"doctor"`, `"vet"`, `"note"` (no visits: Istoric takes a dated note, as for a plant) or `"none"` (no visits). Missing, it reads as `"none"`; the app gives a category of one's own whose service switch is on the kind that switch gives, by itself (`"job"` by time, `"service"` by kilometres or hours). A kind from a newer version reads as `"job"`. Catalogs before 19 wrote an object of words, `{"title": "Am fost la service", "checklistTitle": …, "providerTitle": …, "kind": "maintenance", "trade": "mechanic"}`: it reads as the kind its `trade` names (`mechanic` a service, `vet`, `doctor`, anything else a job).
- **`offerTitle`:** its option when adding a section, one thing rather than the category ("Mașină" for "Mașini"). Missing or empty, the category's `name`.
- **`shortlistOrder`:** its place, from 1, among the categories offered first when adding a section ("Cele mai des folosite"). Missing, it is offered with the others, in the binder's order.
- **`singular`:** what one of its sections is called, as a name, and that noun's gender, from catalog 21: `{"name": "Mașina", "gender": "feminine"}` (`gender` is `feminine` or `masculineOrNeuter`). A new section's name before anything is typed, and the name of one left unnamed. A category of one's own has none: it is named as one thing already, so its sections take the category's `name`, and no gender is guessed for it; a reader drops a `singular` an archive gives one. A `gender` a reader doesn't know reads as `masculineOrNeuter` and keeps the `name`.

Built-in keys: `vehicle`, `home`, `documents`, `pet`, `health`, `purchase`,
`subscription`, `other`, `bike`, `plants`, `tenancy`, `member`, `espresso`.

Keys from earlier builds:

- **`warranty`:** became `purchase`. Readers move such assets over and rename their fields (`warranty.purchaseDate` → `purchase.date`, `warranty.expiry` → `purchase.warrantyUntil`, other `warranty.*` → `purchase.*`).
- **`rental`:** retired. If assets still use it, readers keep it as a custom category. Custom keys
start with `custom.`. A built-in template always takes the reader's own
definition (the catalog, [`../catalog`](../catalog), which both apps read), whatever the archive says about it (`name`, `sections`, field
types, `blueprints`, `version`, `isBuiltIn`): a key that names a built-in is a
built-in. From the archive, a reader takes only the household preferences:
`homeOrder`, `isOnHome`, `boxGrouping` and `isSensitive`, the last one only towards locked (a
category locked on the device stays locked). `isSensitive` is the lock of the device that
wrote the archive: each device keeps its own, outside the household data. For a custom template on both
sides, a field that is `secret` or `isSensitive` on the device stays so.

- **Section:** `key`, `title`, `fields`.
- **Field:** `key`, `label`, `type`, `role`?, `isEssential`, `isSensitive`, `options`?, `unit`?, `placeholder`?, `defaultValue`?, `derivation`?, `appliesWhen`?, `footnote`?.
  - **`appliesWhen`:** `{"field": "document.variant", "oneOf": ["documentVariant.idCard.electronic"]}`. The field is shown and kept only while the asset's value is one of these keys; a reader drops a value whose field no longer applies. With `"orWhenEmpty": true` it also applies while the asset holds no value for that field (a subscription's client code before its service is chosen); written only when true, and a reader that doesn't know it reads it as false.
  - **`footnote`:** one short line shown under the field.
  - **`defaultValue`:** a field value (see below), filled in when an asset is created and the field is empty. An example is `{"type": "number", "value": 24}` for warranty months.
  - **`derivation`:** `{"type": "addMonths", "date": "purchase.date", "months": "purchase.warrantyMonths"}`. The value is worked out again whenever one of its inputs changes, or while the field is empty. A value the person sets by hand stays until an input changes.
  - **`derivation` `validityAfterIssue`:** `{"type": "validityAfterIssue", "date": "document.issueDate"}`. A document's last valid day from its issue date, when its `document.type` and `document.variant` have a documented validity (today only `documentVariant.criminalRecord.judicial`: six months). Its inputs are the issue date, the type and the variant. A reader that doesn't know a derivation type ignores the derivation and keeps the value as stored.
  - **`derivation` `serviceGroup`:** `{"type": "serviceGroup", "service": "subscription.service"}`. The group a subscription is listed under in Abonamente: its service's group (`subscriptionGroup.utilities`, `.internetAndPhone`, `.transport`, `.appsAndStreaming`, `.other`). Its input is the service; a group the person chose stays until the service changes.
  - **Options:** `[{"key": "fuel.diesel", "label": "Motorină", "aliases": ["Diesel"]}]`. Readers also accept a plain array of strings, from older definitions, and use each string as both key and label. An option may carry `appliesWhen` (same shape as above): it is offered only while that value matches, so a document's variants follow its type.
  - **Types:** `text`, `longText`, `number`, `year`, `money`, `date`, `expiryDate`, `toggle`, `choice`, `multiChoice`, `url`, `phone`, `email`, `address`, `plate`, `vin`, `microchip`, `iban`, `metric`, `secret`.
  - **`secret`:** a code kept hidden, such as an identity card's PIN. Its values never go in `values`: writers leave them out, readers ignore any they find there, and the codes travel apart, in `data/secrets.json` ([Codes](#codes-datasecretsjson)). A value sealed on the device (text starting with `sealed:v<digits>:`, whatever its version; the cases are in [test-vectors/sealed/](../test-vectors/sealed/sealed-forms.json)) is a secret wherever it sits, so writers never write one under any field.
  - **Roles:** `identifier`, `subtitle`, `heroMetric`, `keyFact`, `documentNumber`, `holder`, `issuer`, `expiryDate`, `startDate`, `purchaseDate`, `purchasePrice`, `retailer`, `warrantyUntil`, `location`.
- **Component:** `key`, `name`, `group`, `synonyms`.
- **Blueprint:** `key`, `title`, `kind`, `completion`?, `recurrence`, `firstDue`, `reminders`, `reminderVariants`?, `appliesWhen`?, `estimatedCost`?, `isSuggested`, `note`?, `facts`?.
  - **`completion`:** what closing the deadline asks in the app, by name (`"itp"`, `"policy"`, `"bill"`, `"chore"`, `"acknowledged"`, `"doneAtHome"`, `"petVaccine"` and the rest of `CompletionKind`). Missing (a blueprint written before catalog 20) or from a newer version, the deadline completes as one of the person's own of its `kind`.
  - **`appliesWhen`:** `{"field": "subscription.cycle", "oneOf": ["billing.yearly"]}`. The blueprint is offered only when the asset's value is one of these keys.
  - **`facts`:** which of the section's fields hold this deadline's facts, by role: `{"insurer": "vehicle.cascoInsurer", "policyNumber": "vehicle.cascoPolicyNumber", "claimsPhone": "vehicle.cascoClaimsPhone"}`. A deadline's page and a claim checklist show these, so a car's CASCO never shows its RCA's policy. All keys are optional.

### Recurrence

```json
{"type": "none"}
{"type": "interval", "every": 2, "unit": "year", "anchor": "completion"}
{"type": "fixedDates", "dates": ["03-31", "09-30"]}
{"type": "metric", "every": 15000, "unit": "km", "fallbackEvery": 1, "fallbackUnit": "year"}
{"type": "legal", "rule": "vehicleITP"}
```

- **`unit`:** `day|week|month|year` for an interval and `fallbackUnit`; for a `metric` recurrence, the counter's unit key (see Units above), such as `km` or `h`.
- **`anchor`:** `dueDate` counts the next cycle from the previous due date; `completion` counts it from the day it was done.
- **Fixed dates:** the next cycle is the first listed date after the previous due date. 29 February becomes 28 February in common years, and month ends clamp (31 January plus one month is 28 or 29 February).
- **`vehicleITP`:** 6 months for cars in ridesharing or taxi use; otherwise 2 years while the car is at most 12 years old and 1 year after, counted from the inspection.

### First due date (`firstDue`)

```json
{"type": "field", "field": "document.expiry", "offsetDays": 0}
{"type": "afterInterval", "every": 1, "unit": "year"}
{"type": "nextFixedDate"}
{"type": "ask"}
```

### Reminder profile (`reminders`)

```json
{"leadDays": [30, 7, 0], "consequence": "legal", "graceDays": 0, "followUpAfterLapse": true}
```

- **`leadDays`:** days before the due date, largest first; `0` is the due day itself.
- **`consequence`:** `legal|financial|health|comfort`.
- **`graceDays`:** days of lateness that are still acceptable.
- **`followUpAfterLapse`:** one reminder the day after the due date if the obligation is still open, then nothing more.
  - **Default:** on for `legal` and `financial`, off otherwise. Readers apply this default when the key is missing.
  - **Per obligation:** the person can change it on each obligation.
- **`travelMarginDays`** (optional): how long before the due date the document stops being good for travel, in days, whole months counting as calendar months (180 is six months). Only a passport's profile has it (180). Leads then count back from that day, and the obligation is urgent from it on. Written only when it isn't 0; readers treat a missing key as 0.
- **`reminderVariants`:** `{"field": "document.type", "variants": {"Pașaport": {…profile…}}}`. It chooses a profile by an asset value.

### Asset (`data/assets.json`)

`id`, `templateKey`, `name`, `parentId`?, `symbolOverride`?, `tintOverride`?,
`notes`?, `values`, `customFacts`?, `photoPath`?, `isExample`, `createdAt`, `updatedAt`.

`customFacts` holds free rows under Date importante:
`[{"id": "…", "label": "Loc în port", "value": "Ponton 3", "isSensitive": false}]`.
A secret row (`"isSecret": true`, a code such as an alarm or Wi-Fi password)
never goes in `customFacts`: writers leave it out, readers ignore any they find
there, and it travels apart, whole, in `data/secrets.json` ([Codes](#codes-datasecretsjson)).

`parentId` files the asset under another: a tenancy under its property, a
product under a home, a document under its holder. Deleting a parent never
deletes its children unless the person says so. A reader links parents with
the same rule as the app: an asset is never filed under itself or under
anything filed under it. A parent that would do that, or that is missing,
leaves the asset at the top level.

`values` maps field keys to typed values:

```json
{"type": "text", "value": "B-123-ABC"}
{"type": "number", "value": 142500}
{"type": "money", "amount": "350.00", "currency": "RON"}
{"type": "date", "value": "2027-03-31"}
{"type": "bool", "value": true}
{"type": "choices", "value": ["Căpușe", "Purici"]}
```

A reader skips a single value it can't read and keeps the rest of the asset.

**A bank card's number is never written.** A bank card (`document.type` `documentType.bankCard`) carries `document.cardNetwork` and `document.cardLastFour`, which holds four digits and nothing more. Writers write no card number in any value or `extractedText`; readers mask any they find (a run of 14 to 19 digits that starts like a card number and passes the Luhn check, or is printed in groups of four) to its last four digits after `••••`, and cut `document.cardLastFour` to its last four digits. A cazier keeps what it says, as printed, in `document.recordResult`. A green card (`documentType.greenCard`) keeps the plate of the car it covers in `document.vehiclePlate`, as text ("B 123 ABC").

**Choice values are option keys**, such as `fuel.diesel`, `vehicleUse.personal`, `documentType.passport` or `species.dog`, never display text. Single choices are `text` values and multiple choices are `choices` values. Labels come from the field's options, so they follow the reader's language.

**On import**, a choice value that isn't a key is matched against the options' labels and aliases, ignoring case and diacritics. This covers v2 backups and Android data that stored Romanian text. A match is stored as the key; text no option recognizes is kept as written.

Built-in option keys:

| Field | Keys |
| :--- | :--- |
| `vehicle.fuel` | `fuel.petrol`, `fuel.diesel`, `fuel.hybrid`, `fuel.plugInHybrid`, `fuel.electric`, `fuel.lpg` |
| `vehicle.usage` | `vehicleUse.personal`, `vehicleUse.commercial` |
| `document.type` | `documentType.idCard`, `documentType.passport`, `documentType.residencePermit`, `documentType.drivingLicence`, `documentType.euHealthCard`, `documentType.nationalHealthCard`, `documentType.greenCard`, `documentType.bankCard`, `documentType.eSignature`, `documentType.criminalRecord`, `documentType.other` |
| `document.cardNetwork` | `cardNetwork.visa`, `cardNetwork.mastercard`, `cardNetwork.maestro`, `cardNetwork.amex`, `cardNetwork.other` |
| `member.citizenship` | `country.` and the country's ISO 3166-1 two-letter code (`country.RO`, `country.MD`), or `country.stateless` |
| `pet.species` | `species.cat`, `species.dog`, `species.other` |
| `health.bloodType` | `bloodType.0Positive`, `bloodType.0Negative`, `bloodType.aPositive`, `bloodType.aNegative`, `bloodType.bPositive`, `bloodType.bNegative`, `bloodType.abPositive`, `bloodType.abNegative` |
| `subscription.cycle` | `billing.monthly`, `billing.quarterly`, `billing.yearly` |

### Obligation (`data/obligations.json`)

`id`, `assetId`?, `title`, `notes`?, `blueprintKey`?, `kind`
(`legal|tax|insurance|health|renewal|payment|maintenance|routine`), `dueDate`,
`dueMetric`?, `reminders`, `reminderMinuteOfDay`?, `recurrence`,
`estimatedCost`?, `provider`?, `reference`?, `status`
(`active|paused|done|archived`), `snoozedUntil`?, `isExample`, `createdAt`,
`updatedAt`, `remindersCustomized`?.

- **`remindersCustomized`** (optional): `true` when the person set this deadline's reminders themselves. Written only when true; a missing key is `false`. A deadline that isn't customised takes its blueprint's profile for its asset's values again whenever a value that profile depends on changes (the `reminderVariants` field, such as a document's type or a pet's species); a customised one keeps its own.

**Household obligations** have no `assetId`. The one in use today is the yearly rental income declaration:

- **`blueprintKey`:** `household.rentalDeclaration`.
- **Due:** 25 May.
- **Lifecycle:** it exists exactly while at least one `tenancy` asset exists; readers recreate or remove it after import.

### History entry (`data/history.json`)

`id`, `assetId`?, `obligationId`?, `kind`
(`visit|repair|maintenance|inspection|purchase|payment|vaccination|treatment|note`),
`title`, `occurredAt`, `metricReading`?, `totalCost`?, `note`?, `rating`?
(1–5), `cycleDueDate`?, `nextDueDate`?, `previousStatus`?,
`previousDueMetric`?, `providerIds`, `isExample`, `reference`?, `updatedAt`?.

An entry with `cycleDueDate` records the completion of `obligationId`. Its
`previous*` values let the latest completion be undone.

- **`reference`** (optional): the number of the paper the entry records, as
  printed: a bill's invoice number. Within one subscription, a bill with the
  same `reference` is the same bill; without one on both, the same day and
  total are. Readers that don't know it keep the entry as it is.

### Line item (`data/service_items.json`)

`id`, `entryId`?, `componentKey`?, `name`, `group`?, `partBrandOrCode`?,
`partSerialNumber`?, `cost`?, `laborCost`?, `partsCost`?, `supplierId`?,
`batchOrTicket`?, `locationDetail`?, `daysInService`?, `warrantyMonths`?,
`notes`?, `isExample`, `updatedAt`?.

`componentKey` is a key from the asset's template components, or
`custom.<slug>` for free text. The slug is the text, lowercased, with no
diacritics, and words joined by `-`.

### Provider (`data/providers.json`)

`id`, `name`, `trades`, `phone`?, `email`?, `address`?, `notes`?,
`manualRating`? (1–5), `wouldCallAgain`?, `assetIds`, `isExample`,
`createdAt`, `updatedAt`, `taxID`?.

- **Trades:** `mechanic`, `tyreShop`, `inspectionStation`, `bodyShop`, `plumber`, `electrician`, `gasTechnician`, `boilerTechnician`, `hvacTechnician`, `handyman`, `vet`, `doctor`, `dentist`, `insuranceAgent`, `insurer`, `accountant`, `tenant`, `emergencyContact`, `other`. Any other string is kept as written.
- **Rating:** the shown rating is the average of the job ratings in `history.json`, or `manualRating` when no job is rated.
- **`taxID`:** the firm's tax ID (CUI), digits only, without `RO`. Two firms with the same `taxID` are the same firm.

### Issuer lesson (`data/issuer_lessons.json`)

`id`, `issuerKey`, `issuerName`, `kind`, `field`, `label`, `categoryKey`?, `createdAt`, `updatedAt`.

- **What it is:** an issuer prints the value `field` (a capture field key, `dueDate`) of a paper of `kind` (a capture kind, `utilityInvoice`) under `label`, as printed („Ultima zi de plată”). Learned from what the person saved, never from a model's answer; it holds only an issuer's words and layout.
- **`issuerKey`:** `cui:` and the issuer's CUI (digits only, without `RO`), or `name:` and its name in capitals, letters and digits only.
- **`label`:** one to four words, no digits and no `@`. A reader leaves out a lesson whose label isn't so.
- **`id`:** the lesson's own, the same for the same issuer, kind, field and label (a name-based UUID), so two devices that learn the same lesson have one record.
- **`createdAt`:** when it was learned, or last learned again. Of two lessons that give one label of one issuer's `kind` to two fields, a reader keeps the one learned last (of the same moment, the one whose `id` comes later). Adding an archive to a binder that has the lesson keeps the later of the two times, whichever copy stays; replacing everything takes the archive's.
- **`categoryKey`:** the category (a template key) of the section the paper it was learned from was filed in. Missing when not known (archives from before it, a paper filed in no section); a reader keeps such a lesson behind any lock the binder has.
- `manifest.counts.issuerLessons` is missing in archives from before it.

### Codes (`data/secrets.json`)

The asset's codes: the values of its `secret` fields and its secret rows under Date
importante, which `values` and `customFacts` never hold. Each entry is one code:

```json
[
  { "asset": "6f1c…", "field": "document.pin1", "value": "0000" },
  { "asset": "8a2d…", "fact": { "id": "1b7e…", "label": "Cod alarmă", "value": "", "isSensitive": true, "isSecret": true }, "value": "0000" }
]
```

- **`asset`:** the asset's `id`.
- **`field`** or **`fact`**, exactly one: a `secret` field's key, or the whole secret row
  but its value (`fact.value` is empty), with its `id`, so the row comes back where it was.
- **`value`** or **`sealed`**, exactly one:
  - `value`, the code itself. Only inside a password-protected archive, which encrypts it
    with everything else. A writer never writes it to an archive without a password, and a
    reader takes it only from a password-protected one.
  - `sealed`, the code as the device keeps it (`sealed:v1:…`). Only in a copy the device
    keeps of itself before „Înlocuiește tot” or an account change, which is brought back
    only on the person's own devices and never sent elsewhere. It opens with the person's
    keys, as on the device.
- **Writers:** a password-protected archive carries every code, as `value`; a code the
  writer can't open (sealed on another device whose key hasn't reached this one) goes as
  `sealed`. An archive without a password carries none, and the device says so before it
  is made. The device asks for Face ID or the passcode before an archive carries codes,
  whether or not a lock is on.
- **Readers:** a reader seals each `value` with its own key on the way in, and keeps a
  `sealed` code as it is. It leaves out, and counts, an entry it can't read, a `sealed`
  code none of its keys opens, an entry for an asset or a `secret` field that isn't there,
  and a `value` in an archive without a password; the device's own code for that field or
  row stays. The person is told how many codes didn't come back.
- **Which code stays** follows the record ([Import modes](#import-modes)): where the
  archive's copy of the asset is written, each code the archive carries takes the place of
  the device's for the same field or row. An archive never clears a code: a field or row
  the archive carries no code for keeps the device's own, in both modes.
- **A code the device can't open any more.** Adding (`merge`), where the device's copy of
  the asset stays, its codes stay too, with one exception: a field or row whose code the
  device keeps sealed and none of its keys opens (its key is gone), when the archive
  carries a code for it.
  - The two copies have the same `updatedAt` (to the second): the archive's code takes its
    place. It is the same version of the record, so nothing newer is lost.
  - The device's copy is newer: its code stays (another device may still open it, and its
    change would sync over the archive's code) and counts as one that didn't come back.
  - A field or row with no code on the device stays empty: it may have been cleared on
    purpose.
- `manifest.counts.secrets` is the number of entries, and missing when the archive holds
  none.

### Measurement (`data/measurements.json`)

`id`, `assetId`?, `kind`
(`electricity|gas|coldWater|hotWater|thermalEnergy|biomarker|bloodPressure|bodyWeight|diopters|odometer|engineHours|cycles|custom`),
`name`, `value`, `secondaryValue`?, `unit`, `recordedAt`, `unitPrice`?,
`isSelfRead`, `referenceMin`?, `referenceMax`?, `source`?, `notes`?,
`isExample`, `updatedAt`?, `startsCounter`?, `basis`?.

- **`unit`:** a unit key (see Units above), or `""` when the reading has none. Readings in the same unit form one series: a counter's readings are matched to its field and its metric deadlines by this key.
- **`startsCounter`:** `true` on the first reading of a new counter ("Contor nou": a replaced meter or dashboard, or one that went round past its last digit). Ordered by `recordedAt`, the readings in its unit on its asset from it on are the new counter's, and the ones before stay as the old counter's history: a rate or a distance is counted on each counter on its own, and a lower reading is only ever compared with its own counter's. Written only when `true`; missing (every archive written before it existed) is `false`, so those readings are one counter, as they were.
- **`basis`:** how the reading was taken: `read` (off the counter: by the person, by the distributor, a self-reading, a regularisation bill's index) or `estimated` (an index the provider estimated, or one the person said was). An estimate counts only until a later reading of the same counter is lower than it; it stays in the series' history. Written only when known; missing (every archive written before it existed, and a paper that doesn't say) is not said, and counts as a reading. Any other string is kept as written and read as not said.

### Attachment (`data/attachments.json`)

`id`, `title`?, `fileName`, `kind`
(`invoice|receipt|policy|contract|certificate|report|identity|warranty|manual|prescription|photo|other`),
`contentType`, `byteCount`, `sha256`?, `path`?, `pagePaths`, `thumbnailPath`?,
`extractedText`?, `documentDate`?, `isArchived`, `supersededById`?,
`createdAt`, `isExample`, `assetId`?, `obligationId`?, `historyEntryId`?,
`serviceItemId`?, `measurementId`?, `providerId`?, `validUntil`?, `framing`?,
`updatedAt`?.

- **Pages and thumbnails:** each is a HEIC or a JPEG picture, named by what it is (`.heic` or `.jpg`); a writer chooses HEIC where the phone can write it. A reader finds them by the paths in `pagePaths` and `thumbnailPath` and knows a picture by its bytes, never by its name: archives written before this rule may hold a JPEG page named `.heic`.
- **Fingerprint:** `sha256` is the hash of the original file, or of the page images joined in order when there is no original.
- **Replaced documents:** a replaced document is kept with `isArchived: true` and `supersededById` pointing to its replacement.
- **`validUntil`:** a calendar day, the last day the document itself is valid, as read when it was filed (a policy's end). Its deadline moving on later doesn't change it.
- **`framing`:** how the pages are shown; the page files stay as taken. `{ "version": 1, "pages": [ … ] }`, one entry per page in order (a page image, or a PDF's page), each optional: `crop`, the document's four corners in the photo (top-left, top-right, bottom-right, bottom-left) as fractions of its width and height from the top-left corner; `prefersWholePhoto`, the app's choice of the whole photo over the cut-out; `quarterTurns`, the app's guess of quarter turns clockwise (0–3) that put the page upright; and `choice`, what the person chose (`quarterTurns`, `showsWholePhoto`), which wins over both. A page is drawn cut out (with a perspective correction) when it has a `crop` and neither choice is the whole photo, then turned. A missing entry, or a missing `framing`, is the page as it is, whole and as taken. Keys a reader doesn't know are ignored.
- **`extractedText`:** what was read off the document, with any card number masked ("•••• 1111"); a reader masks any it finds the same way.

## Change times

Every record carries `updatedAt`, when it last changed: templates, assets,
obligations and providers always; history entries, line items, measurements
and attachments optionally. It moves when one of the record's own values or
links changes: its fields, the record it points to (`assetId`, `entryId`, …)
and the lists it keeps itself (a provider's `assetIds`, an entry's
`providerIds`). A record pointed at doesn't change when another record is
linked to it: an asset doesn't change when it gets a new history entry.
An attachment changes when one of its pages does.

A missing `updatedAt` (archives written before it was carried for history
entries, line items, measurements and attachments) is **unknown**: older
than any change, and the same for every reader. Writers leave it out for a
record whose change time they don't know.

## Import modes

Both modes write every record by one rule, whatever its type: a record whose
`id` (a template's `key`) isn't on the device is added; a record that is
there is replaced by the archive's copy only when the archive's `updatedAt` is
later. An unknown change time is older than any other; on a tie the device's
own copy stays. In both modes a timestamp later than the moment of import is
taken as now.

- **Replace:** removes everything, then writes the archive. It is all or nothing: a failure leaves the existing data untouched. A record on both sides takes the archive's codes and keeps the device's own wherever the archive carries none ([Codes](#codes-datasecretsjson)); the codes of a record the archive lacks go with it, and the device says how many before it replaces. Locks stay on.
- **Merge:** keeps local data and takes the archive's newer copies. A replaced attachment takes the archive's pages and files too.

Records deleted on one side aren't deleted on the other: an archive carries
no deletions, so a merge brings back a record the device deleted.

## Values from a newer version

A newer writer can write values an older reader doesn't know. A reader keeps
what it can't read, raw, and writes it back unchanged; it never writes back a
smaller value in its place. It drops such a value only when the person sets a
new one for the same thing.

- **Field values:** a value of an unknown `type` is kept under its key.
- **Recurrence:** an unknown `type`, legal `rule`, `unit`, `anchor` or `fallbackUnit` is kept as written; the obligation behaves as one-off until the person picks a rule the reader knows.
- **Template sections, blueprints, components and custom facts:** each entry is read on its own. An entry the reader can't read is kept in its place and written back; one it can read with the same `key` (an `id` for a custom fact) replaces it. A secret custom fact (`"isSecret": true`, or any sealed text) is left out of `customFacts` by writers and readers, read or not; the codes travel in `data/secrets.json`.
- **Fields:** an unknown `type`, `role`, `defaultValue`, `derivation` or `appliesWhen` is kept as written; the field reads as `text`, without the part it can't read.
- **Kinds** (`kind` of an obligation, a history entry, a measurement or an attachment), an obligation's `status`, and a custom template's `tint`, `heroStyle` and `pockets` are kept as written. An unknown status behaves as `active` (it still reminds).
- **Inside the objects a record carries** (an asset's `values` and `customFacts`, a template's `sections` with their fields and options, `blueprints` with their `reminders`, `reminderVariants`, `firstDue` and `facts`, `components` and `behavior`, an obligation's `recurrence` and `reminders`, an attachment's `framing`): a key the reader doesn't know, at any depth, and a value it reads as something else (an unknown `consequence` read as `legal`, a `firstDue` interval in an unknown `unit` read as `ask`) are kept as written while the person leaves that part as it is. An object whose `type` changes keeps nothing of the old one; an entry of a list is known by its `key` or `id`.

Keys a reader doesn't know at the top of a record (beside `id`, `title`, …) are ignored.

## Password-protected archives

An archive can be protected with a password. The file keeps the `.dosar`
extension and type; its bytes are the plain ZIP above, encrypted whole. All
integers are big-endian.

| Bytes | Contents |
| :--- | :--- |
| 8 | `DOSARENC` (ASCII), which tells it from a ZIP |
| 1 | Version: `1` |
| 1 | Key derivation: `1` = PBKDF2-HMAC-SHA256 |
| 4 | Iterations (the iOS writer uses 600 000, as it always has; readers accept 1 to 1 000 000) |
| 16 | Salt, random |
| 4 | Chunk size in bytes (the iOS writer uses 1 MiB; readers accept 1 byte to 16 MiB) |
| 8 | Nonce prefix, random |
| rest | The ZIP in chunks of the chunk size (the last may be shorter, and is the only one when the ZIP fits in one), each encrypted with AES-256-GCM and followed by its 16-byte tag |

The 32-byte key is PBKDF2-HMAC-SHA256 of the password (UTF-8, Unicode
normalization form C) with the salt and the iterations. Chunk `i` (from 0)
uses the 12-byte nonce `prefix ‖ i` (4 bytes) and authenticates, as
additional data, the whole 42-byte header followed by one byte: `1` for the
last chunk and `0` for the others. A reader that fails to open any chunk
stops. Chunks can be sealed as they are written (a chunk is known not to be
the last once a byte after it arrives) and opened where they are read, so
neither side needs the whole archive at once. The password is never stored in
the archive or on the device.

A reader tells its failures apart in this order, so a person hears what to do
(both apps alike; [`password-refusals.tsv`](../test-vectors/archive/password-refusals.tsv)
pins each case):

1. **Not protected after all:** the file is shorter than 8 bytes or doesn't start with `DOSARENC`.
2. **Incomplete:** it starts with `DOSARENC` but stops before the 42-byte header ends.
3. **Damaged:** a header value is out of range (version, key derivation, iterations, chunk size).
4. **Incomplete:** nothing of the archive inside is there (fewer body bytes than `min(4, chunk size)`).
5. **Wrong password**, checked before any tag, so a file cut short still tells it apart: the
   archive inside is a ZIP, which always starts with a local header, `50 4B 03 04`. The body's
   first `min(4, chunk size)` bytes, XORed with AES-256 of the counter block `prefix ‖ 00000000 ‖
   00000002` (the keystream AES-GCM encrypts chunk 0's first block with), must be those bytes.
   A wrong key passes by chance once in 2³². A change to those very bytes reads as a wrong password.
6. **Incomplete:** the last chunk present is shorter than its tag, or doesn't open as the last
   chunk. A file cut short and one changed at its very end read the same, and the advice is too:
   take the file again.
7. **Changed:** a chunk read later doesn't open (the password is known to be right and the file whole).

## Changes from version 2

- **Templates:** version 3 adds templates, providers, history entries and reminder profiles.
- **Field values:** asset fields are a typed `values` map, instead of fixed columns.
- **Completions:** completed events are history entries.
- **Contacts:** asset contacts are providers.
- **Data files:** `events.json` became `obligations.json`, `service_history.json` became `service_items.json` (linked to history entries), and `attachments_meta.json` became `attachments.json`.
