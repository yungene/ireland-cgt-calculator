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

	/** Matches a sale to earlier purchases for cost basis, then checks later purchases for loss restrictions. */
	private void recordSale(Transaction sale, StockState state, TaxReport report) {
		List<SellReport> matchedLots = new ArrayList<>();
		BigInteger netGain = BigInteger.ZERO;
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
			SellReport portion = salePortion(sale, matched, recentBuy, false);
			matchedLots.add(portion);
			netGain = netGain.add(BigInteger.valueOf(portion.getNetGains()));
			quantity -= matchedQuantity;
		}
		// A sale with no overall loss leaves its potential buybacks available for other sales.
		if (netGain.signum() >= 0) {
			report.sales.addAll(matchedLots);
			return;
		}

		// Use the start of day 29 as the exclusive deadline so all of day 28 counts.
		LocalDateTime deadline = sale.getDatetime().truncatedTo(ChronoUnit.DAYS).plusDays(FOUR_WEEK_RULE_DAYS + 1);
		// Allocate eligible buybacks to loss-making portions in the order we matched the original lots.
		for (SellReport lot : matchedLots) {
			Transaction matched = lot.getBuyTransaction();
			if (lot.getNetGains() >= 0) {
				report.sales.add(lot);
				continue;
			}
			boolean recentBuy = lot.sellWithinFourWeeksAfterBuy;
			while (matched.getQuantity() > 0) {
				int reacquired = state.reserveReacquisition(sale, matched.getQuantity(), deadline);
				if (reacquired == 0) {
					// The remaining shares keep any restriction from a purchase before the sale.
					report.sales.add(matched == lot.getBuyTransaction() ? lot : salePortion(sale, matched, recentBuy, false));
					break;
				}
				// Split the original cost-basis lot at the covered quantity. The new buy only determines coverage.
				Transaction portion = matched.copyWithNewQuantity(reacquired);
				// Add the portion of loss-making sale that has a matching buyback with reacquired set to true, so we
				// know to not use the loss for offsetting.
				report.sales.add(salePortion(sale, portion, recentBuy, true));
				matched = matched.remainingBuyLot(portion);
			}
		}
	}

	private static SellReport salePortion(Transaction sale, Transaction matched, boolean recentBuy,
			boolean reacquired) {
		SellReport saleReport = new SellReport(sale.getStock(), sale);
		saleReport.buyWithinFourWeeksAfterSell = reacquired;
		saleReport.sellWithinFourWeeksAfterBuy = recentBuy;
		// SellReport counts a loss on a restricted portion as zero in the annual taxable total.
		saleReport.fourWeekRuleApplied = reacquired || recentBuy;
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
