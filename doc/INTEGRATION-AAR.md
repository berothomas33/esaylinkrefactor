# EMV SDK as one AAR: build, rebuild, and integrate with `momkn_card_acceptance`

> Branches: easylinkreplacement `transactionStepObsrever_rki_aar`, momkn_card_acceptance
> `feature/develop_rki_pilot_a8900_replacement` (2026-12-14). This replaces the server-APK setup in
> [Integration-Guide-MomknCardAcceptance.md](Integration-Guide-MomknCardAcceptance.md).

## Quick answers

| Question | Answer |
|---|---|
| Do we still need `maven-repo`? | **No.** Acceptance builds from the single AAR alone; this was verified by building with the Maven repo pointed at a folder that does not exist. `publishSdk` and the `maven-repo` entry in acceptance's `settings.gradle` are still there but unused; both can be removed later. |
| What do I ship? | One file: `emvenhance-sdk-<version>.aar`. |
| How do I rebuild after a fix? | `./gradlew bundleSdkAar`, then copy the AAR into `momkn_card_acceptance/app/libs/` (section 3). |
| What changes in acceptance? | One AAR in `app/libs`, a few Gradle lines, and `EmvOrchestration.init(this)` in `App` (section 4). Its `EmvTerminalClient` calls stay as they are. |

---

## 1. What changed: no server APK

**Before:** acceptance bundled a second app, the EMV server APK (`com.emvenhance.refactor.pax`), installed it silently, and talked to it over AIDL (Binder).

```
momkn_card_acceptance ──AIDL/Binder──▶ server APK (PAX SDK, EMV kernels)
```

**Now:** the same EMV code runs inside acceptance's own process, from one AAR.

```
momkn_card_acceptance
 └─ EmvTerminalClient.getInstance(ctx)        (same API as before)
     └─ InProcessTerminalClient               (installed by EmvOrchestration.init)
         └─ PaxTerminal → PAX SDK → EMV kernels (.so)
```

- **No AIDL hop:** `EmvTerminalClient.getInstance(context)` returns the in-process client, so there is no bind, no service and no second APK.
- **Same contract as the server:**
  - chip pauses at `ONLINE_AUTHORIZATION` until `completeTransaction(...)`
  - contactless and magstripe return straight away
  - `closesAtHost() == false`
- **Acceptance still owns the network:** the AAR never talks to a host. `:network` from easylinkreplacement is not included.

## 2. What the AAR contains

`./gradlew bundleSdkAar` merges these 13 library modules into one file:

| Group | Modules |
|---|---|
| Ours | `core`, `emv-sdk` (the client API, DTOs, the in-process client and the transaction screen), `vendor-pax` |
| PAX SDK | `emvbase`, `emvlib`, `emvlib:base`, `emvlib:dpas`, `emvservice`, `commonutils`, `poslib`, `bizlib` |
| Ours, PAX-only | `emvflow`, `bizentity` |

Inside the AAR:

| Entry | Content |
|---|---|
| `classes.jar` | `emv-sdk` classes |
| `libs/*.jar` | Every other module's classes, the PAX kernel jars (EMV, MC, VISA/WAVE, AE, JCB, DPAS, PURE, MIR, RuPay, QPBOC, EFT…), the GL*/BaseLink jars, and `sdk-r-shims.jar` |
| `jni/armeabi`, `jni/armeabi-v7a` | Kernel and device `.so` files (`libF_*`, `libJNI_*`, `libDCL`, `libDeviceConfig`…) |
| `res/`, `assets/` | Transaction screen layout, PAX strings and arrays, bizentity database assets |
| `AndroidManifest.xml` | `AidlTransactionActivity`, PAX hardware permissions (ICC, PICC, MAGCARD, PED, PRINTER), bluetooth and network-state permissions |
| `proguard.txt` | Keep rules for the host's R8 (PAX, GreenDAO, SQLCipher, JNI) |

**Not inside, on purpose:**

- **NeptuneLite API jar.** Acceptance already ships `neptuneLiteApi_V4_27_00_20260519.jar`, and the SDK is compiled against that exact version. Packaging a second copy would give duplicate classes.
- **Public Maven libraries.** A single `.aar` file has no POM, so it cannot pull in its dependencies (greendao, rxjava…). The host declares them itself (section 4, step 2). The list is generated next to the AAR.

