# AIDL SDK Specification & Gap Analysis (EasyLink Replacement Target)

> **Target Consumer:** `momkn_card_acceptance` (`D:\AndroidStudioProjects\momkn_card_acceptance`)  
> **Replaces:** PAX EasyLink Server APK (`com.pax.easylinkserver`) + `EASYLINK_INTEGRATIONR_V1.03_20260726_sign_MOMKN.aar`  
> **Branch:** `transactionStepObsrever_rki_aidl`

---

## 1. Feasibility & Target Architecture

**Feasible with zero EMV engine redesign.** `easylinkreplacement` is already cleanly separated around `PosTerminal` (`core`), `CommunicationBehavior` (`core`), `EmvParams` (`core`), and vendor modules (`vendor-pax`).

Inspecting `momkn_card_acceptance` confirms that **Model B (EMV-Only SDK)** is the exact target architecture:

- **`momkn_card_acceptance` owns:** all acquiring-host HTTP calls (Exchange, Sale, Refund, Bill Payment, Deposit, Withdraw, Acknowledgement, Reversal, Auto-Reset), offline Room transaction journaling, RKI / PEK key injection, receipt rendering & printing (`PaxA920PrinterDevice` + `GLPage`), card-removal polling (`PaxUtils.checkIfCardExist`), and navigation-bar locking (`lockRecents`).
- **`easylinkreplacement` (this project) owns:** the bound AIDL service, card-search / PIN / app-selection UI, EMV contact & contactless kernel execution up to online request, chip 2nd GENERATE AC + issuer script processing (`completeTransaction`), and local EMV/CLSS XML parameter application (`updateParameterFiles`).

### Deliverable Structure

1. **Client SDK module (`:sdk-aidl`, distributed as `.aar`):**
   - Contains `.aidl` interfaces, `Parcelable` DTOs, `<queries>` manifest entry (Android 11+ package visibility), and a drop-in client manager (`EasyLinkManager`-equivalent) handling `bindService`, `ServiceConnection`, reconnection, and callbacks.
   - `momkn_card_acceptance` replaces `EASYLINK_INTEGRATIONR_*.aar` with this lightweight `.aar` (no `:core`, `:network`, or PAX SDK transitive dependencies).
2. **Server Service inside `:app` (distributed as signed APK):**
   - Enables `buildFeatures { aidl true }` in `app/build.gradle`.
   - Declares an exported, signature-protected bound `<service>` in `app/src/main/AndroidManifest.xml` delegating to `EmvEnhanceApp.getTerminal()`.
   - Replaces `res/raw/pax_easylink_server_*.apk` installed silently by `EasyLinkConfiguration.checkAPKInstalledOrNot(...)`.

---

## 2. Actual EasyLink API Surface Used by `momkn_card_acceptance`

Out of the 5 methods on `com.ebe.easylink.integration.exposed.manage.EasyLinkManagerInterface`, `momkn_card_acceptance` calls **only 3**:

| Method | Used? | Actual Call Sites in `momkn_card_acceptance` |
|---|---|---|
| `startTransaction(TransRequest, TransactionCallback)` | **Yes** | `PaxUtils.saleTransaction(...)` (Sale, Refund, BillPayment, Deposit, Withdraw); `SaleActivity`, `BillPaymentActivity`, `DepositActivity`, `WithdrawActivity` (Mastercard Single Tap PIN with `processingCode = "03"`) |
| `completeTransaction(CompleteTransRequest, TransactionCallback)` | **Yes** | `SaleActivity`, `RefundActivity`, `BillPaymentActivity`, `DepositActivity`, `WithdrawActivity` — called **only for `CardType.INSERT`** when `App.canWriteIssuerScript()` is `true` |
| `updateParameterFiles(UpdateParameterRequest, UpdateParameterCallback)` | **Yes** | `EasyLinkConfiguration.processEmvParam(...)` (called by `EMVParamsEngine` after unzipping host zip or `R.raw.paramfiles` fallback to `/sdcard/Easylink/param/`), `PaxUtils.applyTmsParams(...)` |
| `setTransactionData(String, SetDataCallback)` | **No** | Unused |
| `setConfigData(String, SetDataCallback)` | **No** | Unused |

### Optional Value-Add Methods (Not in EasyLink, Safe to Add)

