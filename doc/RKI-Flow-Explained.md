# RKI Flow, Explained Simply

**Branch:** `transactionStepObserver_rki`  
**Source of truth:** card acceptance `feature/develop_rki_pilot`  
**Audience:** someone who has never worked on this code before

---

## 1. The 10-second version

The terminal has a **secure chip** called the **PED**. Think of it as a small safe.

Onboarding means:

> Put the right secret keys into that safe, then prove the server is real.

A sale means:

> Put the sale details into a box sealed with one of those keys, encrypt the PIN with another, and send it.

If the server ever replies **999**, it means:

> “I do not trust your keys anymore. Start over, then try the sale again.”

That is the whole idea. Everything below is detail.

---

## 2. The keys, in plain language

| Key | Plain name | Where it lives | When it is used |
|---|---|---|---|
| **KEK** | Temporary starter key | Created in the app, written into `AES_TMK 2`, then deleted from memory | Only during step 3 of onboarding, in this pilot. It carries the next key from the server. |
| **MAK** | Main wrapping key | `AES_TMK 1` in the PED | Protects all other keys. The server and the code both call it `mak` / `MAK`. |
| **APP_TDK** | Setup-only key | `TDK 5` in the PED | Hides the terminal identity during onboarding and opens the service account. |
| **TDK** | Sale data key | `TDK 3` in the PED | Seals sale/refund requests and opens server answers. |
| **TPK** | PIN key | `AES_TPK 4` in the PED | Encrypts the customer's online PIN. |

Two useful words:

- **KCV** = a short fingerprint of a key. The terminal compares its fingerprint with the server's fingerprint. If they differ, the key is rejected.
- **HMAC signature** = a proof that the reply really came from the server and was not changed.

A **TR-31 block** is just a standard locked package: one key wrapped by another key. The app never sees the clear key inside.

---

## 3. Onboarding: the 7 steps

Entry point: `app/src/main/java/com/emvenhance/ui/OnboardingActivity.java:145` → `network/src/main/java/com/emvenhance/network/onboarding/OnboardingClient.java:81`.

The cycle first calls `resetCompletion()`. This clears the “onboarded” flag, so a half-finished retry can never be mistaken for a good onboarding.

### Step 1 — Get the server's secret phrase

`GET foundation/rki/offline/handshake`

The server returns **SACS**. The terminal saves it encrypted by the POS master key.

Simple meaning: *“Here is a secret I will use later to prove I am real.”*

Code: `OnboardingClient.java:116-119`.

---

### Step 2 — Get the server's public lock

`POST foundation/rki/offline/onboarding`

The terminal generates a random **challenge** and sends it.

The server returns its **public key** plus a signature. The terminal checks:

```text
HMAC(publicKey + challenge, SACS) == signature
```

If that check fails, onboarding stops immediately.

Simple meaning: *“Prove you are the server by signing my puzzle with the secret from step 1.”*

Code: `OnboardingClient.java:121-131`.

---

### Step 3 — Key exchange: the KEK

`POST foundation/rki/offline/key-exchange`

This is the step that was asked about earlier.

1. The terminal creates **24 random bytes** — AES-192.  
   Code: `OnboardingClient.java:44`, `151-152`.
2. It locks those bytes with the server's public key using `RSA/ECB/PKCS1Padding`.  
   Code: `RsaPublicKeyEncryptor.java:17-35`.
3. It sends the result as hex in `encryptedKek`.  
   Code: `KeyExchangeRequest.java:8-9`.
4. The server sends back the **MAK** as `mak`, plus `makKcv`.
5. The terminal:
   - writes the clear KEK into `AES_TMK 2`,
   - writes `mak` (TR-31) under the KEK into `AES_TMK 1`,
   - checks the KCV,
   - wipes the KEK bytes from memory.

Code: `OnboardingClient.java:150-175`.

Simple meaning: *“I send you a temporary key locked with your public lock. You send me my main key locked with that temporary key. I store it and destroy the temporary one.”*

> **Important:** steps 1–3 are the pilot's stand-in for real RKI. If RKI itself had already injected the MAK into the terminal, the cycle would start at step 4.

---

### Step 4 — Get the setup-only key

`GET foundation/rki/onboarding/handshake`

The server returns **APP_TDK** as a TR-31 block under the MAK. The terminal writes it to `TDK 5`.

