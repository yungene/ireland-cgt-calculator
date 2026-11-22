package com.github.yungene.taxcalc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.LocalDateTime;

import org.junit.jupiter.api.Test;

class TransactionTest {

	@Test
	void rejectsTradesWithZeroShares() {
		var date = LocalDateTime.of(2024, 1, 1, 12, 0);
		var stock = new Stock("Example", "ISIN");

		assertThrows(IllegalArgumentException.class,
				() -> new Transaction(true, date, stock, 0, 10_000, 10_000, "buy", 0));
		assertThrows(IllegalArgumentException.class,
				() -> new Transaction(false, date, stock, 0, 10_000, 10_000, 0, "sale", 1));
	}

	@Test
	void rejectsCopiesWithZeroShares() {
		var buy = new Transaction(true, LocalDateTime.of(2024, 1, 1, 12, 0),
				new Stock("Example", "ISIN"), 1, 10_000, 10_000, "buy", 0);

		assertThrows(IllegalArgumentException.class, () -> buy.copyWithNewQuantity(0));
		assertThrows(IllegalArgumentException.class, () -> buy.copyWithAllocatedNetAmount(0, 0));
	}

	@Test
	void formatsWholeEurosAndSignedCents() {
		assertEquals("0.00", Transaction.milToString(0));
		assertEquals("10.00", Transaction.milToString(100_000));
		assertEquals("10.05", Transaction.milToString(100_500));
		assertEquals("-0.05", Transaction.milToString(-500));
		assertEquals("-10.05", Transaction.milToString(-100_500));
	}

	@Test
	void roundsSubCentAmountsToTheNearestCent() {
		assertEquals("0.00", Transaction.milToString(49));
		assertEquals("0.00", Transaction.milToString(-49));
		assertEquals("0.01", Transaction.milToString(50));
		assertEquals("-0.01", Transaction.milToString(-50));
		assertEquals("10.00", Transaction.milToString(99_950));
	}

	@Test
	void preservesCentsAcrossTheFullStoredRange() {
		assertEquals("922337203685477.58", Transaction.milToString(Long.MAX_VALUE));
		assertEquals("-922337203685477.58", Transaction.milToString(Long.MIN_VALUE));
	}
}
