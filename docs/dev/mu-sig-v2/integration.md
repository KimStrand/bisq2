# MuSig V2 integration

How MuSig V2 replaces MuSig V1 in the application (issue #5199). V1 stays in the code, but it does not run. The
desktop screens move to V2 one by one. V1 is removed when no screen uses it any more.

## Steps

| Step | State |
| --- | --- |
| 1. The application starts V2 in place of V1 | done |
| 2. The take offer screen uses V2 | done |
| 3. The pending trades list and its trade data header show V2 trades | done |
| 4. The trade state screen uses V2, screen by screen, then the mediation actions | done |
| 5. The trade details use V2 | done |
| 6. Remove V1 | open |

## Rules

- V1 code stays unchanged, also when it is no longer used, so that V1 and V2 can be compared. A change which the
  wiring of V2 needs is named in its commit and in the [decisions](decisions.md). The facade
  `bisq.mu_sig.MuSigService` is an exception: it is the entry point of the application to MuSig, so V1 and V2 share
  it. Its V1 trade methods stay until V1 is removed, but nothing calls them.
- The take offer screen uses only the facade `bisq.mu_sig.MuSigService`. The trade screens use the V2 trade
  service directly for trade actions, as the V1 and Bisq Easy screens do, and the facade for checks of users and
  their account data. Closing a trade archives it; the V2 trade service then
  leaves its chat. V1 does both in its facade.
- The screens read a trade from its read model `MuSigTradeReadModel`.

## What a developer run shows now

- Taking an offer and answering a take offer request run in V2.
- V2 trades show up in the pending trades list, with their data header and phase box. The trade state shows the
  deposit setup (screen 1a), the wait for the deposit confirmation (screen 1b), the payment step (screen 2), the
  buyer's wait for the seller's confirmation (screen 3), the seller's confirmation of the payment receipt (screen
  3a), the seller's wait for the closure (screen 3b) and the closed trade (screen 4), and a failed trade shows its
  error with export and close. Screen 1b and screen 4 show the placeholder "TODO" as the deposit transaction ID;
  V1 shows a placeholder too. The mediation banner and the request, accept and reject buttons are shown, and
  the trade details open.
- V1 trades in the data folder no longer show up in the pending trades list.
- Arbitration is not available: V2 has none yet, and V1 does not run.
- Turning MuSig off and on in the settings needs a restart of the application.

## Open topics

- **Restore what step 4 hides.** For V2 trades the trade state screen hides or drops these parts. Each comes back
  before V1 is removed. The V1 versions are in commit b3eb952f38 (`git show b3eb952f38:<file>`).
  - The arbitration banner gets no data. `shouldShowArbitrationBanner` is removed (see Arbitration below).
  - The confirmation popup of a reject with arbitration is removed with `rejectMediationResultAndRequestArbitration`.
    A reject takes effect at once and then shows the warning "no arbitrator available", as in V1 for a trade without
    an arbitrator (see Arbitration below).
- **The history screen is empty.** Closing a trade opens it, but it shows only its class name, as in V1. Archived V2
  trades stay in the store (see "Delete or redact historical trades" in the [todo list](todo.md)).
- **The read model hands out protocol classes.** The screens read where a trade stands from
  `MuSigTradeReadModel.Progress`, which hides the internal steps of the execution, and the mediation from
  `MuSigTradeReadModel.Mediation`. The read model still returns `MuSigV2FailureDetails` and `MuSigTradeState` from
  the `protocol` packages. The take offer screen and the trade state screen import `MuSigV2FailureDetails`, a plain
  record, which stays for now.
- **Activate MuSig again without a restart.** V2 is single-use. After MuSig was deactivated in the settings, a new
  activation fails until the application restarts; V1 could be started again. A failed shutdown cannot be repeated
  either. Decide whether V2 can start again in the same instance.
- **Arbitration.** V2 needs the arbitration request of the trader and the messages of the arbitrator before V1 is
  removed. Until then, a rejected mediation result has no next step. It becomes a flow of its own, but it is not
  built yet (see "Build arbitration" in the [todo list](todo.md)). Decide whether V1 can be removed before it: V1's
  arbitration pays nothing out, and from its code the arbitrator refuses its request. The arbitrator's side is in
  the `support` module and stays.
- **The shutdown waits at most 5 seconds for V2.** The facade waits for the deactivation timeout of
  `LifecycleService`. The application has 10 seconds for its whole shutdown. It is not decided whether 5 seconds are
  enough.
- **V1 trades in the data folder.** After V1 is removed, its store file is no longer read. MuSig runs only in
  developer mode, so no migration is planned. Decide whether the file is deleted.
- **V1 classes which V2 uses.** V2 and its screens use V1 classes, for example `MuSigTradeFormatter`,
  `MuSigTradeUtils`, `MusigGrpcClient`, the trade messages, and `MuSigTraderMediationService` and
  `MuSigTraderArbitrationService` for the selection of mediator and arbitrator. They move out of the V1 package when
  V1 is removed. The formatter can then take a `TradeRole` in place of the boolean of `getMakerTakerRole`, and
  `getDirectionalTitle` can take the read model. The configuration of the V2 trade service is the nested class
  `Config` of the V1 trade service; it moves too.
- **Names after V1 is removed.** The package `mu_sig_v2`, this folder and names with V2, such as
  `muSigV2TradeService` and `getMuSigV2TradeService`, get their final names.
