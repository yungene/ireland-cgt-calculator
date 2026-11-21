package com.github.yungene.taxcalc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertIterableEquals;

import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;

public class StockStateTest {

	@Test
	public void testSyncQueues() {
		String isin = "ISIN";
		String stockName = "Stock Name";
		Stock stock = new Stock(stockName, isin);
		StockState ss = new StockState(isin);
		var currTime = LocalDateTime.of(2022, 8, 8, 12, 0);
		var tx = new Transaction(true, currTime, stock, 20, 1000, 1000, "23", 23);
		
		var txOld = new Transaction(true, currTime.minusDays(50), stock, 10, 0, 0, "100", 100);
		// on the edge of 28 days window, but still within 28 days inclusive.
		var txRecent = new Transaction(true, currTime.minusDays(28), stock, 12, 0, 0, "26", 26);
	
		var txFuture = new Transaction(true, currTime.plusDays(1), stock, 3, 0, 0, "22", 22);
		var txFuture2 = new Transaction(true, currTime.plusDays(3), stock, 3, 0, 0, "21", 21);
		ss.oldBuys.add(txOld);
		ss.fourWeeksBuys.add(txRecent);
		for (Transaction buy : List.of(tx, txFuture, txFuture2)) ss.addFutureBuy(buy);
		
		ss.syncQueues(tx);
		assertIterableEquals(List.of(txOld), ss.oldBuys);
		assertIterableEquals(List.of(txRecent, tx), ss.fourWeeksBuys);
		assertIterableEquals(List.of(txFuture, txFuture2), ss.futureBuys);
		
		ss.syncQueues(txFuture);
		assertIterableEquals(List.of(txOld, txRecent), ss.oldBuys);
		assertIterableEquals(List.of(tx, txFuture), ss.fourWeeksBuys);
		assertIterableEquals(List.of(txFuture2), ss.futureBuys);
		
		var txSellFuture = new Transaction(false, txFuture2.getDatetime().plusDays(30), stock, 2, 0, 0, "4", 4);
		ss.syncQueues(txSellFuture);
		assertIterableEquals(List.of(txOld, txRecent, tx, txFuture, txFuture2), ss.oldBuys);
		assertIterableEquals(List.of(), ss.fourWeeksBuys);
		assertIterableEquals(List.of(), ss.futureBuys);
	}
	
	@Test
	public void testSyncQueuesMovesReservedPurchaseAsOneLot() {
		String isin = "ISIN";
		String stockName = "Stock Name";
		Stock stock = new Stock(stockName, isin);
		StockState ss = new StockState(isin);
		var tx = new Transaction(true, LocalDateTime.of(2022, 8, 8, 12, 0), stock, 20, 1000, 1000, "5", 5);
		
		var tx2 = new Transaction(true, tx.getDatetime().minusDays(3), stock, 20, 1000, 1000, "6", 6);
		
		var reservedBuy = new Transaction(true, tx.getDatetime().plusDays(26), stock, 3, 0, 0, "2", 2);
		// One order can execute in multiple trades with the same timestamp.
		var laterBuy = new Transaction(true, reservedBuy.getDatetime(), stock, 2, 0, 0, "2", 1);
		
		for (Transaction buy : List.of(tx2, tx, reservedBuy, laterBuy)) ss.addFutureBuy(buy);
		var deadline = reservedBuy.getDatetime().plusDays(1);
		assertEquals(20, ss.reserveReacquisition(tx, 20, deadline));
		
		ss.syncQueues(tx);
		assertIterableEquals(List.of(), ss.oldBuys);
		assertIterableEquals(List.of(tx2, tx), ss.fourWeeksBuys);
		assertIterableEquals(List.of(reservedBuy, laterBuy), ss.futureBuys);
		assertEquals(1, ss.reserveReacquisition(tx, 1, deadline));
		
		ss.syncQueues(reservedBuy);
		assertIterableEquals(List.of(tx2), ss.oldBuys);
		assertIterableEquals(List.of(tx, reservedBuy), ss.fourWeeksBuys);
		assertIterableEquals(List.of(laterBuy), ss.futureBuys);
		assertEquals(2, ss.reserveReacquisition(tx, 3, deadline));
		
		ss.syncQueues(laterBuy);
		assertIterableEquals(List.of(tx2), ss.oldBuys);
		assertIterableEquals(List.of(tx, reservedBuy, laterBuy), ss.fourWeeksBuys);
		assertIterableEquals(List.of(), ss.futureBuys);
		assertEquals(0, ss.reserveReacquisition(tx, 1, deadline));
	}

}
