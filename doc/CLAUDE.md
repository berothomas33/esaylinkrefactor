# CLAUDE.md — EmvEnhance / EasyLink (PAX EMV POS, Android)

Project memory for Claude. Read it before touching code. When a fact here changes, update this
file in the same commit. Never put credentials, tokens, keys, PANs, track data or serial
numbers in it. Kotlin: `catchup-coroutine.md`. Full flow reference (architecture,
EmvEngine/EmvStep/onXxx, contact, contactless, EMV params, UI → kernel callback):
`doc/REFERENCE.md`; the same flows drawn: `doc/EasyLink-EMV-Flows.html` / `.pdf` (keep them in step with
the artifact page; §4 = the PIN book: the circle, the offline PIN, the TEK / PEK keys with their code,
the PED's slots, the POS master key, the public key's cycle, the PIN block stage by stage (format 4
vs 0), AES in short;
§8 = contactless, one column per kernel). Ebram's own interactive tutorial up to SET_TRANSACTION_DATA:
`doc/Flow-To-SetTransactionData.html`. Everything missing / broken / risky, ranked: `doc/BACKLOG.md`.

---

## 0. What this project is

An Android card-acceptance app ("EasyLink") for **PAX A920** terminals, talking to our own
acquiring host in Egypt (currency EGP/818). It refactors PAX's EDC demo into a clean,
vendor-neutral design: the UI and the transaction logic know nothing about PAX; PAX (and later
Ingenico) plug in as a vendor module, picked by a Gradle flavor (`doc/VENDOR.md`).

**The terminal's life:**
1. **Install / first start** — `ConfigInit` seeds the database from JSON assets (`acquirer.json`,
   `config.json`, AIDs, CAPKs, kernels) once (`emv_config_initialized`).
2. **Onboarding** — the terminal registers with the host: keys, access token, PIN-bypass
   switches (`OnboardingActivity`, `OnboardingState`).
3. **Parameter download** — EMV Params screen → Download: a zip with `emv_param.emv` (contact)
   and `clss_param.clss` (contactless) XML, parsed into GreenDAO (§8).
4. **Terminal initialization** — first transaction after onboarding / a download loads every
   parameter from the database into the kernel's in-memory cache.
5. **Sale / refund** — amount → card search (insert / tap / swipe / manual) → EMV with the PAX
   kernel → online to the host (always: online-only terminal) → 2nd GENERATE AC → result →
   receipt.

**Who does what (one sentence each):**
- `PosTerminal` (core) — the POS machine, and the only API the UI uses: start / cancel a
  transaction (`PosTerminal.Transaction`: its steps, cancel and end — it, not the EMV, ends the
  transaction, after acknowledging / reversing at the host — the safe end), host (authorize),
  printer; one transaction at a time on one thread. Its parts: `behavior` = the card (EMV),
  `communication` = HTTP to the bank / facilitator, `printer`.
- `EmvEngine` (core) — the EMV steps bus (the dispatch, the banner) and the APDU trace. No EMV
  logic, no retry, no way to the host, no transaction state.
- `AbstractEmvBehavior` (core) — the whole EMV of a transaction (`run`): terminal
  initialization, the card search (`onSearchCard`, the vendor's polling) and the retries the
  kernel asks for (`requestRetry` / `retryCount()`); the 16 EMV step hooks a vendor implements,
  `goToStep`, `ask`, field 55, `authorizeOnline` (through the `Authorizer` PosTerminal hands
  it: `attach(this::authorize)`); makes and keeps its engine (`engine()`, final); reports the
  EMV's outcome with `finish*` (it doesn't end the transaction).
- `PaxEmvBehavior` (`vendor-pax`) — PAX's implementation: drives `ContactProcess` /
  `ClssProcess` one native call per step. Around it, each with one job: `PaxCardSearch` (the
  polling), `PaxKernelSession` (one attempt's kernel notes), `PaxPinEntry` (PIN pad, online PIN
  key, bypass), `PaxHostAnswer` (the host's answer in PAX's shape), `PaxReaders` (closing the
  readers), `PaxCardData` (card data as text), `PaxSetup` (country, first-boot seed).
- `ContactProcess`, `Clss*Process` (emvlib) — PAX's wrappers over the certified native kernels.
- `network` — host envelope (RSA/AES), Retrofit, sale / refund, acknowledgement / reversal,
  onboarding, parameter download.
- `bizentity` — GreenDAO entities/DAOs, `EmvParamService` (DB ↔ kernel params, cache),
  XML parsers, `EmvParamUpdater`.

---

## 1. How to work with Ebram

- He writes Egyptian Arabic + English, short and fast. **Answer in Egyptian Arabic**, calm and
  short. Code, commits and javadoc stay in English.
- **Do only what was asked.** A question is not a request to change code. Quoting your text
  back is not approval. When unsure, offer numbered options ("do 1 and 2 only").
- **Before any rollback / delete / reset: say your understanding in one line, then wait.**
- Architecture work is design-first: when he says "draw" / "explain", no code yet. A drawing
  (artifact page / diagram) helps him decide.
- One experiment = one commit, with a long body; for EMV changes show the native call order
  before / after.
- Give a recommendation, not a survey. Full analysis before saying "fixed". Say plainly what is
  not device-tested.
- He asks "is this safe / does this break anything?" — answer with the concrete call path.
- "Logs still wrong" → suspect a stale build first: logcat tag, `git log -1`, Clean + Rebuild.
- Test environment: don't lecture about tokens in logs.
- **Git:** push only to `transactionStepObserver`; no force push, no amend. Ebram also pushes
  there (and syncs it with the internal GitLab, `git.momkn-internal.com`). When a push is
  rejected because origin moved: `git pull --no-rebase` (a merge commit, like his), check the
  merge, then push — not a rebase (his wish, 22/11).
  On **his** machine `origin` = the GitLab and `github` = GitHub (ours is GitHub only). A commit
  that exists only on the GitLab (e.g. `61eb255`) reaches us when he merges it into GitHub; to
  bring ours to the GitLab: `git pull --no-rebase github transactionStepObserver` then `git push
  origin transactionStepObserver`. When he can't sync, ask him to push his state to a new GitHub
  branch (`git push github HEAD:refs/heads/<name>`) and merge it here — never ask for a force push.
- His Excel test form: fill only the cells he asks for; never change his own edits.
- **Docs once a day, not per commit.** Don't touch `doc/CLAUDE.md` / `doc/REFERENCE.md` with
  every code commit (tokens). A scheduled task reminds him daily at ~5 PM Cairo; then, if he
  says yes, both docs are brought up to date in one commit. The commit bodies are the record
  until then. Exception: he asks for a doc change now.

## 2. His design rules (apply them unasked)

1. **Each EMV step's hook does that step's real kernel work.** No step that is only a label
   around work done elsewhere. If the SDK has a separate native call, it goes in its step.
2. **The kernel's order wins.** Steps follow what the kernel really does, even when numbers
   come out of order (contactless 2 → 6 → 5; Visa … → PR → ODA). Never reorder native calls.
