# Device Sync Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Pair two Mihon (R) installs once, then sync library, progress, categories, repos and ranking tabs both ways
over the same Wi-Fi with one tap, and offer to install the other device's extensions.

**Architecture:** A new `mihon.feature.sync` package. Devices find each other with Android NSD and talk over a TCP
socket, encrypted with a key agreed at pairing. Each side builds a normal backup (no settings) plus ranking tabs and
its extension list, sends it, and applies the other side's through the existing restore path in a worker, with a
sync mode that merges categories instead of replacing them. Ranking tabs and extensions are merged by new pure
functions.

**Tech Stack:** Kotlin, Jetpack Compose, Voyager screens, Metro DI, WorkManager, kotlinx.serialization (ProtoBuf,
JSON), `android.net.nsd.NsdManager`, `java.net` sockets, `javax.crypto` / `java.security` (EC P-256, AES-GCM,
HMAC-SHA256). JUnit 5 + Kotest assertions for tests. No new dependencies.

**Spec:** `docs/superpowers/specs/2026-12-13-device-sync-design.md`

## Global Constraints

- No new Gradle dependencies; don't touch `gradle/`.
- No Google Play Services.
- minSdk 26, targetSdk 36.
- Synced: library entries, categories, chapters, tracking, history, read entries, extension repos, ranking tabs.
  Not synced: app settings, source settings, private settings, downloads. Nothing is ever deleted by a sync.
- Pairing secrets and device ID are stored with `Preference.appStateKey(...)` so they never go into backups.
- UI text is hardcoded English, as in `mihon.feature.ranking`. The user-facing name is "Mihon (R)".
- Exact copy:
  - Unreachable: `"<name> isn't reachable. Check both devices are on the same Wi-Fi and have this screen open."`
  - Extension notification title: `"<n> extensions from <name> aren't installed here"`, body: comma-separated
    names, action `"Install all"`.
  - Private tip, appended only when the installer isn't PRIVATE and PRIVATE is selectable (`!isReleaseBuildType`):
    `"Android will ask you to confirm each one. To skip that, set the extension installer to Private in Settings → Advanced."`
  - Unavailable ones, in the expanded text: `"Not available from your repos: <names>"`.
- `./gradlew check` passes before each commit. One concern per commit; imperative titles; `CHANGELOG.md` entry in
  the last task.

## Review Focus

1. **The other device leaves the screen or Wi-Fi drops mid-transfer.** Expected: an error on both sides and
   nothing applied on either. Pinned in Task 5 (`sync aborts without result when stream ends early`).
2. **Wrong pairing code, or someone else on the network tampering.** Expected: pairing rejected, nothing stored.
   Pinned in Task 5 (`pairing fails when codes differ`) and Task 4 (`open rejects tampered frame`).
3. **One side forgot the pairing (reinstall, removed it).** Expected: "Pairing no longer valid — pair again", not a
   hang. Pinned in Task 5 (`sync fails with UnknownDevice when peer has no pairing`).
4. **A backup restore is already running when a sync arrives.** `BackupRestoreWorker` uses `KEEP`, so a second
   restore would silently do nothing. Expected: sync refuses to start with "A restore is in progress". Pinned in
   Task 6 (`ApplySyncWorker` checks `BackupRestoreWorker.isRunning`) and checked by hand in Task 8.
5. **Both devices have a custom tab with the same old ID but different names.** Expected: both tabs kept. Pinned in
   Task 1 (`clashing id with different name is added under new id`).

---

### Task 1: Ranking tabs: timestamps, unique IDs and merge

**Files:**
- Modify: `app/src/main/java/mihon/feature/ranking/RankingViewModel.kt`
- Create: `app/src/main/java/mihon/feature/ranking/RankingMerge.kt`
- Test: `app/src/test/java/mihon/feature/ranking/RankingMergeTest.kt`

**Interfaces:**
- Produces: `StoredRankingTab` gains `val modifiedAt: Long = 0`. `internal fun mergeRankingTabs(local:
  List<StoredRankingTab>, incoming: List<StoredRankingTab>, newId: () -> Long): List<StoredRankingTab>`.
  `internal fun encodeRankingTabs(tabs: List<StoredRankingTab>): String` next to `decodeRankingTabs`.

