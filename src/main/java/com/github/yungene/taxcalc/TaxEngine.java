package com.github.yungene.taxcalc;

import java.math.BigInteger;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;

public class TaxEngine {
	public final static double TAX_EXEMPTION = 1270;
	public final static int FOUR_WEEK_RULE_DAYS = 28;

	List<Transaction> transactions;
	Map<Integer, TaxReport> reports;
	// For cost basis, use FIFO for recent purchases when true. Otherwise use LIFO for those lots.
	final boolean fifoFourWeekRule;
	private final CorporateActionRegistry corporateActions;
	private RuntimeException calculationFailure;

	// TODO: consolidate ctors
	public TaxEngine(List<Transaction> transactions) {
		this(transactions, CorporateActionRegistry.empty(), false);
	}

	public TaxEngine(List<Transaction> transactions, boolean fifoFourWeekRule) {
		this(transactions, CorporateActionRegistry.empty(), fifoFourWeekRule);
	}

	public TaxEngine(List<Transaction> transactions, CorporateActionRegistry corporateActions) {
		this(transactions, corporateActions, false);
	}

	public TaxEngine(List<Transaction> transactions, CorporateActionRegistry corporateActions, boolean fifoFourWeekRule) {
		// Each calculation owns the lots it adjusts for splits.
		this.transactions = new ArrayList<>(transactions.size());
		for (Transaction transaction : transactions) {
			this.transactions.add(transaction.copyWithNewQuantity(transaction.getQuantity()));
		}
		this.corporateActions = corporateActions;
		this.fifoFourWeekRule = fifoFourWeekRule;
		// Sort by datetime, or inverse seqNum for tie-breaker.
		this.transactions.sort((o1, o2) -> {
			int comp = o1.getDatetime().compareTo(o2.getDatetime());
			if (comp == 0) {
				return o2.getSeqNum() - o1.getSeqNum();
			} else {
				return comp;
			}
		});
		this.reports = new HashMap<>();
	}

	/** Publishes the annual reports after every trade and corporate action has been processed successfully. */
	void calculateTaxFull() {
		if (calculationFailure != null) throw calculationFailure;
		if (!reports.isEmpty()) {
			System.out.println("Already processed. Return without reprocess.");
			return;
		}
		try {
			reports.putAll(calculateReports());
		} catch (RuntimeException e) {
			// Splits may already have adjusted this engine's working lots.
			calculationFailure = e;
			throw e;
		}
	}

	private Map<Integer, TaxReport> calculateReports() {
		Map<Integer, TaxReport> pendingReports = new HashMap<>();
		List<CorporateAction> actions = corporateActions.getActions();
		actions.sort((a, b) -> a.effectiveDate.compareTo(b.effectiveDate));
		Map<String, String> isinToAssetId = getIsinToAssetIdMap(actions);

		// Load purchases up front so a loss sale can look ahead for buybacks of the same asset.
		Map<String, StockState> stockStates = new HashMap<>();
		for (var tx : this.transactions) {
			String isin = resolveIsin(isinToAssetId, tx.getStock().getIsin());
			StockState state = stockStates.computeIfAbsent(isin, StockState::new);
			if (tx.isBuy()) {
				state.addFutureBuy(tx);
			}
		}

		// The buyback check uses these dates to detect a change in share units between trades.
		for (CorporateAction action : actions) {
			if (!action.ratio.numerator.equals(action.ratio.denominator)) {
				String assetId = resolveIsin(isinToAssetId, action.oldIsin);
				stockStates.computeIfAbsent(assetId, StockState::new).addShareCountChange(action.effectiveDate);
			}
		}

		Deque<Transaction> txDeque = new LinkedList<>(this.transactions);
		int actionIndex = 0;
		while (!txDeque.isEmpty() || actionIndex < actions.size()) {
			CorporateAction nextAction = actionIndex < actions.size() ? actions.get(actionIndex) : null;
			// A split takes effect at midnight, so trades on that date already use the new share count.
			if (nextAction != null && (txDeque.isEmpty()
					|| !txDeque.getFirst().getDatetime().isBefore(nextAction.effectiveDate.atStartOfDay()))) {
				CorporateAction action = nextAction;
				actionIndex++;
				String assetId = resolveIsin(isinToAssetId, action.oldIsin);
				StockState state = stockStates.computeIfAbsent(assetId, id -> new StockState(id));
				state.applySplit(action);
				System.out.println("Applied registered split: " + action.oldIsin + " -> " + action.newIsin
						+ " (" + action.ratio + ") on " + action.effectiveDate);
				continue;
			}
			var tx = txDeque.removeFirst();
			int txYear = tx.getDatetime().getYear();
			TaxReport report = pendingReports.computeIfAbsent(txYear, TaxReport::new);

			var isin = resolveIsin(isinToAssetId, tx.getStock().getIsin());
			var stockState = stockStates.get(isin);
			stockState.syncQueues(tx);
			if (tx.isSell()) {
				recordSale(tx, stockState, report);
			}
		}

		for (var report : pendingReports.values()) {
			report.calculateGains();
		}
		return pendingReports;
	}

