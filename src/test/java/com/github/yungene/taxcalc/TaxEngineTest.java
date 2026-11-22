package com.github.yungene.taxcalc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;

public class TaxEngineTest {

	@Test
	void allocatesAmountsWhenTheIntermediateProductExceedsLongRange() {
		Stock stock = new Stock("Example", "ISIN");
		long unit = 1_000_000_000_000_000_000L;
		var firstBuy = new Transaction(true, LocalDateTime.of(2024, 1, 1, 12, 0), stock, 2,
				unit, unit, "buy1", 3);
		var secondBuy = new Transaction(true, LocalDateTime.of(2024, 1, 2, 12, 0), stock, 3,
				2 * unit, 2 * unit, -(6 * unit + 1), "buy2", 2);
		var sale = new Transaction(false, LocalDateTime.of(2024, 3, 1, 12, 0), stock, 4,
				3 * unit / 2, 3 * unit / 2, 6 * unit + 1, "sale", 1);
		var finalSale = new Transaction(false, LocalDateTime.of(2024, 3, 2, 12, 0), stock, 1,
				2 * unit + 1, 2 * unit + 1, "final-sale", 0);
		TaxEngine engine = new TaxEngine(List.of(firstBuy, secondBuy, sale, finalSale));

		engine.calculateTaxFull();

		TaxReport report = engine.reports.get(2024);
		// Allocating two shares multiplies both original totals by two before division.
		assertEquals(3 * unit, report.sales.get(0).getProceeds());
		assertEquals(3 * unit + 1, report.sales.get(1).getProceeds());
		assertEquals(4 * unit, report.sales.get(1).getBasis());
		assertEquals(2 * unit + 1, report.sales.get(2).getBasis());
		assertEquals(8 * unit + 2, report.getTotalSales());
		assertEquals(1, report.getTaxableNetGains());
	}

	@Test
	void annualSubtotalsCanExceedLongRangeBeforeOffsettingAmounts() {
		Stock stock = new Stock("Example", "ISIN");
		var buy = new Transaction(true, LocalDateTime.of(2024, 1, 1, 12, 0), stock, 3, 0, 0, "buy", 3);
		var firstSale = new Transaction(false, LocalDateTime.of(2024, 3, 1, 12, 0), stock, 1,
				Long.MAX_VALUE, Long.MAX_VALUE, "sale1", 2);
		var secondSale = new Transaction(false, LocalDateTime.of(2024, 3, 2, 12, 0), stock, 1, 1, 1, "sale2", 1);
		var finalSale = new Transaction(false, LocalDateTime.of(2024, 3, 3, 12, 0), stock, 1, 1, 1, -1, "sale3", 0);
		TaxEngine engine = new TaxEngine(List.of(buy, firstSale, secondSale, finalSale));

		engine.calculateTaxFull();

		TaxReport report = engine.reports.get(2024);
		assertEquals(Long.MAX_VALUE, report.getTotalSales());
		assertEquals(Long.MAX_VALUE, report.getTaxableNetGains());
	}

	@Test
	void rejectsAnnualProceedsOutsideLongRangeEvenWhenGainsFit() {
		Stock stock = new Stock("Example", "ISIN");
		var buy = new Transaction(true, LocalDateTime.of(2024, 1, 1, 12, 0), stock, 1,
				Long.MAX_VALUE, Long.MAX_VALUE, "buy", 3);
		var secondBuy = new Transaction(true, LocalDateTime.of(2024, 1, 2, 12, 0), stock, 1, 1, 1, "buy2", 2);
		var sale = new Transaction(false, LocalDateTime.of(2024, 3, 1, 12, 0), stock, 1,
				Long.MAX_VALUE, Long.MAX_VALUE, "sale", 1);
		var secondSale = new Transaction(false, LocalDateTime.of(2024, 3, 2, 12, 0), stock, 1, 1, 1, "sale2", 0);
		TaxEngine engine = new TaxEngine(List.of(buy, secondBuy, sale, secondSale));

		assertThrows(ArithmeticException.class, engine::calculateTaxFull);
		assertTrue(engine.reports.isEmpty());
	}

	@Test
	void summaryRoundsAfterAddingSubCentLosses() {
		Stock stock = new Stock("StockA", "IsinA");
		var buy1 = new Transaction(true, LocalDateTime.of(2021, 2, 12, 12, 0), stock, 1,
				50_499, 50_499, "b1", 2);
		var buy2 = new Transaction(true, LocalDateTime.of(2021, 2, 13, 12, 0), stock, 1,
				50_499, 50_499, "b2", 1);
		var sell = new Transaction(false, LocalDateTime.of(2021, 5, 1, 12, 0), stock, 2,
				50_250, 50_250, "s1", 0);
		TaxEngine engine = new TaxEngine(List.of(sell, buy2, buy1));

		engine.calculateTaxFull();

		TaxReport report = engine.reports.get(2021);
		// Each lot loses EUR 0.0249. The combined loss is EUR 0.0498.
		assertEquals(-498, report.getTaxableNetGains());
		String output = report.prettyPrint();
		assertTrue(output.contains("Total sales           EUR 10.05"));
		assertTrue(output.contains("Total taxable gains   EUR -0.05"));
	}

	@Test
	public void testTaxEngineSimpleSellProfitAfterBuy() {
		Stock stockA = new Stock("StockA", "IsinA");
		Stock stockB = new Stock("StockB", "IsinB");

		var txBuyA1 = new Transaction(true, LocalDateTime.of(2021, 2, 12, 12, 0), stockA, 10,
				Transaction.euroToMil(30, 5), Transaction.euroToMil(32, 55), "ab1", 4);
		var txBuyB1 = new Transaction(true, LocalDateTime.of(2021, 2, 12, 12, 1), stockB, 10,
				Transaction.euroToMil(100, 0), Transaction.euroToMil(100, 0), "bb1", 3);
		var txSellA1 = new Transaction(false, LocalDateTime.of(2021, 5, 1, 11, 12), stockA, 10,
				Transaction.euroToMil(40, 5), Transaction.euroToMil(38, 55), "as1", 2);
		var txBuyB2 = new Transaction(true, LocalDateTime.of(2022, 3, 28, 16, 55), stockB, 5,
				Transaction.euroToMil(200, 0), Transaction.euroToMil(205, 0), "bb2", 1);
		var txSellB1 = new Transaction(false, LocalDateTime.of(2023, 11, 30, 9, 59), stockB, 15,
				Transaction.euroToMil(300, 0), Transaction.euroToMil(295, 0), "bs2", 0);

		List<Transaction> txs = List.of(txSellB1, txBuyB2, txSellA1, txBuyB1, txBuyA1);

		TaxEngine te = new TaxEngine(txs);

		te.calculateTaxFull();
		assertEquals(3, te.reports.size());
		var actualTR2021 = te.reports.get(2021);
		assertEquals(10 * (txSellA1.getEuroTotalPrice() - txBuyA1.getEuroTotalPrice()),
				actualTR2021.getTaxableNetGains());
		assertEquals(10 * (38_55_00 - 32_55_00), actualTR2021.getTaxableNetGains());

		var actualTR2023 = te.reports.get(2023);
		assertEquals(
				10 * (txSellB1.getEuroTotalPrice() - txBuyB1.getEuroTotalPrice())
						+ 5 * (txSellB1.getEuroTotalPrice() - txBuyB2.getEuroTotalPrice()),
				actualTR2023.getTaxableNetGains());
	}