- [ ] **Step 1: Write the failing tests** in `RankingMergeTest`:
  - `tab only on one side is added`: local [standard], incoming [standard, T(5,"Isekai")] → result contains T 5.
  - `later modifiedAt order wins and other side's extra entries go at end`: local T(1,"Top",keys a,b,c,
    modifiedAt 10), incoming T(1,"Top",keys c,a,d, modifiedAt 20) → keys `[c, a, d, b]`.
  - `tie keeps local order`: same as above with both modifiedAt 10 → `[a, b, c, d]`.
  - `clashing id with different name is added under new id`: local T(1,"Top"), incoming T(1,"Isekai"),
    `newId = { 99 }` → result has T(1,"Top") and T(99,"Isekai").
  - `standard tab always matches`: local T(0,"Ranking"), incoming T(0,"Ranking renamed") → one tab with id 0.
  - `merged tab keeps the later modifiedAt`: result's `modifiedAt` = max of both.
  - `tabs only on local side are kept`.

- [ ] **Step 2: Run them to see them fail**

Run: `./gradlew :app:testDebugUnitTest --tests "mihon.feature.ranking.RankingMergeTest"`
Expected: compilation failure (`mergeRankingTabs` unresolved).

- [ ] **Step 3: Implement** `mergeRankingTabs` in `RankingMerge.kt`. Match rule: same id and (id ==
  `STANDARD_TAB_ID` or same name). The winner is the one with greater `modifiedAt`, with local winning ties. The
  merged tab is the winner's fields with `keys = winner.keys + loser.keys.filterNot in winner`.
  Unmatched incoming tabs are appended, getting `newId()` when their id is already used locally.
  Add `modifiedAt` to `StoredRankingTab`. `createTab` uses `Random.nextLong(1, Long.MAX_VALUE)` re-drawn while it
  collides. `saveTabs` sets `modifiedAt = System.currentTimeMillis()` on every tab whose stored value differs from
  the current one by id (all fields except `modifiedAt`). Extract `encodeRankingTabs` from `saveTabs`.

- [ ] **Step 4: Run the tests to see them pass** (same command). Expected: PASS. Then `./gradlew check`.

- [ ] **Step 5: Commit** `Give ranking tabs unique IDs and change times so they can merge`

### Task 2: Restore: merge categories in sync mode

**Files:**
- Modify: `domain/src/main/java/tachiyomi/domain/backup/model/RestoredManga.kt`
- Modify: `data/src/main/java/tachiyomi/data/backup/RestoreRepositoryImpl.kt`
- Modify: `app/src/main/java/eu/kanade/tachiyomi/data/backup/restore/restorers/MangaRestorer.kt`
- Modify: `app/src/main/java/eu/kanade/tachiyomi/data/backup/restore/restorers/CategoriesRestorer.kt`
- Modify: `app/src/main/java/eu/kanade/tachiyomi/data/backup/restore/BackupRestorer.kt`
- Test: `data/src/test/java/tachiyomi/data/backup/CategoryMergeTest.kt` (create `data/src/test` if missing, with the
  same JUnit 5 setup `domain/src/test` uses)

**Interfaces:**
- Produces: `RestoredManga.mergeCategories: Boolean = false`. `internal fun restoredCategoryIds(existing:
  List<Long>, incoming: List<Long>, merge: Boolean): List<Long>` in `RestoreRepositoryImpl.kt`.
  `CategoriesRestorer` gains a parameter `updateDisplaySetting: Boolean`. `BackupRestorer` passes `!isSync` to it and
  `mergeCategories = isSync` to `MangaRestorer`.

- [ ] **Step 1: Write the failing tests:** `merge keeps both` ([1,2],[2,3],true → [1,2,3]); `replace uses incoming`
  ([1,2],[3],false → [3]); `merge with empty incoming keeps existing` ([1],[],true → [1]).
- [ ] **Step 2: Run them to see them fail:** `./gradlew :data:testDebugUnitTest --tests "*CategoryMergeTest"`.
  Expected: unresolved reference.