Code: `OnboardingClient.java:88-92`.

Simple meaning: *“Here is a special key just for setting me up.”*

---

### Step 5 — Send identity and receive sale keys

`POST foundation/rki/onboarding`

The terminal builds its identity:

```json
{
  "systemAppKey": "...",
  "aggregatorAppKey": "...",
  "serialNumber": "..."
}
```

Code: `OnboardingIdentity.java:6-21`.

It seals that JSON with **APP_TDK** into `encryptedRequest` and sends it with empty identity headers.

Code: `EncryptedOnboardingRequest.java:8-9`, `HostHeaders.java:28-41`.

The server replies with:

- `serviceAccount`,
- `transactionKey` — this is the **TDK**,
- `pinKey` — this is the **TPK**,
- their KCVs,
- a signature.

The terminal checks:

```text
HMAC(transactionKey + transactionKeyKcv
     + pinKey + pinKeyKcv
     + serviceAccount,
     sn + systemKey + aggregatorKey) == signature
```

Then it writes TDK → slot 3, TPK → slot 4, checks both KCVs, and saves the service account encrypted.

Code: `OnboardingClient.java:93-101`, `182-200`.

Simple meaning: *“Here is who I am, hidden in a locked box. Now give me my sale key and PIN key, also locked, and prove the whole reply is genuine.”*

---

### Step 6 — Confirm

`POST foundation/rki/onboarding/confirm`

The terminal sends the **same** encrypted identity again.

Code: `OnboardingClient.java:105`.

Simple meaning: *“I got the keys. We are agreed.”*

---

### Step 7 — Get the access token

`POST authorization/token/pos`

The terminal exchanges the service account for an access token, saves it, and marks itself onboarded.

Code: `OnboardingClient.java:110-124`.

Simple meaning: *“Now give me the pass I need to call the payment APIs.”*

---

## 4. A tiny picture of onboarding

```text
1. SACS secret
2. public key + signature check
3. KEK (temporary)  ---> server ---> MAK
4. MAK             ---> APP_TDK
5. APP_TDK          ---> service account + TDK + TPK
6. confirm
7. access token

Result: keys are inside the PED safe; terminal is ready.
```

---

## 5. What happens during a sale

Before this work, every sale did a small key exchange first: generate a TEK, RSA-wrap it, call an exchange endpoint, then encrypt with the TEK.

That is now gone.

Now:

1. Check the terminal is onboarded and has a token.  
   Code: `SaleCommunicationBehavior.java:138-143`.
2. Build the normal sale/refund JSON.
3. Seal that JSON with **TDK** inside the PED.  
   Code: `SaleCommunicationBehavior.java:387-405`.
4. Put the encrypted PIN from **TPK** into `encPinBlock`.  
   Code: `SaleCommunicationBehavior.java:394`, `600-603`.
5. Send:
   ```text
   GeneralRequest {
     encSerializedRequest: <sealed with TDK>,
     asyncRequestId: <unique id>,
     encPinBlock: <encrypted with TPK>
   }
   ```
6. Open the server's answer with the same **TDK**.  
   Code: `SaleCommunicationBehavior.java:438-453`.

Refunds and the Single Tap resend use the same path.

Acknowledgement and reversal bodies are still plain — they were never encrypted.

### Failure behaviour

- If sealing with TDK fails → the request is **not sent**.
- If opening the answer fails → the terminal treats it as `SaleException`, because the sale may already have reached the host, so the reversal path stays relevant.
- If there is no onboarding / no TDK / no TPK → the sale is **not sent**.

---

## 6. PIN block in plain words

The online PIN is no longer encrypted with a temporary PEK made per attempt.

It is encrypted with the **TPK** that was injected during onboarding, in PED slot `AES_TPK 4`, using AES format 4.

Code:

- `vendor-pax/libs/sdk/poslib/.../PosDeviceUtils.java:43` — `INDEX_AES_TPK = 0x04`
- `vendor-pax/libs/sdk/emvservice/.../PinService.java:35-42`, `83-85` — mode `0x14`, AES, ISO 9564 format 4

---

## 7. Host status 999 — auto re-onboarding

Card acceptance uses `ErrorCodes.AUTO_RESET(999)`.

Meaning: *“This terminal's onboarding is no longer trusted.”*

Your branch does the same:

