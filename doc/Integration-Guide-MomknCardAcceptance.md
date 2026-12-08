> **Superseded (2026-12-08):** the server APK is gone. For the single-AAR, in-process integration see [INTEGRATION-AAR.md](INTEGRATION-AAR.md). This guide is kept for history.

# Linking Guide: Replacing PAX EasyLink in `momkn_card_acceptance`

This guide explains how to link the generated **`:sdk-aidl` client `.aar`** and **EMV Terminal Server `.apk`** into `D:\AndroidStudioProjects\momkn_card_acceptance` to replace `com.pax.easylinkserver` and `EASYLINK_INTEGRATIONR_*.aar`.

---

## 1. Generated Artifacts & Rebuild Commands

Run the included build script from the repo root to regenerate **all 4 artifacts** (Debug + Release `.aar` and Debug + Release PAX `.apk`) into `dist/` in one step:

```powershell
.\build-sdk-artifacts.bat
# Optional flavor + automatic APK signing with momkn_card_acceptance's keystore:
.\build-sdk-artifacts.bat -Flavor PaxEnvtestDev -KeystoreProperties "D:\AndroidStudioProjects\momkn_card_acceptance\keystore.properties"
```

| Artifact | Original Build Path | Copied To |
|---|---|---|
| **Client SDK `.aar` (Release)** | `sdk-aidl/build/outputs/aar/sdk-aidl-release.aar` | `dist/sdk-aidl-release.aar` |
| **Client SDK `.aar` (Debug)** | `sdk-aidl/build/outputs/aar/sdk-aidl-debug.aar` | `dist/sdk-aidl-debug.aar` |
| **Server APK (PAX, Debug)** | `app/build/outputs/apk/paxEnvtestDev/debug/app-pax-envtest-dev-debug.apk` | `dist/app-pax-envtest-dev-debug.apk` |
| **Server APK (PAX, Release)** | `app/build/outputs/apk/paxEnvtestDev/release/app-pax-envtest-dev-release-unsigned.apk` | `dist/app-pax-envtest-dev-release-unsigned.apk` |

> **Important:** The `:sdk-aidl` library sets `minSdk 21` (matching `momkn_card_acceptance`) and has no transitive dependencies beyond `androidx.annotation`.

---

## 2. Signing Requirement (Mandatory)

The server APK protects `EmvTerminalService` with a **`signature`-level permission**:

```xml
<permission
    android:name="com.emvenhance.sdk.permission.USE_EMV_TERMINAL_SERVICE"
    android:protectionLevel="signature" />
```

Because `momkn_card_acceptance` signs **both** `debug` and `release` builds with its custom `signingConfigs.config` (`keystore.properties`), **you must sign the server APK with that same keystore** before installing on the POS; otherwise Android will deny `bindService` with `SecurityException` / `ResultCode.SERVICE_NOT_CONNECTED ("704")`.

### Option A — Sign via Gradle (recommended)
Add a `signingConfigs` block to `app/build.gradle` in `easylinkreplacement` pointing to the same keystore used by `momkn_card_acceptance/keystore.properties`, then rebuild the APK.

### Option B — Sign the generated APK with `apksigner`
```powershell
apksigner sign `
  --ks <path-to-momkn-keystore.jks> `
  --ks-key-alias <keyAlias> `
  --out app-pax-signed.apk `
  app\build\outputs\apk\paxEnvtestDev\debug\app-pax-envtest-dev-debug.apk
```

---

## 3. Step-by-Step Integration in `momkn_card_acceptance`

### Step 1 — Replace the EasyLink `.aar` with `sdk-aidl-release.aar`

1. Copy `sdk-aidl/build/outputs/aar/sdk-aidl-release.aar` into:
   - `momkn_card_acceptance/app/libs/sdk-aidl-release.aar`
   - `momkn_card_acceptance/pax/libs/sdk-aidl-release.aar`
