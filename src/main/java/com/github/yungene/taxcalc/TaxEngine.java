package com.github.yungene.taxcalc;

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
	// When true, match fourWeeksBuys oldest-first. Default is LIFO (newest-first).
	final boolean fifoFourWeekRule;
	private final CorporateActionRegistry corporateActions;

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
		this.transactions = new ArrayList<>(transactions);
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

	void calculateTaxFull() {
		if (!reports.isEmpty()) {
			System.out.println("Already processed. Return without reprocess.");
			return;
		}

		// Calculate assetIds. We take the oldest ISIN to be the canonical assert ID.
		Map<String, String> isinToAssetId = getIsinToAssetIdMap();
		List<CorporateAction> actions = corporateActions.getActions();
		actions.sort((a, b) -> a.effectiveDate.compareTo(b.effectiveDate));

		Map<String, StockState> stockStates = new HashMap<>();
		for (var tx : this.transactions) {
			String isin = resolveIsin(isinToAssetId, tx.getStock().getIsin());
			stockStates.putIfAbsent(isin, new StockState(isin));
			if (tx.isBuy()) {
				stockStates.get(isin).futureBuys.addLast(tx);
			}
		}

		Deque<Transaction> txDeque = new LinkedList<>(this.transactions);
		int actionIndex = 0;
		while (!txDeque.isEmpty() || actionIndex < actions.size()) {
			CorporateAction nextAction = actionIndex < actions.size() ? actions.get(actionIndex) : null;
			if (nextAction != null && (txDeque.isEmpty()
					|| !txDeque.getFirst().getDatetime().isBefore(nextAction.effectiveDate.atStartOfDay()))) {
				CorporateAction action = nextAction;
				actionIndex++;
				String assetId = resolveIsin(isinToAssetId, action.oldIsin);
				StockState state = stockStates.computeIfAbsent(assetId, id -> new StockState(id));
				state.applySplit(action);
				System.out.println("Applied registered split: " + action.oldIsin + " -> " + action.newIsin + " (" + action.ratio + ":1) on " + action.effectiveDate);
				continue;
			}
			var tx = txDeque.removeFirst();
			int txYear = tx.getDatetime().getYear();
			this.reports.putIfAbsent(txYear, new TaxReport(txYear));

			var isin = resolveIsin(isinToAssetId, tx.getStock().getIsin());
			var stockState = stockStates.get(isin);
			if (tx.isBuy()) {
				stockState.syncQueues(tx);
			} else {
				// Sell, so we do the matching
				var sellReport = new SellReport(tx.getStock(), tx);

				// first, we re-adjust our buy queues
				stockState.syncQueues(tx);

				int toMatch = tx.getQuantity();
				var futureThreshold = tx.getDatetime().truncatedTo(ChronoUnit.DAYS)
						.plusDays(TaxEngine.FOUR_WEEK_RULE_DAYS + 1);
				if (toMatch > 0 && !stockState.futureBuys.isEmpty()
						&& stockState.futureBuys.getFirst().getDatetime().isBefore(futureThreshold)) {
					sellReport.fourWeekRuleApplied |= true;
					sellReport.buyWithinFourWeeksAfterSell |= true;
					var sbPair = this.matchBuyAndSell(tx, stockState.futureBuys, txDeque, true);
					tx = sbPair[0];
					stockState.futureBuysFourWeeksRule.addLast(sbPair[1]);
				}

				// match sell with buys
				// try within 4 weeks first
				int toSell = tx.getQuantity();
				var fwThreshold = tx.getDatetime().truncatedTo(ChronoUnit.DAYS)
						.minusDays(TaxEngine.FOUR_WEEK_RULE_DAYS);
				if (toSell > 0 && !stockState.fourWeeksBuys.isEmpty()
						&& stockState.fourWeeksBuys.getFirst().getDatetime().isAfter(fwThreshold)) {
					sellReport.fourWeekRuleApplied |= true;
					sellReport.sellWithinFourWeeksAfterBuy |= true;
					var sbPair = this.matchBuyAndSell(tx, stockState.fourWeeksBuys, txDeque, this.fifoFourWeekRule);
					tx = sbPair[0];
					sellReport.setBuyTransaction(sbPair[1]);
				} else if (toSell > 0 && !stockState.oldBuys.isEmpty()) {
					var sbPair = this.matchBuyAndSell(tx, stockState.oldBuys, txDeque, true);
					tx = sbPair[0];
					sellReport.setBuyTransaction(sbPair[1]);
				} else {
					throw new RuntimeException(String
							.format("Was not able to find enough buys to cover the sell. %s, %s", tx, sellReport));
				}
				sellReport.sellTrasaction = tx;
				this.reports.get(txYear).sales.add(sellReport);
			}
		}

		for (var report : this.reports.values()) {
			report.calculateGains();
		}
	}

	private Transaction[] matchBuyAndSell(Transaction sellTx, Deque<Transaction> buyDeque, Deque<Transaction> txDeque,
			boolean fifo) {
		int toSell = sellTx.getQuantity();
		var buyTx = fifo ? buyDeque.removeFirst() : buyDeque.removeLast();
		Transaction matchedBuyTx = buyTx;
		if (buyTx.getQuantity() > toSell) {
			// we need to split the buy tx into 2
			matchedBuyTx = buyTx.copyWithNewQuantity(toSell);
			var remTx = buyTx.copyWithNewQuantity(buyTx.getQuantity() - toSell);
			// Put the leftover lot back on the same end it was taken from.
			if (fifo) {
				buyDeque.addFirst(remTx);
			} else {
				buyDeque.addLast(remTx);
			}
		} else if (buyTx.getQuantity() < toSell) {
			txDeque.addFirst(sellTx.copyWithNewQuantity(toSell - buyTx.getQuantity()));
			sellTx = sellTx.copyWithNewQuantity(buyTx.getQuantity());
		}
		// TODO: make this a class
		return new Transaction[] { sellTx, matchedBuyTx };
	}

	// Calculate assetIds. We take the oldest ISIN to be the canonical assert ID.
	private Map<String, String> getIsinToAssetIdMap() {
		Map<String, String> isinToAssetId = new HashMap<>();
		List<CorporateAction> actions = corporateActions.getActions();
		actions.sort((a, b) -> a.effectiveDate.compareTo(b.effectiveDate));
		for (CorporateAction action : actions) {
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