	@Test
	public void TestOffsetingLossesAgainstGains() {
		Stock stockA = new Stock("StockA", "IsinA");
		Stock stockB = new Stock("StockB", "IsinB");

		var txBuyA1 = new Transaction(true, LocalDateTime.of(2021, 2, 12, 12, 0), stockA, 50,
				Transaction.euroToMil(10, 0), Transaction.euroToMil(10, 0), "ab1", 6);
		var txBuyA2 = new Transaction(true, LocalDateTime.of(2021, 3, 12, 12, 0), stockA, 50,
				Transaction.euroToMil(10, 0), Transaction.euroToMil(10, 0), "ab2", 5);
		var txBuyB1 = new Transaction(true, LocalDateTime.of(2021, 4, 12, 12, 1), stockB, 1000,
				Transaction.euroToMil(2, 0), Transaction.euroToMil(2, 0), "bb1", 4);
		// We make a gain on this sale.
		var txSellA1 = new Transaction(false, LocalDateTime.of(2021, 5, 1, 11, 12), stockA, 50,
				Transaction.euroToMil(20, 0), Transaction.euroToMil(20, 0), "as1", 3);
		// But we make a loss on the next sale
		var txSellA2 = new Transaction(false, LocalDateTime.of(2021, 5, 2, 11, 12), stockA, 50,
				Transaction.euroToMil(8, 0), Transaction.euroToMil(8, 0), "as2", 2);
		// We make loss of 500 on Stock B in 2021, and we can offset this loss again
		// gains on Stock A.
		var txSellB1 = new Transaction(false, LocalDateTime.of(2021, 11, 30, 9, 59), stockB, 500,
				Transaction.euroToMil(1, 0), Transaction.euroToMil(1, 0), "bs2", 1);
		// We make profit on Stock B in 2022, this is not affected by results in 2021.
		// If we want to carry over losses to next year, then we need to do this
		// manually.
		// Tax engine does not do that.
		var txSellB2 = new Transaction(false, LocalDateTime.of(2022, 1, 1, 9, 59), stockB, 500,
				Transaction.euroToMil(3, 0), Transaction.euroToMil(3, 0), "bs3", 0);

		List<Transaction> txs = List.of(txSellB2, txSellB1, txSellA2, txSellA1, txBuyB1, txBuyA2, txBuyA1);

		TaxEngine te = new TaxEngine(txs);

		te.calculateTaxFull();
		assertEquals(2, te.reports.size());
		var actualTR2021 = te.reports.get(2021);
		assertNotNull(actualTR2021);
		assertEquals(50 * Transaction.euroToMil(10, 0) - 50 * Transaction.euroToMil(2, 0)
				- 500 * Transaction.euroToMil(1, 0), actualTR2021.getTaxableNetGains());

		var actualTR2022 = te.reports.get(2022);
		assertEquals(Transaction.euroToMil(500 * 1, 0), actualTR2022.getTaxableNetGains());

	}

	@Test
	public void testRevenueExample1() {
		Stock stock = new Stock("Trio Ltd", "IsinA");
		var txBuy1 = new Transaction(true, LocalDateTime.of(2004, 1, 1, 12, 0), stock, 2000,
				Transaction.euroToMil(1, 0), Transaction.euroToMil(1, 0), "b1", 4);

		var txBuy2 = new Transaction(true, LocalDateTime.of(2006, 1, 1, 12, 0), stock, 4000,
				Transaction.euroToMil(1, 50), Transaction.euroToMil(1, 50), "b2", 3);
		// Change the price from 1.6666(6) to 1.67 for ease of use.
		var txSell1 = new Transaction(false, LocalDateTime.of(2017, 5, 1, 12, 0), stock, 3000,
				Transaction.euroToMil(1, 67), Transaction.euroToMil(1, 67), "s1", 2);
		TaxEngine te = new TaxEngine(List.of(txSell1, txBuy2, txBuy1));
		te.calculateTaxFull();
		assertEquals(3, te.reports.size());

		var actualTR2017 = te.reports.get(2017);
		assertNotNull(actualTR2017);
		assertEquals(
				Transaction.euroToMil(5010, 0) - 2000 * txBuy1.getEuroTotalPrice() - 1000 * txBuy2.getEuroTotalPrice(),
				actualTR2017.getTaxableNetGains());
	}

	// This fixture comes from the historical Jane and Kevin example recorded in Sources.md.
	@Test
	void recentPurchaseLossWithoutBuybackIsAllowable() {
		Stock stock = new Stock("Abcee Ltd", "IsinA");
		var txBuy1 = new Transaction(true, LocalDateTime.of(2017, 4, 1, 12, 0), stock, 3000,
				Transaction.euroToMil(1, 0), Transaction.euroToMil(1, 0), "b1", 5);
		// again use 0.67 as a price instead of 0.66(6). Why do they pick such bad
		// examples?
		var txSell1 = new Transaction(false, LocalDateTime.of(2017, 4, 14, 12, 0), stock, 3000,
				Transaction.euroToMil(0, 67), Transaction.euroToMil(0, 67), "s1", 2);
		TaxEngine te = new TaxEngine(List.of(txSell1, txBuy1));
		te.calculateTaxFull();
		assertEquals(1, te.reports.size());

		var actualTR2017 = te.reports.get(2017);
		assertNotNull(actualTR2017);
		// The April 14 sale is 13 days after the purchase. With no later buyback, the full
		// loss of 3,000 × (€1.00 - €0.67) = €990 is available to offset other gains.
		assertEquals(-Transaction.euroToMil(990, 0), actualTR2017.getTaxableNetGains());
	}

	// This uses the same recent purchase and sale as Jane's fixture, followed by a partial buyback.
	@Test
	void partialBuybackOfRecentPurchaseRestrictsOnlyReacquiredFraction() {
		Stock stockA = new Stock("Abcee Ltd", "IsinA");
		Stock stockB = new Stock("Xyzet Ltd", "IsinB");
		var txBuyA1 = new Transaction(true, LocalDateTime.of(2017, 4, 1, 12, 0), stockA, 3000,
				Transaction.euroToMil(1, 0), Transaction.euroToMil(1, 0), "ba1", 6);
		// Use €0.67 per share here as well, giving the same €990 loss on the April 14 sale.
		var txSellA1 = new Transaction(false, LocalDateTime.of(2017, 4, 14, 12, 0), stockA, 3000,
				Transaction.euroToMil(0, 67), Transaction.euroToMil(0, 67), "sa1", 5);
		// The April 21 buyback is seven days after the sale. Rebuying 2,000 of the 3,000 shares
		// restricts two-thirds of the €990 loss, leaving €330 available to offset other gains.
		//
		// We can technically also use the restricted 660 against the future profits on the repurchased shares
		// but this is somewhat hard to track, so we eat this loss to benefit Revenue for now.
		var txBuyA2 = new Transaction(true, LocalDateTime.of(2017, 4, 21, 12, 0), stockA, 2000,
				Transaction.euroToMil(0, 50), Transaction.euroToMil(0, 50), "ba2", 4);
		// The June sale of the repurchased shares gains 2,000 × (€1.00 - €0.50) = €1,000.
		// The restricted €660 could offset gains on those shares, but the calculator discards it by design.
		var txSellA2 = new Transaction(false, LocalDateTime.of(2017, 6, 14, 12, 0), stockA, 2000,
				Transaction.euroToMil(1, 0), Transaction.euroToMil(1, 0), "sa2", 3);
		// We add another stock B and make €1,000 on its sale. The unrestricted loss on A can offset this gain as well.
		var txBuyB1 = new Transaction(true, LocalDateTime.of(2017, 8, 21, 12, 0), stockB, 1000,
				Transaction.euroToMil(1, 0), Transaction.euroToMil(1, 0), "bb1", 2);
		var txSellB1 = new Transaction(false, LocalDateTime.of(2017, 11, 14, 12, 0), stockB, 1000,
				Transaction.euroToMil(2, 0), Transaction.euroToMil(2, 0), "sb1", 1);
		TaxEngine te = new TaxEngine(List.of(txBuyA1, txSellA1, txBuyA2, txSellA2, txBuyB1, txSellB1));
		te.calculateTaxFull();
		assertEquals(1, te.reports.size());

		var actualTR2017 = te.reports.get(2017);
		assertNotNull(actualTR2017);
		// Taxable net gain is €1,000 from the later A sale + €1,000 from B - €330 of allowable loss.
		assertEquals(Transaction.euroToMil(1670, 0), actualTR2017.getTaxableNetGains());
	}

