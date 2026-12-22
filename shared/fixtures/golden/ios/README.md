# iOS golden archives

Made by the iOS app's writer from a placeholder household; see [../README.md](../README.md) for what they hold and how they are refreshed.

- `household.dosar`: no password.
- `household-password.dosar`: the same archive, protected with the placeholder password `parola-de-test-dosar`, with the codes (`data/secrets.json`), which only a backup with a password carries.
- `expected/`: what both hold, unpacked (the plain one's manifest and data files as written, `vault.json` with every other file's SHA-256), and `data/secrets.json`, the codes the protected one carries (placeholders, `0000`). The protected one's manifest is the plain one's with `counts.secrets` and that file's checksum.

Don't edit any of them by hand: `GoldenArchiveTests` writes them and fails when they are out of date.