### R shims (why `sdk-r-shims.jar` exists)

The host only generates one `R` class for the AAR, `com.emvenhance.sdk.R`. Three modules read their own `R`: `com.pax.bizlib.R$array`, `com.pax.bizentity.R$string` and `com.emvenhance.vendor.pax.R` (the PIN pad layout). The bundler finds them by scanning the bytecode and generates small `R` classes for those packages. Each field is read from the main `R` at runtime, so the IDs always match the ones the host app assigns.

---

## 3. Rebuilding the AAR after any edit or fix

All commands run from the **easylinkreplacement** root.

### 3.1 The normal loop

```bash
# 1. (optional but recommended) run the unit tests of what you touched
./gradlew :emv-sdk:testReleaseUnitTest

# 2. build the single AAR
./gradlew bundleSdkAar
#    -> build/sdk-aar/emvenhance-sdk-1.0.0.aar
#    -> build/sdk-aar/emvenhance-sdk-1.0.0-dependencies.gradle
#    Log ends with "Single SDK AAR: ... (9.7 MB)" and "R shims for: [com.emvenhance.vendor.pax, com.pax.bizlib, com.pax.bizentity]"

# 3. copy it into acceptance (overwrites the old one)
cp build/sdk-aar/emvenhance-sdk-1.0.0.aar ../momkn_card_acceptance/app/libs/

# 4. check whether the public-library list changed (only if you edited a build.gradle)
cat build/sdk-aar/emvenhance-sdk-1.0.0-dependencies.gradle

# 5. build acceptance
cd ../momkn_card_acceptance
sh gradlew :app:assembleRkiPilotDevDebug        # or the flavor you ship
sh gradlew :app:assembleRkiPilotDevRelease      # minified: catches missing keep rules
```

`bundleSdkAar` always rebuilds the release AAR of every module first, so you never need to run per-module tasks yourself. Gradle notices that the AAR's content changed even though its name stayed the same, so acceptance picks up the new one on the next build.

### 3.2 Bumping the version (for a real release)

```bash
./gradlew bundleSdkAar -PsdkVersion=1.0.1
cp build/sdk-aar/emvenhance-sdk-1.0.1.aar ../momkn_card_acceptance/app/libs/
```

The file name changes, so update the **three** places in acceptance that name it:

| File | Line |
|---|---|
| `app/build.gradle` | `implementation files('libs/emvenhance-sdk-1.0.1.aar')` |
| `pax/build.gradle` | `compileOnly files('../app/libs/emvenhance-sdk-1.0.1.aar')` |
| `sdk/build.gradle` | `compileOnly files('../app/libs/emvenhance-sdk-1.0.1.aar')` |

Then remove the old `emvenhance-sdk-1.0.0.aar` from `app/libs`. With both files present, both get packaged and the build fails with duplicate classes.

To change the default version permanently, edit `sdkVersion` in easylinkreplacement's root `build.gradle`.

### 3.3 What decides what goes in

| You want to… | Edit |
|---|---|
| Add or remove a module in the AAR | `sdkPublishModules` in the root `build.gradle` |
| Change which vendor the AAR carries | `:emv-sdk` has a `vendor` flavor (pax / ingenico / fake); the AAR is the variant named by `sdkReleaseVariant` in the root `build.gradle` (`paxRelease`) |
| Change how the merge works | `gradle/bundle-sdk-aar.gradle` |
| Add a keep rule for the host's R8 | `emv-sdk/consumer-rules.pro`. All modules' `proguard.txt` files are concatenated anyway. |
| Add a public library dependency | That module's `build.gradle`. It appears in `-dependencies.gradle` on the next bundle; add it to acceptance too. |
| Add a PAX jar or `.so` | Put it in the module's `libs/` or `jniLibs/`, as before. It is packaged automatically. |

The bundler **fails the build** instead of guessing when:
- two modules ship the same path with different bytes (`Conflicting file …`)
- a non-main module declares `<application>` components. Extend the manifest merge first.

### 3.4 Things to remember when editing