2. Update Gradle dependencies in `momkn_card_acceptance`:
   - In **`app/build.gradle`**:
     ```gradle
     // Remove:
     // implementation files('libs/EASYLINK_INTEGRATIONR_V1.03_20260809_release.aar')
     // Add:
     implementation files('libs/sdk-aidl-release.aar')
     ```
   - In **`pax/build.gradle`**:
     ```gradle
     // Remove:
     // compileOnly files('libs/EASYLINK_INTEGRATIONR_V1.03_20260726_sign_MOMKN.aar')
     // Add:
     compileOnly files('libs/sdk-aidl-release.aar')
     ```
   - In **`sdk/build.gradle`**: remove `compileOnly files('libs/EASYLINK_INTEGRATIONR_V1.02_20250210.aar')` (not directly referenced in `:sdk` sources).

> **Android 11+ `<queries>` & `<uses-permission>`:** Already declared inside `sdk-aidl-release.aar`'s `AndroidManifest.xml` and merged automatically into `momkn_card_acceptance` — no manual manifest edit is required.

---

### Step 2 — Replace the Bundled Server APK (`EasyLinkConfiguration.java`)

1. Copy the **signed** server APK into `momkn_card_acceptance/app/src/main/res/raw/` (e.g., `emv_terminal_server_pax.apk`).
2. Update `momkn_card_acceptance/app/src/main/java/com/momkn/acceptance/Configuration/EasyLinkConfiguration.java`:
   - Change `targetAPK` from `"com.pax.easylinkserver"` to `"com.emvenhance.refactor.pax"` (the `applicationId` of the `pax` flavor in `easylinkreplacement/app/build.gradle`).
   - Point `easyLinkAPK` to `R.raw.emv_terminal_server_pax`.
3. Update `EasyLinkConfiguration.processEmvParam(...)`:

```java
import com.emvenhance.sdk.EmvTerminalClient;
import com.emvenhance.sdk.EmvTerminalClientInterface;
import com.emvenhance.sdk.callback.UpdateParameterCallback;
import com.emvenhance.sdk.dto.BaseResponse;
import com.emvenhance.sdk.dto.UpdateParameterReport;
import com.emvenhance.sdk.dto.UpdateParameterRequest;

public static void processEmvParam(Context context, EmvParamCallback emvParamCallback) {
    EmvTerminalClientInterface client = EmvTerminalClient.getInstance(context);
    UpdateParameterRequest request = new UpdateParameterRequest("/sdcard/Easylink/param/");
    client.updateParameterFiles(request, new UpdateParameterCallback() {
        @Override
        public void onUpdateDone(UpdateParameterReport report) {
            emvParamCallback.onParamsResponse(true, report.getResultMessage());
        }

        @Override
        public void onFailed(BaseResponse error) {
            emvParamCallback.onParamsResponse(false, error.getResultMessage());
        }
    });
}
```

> **Android 11+ Scoped Storage option:** Instead of unzipping to `/sdcard/Easylink/param/`, you can pass the downloaded `emvParam.zip` directly via `ParcelFileDescriptor`:
> ```java
> ParcelFileDescriptor pfd = ParcelFileDescriptor.open(zipFile, ParcelFileDescriptor.MODE_READ_ONLY);
> UpdateParameterRequest request = new UpdateParameterRequest();
> request.setZipFileDescriptor(pfd);
> ```

---

### Step 3 — Update `PaxUtils.java` (`saleTransaction` & `applyTmsParams`)

In `momkn_card_acceptance/pax/src/main/java/com/momkn/acceptance/pax/a920/PaxUtils.java`:

