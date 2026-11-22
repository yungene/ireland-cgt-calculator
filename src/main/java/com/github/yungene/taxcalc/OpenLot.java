package com.github.yungene.taxcalc;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;

/** The shares and acquisition cost still held from an immutable purchase. */
final class OpenLot {
	final Transaction source;
	private int quantity;
	// Keep the sign of the broker amount until converting an allocated portion to basis.
	private long remainingNetAmount;
	// Capture the before-fee display total at the first split to preserve it across later splits.
	private long remainingAmountBeforeFees;
	private final List<StockSplitAdjustment> splitAdjustments = new ArrayList<>();

	OpenLot(Transaction source) {
		if (!source.isBuy()) throw new IllegalArgumentException("An open lot requires a purchase");
		this.source = source;
		this.quantity = source.getQuantity();
		this.remainingNetAmount = source.getNetAmountEur();
	}

	int getQuantity() {
		return quantity;
	}

	void validateSplit(CorporateAction action) {
		quantityAfterSplit(action);
		beforeFeeTotalForSplit();
	}

	void applySplit(CorporateAction action) {
		int quantityBefore = quantity;
		int quantityAfter = quantityAfterSplit(action);
		long unitBasisBefore = unitBasis();
		remainingAmountBeforeFees = beforeFeeTotalForSplit();
		quantity = quantityAfter;
		splitAdjustments.add(new StockSplitAdjustment(action, quantityBefore, quantity, unitBasisBefore, unitBasis()));
	}

	/**
	 * Calculates the new share count for one lot before the caller applies the split.
	 * Lots hold whole shares, so a 3-for-2 split on 5 shares fails because it would leave 7.5 shares.
	 */
	private int quantityAfterSplit(CorporateAction action) {
		BigInteger scaled = BigInteger.valueOf(quantity).multiply(action.ratio.numerator);
		BigInteger[] shares = scaled.divideAndRemainder(action.ratio.denominator);
		// TODO: support better splits for uneven scenarios
		if (shares[1].signum() != 0) {
			throw new IllegalArgumentException("Split " + action.ratio + " on " + action.effectiveDate
					+ " produces a fractional share quantity for the " + quantity + "-share lot of " + source.getStock().getIsin());
		}
		try {
			return shares[0].intValueExact();
		} catch (ArithmeticException e) {
			throw new IllegalArgumentException("Split produces an oversized share quantity for "
					+ source.getStock().getIsin(), e);
		}
	}

	private long unitBasis() {
		long unitPrice = Transaction.displayUnitPrice(remainingNetAmount, quantity);
		return remainingNetAmount > 0 ? -unitPrice : unitPrice;
	}

	private long beforeFeeTotalForSplit() {
		return splitAdjustments.isEmpty() ? Math.multiplyExact(source.getEuroPrice(), quantity) : remainingAmountBeforeFees;
	}

	/** Allocates a proportional share of the lot's totals and snapshots the matched shares. */
	Match take(int shares) {
		if (shares <= 0 || shares > quantity) {
			throw new IllegalArgumentException("Matched shares must be positive and within the open lot");
		}
		long netAmount = Transaction.proportionalAmount(remainingNetAmount, shares, quantity);
		long amountBeforeFees;
		long grossUnitPrice;
		long netUnitPrice;
		if (splitAdjustments.isEmpty()) {
			amountBeforeFees = 0;
			grossUnitPrice = source.getEuroPrice();
			netUnitPrice = source.getEuroTotalPrice();
		} else {
			amountBeforeFees = Transaction.proportionalAmount(remainingAmountBeforeFees, shares, quantity);
			grossUnitPrice = Transaction.displayUnitPrice(amountBeforeFees, shares);
			netUnitPrice = Transaction.displayUnitPrice(netAmount, shares);
		}

		Match match = new Match(source, shares, netAmount, grossUnitPrice, netUnitPrice, splitAdjustments);
		// Subtract the matched totals so any rounding remainder stays with the unsold shares.
		remainingNetAmount = Math.subtractExact(remainingNetAmount, netAmount);
		remainingAmountBeforeFees = Math.subtractExact(remainingAmountBeforeFees, amountBeforeFees);
		quantity -= shares;
		return match;
	}

	/** The portion of a purchase recorded permanently in one disposal report. */
	static final class Match {
		final Transaction source;
		final int quantity;
		final long netAmount;
		private final long grossUnitPrice;
		final long netUnitPrice;
		final List<StockSplitAdjustment> splitAdjustments;

		private Match(Transaction source, int quantity, long netAmount, long grossUnitPrice, long netUnitPrice,
				List<StockSplitAdjustment> splitAdjustments) {
			this.source = source;
			this.quantity = quantity;
			this.netAmount = netAmount;
			this.grossUnitPrice = grossUnitPrice;
			this.netUnitPrice = netUnitPrice;
			this.splitAdjustments = List.copyOf(splitAdjustments);
		}

		@Override
		public String toString() {
			return source.formatAudit(quantity, grossUnitPrice, netUnitPrice, netAmount, splitAdjustments);
		}
	}
}
