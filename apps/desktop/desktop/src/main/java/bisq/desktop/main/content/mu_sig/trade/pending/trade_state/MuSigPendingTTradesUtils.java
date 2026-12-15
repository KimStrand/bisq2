package bisq.desktop.main.content.mu_sig.trade.pending.trade_state;

import bisq.common.encoding.Csv;
import bisq.common.file.FileMutatorUtils;
import bisq.common.monetary.Monetary;
import bisq.contract.mu_sig.MuSigContract;
import bisq.desktop.common.threading.UIThread;
import bisq.desktop.common.utils.FileChooserUtil;
import bisq.desktop.common.utils.TradeExceptionHandler;
import bisq.desktop.components.overlay.Popup;
import bisq.i18n.Res;
import bisq.presentation.formatters.AmountFormatter;
import bisq.trade.mu_sig.MuSigTradeUtils;
import bisq.trade.mu_sig_v2.MuSigTradeReadModel;
import bisq.trade.mu_sig_v2.MuSigTradeService;
import bisq.user.profile.UserProfile;
import javafx.scene.Scene;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.util.List;
import java.util.Optional;

@Slf4j
public class MuSigPendingTTradesUtils {

    public static void exportTrade(MuSigTradeReadModel trade, Scene scene) {
        String paymentProof = trade.getDepositTxId().orElseGet(() -> Res.get("data.na"));
        exportTrade(trade.getId(), trade.getShortId(), trade.getContract(), paymentProof, scene);
    }

    private static void exportTrade(String tradeId,
                                    String shortTradeId,
                                    MuSigContract contract,
                                    String paymentProof,
                                    Scene scene) {
        try {
            Monetary baseSideMonetary = MuSigTradeUtils.getBaseSideMonetary(contract);
            Monetary quoteSideMonetary = MuSigTradeUtils.getQuoteSideMonetary(contract);
            String formattedBaseAmount = AmountFormatter.formatBaseAmountWithCode(baseSideMonetary);
            String formattedQuoteAmount = AmountFormatter.formatQuoteAmountWithCode(quoteSideMonetary);
            String baseSideMethod = contract.getBaseSidePaymentMethodSpec().getDisplayString();
            String quoteSideMethod = contract.getQuoteSidePaymentMethodSpec().getDisplayString();
            String paymentMethod = baseSideMethod + " / " + quoteSideMethod;
            List<String> headers = List.of(
                    Res.get("muSig.trade.pending.table.tradeId"),
                    Res.get("muSig.trade.pending.csv.amount", baseSideMonetary.getCode()),
                    Res.get("muSig.trade.pending.csv.amount", quoteSideMonetary.getCode()),
                    Res.get("muSig.trade.pending.csv.txIdOrPreimage"),
                    Res.get("muSig.trade.pending.csv.paymentMethod")
            );
            List<List<String>> tradeData = List.of(
                    List.of(
                            tradeId,
                            formattedBaseAmount,
                            formattedQuoteAmount,
                            paymentProof,
                            paymentMethod
                    )
            );
            String csv = Csv.toCsv(headers, tradeData);
            String initialFileName = "MuSig-trade-" + shortTradeId + ".csv";
            FileChooserUtil.saveFile(scene, initialFileName)
                    .ifPresent(file -> {
                        try {
                            FileMutatorUtils.writeToPath(csv, file);
                        } catch (IOException e) {
                            new Popup().error(e).show();
                        }
                    });
        } catch (Exception e) {
            log.error("Error exporting trade {}", tradeId, e);
        }
    }

    public static void requestMediation(MuSigTradeReadModel trade, MuSigTradeService tradeService) {
        Optional<UserProfile> mediator = trade.getContract().getMediator();
        if (mediator.isPresent()) {
            new Popup().headline(Res.get("muSig.mediation.request.confirm.headline"))
                    .information(Res.get("muSig.mediation.request.confirm.msg"))
                    .actionButtonText(Res.get("muSig.mediation.request.confirm.openMediation"))
                    .onAction(() -> TradeExceptionHandler.handle(tradeService.requestMediation(trade.getId())))
                    .closeButtonText(Res.get("action.cancel"))
                    .show();
        } else {
            new Popup().warning(Res.get("muSig.mediation.request.feedback.noMediatorAvailable")).show();
        }
    }

    // V2 has no arbitration yet, so this is the V1 way for a trade without an arbitrator.
    public static void rejectMediationResult(MuSigTradeReadModel trade, MuSigTradeService tradeService) {
        TradeExceptionHandler.handle(tradeService.rejectMediationResult(trade.getId()))
                .thenAccept(rejected -> {
                    if (rejected) {
                        UIThread.run(() -> new Popup()
                                .warning(Res.get("muSig.arbitration.request.feedback.noArbitratorAvailable"))
                                .show());
                    }
                });
    }
}