	/**
	 * Matches earlier purchase lots to the sale and records each lot's gain or loss.
	 * Then counts later buybacks and records one additional loss restriction for the whole sale.
	 */
	private void recordSale(Transaction sale, StockState state, TaxReport report) {
		// netGain is proceeds minus cost basis and can be negative. earlierRestrictedLoss is nonnegative.
		BigInteger netGain = BigInteger.ZERO;
		BigInteger earlierRestrictedLoss = BigInteger.ZERO;
		int quantity = sale.getQuantity();
		while (quantity > 0) {
			// Use purchases from the preceding four weeks first, then use FIFO for older lots.
			boolean recentBuy = !state.fourWeeksBuys.isEmpty();
			Deque<Transaction> buyLots = recentBuy ? state.fourWeeksBuys : state.oldBuys;
			if (buyLots.isEmpty()) {
				throw new IllegalStateException("Was not able to find enough buys to cover the sell. " + sale);
			}
			boolean fifo = !recentBuy || fifoFourWeekRule;
			Transaction buy = fifo ? buyLots.getFirst() : buyLots.getLast();
			int matchedQuantity = Math.min(quantity, buy.getQuantity());
			Transaction matched = takeBuy(buyLots, matchedQuantity, fifo);
			if (matchedQuantity == 0) continue;
			SellReport portion = salePortion(sale, matched, recentBuy);
			report.sales.add(portion);
			BigInteger lotGain = BigInteger.valueOf(portion.getNetGains());
			netGain = netGain.add(lotGain);
			// A recent lot with a €10 loss contributes €0 for tax. The difference is €0 - (-€10) = €10 restricted.
			BigInteger lotRestrictedLoss = BigInteger.valueOf(portion.getTaxableNetGains()).subtract(lotGain);
			earlierRestrictedLoss = earlierRestrictedLoss.add(lotRestrictedLoss);
			quantity -= matchedQuantity;
		}
		// A sale with no overall loss leaves its potential buybacks available for other sales.
		if (netGain.signum() >= 0) return;

		// Use the start of day 29 as the exclusive deadline so all of day 28 counts.
		LocalDateTime deadline = sale.getDatetime().truncatedTo(ChronoUnit.DAYS).plusDays(FOUR_WEEK_RULE_DAYS + 1);
		// Reserve up to the number of shares sold. StockState keeps unused buyback shares for later sales.
		int sharesBoughtBack = 0;
		while (sharesBoughtBack < sale.getQuantity()) {
			int matched = state.reserveReacquisition(sale, sale.getQuantity() - sharesBoughtBack, deadline);
			if (matched == 0) break;
			sharesBoughtBack += matched;
		}
		if (sharesBoughtBack == 0) return;

		// At this point netGain is negative. Negate it to calculate restrictions as positive amounts.
		BigInteger saleLoss = netGain.negate();
		// A €30 loss with €10 already restricted leaves €20 allowable. If earlier restrictions cover
		// the entire net loss, the floor at zero means there is no further loss to restrict.
		// Cap at 0 to handle the case where some lots make profit while other make loss, resulting in saleLoss < restricted
		BigInteger remainingAllowableLoss = saleLoss.subtract(earlierRestrictedLoss).max(BigInteger.ZERO);
		boolean partialBuyback = sharesBoughtBack < sale.getQuantity();
		// A partial buyback can overlap an earlier restriction. Stop when only part of the loss is still allowable.
		if (partialBuyback && earlierRestrictedLoss.signum() > 0 && remainingAllowableLoss.signum() > 0) {
			throw new IllegalArgumentException("Partial four-week buyback overlaps a loss already partly restricted "
					+ "by an earlier purchase for " + sale.getStock().getIsin() + " on " + sale.getDatetime());
		}

		// Apply the buyback fraction to the whole sale loss. Adding sharesSold - 1 before integer division
		// rounds the restriction up to the next 1/10,000 euro when there is a remainder.
		BigInteger sharesSold = BigInteger.valueOf(sale.getQuantity());
		BigInteger buybackRestrictedLoss = saleLoss.multiply(BigInteger.valueOf(sharesBoughtBack))
				.add(sharesSold.subtract(BigInteger.ONE)).divide(sharesSold);
		// A full buyback of the €30 loss above can add back only €20. The lot rows already excluded €10.
		report.addBuybackRestriction(sale, sharesBoughtBack, buybackRestrictedLoss.min(remainingAllowableLoss));
	}