| Method | Backed By | Why Helpful |
|---|---|---|
| `cancelTransaction()` | `PosTerminal.Transaction.cancel()` | Allows `momkn_card_acceptance` to cancel an in-flight card search / transaction cleanly (EasyLink had no cancel API). |
| `isTerminalBusy()` | `PosTerminal.isBusy()` | Lets the caller check terminal state before starting a transaction or parameter update. |
| Optional `onTransactionStep(...)` callback | `Transaction.steps()` | Optional non-breaking hook if `momkn_card_acceptance` later wants live UI progress instead of only the final callback. |

---

## 3. Exact Data Contracts Required by `momkn_card_acceptance`

### 3.1 `startTransaction` — `TransRequest`

| Field | Type | Values Used by `momkn_card_acceptance` |
|---|---|---|
| `amount` | `String` | Minor units string (e.g., `"10050"` for 100.50 EGP). |
| `currency` | `Locale` / ISO code | `new Locale("en", "EG")` (EGP / `818`). |
| `processingCode` | `String` | `"00"` (Sale), `"20"` (Refund / other), `"03"` (Mastercard Single Tap online PIN capture). |
| `entryMode` | `byte` bitmask | `EntryMode.MAG.mode \| EntryMode.INSERT.mode \| EntryMode.CLSS.mode` (excludes `KEY_ENTRY`), or `EntryMode.CLSS.mode` for Single Tap `"03"`. |
| `tagList` | `int[]` | `0x5F2A, 0x5F34, 0x82, 0x84, 0x95, 0x9A, 0x9C, 0x9F02, 0x9F03, 0x9F09, 0x9F10, 0x9F21, 0x9F1A, 0x9F26, 0x9F27, 0x9F34, 0x9F35, 0x9F36, 0x9F37, 0x9F41, 0x9F42, 0x9F53, 0x9F1E, 0x9F63, 0x9F33, 0x9F66`. |
| `pinBlocEncryptType` | `EPinBlockEncryptType` (`AES` / `DES`) | `EPinBlockEncryptType.AES` (ISO 9564 Format 4). |
| `keyIndex` | `byte` | `0x01` (current non-RKI `KeyConstants.TPK_INDEX`) or `0x04` (`develop_rki_pilot` RKI `AES_TPK`). |

### 3.2 `startTransaction` & `completeTransaction` — `TransResponse` (extends `BaseResponse`)

| Field | Type | Used By `momkn_card_acceptance`? | Notes |
|---|---|---|---|
| `resultCode` | `String` | **Yes** | **`"0"` = success** (`SaleActivity` checks `!transResponse.getResultCode().equals("0")` after `completeTransaction` to trigger Reversal vs Acknowledgement). |
| `resultMessage` | `String` | **Yes** | Shown/logged on failure. |
| `pan` | `String` | **Yes (Required)** | Used in `ExchangeRequest`, `SaleRequest`, `RefundRequest`, and Track 2 trailer parsing. |
| `maskedPan` | `String` | **Yes** | Mapped to `PosTransactionResult`. |
| `track1`, `track2`, `track3` | `String` | **Yes (`track2` Required)** | `track2` used to extract trailer after `pan + "D" + expDate`. |
| `expDate` | `String` | **Yes (Required)** | Parsed as `YYMM` (`expDate.substring(0,2)` year, `expDate.substring(2,4)` month). |
| `cardData` | `String` | **Yes (Required)** | Field 55 hex string sent as `chipData`. |
| `pinBlock` | `String` | **Yes (Required)** | Online encrypted PIN block hex (sent in `GeneralRequest.encPinBlock` & `SaleRequest.pinBlock`). |
| `hasPin` | `boolean` | **Yes (Required)** | Used for `posEntryMode` (`051`/`071` vs `052`/`072`) and Single Tap check. |
| `pinEnterMode` | `PinEnterMode` enum | **Yes (Required)** | `NO_CVM`, `SIGNATURE`, `ONLINE`, `OFFLINE`, `CUSTOMER_DEVICE`, `UNRECOGNIZED_CVM` (with `.getIndex()` for `cvm` field). |
| `cardType` | `CardType` enum | **Yes (Required)** | `NONE`, `MAG`, `FALLBACK`, `INSERT`, `CLSS`, `KEY_ENTRY`, `UNKNOWN`. Determines whether `completeTransaction` is called (`INSERT` only). |
| `emvResult` | `ETransResult` enum | **Yes** | `ONLINE_APPROVED`, `ONLINE_DENIED`, `OFFLINE_APPROVED`, `OFFLINE_DENIED`, `EMV_ONLINE_REQUEST`, `ABORT_TERMINATED`. |
| `aid`, `emvAppLabel`, `emvAppName`, `issuerName`, `cardHolderName` | `String` | **Yes (Required)** | Populated into `SaleExtraData`, DCC detection, receipt, and Single Tap Mastercard check (`issuerName.equalsIgnoreCase("mastercard")`). |
| `tvr`, `tsi`, `atc`, `arqc`, `tc`, `cardSerialNo` | `String` | **Yes** | `tvr` & `tsi` sent in `SaleExtraData` & printed on BMIS receipts; mapped to `PosTransactionResult`. |
| `valuesOfTagList` | `Map<byte[], byte[]>` | Mapped | Parsed values for requested `tagList` (for AIDL, serialize as `Bundle` / `Map<String, byte[]>` or list of tag-value `Parcelable`s). |
| `ksn` | `String` | Optional | Unused in current activities (AES PIN block, not DUKPT). |

