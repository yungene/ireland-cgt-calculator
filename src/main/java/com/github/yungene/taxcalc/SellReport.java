package com.github.yungene.taxcalc;

import java.math.BigInteger;

public class SellReport {
	// Report is associated with a single stock type
	Stock stock;
	// Report is associated with a single sell transaction
	Transaction originalSellTransaction;
	// In case of 4 week rule, we can split sell transaction into two, if we sell more than we bought in past 4 weeks.
	Transaction sellTrasaction;

	// Whether we applied four week rule here.
	boolean fourWeekRuleApplied = false;
	boolean buyWithinFourWeeksAfterSell = false;
	boolean sellWithinFourWeeksAfterBuy = false;
	
	// Each share sold has a corresponding buy transaction. This lists all the buy transactions.
	// Note that transactions here can be "partial" when we sell less than what was originally bought in the buy transaction.
	// This means that quantity of buy is adjusted to match the sell.
	// Sum of all quantities bought should be the same as what was sold.
	private Transaction buyTransaction;
	private long netGains = 0;
	
	public SellReport(Stock stock, Transaction originalSellTransaction) {
		this.stock = stock;
		this.originalSellTransaction = originalSellTransaction;
	}
	
	
	public SellReport(Stock stock, Transaction originalSellTransaction, Transaction sellTrasaction,
			Transaction buyTransaction) {
		super();
		this.stock = stock;
		this.originalSellTransaction = originalSellTransaction;
		this.sellTrasaction = sellTrasaction;
		this.buyTransaction = buyTransaction;
	}

	private long calculateNetGains() {
		BigInteger proceeds = BigInteger.valueOf(originalSellTransaction.getEuroTotalPrice())
				.multiply(BigInteger.valueOf(buyTransaction.getQuantity()));
		this.netGains = proceeds.subtract(buyTransaction.getTotalBasis()).longValueExact();
		return this.netGains;
	}

	public long getNetGains() {
		return this.netGains;
	}

	public long getTaxableNetGains() {
		if (this.fourWeekRuleApplied) {
			return Math.max(this.netGains, 0);
		}
		return this.netGains;
	}

	public void setBuyTransaction(Transaction buyTx) {
		this.buyTransaction = buyTx;
		this.calculateNetGains();
	}

	Transaction getBuyTransaction() {
		return buyTransaction;
	}

	@Override
	public String toString() {
		return "SellReport [stock=" + stock + ", netTaxableGains=" + this.getTaxableNetGains()  + ", netGains=" + netGains + ", sellTrasaction=" + sellTrasaction + ", buyTransaction=" + buyTransaction
				+ ", originalSellTransaction=" + originalSellTransaction
				+ ", fourWeekRuleApplied=" + fourWeekRuleApplied + ", buyWithinFourWeeksAfterSell="
				+ buyWithinFourWeeksAfterSell + ", sellWithinFourWeeksAfterBuy=" + sellWithinFourWeeksAfterBuy + "]";
	}
	
	
}
