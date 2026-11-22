package com.github.yungene.taxcalc;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * We use 4 point precision. I.e. 4.35 euro is stored as 43500 in Java. Degiro's
 * CSV seems to provide at most 4 point precision as well. They do some rounding
 * as well.
 */
class Transaction {

	public static long euroToMil(long euros, long cents) {
		return Math.addExact(Math.multiplyExact(10_000L, euros), Math.multiplyExact(100L, cents));
	}

	public static String milToString(long mil) {
		return BigDecimal.valueOf(mil, 4).setScale(2, RoundingMode.HALF_UP).toPlainString();
	}

	private boolean isBuy;
	private LocalDateTime datetime;
	private Stock stock;
	private int quantity;
	private long euroPrice;
	// Fee-adjusted price per share.
	private long euroTotalPrice;
	// Not unique if we don't use aggregate report. Single order can get executed as
	// multiple transactions on multiple exchanges.
	private String orderId;
	// Sequence number based on order in CSV file, so based on datetime.
	// Can be used for quick ordering. This is assumed to have the same or higher
	// resolution that datetime.
	private int seqNum;
	private final List<StockSplitAdjustment> splitAdjustments = new ArrayList<>();
	// Total for these shares after fees, in units of EUR 0.0001. Outflows are negative.
	private final long netAmountEur;
	// Capture the before-fee display total at the first split to preserve it across later splits.
	private long lotTotalBeforeFees;

	public Transaction(boolean isBuy, LocalDateTime datetime, Stock stock, int quantity, long euroPrice,
			long euroTotalPrice, String orderId, int seqNum) {
		this(isBuy, datetime, stock, quantity, euroPrice, euroTotalPrice,
				netAmountFromUnitPrice(isBuy, euroTotalPrice, quantity), orderId, seqNum);
	}

	Transaction(boolean isBuy, LocalDateTime datetime, Stock stock, int quantity, long euroPrice,
			long euroTotalPrice, long netAmountEur, String orderId, int seqNum) {
		if (quantity <= 0) {
			throw new IllegalArgumentException("Transaction quantity must be positive");
		}
		if (euroPrice < 0 || euroTotalPrice < 0) {
			throw new IllegalArgumentException("Some arguments supplied are < 0. Please investigate.");
		}
		this.isBuy = isBuy;
		this.datetime = datetime;
		this.stock = stock;
		this.quantity = quantity;

		this.euroPrice = euroPrice;
		this.euroTotalPrice = euroTotalPrice;
		this.netAmountEur = netAmountEur;
		this.orderId = orderId;
		this.seqNum = seqNum;
	}

	public boolean isBuy() {
		return this.isBuy;
	}

	public boolean isSell() {
		return !this.isBuy();
	}

	public LocalDateTime getDatetime() {
		return datetime;
	}

	public Stock getStock() {
		return stock;
	}

	public int getQuantity() {
		return quantity;
	}

	public long getEuroPrice() {
		return splitAdjustments.isEmpty() ? euroPrice : displayUnitPrice(lotTotalBeforeFees, quantity);
	}

	/**
	 * Calculates the new share count for one lot before the caller applies the split.
	 * Lots hold whole shares, so a 3-for-2 split on 5 shares fails because it would leave 7.5 shares.
	 */
	private int quantityAfterSplit(CorporateAction action) {
		if (!isBuy) throw new IllegalStateException("Only buy lots can be scaled for a split");
		BigInteger scaled = BigInteger.valueOf(quantity).multiply(action.ratio.numerator);
		BigInteger[] shares = scaled.divideAndRemainder(action.ratio.denominator);
		// TODO: support better splits for uneven scenarios
		if (shares[1].signum() != 0) {
			throw new IllegalArgumentException("Split " + action.ratio + " on " + action.effectiveDate
					+ " produces a fractional share quantity for the " + quantity + "-share lot of " + stock.getIsin());
		}
		try {
			return shares[0].intValueExact();
		} catch (ArithmeticException e) {
			throw new IllegalArgumentException("Split produces an oversized share quantity for "
					+ stock.getIsin(), e);
		}
	}

	void validateSplit(CorporateAction action) {
		quantityAfterSplit(action);
		beforeFeeTotalForSplit();
	}

	void applySplit(CorporateAction action) {
		int quantityBefore = quantity;
		int quantityAfter = quantityAfterSplit(action);
		long unitBasisBefore = unitBasis();
		lotTotalBeforeFees = beforeFeeTotalForSplit();
		quantity = quantityAfter;
		splitAdjustments.add(new StockSplitAdjustment(action, quantityBefore, quantity, unitBasisBefore, unitBasis()));
	}

	private long unitBasis() {
		long unitPrice = displayUnitPrice(netAmountEur, quantity);
		return netAmountEur > 0 ? -unitPrice : unitPrice;
	}