	/*
	 * The normal rules of identification apply to any excess where the quantity
	 * disposed of exceeds the quantity recently acquired. In the event of a sale of
	 * shares followed by a re-acquisition within four weeks a loss on the sale will
	 * be allowed only against gains derived from the disposal of the shares
	 * re-acquired within four weeks. Where the reacquisition involves a fraction
	 * only of the shares sold the restriction will be confined to a corresponding
	 * fraction of the loss
	 */
	@Test
	public void testWashSale() {
		Stock stockA = new Stock("Stock A", "IsinA");
		Stock stockB = new Stock("Stock B", "IsinB");
		var txBuyA1 = new Transaction(true, LocalDateTime.of(2020, 4, 1, 12, 0), stockA, 3000,
				Transaction.euroToMil(3, 0), Transaction.euroToMil(3, 0), "ba1", 6);
		// Sell for loss after more than 1 year of holding the stock
		var txSellA1 = new Transaction(false, LocalDateTime.of(2021, 4, 14, 12, 0), stockA, 3000,
				Transaction.euroToMil(2, 0), Transaction.euroToMil(2, 0), "sa1", 5);
		// Buy re-acquire part of what was sold within 28 days of sale. This means that
		// four weeks rule applies and we just did a wash sale on the proportion
		// re-acquired. We cannot use the losses for what we re-acquired to offset other
		// gains.
		// It should be safe to forget about the losses that can be offset against
		// re-acquired stocks.
		var txBuyA2 = new Transaction(true, LocalDateTime.of(2021, 4, 21, 12, 0), stockA, 500,
				Transaction.euroToMil(4, 0), Transaction.euroToMil(4, 0), "ba2", 4);
		// Re-acquire in 2 tranches
		var txBuyA3 = new Transaction(true, LocalDateTime.of(2021, 4, 25, 12, 0), stockA, 1500,
				Transaction.euroToMil(3, 0), Transaction.euroToMil(3, 0), "ba3", 3);

		// Buy stock B
		var txBuyB1 = new Transaction(true, LocalDateTime.of(2021, 8, 21, 12, 0), stockB, 2000,
				Transaction.euroToMil(1, 0), Transaction.euroToMil(1, 0), "bb1", 2);
		// Sell stock B for profit after holding it for more than 28 days.
		var txSellB1 = new Transaction(false, LocalDateTime.of(2021, 11, 14, 12, 0), stockB, 2000,
				Transaction.euroToMil(2, 0), Transaction.euroToMil(2, 0), "sb1", 1);
		TaxEngine te = new TaxEngine(List.of(txBuyA1, txSellA1, txBuyA2, txBuyA3, txBuyB1, txSellB1));
		te.calculateTaxFull();
		assertEquals(2, te.reports.size());

		var actualTR2021 = te.reports.get(2021);
		assertNotNull(actualTR2021);
		// We make 2000.00 gain on Stock B. We make 3000.00 loss on Stock A, but due to
		// re-acquiring and four week rule we can only use 1000.00 to offset the gains.
		// So we expect net gains to be 1000.00.
		assertEquals(1000 * Transaction.euroToMil(1, 0), actualTR2021.getTaxableNetGains());
	}

	@Test
	void partialBuybackRestrictsTheSameFractionOfTheWholeSaleLoss() {
		Stock stock = new Stock("Example", "ISIN");
		long tenEuros = Transaction.euroToMil(10, 0);
		long thirtyEuros = Transaction.euroToMil(30, 0);
		long fiveEuros = Transaction.euroToMil(5, 0);
		long threeEuros = Transaction.euroToMil(3, 0);
		var firstBuy = new Transaction(true, LocalDateTime.of(2023, 11, 1, 12, 0), stock, 1,
				tenEuros, tenEuros, "first-buy", 3);
		var secondBuy = new Transaction(true, LocalDateTime.of(2023, 12, 1, 12, 0), stock, 1,
				thirtyEuros, thirtyEuros, "second-buy", 2);
		var sale = new Transaction(false, LocalDateTime.of(2024, 1, 9, 12, 0), stock, 2,
				fiveEuros, fiveEuros, "sale", 1);
		var buyback = new Transaction(true, LocalDateTime.of(2024, 1, 15, 12, 0), stock, 1,
				threeEuros, threeEuros, "buyback", 0);
		var engine = new TaxEngine(List.of(firstBuy, secondBuy, sale, buyback));

		engine.calculateTaxFull();

		TaxReport report = engine.reports.get(2024);
		assertEquals(2, report.sales.size());
		assertEquals(-Transaction.euroToMil(5, 0), report.sales.get(0).getNetGains());
		assertEquals(-Transaction.euroToMil(25, 0), report.sales.get(1).getNetGains());
		// One of two shares was bought back, leaving half of the €30 loss allowable.
		assertEquals(-Transaction.euroToMil(15, 0), report.getTaxableNetGains());
		String output = report.prettyPrint();
		assertTrue(output.contains("Four-week buyback  1 of 2 shares"));
		assertTrue(output.contains("Restricted loss EUR 15.0000"));
	}

	@Test
	void partialBuybackUsesTheNetLossAndRoundsTheRestrictionUp() {
		Stock stock = new Stock("Example", "ISIN");
		var cheaperBuy = new Transaction(true, LocalDateTime.of(2023, 11, 1, 12, 0), stock, 1, 5, 5, "buy-1", 3);
		var dearerBuy = new Transaction(true, LocalDateTime.of(2023, 12, 1, 12, 0), stock, 2, 9, 9, "buy-2", 2);
		var sale = new Transaction(false, LocalDateTime.of(2024, 1, 9, 12, 0), stock, 3, 6, 6, "sale", 1);
		var buyback = new Transaction(true, LocalDateTime.of(2024, 1, 15, 12, 0), stock, 1, 4, 4, "buyback", 0);
		var engine = new TaxEngine(List.of(cheaperBuy, dearerBuy, sale, buyback));

		engine.calculateTaxFull();

		// A gain of 1 and a loss of 6 net to a loss of 5. One third of 5 rounds up to 2 restricted units.
		assertEquals(-3, engine.reports.get(2024).getTaxableNetGains());
	}