3. **Kernel callbacks are thin adapters.** A callback that needs the cardholder (app
   selection, PIN) calls `ask(step, detail, failClosed)`: the step is shown, then its hook
   asks (the dialog, the PIN pad) and **returns** the result, which is the kernel's answer.
   The hooks of steps 3 / 4 / 9 / 10 return `int` and are run by `ask` only (the dispatch
   switch skips them); the callback leaves their data in the vendor's session first
   (PAX: `tx.pinRequest`, `tx.candidates`). Since 2026-11-12. Data callbacks
   (`emvInputAmount`, `emvUnknowTLVData`, `emvSetParam`) stay in `ContactProcess`. The adapter
   always calls `setCallBackResult`.
4. **Fail closed.** No answer → `USER_CANCEL` / online failed; never a hang, never approved.
5. **Simple first.** No Rx where a plain call works, no lock/volatile when one Atomic does it,
   no single-implementor interfaces, no facades.
6. **Contact and contactless stay separate** — their own run* methods; no shared helper that
   merges the two flows.
7. **Parameters come from the host only** (XML → GreenDAO). What the package doesn't bring is
   deleted, not kept from the JSON seed. Terminal identity (TID, MID, MCC, merchant name)
   does **not** come from the XML.
8. Keep `EmvStep` numbers (EMV Book 3 order). A new step = a new abstract hook in every vendor
   — avoid.

*Added 2026-10-20 from the rxTx / cleanup session. Apply them unasked, like 1–8.*

9. **One responsibility, one owner, one source of truth.** Check existing ownership before
   adding anything: before adding a flag, `Atomic*`, `Boolean`, subject, stream, list or
   guard, grep for the one that exists and use it. No duplicated state, flags, `Atomic*`,
   subjects, streams or guards — two of the same kind is a design bug (e.g. cancellation has
   one owner, never two `cancelled` flags; found twice already: two `cancelled` flags; two
   `TransactionStepEvent` streams). Owners today:
   busy = `PosTerminal.current`; the transaction thread = `PosTerminal.transactionScheduler`;
   a transaction's whole state (running / ended / cancelled) = its own steps: the first
   decision step it delivered (`Transaction.decision()`: CANCELLING, APPROVED, DECLINED or
   FAILED; no field since `42028fb`; everything enters through `Transaction.publish`, the one
   way in, which drops what comes after the decision); transaction
   steps = `Transaction.steps` (one `ReplaySubject` per transaction); EMV steps =
   `EmvEngine.emvSteps`; the engine = `AbstractEmvBehavior.engine` (private, final, made with
   the behavior); retry state = `AbstractEmvBehavior` (`requestRetry`). A class that needs another's state gets a narrow read (e.g. the behavior asks its
   `Transaction`: `isRunning()` / `isCancelled()`), never its own copy.
   Prefer removing redundant code over adding abstractions.
10. **Separation of responsibilities.** `PosTerminal`: the transaction's whole life — thread,
    busy, cancel, its steps and its (safe) end — plus host, printer. `EmvEngine`: the EMV
    steps stream, the APDU trace, the retry request; no transaction state (whether a step may
    still run is asked of the `Transaction` before it is published).
    `AbstractEmvBehavior` + vendor: the EMV — card search, retries, EMV steps and kernel
    work — nothing about threads, busy or the host. UI: observes and asks, owns no transaction
    state. When a change makes a class do another's job, move the job, don't bridge it — remove the redundant copy rather than add a
    layer to reconcile two.
11. **A step exists only where the kernel does that work.** Before publishing or moving a step
    (`SET_TRANSACTION_DATA`, `READ_APPLICATION_DATA`, …) check the SDK: which native call runs
    there, in which order (rule 2), once per attempt. Atomic kernels (one native call) announce
    steps from callbacks and leave the hooks empty with a comment; they don't fake a stage.
12. **Kernel callbacks** (`IContactCallback`, `IContactlessCallback`, `EMVCallback` adapters):
    thin, plain (never `suspend`, never Rx), and on every path — including exceptions and
    cancel — they end with `setCallBackResult` and a fail-closed value (`ask` does this for
    you). Anything that waits for a person has a timeout that answers `USER_CANCEL`, never
    "pick the first". (BACKLOG 0.4 and 1.1 are fixed.)
13. **Rx only where it earns its place, and safely.** The kernel and every callback stay on the
    one transaction thread; Rx never moves them. See the facts in §6 before touching
    `PosTerminal`, `EmvEngine` or `MainViewModel`. Anything about Rx behavior you haven't
    proven in a test is marked *unverified*, not assumed.
14. **The vendor seam is the only layer.** `core` and `app/src/main` must stay
    vendor-independent: they import no vendor class, so the same code runs on any POS. All
    vendor-specific SDK code belongs in its vendor flavor. Adding a vendor must not require
    changing the core transaction flow. A new POS = a flavor with a `TerminalFactory`, a
    `PosTerminal` subclass (setup: serial number, permissions, countries, EMV params), an
    `AbstractEmvBehavior` subclass (the `onXxx` hooks — `onSearchCard` is its card search —
    `cancelCardSearch`, `readIccTag`), and optionally its own `CommunicationBehavior` /
    `PrinterBehavior`. `pax`, `ingenico` and `fake` are the implementors that justify the seam;
    do not add unnecessary layers or abstractions — rule 5 still forbids every other facade or
    single-implementor interface. Keep `fake` compiling and testable: it is the proof that core
    is vendor-free.
15. **Logs say what was decided and why.** Every path that drops, retries, ends or fails closed
    writes one line saying what happened, why, and what was done instead — to the APDU trace
    (`apduTrace.note(tag, text)`; tags `EMV`, `PICC`, `ICC`) and `EmvLog.d` (debug only).
    Examples: `EmvStep dropped, no transaction running`, `no answer for <step> — answering
    <value>`, `RETRY #n`, `online step did not run — online failed`. Never a PAN, track, PIN
    block, key or token (BACKLOG 5.2 lists the ones that still leak).
16. **Before saying "done"** (on top of §1): grep that nothing is duplicated (rule 9);
    each new guard has a test that fails when the guard is removed (mutation check), named in
    the commit; say what is not device-tested. Docs: at the daily 5 PM update (§1), not in the
    same commit — unless he asks for them now.

## 3. Where things are

