# Obtainium setup prep (not submitted)

[Obtainium](https://github.com/ImranR98/Obtainium) lets users install and
update Android apps directly from their release pages (e.g. GitHub
Releases) without an app store. This file prepares the configuration so
users can add IDM in Obtainium once releases are published. Nothing has
been submitted anywhere; Obtainium needs no submission — users add the
source themselves.

## What the user does in Obtainium

1. Open Obtainium → **Add App**.
2. Paste the app source URL:
   `https://github.com/asmitsr/idm`
3. Obtainium detects the latest release and its APK asset automatically.
4. Tap **Add**, then install/update from Obtainium like any other app.

## Release-side requirements (checklist before announcing)

- [ ] Each release publishes a signed APK as a release asset (same signing
      key every time, so updates install over the previous version).
- [ ] Release tag/version increases monotonically (e.g. `v1.2.3`) so
      Obtainium can tell a newer release from an older one.
- [ ] If a release contains several APKs, name them clearly (architecture /
      variant) — or set an APK filter regex in the config below so users
      get the right one.
- [ ] Release notes describe real changes only.

## Optional pre-made config (for sharing)

Obtainium can import an app config JSON. Verify the TODO field note below before sharing.

```json
{
  "id": "ai.antigem",
  "url": "https://github.com/asmitsr/idm",
  "author": "asmitsr",
  "name": "IDM",
  "preferredApkIndex": 0,
  "additionalSettings": "{\"trackOnly\":false}"
}
```

Field notes:

- `id` is the app's real applicationId (`ai.antigem`), so Obtainium can
  match the installed app for updates. TODO: confirm it against the shipped
  APK before sharing this config.
- `apkFilterRegEx` is only needed when a release ships multiple APK assets;
  add it to `additionalSettings` if a release ever ships more than one APK.
- `trackOnly: false` means Obtainium installs/updates, not just notifies.

## Honest notes for users

- Installing from Obtainium bypasses app-store review; users should only
  add sources they trust and verify the repository is the project's real one.
- Updates come from the release page, so a release with no APK asset means
  no update is offered until one is attached.