	@Test
	void partialBuybackAppliesToTheLossAcrossRecentAndOlderLots() {
		Stock stock = new Stock("Example", "ISIN");
		var oldBuy = new Transaction(true, LocalDateTime.of(2023, 11, 1, 12, 0), stock, 1, 100_000, 100_000, "old-buy", 3);
		var recentBuy = new Transaction(true, LocalDateTime.of(2023, 12, 30, 12, 0), stock, 1,
				150_000, 150_000, "recent-buy", 2);
		var sale = new Transaction(false, LocalDateTime.of(2024, 1, 9, 12, 0), stock, 2, 50_000, 50_000, "sale", 1);
		var buyback = new Transaction(true, LocalDateTime.of(2024, 1, 15, 12, 0), stock, 1, 30_000, 30_000, "buyback", 0);
		var engine = new TaxEngine(List.of(oldBuy, recentBuy, sale, buyback));

		engine.calculateTaxFull();

		TaxReport report = engine.reports.get(2024);
		assertEquals(recentBuy.getOrderId(), report.sales.get(0).getSourcePurchase().getOrderId());
		assertEquals(oldBuy.getOrderId(), report.sales.get(1).getSourcePurchase().getOrderId());
		// The two lots lose €10 and €5. Buying back half the shares leaves half the €15 loss allowable.
		assertEquals(-Transaction.euroToMil(7, 50), report.getTaxableNetGains());
	}

	@Test
	public void testWashSale2() {
		Stock stockA = new Stock("Stock A", "IsinA");
		Stock stockB = new Stock("Stock B", "IsinB");
		var txBuyA1 = new Transaction(true, LocalDateTime.of(2020, 4, 1, 12, 0), stockA, 3000,
				Transaction.euroToMil(3, 0), Transaction.euroToMil(3, 0), "ba1", 6);
		// Sell for loss after more than 1 year of holding the stock
		var txSellA1 = new Transaction(false, LocalDateTime.of(2021, 4, 14, 12, 0), stockA, 3000,
				Transaction.euroToMil(2, 0), Transaction.euroToMil(2, 0), "sa1", 5);
		// Buy re-acquire part of what was sold within 28 days of sale. This means that
		// four weeks rule applies and we just did a wash sale on the proportion
		// re-acquired. We cannot use the losses for what we re-acquired to offset other
		// gains.
		// It should be safe to forget about the losses that can be offset against
		// re-acquired stocks.
		var txBuyA2 = new Transaction(true, LocalDateTime.of(2021, 4, 21, 12, 0), stockA, 2000,
				Transaction.euroToMil(4, 0), Transaction.euroToMil(4, 0), "ba2", 4);
		var txSellA2 = new Transaction(false, LocalDateTime.of(2021, 6, 14, 12, 0), stockA, 2000,
				Transaction.euroToMil(6, 0), Transaction.euroToMil(6, 0), "sa2", 3);

		// Buy stock B
		var txBuyB1 = new Transaction(true, LocalDateTime.of(2021, 8, 21, 12, 0), stockB, 2000,
				Transaction.euroToMil(1, 0), Transaction.euroToMil(1, 0), "bb1", 2);
		// Sell stock B for profit after holding it for more than 28 days.
		var txSellB1 = new Transaction(false, LocalDateTime.of(2021, 11, 14, 12, 0), stockB, 2000,
				Transaction.euroToMil(2, 0), Transaction.euroToMil(2, 0), "sb1", 1);
		TaxEngine te = new TaxEngine(List.of(txBuyA1, txSellA1, txBuyA2, txSellA2, txBuyB1, txSellB1));
		te.calculateTaxFull();
		assertEquals(2, te.reports.size());

		var actualTR2021 = te.reports.get(2021);
		assertNotNull(actualTR2021);
		// We make 2000.00 gain on Stock B. We make 3000.00 loss on Stock A, but due to
		// re-acquiring and four week rule we can only use 1000.00 to offset the gains.
		// We also make 4000.00 on Stock A, but we choose to not use 2000.00 losses to
		// offset. So we expect net gains to be 5000.00.
		assertEquals(5000 * Transaction.euroToMil(1, 0), actualTR2021.getTaxableNetGains());
	}

	@Test
	public void testWashSale3() {
		Stock stockA = new Stock("Stock A", "IsinA");
		Stock stockB = new Stock("Stock B", "IsinB");
		var txBuyA1 = new Transaction(true, LocalDateTime.of(2020, 4, 1, 12, 0), stockA, 3000,
				Transaction.euroToMil(3, 0), Transaction.euroToMil(3, 0), "ba1", 6);
		// Sell for loss after more than 1 year of holding the stock
		var txSellA1 = new Transaction(false, LocalDateTime.of(2021, 4, 14, 12, 0), stockA, 3000,
				Transaction.euroToMil(2, 0), Transaction.euroToMil(2, 0), "sa1", 5);
		// Re-acquire more than sold. This should not change anything.
		var txBuyA2 = new Transaction(true, LocalDateTime.of(2021, 4, 21, 12, 0), stockA, 5000,
				Transaction.euroToMil(4, 0), Transaction.euroToMil(4, 0), "ba2", 4);
		var txSellA2 = new Transaction(false, LocalDateTime.of(2021, 6, 14, 12, 0), stockA, 5000,
				Transaction.euroToMil(6, 0), Transaction.euroToMil(6, 0), "sa2", 3);

		// Buy stock B
		var txBuyB1 = new Transaction(true, LocalDateTime.of(2021, 8, 21, 12, 0), stockB, 2000,
				Transaction.euroToMil(1, 0), Transaction.euroToMil(1, 0), "bb1", 2);
		// Sell stock B for profit after holding it for more than 28 days.
		var txSellB1 = new Transaction(false, LocalDateTime.of(2021, 11, 14, 12, 0), stockB, 2000,
				Transaction.euroToMil(2, 0), Transaction.euroToMil(2, 0), "sb1", 1);
		TaxEngine te = new TaxEngine(List.of(txBuyA1, txSellA1, txBuyA2, txSellA2, txBuyB1, txSellB1));
		te.calculateTaxFull();
		assertEquals(2, te.reports.size());

		var actualTR2021 = te.reports.get(2021);
		assertNotNull(actualTR2021);
		// We make 2000.00 gain on Stock B. We make 3000.00 loss on Stock A, but due to
		// re-acquiring and four week rule we can only use 1000.00 to offset the gains.
		// We also make 10000.00 on Stock A, but we choose to not use 2000.00 losses to
		// offset. So we expect net gains to be 12000.00.
		assertEquals(12000 * Transaction.euroToMil(1, 0), actualTR2021.getTaxableNetGains());
	}

