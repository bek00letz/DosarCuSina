# The app's documents on atelierul.de

These files are the privacy policy and the help page that
[atelierul.de/apps/dosarcusina](https://atelierul.de/apps/dosarcusina/) shows. The site reads
them from this folder on `main` about once an hour (or right away, with "Trage acum" on the
project's screen in WordPress), so a change merged here reaches the site by itself.

| File | Page |
|---|---|
| `privacy.ro.md` | atelierul.de/apps/dosarcusina/confidentialitate/ |
| `privacy.en.md` | atelierul.de/en/apps/dosarcusina/privacy/ |
| `help.ro.md` | atelierul.de/apps/dosarcusina/ajutor/ |
| `help.en.md` | atelierul.de/en/apps/dosarcusina/help/ |

A terms page would be `terms.ro.md` and `terms.en.md`, once it's ticked as published on the site.

## Writing them

- **A policy is a fact about the app.** Change it in the same pull request as the behaviour it
  describes, and only then.
- On top, between the `---` lines: `title` (under 60 characters: the browser's tab and search
  results), `description` (50 to 160: what search engines and link previews show), and
  optionally `heading`, `lead` and `updated`. Nothing else.
- `updated` is the date the document's meaning last changed, as `2026-11-25`. A typo fixed
  doesn't change it.
- Below, Markdown as GitHub writes it. HTML works too, such as the
  `<div class="summary">` around "Pe scurt", or `<span class="path">` for a path in Settings.

If a file breaks one of these rules, the site keeps the version it has and the project's
screen in WordPress says which file and what to fix.

## One text for both phones

The policy and help cover the iPhone and the Android app. Where they differ, the text says so,
with **Pe iPhone** / **Pe Android**. A change in what either app does with data changes these
files in the same pull request.

## The addresses, and `site/`

The pages' addresses, and the form's, are kept in
[shared/public-pages.json](../../shared/public-pages.json), which both apps' links are checked
against. `site/` now only sends the earlier GitHub Pages addresses on to these pages; the earlier
pages are kept in [docs/legacy-site/](../legacy-site/) until the move has proven itself.
