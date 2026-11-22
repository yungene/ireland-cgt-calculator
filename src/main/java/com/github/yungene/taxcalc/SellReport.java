package com.github.yungene.taxcalc;

public class SellReport {
	final Stock stock;
	final Transaction originalSellTransaction;
	// The portions of the sale and the purchase lot matched to one another.
	final Transaction sellTrasaction;
	private final Transaction buyTransaction;
	private final long proceeds;
	private final long basis;
	private final long netGains;

	public SellReport(Stock stock, Transaction originalSellTransaction, Transaction sellTransaction,
			Transaction buyTransaction) {
		this.stock = stock;
		this.originalSellTransaction = originalSellTransaction;
		this.sellTrasaction = sellTransaction;
		this.buyTransaction = buyTransaction;
		this.proceeds = sellTransaction.getNetAmountEur();
		this.basis = buyTransaction.getTotalBasis();
		this.netGains = Math.subtractExact(proceeds, basis);
	}

	/** Returns the signed, fee-inclusive proceeds in units of EUR 0.0001. */
	public long getProceeds() {
		return proceeds;
	}

	/**
	 * Returns the acquisition cost allocated to the shares sold, including purchase fees,
	 * in units of EUR 0.0001. Subtract this amount from net sale proceeds to calculate the gain or loss.
	 */
	public long getBasis() {
		return basis;
	}

	public long getNetGains() {
		return netGains;
	}

	Transaction getBuyTransaction() {
		return buyTransaction;
	}

	@Override
	public String toString() {
		return "SellReport [stock=" + stock + ", proceeds=" + proceeds + ", basis=" + basis
				+ ", netGains=" + netGains + ", sellTrasaction=" + sellTrasaction
				+ ", buyTransaction=" + buyTransaction + ", originalSellTransaction=" + originalSellTransaction + "]";
	}
}