	@Test
	public void testWashSale4() {
		Stock stockA = new Stock("Stock A", "IsinA");
		Stock stockB = new Stock("Stock B", "IsinB");
		var txBuyA1 = new Transaction(true, LocalDateTime.of(2020, 4, 1, 12, 0), stockA, 1000,
				Transaction.euroToMil(3, 0), Transaction.euroToMil(3, 0), "ba1", 10);
		var txBuyA2 = new Transaction(true, LocalDateTime.of(2021, 1, 1, 12, 0), stockA, 1000,
				Transaction.euroToMil(5, 0), Transaction.euroToMil(5, 0), "ba2", 8);
		// Sell for loss holding for >28 days
		var txSellA1 = new Transaction(false, LocalDateTime.of(2021, 4, 1, 12, 0), stockA, 1000,
				Transaction.euroToMil(2, 0), Transaction.euroToMil(2, 0), "sa1", 7);
		var txSellA2 = new Transaction(false, LocalDateTime.of(2021, 4, 2, 12, 0), stockA, 500,
				Transaction.euroToMil(3, 0), Transaction.euroToMil(3, 0), "sa2", 6);
		// Re-acquire
		var txBuyA3 = new Transaction(true, LocalDateTime.of(2021, 4, 21, 12, 0), stockA, 1000,
				Transaction.euroToMil(6, 0), Transaction.euroToMil(6, 0), "ba3", 5);
		// Note that txBuyA4 is >28 days after txSellA1.
		// It is on the 28th day past txSellA2. Note that we interpret 2 weeks as within
		// 28 days after day of sale. Not 100% if this right.
		var txBuyA4 = new Transaction(true, LocalDateTime.of(2021, 4, 30, 12, 0), stockA, 500,
				Transaction.euroToMil(7, 0), Transaction.euroToMil(7, 0), "ba4", 4);

		var txSellA3 = new Transaction(false, LocalDateTime.of(2021, 6, 14, 12, 0), stockA, 1000,
				Transaction.euroToMil(10, 0), Transaction.euroToMil(10, 0), "sa3", 3);

		// Buy stock B
		var txBuyB1 = new Transaction(true, LocalDateTime.of(2021, 8, 21, 12, 0), stockB, 2000,
				Transaction.euroToMil(1, 0), Transaction.euroToMil(1, 0), "bb1", 2);
		// Sell stock B for profit after holding it for more than 28 days.
		var txSellB1 = new Transaction(false, LocalDateTime.of(2021, 11, 14, 12, 0), stockB, 2000,
				Transaction.euroToMil(2, 0), Transaction.euroToMil(2, 0), "sb1", 1);
		TaxEngine te = new TaxEngine(
				List.of(txBuyA1, txBuyA2, txSellA1, txSellA2, txBuyA3, txBuyA4, txSellA3, txBuyB1, txSellB1));
		te.calculateTaxFull();
		assertEquals(2, te.reports.size());

		var actualTR2021 = te.reports.get(2021);
		assertNotNull(actualTR2021);
		// We make 2000.00 gain on Stock B. We make 1000.00+1000.00 loss on Stock A, but
		// due to re-acquiring and four week rule we are not going to use this loss for
		// offsetting. We then make 4500.00 gain on Stock A (5*500+4*500). So we expect
		// net gains to be 6500.00.
		assertEquals(6500 * Transaction.euroToMil(1, 0), actualTR2021.getTaxableNetGains());
	}

	// FIFO matches 1 Mar then 14 Mar. LIFO matches 14 Mar then 1 Mar.
	// Both sales are losses, and each loss counts in full because there is no buyback.
	@Test
	public void testFourWeekSellNoReacquire1() {
		Stock stockA = new Stock("Stock A", "IsinA");
		Stock stockB = new Stock("Stock B", "IsinB");
		// Buy 100 of A in Jan 2020
		var txBuyA1 = new Transaction(true, LocalDateTime.of(2020, 1, 1, 12, 0), stockA, 100,
				Transaction.euroToMil(3, 0), Transaction.euroToMil(3, 0), "ba1", 10);
		// Buy 100 of A on 1 Mar 2021
		var txBuyA2 = new Transaction(true, LocalDateTime.of(2021, 3, 1, 12, 0), stockA, 100,
				Transaction.euroToMil(5, 0), Transaction.euroToMil(5, 0), "ba2", 8);
		// Buy 100 of A on 14 Mar 2021
		var txBuyA3 = new Transaction(true, LocalDateTime.of(2021, 3, 14, 12, 0), stockA, 100,
				Transaction.euroToMil(6, 0), Transaction.euroToMil(6, 0), "ba3", 6);
		// Sell 100 of A on 21 Mar 2021. FIFO matches the 1 Mar lot (loss -300.00);
		// LIFO matches the 14 Mar lot (loss -400.00). 4 week rule applies either way.
		var txSellA1 = new Transaction(false, LocalDateTime.of(2021, 3, 21, 12, 0), stockA, 100,
				Transaction.euroToMil(2, 0), Transaction.euroToMil(2, 0), "sa1", 5);
		// Sell 50 of A on 22 Mar 2021. FIFO matches 50 of the 14 Mar lot (loss -150.00);
		// LIFO matches 50 of the 1 Mar lot (-100.00). 4 week rule applies either way.
		var txSellA2 = new Transaction(false, LocalDateTime.of(2021, 3, 22, 12, 0), stockA, 50,
				Transaction.euroToMil(3, 0), Transaction.euroToMil(3, 0), "sa2", 4);

		// Sell 100 of A on 14 Jun 2021, we use normal FIFO as not buys in the last 4
		// weeks. So we first sell what we bought on 1 Jan 2020. We get a profit of
		// 700.00.
		var txSellA3 = new Transaction(false, LocalDateTime.of(2021, 6, 14, 12, 0), stockA, 100,
				Transaction.euroToMil(10, 0), Transaction.euroToMil(10, 0), "sa3", 3);

		// Buy stock B on 21 Aug 2021.
		var txBuyB1 = new Transaction(true, LocalDateTime.of(2021, 8, 21, 12, 0), stockB, 2000,
				Transaction.euroToMil(1, 0), Transaction.euroToMil(1, 0), "bb1", 2);
		// Sell stock B on 14 Nov 2021 for profit after holding it for more than 28
		// days. We get 2000.00 profit.
		var txSellB1 = new Transaction(false, LocalDateTime.of(2021, 11, 14, 12, 0), stockB, 2000,
				Transaction.euroToMil(2, 0), Transaction.euroToMil(2, 0), "sb1", 1);
		List<Transaction> txs = List.of(txSellB1, txBuyB1, txSellA3, txSellA2, txSellA1, txBuyA3, txBuyA2, txBuyA1);
		for (boolean fifoFourWeekRule : new boolean[] { true, false }) {
			TaxEngine te = new TaxEngine(txs, fifoFourWeekRule);
			te.calculateTaxFull();

			var actualTR2021 = te.reports.get(2021);
			assertNotNull(actualTR2021);
			assertEquals((fifoFourWeekRule ? txBuyA2 : txBuyA3).getOrderId(),
					actualTR2021.sales.get(0).getSourcePurchase().getOrderId());
			assertEquals((fifoFourWeekRule ? txBuyA3 : txBuyA2).getOrderId(),
					actualTR2021.sales.get(1).getSourcePurchase().getOrderId());
			assertEquals(txBuyA1.getOrderId(), actualTR2021.sales.get(2).getSourcePurchase().getOrderId());
			// We make €2,000 on Stock B and €700 on the June sale of Stock A, matched against the 2020 lot.
			// The March sales reduce that €2,700 by €300 + €150 with FIFO or €400 + €100 with LIFO.
			assertEquals(Transaction.euroToMil(fifoFourWeekRule ? 2250 : 2200, 0), actualTR2021.getTaxableNetGains());
		}
	}

