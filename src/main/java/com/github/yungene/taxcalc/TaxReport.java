package com.github.yungene.taxcalc;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;

public class TaxReport {
	int year;
	List<SellReport> sales;
	private final List<BuybackRestriction> buybackRestrictions = new ArrayList<>();

	private Long totalGains = null;
	private Long totalLosses = null;
	private Long netGains = null;
	private Long totalSales = null;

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
		if (this.netGains == null) {
			this.calculateGains();
		}
		return this.netGains;
	}

	void addBuybackRestriction(Transaction sale, int sharesBoughtBack, BigInteger restrictedLoss) {
		buybackRestrictions.add(new BuybackRestriction(sale, sharesBoughtBack, restrictedLoss));
		netGains = null;
	}

	public void calculateGains() {
		long totalGains = 0;
		long totalLosses = 0;
		BigInteger netGains = BigInteger.ZERO;
		long totalSales = 0;
		for (var sellReport : this.sales) {
			var gains = sellReport.getTaxableNetGains();
			netGains = netGains.add(BigInteger.valueOf(gains));
			// TODO: move this method to Transaction
			totalSales += sellReport.sellTrasaction.getEuroTotalPrice() * sellReport.sellTrasaction.getQuantity();
		}
		// Add back the restricted loss to remove it from the signed total. A €30 loss with a €15
		// buyback restriction contributes -€30 + €15 = -€15 to the annual taxable total.
		for (BuybackRestriction restriction : buybackRestrictions) {
			netGains = netGains.add(restriction.restrictedLoss);
		}

		this.totalGains = totalGains;
		this.totalLosses = totalLosses;
		this.netGains = netGains.longValueExact();
		this.totalSales = totalSales;
	}

	public String prettyPrint() {
		StringBuilder sb = new StringBuilder("");
		long taxableGains = this.getTaxableNetGains();
		sb.append(String.format("TaxReport for year %d. Total sales: %s. Total taxable gains are %s. Sales for the year were:\n",
				this.year, Transaction.milToString(this.totalSales), Transaction.milToString(taxableGains)));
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
				+ netGains / 10000.0 + ", sales=" + sales + ", buybackRestrictions=" + buybackRestrictions + "]";
	}

	private static final class BuybackRestriction {
		final Transaction sale;
		final int sharesBoughtBack;
		// A nonnegative amount in 1/10,000-euro units. Zero means the earlier-purchase rule already covers the loss.
		final BigInteger restrictedLoss;

		BuybackRestriction(Transaction sale, int sharesBoughtBack, BigInteger restrictedLoss) {
			this.sale = sale;
			this.sharesBoughtBack = sharesBoughtBack;
			this.restrictedLoss = restrictedLoss;
		}

		@Override
		public String toString() {
			return String.format("Four-week buyback for %s sale on %s. Shares bought back %d of %d. "
					+ "Additional restricted loss €%s.", sale.getStock().getIsin(), sale.getDatetime(),
					sharesBoughtBack, sale.getQuantity(), new BigDecimal(restrictedLoss, 4).toPlainString());
		}
	}
}
