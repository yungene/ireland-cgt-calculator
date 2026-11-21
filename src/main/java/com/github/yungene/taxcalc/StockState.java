package com.github.yungene.taxcalc;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedList;
import java.util.List;
import java.util.NavigableSet;
import java.util.TreeSet;

public class StockState {
	String isin;
	
	// oldBuys <-- fourWeeksBuys <-- NOW <-- futureBuys
	Deque<Transaction> futureBuys;
	// Track unclaimed shares in future purchases separately from the full purchase lots.
	private final Deque<Reacquisition> availableReacquisitions = new ArrayDeque<>();
	private final NavigableSet<LocalDate> shareCountChanges = new TreeSet<>();
	Deque<Transaction> fourWeeksBuys;
	Deque<Transaction> oldBuys;

	StockState(String isin) {
		this.isin = isin;
		this.futureBuys = new LinkedList<>();
		this.fourWeeksBuys = new LinkedList<>();
		this.oldBuys = new LinkedList<>();
	}

	void addFutureBuy(Transaction buy) {
		futureBuys.addLast(buy);
		if (buy.getQuantity() > 0) {
			availableReacquisitions.addLast(new Reacquisition(buy));
		}
	}

	void addShareCountChange(LocalDate date) {
		shareCountChanges.add(date);
	}

	/** Claims shares from the earliest eligible future purchase. Returns zero when the window is exhausted. */
	int reserveReacquisition(Transaction sale, int requested, LocalDateTime deadline) {
		Reacquisition next = availableReacquisitions.peekFirst();
		if (next == null || !next.buy.getDatetime().isBefore(deadline)) return 0;

		LocalDate saleDate = sale.getDatetime().toLocalDate();
		LocalDate buyDate = next.buy.getDatetime().toLocalDate();
		// Trades on the effective date use the new share count. Compare quantities only within the same units.
		LocalDate splitDate = shareCountChanges.higher(saleDate);
		if (splitDate != null && !buyDate.isBefore(splitDate)) {
			throw new IllegalArgumentException("Four-week reacquisition across a share-count change is unsupported: "
					+ "loss sale of " + sale.getStock().getIsin() + " on " + saleDate + ", share-count change on "
					+ splitDate + ", and buyback of " + next.buy.getStock().getIsin() + " on " + buyDate);
		}

		int matched = Math.min(requested, next.available);
		// A later loss sale can claim only the shares still available in this purchase.
		next.available -= matched;
		if (next.available == 0) availableReacquisitions.removeFirst();
		return matched;
	}
	
	/**
	 * Re-adjust the queues given the transaction tx. 
	 * @param tx
	 */
	void syncQueues(Transaction tx) {
		while (!this.futureBuys.isEmpty()) {
			var fState = this.futureBuys.getFirst();
			if (fState.getSeqNum() == tx.getSeqNum() || fState.getDatetime().isBefore(tx.getDatetime())) {
				// Move the full lot into inventory and retire any remaining buyback capacity for it.
				this.fourWeeksBuys.addLast(this.futureBuys.removeFirst());
				Reacquisition next = availableReacquisitions.peekFirst();
				if (next != null && next.buy == fState) availableReacquisitions.removeFirst();
				continue;
			}
			break;
		}
		var fwThreshold = tx.getDatetime().truncatedTo(ChronoUnit.DAYS).minusDays(28);
		while (!this.fourWeeksBuys.isEmpty()
				&& this.fourWeeksBuys.getFirst().getDatetime().isBefore(fwThreshold)) {
			this.oldBuys.addLast(this.fourWeeksBuys.removeFirst());
		}
	}

	void applySplit(CorporateAction action) {
		LocalDateTime effectiveTime = action.effectiveDate.atStartOfDay();
		List<Transaction> affectedLots = new ArrayList<>();
		// Each lot keeps its own acquisition date and basis. Two 5-share lots would total 15 shares
		// after a 3-for-2 split, but each lot would hold 7.5, so the split is rejected.
		for (Deque<Transaction> queue : List.of(futureBuys, fourWeeksBuys, oldBuys)) {
			for (Transaction tx : queue) {
				if (tx.getDatetime().isBefore(effectiveTime)) {
					tx.quantityAfterSplit(action);
					affectedLots.add(tx);
				}
			}
		}
		// Adjust lots only after every affected quantity has passed validation.
		for (Transaction lot : affectedLots) {
			lot.applySplit(action);
		}
	}

	private static final class Reacquisition {
		final Transaction buy;
		int available;

		Reacquisition(Transaction buy) {
			this.buy = buy;
			this.available = buy.getQuantity();
		}
	}
}