	// Sell within28 days for profit
	@Test
	public void testFourWeekSellForProfit() {
		Stock stockA = new Stock("Stock A", "IsinA");
		Stock stockB = new Stock("Stock B", "IsinB");
		// Buy 500 of A on 1 Jan 2020
		var txBuyA1 = new Transaction(true, LocalDateTime.of(2020, 1, 1, 12, 0), stockA, 500,
				Transaction.euroToMil(1, 0), Transaction.euroToMil(1, 0), "ba1", 20);
		// Buy 100 of A on 1 Jan 2021
		var txBuyA2 = new Transaction(true, LocalDateTime.of(2021, 1, 1, 12, 0), stockA, 100,
				Transaction.euroToMil(3, 0), Transaction.euroToMil(3, 0), "ba2", 10);
		// Sell 100 of A on 12 Jan 2021 for profit of 100.00. We sell shares bought in
		// last 4 weeks.
		var txSellA1 = new Transaction(false, LocalDateTime.of(2021, 1, 12, 12, 0), stockA, 100,
				Transaction.euroToMil(4, 0), Transaction.euroToMil(4, 0), "sa1", 9);
		// Buy 100 of A on 20 Jan 2021. We re-acquire the shares. But 4 week rule for
		// re-acquire does not apply to profits, only to losses.
		var txBuyA3 = new Transaction(true, LocalDateTime.of(2021, 1, 21, 13, 0), stockA, 100,
				Transaction.euroToMil(2, 0), Transaction.euroToMil(2, 0), "ba3", 8);

		// Sell 100 of A on 14 Jun 2021, we use normal FIFO as not buys in the last 4
		// weeks. So we first sell what we bought on 1 Jan 2020. We get a profit of
		// 450.00.
		var txSellA3 = new Transaction(false, LocalDateTime.of(2021, 6, 14, 12, 0), stockA, 50,
				Transaction.euroToMil(10, 0), Transaction.euroToMil(10, 0), "sa3", 3);

		// Buy stock B on 21 Aug 2021.
		var txBuyB1 = new Transaction(true, LocalDateTime.of(2021, 8, 21, 12, 0), stockB, 2000,
				Transaction.euroToMil(1, 0), Transaction.euroToMil(1, 0), "bb1", 2);
		// Sell stock B on 14 Nov 2021 for profit after holding it for more than 28
		// days. We get 2000.00 profit.
		var txSellB1 = new Transaction(false, LocalDateTime.of(2021, 11, 14, 12, 0), stockB, 2000,
				Transaction.euroToMil(2, 0), Transaction.euroToMil(2, 0), "sb1", 1);
		List<Transaction> txs = List.of(txSellB1, txBuyB1, txSellA3, txBuyA3, txSellA1, txBuyA2, txBuyA1);
		for (boolean fifoFourWeekRule : new boolean[] { true, false }) {
			TaxEngine te = new TaxEngine(txs, fifoFourWeekRule);
			te.calculateTaxFull();

			var actualTR2021 = te.reports.get(2021);
			assertNotNull(actualTR2021);
			// We make 2000.00 gain on Stock B. We make (100+450) on Stock A. So we expect
			// net gains to be 2550.00.
			assertEquals((100 + 450 + 2000) * Transaction.euroToMil(1, 0), actualTR2021.getTaxableNetGains());
		}
	}

	// sell within 28 days for profit more than bought
	@Test
	public void testFourWeekSellForProfitRemainderFIFO() {
		Stock stockA = new Stock("Stock A", "IsinA");
		Stock stockB = new Stock("Stock B", "IsinB");
		// Buy 500 of A on 1 Jan 2020
		var txBuyA1 = new Transaction(true, LocalDateTime.of(2020, 1, 1, 12, 0), stockA, 100,
				Transaction.euroToMil(1, 0), Transaction.euroToMil(1, 0), "ba1", 20);
		// Buy 200 of A on 1 Oct 2020
		var txBuyA2 = new Transaction(true, LocalDateTime.of(2020, 10, 1, 12, 0), stockA, 200,
				Transaction.euroToMil(8, 0), Transaction.euroToMil(8, 0), "ba2", 15);
		// Buy 100 of A on 1 Jan 2021
		var txBuyA3 = new Transaction(true, LocalDateTime.of(2021, 1, 1, 12, 0), stockA, 100,
				Transaction.euroToMil(3, 0), Transaction.euroToMil(3, 0), "ba3", 10);
		// Sell 200 of A on 12 Jan 2021 for profit of 100.00+300.00=400.00. We sell 100
		// shares bought in last 4 weeks, and then use standard FIFO.
		var txSellA1 = new Transaction(false, LocalDateTime.of(2021, 1, 12, 12, 0), stockA, 200,
				Transaction.euroToMil(4, 0), Transaction.euroToMil(4, 0), "sa1", 9);
		// Buy 100 of A on 20 Jan 2021. We re-acquire the shares. But 4 week rule for
		// re-acquire does not apply to profits, only to losses.
		var txBuyA4 = new Transaction(true, LocalDateTime.of(2021, 1, 21, 13, 0), stockA, 100,
				Transaction.euroToMil(2, 0), Transaction.euroToMil(2, 0), "ba4", 8);

		// Sell 100 of A on 14 Jun 2021, we use normal FIFO as not buys in the last 4
		// weeks. So we first sell what we bought on 1 Oct 2020. We get a profit of 400.
		var txSellA3 = new Transaction(false, LocalDateTime.of(2021, 6, 14, 12, 0), stockA, 50,
				Transaction.euroToMil(10, 0), Transaction.euroToMil(10, 0), "sa3", 3);

		// Buy stock B on 21 Aug 2021.
		var txBuyB1 = new Transaction(true, LocalDateTime.of(2021, 8, 21, 12, 0), stockB, 2000,
				Transaction.euroToMil(1, 0), Transaction.euroToMil(1, 0), "bb1", 2);
		// Sell stock B on 14 Nov 2021 for profit after holding it for more than 28
		// days. We get 2000.00 profit.
		var txSellB1 = new Transaction(false, LocalDateTime.of(2021, 11, 14, 12, 0), stockB, 2000,
				Transaction.euroToMil(2, 0), Transaction.euroToMil(2, 0), "sb1", 1);
		List<Transaction> txs = List.of(txSellB1, txBuyB1, txSellA3, txBuyA4, txSellA1, txBuyA3, txBuyA2, txBuyA1);
		for (boolean fifoFourWeekRule : new boolean[] { true, false }) {
			TaxEngine te = new TaxEngine(txs, fifoFourWeekRule);
			te.calculateTaxFull();

			var actualTR2021 = te.reports.get(2021);
			assertNotNull(actualTR2021);
			// We make 2000.00 gain on Stock B. We make (400+100) on Stock A. So we expect
			// net gains to be 2500.00. Remainder after the 4-week lot is always FIFO.
			assertEquals((100 + 400 + 2000) * Transaction.euroToMil(1, 0), actualTR2021.getTaxableNetGains());
		}
	}