### 3.3 `completeTransaction` — `CompleteTransRequest`

| Field | Type | Values Sent by `momkn_card_acceptance` |
|---|---|---|
| `responseCode` | `String` | Tag `8A` if present in host `chipData`, else `"00"` on approval or reformatted host `responseCode` on decline. |
| `onlineAuthResult` | `String` | Tag `8A` if present, else `"00"` (approved), `"1"` (declined/failed), `"2"` (timeout `statusCode == 666`). |
| `authCode` | `String` | Host authorization code (when present). |
| `issuerAuthData` | `String` | Tag `91` (ARPC) hex string from host `chipData`, or `""`. |
| `issuerScript71` | `String` | Tag `71` hex string from host `chipData`, or `""`. |
| `issuerScript72` | `String` | Tag `72` hex string from host `chipData`, or `""`. |
| `field55` | `String` | Optional full Field 55 response (currently not set by `momkn_card_acceptance`). |

### 3.4 `updateParameterFiles` — `UpdateParameterRequest` & `UpdateParameterReport`

- **Request:** `parameterFolderPath` (`String`, e.g., `"/sdcard/Easylink/param/"` containing unzipped `.emv` and `.clss` files).
- **Callback (`UpdateParameterCallback`):**
  - `onUpdateDone(UpdateParameterReport)` — returns `resultCode`, `resultMessage`, and optional `fileFailureReportList`.
  - `onFailed(BaseResponse)` — returns `resultCode` and `resultMessage`.

---

## 4. Gap Analysis & Required Changes in `easylinkreplacement`

Every gap below was verified directly against `easylinkreplacement` and `momkn_card_acceptance`:

### 4.1 EMV / Core & Vendor Gaps