1. Replace `com.ebe.easylink.*` imports with:
   ```java
   import com.emvenhance.sdk.EmvSdkConstants;
   import com.emvenhance.sdk.EmvTerminalClient;
   import com.emvenhance.sdk.EmvTerminalClientInterface;
   import com.emvenhance.sdk.callback.TransactionCallback;
   import com.emvenhance.sdk.callback.UpdateParameterCallback;
   import com.emvenhance.sdk.dto.BaseResponse;
   import com.emvenhance.sdk.dto.TransRequest;
   import com.emvenhance.sdk.dto.TransResponse;
   import com.emvenhance.sdk.dto.UpdateParameterReport;
   import com.emvenhance.sdk.dto.UpdateParameterRequest;
   import com.emvenhance.sdk.model.CardType;
   import com.emvenhance.sdk.model.EmvTransResult;
   import com.emvenhance.sdk.model.EntryMode;
   import com.emvenhance.sdk.model.PinBlockEncryptType;
   import com.emvenhance.sdk.model.PinEnterMode;
   ```
2. Update `saleTransaction(...)`:
   ```java
   EmvTerminalClientInterface client = EmvTerminalClient.getInstance(context);
   TransRequest transRequest = new TransRequest();
   transRequest.setAmount(String.valueOf(amountFormatted));
   transRequest.setCurrency(new Locale("en", "EG"));
   transRequest.setProcessingCode(transactionType == 1
           ? EmvSdkConstants.PROC_CODE_SALE
           : EmvSdkConstants.PROC_CODE_REFUND);
   transRequest.setEntryMode(EntryMode.allCardReaders());
   transRequest.setTagList(new int[]{
       0x5F2A, 0x5F34, 0x82, 0x84, 0x95, 0x9A, 0x9C, 0x9F02, 0x9F03, 0x9F09,
       0x9F10, 0x9F21, 0x9F1A, 0x9F26, 0x9F27, 0x9F34, 0x9F35, 0x9F36, 0x9F37,
       0x9F41, 0x9F42, 0x9F53, 0x9F1E, 0x9F63, 0x9F33, 0x9F66
   });
   transRequest.setPinBlockEncryptType(PinBlockEncryptType.AES);
   // Use 0x01 (DEFAULT_KEY_INDEX) for non-RKI PEK, or 0x04 (RKI_TPK_KEY_INDEX) for develop_rki_pilot
   transRequest.setKeyIndex(EmvSdkConstants.DEFAULT_KEY_INDEX);

   client.startTransaction(transRequest, new TransactionCallback() {
       @Override
       public void onSuccess(TransResponse transResponse) {
           // Identical field mapping to PosTransactionResult
           ...
       }

       @Override
       public void onFailure(BaseResponse error) {
           transactionResult.setResultCode(error.getResultCode());
           transactionResult.setResultMessage(error.getResultMessage());
           emvTransactionCallback.onFailed(transactionResult);
       }
   });
   ```
3. Update the 3 small enum mappers at the bottom of `PaxUtils.java`:
   - `com.ebe.easylink.integration.exposed.manage.CardType` → `com.emvenhance.sdk.model.CardType`
   - `com.ebe.easylink.integration.exposed.manage.PinEnterMode` → `com.emvenhance.sdk.model.PinEnterMode`
   - `com.ebe.easylink.integration.manage.ETransResult` → `com.emvenhance.sdk.model.EmvTransResult`
4. Update `applyTmsParams(...)` to call `EmvTerminalClient.getInstance(context).updateParameterFiles(...)`.

---

### Step 4 — Update Payment Activities (`completeTransaction` & Single Tap `"03"`)

Apply the same import swap in:
- `SaleActivity.java`
- `RefundActivity.java`
- `BillPaymentActivity.java`
- `DepositActivity.java`
- `WithdrawActivity.java`

#### A. Chip 2nd GENERATE AC (`completeAndPrintSaleTransaction`)
```java
CompleteTransRequest completeTransRequest = new CompleteTransRequest();
completeTransRequest.setResponseCode(...);       // "00" or tag 8A
completeTransRequest.setOnlineAuthResult(...);   // "00" approved, "1" declined, "2" timeout
completeTransRequest.setIssuerAuthData(...);     // tag 91 hex or ""
completeTransRequest.setIssuerScript71(...);     // tag 71 hex or ""
completeTransRequest.setIssuerScript72(...);     // tag 72 hex or ""
completeTransRequest.setAuthCode(...);

EmvTerminalClient.getInstance(getApplicationContext())
        .completeTransaction(completeTransRequest, new TransactionCallback() {
            @Override
            public void onSuccess(TransResponse transResponse) {
                // "0".equals(transResponse.getResultCode()) -> Acknowledgement
                // non-"0" -> Reversal (same logic as before)
            }

            @Override
            public void onFailure(BaseResponse error) {
                // Reversal if saleResponse.getResponseCode() == 0
            }
        });
```