- **NeptuneLite** is `compileOnly`. Code must use only APIs from `neptuneLiteApi_V4_27_00_20260519.jar`, because that is the jar on the device at runtime. If acceptance upgrades NeptuneLite, swap the jar in `vendor-pax/libs/sdk/poslib/libs/` and the `compileOnly` lines too.
- **No `:network`** in any module that goes into the AAR. The host owns networking.
- **`BaseApplication.getAppContext()`** works because `EmvOrchestration.init` calls `VendorApplication.attach(app)`, which in `vendor-pax` calls `BaseApplication.installHostApplication(app)`. Don't add code that assumes the `Application` subclasses `BaseApplication`, and keep `emv-sdk` free of `com.pax` imports: it reaches the vendor only through `com.emvenhance.vendor.TerminalFactory` / `VendorApplication`.

---

## 4. Integrating with `momkn_card_acceptance`

This is the full list; all of it is already done on `feature/develop_rki_pilot_a8900_replacement` (commit `f26e74a2`). Use it to review or to redo the integration on another branch.

### Step 1: add the AAR

Copy `emvenhance-sdk-<version>.aar` to `app/libs/`. Keep these existing files; the AAR relies on them:

- `app/libs/neptuneLiteApi_V4_27_00_20260519.jar` (NeptuneLite at runtime)
- `app/libs/GLPage_V1.03.00_20181030.jar`

### Step 2: `app/build.gradle`

```groovy
dependencies {
    // In-process EMV terminal (emv-sdk + core + the PAX vendor).
    implementation files('libs/emvenhance-sdk-1.0.0.aar')
    // Public libraries the AAR needs (a local .aar carries no POM).
    // Source of truth: build/sdk-aar/emvenhance-sdk-<version>-dependencies.gradle
    implementation 'androidx.annotation:annotation:1.7.1'
    implementation 'androidx.multidex:multidex:2.0.1'
    implementation 'androidx.sqlite:sqlite:2.2.0'
    implementation 'com.alibaba:fastjson:1.1.72.android'
    implementation 'com.trello.rxlifecycle4:rxlifecycle-android-lifecycle:4.0.2'
    implementation 'io.reactivex.rxjava3:rxjava:3.1.8'
    implementation 'net.zetetic:android-database-sqlcipher:4.5.4'
    implementation 'org.greenrobot:greendao:3.3.0'
    // appcompat 1.6.1 and rxandroid 3.0.2 were already declared by acceptance.
}
```

Also required, and already set in acceptance:
- `ndk { abiFilters "armeabi-v7a" }`. The AAR also carries one `arm64-v8a`/`x86` library (`libmetaprotect`). Without the filter, a 64-bit device would pick the arm64 folder and skip every 32-bit PAX library.
- `minSdk 21` or higher.

Remove the old dependency: `files('libs/sdk_aidl_debug_sign.aar')`, or the Maven coordinates `com.emvenhance:emv-orchestration` / `com.emvenhance:sdk-aidl`.

### Step 3: `pax/build.gradle` and `sdk/build.gradle`

These modules only compile against the SDK's API classes, and the app supplies them at runtime:

```groovy
compileOnly files('../app/libs/emvenhance-sdk-1.0.0.aar')
```

This replaces `compileOnly files('libs/sdk_aidl_debug_sign.aar')`.

### Step 4: initialise once in `App.onCreate()`

```java
import com.emvenhance.sdk.EmvOrchestration;

public class App extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        // Must run before the first EmvTerminalClient.getInstance() call.
        EmvOrchestration.init(this);
    }
}
```

`init` is idempotent and thread-safe. It:
1. hands the `Application` to the vendor (`VendorApplication.attach`; for PAX, `BaseApplication.installHostApplication`)
2. installs the in-process factory into `EmvTerminalClient`

`EmvTerminalClient.getInstance()` before `init` throws `IllegalStateException`.

The PAX terminal itself is created lazily, on the first `getInstance()`.

### Step 5: remove the server-APK leftovers

