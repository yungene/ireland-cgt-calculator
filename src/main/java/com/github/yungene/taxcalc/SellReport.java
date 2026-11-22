package com.github.yungene.taxcalc;

import java.util.List;

/**
 * Reports the portion of a sale matched to one purchase lot.
 * A sale that draws from several lots produces one entry per lot, all referencing the same original sale.
 * Each entry records its matched quantity, allocated proceeds, and acquisition cost.
 */
public class SellReport {
	private final Transaction originalSale;
	private final OpenLot.Match matchedPurchase;
	private final long proceeds;
	private final long basis;
	private final long netGains;

	SellReport(Transaction originalSale, long proceeds, OpenLot.Match matchedPurchase) {
		this.originalSale = originalSale;
		this.matchedPurchase = matchedPurchase;
		this.proceeds = proceeds;
		this.basis = Math.negateExact(matchedPurchase.netAmount);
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

	Transaction getOriginalSale() {
		return originalSale;
	}

	/**
	 * Returns the original purchase with its broker quantity and amount.
	 * See {@link #getMatchedPurchase()} for the portion used in this disposal and its split history.
	 */
	Transaction getSourcePurchase() {
		return matchedPurchase.source;
	}

	OpenLot.Match getMatchedPurchase() {
		return matchedPurchase;
	}

	int getSoldQuantity() {
		return matchedPurchase.quantity;
	}

	@Override
	public String toString() {
		String matchedSale = originalSale.formatAudit(getSoldQuantity(), originalSale.getEuroPrice(),
				originalSale.getEuroTotalPrice(), proceeds, List.of());
		return "SellReport [stock=" + originalSale.getStock() + ", proceeds=" + proceeds + ", basis=" + basis
				+ ", netGains=" + netGains + ", sellTrasaction=" + matchedSale
				+ ", buyTransaction=" + matchedPurchase + ", originalSellTransaction=" + originalSale + "]";
	}
}
