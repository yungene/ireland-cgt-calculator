package com.github.yungene.taxcalc;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

/**
 * We use 4 point precision. I.e. 4.35 euro is stored as 43500 in Java. Degiro's
 * CSV seems to provide at most 4 point precision as well. They do some rounding
 * as well.
 */
final class Transaction {

	public static long euroToMil(long euros, long cents) {
		return Math.addExact(Math.multiplyExact(10_000L, euros), Math.multiplyExact(100L, cents));
	}

	public static String milToString(long mil) {
		return BigDecimal.valueOf(mil, 4).setScale(2, RoundingMode.HALF_UP).toPlainString();
	}

	private final boolean isBuy;
	private final LocalDateTime datetime;
	private final Stock stock;
	private final int quantity;
	private final long euroPrice;
	// Fee-adjusted amount per share for display.
	private final long euroTotalPrice;
	// Not unique if we don't use aggregate report. Single order can get executed as
	// multiple transactions on multiple exchanges.
	private final String orderId;
	// Sequence number based on order in CSV file, so based on datetime.
	// Can be used for quick ordering. This is assumed to have the same or higher
	// resolution that datetime.
	private final int seqNum;
	// Total for these shares after fees, in units of EUR 0.0001. Outflows are negative.
	private final long netAmountEur;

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
		return euroPrice;
	}

	public long getEuroTotalPrice() {
		return euroTotalPrice;
	}

	static long displayUnitPrice(long total, int quantity) {
		long unitPrice = total / quantity;
		return unitPrice == Long.MIN_VALUE ? Long.MAX_VALUE : Math.abs(unitPrice);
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
	
	@Override
	public String toString() {
		return formatAudit(quantity, euroPrice, euroTotalPrice, netAmountEur, List.of());
	}

	String formatAudit(int shares, long grossUnitPrice, long netUnitPrice, long netAmount,
			List<StockSplitAdjustment> splitAdjustments) {
		return "Transaction [isBuy=" + isBuy + ", datetime=" + datetime + ", stock=" + stock + ", quantity=" + shares
				+ ", euroPrice=" + grossUnitPrice + ", euroTotalPrice=" + netUnitPrice
				+ ", netAmountEur=" + netAmount + ", orderId=" + orderId
				+ ", seqNum=" + seqNum + ", splitAdjustments=" + splitAdjustments + "]";
	}

	long netAmountForQuantity(int shares) {
		return proportionalAmount(netAmountEur, shares, quantity);
	}

	static long proportionalAmount(long amount, int shares, int totalShares) {
		if (shares == totalShares) return amount;
		return BigInteger.valueOf(amount).multiply(BigInteger.valueOf(shares))
				.divide(BigInteger.valueOf(totalShares)).longValueExact();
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
