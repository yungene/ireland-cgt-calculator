package com.github.yungene.taxcalc;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class TransactionTest {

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
