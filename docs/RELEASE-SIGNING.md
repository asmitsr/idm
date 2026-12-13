# Release signing

Release APKs — and the debug APK published as the `latest-apk` direct
download, which is what the in-app updater installs — are signed with the
project owner's own keystore. No keystore, password or alias secret is stored
in this repository.

The debug build must use this same keystore: Android's default debug
keystore is generated fresh on every CI runner, so each build would have a
different signer and Android would refuse to install it over the previous
build ("package conflicts with an existing package"). The debug workflow
therefore restores the keystore from the same secrets and sets
`IDM_REQUIRE_CONSISTENT_SIGNING=1`, so a missing secret fails the build
instead of silently publishing a random-signed APK. Local debug builds
without the secrets still use the local debug keystore.

## One-time setup (owner only)

1. Create the keystore (keep the file and passwords backed up privately —
   losing them means no signed updates can ever be published again):

   ```bash
   keytool -genkeypair -v -keystore idm-release.jks -alias idm \
     -keyalg RSA -keysize 2048 -validity 10000
   ```

2. In the GitHub repository, open **Settings → Secrets and variables →
   Actions** and add these repository secrets yourself:

   | Secret | Value |
   |---|---|
   | `RELEASE_KEYSTORE_BASE64` | `base64 -w0 idm-release.jks` output |
   | `IDM_KEYSTORE_PASSWORD` | keystore password |
   | `IDM_KEY_ALIAS` | `idm` |
   | `IDM_KEY_PASSWORD` | key password |

3. The release workflow (`.github/workflows/release.yml`) already restores
   `app/release.jks` from `RELEASE_KEYSTORE_BASE64`. Its build step must also
   receive the other three secrets as environment variables — add this to the
   "Build Release APKs", "Build chroot Release APK" and "Build x86_64 Release
   APK" steps:

   ```yaml
   env:
     IDM_KEYSTORE_PASSWORD: ${{ secrets.IDM_KEYSTORE_PASSWORD }}
     IDM_KEY_ALIAS: ${{ secrets.IDM_KEY_ALIAS }}
     IDM_KEY_PASSWORD: ${{ secrets.IDM_KEY_PASSWORD }}
   ```

## Local release build

Put the same values in `keystore.properties` at the repo root (git-ignored,
never commit it):

```properties
storeFile=/path/to/idm-release.jks
storePassword=...
keyAlias=idm
keyPassword=...
```

Without these values a release build fails at signing on purpose. CI debug
builds also fail on purpose (see above); only local debug builds fall back
to the local debug keystore.

## Switching to the consistent signer (one time)

Builds signed before this setup each had a random debug signer, so the first
consistently-signed APK cannot install over them: uninstall the old app once,
install the new APK, and every later in-app update installs over the
previous one because the signer never changes again. Keep the keystore file
and its password backed up privately — losing them means no future build can
ever update the installed app.