	// Test 28 day boundaries. It is not fully clear, but I think it should be
	// 28 days before, 1 date of sale, 28 days after for the 4 weeks rule.
	// TODO: maybe highlight to user if we are at the boundary.
	@Test
	public void testFourWeekRuleBoundaries() {
		Stock stockA = new Stock("Stock A", "IsinA");
		var txBuyA1 = new Transaction(true, LocalDateTime.of(2023, 4, 15, 12, 0), stockA, 1000,
				Transaction.euroToMil(3, 0), Transaction.euroToMil(3, 0), "ba1", 10);

		var txSellA1 = new Transaction(false, LocalDateTime.of(2023, 5, 1, 12, 0), stockA, 1000,
				Transaction.euroToMil(2, 0), Transaction.euroToMil(2, 0), "sa1", 7);
		// Re-acquire on the 28th day past day of sale
		var txBuyA3 = new Transaction(true, LocalDateTime.of(2023, 5, 29, 15, 0), stockA, 1000,
				Transaction.euroToMil(6, 0), Transaction.euroToMil(6, 0), "ba2", 5);

		TaxEngine te = new TaxEngine(List.of(txBuyA1, txSellA1, txBuyA3));
		te.calculateTaxFull();

		var actualTR2023 = te.reports.get(2023);
		assertNotNull(actualTR2023);
		// We expect wash sale rule to apply
		assertEquals(0, actualTR2023.getTaxableNetGains());
	}

	@Test
	public void testFourWeekRuleBoundaries2() {
		Stock stockA = new Stock("Stock A", "IsinA");
		var txBuyA1 = new Transaction(true, LocalDateTime.of(2023, 4, 15, 12, 0), stockA, 1000,
				Transaction.euroToMil(3, 0), Transaction.euroToMil(3, 0), "ba1", 10);

		var txSellA1 = new Transaction(false, LocalDateTime.of(2023, 5, 1, 12, 0), stockA, 1000,
				Transaction.euroToMil(2, 0), Transaction.euroToMil(2, 0), "sa1", 7);
		// Re-acquire on the 29th day past day of sale
		var txBuyA3 = new Transaction(true, LocalDateTime.of(2023, 5, 30, 11, 0), stockA, 1000,
				Transaction.euroToMil(6, 0), Transaction.euroToMil(6, 0), "ba2", 5);

		TaxEngine te = new TaxEngine(List.of(txBuyA1, txSellA1, txBuyA3));
		te.calculateTaxFull();

		var actualTR2023 = te.reports.get(2023);
		assertNotNull(actualTR2023);
		// We expect loss
		assertEquals(-1000 * Transaction.euroToMil(1, 0), actualTR2023.getTaxableNetGains());
	}

	@Test
	void purchaseExactlyTwentyEightDaysBeforeSaleTakesPriority() {
		Stock stockA = new Stock("Stock A", "IsinA");
		var olderBuy = new Transaction(true, LocalDateTime.of(2022, 12, 1, 12, 0), stockA, 1000,
				Transaction.euroToMil(4, 0), Transaction.euroToMil(4, 0), "older-buy", 11);
		var txBuyA1 = new Transaction(true, LocalDateTime.of(2023, 1, 1, 12, 0), stockA, 1000,
				Transaction.euroToMil(3, 0), Transaction.euroToMil(3, 0), "ba1", 10);
		// January 29 is exactly 28 calendar days after the January 1 purchase, which takes priority.
		var txSellA1 = new Transaction(false, LocalDateTime.of(2023, 1, 29, 15, 0), stockA, 1000,
				Transaction.euroToMil(2, 0), Transaction.euroToMil(2, 0), "sa1", 7);

		TaxEngine te = new TaxEngine(List.of(olderBuy, txBuyA1, txSellA1));
		te.calculateTaxFull();

		var actualTR2023 = te.reports.get(2023);
		assertNotNull(actualTR2023);
		assertEquals(txBuyA1.getOrderId(), actualTR2023.sales.get(0).getSourcePurchase().getOrderId());
		// The loss is 1,000 × (€3 - €2) and counts in full because there is no buyback.
		assertEquals(-Transaction.euroToMil(1000, 0), actualTR2023.getTaxableNetGains());
	}

	@Test
	void purchaseTwentyNineDaysBeforeSaleUsesNormalFifo() {
		Stock stockA = new Stock("Stock A", "IsinA");
		var olderBuy = new Transaction(true, LocalDateTime.of(2022, 12, 1, 12, 0), stockA, 1000,
				Transaction.euroToMil(4, 0), Transaction.euroToMil(4, 0), "older-buy", 11);
		var txBuyA1 = new Transaction(true, LocalDateTime.of(2023, 1, 1, 12, 0), stockA, 1000,
				Transaction.euroToMil(3, 0), Transaction.euroToMil(3, 0), "ba1", 10);
		// January 30 is 29 calendar days later. Both purchases are outside the window, so FIFO applies.
		var txSellA1 = new Transaction(false, LocalDateTime.of(2023, 1, 30, 2, 0), stockA, 1000,
				Transaction.euroToMil(2, 0), Transaction.euroToMil(2, 0), "sa1", 7);

		TaxEngine te = new TaxEngine(List.of(olderBuy, txBuyA1, txSellA1));
		te.calculateTaxFull();

		var actualTR2023 = te.reports.get(2023);
		assertNotNull(actualTR2023);
		assertEquals(olderBuy.getOrderId(), actualTR2023.sales.get(0).getSourcePurchase().getOrderId());
		// The December lot gives a loss of 1,000 × (€4 - €2), all allowable with no buyback.
		assertEquals(-Transaction.euroToMil(2000, 0), actualTR2023.getTaxableNetGains());
	}

	// Test 4 week boundary for FIFO, assume profit and check that it first matches
	// with 4 weeks.
	@Test
	public void testFourWeekRuleBoundariesSale3Profit() {
		Stock stockA = new Stock("Stock A", "IsinA");
		var txBuyA1 = new Transaction(true, LocalDateTime.of(2023, 1, 1, 12, 0), stockA, 1000,
				Transaction.euroToMil(5, 0), Transaction.euroToMil(5, 0), "ba1", 10);
		var txBuyA2 = new Transaction(true, LocalDateTime.of(2023, 3, 1, 12, 0), stockA, 1000,
				Transaction.euroToMil(3, 0), Transaction.euroToMil(3, 0), "ba2", 8);
		// sell on the 29th day
		var txSellA1 = new Transaction(false, LocalDateTime.of(2023, 3, 29, 2, 0), stockA, 1000,
				Transaction.euroToMil(4, 0), Transaction.euroToMil(4, 0), "sa1", 7);

		List<Transaction> txs = List.of(txBuyA1, txBuyA2, txSellA1);
		for (boolean fifoFourWeekRule : new boolean[] { true, false }) {
			TaxEngine te = new TaxEngine(txs, fifoFourWeekRule);
			te.calculateTaxFull();

			var actualTR2023 = te.reports.get(2023);
			assertNotNull(actualTR2023);
			// We expect a profit from the 4-week lot; only one lot is in the window.
			assertEquals(1000 * Transaction.euroToMil(1, 0), actualTR2023.getTaxableNetGains());
		}
	}