- [ ] **Step 3: Implement.** `restore(entry)` reads the existing IDs with `mangaRepository`/category queries only
  when `entry.mergeCategories`. It calls `setMangaCategories` with `restoredCategoryIds(...)` when the result differs
  from the existing IDs. Today's behaviour (skip when incoming is empty) stays for normal restores.
- [ ] **Step 4: Run the tests to see them pass**, then `./gradlew check`.
- [ ] **Step 5: Commit** `Merge categories instead of replacing them when restoring a sync`

### Task 3: Extension list and missing-extension diff

**Files:**
- Create: `app/src/main/java/mihon/feature/sync/SyncedExtension.kt`
- Test: `app/src/test/java/mihon/feature/sync/ExtensionDiffTest.kt`

**Interfaces:**
- Produces:
  - `@Serializable data class SyncedExtension(@ProtoNumber(1) val pkgName: String, @ProtoNumber(2) val name:
    String, @ProtoNumber(3) val signatures: List<String>, @ProtoNumber(4) val storeIndexUrl: String?)`
  - `fun Extension.Installed.toSynced(): SyncedExtension`
  - `data class MissingExtensions(val installable: List<Extension.Available>, val unavailable: List<SyncedExtension>)`
  - `fun findMissingExtensions(remote: List<SyncedExtension>, installedPkgs: Set<String>, available:
    List<Extension.Available>): MissingExtensions`

- [ ] **Step 1: Write the failing tests:**
  - `installed packages are skipped`.
  - `picks listing whose store key is in remote signatures`.
  - `prefers same store url when several match`.
  - `wrong key goes to unavailable`.
  - `not listed goes to unavailable`.
- [ ] **Step 2: Run them to see them fail:** `./gradlew :app:testDebugUnitTest --tests "*ExtensionDiffTest"`.
- [ ] **Step 3: Implement.** Candidates are `available` with the same pkgName and `store.signingKey in
  remote.signatures`. Prefer `store.indexUrl == remote.storeIndexUrl`, then the highest versionCode.
- [ ] **Step 4: Run the tests to see them pass**, then `./gradlew check`.
- [ ] **Step 5: Commit** `Work out which extensions another device has that this one lacks`

### Task 4: Sync crypto

**Files:**
- Create: `app/src/main/java/mihon/feature/sync/SyncCrypto.kt`
- Test: `app/src/test/java/mihon/feature/sync/SyncCryptoTest.kt`

**Interfaces:**
- Produces (`object SyncCrypto`):
  - `fun newKeyPair(): KeyPair` (EC secp256r1)
  - `fun sharedSecret(own: PrivateKey, peerPublic: ByteArray): ByteArray` (ECDH, then HKDF-SHA256 with info
    `"mihon-sync-pair"`, 32 bytes)
  - `fun commitment(publicKey: ByteArray, nonce: ByteArray): ByteArray` (SHA-256)
  - `fun pairingCode(secret: ByteArray, pubA: ByteArray, pubB: ByteArray): String` (6 digits, zero-padded, from
    HMAC(secret, pubA‖pubB))
  - `fun sessionKey(pairingSecret: ByteArray, nonceA: ByteArray, nonceB: ByteArray): ByteArray` (HMAC-SHA256)
  - `class FrameCipher(key: ByteArray, isInitiator: Boolean)` with `fun seal(plain: ByteArray): ByteArray` and
    `fun open(sealed: ByteArray): ByteArray` (AES-256-GCM, 12-byte nonce = direction byte + 8-byte counter; `open`
    throws `GeneralSecurityException` on tamper or replay)

- [ ] **Step 1: Write the failing tests:**
  - `both sides derive same secret and code`.
  - `code is six digits`.
  - `seal then open round trips` (initiator seals, responder opens).
  - `open rejects tampered frame`.
  - `open rejects replayed frame`.
  - `own direction cannot be opened by self`.
