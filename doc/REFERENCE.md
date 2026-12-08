# EasyLink — code reference

> Written from the code of branch **`transactionStepObserver`** (2026-11-12, `abfff24`). Every name here exists in the code.
> The drawings: `doc/EasyLink-EMV-Flows.html` / `.pdf` (and https://claude.ai/artifact/S69zGozrJmfoGCVe3VkAnh). This file is the short reference: where things are, who owns them, the rules.
> ⚠ = not fixed yet; the number in brackets is its `doc/BACKLOG.md` item. Last full device test at `19cc019` (chip, tap again); later work is device-tested only where it says so.
> If the code changed and this file did not, the code is right.

## Contents

1. [Where everything is](#1-where-everything-is)
2. [Who owns what](#2-who-owns-what)
3. [The sale and its steps](#3-the-sale-and-its-steps)
4. [EMV steps](#4-emv-steps)
5. [The way to the bank](#5-the-way-to-the-bank)
6. [EMV params](#6-emv-params)
7. [Threads](#7-threads)
8. [When you change something](#8-when-you-change-something)
9. [The difference with paxEmvBehaviorSplit](#9-the-difference-with-paxemvbehaviorsplit)
10. [The AIDL server (external host)](#10-the-aidl-server-external-host)

---

## 1. Where everything is

| What | Where |
|---|---|
| The terminal, the sale, its steps, cancel, the safe end | `core/.../terminal/PosTerminal.java` (+ `Transaction`) |
| The shared EMV: attempts, `goToStep`, `ask`, `askTheBank`, the 16 `onXxx` hooks | `core/.../terminal/AbstractEmvBehavior.java` |
| The EMV's way to the bank | `core/.../terminal/BankRequest.java` |
| The EMV step stream (banner, dispatch) and the APDU trace | `core/.../emv/EmvEngine.java`, `ApduTrace.java` |
| Field 55 | `core/.../emv/Field55.java` (+ `field55()` in each vendor) |
| The card | `core/.../card/CardPresence.java` (`isEmv()` / `isNonEmv()`), `EntryMethod` (CHIP, CONTACTLESS, MAGNETIC — was MAGSTRIPE until `61eb255` — MANUAL, ANY) |
| PAX: the steps, the kernel callbacks, the way to the bank | `vendor-pax/.../PaxEmvBehavior.java` |
| PAX: search, PIN, the bank's answer in PAX shape, readers, card data, setup, one attempt's notes, the POS master key | `PaxCardSearch`, `PaxPinEntry`, `PaxHostAnswer`, `PaxReaders`, `PaxCardData`, `PaxSetup`, `PaxKernelSession`, `PaxMasterKey` |
| Onboarding values at rest (public key, sacs, challenge, service account, token) | `network/.../onboarding/OnboardingState.java` + `core/.../host/MasterKey.java` |
| The contact kernel and its callbacks | `vendor-pax/libs/sdk/emvlib/dpas/.../contact/ContactProcess.java` (`EmvCallBackListener`) |
| The contactless kernels | `vendor-pax/libs/sdk/emvlib/.../contactless/ClssProcess.java` + `Clss*Process` (DPAS: `emvlib/dpas`) |
| The bank | `network/.../SaleCommunicationBehavior.java`, `HostApiClient.java` |
| Params (cache, XML, download) | `vendor-pax/libs/ours/bizentity/.../EmvParamService.java`, `EmvParamUpdater.java` |

## 2. Who owns what

Each piece of state has one owner and one copy:

| State | Owner |
|---|---|
| The terminal is busy | `PosTerminal.current` |
| The sale's state (running / ended / cancelled) | Its steps: `Transaction.decision()` (no field) |
| The sale's steps | `Transaction.steps` (`ReplaySubject`, also the lock; completes after the end) |
| The EMV steps | `EmvEngine.emvSteps` (one for the terminal, never completes) |
| Retry | `AbstractEmvBehavior` (`requestRetry` / `retryCount()`) |
| What an asked hook needs from the kernel callback (PAX) | `PaxKernelSession`: `tx.pinRequest`, `tx.candidates` (written by the callback right before `ask`) |
| The bank's answer, for the EMV | `AbstractEmvBehavior.bankAnswer()` (cleared at each attempt and at the end of `run`) |
| The bank's answer, for the safe end | `Transaction` → `OnlineRequest.answer` |
| What one attempt knows (PAX) | `PaxKernelSession` (new at each attempt) |

- The EMV (`AbstractEmvBehavior` + vendor) knows nothing of threads, the busy state or the bank; it has a `BankRequest` only.
- `PosTerminal` holds no EMV logic.
- The screen holds no sale state and knows no vendor.

## 3. The sale and its steps

Every step enters through one method, `publish` (it drops what comes after the decision, checked before the lock and again under it). `TransactionStepObserver` then runs the step's case in `dispatchTransactionStep`:

| Step | Method | Does |
|---|---|---|
| `TRANSACTION_STARTED` | `onTransactionStarted` | Moves the sale to the transaction thread (`runTransaction`) |
| `CANCELLING` | `onCancelling` | Stops the card search |
| `APPROVED` | `closeLast(ACKNOWLEDGING)` | If the bank approved the last request: acknowledge it (`closeAtHost`) |
| `DECLINED` | `closeLast(REVERSING)` | If the bank approved the last request and the card declined: reverse it |
| `ENDING` | `onEnding` | Reverse every request with no `ACKNOWLEDGING` / `REVERSING` for its id, if the bank may have approved it (after a cancel, `FAILED`, or an earlier attempt). Then free the terminal, deliver the end, complete the steps |
| Any other | — | A report for the screen: `ONLINE_*`, `CARD_*`, `SINGLE_TAP_PIN_REQUIRED`, `FAILED`, `ACKNOWLEDGING` / `REVERSING` / `CLOSING_COMPLETED`, `COMPLETED` / `ERROR` / `CANCELLED` |

**Order:** `TRANSACTION_STARTED → WAITING_FOR_CARD → CARD_DETECTED → … → ONLINE_REQUIRED → ONLINE_PROCESSING → ONLINE_COMPLETED → APPROVED | DECLINED → (ACKNOWLEDGING | REVERSING → CLOSING_COMPLETED) → ENDING → (REVERSING → CLOSING_COMPLETED)… → COMPLETED`, or `FAILED → ENDING → … → ERROR`, or `CANCELLING → ENDING → … → CANCELLED`.

**The state is the steps.** The first decision step delivered is the state. `decision()` looks through the stored steps for the first `CANCELLING`, `APPROVED`, `DECLINED` or `FAILED` (`TransactionStep.isDecision()`). `isRunning()` = no decision; `isCancelled()` = the decision is `CANCELLING`. The first decision wins; later ones are dropped.

| Decision | From | The end delivered last (`endOfDecision`) |
|---|---|---|
| `CANCELLING` | `cancel()` | `CANCELLED` |
| `APPROVED` / `DECLINED` | `finishApproved` / `finishDeclined` → `publish` (the step is forced there) | `COMPLETED` |
| `FAILED` + message | `finishError` / `fail(message)`, or the `finally` ("Transaction ended without an outcome") | `ERROR` with the same message |

- **Why `FAILED`:** `ERROR` is the end the screen shows, and the terminal stays busy until the closings finish. A failure needs a step at the moment it happens; the end comes later.
- **The end:** the `finally` of `runTransaction` makes sure there is a decision and publishes `ENDING`. The terminal stays busy until every closing is done; then `current = null`, then the end is delivered.
- **Nothing stays attached after the end** (`213762c`):
  - `onEnding` delivers the end, then `steps.onComplete()`: every subscriber is released without disposing. The steps stay readable (`decision()`, and a late subscriber gets them all, then the completion).
  - `AbstractEmvBehavior.run` ends with `forgetTransaction()` in a `finally`: the EMV dispatcher is disposed and `transaction`, `activeConfig` (it carries field 55), `activeCard`, `cardSearch`, `bankAnswer` are cleared. Vendors read these fields inside `run` only.
  - `emvSteps` never completes: it belongs to the terminal, and completing it would swallow the next sale's `goToStep`. The screen listens to it per sale, until the sale ends (`MainViewModel.emvStepsOfTrx`, `takeUntil`).
- **Cancel:** `cancel()` publishes `CANCELLING`. The EMV stops at its next `goToStep`. The thread is never interrupted.
- **A vendor only reports:** `AbstractEmvBehavior.publish` drops any decision or end step.
- **Retry:** the EMV asks for it (`requestRetry`); `run` then starts a new attempt from `TERMINAL_INITIALIZATION`, in the same sale.
- ⚠ The cases run while the lock is held, including the bank calls of the closings. So `publish` checks the decision before taking the lock, and `cancel()` never waits for a closing. Steps that may wait for the bank or a person stay reports, with no case.

## 4. EMV steps

**Rules.** Nobody calls an `onXxx` hook directly; `goToStep` does. `goToStep` drops the step and returns `false` when the sale has ended or was cancelled (with a "step dropped" trace line). The dispatch is synchronous on the transaction thread (no `observeOn`, no serialize). A callback that waits for a person calls `ask(step, detail, failClosed)`: the step is shown, then its hook asks the person and **returns** the result, which is the kernel's answer (`failClosed` when the sale ended before or meanwhile).

| # | EmvStep | Contact (PAX) | Contactless granular | Contactless atomic | Swipe / Manual |
|---|---|---|---|---|---|
| 0 | TERMINAL_INITIALIZATION | New `PaxKernelSession` + `prepareKernel`, then `searchCard()` | = | = | = |
| 1 | SEARCH_CARD | `PaxCardSearch.search` | = | = | = |
| 2 | APPLICATION_SELECTION | `runContactAppSelect` (`EMVAppSelect`) | `runContactlessAppSelect` | = | — |
| 3 / 4 | WAIT / FINAL_APPLICATION_SELECTION | Asked from inside 2: `emvWaitAppSel` → `onWaitAppSelect` → `ask`; the hook returns `chooseApplication(tx.candidates)` | = | = | — |
| 5 | READ_APPLICATION_DATA | `runContactReadAppData` (`EMVReadAppData`) | `runContactlessReadAppData` | From `onReadCardOk`, after 6 (no work) | `CARD_READ` → 13 |
| 6 | SET_TRANSACTION_DATA | `runContactSetTransactionData` (9C) | `runContactlessSetTransactionData` | From `onReadCardOk`, before 5 (no work) | — |
| 7 | OFFLINE_DATA_AUTHENTICATION | `runContactCardAuth` (`EMVCardAuth`) | `runContactlessCardAuth` | — | — |
| 8 | PROCESS_RESTRICTIONS | `runContactStartTransaction` (`EMVStartTrans` = PR + CVM + TRM + TAA + 1st GAC); then 13 if the card goes online, else the stage ends | `runContactlessProcessRestrictions` → `runContactlessStartTransaction` (the same) | The one call does it all, then the same | — |
| 9 | CARDHOLDER_VERIFICATION | Online PIN, asked from inside 8 (the PIN circle below); the hook returns `enterPin(tx.pinRequest)` | Online PIN, called after the kernel returns | = | — |
| 10 | OFFLINE_PIN_VERIFICATION | Offline PIN, asked from inside 8; the hook returns `enterPin(tx.pinRequest)` | — | — | — |
| 11 / 12 | TERMINAL_RISK_MANAGEMENT / ACTION_ANALYSIS | Not published (inside `EMVStartTrans`) | = | = | — |
| 13 | ONLINE_AUTHORIZATION | `askTheBank()` (first line of the hook, every card), then `runContactOnline`: always 14 (the 2nd GAC) | `runContactlessOnline`: 14 if the bank approved, else the end; `pinRequired` → `runSingleTap` → 13 again (§5) | = | `askTheBank()`, then `finishNonEmv`: the result is `bankAnswer()` |
| 14 | ISSUER_AUTHENTICATION | `runContactIssuerAuthentication`: `EMVCompleteTrans` (ARPC + scripts + 2nd GAC), then the stage ends | `runContactlessIssuerAuthentication`: Visa: the second tap + `Clss_IssuerAuth_Wave`, then the end | = | — |
| 15 | SCRIPT_PROCESSING | Not published (the scripts run inside 14) | Visa second tap only: `Clss_IssScriptProc_Wave` | — | — |

**Contactless, one column per kernel** (drawn side by side in Flows §8; read from our code, not yet checked against EMVCo's books):

| | Mastercard (Book C-2, granular) | Visa (Book C-3, granular) | Amex (Book C-4, atomic: one `startTransProcess`) |
|---|---|---|---|
| Entry Point (Book B) | `preTransProcess` → `Clss_AppSlt_Entry` → `Clss_FinalSelect_Entry` → `ClssKernelProcessFactory` | = | = |
| 6 SET | `CoreInit_MC` · `SetParam_MC` · `SetFinalSelectData_MC` | `CoreInit_Wave` · `SetReaderParam_Wave` · `SetVisaAidParam_Wave` · `SetTransData_Wave` | `CoreInit_AE` … `SetTransData_AE` |
| 5 READ | `InitiateApp_MC` (GPO) · `ReadData_MC` | `Proctrans_Wave` (GPO + records + AC type) | `Proctrans_AE` · `addDRL` · `ReadRecord_AE` |
| next | 7 ODA: CAPK only | **8 PR** `ProcRestric_Wave` | `CardAuth_AE` |
| next | 8 PR: no call | **7 ODA** `CardAuth_Wave` | `StartTrans_AE` (PR · CVM · TRM · TAA · GAC) |
| decides | `TransProc_MC_MChip` / `_Mag` → See Phone? | `GetCvmType_Wave` | `GetCvmType_AE` → See Phone? |
| 9 online PIN | `ask(9)` (+ Single Tap) | `ask(9)` | `ask(9)` |
| 13 | `askTheBank` | `askTheBank` | `askTheBank` |
| 14 | `completeTransProcess` (2nd tap) | 2nd tap: `FinalSelect_Entry` · `IssuerAuth_Wave` | `CompleteTrans_AE` (2nd tap) |
| 15 | — | `IssScriptProc_Wave` | — |

The other seven (JCB C-5, D-PAS C-6, UnionPay C-7, eftpos, Mir, RuPay, PURE) are in PAX's SDK but deleted by the parameter download; their call order is listed in Flows §8. ⚠ The source of truth is EMVCo Books A, B and C-2 / C-3 / C-4; matching each cell against them is still to do (the books are not in the repo).

- **Each step does its own work, then hands over** (`advanceContactStage` / `advanceContactlessStage`). The end of the stage (`finishContactStage` / `finishContactlessStage`: close the reader, read the result) runs in the last step that works, or where the path stops. If the sale has already ended, the result is not read twice.
- **A step is published only where the kernel does its work** (rules 1 and 11). Two labels were removed: `SCRIPT_PROCESSING` at every approval (`cf04104`, it ran no script) and `CARDHOLDER_VERIFICATION` before an offline PIN (`93a798a`, its hook did nothing).
- **No `TRANSACTION_COMPLETION`:** no vendor did kernel work there, so it is gone (16 hooks). The outcome is reported once: `completeApproved` / `completeDeclined` → `finishApproved` / `finishDeclined`, or `finishError`.
- **The kernel's order wins, not the numbers** (PayWave: PR, then ODA; atomic kernels announce 5 and 6 when the kernel says they happened).
- Every hook is `protected abstract`: a vendor that forgets one does not compile. `onTerminalInitialization` must end with `searchCard()`.

### The PIN circle (`ask`)

During a native call the kernel can stop and ask a question through a callback. The callback asks the step that owns the question with `ask`; that step's hook runs **inside** the step that called the kernel and returns the answer; the kernel carries on from where it stopped:

```
① step 8 (PROCESS_RESTRICTIONS) calls the kernel: EMVStartTrans — the thread waits inside it
② the CVM needs a PIN → EMVCallback.cEMVGetHolderPwd (JNI) → ContactProcess.emvGetHolderPwd(tryFlag, remainCnt, pinData)
③ ContactProcess guards: online and offline mixed → EMV_DATA_ERR; pinData[0] ≠ 0 → the kernel's status (1 = timeout)
④ → PaxEmvBehavior.onCardHolderPwd: tx.pinRequest = …, then ask(9 online | 10 offline)
⑤ → ask: goToStep shows the step (false → USER_CANCEL, no PIN pad), then runs its hook:
     onCardholderVerification / onOfflinePinVerification → enterPin(tx.pinRequest) → PIN pad → returns the result
⑥ ← ask returns it (USER_CANCEL if the sale was cancelled while the pad was open)
⑦ ← setCallBackResult(result): result = …, cv.open() → cEMVGetHolderPwd's cv.block() returns → the kernel carries on with the CVM
⑦b offline only: the kernel → EmvDeviceImpl.setPinInputParam → pedVerifyPlainPin / pedVerifyCipherPin
     → the PED's keypad → VERIFY APDU → the card's SW1 SW2 (below)
⑧ offline PIN wrong (63Cx) → emvVerifyPINfailed → EMV_OK → the kernel asks again: back to ② (one try less)
⑨ EMVStartTrans returns (TRM → TAA → 1st GAC) → step 8 hands over to 13 (ARQC) or ends
```

- `ask` is three checks: the step shown? → the hook's result → the sale still running? The hooks of steps 3 / 4 / 9 / 10 return `int` and are run by `ask` only (the dispatch switch skips them, so a hook never runs twice). Tests: `AskStepTest` (cancel before → no question; cancel while open → `failClosed`; the step shown before the hook).
- A hook only gets `(config, card)`, so the callback leaves the question's data in the session first (`tx.pinRequest`, `tx.candidates`).
- A hook that throws goes out through `ask`: `ContactProcess` catches it and answers `USER_CANCEL`.
- Application selection is the same circle: `EMVAppSelect` → `emvWaitAppSel` → `onWaitAppSelect` → `ask(3 / 4)` → the hook returns the dialog's index, or the only application.
- Contactless has no PIN callback: the kernel returns first, then our code calls `onCardHolderPwd(true, …)` itself (CVM = online PIN, and Single Tap).

**The offline PIN: who checks it (PCI mode).** `setPciMode((byte) 1)` makes the kernel drive the PED. Step 10's hook only opens the screen (`PaxPinPad("Enter Offline PIN (n left)")`, `EmvDeviceImpl.setPinCallback(pad)`) and returns `CONTACT_OK`. Then, inside `EMVStartTrans`:

```
kernel → EmvDeviceImpl (IDevice, set once in EmvFlowRuntime: DeviceManager.setIDevice)
  setPinInputParam(lengths, 60 s)            ← setPinLenSet(offlinePinLengths()) "4,…,12" ("0,…" with bypass) · setPciTimeout
  pedVerifyPlainPin   (CVM 01, plaintext by ICC)
  pedVerifyCipherPin  (CVM 04, enciphered by ICC; RsaPinKeyL2 = the card's PIN key modulus / exponent + ICC random)
    → PED: its own keypad → VERIFY APDU to the card → SW1 SW2 → iccRespOut (2 bytes) → DEVICE_PROC_OK
  kernel reads the SW:
    9000        PIN right → 9F34 …02 → TRM → TAA → 1st GAC
    63Cx        wrong, x tries left → emvGetHolderPwd again (form row 3, Pass)
    6983 / 6984 blocked → the kernel goes on by the CVM list (TVR byte 3)
  cancel / timeout / PED error → pinCallback.onCancel / onTimeout / onError (closes the pad) → DEVICE_PEDERR_*
```

- Our code touches the screen only. The PIN, its encryption, the VERIFY and the decision stay in the PED, the kernel and the card; the PIN never passes through the app.
- Example: 9F34 = `04 03 02` = enciphered PIN verified by the card, successful.
- `emvGetHolderPwd` with `pinData[0] ≠ 0`: `ContactProcess` answers that status, no pad (`1` = timeout); other values are not named in the jar, not assumed.
- Read from the code, not traced on a device.

**How the kernel waits** (`EMVCallback` in PAX's `EMV_v105.jar`, read with `javap`): the native kernel does not call our listener directly; it calls a Java method of `EMVCallback`, and that method waits for `setCallBackResult`:

```java
// EMVCallback (PAX, decompiled)
public int cEMVGetHolderPwd(int tryFlag, int remainCnt, byte[] pinData) {
    result = -14;                                   // default, before any answer
    if (listener != null) {
        cv = new ConditionVariable();
        listener.emvGetHolderPwd(tryFlag, remainCnt, pinData);  // ContactProcess
        cv.block();                                 // waits for setCallBackResult
    }
    return result;                                  // back to native EMVStartTrans
}
public void setCallBackResult(int value) { result = value; cv.open(); }
```

- What waits is `cv.block()` inside `EMVCallback`. We call `setCallBackResult` on the same thread before the listener returns, so `block()` returns at once.
- Without `setCallBackResult`, `cv.block()` waits forever: the terminal hangs. So every `ContactProcess` callback calls it on every path.
- A listener that throws never reaches `cv.block()`; the exception goes back into the native call. So `ContactProcess` catches `Throwable` and answers `EMV_USER_CANCEL`.
- The `ConditionVariable` lets an answer come from another thread (PAX's design); we answer on the same thread.
- The default `-14` (no listener) is not named in the jar; its meaning is not assumed.

**The kernel's callbacks** (`ContactProcess.EmvCallBackListener`, new at each attempt in `preTransProcess`, so its counters start fresh):

| Callback | The kernel calls it | What we do |
|---|---|---|
| `emvWaitAppSel` | In `EMVAppSelect`, to choose / confirm the application | Asks a person: `onWaitAppSelect` → `ask(3 / 4)` |
| `emvGetHolderPwd` | In `EMVStartTrans`, when the CVM needs a PIN | Asks a person: the circle above |
| `emvVerifyPINfailed` | The offline PIN was wrong | `EMV_OK`; the kernel asks again or goes on |
| `emvVerifyPINOK` | The offline PIN was right | Log only |
| `emvSetParam` | After application selection, before GPO | Data: `resetParam(AID)` (9F33 / 9F40 / 9F35, PIN bypass) |
| `emvInputAmount` | The kernel needs the amount | Data: amount and other amount |
| `emvUnknowTLVData` | The kernel needs a tag it does not have | Data: 9A, 9F1E, 9F21, 9F37, FF01; any other → −1 |
| `certVerify` | PBOC cardholder ID check | `EMV_DATA_ERR` (not supported, fail closed) |
| `emvAdviceProc` | Advice | Log only |
| `cRFU2` | Reserved | Returns 0 |

## 5. The way to the bank

```java
// AbstractEmvBehavior — the EMV asks the bank
protected AuthResult askTheBank()          // field 55 + card data → bankRequest.send(config); keeps the answer and returns it
protected final AuthResult bankAnswer()    // reads it, never asks again
// PosTerminal — attach(this::sendToBank), once, in its constructor
public AuthResult sendToBank(config)       // names the request, records it, ONLINE_*, communication.connectToHost(sent)
// SaleCommunicationBehavior — connectToHost: token → exchange → sale / refund (plain steps)
```

- **Why `attach`:** `PosTerminal` needs the behavior in its constructor, and the behavior needs `sendToBank`, which exists only after. So it is wired once, right after (setter injection).
- **`askTheBank` always keeps its answer**, even when it returns early (no field 55 → `failed`; cancelled → declined "17"), so the vendor reads the real reason.
- **`startOnlineProcess()` and `confirmCard()`** are only in PAX's interfaces: neither the kernel nor our code calls them. Going online is the `ONLINE_AUTHORIZATION` step. The card-read work (9F1C, `CARD_READ`) is in `onReadCardOk`, which the kernel calls after the read and before it decides.
- **Only an ARQC goes to the bank** (a refund like a sale). The exception: a TC (`RESULT_OFFLINE_APPROVED`) on this online-only terminal is sent without an ARQC, and the bank's answer is the result. An AAC is a decline.

**The safe end** (`case APPROVED` / `case DECLINED` for the last request, `ENDING` for the rest):

| Answer | Sent |
|---|---|
| Approved, the decision is APPROVED, the last request | Acknowledgement (`orchestration/acknowledgement`) |
| Approved with any other end, or an earlier request | Reversal (`orchestration/reverse`) |
| `failed` (sent, no usable answer) | Reversal |
| `notSent`, declined or `pinRequired` | Nothing |

**`notSent`** is decided by the network only (`answerOf`): any failure before sending, `Token refresh: …`, `Exchange: …`, and `Sale:` with no connection or HTTP 401 / 403. Anything else after the sale was sent is `failed`.

| Timeout | Value |
|---|---|
| Each payment call: `callTimeout` (`HostApiClient.createForPayments`), synchronous adapter; each call on its own, exchange + sale ≤ 90 s (`8a5b4b5`) | 45 s |
| `PosTerminal.sendToBank` (safety net) | 90 s |
| `closeAtHost` (safety net) | 60 s |

- ⚠ **The 90 s and 60 s nets do not cut the wait:** `connectToHost` / `acknowledge` / `reverse` are `fromCallable` with no `subscribeOn`, so they run on the transaction thread and `timeout` returns only when the call does (a 500 ms timeout waited 3124 ms). The real bound is `callTimeout`. An answer after the timeout is thrown away as `failed` → reversal (safe for the money). The fix (`subscribeOn(io)`) needs a decision.
- ⚠ An acknowledgement / reversal is sent once, with no stored journal (0.15). ⚠ Not tried with the bank; that they need the `mToken` is an assumption.
- **Field 55** (`Field55.TAGS`): each tag once since `eb934bb` (the repeated 9F09 / 9F33 / 9F34 / 9F35 / 9F41 of the old app removed); 9F41 is still 00000000. ⚠ Not tried with the bank yet.
- **Logs (tag `SaleComm`, debug builds):** `CHIP_DATA (field 55 sent)`; `SALE_RESPONSE:Serialized: {…}` (the decrypted JSON); `SALE_RESPONSE decoded: RC=… message=… authCode=… rrn=… | chipData 91(ARPC)=… 8A(ARC)=… 71=… 72=…` (`5756a70`; `REFUND_` for a refund; `none` when a tag is missing). No answer (e.g. `HTTP FAILED: Canceled` at the `callTimeout`) → neither response line.

**The two keys: TEK and PEK.** Every online sale uses two fresh AES-128 keys (16 random bytes, `SecureRandom`), both RSA-wrapped with the bank's public key from onboarding (`RsaPublicKeyEncryptor`, PKCS#1 v1.5):

| | TEK (transaction key) | PEK (PIN key) |
|---|---|---|
| Protects | the request and answer bodies | the online PIN block only |
| Made by | `SaleCommunicationBehavior.newTek()` | `PaxPinEntry.provisionOnlinePinKey` (`ensureOnlinePinKey`) |
| Lives in | app memory only (network) | the PED: `AES_TPK` at index 1 (`INDEX_AES_PEK`), written in the clear (source index 0); clear in app memory for a moment |
| Lifetime | one sale request (new per exchange; a Single Tap resend reuses it) | one attempt, made at the first need: the online PIN pad (step 9) or the first online request (step 13) |
| To the bank | `transactionKey` in the exchange | `pinKey` in every exchange, PIN or not |
| Used as | `AesEnvelopeCrypto` AES/CBC/PKCS5, IV in front → `encSerializedRequest`; decrypts `encSerializedResponse` | the PED's PIN block (ISO 9564 fmt 4) → `encPinBlock` in the sale (and inside the sale body) |

```
 PaxPinEntry / PED (PEK, once per attempt)            SaleComm (TEK, once per request)            Bank
 ① PEK = 16 random bytes
 ② erase index 1 · writeAesKey(src 0 = clear → AES_TPK 1, PEK)   ✗ refused → PedDevException → online PIN fails
 ③ RSA(bank key, PEK) → pinKey
 ④ step 9: getEncryptedPinData(PAN) → PIN typed on the PED → PIN block under the PEK
                                                      ⑤ TEK = 16 random bytes · RSA → transactionKey
                                                      ⑥ exchange: transactionKey + pinKey + AES_TEK(body) ──▶
                                                      ⑦ sale: AES_TEK(body) + encPinBlock ───────────────▶  RSA → TEK, PEK
                                                                                                          PEK → PIN block → check
                                                      ⑧ answer AES_TEK(…) ◀── decrypted with the TEK ◀───
```

**The code at every stage** (where to look; Flows §4 shows the lines):

| # | Stage | Key | Code |
|---|---|---|---|
| 1 | PEK made — once per attempt, at the first need | PEK | `PaxPinEntry.enter (online branch, step 9) · PaxEmvBehavior.addOnlineRequestData (step 13)` |
| 2 | PEK written into the PED, then RSA-wrapped | PEK | `PaxPinEntry.provisionOnlinePinKey` |
| 3 | The PIN block, made by the PED under the PEK | PEK | `PaxPinEntry.enter (online branch)` |
| 4 | The PEK and the PIN block handed to the network | TEK + PEK | `AbstractEmvBehavior.askTheBank → PaxEmvBehavior.addOnlineRequestData → PosTerminal.sendToBank` |
| 5 | TEK made and RSA-wrapped — once per sale request | TEK | `SaleCommunicationBehavior.send / newTek / encryptTek` |
| 6 | The exchange: wrapped TEK + wrapped PEK + body under the TEK | TEK + PEK | `SaleCommunicationBehavior.prepareExchangeRequest · GeneralRequest.forExchange` |
| 7 | The sale: body under the TEK + the PIN block | TEK + PEK | `SaleCommunicationBehavior.callSale / prepareSaleRequest · GeneralRequest.forSale` |
| 8 | AES with the TEK, both ways | TEK | `AesEnvelopeCrypto.encrypt / decrypt · SaleCommunicationBehavior.decrypted` |
| 9 | Single Tap resend: the same TEK, no new exchange | TEK | `SaleCommunicationBehavior.callSale / send` |

- Two keys, two jobs: the TEK hides the message on the wire; the PEK hides only the PIN, and only the PED holds it. The PIN never reaches the app.
- No bank public key: no TEK can be sent (the sale is `notSent`); the PEK is written but not sent.
- The PEK goes with every exchange because a Single Tap PIN comes in a resend with no exchange (same id, same TEK).
- Source index 0 = "in the clear", not "a TLK in slot 0": nothing has to be injected. PAX's demo does the same (`PedHelper.writeTDKForDecrypt` "write plainTex TDK" with source 0; `Device.writeTMK` = `writeKey(TLK, 0, …)`), and so does the old app (`PaxUtils.writePekAES` = our PEK write; `writeAESPedKey` writes a fresh master key with `writeAesKey(TMK, 0, …)`; `write3DesPedKey` writes even a TLK with `writeKey(TMK, 0, TLK, …)`). The PEK in the PED is the PEK sent.
- ⚠ A production PED may refuse a clear key write (security policy / PCI): the write throws, the log says "the PED refused the clear write of the PIN key?", every online PIN fails. No KCV (`KCV_NONE`).
- ⚠ From PAX's demo and the old app's code, not PAX's documentation; proven by an online PIN on the device (form rows 4, 5).
- Not device-tested on this branch (form rows 4, 5, 7, 9).

**The PED's slots** (what each index holds):

| Index | Key | Written by | When |
|---|---|---|---|
| source **0** | none — "the value comes in the clear" | (every write below uses it) | — |
| **0x01** | PEK, `AES_TPK` (`INDEX_AES_PEK`) | `PaxPinEntry.provisionOnlinePinKey` | once per attempt, at the first need |
| **0x20** | POS master key, AES-192 (written as `TMK`) | `PaxMasterKey.generatePOSMasterKey` | once, at start-up, when no generation date is stored |

**Secrets at rest: the POS master key** (`39792d3`, as the old app: `PaxUtils`, `MomknKeysUtils`, `KeyConstants`). `OnboardingState` keeps the bank's **public key**, **sacs**, **challenge** and **service account** encrypted; the **access token**, its expiry and the flags stay plain.

```
start-up   TerminalFactory.create → PaxMasterKey.generatePOSMasterKey(app)
             no "generation_date" in prefs "pos_master_key" →
             eraseKey(TMK, 0x20) · aesKey = 24 random bytes (AES-192)
             writeAesKey(TMK, 0, 0x20, aesKey, KCV_NONE) · store the date (dd-MM-yyyy)
           → OnboardingState.useMasterKey(new PaxMasterKey())
save       savePublicKey(v) → save(): encryptDataByMasterKey(v)
             '@' up to a multiple of 16 → calcAes(0x20, fixed IV, ENCRYPT, CBC) inside the PED
             prefs: "public_key" = hex, "public_key_padding" = the '@' count
read       getPublicKey() → read(): calcAes(0x20, fixed IV, DECRYPT, CBC) → drop the counted '@'
             failure → null + one log line, no data
fixed IV   {0,1,2,3,4,5,6,7,8,9,0,0x0A,0x0B,1,2,3}   (the old app's getIv)
```

- **`MasterKey`** (core) is the seam: the network never imports PAX. Fake / ingenico install none, so the values stay plain there.
- **`useMasterKey` is static**, set once in `Application.onCreate` (through `TerminalFactory.create`), so the six places that do `new OnboardingState(context)` did not change.
- **The TEK / PEK are unchanged:** `getPublicKey()` returns the same string. If it cannot be decrypted it is `null` → the sale is `notSent` ("No host public key on file"), the PEK is written but not sent — fail closed.
- Not ported on purpose (Ebram's choice): the 9-day rotation, the automatic reset on failure, encrypting the access token. Not ported: the old app's logging of the key and the plain data.
- ⚠ **No migration:** a terminal that held these values in the clear reads `null` after the update and must be onboarded once.
- ⚠ A PED that refuses the write at 0x20 is only logged; the first save (onboarding) then fails — fail closed.
- Tests (outside the repo): `OnboardingStateMasterKeyTest` (network, 4), `PaxMasterKeyTest` (vendor-pax harness, 4). Not device-tested: `writeAesKey` at 0x20, `calcAes`, the first onboarding after the update.

**The public key's cycle** (`OnboardingClient.runOfflineCycle`, once): handshake → the bank's **SACS** (stored encrypted) → `onboard(challenge = random)` → `publicKey + serviceAccount + signature` → `HmacSigner.verify(publicKey + challenge + serviceAccount, SACS)` (HMAC-SHA256; a wrong signature fails onboarding, nothing stored) → publicKey, challenge, serviceAccount stored encrypted → `confirm(HMAC(challenge, SACS))`. **Every sale:** `getPublicKey()` (decrypted in the PED) → RSA(TEK) = `transactionKey`, RSA(PEK) = `pinKey` → the bank opens both with its private key.

| | Bank public key (RSA) | POS master key | TEK / PEK |
|---|---|---|---|
| Kind | asymmetric (the bank keeps the private half) | AES-192 | AES-128 |
| From | the bank, at onboarding (signed) | the terminal, once | the terminal, per request / attempt |
| Lives in | prefs, encrypted by the master key | PED 0x20 | TEK app memory · PEK PED 0x01 |
| To the bank | — | **never** | yes, RSA-wrapped |
| Protects | the TEK and PEK on the way | what is kept at rest | the messages / the PIN |

**PIN block: ISO 9564 format 4** (`PinService`: `getPinBlock(INDEX_AES_PEK, …, 0x14)`; format 0 with 3DES got "HSM command error" from the bank):

```
Format 0 (3DES, 8 B):  PIN 0|L|PPPP|F…F  XOR  PAN 0000|12 rightmost digits (no check digit)  → 3DES
Format 4 (AES, 16 B):  PIN 4|L|PPPP|A…A|16 random nibbles  → AES → XOR PAN M|full PAN|0…  → AES
```
Format 4: AES not 3DES, 16 bytes not 8, the whole PAN not 12 digits, a different block every time (random fill), encrypted twice.

**The PIN block, stage by stage** (the RSA never touches the block; it wraps the keys):

```
① PED   PinService.getEncryptedPinData → ped.getPinBlock(INDEX_AES_PEK 0x01, pinLen, PAN, 0x14, 60 s)
        PIN field 4|L|PIN|A…|random  → AES(PEK) → XOR PAN field M|PAN|0…  → AES(PEK) → PIN block 16 B
② app   tx.lastOnlinePinBlock → addOnlineRequestData: bcd2Str → hex → config.withOnlinePinBlock
③ net   sale body {…, "pinBlock": hex, …} → AES-CBC(TEK, random IV) → encSerializedRequest
        + "encPinBlock": the same hex, outside the body
④ keys  PEK → RSA(bank public key) → pinKey · TEK → RSA → transactionKey   (both in the exchange)
⑤ bank  RSA private → PEK, TEK · TEK opens the body · PEK: AES⁻¹ · XOR PAN · AES⁻¹ → the PIN → verify
```

**AES in short:** symmetric (the same key both ways → RSA only carries it: hybrid encryption); 128-bit block, 128 / 192 / 256-bit keys (ours 128 for TEK / PEK, 192 for the master key); CBC chains the blocks from an IV (random per message for the TEK; the old app's fixed IV for the master key, local storage only); padding to 16 (PKCS5 for the TEK, `'@'` + count for the master key).

**Mastercard Single Tap** (`35ce685`, contactless only): a Mastercard sale under the CVM limit goes without a PIN, and the bank may answer RC 90. No second tap:

```
ONLINE_AUTHORIZATION → askTheBank() (no PIN) → network: RC 90 + contactless + Mastercard AID + sale + no PIN block
  → AuthResult.pinRequired (the network keeps id, TEK, headers for one resend)
runContactlessOnline → runSingleTap → SINGLE_TAP_PIN_REQUIRED (report)
  → onCardHolderPwd(online, no bypass) → CARDHOLDER_VERIFICATION → PIN pad
  → ONLINE_AUTHORIZATION again → askTheBank (+ PIN block)
  → PosTerminal.sendToBank: the same OnlineRequest + asyncRequestId (pinRequired()), its answer replaced
  → network: same id + TEK, no token / exchange, singleTap "ST"
  → the answer as any other: approved → ISSUER_AUTHENTICATION → APPROVED → ACK; declined → DECLINED
```

- `pinRequired` is neither approved nor failed: never reversed. The resend is the same request, so it is closed once.
- **No loop, three guards:** network: RC 90 with a PIN is a plain decline. Core: one request, one closing. PAX: the PIN once per attempt (`tx.singleTapPinEntered`); a second request → DECLINED.
- The PIN key goes with every exchange (`pinKeyToSend`), one key per attempt (`ensureOnlinePinKey`).
- ⚠ Open (4.11): RC 90 as HTTP 4xx becomes `failed` + a reversal and Single Tap never starts; the resend's posEntryMode is 071 (an assumption). ⚠ Not tried on a device or with the bank.

## 6. EMV params

- **The database (GreenDAO) is the source:** filled from JSON once (`ConfigInit`), then from the host file on Download (`EmvParamUpdater.applyFromZip`).
- **The cache** (`EmvParamService`) is a copy in memory, reloaded right after a change (`c5641de`): every DAO write (`BaseDaoHelper` insert / update / delete, except `TransData`) and every config write (`ConfigParamService`) calls `EmvParamService.onDataChanged()` → `reload()` (`loadFromDatabase`, 13 params). Many writes in one go (`ConfigInit`, `EmvParamUpdater.applyFromZip`) sit between `beginBatch()` / `endBatch()`: the cache is emptied during the batch and reloaded once at its end. A reload that throws leaves the cache empty; the first sale loads it (`getCachedEmvParam`). Not device-tested.
- **The kernel keeps nothing:** the params are loaded into it at every attempt (`preTransProcess`).
- Contact: what the host file does not bring keeps its value. Contactless: the host file is the whole truth; a kernel it does not bring is deleted.
- TID / MID / MCC / merchant name do not come from the host file (`OTHERCONFIGURATION` is skipped on purpose).
- ⚠ CAPKs are not checked (expiry, checksum).
- A schema change: the DAO is edited by hand + uninstall on the device.

## 7. Threads

| Thread | Runs | Never |
|---|---|---|
| main | The screen, `acceptCard` (the busy check), `cancel()`, the dialogs (app choice, PIN), the banner (`emvSteps` with `observeOn(main)`, per sale until its end) | Any blocking work |
| transaction (`transactionScheduler`) | The whole sale: init, search, EMV, the bank (`blockingGet`), the closings | Interrupted; more than one sale |
| print | `printReceipt`, in order | — |
| `Schedulers.io()` | Params download, onboarding | — |

The two executors are not shut down in `dispose()`; fine today, as there is one `PosTerminal` for the app's whole life.

The kernel and every callback run on the transaction thread only. It waits for main during the app-choice and PIN dialogs, so a dialog must close at every end. ⚠ A cancel does not interrupt the online PIN entry (1.2).

## 8. When you change something

1. **The kernel's order first**, not the enum's. A step shows where the kernel really works.
2. **The work goes in `onXxx`**; a callback that needs a person calls `ask`, and the asked hook returns the answer.
3. **Fail closed:** no answer = `USER_CANCEL` / online failed / decline; never an offline approval.
4. **Contact ≠ contactless:** one runner each.
5. **`goToStep`, never a direct call**, and no `observeOn` inside the behavior.
6. **One owner per piece of state** (§2); no second flag.
7. **A new sale step with work:** a case in `dispatchTransactionStep`. If it may wait for the bank or a person before the end is decided, make it a report.
8. **The PAX SDK** (`emvbase`, `emvlib*`, `poslib` …) is touched only for a clear EMV reason.
9. **Tests:** this branch carries code only. The tests live outside it (`transactionStepObserver-tests.zip`, sent with these docs) and run with javac + JUnit; then the device with the `report_easylink.xlsx` rows.

## 9. The difference with paxEmvBehaviorSplit

The older branch (`paxEmvBehaviorSplit` / `-tests`) works the same way, with:

| Here (`transactionStepObserver`) | There |
|---|---|
| `askTheBank()` / `bankAnswer()` | `authorizeOnline()` / `tx.lastAuth` in each vendor |
| The bank and the issuer are two steps after `PROCESS_RESTRICTIONS`; the card-read work in `onReadCardOk` | Both inside the `PROCESS_RESTRICTIONS` hook; `confirmCard` after the 1st GAC |
| `BankRequest.send` (its own file), `PosTerminal.sendToBank` | `AbstractEmvBehavior.Authorizer.authorize`, `PosTerminal.authorize` |
| `CommunicationBehavior.connectToHost` | `CommunicationBehavior.authorize` |
| `ONLINE_AUTHORIZATION` / `onOnlineAuthorization` | `START_ONLINE_PROCESS` / `onStartOnlineProcess` |
| `TransactionStepObserver` as the one way in, `ENDING` with a closings loop, the state from the steps (`decision()`, `FAILED`), no `TRANSACTION_COMPLETION` | The switch called from several places, `onEnd` with a loop, `CLOSED`, an `end` field |
| `TERMINAL_INITIALIZATION` starts the search | `run` starts the search with an `if` |
| `field55()` abstract, `Field55.TagReader` | `readIccTag` abstract, `IntFunction` |
| `CardPresence.isEmv()` / `isNonEmv()` | `AbstractEmvBehavior.isNonEmv(card)` |
| The issuer step builds the PAX answer from `bankAnswer()`; no second announcement | `tx.issuerResponse`; a second announcement in `onlineDenied` / `onlineCardDenied` |
| The network as plain steps, `callTimeout` 45 s, synchronous adapter, `closeAtHost` 60 s | An Rx chain (`flatMap`), no `callTimeout`, `closeAtHost` 15 s |

## 10. The AIDL server (external host)

> Written from branch **`transactionStepObsrever_rki_aidl`** (2026-12-08, `0ae0fe6`). The drawing: `doc/AIDL-Flow.png` (source `doc/AIDL-Flow.svg`).

![AIDL server flow](AIDL-Flow.png)

The server APK is a drop-in EasyLink replacement for `momkn_card_acceptance`. The client owns the host conversation; the terminal runs the card and hands the online request back over the binder.

| What | Where |
|---|---|
| The AIDL contract (`startTransaction`, `completeTransaction`, `updateParameterFiles`, `cancelTransaction`, `isTerminalBusy`) | `sdk-aidl/src/main/aidl/.../IEmvTerminalService.aidl`, `ITransactionCallback.aidl` (oneway) |
| The client (bind, in-flight calls) | `sdk-aidl/.../EmvTerminalClient.java` |
| The exported service | `app/.../aidl/EmvTerminalService.java` (permission `com.emvenhance.sdk.permission.USE_EMV_TERMINAL_SERVICE`) |
| The per-sale "bank" that is really the client | `app/.../aidl/ExternalHostSession.java` (a `CommunicationBehavior`) |
| DTO ↔ core | `app/.../aidl/AidlMapper.java` |
| The screen | `AidlTransactionActivity`, `AidlUiHost` |

### Bind

1. The client calls `EmvTerminalClient.connect()`. `bind()` resolves action `com.emvenhance.sdk.ACTION_EMV_TERMINAL_SERVICE`, binds an explicit intent, waits up to 15 s (`DEFAULT_BIND_TIMEOUT_MS`).
2. `EmvTerminalService.onBind()` returns the `IEmvTerminalService.Stub`.
3. Each client call is an in-flight handler; if the binder dies, the client fails it locally.

### `startTransaction(TransRequest, ITransactionCallback)`

1. **Guards:** null callback → ignored; no permission → `UNAUTHORIZED_CALLER`; null request → `INVALID_REQUEST`.
2. **Map:** `AidlMapper.toTransactionConfig` — amount → `amountMinor` (bad → `INVALID_AMOUNT`); processing code → type (`03` SINGLE_TAP_PIN, `20`/`09` REFUND, `01` CASH_IN, else SALE); entry-mode mask, tag list, PIN key index, AES PIN block, reference number, currency.
3. **Session:** a new `ExternalHostSession` is the sale's `CommunicationBehavior`.
4. **Screen:** `AidlUiHost.beginSession` + `AidlTransactionActivity.launch` (its cancel → `cancelActiveSession`).
5. **Start:** `terminal.startTransaction(config, session)` → `PosTerminal.startTransaction` takes the busy lock (`current`; held → `TERMINAL_BUSY`) and publishes `TRANSACTION_STARTED`.
6. **Watch the client:** the active session is kept and `linkToDeath` is set on the client's binder; the client dies → `cancelActiveSession("Client process disconnected")`.
7. **Steps:** `tx.steps()` → `session.onTransactionStep(event)`; at the end, `clearSession`.

### The card (same as any sale — §3, §4)

8. `TRANSACTION_STARTED` → `runTransaction` on the transaction thread → `AbstractEmvBehavior.run` (attempts).
9. The EMV steps through `PaxEmvBehavior`: `TERMINAL_INITIALIZATION` (SINGLE_TAP_PIN goes straight to `runExternalSingleTapPin`) → `SEARCH_CARD` → application selection → `READ_APPLICATION_DATA` → `SET_TRANSACTION_DATA` → ODA → restrictions → CVM (`enterPin` → `PaxPinEntry`, the request's key index) → TRM → TAA (1st GAC, ARQC) → `ONLINE_AUTHORIZATION` → `askTheBank()`.

### Online = back to the client

10. `askTheBank()`: Field 55 (`field55()`, `PaxTerminalTags` fills empty terminal tags) → `withIccData`; `addOnlineRequestData` adds PAN, track 2, holder, online PIN block, `EmvTransactionResult` (MAG/manual: expiry from Track 2).
11. `PosTerminal.sendToBank`: `ONLINE_REQUIRED`, `ONLINE_PROCESSING`, a request id, then `session.connectToHost(sent)` — blocking, 90 s cap.
12. `ExternalHostSession.connectToHost`:
    - `AidlMapper.toTransResponse(config)` → `TransResponse` (F55, PAN, tracks, PIN block, AID, TVR, TSI, ATC, ARQC, card type, PIN mode, tag-list values).
    - `deliverStartSuccess`: screen dismissed, **`callback.onSuccess(TransResponse)`** — the answer to `startTransaction`.
    - **Chip (INSERT):** `waitingForCompletion`, then waits on `completionLatch` up to **85 s** (no answer → online failed).
    - **CLSS / MAG / Single Tap PIN:** returns `AuthResult.approved("", "00", null, null)` at once; the sale ends and the terminal is free without `completeTransaction`.

### `completeTransaction(CompleteTransRequest, cb)` — chip only

13. Same guards; no session waiting → `NO_PENDING_TRANSACTION`.
14. `session.complete`: `AidlMapper.toAuthResult` — approved (online result approved, or RC `00`) / failed (`ONLINE_AUTH_FAILED`) / declined (RC, default `05`); ARPC (91) and scripts 71 + 72 joined. `completionLatch.countDown()`.
15. `sendToBank` stores the answer on the `OnlineRequest`, publishes `ONLINE_COMPLETED`.
16. Contact: `runContactOnline` → `ISSUER_AUTHENTICATION` → `completeContactIssuerAuthentication` (`completeTransProcess`: ARPC, scripts, **2nd GAC**) → `checkContactResult` → approved / declined / online failed / offline denied / fallback.
    Contactless: `runContactlessOnline` (the synthetic `00` → contactless issuer step → `checkContactlessResult`; PIN required → `runSingleTap`).

### The end

17. The decision: `APPROVED` / `DECLINED` / `FAILED` / `CANCELLING`. `closeLast` sees `closesAtHost() == false` → **no acknowledgement, no reversal**; only a note that the caller owns it.
18. `ENDING` → `onEnding`: no reversals (same reason), the busy lock freed, then `COMPLETED` / `ERROR` / `CANCELLED`; the steps complete.
19. `ExternalHostSession.onTransactionEnded`:
    - `onSuccess` never sent (failed / cancelled before online) → start callback `onFailure(CANCELLED | TRANSACTION_FAILED)`.
    - Chip after completion → complete callback: `COMPLETED` + approved → `onSuccess(SUCCESS, ONLINE_APPROVED)`; `COMPLETED` + declined → `onSuccess(TRANSACTION_FAILED, ONLINE_DENIED)`; error / cancel → `onFailure`.
20. `EmvTerminalService` clears the session and unlinks the death recipient.

### Beside the sale

- **Steps to the client:** each `TransactionStep` → `callback.onStep(name, message)` (and the screen) **until** `onSuccess`; none after.
- **Cancel:** `cancelTransaction()`, the screen's cancel, or the client's death → `cancelActiveSession`: `cancelPendingCompletion` (a waiting chip sale gets decline `17`) + `transaction.cancel()` → `CANCELLING` → `CANCELLED`.
- **Timeouts:** 85 s for `completeTransaction` (session); 90 s for the online call (`onlineTimeoutMs`).
- **`updateParameterFiles`:** `emvParams().applyFromZip` / `applyFromFolder` on the IO scheduler → `onUpdateDone` / `onFailed`.
- **`isTerminalBusy`:** `PosTerminal.isBusy()` (the busy lock).
