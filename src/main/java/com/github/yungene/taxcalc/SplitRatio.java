package com.github.yungene.taxcalc;

import java.math.BigInteger;

/** New shares per old share, expressed as a reduced fraction. */
final class SplitRatio {
    final BigInteger numerator;
    final BigInteger denominator;

    SplitRatio(BigInteger numerator, BigInteger denominator) {
        if (numerator.signum() <= 0 || denominator.signum() <= 0) {
            throw new IllegalArgumentException("Split share counts must be positive integers");
        }
        BigInteger commonFactor = numerator.gcd(denominator);
        this.numerator = numerator.divide(commonFactor);
        this.denominator = denominator.divide(commonFactor);
    }

    @Override
    public String toString() {
        return numerator + ":" + denominator;
    }
}