#### B. Mastercard Single Tap (`RC == 90`, `processingCode = "03"`)
```java
TransRequest transRequest = new TransRequest();
transRequest.setAmount(String.valueOf(amountFormatted));
transRequest.setCurrency(new Locale("en", "EG"));
transRequest.setProcessingCode(EmvSdkConstants.PROC_CODE_SINGLE_TAP_PIN); // "03"
transRequest.setEntryMode(EntryMode.CLSS.mode);
transRequest.setPinBlockEncryptType(PinBlockEncryptType.AES);
transRequest.setKeyIndex(EmvSdkConstants.DEFAULT_KEY_INDEX); // or RKI_TPK_KEY_INDEX (0x04)

EmvTerminalClient.getInstance(getApplicationContext())
        .startTransaction(transRequest, new TransactionCallback() {
            @Override
            public void onSuccess(TransResponse transResponse) {
                saleRequest1Tap_Mastercard = getSaleRequest();
                saleRequest1Tap_Mastercard.setPinBlock(transResponse.getPinBlock());
                saleRequest1Tap_Mastercard.setSingleTap("ST");
                saleRequest1Tap_Mastercard.setPosEntryMode(
                        Utils.getPOSEntryMode(posTransactionResult.getCardType(), true));
                callSaleProcess(0, saleRequest1Tap_Mastercard);
            }

            @Override
            public void onFailure(BaseResponse error) {
                setFailureReason(error.getResultMessage(), error.getResultCode());
                callReverseProcess();
            }
        });
```

#### C. Optional Cleanup
- You can call `EmvTerminalClient.getInstance(context).connect(null)` once in `App.onCreate()` to warm up the AIDL binding before the first sale (lazy auto-bind also works if skipped).
- If the user backs out of a screen mid-transaction, call `EmvTerminalClient.getInstance(context).cancelTransaction()`.

---

## 4. Verification & Troubleshooting on PAX A920

1. **Install both APKs (signed with the same keystore):**
   ```powershell
   adb install -r app-pax-signed.apk
   adb install -r momkn-acceptance-signed.apk
   ```
2. **Verify signature permission was granted:**
   ```powershell
   adb shell dumpsys package com.momkn.acceptance | findstr USE_EMV_TERMINAL_SERVICE
   ```
   Confirm `granted=true`. If `granted=false`, the two APKs do not share the same signing certificate.
3. **Grant PAX hardware permissions to the server APK (if not auto-granted by PAX OS):**
   Open the server app once or grant its permissions via PAX MDM/ADB.
4. **Watch logcat during your first test transaction:**
   ```powershell
   adb logcat -s com.emvenhance.sdk EmvLog PaxEmvBehavior PaxPinEntry EmvParamUpdater
   ```
   *(All client and server AIDL SDK logs share the single tag `com.emvenhance.sdk` via `SdkLog`.)*
5. **Recommended device test sequence:**
   - Apply EMV parameters (`updateParameterFiles`) → check `EmvParamUpdater` logs.
   - Chip sale (`INSERT`) → verify `startTransaction` returns Field 55 + `completeTransaction` runs 2nd GAC and returns `resultCode = "0"`.
   - Contactless sale (`CLSS`) → verify `startTransaction` returns immediately and terminal is no longer busy (`isTerminalBusy() == false`).
   - Contactless Mastercard RC `90` → verify Single Tap `"03"` opens online PIN pad without a second tap and returns `pinBlock`.
   - Cancel during card search / PIN → verify `AidlTransactionActivity` closes and `onFailure` returns `ResultCode.CANCELLED ("706")`.