- [ ] **Step 2: Run them to see them fail:** `./gradlew :app:testDebugUnitTest --tests "*SyncCryptoTest"`.
- [ ] **Step 3: Implement** with `KeyPairGenerator("EC")`, `KeyAgreement("ECDH")`, `Mac("HmacSHA256")` and
  `Cipher("AES/GCM/NoPadding")`. Write HKDF inline (extract + one expand block).
- [ ] **Step 4: Run the tests to see them pass**, then `./gradlew check`.
- [ ] **Step 5: Commit** `Add encryption for syncing with another device`

### Task 5: Pairing and sync protocol over streams

**Files:**
- Create: `app/src/main/java/mihon/feature/sync/SyncProtocol.kt`
- Create: `app/src/main/java/mihon/feature/sync/SyncBundle.kt`
- Test: `app/src/test/java/mihon/feature/sync/SyncProtocolTest.kt`

**Interfaces:**
- Consumes: `SyncCrypto` (Task 4), `SyncedExtension` (Task 3).
- Produces:
  - `@Serializable data class SyncBundle(@ProtoNumber(1) val deviceName: String, @ProtoNumber(2) val backup:
    ByteArray, @ProtoNumber(3) val rankingTabs: String, @ProtoNumber(4) val extensions: List<SyncedExtension>)`
  - `data class PairedDevice(val id: String, val name: String, val secret: ByteArray, val lastSyncedAt: Long?)`
    (`@Serializable` for JSON storage, secret as Base64)
  - `sealed class SyncFailure : Exception()` with `UnknownDevice`, `WrongCode`, `Interrupted`, `Rejected`
  - `class SyncProtocol(ownId: String, ownName: String)`:
    - `suspend fun pairAsInitiator(input: InputStream, output: OutputStream, readCode: suspend () -> String):
      PairedDevice` (sends commitment, receives B's public key, reveals key + nonce, computes the code, compares it
      with `readCode()`, sends a confirmation MAC; throws `WrongCode` on mismatch)
    - `suspend fun pairAsResponder(input: InputStream, output: OutputStream, showCode: (String) -> Unit):
      PairedDevice` (stores nothing itself; returns only after a valid confirmation)
    - `suspend fun syncAsInitiator(input, output, pairing: (String) -> PairedDevice?, ownBundle: SyncBundle):
      SyncBundle`
    - `suspend fun syncAsResponder(input, output, pairing: (String) -> PairedDevice?, ownBundle: SyncBundle):
      SyncBundle`
  - Framing: 4-byte big-endian length + payload, max 256 MiB. Messages are ProtoBuf-encoded. After the hello
    exchange (`deviceId`, 32-byte nonce), all frames go through `FrameCipher`. Each side sends its bundle, then
    sends `Done` after receiving the peer's. A side returns the peer bundle only after receiving `Done`. This means
    neither applies anything unless both got everything.

- [ ] **Step 1: Write the failing tests**, running both sides over `PipedInputStream`/`PipedOutputStream` pairs in
  coroutines:
  - `pairing succeeds when codes match` (both return a `PairedDevice` with equal `secret`).
  - `pairing fails when codes differ` (initiator throws `WrongCode`, responder throws `Rejected`).
  - `sync exchanges bundles both ways`.
  - `sync fails with UnknownDevice when peer has no pairing`.
  - `sync aborts without result when stream ends early` (responder closes after the hello → initiator throws
    `Interrupted`).
  - `oversized frame is rejected`.
- [ ] **Step 2: Run them to see them fail:** `./gradlew :app:testDebugUnitTest --tests "*SyncProtocolTest"`.
- [ ] **Step 3: Implement.** Use blocking I/O inside `withContext(Dispatchers.IO)`. Map `EOFException`/
  `SocketException` to `Interrupted` and `GeneralSecurityException` to `Rejected`.
- [ ] **Step 4: Run the tests to see them pass**, then `./gradlew check`.
- [ ] **Step 5: Commit** `Add the protocol for pairing and syncing two devices`

### Task 6: Building and applying a sync

