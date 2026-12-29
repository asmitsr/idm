# fastlane metadata prep (not submitted)

Prepared store-listing text for IDM. Nothing here has been submitted to any
store, and no claim in these files goes beyond what the app actually does.

## Layout

- `metadata/android/en-US/title.txt` — app title (≤30 chars)
- `metadata/android/en-US/short_description.txt` — ≤80 chars (55)
- `metadata/android/en-US/full_description.txt` — ≤4000 chars (1347)
- `metadata/android/en-US/changelogs/default.txt` — fallback changelog text
  (rename to `<versionCode>.txt` for a specific release)
- `metadata/android/bn-BD/` — Bangla title/short/full description
  (short 62 chars, full 1308 chars) + `changelogs/default.txt`
- `metadata/android/<locale>/images/phoneScreenshots/` — empty placeholder
  dirs; see `IMAGES-TODO.md` (real icon/screenshots only, none faked)
- Categories: Internet, Productivity (declared in the fdroiddata draft
  `../metadata/ai.antigem.yml`, which also carries the build recipe TODOs)
- Privacy policy draft: `../PRIVACY.md` (repo root, so its GitHub URL can
  serve as the privacy URL once published; TODOs inside must be resolved)

## Still needed before any real submission (TODO, do not fake)

- [ ] App icon + real screenshots per `IMAGES-TODO.md`
- [ ] Feature graphic (1024×500) if targeting Google Play
- [ ] Publish `../PRIVACY.md` (resolve its TODOs first) and use its URL as
      the privacy policy URL
- [ ] Contact email, content-rating questionnaire answers (Play only)
- [ ] Confirm the listing name/branding and that every provider name used is
      nominative (describing compatibility), with no implied endorsement
- [ ] versionCode-named changelog for the release being submitted
      (copy `changelogs/default.txt` to `<versionCode>.txt`, both locales)
- [ ] Human review of the Bangla text by a native speaker before publishing

## Notes

- Descriptions state the honest limits (provider rules/limits apply, no
  bypass, no location/identity spoofing) on purpose — keep them in.
- If a feature is cut before release, remove it from both languages.
