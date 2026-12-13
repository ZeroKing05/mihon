# Device sync over the same Wi-Fi

## Intent

The user reads Mihon (R) on a phone and a tablet. Today, moving data between them means creating a backup, sending
the file, restoring it, then re-adding extension repos and installing every extension by hand. They want the two
devices to keep each other up to date with a tap, and the receiving device to offer installing every extension the
other one has.

The phone usually runs on mobile data and the tablet on Wi-Fi; the user will join the phone to the same Wi-Fi when
they want to sync. The tablet doesn't support Wi-Fi Direct.

## Goals

- Pair two Mihon (R) installs once; afterwards, **Sync now** with a paired device on the same network.
- Sync in both directions: each device ends up with the union of both libraries, categories, reading progress,
  history, tracking, extension repos and ranking tabs.
- After a sync, if the other device has extensions this one lacks, post a notification listing them with an
  **Install all** action. Extensions are those installed on the other device, not only the ones the library uses.

## Non-goals

- Syncing over mobile data, the internet, a cloud folder or a server.
- Wi-Fi Direct, Bluetooth.
- Background or automatic sync. Sync happens when the user taps **Sync now**.
- Syncing app settings, source settings, private settings or downloaded chapters.
- Removing anything: an entry, extension, category, category membership or ranking entry removed on one device
  isn't removed on the other.
- More than two devices in one sync (pairing with several devices one at a time is fine).

## Anti-goals

- Data loss: a sync must never drop a library entry, a read chapter or a ranking tab that either side had.
- Anyone else on the same network being able to read or push data. Only paired devices can sync.
- Silently overwriting one device's settings with the other's.

## Constraints

- No Google Play Services (the app is FOSS and builds without them).
- The app must be open on both devices during a sync; Android won't keep a server alive in the background for this.
- Installing an extension goes through the user's chosen extension installer. With the default installer Android
  asks the user to confirm each one; with **Private** it doesn't.
- Follow `AGENTS.md` (present on `main`; the `ranking` branch predates it): no `gradle/` changes unless needed and
  agreed, `./gradlew check` passes, changelog entry.
- The user installs the **nightly** build (`assembleNightly` in `build-ranking.yml`), where the **Private** extension
  installer is selectable. On release builds it's hidden, so the Private tip is shown only when that option is
  available.

## Approaches considered

1. **Direct over the same Wi-Fi network** (chosen). No account, no server, no extra app. Needs both devices on one
   network with the app open. The user picked this and will join the phone to Wi-Fi when syncing.
2. **Shared folder moved by another app** (Syncthing or a Google Drive folder-sync app). Works from anywhere and in
   the background, but needs a second app on both devices. The user didn't want that.
3. **Own sync server.** Fully automatic, but someone has to host, secure and maintain a server. Rejected.

Wi-Fi Direct was considered as a variant of 1 for when the phone is on mobile data; the tablet doesn't support it.

## Design

### What the user sees

**More → Sync with another device** opens a screen with:

- **This device**: a toggle **Visible to other devices** (on while this screen is open) and the device name.
- **Paired devices**: each with name, last synced time, a **Sync now** button and a remove option. Shows
  "Not found on this network" when the device isn't visible.
- **Pair a new device**: lists Mihon (R) devices visible on this network.

Pairing (decided by agent, no camera needed): on device A the user taps device B in the list. Device B shows a
6-digit code; the user types it on A. Both now remember each other. This avoids a QR-code scanning library and
camera permission.

Sync: tap **Sync now** on either device. Both show progress, then "Synced with Tablet · 12 new entries,
340 chapters updated". If the other device can't be reached: "Tablet isn't reachable. Check both devices are on the
same Wi-Fi and have this screen open."

Extensions: after a sync, if the other device had extensions this one lacks, a notification:

> **3 extensions from Phone aren't installed here**
> MangaDex, Comick, Asura Scans · **Install all**

Tapping **Install all** installs those available from this device's repos (repos have just been synced). Ones not
in any repo are listed in the notification's expanded text as "not available from your repos". When the extension
installer isn't **Private**, the notification body adds: "Android will ask you to confirm each one. To skip that,
set the extension installer to Private in Settings → Advanced."

### How it works

- **Discovery**: Android Network Service Discovery (NSD, built in) advertises a `_rihonsync._tcp` service while the
  sync screen is open. The service name carries a random device ID, not personal data.
- **Transport**: a small TCP server on the advertising device; the other connects. Plain sockets or a minimal HTTP
  server — builder's call, preferring no new dependency.
- **Pairing**: the code is used to derive a shared secret (e.g. a key-agreement checked with the code). Each device
  stores the paired device's ID, name and secret. All sync traffic is authenticated and encrypted with the secret
  (AES-GCM via `javax.crypto`). Exact protocol is the builder's call within these rules: an eavesdropper on the
  network can't read data, and an unpaired device can't sync.
- **Payload**: each device builds a backup in memory using the existing backup creator with: library entries,
  categories, chapters, tracking, history, read entries and extension repos on; app settings, source settings and
  private settings off. Plus two extra pieces:
  - the ranking tabs (they live in app settings, which are off), and
  - the list of installed extensions: name, package name, source IDs, and the repo URL each came from.
- **Merge**: each side applies the other's backup with the existing restore path (same merge rules as restoring a
  backup today: entries added, read state kept if read on either side, history and tracking merged). Restore
  currently reads from a file URI; it gets a way to restore from the in-memory backup instead.
  Restore currently *replaces* an existing entry's categories with the backup's (`RestoreRepositoryImpl` →
  `setMangaCategories`). For sync *(user's decision)*: combine them — an entry ends up in every category it's in on either device. Normal
  backup restores keep today's replace behaviour. Restore also writes the
  `categorizedDisplaySettings` preference in `CategoriesRestorer`; sync must not (no settings are synced).
- **Ranking tabs**: add a `modifiedAt` timestamp to each stored ranking tab, set on any change to that tab.
  Tab IDs today are "largest existing + 1", so separately created tabs on two devices can share an ID. *(Agent's
  call)* New tabs get a random positive Long ID. On merge, tabs match when ID **and** name are equal (the standard
  tab, ID 0, always matches). An incoming tab whose ID is taken by a differently named local tab is added under a new
  random ID. A tab only on one side is added. Deleted tabs are not propagated (see non-goals). Tabs stored without
  `modifiedAt` count as 0.
  Matched tabs *(user's decision)*: keep the order of the side with the later `modifiedAt`, then append, in the
  other side's order, the entries only the other side had. Nothing is dropped. On a tie, keep the local order.
  The user mostly adds entries in one tab, so conflicts should be rare.
- **Extensions**: compare the other device's extension list with installed ones by package name; post the
  notification for the missing ones. The list also carries each extension's signing-key hash. *(Agent's call)*
  **Install all** installs a missing extension only from a repo listing on this device whose signing key matches the
  other device's copy, preferring the same repo URL; anything else goes under "not available from your repos". This
  keeps the same signed extension on both devices so updates keep working. Installs are queued through the existing
  extension install flow.

## Left to the builder

- Wire protocol, framing and exact key derivation, within the security rules above.
- How the in-memory restore is plumbed into `BackupRestorer`.
- Screen layout details, following existing settings screens.
- Strings and notification channel.

## Verification

`./gradlew check`; unit tests for ranking-tab merge and extension diffing. On two devices or emulators on one
network: pair, sync both directions, wrong code rejected, sync with one side closed, Install all with both installer
types, entries with a missing source.
