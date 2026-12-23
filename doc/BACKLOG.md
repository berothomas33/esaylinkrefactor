# BACKLOG.md — what is missing, broken or risky (2026-10-20; status 2026-10-27)

A whole-project gap scan on `rxTransactionDesign` (`0bee281`). Four read-only scans covered core +
UI, PAX, network, and params + build. Every item names a file and line that was read. Items marked
✔ were re-checked by hand; "unverified" means the code points to it but a device or spec is needed
to prove it. Nothing here is fixed yet. Read with `CLAUDE.md` (rules, §11 open list) and
`REFERENCE.md` (flows).

- **§11** = already in `CLAUDE.md` §11 (yes / partly / no).
- Severity: **H** money, card data, hang or crash · **M** wrong behavior or missing feature ·
  **L** hygiene.
- One experiment = one commit. Show the native call order for EMV fixes. Device-test after.


## ⚠ CRITICAL — the SDK AAR inside card acceptance (2026-12-23, nosale at `48ae528`)

Found by reading card acceptance's `SaleActivity` (pasted by Ebram, 23/12) against the SDK on
`transactionStepObserver_rki_pinpad_sdk_nosale`. Not device-tested; card acceptance not built here.

| # | Sev | Where | What |
|---|---|---|---|
| **C.1** | **H — CRITICAL** | card acceptance `SaleActivity.completeAndPrintSaleTransaction` (the `8A` block) → our `SdkMapper.toAuthResult` (`:190`) → `HostAnswer.of` | **An approved sale can be read as declined and reversed.** When the bank's `chipData` has tag 8A, card acceptance writes its value over **both** `responseCode` and `onlineAuthResult` (`setOnlineAuthResult(respCode)`; that field takes only "00" / "1" / "2" / "3"). If `Tlv2Map` returns the value as hex (8A "00" = `3030`), `HostAnswer` sees a code that is not all zeros → **declined** → the card gives AAC → `completeTransaction` answers 709 → card acceptance sees `saleResponse == 0` and **reverses a sale the bank approved**. Checked with javac against the real `SdkMapper` (23/12): `rc=00 oar=00` → APPROVED; `rc=3030 oar=3030` → DECLINED; `rc=51 oar=1` → DECLINED; `oar=2` → FAILED. **First check:** the log line `response Tag 8A : …` on a sale with chip data (`00` = fine, `3030` = the bug). **Fix, to decide:** (a) card acceptance drops the 8A override (the bank's `responseCode` is already there), or (b) the SDK reads a 4-hex-digit ASCII code (`3030` → `00`) and ignores an `onlineAuthResult` it doesn't know. |
| C.2 | H | card acceptance `SaleActivity` (90 branch) → `SdkMapper.toTransactionConfig:52` | Its Single Tap still starts a new transaction with "03" → refused 702 since `9f8e4a2` → it reverses. The SDK's way since `48ae528`: `completeTransaction(onlineAuthResult = "3")` in the same sale, then the "ST" sale, then the final `completeTransaction`. A ready `SaleActivity` was handed over (23/12, scratch, outside the repo). |
| C.3 | H | card acceptance completes only `INSERT && App.canWriteIssuerScript()`; `HostBridge.waitsForBank:168` | Since `48ae528` a tap (CLSS) waits for `completeTransaction` like a chip. Not completed → the transaction thread waits up to 85 s, the next sale gets 705. A chip without `canWriteIssuerScript` waits too. |
| C.4 | M | card acceptance `SaleViewModel` LiveData; each `callSaleProcess` adds observers | If `saleResponseFailed` is a plain (sticky) `MutableLiveData`, the "ST" resend's new observer gets the old 90 at once → a wrong final `completeTransaction` while the "ST" sale is in flight. Fine if it is a `SingleLiveEvent`. Unverified (ViewModel not seen). |
| C.5 | M | `EmvTerminalClient.deliverTxSuccess:381` | Our callbacks run on the SDK's transaction thread, not main. card acceptance's `NetworkChecker.checkConnectionAndPrompt` runs inside `onSuccess` before its `mainHandler.post`: a dialog there could crash. Unverified (`NetworkChecker` not seen). |
| C.6 | M | `HostBridge` wait (85 s) vs card acceptance's TIME_OUT retries (×2) | The 85 s include card acceptance's retries; a late `completeTransaction` gets 708 → card acceptance reverses, even if the bank approved. Safe, but slow banks lose sales. |
| C.7 | M | `HostBridge.onTransactionEnded:248` | The "3" call's callback is called twice: once with the PIN block (`EMV_ONLINE_REQUEST`), and again if the sale ends before the final `completeTransaction`. The host app must act on the first only. |

Kept as decided (23/12): the transaction thread blocks until the answer (success, failure or
the 85 s); the main thread stays free. The Single Tap flag `tx.singleTapPinEntered` is reset by
`onTerminalInitialization` (`PaxEmvBehavior:92`) at every sale; a second "PIN required" declines.


## Status on `transactionOwnsSteps-oct27` (2026-10-28, code at `9a590d4`)

`transactionOwnsSteps` holds the code before 27/10 (`30cd5aa`); its own BACKLOG says what differs.