| What | File |
|---|---|
| Transaction thread, busy, cancel, the end (`emvFinished`), host timeout, ack / reversal (`closeOnline`), printing | `core/.../terminal/PosTerminal.java` |
| Step bus, drop-after-end, APDU trace | `core/.../emv/EmvEngine.java`, `core/.../emv/ApduTrace.java` |
| Step hooks, `goToStep`, `ask`, field 55 | `core/.../terminal/AbstractEmvBehavior.java`, `core/.../emv/Field55.java` |
| Core packages (by owner, `7f59e35`) | `terminal` (PosTerminal + Transaction, EmvBehavior / AbstractEmvBehavior), `transaction` (config, type, its steps), `emv` (engine, EmvStep, result, Field55, ApduTrace), `card`, `host`, `cardholder` (app select, PIN pad), `param`, `util` (EmvLog) |
| PAX flow (contact / contactless runners, callbacks, online) | `vendor-pax/.../vendor/pax/PaxEmvBehavior.java` |
| PIN (pad, AES PIN key + RSA wrap, bypass) · host answer → PAX · readers · card data · country / seed · POS master key (0x20) | `vendor-pax/.../vendor/pax/{PaxPinEntry,PaxHostAnswer,PaxReaders,PaxCardData,PaxSetup,PaxMasterKey}.java` |
| Onboarding values at rest | `network/.../onboarding/OnboardingState.java` (+ `core/.../host/MasterKey.java`) |
| Card search (polling, ICC retry) — the SEARCH_CARD step | `vendor-pax/.../vendor/pax/PaxCardSearch.java` (run by `PaxEmvBehavior.onSearchCard`) |
| Contact kernel wrapper + callback adapter | `vendor-pax/libs/sdk/emvlib/dpas/.../contact/ContactProcess.java` |
| Contactless dispatcher, reselect | `vendor-pax/libs/sdk/emvlib/.../contactless/ClssProcess.java` |
| Per-kernel stages | `vendor-pax/libs/sdk/emvlib/.../contactless/Clss{PayPass,PayWave,EFT,...}Process.java`, base `ClssKernelProcess` |
| Parameter cache, DB → kernel conversion, terminal config | `vendor-pax/libs/ours/bizentity/.../configservice/impl/EmvParamService.java` |
| XML parsing | `vendor-pax/libs/ours/bizentity/.../configservice/xml/{EmvXmlParamParser,ClssXmlParamParser,XmlDomUtils}.java` |
| Download apply / delete / result | `vendor-pax/libs/ours/bizentity/.../configservice/impl/EmvParamUpdater.java`, `EmvParamUpdateResult.java` |
| EMV Params screen (Cached / DB, download, Downloaded XML) | `app/src/main/.../ui/EmvParamActivity.java`, `EmvParamListFragment.java`; PAX data: `vendor-pax/.../PaxEmvParams.java` (`core` contract `EmvParams`) |
| Host envelope / sale / ack / reverse / onboarding | `network/...` (`SaleCommunicationBehavior`: `authorize`, `acknowledge`, `reverse`, `classify`; `HostApiConnection`; `OnboardingClient`) |
| Seeds | `vendor-pax/libs/ours/bizentity/src/main/assets/{acquirer,config,...}.json` |
| In-process EMV terminal for `momkn_card_acceptance`, shipped as one AAR (no server APK on this branch; `EmvOrchestration.init`, `InProcessTerminalClient`, external-host session, DTO mapping, the card search screen `CardSearchActivity`; the client API `com.emvenhance.sdk` lives in the same module, no `.aidl` / binding and no `:sdk-aidl` since `transactionStepObsrever_rki_aar_sdk`). Build / integrate: `doc/INTEGRATION-AAR.md`; the flow: `doc/REFERENCE.md` §10; the old server APK: branch `transactionStepObsrever_rki_aidl` | `emv-orchestration/.../orchestration/{EmvOrchestration,InProcessTerminalClient,ExternalHostSession,AidlMapper}.java`, `emv-orchestration/.../sdk/EmvTerminalClient.java`, `gradle/bundle-sdk-aar.gradle` (`./gradlew bundleSdkAar`) |

## 4. Branches (as of 2026-11-02)

**Docs note (05/11):** `doc/REFERENCE.md` and `doc/EasyLink-EMV-Flows.html` / `.pdf` describe
`transactionStepObserver` (the line Ebram works on). Since 05/11 `doc/` lives on
`transactionStepObserver` too (copied from `paxEmvBehaviorSplit-tests`) and is updated there;
REFERENCE §9 lists the differences with `paxEmvBehaviorSplit`. The branch notes below were
written on `paxEmvBehaviorSplit-tests`.

**This branch, `paxEmvBehaviorSplit-tests`** = `paxEmvBehaviorSplit` (the 01/11 work: PAX
classes split out, authorize without the engine, closeAtHost, publish / end, isNonEmv, the
refund-AAC case removed — no Java comments) **+ its tests and these docs**. Twins, same code:
`paxEmvBehaviorSplit` (code only, direct dispatch) and `transactionStepObserver` (code only,
the transaction steps dispatched by an Rx observer; since `c2ec7f2` (03/11) also the closings
as a chain of steps — onEnd → closeNext, each CLOSED → onClosed → the next or the end, no loop). `dcc-clean` = the
ONLINE_REQUIRED hook for DCC (29/10). None of them device-tested.


27/10 was split off on purpose: **`transactionOwnsSteps` = before 27/10, `transactionOwnsSteps-oct27` =
after**. Each carries docs that match its own code.

- **`transactionOwnsSteps`** — code up to 25/10 (`30cd5aa`) + docs: ack / reversal and the
  not-sent rules are in; the PAX modules are still at the repo root; the EMV still ends the
  transaction (`finish*` publish APPROVED / DECLINED then COMPLETED). Built on
  `rxTransactionDesign` (`62d889f`, all of it) plus its own commits. Device-tested at `19cc019`:
  chip sale, tap again. Its handoff: `doc/handoff-2026-10-23.md` (decision log §2, risks §4, SDK
  plan §5).
- **`transactionOwnsSteps-oct27`** — `transactionOwnsSteps` + the 27/10 work: the PAX modules
  under `vendor-pax/libs/sdk` and `vendor-pax/libs/ours` (`62f5206`, `3622d1d`, `2ab85e5`), the core's
  packages by owner (`7f59e35`), the EMV reports and the
  `Transaction` ends the transaction (`28d79cb`, `emvFinished`), and the 28/10 design session:
  the kernel's listener once (`ca1b16a`), search + retry in the EMV (`9a911d1`), synchronous
  transaction steps (`8843cb1`), the safe end (`9278c35`), docs. **New work goes here**
  unless Ebram says otherwise. Nothing on it is device-tested.
- **`transactionOwnsSteps-clean`** (`e9ad3a6`) and **`transactionOwnsSteps-clean-oct27`**
  (`7ca0535`) — code-only twins: no tests, no comments, no `doc/`. Kept in step by porting each
  code commit (every file outside `src/test` and `doc/`; Java comments stripped by the same tool,
  except `vendor-pax/libs/sdk` and `emvflow`, kept as they are; Java tokens checked equal).
  `-clean` = `transactionOwnsSteps` @ `30cd5aa` without `196af3b` / `85ef5a4`;
  `-clean-oct27` = `-oct27` @ `9278c35` (regenerating `-oct27` gives exactly its tree). Never merge
  them back.