	private long beforeFeeTotalForSplit() {
		return splitAdjustments.isEmpty() ? Math.multiplyExact(euroPrice, quantity) : lotTotalBeforeFees;
	}

	public List<StockSplitAdjustment> getSplitAdjustments() {
		return Collections.unmodifiableList(splitAdjustments);
	}

	// Fee-adjusted amount per share for display.
	public long getEuroTotalPrice() {
		return splitAdjustments.isEmpty() ? euroTotalPrice : displayUnitPrice(netAmountEur, quantity);
	}

	static long displayUnitPrice(long total, int quantity) {
		long unitPrice = total / quantity;
		return unitPrice == Long.MIN_VALUE ? Long.MAX_VALUE : Math.abs(unitPrice);
	}

	long getTotalBasis() {
		return Math.negateExact(netAmountEur);
	}

	long getNetAmountEur() {
		return netAmountEur;
	}

	private static long netAmountFromUnitPrice(boolean isBuy, long unitAmount, int shares) {
		return Math.multiplyExact(unitAmount, isBuy ? -(long) shares : shares);
	}

	public int getAbsQuantity() {
		return Math.abs(this.quantity);
	}

	public String getOrderId() {
		return orderId;
	}

	public int getSeqNum() {
		return seqNum;
	}
	
//	public String prettyPrint() {
//		StringBuilder sb = new StringBuilder("");
//		sb.append(isBuy)
//		return sb.toString();
//	}

	@Override
	public String toString() {
		return "Transaction [isBuy=" + isBuy + ", datetime=" + datetime + ", stock=" + stock + ", quantity=" + quantity
				+ ", euroPrice=" + getEuroPrice() + ", euroTotalPrice=" + getEuroTotalPrice()
				+ ", netAmountEur=" + netAmountEur + ", orderId=" + orderId
				+ ", seqNum=" + seqNum + ", splitAdjustments=" + splitAdjustments + "]";
	}

	/** Copies all or part of a trade and allocates a proportional share of its totals. */
	public Transaction copyWithNewQuantity(int quantity) {
		if (quantity <= 0) {
			throw new IllegalArgumentException("Transaction quantity must be positive");
		}
		if (quantity > this.quantity) {
			throw new RuntimeException("Cannot increase quantity.");
		}
		return copyWithAllocatedNetAmount(quantity, netAmountForQuantity(quantity));
	}

	Transaction copyWithAllocatedNetAmount(int quantity, long allocatedNetAmount) {
		Transaction copy = new Transaction(this.isBuy, this.datetime, this.stock, quantity, this.euroPrice,
				this.euroTotalPrice, allocatedNetAmount, this.orderId, this.seqNum);
		if (!splitAdjustments.isEmpty()) {
			copy.lotTotalBeforeFees = proportionalAmount(lotTotalBeforeFees, quantity);
		}
		copy.splitAdjustments.addAll(this.splitAdjustments);
		return copy;
	}

	Transaction remainingBuyLot(Transaction consumed) {
		// Subtract the matched totals so any rounding remainder stays with the unsold shares.
		Transaction remainder = copyWithAllocatedNetAmount(quantity - consumed.quantity,
				Math.subtractExact(netAmountEur, consumed.netAmountEur));
		if (!splitAdjustments.isEmpty()) {
			remainder.lotTotalBeforeFees = Math.subtractExact(lotTotalBeforeFees, consumed.lotTotalBeforeFees);
		}
		return remainder;
	}

	long netAmountForQuantity(int shares) {
		return proportionalAmount(netAmountEur, shares);
	}

	private long proportionalAmount(long amount, int shares) {
		if (shares == quantity) return amount;
		return BigInteger.valueOf(amount).multiply(BigInteger.valueOf(shares))
				.divide(BigInteger.valueOf(quantity)).longValueExact();
	}

	@Override
	public boolean equals(Object obj) {
		if (this == obj)
			return true;
		if (obj == null)
			return false;
		if (getClass() != obj.getClass())
			return false;
		Transaction other = (Transaction) obj;
		return Objects.equals(datetime, other.datetime) && getEuroPrice() == other.getEuroPrice()
				&& getEuroTotalPrice() == other.getEuroTotalPrice()
				&& netAmountEur == other.netAmountEur && isBuy == other.isBuy
				&& Objects.equals(orderId, other.orderId) && quantity == other.quantity && seqNum == other.seqNum
				&& Objects.equals(stock, other.stock);
	}

	@Override
	public int hashCode() {
		return Objects.hash(datetime, getEuroPrice(), getEuroTotalPrice(), netAmountEur, isBuy,
				orderId, quantity, seqNum, stock);
	}

}