Re-checked item by item against the code (not device-tested unless said). In the tables below
✅ = fixed, ◐ = partly; the rest are still open as written.
Device-tested on `19cc019`: chip sale and tap again (form #11) — both work. Nothing after
`19cc019` is device-tested (ack / reversal, not-sent failures, `emvFinished`, the trace retry
label, the PAX module moves — `pax-libs/`, then `vendor-pax/libs/` — and the core's packages by owner).

**New since 25/10** (`3d5fea1`, `30cd5aa`, `28d79cb`; see `REFERENCE.md` §2.7):
- **0.5 ◐** acknowledgement / reversal are sent after the end (below).
- **The EMV no longer ends the transaction**: `finish*` report the outcome to
  `Transaction.emvFinished`, which sets the outcome and the end together under the lock — the
  APPROVED-then-CANCELLED race is gone; a behavior's `publish` drops outcome / end steps.
- **Online failed names its step** (`Token refresh:` / `Exchange:` / `Sale:` / `Refund:`), and a
  failure the host certainly couldn't have approved is `AuthResult.notSent` (no reversal).

| # | Now | Where it shows in the code |
|---|---|---|
| ✅ 0.1 | Back = Cancel | `SearchCardFragment`: `OnBackPressedCallback` → `cancelAndClose` |
| ✅ 0.3 | No response code = online failed, not approved | `SaleCommunicationBehavior.toAuthResult` (`responseCode` is an `Integer`; `null` → `AuthResult.failed`) |
| ✅ 0.4 | `certVerify` / `emvVerifyPINfailed` answer the kernel | `ContactProcess`: `setCallBackResult(EMV_DATA_ERR / EMV_OK)` |
| ✅ 0.6 | See Phone / Try Again reported with `EMV_OK` retry instead of declining | `checkContactlessResult` checks them before the result code |
| ✅ 0.7 | The selected AID's MCK (PIN bypass) reaches the kernel | `ContactProcess.resetParam` → `EMVSetMCKParam` |
| ✅ 0.8 | CAPK / revocation lists never `null`; every parameter in the cache | `capkConvert`; `5755adb` (`loadFromDatabase` → `toEmvProcessParam`, guarded by `EmvParamServiceCacheTest`) |
| ✅ 0.9 | One DB transaction per section; any DB change reloads the cache | `EmvParamUpdater.replace` (`callInTx`) → `EmvParamService.invalidate()` |
| ✅ 0.10 | A CAPK / revocation without RID, KeyID (or SN) is skipped | `EmvXmlParamParser` ("… — skipped") |
| ✅ 0.14 | `tryAgain()` capped like See Phone | `MAX_TAP_RETRIES` on `engine.getRetryCount()` |
| ✅ 1.1 | App select: no answer → `USER_CANCEL` | `AbstractAppSelectDialog.NO_ANSWER` → `askStep` fail-closed |
| ✅ 1.3 | One offline PIN pad on screen | the previous `tx.activePinPad` is dismissed before a new one |
| ✅ 3.2 | "Insert EMV param" (JSON seed) is debug-only | `MainActivity`: `BuildConfig.DEBUG` |
| ✅ 3.11 | One cache for the process | `EmvParamService.cache` (static, `synchronized`) |
| ✅ 6.2 | `MainActivity` has no Cancel button any more | `activity_main.xml` |
| ✅ 6.11 | A retry is the next turn of the attempt loop, not a nested search | `PosTerminal.Transaction.run` / `attempt` |
| ◐ 1.2 | App select gives up when the transaction ends; online PIN still can't be cancelled (60 s) | `selectBlocking(labels, () -> !isRunning())` |
| ◐ 1.5 | An ERROR shows "Failed", not "Declined"; but Retry is still offered after "the host didn't answer" → a second authorization (handoff risk #3) | `SearchCardFragment.showOutcome` |
| ◐ 3.1 | The seed flag is set after the seed finishes; the seed still runs on its own thread, so a sale can start mid-seed | `PaxTerminal.ensureEmvConfigInitialized` |
| ◐ 6.3 / 6.4 | A screen that subscribes late (rotation) gets every step replayed (`Transaction.steps()` is a `ReplaySubject`); not device-tested | `PosTerminal.Transaction` |
| ◐ 0.5 | Ack / reversal sent after every online transaction; fire-and-forget, no journal (0.15) | `PosTerminal.Transaction.closeOnline`, `SaleCommunicationBehavior.acknowledge / reverse` |

Still open, re-checked: 0.2 (PAN / TVR / field 55 result panel shown in release — only the
APDU trace is debug-gated), 0.11 (`RELEASE` hard-coded `false`), 0.12
(a live mToken is still a literal in `HostAppKeys`), 0.13 (`Level.BODY` in every build), 1.4,
1.8 (no host public key → a warning only), 1.9, 1.12 (Ingenico / Fake `approveAlways`), 1.13,
1.14, 2.1, 2.3, 2.5 (`TagsTable.TAC_DENIAL = 0xDF8121`), 3.3, 3.7, 3.8, 4.1, 4.3 (75 s per call,
no `callTimeout`; `PosTerminal.authorize` still caps the whole call at 90 s), 5.1, 5.3, 6.6
(amount 0 accepted), 6.7. Not re-checked: the rest.

## Status on `transactionStepObserver_rki` (2026-11-26, code at HEAD)

`13a6986` (RKI keys in the PED), `2815b82` (the pilot's onboarding cycle) and `d9e5d8c` (RKI sale:
TDK 3 / TPK 4, no exchange) built pax / fake / ingenico RkiPilotDevDebug; none device-tested or run
against rc-3-4.

**Done, unverified:** card acceptance's host code **999** (`ErrorCodes.AUTO_RESET`) —
`SaleCommunicationBehavior.hostStatusCode` reads the status from the HTTP code (401 / ≥ 408) or the
error body's `statusCode`, as `ErrorUtils.handleHttpException` does (including 404 with no error
body); a 999 on token refresh / sale / refund / reversal re-onboards (`runOfflineCycle`) and makes
the call once more, with a guard against a second auto-reset on the retry. Scratch-checked outside
the repo against real Retrofit `HttpException`s from `Response.error(...)`: 19 cases, 0 mismatches.
Still open: no device test, no host trace of 999, and no journal if the re-onboarding itself fails.

---

## 0. Do first (money, PCI, hangs)

| # | Sev | Where | What | §11 |
|---|---|---|---|---|
| ✅ 0.1 | H ✔ | `ui/SearchCardFragment`, `AmountFragment:87` (`addToBackStack`) | **Back does not cancel the sale**: no `OnBackPressedCallback`; the ViewModel lives on, the search / EMV continues, a card tapped now goes to the host with no screen | no |
| 0.2 | H ✔ | `SearchCardFragment:134-143,205-211`, `MainActivity:70`, `PaxEmvBehavior` `KEY_PAN` | **Full PAN shown and printed in release** (with TVR/TAC/IAC/field 55); only the APDU trace is `BuildConfig.DEBUG`-gated | no |
| ✅ 0.3 | H ✔ | `network/.../SaleResponse.java:19` + `SaleCommunicationBehavior.toAuthResult:497-506` | **Fails open**: `responseCode` is an `int` → missing field = 0 = APPROVED; approved RC always forced to "00" | no |
| ✅ 0.4 | H ✔ | `emvlib/dpas/.../ContactProcess.java` `certVerify` / `emvVerifyPINfailed` | No `setCallBackResult` → the native side blocks forever (javap: `cv.block()` no timeout) → terminal BUSY until restart | yes |
| ◐ 0.5 | H | `PosTerminal.Transaction.closeOnline`, `SaleCommunicationBehavior.acknowledge / reverse`, `HostApiConnection` (`orchestration/acknowledgement`, `orchestration/reverse`) | ~~No reversal / no acknowledgement~~ — **sent since `3d5fea1`**: ack for the last host-approved request when the transaction reported APPROVED and ended COMPLETED; reverse for one the host approved and the transaction didn't complete (2nd GEN AC AAC, cancel, error) or that got no usable answer; nothing for a decline or `notSent` (`30cd5aa`: token refresh, exchange, 401/403, no connection). Still open: fire-and-forget (0.15); that ack / reverse need mToken is assumed (same headers as the sale); not tried on the host | yes |
| ✅ 0.6 | H ✔ | `PaxEmvBehavior.checkContactlessResult:1059-1087`; `ClssPayPassProcess:185-197`, Mir :126, DPAS :155-172 | SEE_PHONE / TRY_AGAIN / TRY_ANOTHER_INTERFACE built with `ret == EMV_OK` fall into the OK branch → **decline**. Likely root of **#10 See Phone** on Mastercard phones | yes |
| ✅ 0.7 | H ✔ | `ContactProcess.resetParam:469` | `EMVGetMCKParam` where `EMVSetMCKParam` is meant → the selected AID's PIN-bypass never reaches the kernel; AID[0]'s applies to all | yes |
| ✅ 0.8 | H ✔ | `bizentity/.../EmvParamService.capkConvert:975-985`, `getCachedEmvParam:842` → `ContactProcess:88,116` | No revocations (or no AIDs) → list stays **null** → NPE in `preTransProcess` → every sale "Terminal initialization failed", contactless too | partly |
| ✅ 0.9 | H | `EmvParamUpdater:121-137,156-178`, `BaseDaoHelper:80-91` | `deleteAll` + `insert` not in one tx, insert errors swallowed, `changedDatabase()` ignores the delete → empty tables + stale cache → 0.8 after restart. Fix: one `runInTx`, throw, count deletes | yes (cache gap no) |
| ✅ 0.10 | H | `CapkRevokeBean.getKeyIDByte:95`, `EmvXmlParamParser:235` | Missing KeyID → `""` → `byte[0][0]` → AIOOBE on every reload → no transaction runs | no |
| 0.11 | H ✔ | `bizentity/build.gradle:15` (+ bizlib, emvbase), `DaoManager:52-62` | `RELEASE` hard-coded `false` → **DB never encrypted** (SQLCipher off), SQL value logging on in release; `DATABASE_PWD` silently a placeholder. Enabling needs migration / uninstall | no |
| 0.12 | H | `network/.../HostAppKeys.java:29-32,62-66` | Live mToken JWT + fixed app keys / accountId in source and git history (rotate them); `BuildConfig.MTOKEN_TEMP` read by nothing | partly |
| 0.13 | H | `HostApiClient:36-37`, `HostHeaders:47,64,106` | OkHttp `Level.BODY` + header logging **in every build**: bearer token, apiKey, mToken, SACS, envelope keys | yes |
| ✅ 0.14 | H | `PaxEmvBehavior.tryAgain:2321-2326` | Kernel-made `RESULT_TRY_AGAIN` has no cap → endless re-tap loop (JCB/RuPay/Mir/PayPass once 0.6 is fixed) | yes |
| 0.15 | H | `PosTerminal.sendToBank` / `closeLast` / `onEnding` / `closeAtHost` | **No reversal journal**: a reversal (or ack) that fails is logged, not stored or retried — after a timeout or a crash the host must reverse on its own (no ack). **Plan (05/11, after the device test; not started):** a small journal written **before** each send, not after. `sendToBank`: before the sale → "REVERSAL pending" for its id (if the app dies mid-sale, it is reversed at the next start); after the answer → removed for `notSent` / declined / `pinRequired`, kept for approved / `failed`. `case APPROVED` → turned into "ACK pending", then sent: removed on success, kept on failure. `case DECLINED` / `ENDING` → the reversal sent: removed on success, kept on failure. **Retry** what is pending at app start and in `ENDING` after every transaction (terminal still busy). **Where:** a core interface `ClosingJournal` (`add` / `update` / `remove` / `pending`), the app implements it with SharedPreferences like `OnboardingState`; a record = id, ACK / REV, transactionType, attempts. Not the old PAX `TransDataDbHelper` dup records (a vendor entity with dozens of columns; the core can't see it) — kept for now (05/11). **Open questions for Ebram:** (1) does the host accept the same ACK / reversal twice for one `asyncRequestId` (a retry may repeat one whose answer was lost) — ask the host team; (2) retry when — app start + after every transaction, or also before each new sale (the sale would wait); (3) stop when — after N attempts, after a time, or never, with a warning on the screen while one stays pending. | yes |

---

## 1. Payment safety / fail closed

| # | Sev | Where | What | §11 |
|---|---|---|---|---|
| ✅ 1.1 | M ✔ | `AppSelectDialog.selectBlocking:46-53` | Timeout / no Activity returns **index 0** = selects an app (rule 4 says `USER_CANCEL`) | no |
| ◐ 1.2 | M | `AppSelectDialog`, `PaxEmvBehavior:1898`, `PinService:47` | Cancel can't interrupt app-select (30 s) or online PIN (60 s); dialogs not dismissed on cancel | no |
| ✅ 1.3 | M | `PaxEmvBehavior:1868-1871`, `EmvDeviceImpl.pedVerifyPlainPin:234-271` | Each offline PIN request makes a new `PaxPinPad`; the previous is orphaned; a correct PIN never dismisses its pad | no |
| 1.4 | M, unverified | `PaxEmvBehavior:2221-2230`, `ClssPayWaveProcess:466` | Visa 2nd tap doesn't wait for a card: prompt, then `Clss_FinalSelect_Entry` at once → card-denied after host approve (form #12) | no |
| ◐ 1.5 | M | `SearchCardFragment:186-190,273-274` | Every ERROR shows "TRANSACTION DECLINED" — incl. "host didn't answer" → operator retries a sale that may be approved (with 0.5: double charge) | no |
| 1.6 | M | `PaxEmvBehavior:959-982` vs `CLAUDE.md §7` | A sale whose kernel gave **TC** goes to the host without ARQC and a host approve is accepted. `REFERENCE §5` = code; decide if that is the rule. (Refunds: settled 01/11 — production cards ask for an ARQC on a refund; the old "refund AAC → host" case was an assumption and is removed: an AAC is a decline) | no |
| 1.7 | M | `ContactProcess:288-307`, `ClssPayPassProcess:267-271` | CVM mapping: contact 0x03/0x05 (offline PIN + sig) → `hasPin=false`; PayPass CDCVM → `CVM_OFFLINE_PIN` → `hasPin=true` to the host | no |
| 1.8 | M, unverified | `PaxEmvBehavior:1985-1998` | Online PIN goes ahead with no host public key; a refused clear PEK write (source idx 0, not a TLK) shows as "cancelled"; PEK never wiped; `ped.setIntervalTime(1,1)` | no |
| 1.9 | M | `ContactProcess:118-120`, `PaxEmvBehavior:1701-1729` | No contact AIDs → `setEmvAndMCKParam` throws → whole `prepareKernel` fails (contactless too). Catch per kernel | no |
| 1.10 | M | `network/.../tlv/BerTlv:41,51`, `IssuerResponseFields:27-31` | TLV reader: ≤2-byte tags, 1-byte lengths; scripts as values only, first of each (PAX may want whole 71/72 TLVs — unverified) | no |
| 1.11 | M, unverified | `SaleCommunicationBehavior:500` → `PaxEmvBehavior:2503` | Decline RC `5` → "5" → 8A is 1 byte, not "05" | no |
| 1.12 | M | `FakeEmvBehavior:90,198-206`; `IngenicoTerminal:25` (`approveAlways`) | Fake approves offline / on `null` auth; **an Ingenico prod×live build approves every card** (no variant filter) | partly |
| 1.13 | L | `AbstractEmvBehavior.authorizeOnline:217-219` | Cancel returns `declined("17")` (host-shaped) instead of `failed` | no |
| 1.14 | L | `ClssMirProcess:299-308` | `while(true)` on TRY_AGAIN, no cap / wait / cancel (seed-only: download deletes Mir) | no |
| ✅ 1.15 | M | `AbstractEmvBehavior.finish*` → `PosTerminal.Transaction.emvFinished` | APPROVED then CANCELLED: a cancel between the outcome and COMPLETED. Fixed in `28d79cb`: outcome and end are set under one hold of the lock | yes |
| 1.16 | M | `SaleCommunicationBehavior.classify` | A sale / refund HTTP 4xx other than 401/403 is still reversed (only 401/403 decided as "not sent"); decide the rest of 4xx | no |
| 1.17 | L, unverified | `PaxCardSearch.pollUntilCardOrTimeout` / `stop` | **A cancel just before `polling()` starts may not stop it.** The loop checks `cancelled` (= not running), then calls `cardReaderHelper.polling(...)`; a cancel landing between the two calls `stopPolling()` before the poll exists. If PAX doesn't keep that stop for the next poll, the poll waits its timeout (up to 30 s), the terminal busy, then ends CANCELLED. Delay only: the end is already CANCELLED, a card found then is dropped (no EMV), no money moves. Same window as in `PaxTerminal` before `9a911d1`. Check on the device (cancel right as the search starts); fix if needed: `stop()` marks a flag the loop reads right after `polling()` returns early, or re-checks `cancelled` and calls `stopPolling()` again once `polling` has begun | no |

## 2. Contactless kernels

| # | Sev | Where | What | §11 |
|---|---|---|---|---|
| 2.1 | M | `PaxEmvBehavior:145,1079,2234` | `clsLastNeedSeePhone` survives across transactions; only Amex/Mir/Pure read it → a Visa/MC See Phone skips `Clss_CoreInit_AE` on a later Amex tap; Mir/Pure first See Phone always declines | no |
| 2.2 | M | atomic kernels (Amex, JCB, Mir, PBOC, Pure, RuPay, DPAS) | No tests, no form rows; Pure TRY_AGAIN → RESELECT (deletes candidate); TODOs: PBOC torn (:71,:96), Mir/Pure/PayWave exception file; ODA never published | no |
| 2.3 | L, unverified | `PaxEmvBehavior:914-923` | `isNeedSecondTap=false` → `completeTransProcess` never runs for EFT/Amex/JCB/Pure/PBOC (REFERENCE §4 says EFT does) | no |
| 2.4 | L | `ClssProcess:237-246` | Atomic reselect loop can land on a granular kernel without its stages | no |
| 2.5 | M | `PaxEmvBehavior:2449`, `TagsTable:39` | TAC Denial read from DF8121 (PayPass-only) → empty/wrong for contact & PayWave (display only) | yes |
| 2.6 | — | #11 "tap again" | Code path looks right; no root cause. Suspect a return code outside {ICC_CMD_ERR, ICC_RESET_ERR, CLSS_TRY_AGAIN}, or no `PiccDevException` on a short tap — needs a device log | yes |

## 3. Parameters / database

| # | Sev | Where | What | §11 |
|---|---|---|---|---|
| ◐ 3.1 | M | `ConfigInit:51,60-71,125-137`, `PaxTerminal:107-108` | Seed on a fire-and-forget thread; flag set **before** it finishes; failures never retried; a sale can start mid-seed; `insertTerminalConfig` on a throwaway instance | partly |
| ✅ 3.2 | M | `VendorDebugPanel:17-21`, `activity_main.xml:108` | "Insert EMV param" visible in release: re-seeds demo JSON over host params, duplicates CAPKs/revocations, revives removed kernels (rule 7) | no |
| 3.3 | M | `assets/capk.json` | 88 CAPKs: 76 expired, 9 bad SHA-1, 8 duplicate (RID,index); no validator anywhere | yes |
| 3.4 | M | `EmvParamUpdater:120-132` vs `195-213` | Contact: missing section keeps the seed; contactless: missing = deleted. A clss file with no known section wipes all kernels | no |
| 3.5 | M | `XmlDomUtils:144-166`, parsers, `ConvertUtils:191-229` | Bad number → 0; bad hex (TAC, modulus, TTQ) → garbage, no error | partly |
| 3.6 | M | `EmvXmlParamParser:53-62,128-141`; `ClssXmlParamParser:210-437` | Fields guessed (priority, onlinePin, floor check, 9F01 null, PayPass flags, PayWave domesticOnly, Amex fullOnline…); no real host **contact** XML in the repo | no |
| 3.7 | M | `DaoMaster:20`, both `onUpgrade` | `SCHEMA_VERSION=1`; any bump drops all tables (trans_data, torn log); pre-rxSet install lacks `paywave_aid.TERMINAL_CAPABILITY` → crash. Fix: v2 + `ALTER TABLE` | partly |
| 3.8 | M | `EmvParamService:928-937` | Demo TID/MID/MCC/merchant; `findAllAcquirers().get(0)` throws on an empty table | partly |
| 3.9 | M | `PaxEmvBehavior:1676-1720` | No AID/CAPK presence check, no "terminal not configured" state | yes |
| 3.10 | M | `EmvParamActivity:124-127` | Manual download only; no version / hash / signature check | partly |
| ✅ 3.11 | L | `EmvParamService:102,813-905` | `cachedBuilder` unsynchronized (tx thread + param screen thread); no contact AIDs → DB read on every call | no |
| 3.12 | L | `EmvParamUpdater:73-82` | No zip-entry size cap; several `*.emv` → last wins | no |
| 3.13 | L | `paywave.json` | No `terminalCapability` → 9F33 = 00 00 + security until the first download (DAO end to end ✔ consistent) | no |

## 4. Host / network

| # | Sev | Where | What | §11 |
|---|---|---|---|---|
| ◐ 4.1 | M | `SaleCommunicationBehavior.classify` (no `errorBody` read) | The step is named now ("Exchange: HTTP 403 Forbidden", `30cd5aa`); the server's own text is still not shown | yes |
| 4.2 | M | `OnboardingClient:159-179`, `HostSettings:29-32` | Token refreshed only from saved expiry; a 401/403 isn't retried; mToken never refreshed (~3 days) | partly |
| 4.3 | M | `HostApiClient:22,40-41` | 75 s connect + 75 s read per call, 3 chained calls inside the 90 s budget; no `callTimeout`; `isRetry` always 0, no inquiry | no |
| 4.4 | M | `AbstractEmvBehavior:221`, `PaxEmvBehavior:2096`, `SaleCommunicationBehavior:164-168` | **Swipe and manual can never go online** (no `EmvTransactionResult` → `SaleException`) | partly |
| 4.5 | M | `core/.../AuthResult` (no ref field), `SaleCommunicationBehavior:405,497-506` | Sale's `referenceNumber` / TID / MID dropped → receipt can't show what a refund needs; refund `transactionId` always null | partly |
| 4.6 | M | `TransactionType:13-17,182`, `AmountFragment:25-27` | CASH_IN live with placeholder procCode `010000` (= ISO withdrawal); host refuses only after full EMV; no withdraw/void/balance/settlement | yes |
| 4.8 | M | `OnboardingActivity:112-121`, `HostHeaders:76-89` | Every secret header shown on screen | no |
| 4.9 | L | `AesEnvelopeCrypto:37`, `HostApiClient:39-43`, `DataModel`, `Hex.decode` | AES-CBC no MAC, no cert pinning, asyncRequestId not matched, createToken signature unchecked, lax hex | no |
| 4.10 | L | `OnboardingState`, `HostSettings:52` | ~~Secrets in plain SharedPreferences~~ — public key, sacs, challenge, service account now encrypted by the POS master key in the PED (`39792d3`, the old app's way; not device-tested). Still plain: the access token (by choice), the mToken (`HostSettings`); `android:allowBackup="true"`; sales gated only on "key + token present" | partly |
| 4.11 | M | `SaleCommunicationBehavior` (`singleTapPinRequired`, `SingleTapSale`, `pinKeyToSend`), `PosTerminal.sendToBank` (`Transaction.pinRequired`), `PaxEmvBehavior.runSingleTap`, `PaxPinEntry.ensureOnlinePinKey` | **Mastercard Single Tap — built 05/11 (`35ce685`), not tried on the host or a device.** A contactless Mastercard sale under its CVM limit goes online with no PIN; RC **90** → `AuthResult.pinRequired` → the EMV (in `runContactlessOnline`, right after the bank's answer) publishes the report `SINGLE_TAP_PIN_REQUIRED`, takes the PIN through `CARDHOLDER_VERIFICATION` (the same hook as any online PIN, no bypass) and goes to `ONLINE_AUTHORIZATION` again; `sendToBank` sends it as the **same** request (same `asyncRequestId` / `OnlineRequest`), the network with the **same** TEK, **no exchange**, + PIN block + `singleTap = "ST"`. The PIN key goes with **every** exchange; one key per attempt. **No loop** — three guards, each tested: RC 90 *with* a PIN is a plain decline; the resend is the same request (one closing; "PIN required" never reversed; the closings are a finite loop since `9fe7f0a`); the PIN is asked once per attempt. **Still open:** (1) *how RC 90 arrives* — if as HTTP 4xx with the SaleResponse in the error body (`ErrorResponseBody.data.encSerializedResponse`, as the old `ErrorUtils.handleHttpException`), `classify` still makes it `failed` + a reversal and Single Tap never starts: read the body there — needs a trace of a declined sale; (2) *posEntryMode of the resend* — ours is always `071`; the old `Utils.getPOSEntryMode(cardType, true)` is not in this repo (assumption: `071`). Replaces the 04/11 plan (resend inside `sendToBank`, a vendor PIN hook): the EMV hooks don't hold the transaction's steps lock, so the PIN pad and the resend never make a cancel wait. | partly |

## 5. Live gate (security / build)

| # | Sev | Where | What | §11 |
|---|---|---|---|---|
| 5.1 | H | `app/build.gradle:24-30,96-104`, all proguard files | Release: `minifyEnabled false`, no `signingConfig`, empty keep rules (minify would break GreenDAO / fastjson / JNI); dev/staging/live flavors differ in nothing | no |
| 5.2 | M | `EmvDebugger.d` in every `getTlv`/`setTlv`, `ApduTrace` logcat, `EmvLog` "TransactionStep", `SaleCommunicationBehavior.logSerialized`, `ContactProcess:365-376` | PAN, track 2, name, cryptograms, 89/91, scripts in logcat (debug builds) | yes |
| 5.3 | L | `AndroidManifest.xml:13` | `allowBackup="true"` → plaintext DB + token prefs via adb backup | no |
| 5.4 | L | root `build.gradle` ext | okhttp 4.9.1 (CVE-2021-0341, fixed 4.9.2), fastjson 1.1.72 EOL, greendao / sqlcipher 4.5.4 unmaintained, mockito 1.10.19 | no |
| 5.5 | L | `assets/config.json:33-36` | Default password hashes (unsalted) shipped, unused | no |
| 5.6 | L | `AbstractEmvBehavior:41-56`, `ApduTrace:82-85` | `activeConfig` (PIN block, PEK, track 2) kept after the end; trace not cleared while logging is off | no |

## 6. UI / features

| # | Sev | Where | What | §11 |
|---|---|---|---|---|
| 6.1 | H | `SearchCardFragment:316-324` | **Receipt**: only PAN/TVR/TAC/IAC/ICC — no merchant, TID/MID, date, type, amount, auth code, ref no., result, AID/label, entry mode, copy label | no |
| ✅ 6.2 | M | `MainActivity:47`, `MainViewModel:113` | MainActivity Cancel does nothing (its ViewModel starts no sale) — remove or rewire | no |
| ◐ 6.3 | M | `MainActivity:60-90` | Status after a sale lost (only COMPLETED delivered, no data); ERROR toast repeats on rotation (no `Event`) | no |
| ◐ 6.4 | M | `SearchCardFragment:155-215` | Rotate after the outcome: outcome / result panels gone, Cancel back, BUSY and banner lost (form #18) | no |
| 6.5 | M | `SearchCardFragment:103-105`, `PaxTerminal:114-118` | Manual entry: stub button, `onManualEntrySelected` commented out | yes |
| 6.6 | M | `AmountFragment:104-117` | Amount 0 accepted; no upper bound / n12 max | no |
| 6.7 | M | `PosTerminal.printReceipt:146-150` | Print failure only `printStackTrace`; UI already said "Sent to printer"; no reprint | no |
| 6.8 | L | `KEY_PIN_TRIES_LEFT` / `KEY_PIN_BYPASS` / `KEY_ONLINE_PIN` | Produced, never shown ("last PIN try"); no message during the 90 s host wait | no |
| 6.9 | L | fake/ingenico `VendorDebugPanel:12-16` | `btnOnboarding` visible and unwired | no |
| 6.10 | L | `PaxTerminal:143-168`, `PaxEmvBehavior:1562` (unverified) | Readers not closed after a mag sale / search timeout / cancel | no |
| ✅ 6.11 | L | `PosTerminal` retry `handleCardFound:481-487` | Each retry nests `searchCard` + `prepare` on the stack and re-publishes TRANSACTION_STARTED | partly |
| 6.12 | L | `PaxEmvBehavior:1656,1766` | 9F41 always 0; issuer name literal "PAX Issuer" | no |

## 7. Tests to add (none exist for these)

- **app**: no `app/src/test` at all. `MainViewModel` (IDLE reset, busy → `getTerminalBusy`, cancel only its own, `onCleared` cancels); `AmountFragment.parseAmountMinor` (0, rounding, overflow — pull it out first).
- **core**: the retry state lives in `EmvEngine` (`requestRetry` / `consumePendingRetry`), not in the `Transaction` — the step-driven transaction (`2e4fbb4`) keeps only the next attempt's config; move the rest next to `emvFinished`; retry end to end (same transaction, adjusted config, "RETRY #n", cancelled → no search); `prepare()==false` → one ERROR; `authorizeOnline` (cancelled never calls host; manual skips field 55); `finishApproved/Declined` order; `printReceipt` failure; `TransactionConfig.withX` keeps the rest.
- **network**: `toAuthResult` (approve / decline / missing code — 0.3), `decryptEnvelope` errors, AES round trip + IV‖ct layout, RSA PKCS#1 parse, BerTlv / IssuerResponseFields, HmacSigner vs the captured run, `isTokenValid`, REFUND envelope, `cardFields` expiry / track-2.
- **bizentity**: `EmvParamUpdater` (zip, delete/insert, `removeKernelsNotInPackage`, `changedDatabase`), contact XML CAPK + revocation fixture, Amex parsing, `XmlDomUtils` (BOM, prolog, bad numbers), `capkConvert` / `getCachedEmvParam` on empty tables, `ConfigInit`, DAO bind/read round trips.
- **PAX kernels**: atomic kernels (2.2); `checkContactlessResult` mapping (0.6) as a pure function.

## 8. Dead code (bare name and `Class::method` searched)

**Removed on 28/10** (`c6d1e17`, `4c7b757`, `708f5f6`, `a1ace8a`): `PosTerminal.communication()` /
`printer()`, `CardSearchListener.onCardRemoved`, `TransactionStepEvent.KEY_AMOUNT`,
`HostDefaults.declineUntilWired`, `AuthResult.withAsyncRequestId` / `getAsyncRequestId`,
`EmvEnhanceApp.getOnboarding()` / `getOnboardingState()`, `RetrofitCommunicationBehavior` +
`HostApiConnection#purchase` + `Purchase*`, `FakePinPad`, `IngenicoPinPad`. Also `transactionExecutor`
(merged into `transactionScheduler`, `5f6e1c9`).

**Still there, on purpose**: `PosTerminal.dispose()` (the app never calls it — decide where the
terminal is released), the online onboarding cycle (`OnboardingClient:218-261`, `OnboardingOnline*`,
`OnboardingState.markOnlineOnboarded` / `isOnlineOnboarded` / `isFullyOnboarded` / `getSacs` /
`getChallenge`: TMK provisioning, not wired yet), `BuildConfig.MTOKEN_TEMP` (the way out of the
mToken literal, 0.12). Ask before deleting (`CLAUDE.md` §12).

## 9. Docs that no longer match the code

- ~~`TransactionStepEvent` / `AbstractEmvBehavior` javadoc about BehaviorSubject replay and the end disposing the observer~~ — fixed with the rxTx lifecycle commit.
- `AppSelectDialog` javadoc: "only for 2+ candidates" (debug shows it for 1) and refers to a non-existent `PaxPinPad#showAndWait`.
- `CLAUDE.md` §2.3 "the adapter always calls `setCallBackResult`" — not true until 0.4 is fixed; §7 TC rule vs code (1.6).
- `REFERENCE.md`: fixed in the same commit as this file (see its §4.3, §5.4, §5.5, §5.7, §2.5, §7).

## 10. Structure

| # | Sev | Where | What | §11 |
|---|---|---|---|---|
| 10.1 | M | `vendor-pax/.../PaxEmvBehavior.java` | **Split the PAX behavior — done as far as it goes (01/11, `paxEmvBehaviorSplit`).** Out of it: `PaxCardData` (card data as text), `PaxPinEntry` (PIN pad, online PIN key + RSA wrap, bypass; the host key handed in by `PaxTerminal`), `PaxHostAnswer` (host answer → PAX), `PaxReaders` (closing the readers); `PaxSetup` out of `PaxTerminal`. 2,368 → ~1,480 lines (no comments). **Dropped:** `PaxResultMapper` (a decision type + a switch: a layer, not smaller) and stage 2, the contact / contactless flow split (the runners call 20+ behavior methods: two classes calling each other, or a layer between them). | no |
| 10.2 | L | `core/.../host/HostDefaults.java`; `IngenicoTerminal` | **A vendor can skip its own printer and host.** `PosTerminal`'s constructor requires a `PrinterBehavior` and a `CommunicationBehavior`, but `HostDefaults` (a log printer, a host that always approves) sits in core, so `IngenicoTerminal` uses it instead of an `IngenicoPrinter` and the real `SaleCommunicationBehavior`. Fix when needed: move `HostDefaults` into `vendor-fake` (the demo is its only rightful user) — then the compiler makes every other vendor write its own printer; Ingenico takes `SaleCommunicationBehavior` from `network` like PAX. **On hold (29/10, Ebram):** the RMS solution may take over receipts, which could make printing unnecessary — decide after that | no |
| 10.3 | M | `vendor-pax/libs/sdk/poslib/build.gradle` (`api files("libs/nativetouchevent-release.aar")`), `poslib/neptune/Sdk.java` | **Rebuild Project fails**: AGP 8 refuses a local .aar inside a library's AAR. The .aar holds `NativeTouchEvent` only, used by `Sdk.TouchEvent` / `getTouchEvent()`, which nothing calls. Fix: remove the dependency, the .aar and `TouchEvent` (waiting for Ebram's go). Running the app (`assemblePaxEnvtestDevDebug`) isn't affected | no |
| 10.4 | L | `transactionStepObserver` (`PosTerminal.Transaction`) | **Accepted trade-off of the Rx dispatch** (01/11): the dispatch observer subscribes before the screen, so the screen sees ACKNOWLEDGING / REVERSING only after the host call returned (up to 15 s), CANCELLING after `cancelCardSearch`. The lock stays; publish / end / cancel read `end` first so a Cancel never waits for an ack. Only on that branch; `paxEmvBehaviorSplit` dispatches directly | no |

---

## Suggested order

1. **Before any more device testing**: 0.4 (hang), 0.8 + 0.10 (no sale at all), 0.1 (Back), 0.3 (fail open).
2. **Form bugs**: 0.6 + 0.14 + 2.1 (#10 See Phone / try again), 0.7, 1.1–1.3.
3. **Parameters**: 0.9, 3.1, 3.2, 3.4, 3.5, then 3.3 / 3.7.
4. **Host**: 0.15 (reversal journal), 4.11 (single tap, after the host's answer is known), 1.16,
   4.1–4.5.
5. **Live gate** (one branch): 0.2, 0.11–0.13, 5.1–5.6, 4.8, 4.10, 1.12.
6. Receipt (6.1), then the UI rows, tests alongside each fix.
7. Structure: 10.1 stage 1 any time (no flow change); stage 2 only after a passed device form.