- `EasyLinkConfiguration`: drop `checkAPKInstalledOrNot*`, `copyEasyLinkApkTOLocaleStorage`, `getApkVersionCode`, `checkAppNeedToUpdate`, `appInstalledOrNot` and `InstallCallback`.
- `MainActivity` and `ConfigurationActivity`: drop the install calls; `ConfigurationActivity` goes straight to `checkConfigurations()`.
- `AndroidManifest.xml`: drop `<package android:name="com.emvenhance.refactor.pax" />` from `<queries>`.
- `res/raw/replacement_debug_sign.apk` and `pax_easylink_server_*.apk`: deleted.

### Step 6: nothing else

Every existing call site keeps working, because `getInstance` now returns `EmvTerminalClientInterface`:
- `PaxUtils`
- `SaleActivity`, `RefundActivity`, `BillPaymentActivity`, `DepositActivity`, `WithdrawActivity`
- `MomknPayService`
- `EasyLinkConfiguration.processEmvParam*`

R8 keep rules come from the AAR automatically.

---

## 5. Using the API (same calls as the old AIDL version)

```java
EmvTerminalClientInterface client = EmvTerminalClient.getInstance(context);
```

| Method | In-process behaviour |
|---|---|
| `connect(listener)` | Calls `onConnected()` right away; there is no binding any more. Still safe to call. |
| `isConnected()` | Always `true`. |
| `startTransaction(req, cb)` | Opens `AidlTransactionActivity` (the cardholder prompt), runs the card. **Chip:** `cb.onSuccess` delivers the online request (ARQC data) and the transaction **waits** at `ONLINE_AUTHORIZATION`. **Contactless/magstripe:** the result comes back straight away. `cb.onStep(step, msg)` reports progress. |
| `completeTransaction(req, cb)` | Chip only: send the host's result (auth result, response code, field 55) to finish the 2nd GENERATE AC. Without a waiting chip transaction you get `708 NO_PENDING_TRANSACTION`. |
| `cancelTransaction()` | Cancels the active transaction and closes the screen. |
| `isTerminalBusy()` | `true` while a transaction runs. |
| `updateParameterFiles(req, cb)` | Applies EMV/CLSS parameters from a zip `ParcelFileDescriptor` or a folder path, on a background thread. Downloading from the host is **not** done by the SDK; acceptance downloads the zip itself. |
| `disconnect()` | Cancels any active transaction and pending parameter jobs. |

