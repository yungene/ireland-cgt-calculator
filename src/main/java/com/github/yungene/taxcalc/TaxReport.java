package com.github.yungene.taxcalc;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Formatter;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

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

	public String oldPrettyPrint() {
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

	public String prettyPrint() {
		try (Formatter out = new Formatter(Locale.ROOT)) {
			out.format("Tax report for %d%n  Total sales           EUR %s%n  Total taxable gains   EUR %s%n",
					year, Transaction.milToString(getTotalSales()), Transaction.milToString(getTaxableNetGains()));
			if (sales.isEmpty()) {
				out.format("%nNo sales for this year.%n");
				return out.toString();
			}

			List<SaleGroup> groups = groupSales();
			out.format("%nSales overview%n");
			for (int i = 0; i < groups.size(); i++) {
				appendOverview(out, i + 1, groups.get(i));
			}
			out.format("%nSale details%n");
			for (int i = 0; i < groups.size(); i++) {
				appendDetails(out, i + 1, groups.get(i));
			}
			return out.toString();
		}
	}

	private List<SaleGroup> groupSales() {
		List<SaleGroup> orderedGroups = new ArrayList<>();
		// Each input trade is a separate sale. An order can contain several executed trades.
		Map<Transaction, SaleGroup> groupsBySale = new IdentityHashMap<>();
		for (SellReport match : sales) {
			SaleGroup group = groupsBySale.computeIfAbsent(match.getOriginalSale(), sale -> {
				SaleGroup newGroup = new SaleGroup(sale);
				orderedGroups.add(newGroup);
				return newGroup;
			});
			group.matches.add(match);
		}
		for (BuybackRestriction restriction : buybackRestrictions) {
			groupsBySale.get(restriction.sale).restrictions.add(restriction);
		}
		return orderedGroups;
	}

	private static void appendOverview(Formatter out, int number, SaleGroup group) {
		Transaction sale = group.sale;
		appendSaleHeading(out, number, sale);
		out.format("    Shares sold %d | Matched lots %d%n", sale.getQuantity(), group.matches.size());
		out.format("    Sell price EUR %s per share before fees%n", eur(sale.getEuroPrice()));
		BigInteger gain = BigInteger.ZERO;
		for (SellReport match : group.matches) {
			gain = gain.add(BigInteger.valueOf(match.getNetGains()));
		}
		out.format("    Net proceeds EUR %s | Gain/loss before buybacks EUR %s%n",
				eur(sale.getNetAmountEur()), new BigDecimal(gain, 4).toPlainString());
		out.format("%n    %-20s %10s  %33s%n", "Purchase date", "Shares", "Buy price/share before fees (EUR)");
		for (SellReport disposal : group.matches) {
			OpenLot.Match match = disposal.getMatchedPurchase();
			out.format("    %-20s %10d  %33s%n", displayTime(match.source.getDatetime()), match.quantity,
					eur(match.grossUnitPrice));
		}
	}

	private static void appendDetails(Formatter out, int number, SaleGroup group) {
		appendSaleHeading(out, number, group.sale);
		out.format("    Original sale%n");
		appendTradeAmounts(out, "      ", group.sale);

		for (int i = 0; i < group.matches.size(); i++) {
			SellReport disposal = group.matches.get(i);
			OpenLot.Match match = disposal.getMatchedPurchase();
			Transaction purchase = match.source;
			out.format("%n    Lot %d  %s  %s (%s)%n", i + 1, displayTime(purchase.getDatetime()),
					purchase.getStock().getName(), purchase.getStock().getIsin());
			long netUnitCost = match.netAmount > 0 ? -match.netUnitPrice : match.netUnitPrice;
			out.format("      Matched shares %d | Gross buy EUR %s/share | Net cost EUR %s/share%n",
					match.quantity, eur(match.grossUnitPrice), eur(netUnitCost));
			out.format("      Net proceeds EUR %s | Basis EUR %s | Gain/loss EUR %s%n",
					eur(disposal.getProceeds()), eur(disposal.getBasis()), eur(disposal.getNetGains()));
			out.format("      Original purchase%n");
			appendTradeAmounts(out, "        ", purchase);
			for (StockSplitAdjustment split : match.splitAdjustments) {
				out.format("      Split %s  %s -> %s (%s)%n", split.effectiveDate, split.oldIsin, split.newIsin, split.ratio);
				out.format("        Shares %d -> %d | Basis/share EUR %s -> EUR %s%n",
						split.quantityBefore, split.quantityAfter, eur(split.unitBasisBefore), eur(split.unitBasisAfter));
			}
		}

		for (BuybackRestriction restriction : group.restrictions) {
			out.format("%n    Four-week buyback  %d of %d shares%n      Restricted loss EUR %s%n",
					restriction.sharesBoughtBack, group.sale.getQuantity(), eur(restriction.restrictedLoss));
		}
	}

	private static void appendSaleHeading(Formatter out, int number, Transaction sale) {
		out.format("%n  Sale %d  %s  %s (%s)%n", number, displayTime(sale.getDatetime()),
				sale.getStock().getName(), sale.getStock().getIsin());
	}

	private static void appendTradeAmounts(Formatter out, String indent, Transaction trade) {
		long netUnitPrice = trade.getEuroTotalPrice();
		if ((trade.isBuy() && trade.getNetAmountEur() > 0) || (trade.isSell() && trade.getNetAmountEur() < 0)) {
			netUnitPrice = -netUnitPrice;
		}
		out.format("%sShares %d | Gross EUR %s/share | After fees EUR %s/share%n",
				indent, trade.getQuantity(), eur(trade.getEuroPrice()), eur(netUnitPrice));
		out.format("%sNet amount EUR %s%n", indent, eur(trade.getNetAmountEur()));
		String orderId = trade.getOrderId();
		out.format("%sBroker order %s | CSV sequence %d%n", indent,
				orderId == null || orderId.trim().isEmpty() ? "(none)" : orderId, trade.getSeqNum());
	}

	private static String displayTime(LocalDateTime datetime) {
		return datetime.toString().replace('T', ' ');
	}

	private static String eur(long amount) {
		return BigDecimal.valueOf(amount, 4).toPlainString();
	}

	@Override
	public String toString() {
		return "TaxReport [year=" + year + ", totalGains=" + totalGains + ", totalLosses=" + totalLosses + ", netGains="
				+ BigDecimal.valueOf(netGains, 4).toPlainString() + ", sales=" + sales
				+ ", buybackRestrictions=" + buybackRestrictions + "]";
	}

	private static final class SaleGroup {
		final Transaction sale;
		final List<SellReport> matches = new ArrayList<>();
		final List<BuybackRestriction> restrictions = new ArrayList<>();

		SaleGroup(Transaction sale) {
			this.sale = sale;
		}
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
