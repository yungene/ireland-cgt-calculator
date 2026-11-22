package com.github.yungene.taxcalc;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;

public class TaxReport {
	int year;
	List<SellReport> sales;
	private final List<BuybackRestriction> buybackRestrictions = new ArrayList<>();

	private long totalGains;
	private long totalLosses;
	private long netGains;
	private long totalSales;
	private boolean gainsCalculated;

	public TaxReport(int year) {
		this.year = year;
		this.sales = new ArrayList<>();
	}

	public TaxReport(int year, List<SellReport> sales) {
		this.year = year;
		this.sales = sales;
		this.calculateGains();
	}

	public long getTaxableNetGains() {
		if (!gainsCalculated) {
			this.calculateGains();
		}
		return this.netGains;
	}

	/** Returns the sum of fee-inclusive sale proceeds in units of EUR 0.0001. */
	public long getTotalSales() {
		if (!gainsCalculated) {
			this.calculateGains();
		}
		return this.totalSales;
	}

	void addBuybackRestriction(Transaction sale, int sharesBoughtBack, long restrictedLoss) {
		buybackRestrictions.add(new BuybackRestriction(sale, sharesBoughtBack, restrictedLoss));
		gainsCalculated = false;
	}

	public void calculateGains() {
		long totalGains = 0;
		long totalLosses = 0;
		BigInteger netGains = BigInteger.ZERO;
		BigInteger totalSales = BigInteger.ZERO;
		for (var sellReport : this.sales) {
			netGains = netGains.add(BigInteger.valueOf(sellReport.getNetGains()));
			totalSales = totalSales.add(BigInteger.valueOf(sellReport.getProceeds()));
		}
		// Add back the restricted loss to remove it from the signed total. A €30 loss with a €15
		// buyback restriction contributes -€30 + €15 = -€15 to the annual taxable total.
		for (BuybackRestriction restriction : buybackRestrictions) {
			netGains = netGains.add(BigInteger.valueOf(restriction.restrictedLoss));
		}

		long annualNetGains = netGains.longValueExact();
		long annualSales = totalSales.longValueExact();
		this.totalGains = totalGains;
		this.totalLosses = totalLosses;
		this.netGains = annualNetGains;
		this.totalSales = annualSales;
		this.gainsCalculated = true;
	}

	public String prettyPrint() {
		StringBuilder sb = new StringBuilder("");
		long taxableGains = this.getTaxableNetGains();
		sb.append(String.format("TaxReport for year %d. Total sales: %s. Total taxable gains are %s. Sales for the year were:\n",
				this.year, Transaction.milToString(this.totalSales), Transaction.milToString(taxableGains)));
		// TODO: Display each original sale once with its purchase-lot matches underneath.
		for (var sp : sales) {
			sb.append("\t");
			sb.append(sp);
			sb.append("\n");
		}
		for (BuybackRestriction restriction : buybackRestrictions) {
			sb.append('\t').append(restriction).append('\n');
		}
		return sb.toString();
	}

	@Override
	public String toString() {
		return "TaxReport [year=" + year + ", totalGains=" + totalGains + ", totalLosses=" + totalLosses + ", netGains="
				+ BigDecimal.valueOf(netGains, 4).toPlainString() + ", sales=" + sales
				+ ", buybackRestrictions=" + buybackRestrictions + "]";
	}

	private static final class BuybackRestriction {
		final Transaction sale;
		final int sharesBoughtBack;
		// The positive amount of loss excluded from offsets, in 1/10,000-euro units.
		final long restrictedLoss;

		BuybackRestriction(Transaction sale, int sharesBoughtBack, long restrictedLoss) {
			this.sale = sale;
			this.sharesBoughtBack = sharesBoughtBack;
			this.restrictedLoss = restrictedLoss;
		}

		@Override
		public String toString() {
			return String.format("Four-week buyback for %s sale on %s. Shares bought back %d of %d. "
					+ "Restricted loss €%s.", sale.getStock().getIsin(), sale.getDatetime(),
					sharesBoughtBack, sale.getQuantity(), BigDecimal.valueOf(restrictedLoss, 4).toPlainString());
		}
	}
}