1. `hostStatusCode(Throwable)` extracts the status the same way card acceptance's `ErrorUtils.handleHttpException` does.  
   Code: `SaleCommunicationBehavior.java:273-294`.
2. If 999 appears on token refresh, sale, refund, or reversal → `reOnboard()`.  
   Code: `SaleCommunicationBehavior.java:200-210`, `224-236`, `342-349`.
3. `reOnboard()` runs the full 7-step cycle again: new MAK, APP_TDK, TDK, TPK, service account, token. It is composed as an Rx `Single`; the caller awaits it at the synchronous host boundary.  
   Code: `SaleCommunicationBehavior.java:243-265`.
4. The original call is retried **once**. The flag `afterReOnboarding` prevents a second loop.
5. If re-onboarding fails, the terminal is left marked not onboarded, so later sales are not sent.

---

## 8. What this branch changed

Four commits by Hassan on 26 Nov 2026:

| Commit | What it did |
|---|---|
| `13a6986` | Added `TerminalKeys` + `PaxTerminalKeys`: the PED slots and AES/TR-31/KCV operations. |
| `2815b82` | Replaced the HSM onboarding with the 7-step card-acceptance pilot cycle. |
| `d9e5d8c` | Removed the per-sale exchange; sale/refund sealed with TDK 3, PIN under TPK 4. |
| `f99d985` | Added 999 handling: re-onboard, then retry the call once. |

Old HSM-only code removed:

- exchange endpoint,
- `ExchangeRequest` / `ExchangeResponse`,
- `AesEnvelopeCrypto`,
- HSM onboard / handshake / confirm,
- per-attempt PEK provisioning in `PaxPinEntry`,
- `TransactionConfig.onlinePinKeyEncrypted`.

---

## 9. Safety checks that are stricter than card acceptance

Your implementation deliberately fails closed:

- the APP_TDK write result is checked; card acceptance ignores it,
- PKCS#7 padding is validated,
- `resetCompletion()` runs at the start of the cycle,
- the KEK is zeroed after use,
- a missing or short KCV never matches.

---

## 10. Upgrade warning

A terminal onboarded by the old HSM build is still flagged “onboarded”, but it has no RKI keys.

Its first sale will fail closed at the TDK sealing step, because there is no TDK in the PED.

**Action:** onboard once after installing this build.

---

## 11. Status of this work

Recorded in `doc/BACKLOG.md:66-76`:

- Built: `paxRkiPilotDevDebug`, `fakeRkiPilotDevDebug`, `ingenicoRkiPilotDevDebug`.
- Checked outside the repo with scratch JVM programs: envelope round-trip, wrong-key rejection, KCV matching, and 19 cases of status-999 extraction.
- **Not device-tested.**
- **Not run against rc-3-4.**
- The real host has **not been observed sending 999**.

---

## 12. One-sentence summary

> **Onboarding stores four trusted keys in the terminal's safe; sales use those keys to seal data and PIN; if the host ever says 999, the terminal rebuilds all keys and retries once.**

---

## Where to look in the code

| Topic | File |
|---|---|
| Key slots | `core/src/main/java/com/emvenhance/core/host/TerminalKeys.java` |
| PAX implementation | `vendor-pax/src/main/java/com/emvenhance/vendor/pax/PaxTerminalKeys.java` |
| Startup wiring | `vendor-pax/src/main/java/com/emvenhance/vendor/TerminalFactory.java` |
| Endpoints | `network/src/main/java/com/emvenhance/network/onboarding/OnboardingApiConnection.java` |
| 7-step cycle | `network/src/main/java/com/emvenhance/network/onboarding/OnboardingClient.java` |
| Envelope crypto | `network/src/main/java/com/emvenhance/network/crypto/PedEnvelopeCrypto.java` |
| RSA KEK wrap | `network/src/main/java/com/emvenhance/network/crypto/RsaPublicKeyEncryptor.java` |
| Sale path + 999 | `network/src/main/java/com/emvenhance/network/SaleCommunicationBehavior.java` |
| PIN key index | `vendor-pax/libs/sdk/poslib/src/main/java/com/pax/poslib/utils/PosDeviceUtils.java` |
| PIN block format | `vendor-pax/libs/sdk/emvservice/src/main/java/com/pax/emvservice/emv/pin/PinService.java` |
