package com.github.yungene.taxcalc;

import java.time.LocalDate;

/** Audit record for one split applied to a buy transaction/lot. */
final class StockSplitAdjustment {
    final LocalDate effectiveDate;
    final String oldIsin;
    final String newIsin;
    final SplitRatio ratio;
    final int quantityBefore;
    final int quantityAfter;
    final long unitBasisBefore;
    final long unitBasisAfter;

    StockSplitAdjustment(CorporateAction action, int quantityBefore, int quantityAfter,
            long unitBasisBefore, long unitBasisAfter) {
        this.effectiveDate = action.effectiveDate;
        this.oldIsin = action.oldIsin;
        this.newIsin = action.newIsin;
        this.ratio = action.ratio;
        this.quantityBefore = quantityBefore;
        this.quantityAfter = quantityAfter;
        this.unitBasisBefore = unitBasisBefore;
        this.unitBasisAfter = unitBasisAfter;
    }

    @Override
    public String toString() {
        return "StockSplitAdjustment [effectiveDate=" + effectiveDate + ", " + oldIsin + " -> " + newIsin
                + ", ratio=" + ratio + ", quantity=" + quantityBefore + " -> " + quantityAfter
                + ", unitBasis=" + Transaction.milToString(unitBasisBefore) + " -> "
                + Transaction.milToString(unitBasisAfter) + "]";
    }
}