	private static SellReport salePortion(Transaction sale, Transaction matched, boolean recentBuy) {
		SellReport saleReport = new SellReport(sale.getStock(), sale);
		saleReport.sellWithinFourWeeksAfterBuy = recentBuy;
		saleReport.fourWeekRuleApplied = recentBuy;
		int quantity = matched.getQuantity();
		saleReport.sellTrasaction = quantity == sale.getQuantity() ? sale : sale.copyWithNewQuantity(quantity);
		saleReport.setBuyTransaction(matched);
		return saleReport;
	}

	/** Takes the matched shares and returns any unsold shares to the same end of the queue. */
	private static Transaction takeBuy(Deque<Transaction> buyLots, int quantity, boolean fifo) {
		Transaction buy = fifo ? buyLots.removeFirst() : buyLots.removeLast();
		if (quantity < buy.getQuantity()) {
			Transaction matched = buy.copyWithNewQuantity(quantity);
			Transaction remainder = buy.remainingBuyLot(matched);
			if (fifo) {
				buyLots.addFirst(remainder);
			} else {
				buyLots.addLast(remainder);
			}
			return matched;
		}
		return buy;
	}

	// The oldest ISIN in each migration chain identifies the asset.
	private static Map<String, String> getIsinToAssetIdMap(List<CorporateAction> actions) {
		Map<String, String> isinToAssetId = new HashMap<>();
		for (CorporateAction action : actions) {
			if (!action.changesIsin()) continue;
			String canonical = resolveIsin(isinToAssetId, action.oldIsin);
			String priorNewCanonical = resolveIsin(isinToAssetId, action.newIsin);
			if (!priorNewCanonical.equals(action.newIsin) && !priorNewCanonical.equals(canonical)) {
				throw new IllegalArgumentException("Corporate action maps " + action.newIsin
						+ " to a different existing asset; split/ISIN migration actions must be one-to-one");
			}
			isinToAssetId.put(action.oldIsin, canonical);
			isinToAssetId.put(action.newIsin, canonical);
		}
		return isinToAssetId;
	}


	private static String resolveIsin(Map<String, String> aliases, String isin) {
		String id = aliases.get(isin);
		return id == null ? isin : id;
	}
}
