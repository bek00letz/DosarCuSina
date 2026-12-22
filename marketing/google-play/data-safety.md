# Google Play: Data safety

Play Console › App content › Data safety. The answers for the Android app, and why. They must match what the app does and the privacy page ([site/confidentialitate/](../../site/confidentialitate/index.html), [site/en/privacy/](../../site/en/privacy/index.html)).

## What the app does with data

- No account, no sign-in, no analytics, no crash reporting, no ads, no server of ours. The build fails on any dependency on Google Play services, Firebase or ML Kit.
- The binder (sections, deadlines, documents, pictures) is kept on the phone only. Android's own cloud backup is off; a backup is a `.dosar` file the person makes and keeps where they choose.
- Documents are read on the phone (the text reader runs in the app, offline).
- **The one way anything leaves the phone:** a person who adds their own key for an AI provider (Google Gemini, OpenAI, Anthropic Claude or a compatible service they name) in Setări › Citire cu AI can have a page read by that provider. The page goes from the phone straight to the provider, under the person's own account and key; the app asks before each send unless the person turns on reading automatically, and always asks for an identity document. We receive nothing. The key stays in the phone's Keystore.

## How Play counts it

Play's definitions are wider than Apple's. Play says „Collect” means „transmitting data from your app off a user's device”, whether it goes to the developer or to a third party. So a page sent to the person's AI provider is, by Play's words, collected, even though we never see it. Sharing is narrower: a transfer „based on a specific user-initiated action, where the user reasonably expects the data to be shared” is not sharing. Source: [Play Console Help, Data safety](https://support.google.com/googleplay/android-developer/answer/10787469?hl=en).

## The answers

The owner's choice (December 2026), by Play's words:

| Question | Answer |
| :--- | :--- |
| Does your app collect or share any of the required user data types? | Yes |
| Is all of the user data collected by your app encrypted in transit? | Yes (HTTPS to the provider: the Android app connects to an AI service only over https, one on the home network included) |
| Do you provide a way for users to request that their data is deleted? | No: we hold none; what is on the phone goes when the person deletes it or the app |
| Data types | **Photos and videos › Photos** and **Files and docs**: collected, not shared |
| Is this data processed ephemerally? | No (we can't speak for the provider) |
| Is collection required or optional? | Optional: users can choose whether it's collected |
| Why is it collected? | App functionality |

The listing then shows „Datele nu sunt partajate” and, under collected, „Fotografii, Fișiere și documente (opțional)”. The privacy page and the listing already say plainly where a page goes and that the app works the same without a key.

**Not chosen:** „No data collected, no data shared”, as on the App Store, with the AI key explained in the privacy page. It is shorter, but it reads Play's definition of collection more narrowly than Play writes it, and a listing that says less than the privacy page would not match it.