	@Test
	public void testFourWeekRuleFIFOProfit() {
		Stock stockA = new Stock("Stock A", "IsinA");
		var txBuyA1 = new Transaction(true, LocalDateTime.of(2023, 1, 1, 12, 0), stockA, 1000,
				Transaction.euroToMil(5, 0), Transaction.euroToMil(5, 0), "ba1", 10);
		var txBuyA2 = new Transaction(true, LocalDateTime.of(2023, 3, 1, 12, 0), stockA, 1000,
				Transaction.euroToMil(3, 0), Transaction.euroToMil(3, 0), "ba2", 8);
		// sell within 4 weeks of buy.
		var txSellA1 = new Transaction(false, LocalDateTime.of(2023, 3, 21, 2, 0), stockA, 1500,
				Transaction.euroToMil(4, 0), Transaction.euroToMil(4, 0), "sa1", 7);

		List<Transaction> txs = List.of(txBuyA1, txBuyA2, txSellA1);
		for (boolean fifoFourWeekRule : new boolean[] { true, false }) {
			TaxEngine te = new TaxEngine(txs, fifoFourWeekRule);
			te.calculateTaxFull();

			var actualTR2023 = te.reports.get(2023);
			assertNotNull(actualTR2023);
			// We make 1000.00 profit on shares bought in last 4 weeks, we make -500.00 loss
			// on shares bought >4weeks ago. Only one lot is in the 4-week window.
			assertEquals((1000 - 500) * Transaction.euroToMil(1, 0), actualTR2023.getTaxableNetGains());
		}
	}

	@Test
	public void testFourWeekRuleFIFOProfitLoss() {
		Stock stockA = new Stock("Stock A", "IsinA");
		var txBuyA1 = new Transaction(true, LocalDateTime.of(2023, 1, 1, 12, 0), stockA, 1000,
				Transaction.euroToMil(3, 0), Transaction.euroToMil(3, 0), "ba1", 10);
		var txBuyA2 = new Transaction(true, LocalDateTime.of(2023, 3, 1, 12, 0), stockA, 1000,
				Transaction.euroToMil(5, 0), Transaction.euroToMil(5, 0), "ba2", 8);
		// sell within 4 weeks of buy.
		var txSellA1 = new Transaction(false, LocalDateTime.of(2023, 3, 21, 2, 0), stockA, 1500,
				Transaction.euroToMil(4, 0), Transaction.euroToMil(4, 0), "sa1", 7);

		List<Transaction> txs = List.of(txBuyA1, txBuyA2, txSellA1);
		for (boolean fifoFourWeekRule : new boolean[] { true, false }) {
			TaxEngine te = new TaxEngine(txs, fifoFourWeekRule);
			te.calculateTaxFull();

			var actualTR2023 = te.reports.get(2023);
			assertNotNull(actualTR2023);
			// The recent lot loses 1,000 × (€5 - €4) = €1,000. The remaining 500 shares come from
			// the older lot and gain 500 × (€4 - €3) = €500. With no buyback, the net €500 loss counts.
			assertEquals(-1 * Transaction.euroToMil(500, 0), actualTR2023.getTaxableNetGains());
		}
	}

	// Test that we work at a 1 share granularity, not at a transaction granularity.
	// FIFO vs LIFO changes which 4-week lots are treated as the loss vs the gain.
	@Test
	public void testFourWeekRuleFIFOProfitLossGranularity() {
		Stock stockA = new Stock("Stock A", "IsinA");
		var txBuyA1 = new Transaction(true, LocalDateTime.of(2023, 1, 1, 12, 0), stockA, 1000,
				Transaction.euroToMil(5, 0), Transaction.euroToMil(5, 0), "ba1", 10);
		var txBuyA2 = new Transaction(true, LocalDateTime.of(2023, 1, 12, 12, 0), stockA, 1000,
				Transaction.euroToMil(3, 0), Transaction.euroToMil(3, 0), "ba2", 8);
		// sell within 4 weeks of buy.
		var txSellA1 = new Transaction(false, LocalDateTime.of(2023, 1, 21, 2, 0), stockA, 1500,
				Transaction.euroToMil(4, 0), Transaction.euroToMil(4, 0), "sa1", 7);

		List<Transaction> txs = List.of(txBuyA1, txBuyA2, txSellA1);
		for (boolean fifoFourWeekRule : new boolean[] { true, false }) {
			TaxEngine te = new TaxEngine(txs, fifoFourWeekRule);
			te.calculateTaxFull();

			var actualTR2023 = te.reports.get(2023);
			assertNotNull(actualTR2023);
			if (fifoFourWeekRule) {
				// FIFO uses 1,000 shares at €5 and then 500 at €3. The €1,000 loss exceeds the €500 gain.
				assertEquals(txBuyA1.getOrderId(), actualTR2023.sales.get(0).getSourcePurchase().getOrderId());
				assertEquals(-1 * Transaction.euroToMil(500, 0), actualTR2023.getTaxableNetGains());
			} else {
				// LIFO uses 1,000 shares at €3 and then 500 at €5. The €1,000 gain exceeds the €500 loss.
				assertEquals(txBuyA2.getOrderId(), actualTR2023.sales.get(0).getSourcePurchase().getOrderId());
				assertEquals(Transaction.euroToMil(500, 0), actualTR2023.getTaxableNetGains());
			}
		}
	}

	// Partial 4-week match must put the leftover lot back on the same end.
	@Test
	public void testFourWeekRulePartialLotRemainder() {
		Stock stockA = new Stock("Stock A", "IsinA");
		var txBuyA1 = new Transaction(true, LocalDateTime.of(2023, 3, 10, 12, 0), stockA, 100,
				Transaction.euroToMil(5, 0), Transaction.euroToMil(5, 0), "ba1", 4);
		var txBuyA2 = new Transaction(true, LocalDateTime.of(2023, 3, 20, 12, 0), stockA, 100,
				Transaction.euroToMil(3, 0), Transaction.euroToMil(3, 0), "ba2", 3);
		var txSellA1 = new Transaction(false, LocalDateTime.of(2023, 4, 1, 12, 0), stockA, 40,
				Transaction.euroToMil(4, 0), Transaction.euroToMil(4, 0), "sa1", 2);
		var txSellA2 = new Transaction(false, LocalDateTime.of(2023, 4, 2, 12, 0), stockA, 80,
				Transaction.euroToMil(4, 0), Transaction.euroToMil(4, 0), "sa2", 1);

		List<Transaction> txs = List.of(txBuyA1, txBuyA2, txSellA1, txSellA2);
		for (boolean fifoFourWeekRule : new boolean[] { true, false }) {
			TaxEngine te = new TaxEngine(txs, fifoFourWeekRule);
			te.calculateTaxFull();

			var actualTR2023 = te.reports.get(2023);
			assertNotNull(actualTR2023);
			String firstLot = (fifoFourWeekRule ? txBuyA1 : txBuyA2).getOrderId();
			assertEquals(firstLot, actualTR2023.sales.get(0).getSourcePurchase().getOrderId());
			assertEquals(firstLot, actualTR2023.sales.get(1).getSourcePurchase().getOrderId());
			assertEquals(60, actualTR2023.sales.get(1).getMatchedPurchase().quantity);
			if (fifoFourWeekRule) {
				// FIFO uses 40 then 60 shares from the €5 lot, losing €100 in total.
				// The last 20 shares come from the €3 lot and gain €20.
				assertEquals(-Transaction.euroToMil(80, 0), actualTR2023.getTaxableNetGains());
			} else {
				// LIFO uses 40 then 60 shares from the €3 lot, gaining €100 in total.
				// The last 20 shares come from the €5 lot and lose €20.
				assertEquals(Transaction.euroToMil(80, 0), actualTR2023.getTaxableNetGains());
			}
		}
	}
}