**Files:**
- Create: `app/src/main/java/mihon/feature/sync/SyncPreferences.kt`
- Create: `app/src/main/java/mihon/feature/sync/SyncBundleBuilder.kt`
- Create: `app/src/main/java/mihon/feature/sync/ApplySyncWorker.kt`
- Create: `app/src/main/java/mihon/feature/sync/InstallSyncedExtensionsWorker.kt`
- Modify: `app/src/main/java/eu/kanade/tachiyomi/data/notification/Notifications.kt` (IDs `ID_SYNC_EXTENSIONS =
  -505`, `ID_SYNC_ERROR = -506`, channel `CHANNEL_BACKUP_RESTORE_COMPLETE`)
- Modify: `app/src/main/java/eu/kanade/tachiyomi/data/notification/NotificationReceiver.kt` (action
  `INSTALL_SYNCED_EXTENSIONS`, extra: package names)
- Modify: `app/src/main/java/eu/kanade/tachiyomi/data/backup/restore/BackupRestoreWorker.kt` (make `TAG` reachable
  for the running check only if needed)

**Interfaces:**
- Consumes: Tasks 1–5.
- Produces:
  - `SyncPreferences` (`@Inject @SingleIn(AppScope::class)`, `PreferenceStore`): `deviceId: Preference<String>`
    (random UUID on first read), `deviceName: Preference<String>` (default `Build.MODEL`), `pairedDevices:
    Preference<String>` (JSON list of `PairedDevice`); all keys `Preference.appStateKey("sync_…")`. Helper `fun
    paired(): List<PairedDevice>` and `fun savePaired(device: PairedDevice)`.
  - `SyncBundleBuilder.build(): SyncBundle`. It calls `BackupCreator.Factory.create(false).backup(fileUri, options)`
    into `cacheDir/sync_out.tachibk` with `BackupOptions(appSettings = false, sourceSettings = false,
    privateSettings = false)` (library, categories, chapters, tracking, history, read entries, extension repos on),
    then reads the bytes. `rankingTabs` is `encodeRankingTabs(decodeRankingTabs(...))`, so the legacy list is
    included. `extensions` comes from `extensionManager.getLoadedExtensions() + getNotLoadedExtensions()`.
  - `ApplySyncWorker.start(context, bundleFile: File)`. It writes the received bundle to `cacheDir/sync_in.bin`, and
    the worker:
    1. returns failure with notification "A restore is in progress" if `BackupRestoreWorker.isRunning`;
    2. writes `bundle.backup` to `cacheDir/sync_in.tachibk` and runs `backupRestorerFactory.create(notifier, isSync =
       true).restore(Uri.fromFile(..), RestoreOptions(appSettings = false, sourceSettings = false))`;
    3. merges ranking: `libraryPreferences.rankingTabs.set(encodeRankingTabs(mergeRankingTabs(local,
       decodeRankingTabs(bundle.rankingTabs, ""), randomId)))`;
    4. `extensionManager.findAvailableExtensions()`, then `findMissingExtensions(...)`; if anything is missing,
       posts the notification with the exact copy from Global Constraints and an "Install all" action carrying the
       installable package names;
    5. deletes both cache files.
  - `InstallSyncedExtensionsWorker.start(context, pkgNames: List<String>)`. It installs each listing (looked up
    again with `findMissingExtensions`) one at a time with `extensionManager.installExtension(it).first { it.isCompleted() }`.

- [ ] **Step 1: Write the failing test** `app/src/test/java/mihon/feature/sync/SyncBundleTest.kt`: `bundle survives
  protobuf round trip` (encode/decode a `SyncBundle` with a backup byte array, a ranking JSON and two extensions).
  The workers need Android, so they're verified on device in Task 8.
- [ ] **Step 2: Run it to see it fail**, then implement, then run it to see it pass.
- [ ] **Step 3: `./gradlew check`.**
- [ ] **Step 4: Commit** `Apply a received sync and offer to install missing extensions`

### Task 7: Finding devices and connecting

**Files:**
- Create: `app/src/main/java/mihon/feature/sync/DeviceDiscovery.kt`
- Create: `app/src/main/java/mihon/feature/sync/SyncConnection.kt`

