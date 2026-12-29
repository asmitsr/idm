# Privacy Policy — IDM

_Last updated: TODO (set the date when this file is first published)._

IDM is an Android AI workspace with an Accounts Hub. This policy describes
what the app itself does with your data. It does not cover the third-party
services you sign in to inside the app (see "Third-party services" below).

## What IDM stores, and where

- Account names, provider choices, categories, hub settings and your
  notebook/templates are stored **on your device only**.
- Each account's sign-in session (cookies and site data) is kept in that
  account's isolated WebView profile **on your device only**.
- The optional hub PIN is stored on your device as a salted hash, never in
  plain text.

## What IDM never collects

- **Your passwords.** You always sign in on the provider's own page. IDM
  never sees, asks for, stores or transmits your passwords.
- No analytics, no advertising identifiers, no tracking SDKs, no crash
  reporting that sends data anywhere. Bug reports are only created when you
  choose to open one, and contain only app/Android/device/WebView version
  details you can review before sending.

## Sync you control

Metadata sync (copy/paste JSON, WebDAV, or the one-time-code LAN share)
moves **account names, providers, categories and notebook only** — never
cookies, sessions or passwords. It happens only when you start it:

- Copy/paste: the text goes where you paste it.
- WebDAV: the metadata goes to the server **you** configure, with
  credentials you enter for that server.
- LAN share: your phone serves the metadata once, on your local Wi-Fi, to
  a request carrying the one-time code shown on screen, then stops.

After importing on another phone you sign in again on each account.

## Third-party services

When you use an account, that provider's website runs in the app's WebView
and the provider's own privacy policy, terms, rate limits and security
checks apply in full — exactly as in a browser. IDM does not bypass
provider limits or verification, and does not spoof your location,
timezone or identity.

## Deleting your data

Deleting an account in the hub removes its local profile data. Uninstalling
the app removes everything IDM stored on the device. Data you synced to
your own WebDAV server or pasted elsewhere is under your control there.

## Contact

Questions: open an issue at https://github.com/asmitsr/idm/issues
<!-- TODO: replace with a contact email if one should be public. -->
<!-- TODO before publishing: verify the "no analytics / no tracking SDKs"
     claim against the WHOLE app's dependency list, not just Accounts Hub,
     and add anything the rest of the app collects. -->