- Points on the line: `62d889f` = before any `transactionOwnsSteps` commit; `19cc019` = last
  device-tested; `30cd5aa` = end of 25/10 (= `transactionOwnsSteps`' code); `28d79cb` = end of
  27/10 (= `-oct27`'s code). `git switch -c <name> <commit>` to work from one; after crossing
  `62f5206` / `2ab85e5` (the PAX module moves) Android Studio needs Sync + Clean / Rebuild.
- **`Finalvision`** — device-tested 15/10 (direct dispatch); split from this line at
  `4a74277` (14/10) and has 24 commits of its own (the contactless granular stages, params screen
  work) — catch-up in `catchup-finalvision.md`.
- **`coroutineDesign`** — Kotlin + coroutines; built on the discarded `ae25378` (20/10), 21
  commits of its own; `catchup-coroutine.md`.
- History only (don't merge blindly): `rxTransactionDesign` and `rxSetTransactionData` (both
  fully inside `transactionOwnsSteps`), `rxDispatchEmvSteps`, `add-rsa-pin-key-injection`, many
  `claude/*`.

## 5. Build & test

- AGP 8.2.2, Gradle 8.2, Java 17, compileSdk 34, minSdk 21 (so `momkn_card_acceptance` can use the AAR). Java + RxJava 3 (Kotlin: planned).
- Flavors: vendor `pax|ingenico|fake` × environment `prod|envtest|uat|uatr3|bank|pos_as_atm|dss|loadTest|rkiPilot`
  (`BuildConfig.baseUrl`) × production `dev|staging|live` → e.g. `paxEnvtestDevDebug`.
- `~/.gradle/gradle.properties` (never committed): `DATABASE_PWD`, `MTOKEN_TEMP`.
- He builds in Android Studio (Windows), runs on a PAX A920 (Vysor).
- **Unit tests** (`src/test/java`, JUnit 4, run on the PC JVM, not in the APK):
  `./gradlew :core:testDebugUnitTest`, `:network:…`, `:vendor-pax:libs:ours:bizentity:…`, or the green arrow in
  Android Studio. Core: 118 — `AskStepTest`, `EmvStepObserverTest`,
  `EmvBehaviorContractTest`, `TransactionStepTest`, `TransactionEmvFinishedTest`, `Field55Test`,
  `PosTerminal*Test` (incl. `PosTerminalCloseAtHostTest`: ack / reverse, the safe end) (EMV
  tests drive a behavior as its run loop does: `TestSession.attempt` = `prepare` + the card's
  `start`; terminal tests use `StubBehavior`: the real run loop, the search a test lambda).
  Network: 39 — `OnboardingStateMasterKeyTest`, `SaleAnswerLogTest`, `SingleTapTest`, `BlockingErrorsTest`, `SaleRefundGuardTest`, `OldAppSaleRequestTest`, `SalePinBlockTest`,
  `ReverseAcknowledgementTest`, `OnlineFailureClassifyTest`.
  Vendor-pax: 11 — `PaxCardDataTest`, `PaxHostAnswerTest` (on `-tests`); on this branch the harness runs
  `PaxMasterKeyTest` (4).
  Bizentity: 25 — XML parser tests on the host's real sections (`clss_param_paypass.xml`,
  `clss_param_paywave.xml`), `PaywaveAidFloorLimitsTest`, `EmvParamServiceCacheTest`.
- **Cloud container: no Android SDK → no Gradle.** Tests run with javac + JUnit + stub jars;
  vendor code is checked by comparing the javac error set to a baseline (`vendor-pax` 205
  errors, all missing Android / PAX SDK symbols; fake and ingenico 0) plus a mutation check that
  the harness sees the file. The harness (stubs, jars) lives outside the repo and is rebuilt per
  session.
- Logcat: `EmvLog` (steps), `DeviceImplNeptune` (APDU, debug), `HostComm`, `SaleComm`,
  `ClssPayWaveProcess` (9F35 / 9F33 / TTQ / limits), `ClssXmlParamParser`, `EmvParamUpdater`.
- GreenDAO `SCHEMA_VERSION = 1`, no migrations: a schema change needs **uninstall + install**
  (rxSet added `paywave_aid.TERMINAL_CAPABILITY`). DAOs are hand-maintained (no generator).

## 6. Architecture

- Modules: `app` (vendor source sets), `core` (zero vendor imports), `network`, PAX stack
  (`emvflow emvbase emvlib emvlib:base emvlib:dpas emvservice poslib bizlib bizentity
  commonutils`) — inside the PAX vendor (`2ab85e5`): `vendor-pax/libs/sdk/` = PAX's own SDK code
  (emvbase, emvlib, emvservice, bizlib, poslib, commonutils; touched only for a clear EMV reason),
  `vendor-pax/libs/ours/` = PAX-only modules we write and change (emvflow, bizentity). The Gradle
  path is the folder (`:vendor-pax:libs:sdk:poslib`, `:vendor-pax:libs:ours:bizentity`), so Android
  Studio's Android view groups them too. Only `vendor-pax` depends on them. Vendors are flavors with their own `TerminalFactory`. WMRouter can't run on
  AGP 8 → `new X()`.
- **`PosTerminal`** owns the transaction's whole life. One transaction thread
  (`transactionScheduler` = `Schedulers.from(Executors.newSingleThreadExecutor())`, never
  interrupted), one `AtomicReference<Transaction> current` (busy = non-empty).
  `startTransaction` / `acceptCard`: `current.compareAndSet` on the caller's thread — busy →
  `TerminalBusyException` at once, never queued — then `transaction.begin()`; returns the
  `Transaction` (the handle a screen cancels and observes). `PosTerminal.authorize` = the host
  call, 90 s, `ONLINE_*` steps around it.
- **`PosTerminal.Transaction`** (05/11): its state is its steps — `decision()` = the first
  CANCELLING / APPROVED / DECLINED / FAILED it delivered (`TransactionStep.isDecision()`), none
  = running. The first decision wins (in `publish`). Its end is delivered last, after the closings:
  CANCELLED / COMPLETED / ERROR (`endOfDecision()`; ERROR keeps FAILED's message). FAILED is a
  step of its own because ERROR must stay the last step. `steps` must stay a ReplaySubject
  that keeps everything (it is the state).
  `steps()`: its own `ReplaySubject` (replays everything to a late subscriber; each subscriber a
  `SafeObserver`; since `213762c` it completes right after the end — `onEnding` publishes the end
  then `steps.onComplete()`, so every subscriber is let go without disposing); the subject is also the lock, so a cancel's CANCELLING never
  lands after the end. `cancel()` = CANCELLING (the decision; CANCELLED is its end), whose method
  stops the card search (`behavior.cancelCardSearch()`); the EMV winds down at its next `goToStep`.
- **The transaction runs from its own steps** (`2e4fbb4`, design idea 2 — Ebram's goal: the
  transaction has its own TransactionStep events that drive it, as EmvSteps drive the EMV).
  Since `8843cb1` they run like EmvSteps: `publish` delivers a report under the lock, then
  `dispatchTransactionStep` runs the step's method at once, on the publishing thread, outside
  the lock. Since `f8caba2` / `9fe7f0a` (05/11): `publish` is the one way in and the switch holds
  all the work — TRANSACTION_STARTED (run), CANCELLING (stop the search), APPROVED (ACK the last
  request if the host approved it), DECLINED (reverse it), ENDING (reverse whatever is still open
  — no ACK / REV step with its id — free the terminal, deliver the end). `fail(message)` = FAILED. TRANSACTION_STARTED (published by `begin()` on the caller's thread) →
  `onTransactionStarted`: `transactionScheduler.scheduleDirect(runTransaction)` —
  `engine.begin()`, `behavior.run(config, this)` if still running, any exception → ERROR, and
  `onEnd()` in a `finally` (the executor never drops a task, so a transaction cancelled before
  its turn still ends and frees the terminal). CANCELLING → `onCancelling`:
  `behavior.cancelCardSearch()`. ONLINE_* stay reports (authorize returns the answer to the
  kernel). Not device-tested.
- **The EMV owns its flow, search and retries included** (`9a911d1`, 28/10 — as EMV Book B's
  Entry Point): `AbstractEmvBehavior.run` loops over attempts: `prepare` (TERMINAL_INITIALIZATION)
  → `searchCard()` → SEARCH_CARD → the vendor's `onSearchCard` polls and reports through
  `cardSearchListener()` (WAITING_FOR_CARD, CARD_DETECTED, the timeout / reader ERRORs; bound to
  its transaction, late callbacks dropped) → `start(card)`: the EMV chain. When the kernel has
  returned: `nextAttempt()` — the retry `requestRetry` recorded + a plain `if (isRunning())` →
  the next attempt from SEARCH_CARD (`run` is one `for` loop). No NEXT_ATTEMPT, no attempt loop in the `Transaction`. PAX: `PaxCardSearch`
  (moved from `PaxTerminal`); a new `PaxKernelSession` per attempt in
  `onTerminalInitialization`. Not device-tested.
- **The safe end** (`9278c35`): `onEnd` (once, transaction thread): the end decided +
  `closeOnline` under the lock; then each acknowledgement / reversal in order — step
  ACKNOWLEDGING / REVERSING → `closeAtHost`, the call waited for (`closeAtHostTimeoutMs()` = 15 s) — with the
  terminal still busy; then the terminal freed and the end delivered. `followUpScheduler` is
  gone (two schedulers left: transaction, print). Not device-tested, not tried on the host.
- **Who ends a transaction** (`28d79cb`): the EMV reports, the `Transaction` ends.
  `AbstractEmvBehavior.finishApproved / finishDeclined` → `transaction.publish(APPROVED /
  DECLINED)` (the step forced, `0622ff0`), `finishError` → `transaction.fail(message)`; the first
  decision wins under the lock (no APPROVED-then-CANCELLED). `AbstractEmvBehavior.publish` drops
  decisions, ENDING, the closings and the end steps (a vendor only reports). Mastercard Single Tap
  (`35ce685`): RC 90 → `AuthResult.pinRequired` → PAX `runSingleTap` → PIN → ONLINE_AUTHORIZATION
  again, the same request / id / TEK, no exchange, "ST" (REFERENCE §5).
- **`EmvEngine`**: `emvSteps` (PublishSubject, not serialized, no `observeOn`; the terminal's,
  shared by every sale — it never completes, or the next sale's `goToStep` would be swallowed)
  and `ApduTrace`. `MainViewModel` listens to it per sale (`emvStepsOfTrx`: `takeUntil` the
  sale's end). `AbstractEmvBehavior.run` ends with `forgetTransaction()` in a `finally`
  (`213762c`): the dispatcher disposed, the sale's fields (transaction, config with field 55,
  card, search, bank answer) cleared.
  No retry, no way online, no transaction state. Made by `AbstractEmvBehavior` itself (private
  final field); everyone reads it through `engine()`. The way online is handed to the behavior
  by PosTerminal: `behavior.attach(this::authorize)` (the behavior is built before PosTerminal,
  so `this::authorize` can't go in its constructor).
- **Contracts**: `EmvBehavior` = `run` / `cancelCardSearch` / `dispose` only
  (`EmvBehaviorContractTest`); `attach(authorizer)` / `engine()` are `AbstractEmvBehavior`'s, so
  `PosTerminal.behavior` is an `AbstractEmvBehavior`. `AbstractEmvBehavior`: 16 `protected
  abstract onXxx` (`onSearchCard` included; `TRANSACTION_COMPLETION` removed 05/11, `ffd9277`), `readIccTag`,
  `cardSearchListener()`, `goToStep` (the one cancel check), `ask(step, detail,
  failClosed)` (steps 3 / 4 / 9 / 10, whose hooks return `int`), `publish`, `finish*`. `initEmvObserver()` runs at the start of
  each attempt (`prepare`; it keeps the dispatch observer the last subscriber). The kernel's
  listener (PAX) is registered once per flow and released once, in `finishContactStage` /
  `finishContactlessStage` (`ca1b16a`). `TransactionStep.isEnd()` = COMPLETED,
  ERROR or CANCELLED.
- **`EntryMethod`**: CHIP, CONTACTLESS, **MAGNETIC** (renamed from MAGSTRIPE by Ebram, `61eb255`,
  merged in `7c4677a`), MANUAL, ANY. `isMagstripe()` / `CardPresence.magstripe(...)` keep their names.
- **Removed on 28/10** (nothing used them; searched by bare name and `::name`):
  `PosTerminal.communication()` / `printer()`, `CardSearchListener.onCardRemoved`,
  `TransactionStepEvent.KEY_AMOUNT`, `HostDefaults.declineUntilWired`, `AuthResult`'s
  asyncRequestId, `EmvEnhanceApp.getOnboarding*`, `RetrofitCommunicationBehavior` +
  `crypto/purchase` + `Purchase*`, `FakePinPad`, `IngenicoPinPad`. Kept on purpose: the online
  onboarding cycle (TMK provisioning, not wired yet) and `BuildConfig.MTOKEN_TEMP` (the way out
  of the mToken literal, BACKLOG 0.12).
- **Threading**: kernel + callbacks on the transaction thread only. Keep dispatch
  synchronous: a step's hook runs before `goToStep` returns, and the kernel waits on the
  thread inside its native call.
- **Rx facts (proven by tests or the lifecycle tests)**: PublishSubject is synchronous and
  re-entrant; `takeUntil` drops re-entrant `onNext`; a throwing observer sticks a
  `SerializedSubject`; `subscribe(Consumer)` errors crash.
  - Why the lifecycle avoided Rx until `2e4fbb4`: `subscribeOn` + dispose before the task
    starts means the task **never runs** (whatever it would have freed stays held); a
    cancellable/`doOnDispose` can fire after `onComplete`; `Completable.defer` was needed just to
    keep the busy check on the caller's thread. The step-driven transaction keeps clear of all
    three: the busy check stays a plain CAS on the caller's thread, the dispatch observer is
    subscribed before TRANSACTION_STARTED and disposed only by `onEnd`, and every step runs on
    `Schedulers.from(executor)` (which never interrupts).
  - A `BehaviorSubject` replays to new subscribers; every consumer then needed `skip(1)`.
    A `PublishSubject.toSerialized()` replays nothing (see `EmvEngine` above).
  - In Kotlin (not yet done): `StateFlow` conflates (APPROVED then COMPLETED can arrive as
    COMPLETED only); `flowOn` around the busy check would queue a second sale; `awaitClose`
    also runs after a normal close.

## 7. EMV flow (PAX)

**Contact** [rxSet]: APP_SEL (`EMVAppSelect`; app choice via `ask`) → READ
(`EMVReadAppData`) → SET (`setTransactionData`: confirm card, 9C) → ODA (`EMVCardAuth`) → PR
(`EMVStartTrans`: PR+CVM+TRM+TAA+1st GAC; PIN via `ask`) → ONLINE_AUTHORIZATION (host) →
ISSUER_AUTH (`EMVCompleteTrans`) → the outcome reported once (`finish*`, no completion step since `ffd9277`). Each step hands over
to the next (`5d27307`): the host and the issuer no longer run inside the PR hook. Contactless
the same; the card-read work (9F1C, `CARD_READ`) is in `onReadCardOk` (`1d9bbeb`). Closings at
the host: `case APPROVED` / `case DECLINED` close the last request, `ENDING` the rest (`9fe7f0a`);
ACKNOWLEDGING / REVERSING / CLOSING_COMPLETED are reports. A step is published only where the
kernel works: SCRIPT_PROCESSING only for PayWave's second tap (`cf04104`); an offline PIN asks
step 10 directly, step 9 is the online PIN (`93a798a`). The PIN circle (kernel → `emvGetHolderPwd`
→ `onCardHolderPwd` → `ask` → the PIN hook returns its result → `setCallBackResult`, an
offline-PIN retry loops back) is drawn in Flows §4 / REFERENCE §4 (askStep / answerStep
replaced by `ask` + `int` hooks, 12/11). **Offline PIN** (PCI mode, `setPciMode(1)`): step 10's
hook only opens the pad and returns `CONTACT_OK`; the kernel then calls `EmvDeviceImpl`
(`setPinInputParam`, `pedVerifyPlainPin` 01 / `pedVerifyCipherPin` 04), the PED takes the PIN
and sends VERIFY to the card, and the card's SW decides (9000 / 63Cx asks again / 6983-84
blocked). The PIN never reaches the app.

**Contactless**: `ClssKernelProcess#supportsGranularSteps()` — granular: EFT, PayPass, PayWave
[rxSet]; atomic: the other 7 (one call, steps announced from callbacks). Live: Mastercard
(Book C-2), Visa (C-3), Amex (C-4) — the host file brings only these; drawn one column per
kernel in Flows §8 (`2a56453`). ⚠ Read from our code; not yet checked against EMVCo's Books A /
B / C-x (not in the repo, emvco.com blocked here) — Ebram parked it 22/11.
- Granular: APP_SEL → SET → READ → ODA/PR (PayWave: PR then ODA,
  `restrictionsBeforeOfflineDataAuth()`) → remaining call → online → ISSUER_AUTH (2nd tap) →
  SCRIPT (PayWave `Clss_IssScriptProc_Wave`) → the outcome.
- PayPass: the ODA stage loads the CAPK; the ODA itself is inside `Clss_TransProc_MC_MChip`.
- `CLSS_RESELECT_APP` from any granular stage → `reselectApplication()` → start over at SET.
- An AAC from `Clss_Proctrans_Wave` makes no further kernel call (`cardDeclined`).

**Facts**
- **Never write 9F03 into the contact kernel** (AUC → cashback → TVR b2b5 → IAC-Denial → AAC
  −11; device-confirmed). `readIccTag` answers 9F03 as zeros. Sale transType `0x00`.
- Online-only: `forceOnline=1` was commented out on 24/11, as the old app (it set TVR byte 4 bit 4
  "merchant forced online", 0080008800, and a Visa sale got RC 902; the old app's approved one had
  0080008000). Sales go online through the floor limit; nothing is approved offline. A kernel TC
  (`RESULT_OFFLINE_APPROVED`) after the 1st GAC goes to the host without an ARQC and the host's
  answer is the result (REFERENCE §5). (Decide if TC-to-host is the rule: BACKLOG 1.6.)
  **Refunds ask for an ARQC like a sale** (production cards, 01/11): they go online the normal
  way; an AAC on a refund is a decline, as in PAX's demo (the old "refund AAC → host" case was
  an assumption, removed).
  [rxSet] a cancel before the host step sends nothing; the card still gets its 2nd GAC.
- **Terminal Capabilities**: Visa/contact take one **9F33** (Visa: `TERMINALCAPABILITIES`
  CardDataInput+CVMSupport+OffDataAuth → `aucTmCap`, e.g. E06848). **PayPass takes separate
  tags** — DF8117 / DF8118 (CVM required) / DF8119 (no CVM) / DF811F — the kernel builds 9F33
  per transaction (E060C8 above the CVM limit, E008C8 below). Never merge them.
- Amount limits reach the kernel as **n12 BCD** (`getPaddedNumber(x, 12)`) or as native
  `long` fields (`Clss_PreProcInfo`, `Clss_VisaAidParam`, `EMV_APPLIST`). Exception: RuPay
  floor limit padded to 8 (unused).
- PIN: `getPinBlock` timeout in **ms**, no UI of its own; online PIN = AES TPK at index 1, written
  in the clear (source index 0 = no key, not a TLK slot), ISO 9564 format 4: built inside the PED by
  `ped.getPinBlock(INDEX_AES_PEK, …, 0x14)` with the full PAN (format 0 / 3DES got "HSM command
  error" from the bank). The RSA wraps the keys (PEK, TEK), never the PIN block. Close each reader in its own try/catch (ICC#97 otherwise).

## 8. Parameters

- **Where parameters live**: GreenDAO is the source of truth (from the host XML; the JSON seed
  once, at first start, as a fallback). The cache (`EmvParamService.cache`, static, one per
  process) is its in-memory copy and the only thing applied to the kernel, in `preTransProcess`
  on every attempt. The kernel stores nothing.
- **Cache**: `getCachedEmvParam()` — `null` → `loadFromDatabase()` reads every table and
  `toEmvProcessParam` sets all 13 parameters (an empty table = an empty list, never `null`;
  `EmvParamServiceCacheTest`). Since `c5641de` (18/11, Hassan) the cache is reloaded right
  after a change: every `BaseDaoHelper` write (not `TransData`) and every `ConfigParamService`
  write → `EmvParamService.onDataChanged()` → `reload()`; bulk writes (`ConfigInit`,
  `applyFromZip`) sit in `beginBatch()` / `endBatch()` and reload once. A failed reload leaves
  it empty and the first sale loads it. Don't read the DB per transaction. Not device-tested.
- **Download** (`EmvParamUpdater.applyFromZip`): contact XML → contact AIDs (ICS profile via
  `CARDSCHEMECONFIGRATION`) + CAPKs; contactless XML → PayPass (`PAYPASSCONFIGURATION` shared
  by all AIDs), PayWave (`TERMINALCAPABILITIES` shared; `INTERWARELIST` per transaction type;
  floor = `ContactlessFloorLimit`), Amex (+DRL). [rxSet] a contactless kernel the package
  doesn't bring is **deleted** (DPAS, EFT, JCB, Mir, PBOC, Pure, RuPay always: no parser). The
  result lists applied / removed / each file's sections; the cache reloads whenever the DB
  changed.
- Not read on purpose: `OTHERCONFIGURATION` (terminal identity stays local); PayWave
  `PROGRAMIDLIST` (DRL, unused) and `TransTypeCapa/TermInput/TermOutput` (mapping unknown).
- **Terminal identity**: TID / MID from `acquirer.json` → `Acquirer` table; MCC, merchant
  name/address, conversion rate from `config.json`. Demo values today (TID 12345678, MCC
  0840); nothing updates them; the host's `SaleResponse` carries the real TID/MID. Open:
  onboarding vs a settings screen.
- **EMV Params screen**: two sources, no fallback between them — **Cached** (the kernel's cache
  as it is, `EmvParams.cachedRows`; never loads it: "The cache is empty — it loads at the first
  transaction") and **DB** (GreenDAO, `rows`). "Downloaded XML" (debug): the files as the host
  sent them.

## 9. Host

`orchestration/exchange` → `orchestration/sale|refund`. **Two keys** (Flows §4 "The two keys",
REFERENCE §5): the **TEK** (16 random bytes per request, app memory only) encrypts the bodies
(`AesEnvelopeCrypto` AES/CBC/PKCS5, IV in front) and goes RSA-wrapped as `transactionKey` in the
exchange; the **PEK** (16 random bytes per attempt, made at the first need: the online PIN pad
or the first online request) is written into the PED in the clear (`AES_TPK` index 1, source index 0 = clear),
goes RSA-wrapped as `pinKey` in every exchange, and the PED's PIN block under it goes as
`encPinBlock` in the sale. RSA = the bank's public key from onboarding (PKCS#1). ⚠ A production PED
may refuse the clear write (then every online PIN fails); no KCV. Nothing has to be injected.
**Secrets at rest** (`39792d3`, the old app's way — Ebram: "the old code is your reference"):
`OnboardingState` keeps the public key, sacs, challenge and service account encrypted by the POS
master key in the PED (`PaxMasterKey`: index 0x20, AES-192 written once in the clear at start-up,
`calcAes` CBC with the old fixed IV, `'@'` padding + its count in `<key>_padding`); the access token
stays plain; no rotation, no reset (a failed decrypt reads `null` → `notSent`). Seam: core
`MasterKey`, installed by `TerminalFactory` through static `OnboardingState.useMasterKey`. No
migration: an already onboarded terminal must be onboarded once after the update.
`transactionType` "PURCHASE". Encrypted fields uppercase hex, HMAC base64, amounts
major-unit doubles, `accountId` header. mToken expires ~3 days (`403 Token has expired`,
editable on onboarding). Each payment call: OkHttp `callTimeout` 45 s (`8a5b4b5`, was 25 s;
exchange + sale ≤ 90 s, the same as `PosTerminal.authorize`'s 90 s, which does not cut the wait).
Field 55: each tag once (`eb934bb`; the old app's repeated 9F09 / 9F33 / 9F34 / 9F35 / 9F41
removed; 9F41 = 0) — not tried with the bank yet. Logs (`SaleComm`, debug): `CHIP_DATA`,
`SALE_RESPONSE:Serialized`, `SALE_RESPONSE decoded: RC … | chipData 91 / 8A / 71 / 72`
(`5756a70`). Sale request matches the old
app (`OldAppSaleRequestTest`): posEntryMode chip 051 / contactless 071 / swipe 901 / manual
011, cvm 3 offline PIN / 2 online PIN.
**Acknowledgement / reversal** (`3d5fea1`, `30cd5aa`; REFERENCE §5): `PosTerminal.authorize`
names each request (`asyncRequestId`, a UUID, on `TransactionConfig`) before sending; after the
end `closeOnline` sends `orchestration/acknowledgement` (host approved + APPROVED + COMPLETED,
last request) or `orchestration/reverse` (host approved but not completed, or no usable answer);
plain JSON `{asyncRequestId, transactionType}`, the sale's headers (mToken assumed); sent and
waited for (15 s) before the terminal is free — the safe end, `9278c35` — not retried and not
stored (no journal: BACKLOG 0.15). Not reversed — `AuthResult.notSent`, decided by the network
alone (`SaleCommunicationBehavior.answerOf`; `HostNotReachedException` never leaves it; the core's
`failureOf` only maps its own 90 s timeout): never sent, token refresh, any exchange failure, sale/refund HTTP
401/403, no connection. Errors name their step (`Exchange: HTTP 403 Forbidden`). Not tried on the
host yet.

**Host code 999** (card acceptance's `ErrorCodes.AUTO_RESET`): `SaleCommunicationBehavior.hostStatusCode`
reads a failed call as `ErrorUtils.handleHttpException` does — HTTP 401 / ≥ 408 (so an HTTP 999 too),
the error body's `statusCode` for 400 / 402–407, HTTP 404 with no error body, else -1; it consumes
the error body. A 999 on token refresh, sale / refund or reversal runs the whole RKI onboarding
again on the transaction thread (`reOnboard` → `onboarding.runOfflineCycle`) and makes the call once
more. A failed re-onboarding leaves the terminal not onboarded, so later sales are not sent. Checked
outside the repo with a scratch JVM program using real Retrofit `HttpException`s built from
`Response.error(...)` (19 cases: 999 as HTTP and in the body, 400 / 402–407 / 404 / 405 body, 401
and 408 HTTP wins, 500, 404 with no error body, string / null / malformed body, non-HTTP error;
0 mismatches). Not device-tested; the host has not been seen sending 999.

## 10. Device test cases (`report_easylink.xlsx`, "Device test form")

Columns: # / Case / Do / Expect / one Pass-Fail-Not run column per branch / Notes. Status
below = Finalvision and rxDispatchEmvSteps (identical, 2026-10-15): 8 Pass, 2 Fail, 14 Not run.
"Look at" = where the proof is.
**`transactionOwnsSteps` @ `19cc019` (2026-10-25)**: chip sale — Pass; #11 tap again — **Pass**
(it was Fail on the old branches). Every other row: not run on this branch yet.

| # | Case | Code path | Look at | Status |
|---|---|---|---|---|
| 1 | Chip, no PIN | contact runners → online → 2nd GAC | each stage once in UI + APDU trace | Not run |
| 2 | Chip offline PIN (MC) | `onCardHolderPwd` offline → kernel verifies | PIN pad; no PIN block in sale request (`SaleComm`) | **Pass** |
| 3 | Offline PIN wrong then right | kernel asks again (`emvGetHolderPwd` twice) | approved | **Pass** |
| 4 | Chip online PIN (MC) | online PIN pad → PEK + PIN block | `pinKey` + PIN block in the request | Not run |
| 5 | Chip online PIN (Visa) | same | same | Not run |
| 6 | Contactless Visa, no CVM | PayWave (rxSet: granular) | one READ in the trace | **Pass** |
| 7 | Contactless Visa, online PIN | `onCardHolderPwd(true…)` from `startContactlessTransProcess` | PIN pad, host result | Not run |
| 8 | Contactless MC, no CVM | PayPass granular | read / ODA / PR once each | **Pass** |
| 9 | Contactless MC, online PIN | same as 7; 9F33 = E060C8 | PIN pad, host result | Not run |
| 10 | See Phone | `seePhone()` retry, `MAX_TAP_RETRIES` | prompt, 2nd tap completes, >3 declines | **Fail** (open bug) |
| 11 | Tap again during search | `markTryAgainOnCommunicationError`, `onSearchRetry` | "Card not read — tap again", same search | **Fail** (open bug) |
| 12 | Visa second tap | ISSUER_AUTH 2nd tap → (rxSet) SCRIPT step | "Tap the same card again" | Not run |
| 13 | Cancel, then new sale | `PosTerminal` busy / cancel | BUSY or starts; no ERROR on the new sale | Not run |
| 14 | Back, then new sale | same | same | Not run |
| 15 | Cancel after host approved | 2nd GAC still runs; nothing for the cancelled sale | new sale uses its own amount | Not run |
| 16 | Host doesn't answer | `PosTerminal.authorize` 90 s | "Online failed: the host didn't answer in time" | Not run |
| 17 | Print twice | print thread, in order | two receipts, not mixed | Not run |
| 18 | Rotate mid-sale | ViewModel survives | no BUSY; sale carries on | Not run |
| 19 | Params loaded once | `initializeTerminalIfNeeded` | "terminal initialization…" only on the 1st sale | **Pass** |
| 20 | AID in the kernel | cache → `EMVAddApp` | SELECT AID → 9000 | **Pass** |
| 21 | CAPK in the kernel | `addCapk` → `EMVCardAuth` | TVR byte 1: no ODA failure | **Pass** |
| 22 | XML download and apply | `EmvParamUpdater` | "Applied …" (rxSet: also Removed / sections) | **Pass** |
| 23 | XML values reach the kernel | cache reload → limits | PIN only above the XML's CVM limit | Not run |
| 24 | Failed download keeps params | download error path | "Failed: …"; old params; sale works | Not run |

Add for **rxSetTransactionData** (new column + rows): contact banner 5 → 6; Visa 2 → 6 → 5 →
PR → ODA; app-select dialog (debug, even one AID); cancel during PIN / host → one ERROR;
refund online; kernel not in the package removed; Downloaded XML; cached details on tap;
PayWave 9F33 = E06848 in field 55; uninstall first (new column).

Add for **rxTransactionDesign** (its own column): rows 13, 14, 15, 18 (cancel / back / cancel
after approve / rotate — this branch changes their path); Retry after a decline; BUSY screen
when a cancelled search is still stopping; `MainActivity` status after a sale.

## 11. Open

- Device form on `transactionOwnsSteps` (§10): everything but the chip sale and #11.
- Online PIN keys (Flows §4): source index 0 = a clear write (PAX demo: "write plainTex TDK"),
  no TLK needed — confirm on the device (form rows 4, 5) or with PAX, and whether a production
  PED accepts a clear key; add a KCV. Form rows 4, 5, 7, 9 not run.
- POS master key (`39792d3`): device-test the write at 0x20, `calcAes`, a fresh onboarding and a
  sale after it; terminals onboarded before it must onboard again.
- EMV books: check the contactless columns (Flows §8) against Books A / B / C-2 / C-3 / C-4, and
  get PAX's EMVCo Letters of Approval for the kernel versions we ship. Brand testing (Mastercard /
  Visa) needs test tools; Ebram asked the business for UL tools (17/11).
- Next work, in order (handoff §6): Gradle build + device form → the SDK (handoff §5, after
  §5.4 is answered) → release guards (risks 4–7) → payment safety around the host (risks 1–3).
- Payment safety: ack / reversal are sent now but never stored or retried (BACKLOG 0.15); Retry
  is offered after "the host didn't answer" (1.5); 4xx other than 401/403 still reversed (1.16).
- Mastercard Single Tap is built (`35ce685`); open (BACKLOG 4.11): RC 90 as HTTP 200 or 4xx,
  posEntryMode 071 assumed. The 90 s / 60 s host timeouts don't cut the wait (`fromCallable` on
  the transaction thread; `callTimeout` is the real bound) — fix needs a decision.
- Design idea 2 is built (`2e4fbb4`, synchronous since `8843cb1`); the end itself is still a
  direct `onEnd()` call (the `finally` of `runTransaction`), not a step. Search + retry in the
  EMV (`9a911d1`) and the safe end (`9278c35`): not device-tested — chip, tap, swipe, tap again,
  See Phone, fallback, cancel while searching, a host that doesn't answer the reversal.
- `coroutineDesign` must catch up with this branch: `doc/catchup-coroutine.md` (steps S → V) and
  `doc/prompt-coroutineDesign.md` (the prompt for that thread).
- Bugs still open: #10 See Phone not device-tested on this branch; the Visa 2nd tap doesn't wait
  for the card (1.4); `clsLastNeedSeePhone` carries over (2.1); TAC Denial read as DF8121 (2.5);
  the server's text after "HTTP 403" (4.1); demo TID / MCC.
- Parameters: CAPKs not validated (expiry, checksum, duplicates; 76 / 88 seed CAPKs expired); no
  AID / CAPK check before a transaction; no automatic update; a bad number parses as 0.
- Release gate: full PAN / field 55 on screen and receipt, `Level.BODY` logging, a live mToken in
  `HostAppKeys`, `RELEASE` hard-coded `false` (no DB encryption), no minify / signing — BACKLOG
  §5 and its status table.
- Kotlin + coroutines: on `coroutineDesign`; rules and catch-up in `catchup-coroutine.md`.
- `nativetouchevent-release.aar` is no longer used (`2b33f0c`): `Sdk.TouchEvent` / `getTouchEvent()`
  are gone, so `Rebuild Project` no longer trips on it. The file is still in `poslib/libs`.
- On this branch the PAX SDK compiles against NeptuneLite V4.27 `compileOnly` (the host app ships
  it), vendor-pax has no `:network` (host communication / parameter download disabled), and the
  demo DAL is gone — so the standalone `:app` is not a full PAX app here; the AAR inside
  `momkn_card_acceptance` is the product. Not device-tested (`doc/INTEGRATION-AAR.md` §7).
- **SDK direction (Ebram, 05/11 — keep it in mind):** other apps will integrate us for the card /
  EMV part, and he wants to ship the **search-card screen** too. The simplest contract: the app
  gives its bank (`CommunicationBehavior`: `connectToHost` required, `acknowledge` / `reverse`
  optional; the request arrives named with its `asyncRequestId`) and optionally a
  `PrinterBehavior`, then starts / cancels (`acceptCard`, `cancel`) and observes
  `transaction.steps()`. `dispatchTransactionStep` (ACK / reversal = payment safety) stays inside
  the SDK, never in the app. Easiest steps (Flows §11): `TerminalFactory.create(app,
  communication, printer)`; an `easylink-ui` library module (core only) with `SearchCardFragment` +
  its ViewModel and layouts (resources prefixed `easylink_`); a `TerminalProvider` interface for the
  app's `Application`; a `PaymentActivity` / result contract instead of `finish()`; debug tools
  debug-only; the release gate (BACKLOG §5) closed before anyone else gets it. Direction only, no
  code yet.
- Everything else, ranked (status re-checked 27/10): `doc/BACKLOG.md` (status table at the top).

## 12. Never again

- Don't guess EMV tags/protocol — check PAX source/specs or a real host file; flag assumptions.
- Grep the bare name **and** `Class::method` before deleting "dead" code.
- Never silently delete payment-safety code (torn log) — ask.
- No bulk `sed` renames in Java. Don't dismiss native-lib / permission errors.
- Don't move uncommitted work between branches with stash without saying so.
- "I want to get rid of X" means X goes away, not that it gets hidden behind another layer
  (the first `rxTx` commit hid `scheduleDirect` and added a second steps stream). If unclear
  what he wants gone, ask in one line first.
- Don't write a big doc nobody asked for: a prompt is a prompt. A doc about a design that is
  still moving is stale within the hour.
- Before judging a branch, check which commit it is built on (`coroutineDesign` was built on
  the discarded `ae25378`, so it lacked every later fix).
- Don't refactor on top of code that hasn't passed the device form without saying so.
- A subagent's claim is a claim: verify it in the code before it goes into a doc.