**Interfaces:**
- Consumes: `SyncProtocol`, `SyncPreferences`, `SyncBundleBuilder`, `ApplySyncWorker`.
- Produces:
  - `DeviceDiscovery(context)`:
    - `fun advertise(deviceId: String, port: Int): AutoCloseable`. Service type `_mihonrsync._tcp`; the service
      name is the deviceId; the TXT record `name=<deviceName>`.
    - `fun discover(): Flow<List<FoundDevice>>`, where `data class FoundDevice(val id: String, val name: String,
      val host: InetAddress, val port: Int)`. It excludes its own ID. On API 34+ it resolves with
      `registerServiceInfoCallback`; below that, with `resolveService`, one at a time.
  - `SyncConnection(scope)`:
    - `fun startServer(onPairRequest: suspend (showCode) -> PairedDevice?, onSyncRequest: suspend () -> Unit):
      Int`. It binds `ServerSocket(0)` and returns the port. It handles one connection at a time, where the first
      frame says pair or sync.
    - `suspend fun pair(device: FoundDevice, readCode: suspend () -> String): PairedDevice`
    - `suspend fun sync(device: FoundDevice): SyncResult`, where `data class SyncResult(val peerName: String)`.
      Connect timeout 5 s, read timeout 60 s. A connect failure maps to `SyncFailure.Interrupted`.
  - On success, both sides call `ApplySyncWorker.start` and update `lastSyncedAt`.

- [ ] **Step 1: Implement.** These wrap Android networking that the JVM tests can't fake usefully; the protocol
  logic is already covered in Task 5.
- [ ] **Step 2: `./gradlew check`.**
- [ ] **Step 3: Commit** `Find other devices on the network and connect to them`

### Task 8: Sync screen, More entry, changelog, device check

**Files:**
- Create: `app/src/main/java/mihon/feature/sync/DeviceSyncScreen.kt` (Voyager `Screen`)
- Create: `app/src/main/java/mihon/feature/sync/DeviceSyncScreenModel.kt`
- Modify: `app/src/main/java/eu/kanade/presentation/more/MoreScreen.kt`,
  `app/src/main/java/eu/kanade/tachiyomi/ui/more/MoreTab.kt` (entry "Sync with another device" below "Backup and
  restore", `onClickDeviceSync`)
- Modify: `CHANGELOG.md`

**Interfaces:**
- Consumes: Task 7.
- Produces: the screen from the spec. "This device" shows the name and a "Visible to other devices" switch, on
  while the screen is open, which runs the server and advertising. "Paired devices" shows the name, "Last synced
  <relative time>" or "Never synced", **Sync now**, and a remove action with a confirm dialog; a device not
  currently discovered shows "Not found on this network". "Pair a new device" lists discovered unpaired devices.
  Tapping one opens a dialog with a 6-digit field, while the other device shows a dialog with the code. Errors map
  to: `Interrupted` → the unreachable copy; `WrongCode` → "Wrong code. Try again."; `UnknownDevice` → "Pairing no
  longer valid — remove it and pair again."; `Rejected` → "Connection rejected." Progress shows "Syncing with
  <name>…". The success snackbar: "Synced with <name>".

- [ ] **Step 1: Implement** the screen model (state: `ownName`, `visible`, `paired: List<PairedRow>`, `found:
  List<FoundDevice>`, `dialog`, `busy`) and the screen, following `SettingsBackupScreen`'s style.
- [ ] **Step 2: `./gradlew check`.**
- [ ] **Step 3: Add a CHANGELOG entry** under Unreleased → Added: "Sync your library, reading progress, categories,
  repos and rankings with another device on the same Wi-Fi, and install the other device's extensions in one tap".
- [ ] **Step 4: Device check** (two devices/emulators on one network, nightly build). Run each, recording what you
  saw:
  1. Pair, using the wrong code first.
  2. Sync from each side.
  3. An entry in different categories on each device ends up in both.
  4. A ranking tab edited on both ends up merged.
  5. Close the screen on one side mid-sync.
  6. Remove the pairing on one side, then sync.
  7. Start a backup restore, then sync.
  8. Install all, with the Private and the default installer.
  9. An extension installed from an APK shows as unavailable.
- [ ] **Step 5: Commit** `Add a screen to pair and sync with another device`
