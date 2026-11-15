package com.github.yungene.taxcalc;

import java.time.LocalDate;

/** A registry-declared, tax-neutral share conversion. */
final class CorporateAction {
    final LocalDate effectiveDate;
    final String oldIsin;
    final String newIsin;
    final double ratio;

    CorporateAction(LocalDate effectiveDate, String oldIsin, String newIsin, double ratio) {
        if (effectiveDate == null || oldIsin == null || oldIsin.trim().isEmpty()
                || newIsin == null || newIsin.trim().isEmpty() || oldIsin.equals(newIsin)
                || !Double.isFinite(ratio) || ratio <= 0) {
            throw new IllegalArgumentException("Invalid corporate action");
        }
        this.effectiveDate = effectiveDate;
        this.oldIsin = oldIsin.trim();
        this.newIsin = newIsin.trim();
        this.ratio = ratio;
    }
}
