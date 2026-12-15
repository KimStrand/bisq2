# MuSig V2 integration

How MuSig V2 replaced MuSig V1 in the application (issue #5199). The desktop screens moved to V2 one by one, V1
was removed, and V2 took over the names of V1.

## Steps

| Step | State |
| --- | --- |
| 1. The application starts V2 in place of V1 | done |
| 2. The take offer screen uses V2 | done |
| 3. The pending trades list and its trade data header show V2 trades | done |
| 4. The trade state screen uses V2, screen by screen, then the mediation actions | done |
| 5. The trade details use V2 | done |
| 6. Remove V1 | done |
| 7. Drop "V2" from the names | done |

## Removing V1

Decided:

- **V1 is removed before arbitration exists.** V1's arbitration pays nothing out, and from its code the arbitrator
  refuses its request, so no working feature is lost. V1's arbitration code stays the template for V2's, in Git
  history (for example commit bac6dd1d1c).
- **Step 6 deletes V1's own code.** The classes which V1 and V2 share stay in `bisq.trade.mu_sig`, for example the
  trade messages, the data classes of the backend calls, `MusigGrpcClient`, `MuSigTradeFormatter`, `MuSigTradeUtils`
  and the two selection services `MuSigTraderMediationService` and `MuSigTraderArbitrationService`. The facade loses
  its V1 trade methods. The list of what is deleted is agreed before the deletion.
- **Step 7 moves V2 into `bisq.trade.mu_sig` and drops "V2" from all its names:** the package `mu_sig_v2`, the
  classes and protobuf messages which start with `MuSigV2` (`MuSigV2Trade` becomes `MuSigTrade`), the store file
  `MuSigV2TradeStore`, `getMuSigV2TradeService` and the folders `docs/dev/mu-sig-v2` and
  `docs/specifications/trade/mu-sig-v2`. Several of these names are free only after step 6. A shared class moves only
  inside `bisq.trade.mu_sig`, if its subpackage does not fit. The text "V2" in comments and docs is replaced where it
  means the protocol in general.
- **V1's store file in the data folder gets no code.** There is no backwards compatibility for MuSig. Since step 7,
  the store has V1's file name and protobuf type name `MuSigTradeStore`. The node cannot read a V1 file with the
  current layout. It moves the file into `db/unreadable`, keeps it for 90 days and shows the overlay for unreadable
  store files once ([unreadable store files](../../specifications/persistence/unreadable-store-files.md)).
  `MuSigTradeStoreFileTest` checks this for every state of V1. The store file of the development builds before
  step 7, `mu_sig_v2_trade_store.protobuf`, is no longer read and stays in the data folder.

## Rules

- The facade `bisq.mu_sig.MuSigService` is the entry point of the application to MuSig. It switches MuSig on and off,
  manages the offers and prepares a take offer.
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
- Arbitration is not available: V2 has none yet, and V1 is removed.
- Turning MuSig off and on in the settings needs a restart of the application.

## Open topics

- **Restore what step 4 hides.** For V2 trades the trade state screen hides or drops these parts. Each comes back
  with arbitration. The V1 versions are in commit bac6dd1d1c (`git show bac6dd1d1c:<file>`).
  - The arbitration banner gets no data. `shouldShowArbitrationBanner` is removed (see Arbitration below).
  - The confirmation popup of a reject with arbitration is removed with `rejectMediationResultAndRequestArbitration`.
    A reject takes effect at once and then shows the warning "no arbitrator available", as in V1 for a trade without
    an arbitrator (see Arbitration below).
- **The history screen is empty.** Closing a trade opens it, but it shows only its class name, as in V1. Archived V2
  trades stay in the store (see "Delete or redact historical trades" in the [todo list](todo.md)).
- **The read model hands out protocol classes.** The screens read where a trade stands from
  `MuSigTradeReadModel.Progress`, which hides the internal steps of the execution, and the mediation from
  `MuSigTradeReadModel.Mediation`. The read model still returns `MuSigFailureDetails` and `MuSigTradeState` from
  the `protocol` packages. The take offer screen and the trade state screen import `MuSigFailureDetails`, a plain
  record, which stays for now.
- **Activate MuSig again without a restart.** V2 is single-use. After MuSig was deactivated in the settings, a new
  activation fails until the application restarts; V1 could be started again. A failed shutdown cannot be repeated
  either. The facade starts the offer service only after the trade service has started, so a failed activation does
  not publish the user's offers. No message tells the user that a restart is needed: the screens read the setting
  and show MuSig as activated. Decide whether V2 can start again in the same instance.
- **Arbitration.** V2 has no arbitration yet, so a rejected mediation result has no next step. It becomes a flow of
  its own, but it is not built yet (see "Build arbitration" in the [todo list](todo.md)). V1 is removed before it.
  The arbitrator's side is in the `support` module and stays.
- **The shutdown waits at most 5 seconds for V2.** The facade waits for the deactivation timeout of
  `LifecycleService`. If an activation still runs at the shutdown, the facade first waits for it, at most another
  5 seconds. It does not wait again for a deactivation which ran into its timeout before the shutdown. The
  application has 10 seconds for its whole shutdown. It is not decided whether 5 seconds are enough.
- **Classes which V1 and V2 shared.** They stay in `bisq.trade.mu_sig`, for example `MuSigTradeFormatter`,
  `MuSigTradeUtils`, `MusigGrpcClient`, the trade messages, and `MuSigTraderMediationService` and
  `MuSigTraderArbitrationService`, which now only select the mediator and the arbitrator (see Removing V1). The
  formatter can take a `TradeRole` in place of the boolean of `getMakerTakerRole`, and `getDirectionalTitle` can take
  the read model. The configuration `Config` moved from the V1 trade service into the V2 trade service.
