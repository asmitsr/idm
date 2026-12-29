# Listing images — placeholders only, nothing faked

No icon or screenshot image files are included in this staging tree, on
purpose: store images must be the real shipped icon and real device
screenshots, never mock-ups. The empty directories below mark where they go
(`.gitkeep` files are placeholders — delete them when real images land).

## Where files go (F-Droid Fastlane layout)

- `metadata/android/en-US/images/icon.png` — 512×512 PNG, the real app icon
- `metadata/android/en-US/images/phoneScreenshots/1.png`, `2.png`, … —
  real phone screenshots (PNG/JPG), numbered in display order
- `metadata/android/bn-BD/images/icon.png` and
  `metadata/android/bn-BD/images/phoneScreenshots/…` — same, with the app
  UI in Bangla if available; otherwise F-Droid falls back to en-US images
- Optional: `images/featureGraphic.png` (1024×500) — needed for Google
  Play, shown by F-Droid if present

## Screenshot checklist (real device, sample accounts only)

- [ ] Hub account list with categories/dashboard
- [ ] One account open in its isolated session (no real personal data
      visible — use throwaway/sample accounts, blur nothing after the fact)
- [ ] Compare view with 2 accounts
- [ ] LAN sync screen showing the QR + one-time code (code from a throwaway
      share that has already expired)
- [ ] Help screen (English and Bangla)
- [ ] Same set in Bangla UI for bn-BD, if the UI language can be switched

Rules: no staged/edited screenshots, no provider logos added in editing,
no personal names, emails or real conversations visible in any shot.