| # | Gap | Current State in `easylinkreplacement` | Required Change |
|---|---|---|---|
| **1** | **Two-step online pause (`INSERT` vs `CLSS`/`MAG`)** | `PosTerminal` expects `CommunicationBehavior.connectToHost` to block until the host responds, then always continues to completion. | Build an `ExternalHostCommunicationBehavior implements CommunicationBehavior`:<br>• For **`INSERT` (chip)**: emit `startTransaction` `onSuccess(TransResponse)` at `ONLINE_AUTHORIZATION` and block on a latch/CompletableFuture until `completeTransaction` delivers `AuthResult` (or timeout/cancel).<br>• For **`CLSS` / `MAG`**: emit `startTransaction` `onSuccess(TransResponse)` and **immediately finish/release the terminal** because `momkn_card_acceptance` never calls `completeTransaction` for contactless/magstripe.<br>• Expose `CommunicationBehavior` injection on `PaxTerminal` (currently `private` constructor in `vendor-pax/.../PaxTerminal.java`). |
| **2** | **Mastercard Single Tap (`processingCode = "03"`)** | Single Tap only runs internally inside `PaxEmvBehavior.runSingleTap()` when `SaleCommunicationBehavior` returns `AuthResult.pinRequired`. `TransactionType` has no `"03"` mode. | Support `processingCode = "03"` (or dedicated Single Tap PIN capture) in `startTransaction`: prompt the PED for an online PIN block under the requested `keyIndex` / `AES` format 4 (using the last/provided PAN or contactless re-tap per EasyLink's `"03"` behavior) and return `TransResponse` containing `pinBlock`. |
| **3** | **Configurable PED `keyIndex` & `pinBlockEncryptType`** | `PaxPinEntry` / `PinService` hardcodes RKI slot `PosDeviceUtils.INDEX_AES_TPK` (`4`) and AES format 4. | Thread `keyIndex` (defaulting to `PosDeviceUtils.INDEX_AES_TPK` when omitted) and `pinBlockEncryptType` (`AES` / `DES`) through `TransactionConfig` → `PaxPinEntry` → `PinService`, so `easylinkreplacement` works with both non-RKI (`0x01`) and RKI (`0x04`) builds of `momkn_card_acceptance`. |
| **4** | **Entry Mode Bitmask** | `EntryMethod` is a single enum (`CHIP`, `CONTACTLESS`, `MAGNETIC`, `MANUAL`, `ANY`); cannot express `MAG \| INSERT \| CLSS` without `MANUAL`. | Add bitmask / `EnumSet<EntryMethod>` support on `TransactionConfig` (`allowsChip()`, `allowsContactless()`, `allowsMagstripe()`, `allowsManual()` already exist as boolean methods, so `PaxCardSearch` needs minimal change). |
| **5** | **Custom `tagList` & `valuesOfTagList`** | `Field55` reads a fixed 26-tag list and only outputs one concatenated hex string. | Allow optional caller `int[] tagList` on `TransactionConfig` (falling back to `Field55.TAGS`) and optionally collect a tag→bytes map when requested. |
| **6** | **Missing `EmvTransactionResult` Fields** | `EmvTransactionResult` lacks `pinEnterMode`, `FALLBACK` card type, `emvResult` (`ETransResult`), `cardSerialNo` (`5F34`), `track1`, and `track3`. | Add these fields to `EmvTransactionResult` and populate them in `PaxEmvBehavior` (e.g., derive `PinEnterMode` from `9F34` CVM Results + `hasPin`/`onlinePinBlock`, read `5F34` for `cardSerialNo`, map `FALLBACK` when chip falls back to magstripe, populate `ETransResult`). |
| **7** | **`CompleteTransRequest` → `AuthResult` Mapping** | `AuthResult` takes a single `byte[] issuerScript` and `boolean approved / failed`. | In the AIDL adapter:<br>• Combine `issuerScript71` + `issuerScript72` into `byte[] issuerScript` (matching `EasyLinkManager.combine7172`).<br>• Map `onlineAuthResult`: `"00"` → `AuthResult.approved(...)`, `"1"` → `AuthResult.declined(...)`, `"2"` (timeout) → `AuthResult.failed(...)`.<br>• Return `TransResponse` with `resultCode = "0"` if 2nd GAC approves, or non-zero code on decline/script failure so `momkn_card_acceptance` triggers ACK vs Reversal accurately. |
| **8** | **Apply EMV Params from Local Folder** | `EmvParamUpdater` only has `applyFromZip(byte[] zipBytes)`. | Add `EmvParamUpdater.applyFromFolder(String folderPath)` (reading `*.emv` and `*.clss` from the folder, delegating to the same `applyEmvXml` / `applyClssXml` batch transaction and cache reload). Also support passing zip `byte[]` or `ParcelFileDescriptor` over AIDL to stay future-proof for Android 11+ Scoped Storage restrictions on `/sdcard/Easylink/param/`. |
| **9** | **Per-Transaction Currency (`Locale`)** | Only terminal-wide `PosTerminal.setCountry(String)` exists. | Accept currency/locale on `TransRequest` and apply/validate it before `preTransProcess` (defaulting to EGP/`818`). |

### 4.2 Critical Android / IPC & Security Requirements

| # | Blocker / Requirement | Details & Fix |
|---|---|---|
| **10** | **Foreground UI Activity for Card Search, PIN Pad & App Selection (Critical)** | `PaxPinPad.java` (lines 50–64) and `PaxAppSelectDialog.java` (lines 29–43) attach `AlertDialog`s to `ActivityStack.getInstance().top()`. When `momkn_card_acceptance` binds to our `Service`, our app has no foreground `Activity`, so `top()` is `null` (app selection fails with `onNoScreen()`, PIN dialog never opens).<br>**Fix:** Just like `com.pax.easylinkserver`, launch a dedicated card-prompt/transaction `Activity` inside `easylinkreplacement` when `startTransaction` is called (showing "Insert / Tap / Swipe card" + hosting PIN and app-select dialogs) and `finish()` it when `startTransaction` returns `TransResponse`. |
| **11** | **Mandatory Signature-Level Caller Security (PCI)** | Because `momkn_card_acceptance` requires raw `pan`, `track2`, `cardData`, and `pinBlock` over AIDL, the exported `<service>` **must** be locked down with a custom `android:protectionLevel="signature"` permission AND/OR verified in `onBind()` / Stub calls via `Binder.getCallingUid()` against `momkn_card_acceptance`'s package name & signing certificate SHA-256. |
| **12** | **Binder Lifecycle & Crash Recovery** | • Register `IBinder.DeathRecipient` on every `ITransactionCallback` so if `momkn_card_acceptance` crashes mid-transaction (or while paused waiting for `completeTransaction`), the service calls `transaction.cancel()` and frees `PosTerminal`.<br>• Never block Binder threads; catch `RemoteException` / `DeadObjectException` on all callbacks.<br>• Keep IPC payloads compact (Android Binder buffer limit ~1 MB). |
| **13** | **Hardware Permissions & Storage Access** | Ensure the server APK has PAX hardware permissions (`terminal.requiredPermissions()`) and, if reading `/sdcard/Easylink/param/` directly, storage read permission (or prefer `ParcelFileDescriptor` / `byte[]` over AIDL). |

---

## 5. Out of Scope for EasyLink Replacement (Not Needed by `momkn_card_acceptance`)

These exist in `easylinkreplacement` for standalone testing or future Model A integrators, but `momkn_card_acceptance` **does not need them** over AIDL:

- **Receipt Printing (`printReceipt`)** — `momkn_card_acceptance` has its own bitmap/logo printer engine (`PaxA920PrinterDevice`, `GLPage`).
- **Host Networking & Onboarding (`runOnboarding`, `refreshAccessToken`, `setMToken`, `getOnboardingStatus`, `downloadEmvParams`)** — `momkn_card_acceptance` runs its own onboarding, token refresh, host sale/refund/ack/reversal, and parameter downloads.
- **Hardware Utilities (`getSerialNumber`, `checkIfCardExist`, `lockRecents`, PED key injection)** — `momkn_card_acceptance`'s `:pax` module calls PAX NeptuneLite directly.
- **Debug Diagnostics (`ApduTrace`)** — keep internal/debug-only (never expose in release builds).

### Never Expose Over AIDL
- Internal PED cryptographic interfaces (`TerminalKeys`, `MasterKey`, `PedEnvelopeCrypto`, `PaxMasterKey`, `PaxTerminalKeys`).
- `PosTerminal.dispose()` (owned solely by the service lifecycle).

---

## 6. Migration Checklist for `momkn_card_acceptance`

Once the `:sdk-aidl` `.aar` and `:app` server APK are built:

1. **Swap APK:** Replace `res/raw/pax_easylink_server_*.apk` with our signed server APK and update `targetAPK` in `EasyLinkConfiguration.checkAPKInstalledOrNot(...)` from `"com.pax.easylinkserver"` to our server's `applicationId`.
2. **Swap Client AAR:** Replace `EASYLINK_INTEGRATIONR_*.aar` in `pax/build.gradle` (and `sdk/build.gradle` / `app/build.gradle`) with our `:sdk-aidl` `.aar`.
3. **Update Imports / Calls:** If our client `.aar` mirrors the 3-method facade (`startTransaction`, `completeTransaction`, `updateParameterFiles`) and DTOs (`TransRequest`, `TransResponse`, `CompleteTransRequest`, `UpdateParameterRequest`), only package imports change across:
   - `PaxUtils.java` (`saleTransaction`, `applyTmsParams`)
   - `EasyLinkConfiguration.java` (`checkAPKInstalledOrNot`, `processEmvParam`)
   - `SaleActivity.java`, `RefundActivity.java`, `BillPaymentActivity.java`, `DepositActivity.java`, `WithdrawActivity.java` (`completeAndPrintSaleTransaction` and Single Tap `"03"` `startTransaction`).
4. **Verify Signing Key:** Sign both `momkn_card_acceptance` and the server APK with the matching certificate (or allowlist `momkn_card_acceptance`'s signing SHA-256) so signature-level AIDL protection passes.
