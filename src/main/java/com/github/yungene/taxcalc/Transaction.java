package com.github.yungene.taxcalc;

import java.math.BigInteger;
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
		return 10000 * euros + 100 * cents;
	}

	public static long getEurosFromMil(long mil) {
		return (long) (mil / 10000);
	}

	public static long getCentsFromMil(long mil) {
		return (long) ((mil - Transaction.getEurosFromMil(mil) * 10000) / 100);
	}

	public static String milToString(long mil) {
		return String.format("%d.%d", getEurosFromMil(mil), getCentsFromMil(mil));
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
	// Capture the lot's euro totals at its first split. A split preserves both totals.
	// When a lot is partially sold, allocate each total between the sold and remaining shares.
	private BigInteger lotTotalBeforeFees;
	private BigInteger lotTotalIncludingFees;

	public Transaction(boolean isBuy, LocalDateTime datetime, Stock stock, int quantity, long euroPrice,
			long euroTotalPrice, String orderId, int seqNum) {
		super();
		if (quantity < 0 || euroPrice < 0 || euroTotalPrice < 0) {
			throw new IllegalArgumentException("Some arguments supplied are < 0. Please investigate.");
		}
		this.isBuy = isBuy;
		this.datetime = datetime;
		this.stock = stock;
		this.quantity = quantity;

		this.euroPrice = euroPrice;
		this.euroTotalPrice = euroTotalPrice;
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

	public void setQuantity(int quantity) {
		if (quantity < 0) throw new IllegalArgumentException("Quantity must be nonnegative");
		if (lotTotalIncludingFees != null) {
			lotTotalBeforeFees = this.quantity == 0 ? amountForShares(euroPrice, quantity)
					: proportionalAmount(lotTotalBeforeFees, quantity);
			lotTotalIncludingFees = this.quantity == 0 ? amountForShares(euroTotalPrice, quantity)
					: proportionalAmount(lotTotalIncludingFees, quantity);
		}
		this.quantity = quantity;
	}

	public long getEuroPrice() {
		return unitAmount(lotTotalBeforeFees, euroPrice);
	}

	/**
	 * Validates the new share count for one lot before the caller applies the split.
	 * Lots hold whole shares, so a 3-for-2 split on 5 shares fails because it would leave 7.5 shares.
	 */
	int quantityAfterSplit(CorporateAction action) {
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

	void applySplit(CorporateAction action) {
		int quantityBefore = quantity;
		int quantityAfter = quantityAfterSplit(action);
		long unitBasisBefore = getEuroTotalPrice();
		// Capture the totals from the original share count. Later splits reuse the same totals.
		if (lotTotalIncludingFees == null) {
			lotTotalBeforeFees = amountForShares(euroPrice, quantity);
			lotTotalIncludingFees = getTotalBasis();
		}
		quantity = quantityAfter;
		splitAdjustments.add(new StockSplitAdjustment(action, quantityBefore, quantity, unitBasisBefore,
				getEuroTotalPrice()));
	}

	public List<StockSplitAdjustment> getSplitAdjustments() {
		return Collections.unmodifiableList(splitAdjustments);
	}

	// Fee-adjusted amount per share. Use getTotalBasis() to calculate gains for the lot.
	public long getEuroTotalPrice() {
		return unitAmount(lotTotalIncludingFees, euroTotalPrice);
	}

	private long unitAmount(BigInteger total, long unit) {
		if (total == null || quantity == 0) return unit;
		return total.divide(BigInteger.valueOf(quantity)).min(BigInteger.valueOf(Long.MAX_VALUE)).longValue();
	}

	BigInteger getTotalBasis() {
		return lotTotalIncludingFees == null ? amountForShares(euroTotalPrice, quantity) : lotTotalIncludingFees;
	}

	private static BigInteger amountForShares(long unitAmount, int shares) {
		return BigInteger.valueOf(unitAmount).multiply(BigInteger.valueOf(shares));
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
				+ ", euroPrice=" + getEuroPrice() + ", euroTotalPrice=" + getEuroTotalPrice() + ", orderId=" + orderId
				+ ", seqNum=" + seqNum + ", splitAdjustments=" + splitAdjustments + "]";
	}

	/** Copies all or part of a trade and allocates a proportional share of any split-adjusted totals. */
	public Transaction copyWithNewQuantity(int quantity) {
		if (quantity < 0) {
			throw new RuntimeException("quantity should be >= 0");
		}
		if (quantity > this.quantity) {
			throw new RuntimeException("Cannot increase quantity.");
		}
		Transaction copy = new Transaction(this.isBuy, this.datetime, this.stock, quantity, this.euroPrice,
				this.euroTotalPrice, this.orderId, this.seqNum);
		if (lotTotalIncludingFees != null) {
			copy.lotTotalBeforeFees = proportionalAmount(lotTotalBeforeFees, quantity);
			copy.lotTotalIncludingFees = proportionalAmount(lotTotalIncludingFees, quantity);
		}
		copy.splitAdjustments.addAll(this.splitAdjustments);
		return copy;
	}

	Transaction remainingBuyLot(Transaction consumed) {
		Transaction remainder = copyWithNewQuantity(quantity - consumed.quantity);
		if (lotTotalIncludingFees != null) {
			// Subtract the matched totals so any rounding remainder stays with the unsold shares.
			remainder.lotTotalBeforeFees = lotTotalBeforeFees.subtract(consumed.lotTotalBeforeFees);
			remainder.lotTotalIncludingFees = lotTotalIncludingFees.subtract(consumed.lotTotalIncludingFees);
		}
		return remainder;
	}

	private BigInteger proportionalAmount(BigInteger amount, int shares) {
		if (shares == quantity) return amount;
		return amount.multiply(BigInteger.valueOf(shares)).divide(BigInteger.valueOf(quantity));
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
				&& getTotalBasis().equals(other.getTotalBasis()) && isBuy == other.isBuy
				&& Objects.equals(orderId, other.orderId) && quantity == other.quantity && seqNum == other.seqNum
				&& Objects.equals(stock, other.stock);
	}

	@Override
	public int hashCode() {
		return Objects.hash(datetime, getEuroPrice(), getEuroTotalPrice(), getTotalBasis(), isBuy,
				orderId, quantity, seqNum, stock);
	}

}