**Threading:** callbacks are **not** guaranteed to arrive on the main thread (AIDL callbacks didn't either). Post to the UI thread before touching views.

**Result codes** (`com.emvenhance.sdk.model.ResultCode`):

| Code | Name | Meaning |
|---|---|---|
| `0` | `SUCCESS` | Success |
| `701` | `INVALID_AMOUNT` | Invalid amount |
| `702` | `INVALID_REQUEST` | Null or invalid request |
| `704` | `SERVICE_NOT_CONNECTED` | Not used in-process |
| `705` | `TERMINAL_BUSY` | A transaction is already running |
| `706` | `CANCELLED` | Cancelled |
| `707` | `REMOTE_ERROR` | Not used in-process |
| `708` | `NO_PENDING_TRANSACTION` | No chip transaction waiting for completion |
| `709` | `TRANSACTION_FAILED` | Transaction failed |
| `710` | `PARAM_UPDATE_FAILED` | Parameter update failed |
| `711` | `UNAUTHORIZED_CALLER` | Not used in-process |

---

## 6. Optional: the Maven-repo route

This is kept only as an alternative; nothing uses it today.

```bash
./gradlew publishSdk                       # -> ../maven-repo (or -PsdkRepoDir=/path)
```

It publishes the 13 modules as separate AARs with POMs, so a host needs just `implementation 'com.emvenhance:emv-sdk:<version>'` and the public libraries come along by themselves. The cost is shipping a whole folder instead of one file.

To retire it completely:
- delete `../maven-repo`
- remove the `maven { url ... sdkRepoDir ... }` block from acceptance's `settings.gradle`
- optionally remove `gradle/publish-libraries.gradle` and its `apply from:` line

`bundleSdkAar` does not depend on any of these.

---

## 7. Checks after every rebuild

Build checks (these have to pass before a device test):

- [ ] `./gradlew bundleSdkAar` succeeds and prints `R shims for: [com.emvenhance.vendor.pax, com.pax.bizlib, com.pax.bizentity]` (vendor-pax reads its own R for the PIN pad layout)
- [ ] acceptance `assemble<Flavor>Debug` **and** `assemble<Flavor>Release` succeed. Release runs R8, which catches missing keep rules.
- [ ] the APK has only `lib/armeabi-v7a/` (39 `.so` files today) and no embedded `.apk`:
  ```bash
  unzip -l app/build/outputs/apk/rkiPilotDev/release/*.apk | grep -c 'lib/armeabi-v7a/'
  ```

Device checks on a PAX terminal (open as of 2026-12-08):

- [ ] Chip sale: pauses for online auth, `completeTransaction` approves and declines correctly
- [ ] Contactless (Visa, Mastercard, plus whichever local schemes you need) and Mastercard Single Tap (`RC 90` → processing code `03`)
- [ ] Magstripe, including the fallback
- [ ] Online PIN entry and the transaction screen (cancel button, messages)
- [ ] `updateParameterFiles` with the zip from the parameter download
- [ ] PED key-isolation mode (`pedMode == 2`). It now goes through `getPedKeyIsolationManager` (NeptuneLite V4.27), so it's the riskiest item here.
- [ ] Refund, bill payment, deposit and withdraw flows
- [ ] On terminals that still have the old `com.emvenhance.refactor.pax` installed: it is unused now; remove it through device management when convenient.

---

## 8. Troubleshooting

| Symptom | Cause / fix |
|---|---|
| R8: `Missing class rx.Observable…` | GreenDAO's optional RxJava 1 helpers. `-dontwarn rx.**` is in the AAR's rules; if you see this, the AAR in `app/libs` is older than that fix. Rebuild and copy it again. |
| R8: other `Missing class …` | Add a `-dontwarn`/`-keep` to `emv-sdk/consumer-rules.pro`, rebuild the AAR, and check the release build again. |
| `Duplicate class …` at build time | Two SDK AARs are in `app/libs` (an old version left behind), or acceptance still depends on `sdk_aidl_debug_sign.aar` or the Maven coordinate. |
| `NoClassDefFoundError: com/pax/neptunelite/...` | `neptuneLiteApi_V4_27…jar` is missing from acceptance's `app/libs`/dependencies. |
| `IllegalStateException: EmvOrchestration.init(application) must be called…` | `getInstance()` ran before `EmvOrchestration.init(this)` in `App.onCreate()`. |
| `NullPointerException` deep in PAX (`getAppContext()` null) | `EmvOrchestration.init(this)` wasn't called, or was called after the first `getInstance()`. |
| `UnsatisfiedLinkError` for `libF_*`/`libJNI_*` | The APK is missing `armeabi-v7a` libs, or an `arm64-v8a` folder appeared. Check `abiFilters "armeabi-v7a"`. |
| Warning `2 files found for path lib/armeabi-v7a/libDCL.so` (and 4 others) | Acceptance's own `app/src/main/jniLibs` has the same 5 libs as the AAR. They are byte-identical, so it is harmless. Delete acceptance's copies to silence it. |
| `UnsupportedOperationException: EMV parameter download is not available…` | Something called `EmvParams.download()`. The SDK doesn't talk to the host; download the zip in acceptance and pass it to `updateParameterFiles`. |
| `708 NO_PENDING_TRANSACTION` on `completeTransaction` | The chip transaction already ended (timeout or cancel), or this was contactless or magstripe, which never waits. |
| `Conflicting file …` from `bundleSdkAar` | Two modules ship the same file with different content. Rename or deduplicate it in the modules. |

---

## 9. Known limitations

- **easylinkreplacement's `:app` is a demo host of the SDK**, not a standalone terminal app:
  - it calls `EmvTerminalClient` like acceptance does and talks to the bank itself through `:network` (`app/.../sale/SaleFlow.java`)
  - its pax flavor ships NeptuneLite, as acceptance does
  - EMV parameter download and the debug screens (EMV params, APDU trace, country) are not in it yet
  - the demo DAL for non-PAX devices was removed

  The supported product is the AAR inside acceptance.
- **Touch input:** `nativetouchevent` was dropped. Nothing in the EMV flow used it.
- **No device validation yet:** the items in section 7 still need to be run.
