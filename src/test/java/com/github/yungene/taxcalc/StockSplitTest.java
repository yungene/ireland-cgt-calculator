package com.github.yungene.taxcalc;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;

class StockSplitTest {
    private static CorporateActionRegistry registry(String effectiveDate, String oldIsin, String newIsin,
            int newShares, int oldShares) throws Exception {
        return registryRows(effectiveDate + "," + oldIsin + "," + newIsin + "," + newShares + "," + oldShares);
    }

    private static CorporateActionRegistry registryRows(String... rows) throws Exception {
        return registryWithHeader("effectiveDate,oldIsin,newIsin,newShares,oldShares", rows);
    }

    private static CorporateActionRegistry registryWithHeader(String header, String... rows) throws Exception {
        Path csv = Files.createTempFile("actions", ".csv");
        List<String> contents = new java.util.ArrayList<>();
        contents.add(header);
        contents.addAll(List.of(rows));
        Files.write(csv, contents);
        csv.toFile().deleteOnExit();
        return CorporateActionRegistry.load(csv.toFile());
    }

    private static Transaction buy(int year, int month, int day, String isin, int quantity, long basis, int seq) {
        return transaction(true, year, month, day, isin, quantity, basis, seq);
    }

    private static Transaction sell(int year, int month, int day, String isin, int quantity, long proceedsPerShare, int seq) {
        return transaction(false, year, month, day, isin, quantity, proceedsPerShare, seq);
    }

    // Prices and gains use 1/10,000-euro units, so 10_000 represents €1.
    private static Transaction transaction(boolean isBuy, int year, int month, int day, String isin, int quantity, long unitValue, int seq) {
        return new Transaction(isBuy, LocalDateTime.of(year, month, day, 12, 0), new Stock("Example", isin), quantity,
                unitValue, unitValue, "", seq);
    }

    private static Transaction workingLot(TaxEngine engine, Transaction source) {
        return engine.transactions.stream().filter(tx -> tx.getSeqNum() == source.getSeqNum()).findFirst().orElseThrow();
    }

    @Test void fourForOnePreservesAcquisitionAndMatchesAcrossIsins() throws Exception {
        Transaction buy = buy(2024, 1, 1, "OLD", 80, 104_960, 1);
        CorporateActionRegistry actions = registry("2024-01-10", "OLD", "NEW", 4, 1);
        Transaction sell = sell(2024, 2, 11, "NEW", 100, 30_000, 0);
        Transaction sellRemainder = sell(2024, 2, 12, "NEW", 220, 30_000, -1);
        TaxEngine engine = new TaxEngine(List.of(buy, sell, sellRemainder), actions);
        engine.calculateTaxFull();
        buy = workingLot(engine, buy);
        assertEquals(2, engine.reports.get(2024).sales.size());
        // 80 * 4
        assertEquals(320, buy.getQuantity());
        // 104_960 / 4
        assertEquals(26_240, buy.getEuroTotalPrice());
        assertEquals(80L * 104_960, buy.getTotalBasis());
        // 100 * (30_000 - 26_240)
        assertEquals(376_000, engine.reports.get(2024).sales.get(0).getNetGains());
        // 220 * (30_000 - 26_240) for the rest of the lot.
        assertEquals(827_200, engine.reports.get(2024).sales.get(1).getNetGains());
        assertEquals(1, buy.getSplitAdjustments().size());
        StockSplitAdjustment adjustment = buy.getSplitAdjustments().get(0);
        assertEquals(LocalDate.of(2024, 1, 10), adjustment.effectiveDate);
        assertEquals("OLD", adjustment.oldIsin);
        assertEquals("NEW", adjustment.newIsin);
        assertEquals("4:1", adjustment.ratio.toString());
        assertEquals(80, adjustment.quantityBefore);
        assertEquals(320, adjustment.quantityAfter);
        assertEquals(104_960, adjustment.unitBasisBefore);
        assertEquals(26_240, adjustment.unitBasisAfter);
        assertTrue(buy.toString().contains(adjustment.toString()));
        assertTrue(engine.reports.get(2024).sales.get(0).toString().contains(adjustment.toString()));
    }

    @Test void sameDayTradesUsePostSplitUnitsAndPreviousDaySaleIsNotAdjusted() throws Exception {
        Transaction buy = buy(2024, 1, 1, "OLD", 8, 80_000, 1);
        Transaction priorSell = sell(2024, 1, 9, "OLD", 2, 200_000, 2);
        CorporateActionRegistry actions = registry("2024-01-10", "OLD", "NEW", 2, 1);
        Transaction sameDaySell = sell(2024, 1, 10, "NEW", 4, 100_000, 0);
        TaxEngine engine = new TaxEngine(List.of(buy, priorSell, sameDaySell), actions);
        engine.calculateTaxFull();
        // January 9 uses pre-split prices. 2 * (200_000 - 80_000) = 240_000.
        assertEquals(24 * 10_000L, engine.reports.get(2024).sales.get(0).getNetGains());
        // January 10 uses the halved basis. 4 * (100_000 - 40_000) = 240_000.
        assertEquals(24 * 10_000L, engine.reports.get(2024).sales.get(1).getNetGains());
        assertEquals(48 * 10_000L, engine.reports.get(2024).getTaxableNetGains());
        assertEquals(2, engine.reports.get(2024).sales.size());
    }

    @Test void inPlaceSplitsCanRepeatAndComposeWithAnIsinMigration() throws Exception {
        Transaction buy = buy(2024, 1, 1, "A", 10, 120_000, 1);
        CorporateActionRegistry actions = registryRows(
                "2024-01-10,A,A,2,1",
                "2024-01-12,A,A,3,1",
                "2024-01-15,A,B,1,1",
                "2024-01-20,B,B,2,1");
        Transaction sale = sell(2024, 1, 20, "B", 120, 10_000, 0);
        TaxEngine engine = new TaxEngine(List.of(buy, sale), actions);

        engine.calculateTaxFull();

        buy = workingLot(engine, buy);
        // The actions in date order multiply the count by 2, 3, 1, and 2.
        assertEquals(120, buy.getQuantity());
        // The original 10 * 120_000 basis is spread over 120 shares, matching the 10_000 sale price.
        assertEquals(1_200_000, buy.getTotalBasis());
        assertEquals(LocalDateTime.of(2024, 1, 1, 12, 0), buy.getDatetime());
        assertEquals(4, buy.getSplitAdjustments().size());
        assertEquals(0, engine.reports.get(2024).getTaxableNetGains());
    }

    @Test void inPlaceSplitRejectsBuybackOnItsEffectiveDate() throws Exception {
        Transaction buy = buy(2023, 12, 1, "A", 10, 100_000, 2);
        // sell at a loss
        Transaction sale = sell(2024, 1, 9, "A", 8, 50_000, 1);
        CorporateActionRegistry actions = registry("2024-01-10", "A", "A", 2, 1);
        Transaction buyback = new Transaction(true, LocalDate.of(2024, 1, 10).atStartOfDay(),
                new Stock("Example", "A"), 16, 30_000, 30_000, "", 0);
        TaxEngine engine = new TaxEngine(List.of(buy, sale, buyback), actions);

        assertCrossSplitBuybackRejected(engine, sale, buyback);
    }

    @Test void preSplitAcquisitionDateControlsTwentyEightDayMatchingAfterSplit() throws Exception {
        Transaction olderBuy = buy(2023, 12, 1, "OLD", 10, 120_000, 2);
        Transaction buy = buy(2024, 1, 1, "OLD", 10, 100_000, 1);
        CorporateActionRegistry actions = registry("2024-01-10", "OLD", "NEW", 2, 1);
        Transaction withinWindowSell = sell(2024, 1, 20, "NEW", 20, 80_000, 0);
        TaxEngine engine = new TaxEngine(List.of(olderBuy, buy, withinWindowSell), actions);
        engine.calculateTaxFull();
        // January 20 is 19 days after the January purchase. That lot takes priority over December's lot.
        Transaction matched = engine.reports.get(2024).sales.get(0).getBuyTransaction();
        assertEquals(buy.getDatetime(), matched.getDatetime());
        // The split halves the basis per share. 20 * (80_000 - 50_000) = 600_000.
        assertEquals(600_000, engine.reports.get(2024).getTaxableNetGains());
    }

    @Test void acquisitionOutsideTwentyEightDaysIsNotResetBySplit() throws Exception {
        Transaction olderBuy = buy(2023, 12, 1, "OLD", 10, 120_000, 2);
        Transaction buy = new Transaction(true, LocalDateTime.of(2024, 1, 1, 12, 0), new Stock("Example", "OLD"),
                10, 100_000, 100_000, "", 1);
        CorporateActionRegistry actions = registry("2024-01-10", "OLD", "NEW", 2, 1);
        Transaction sell = new Transaction(false, LocalDateTime.of(2024, 1, 30, 12, 0), new Stock("Example", "NEW"),
                20, 80_000, 80_000, "", 0);
        TaxEngine engine = new TaxEngine(List.of(olderBuy, buy, sell), actions);
        engine.calculateTaxFull();
        // January 30 is 29 days after the January purchase. The split preserves that acquisition date.
        Transaction matched = engine.reports.get(2024).sales.get(0).getBuyTransaction();
        assertEquals(olderBuy.getDatetime(), matched.getDatetime());
        // Both purchases are outside the window, so FIFO takes December's lot. 20 * (80_000 - 60_000) = 400_000.
        assertEquals(400_000, engine.reports.get(2024).getTaxableNetGains());
    }

    @Test void buyOnSplitDateUsesPostSplitUnits() throws Exception {
        Transaction preSplitBuy = buy(2024, 1, 1, "OLD", 10, 100_000, 2);
        CorporateActionRegistry actions = registry("2024-01-10", "OLD", "NEW", 2, 1);
        Transaction effectiveDateBuy = buy(2024, 1, 10, "NEW", 5, 30_000, 1);
        Transaction sell = sell(2024, 2, 12, "NEW", 25, 20_000, 0);
        TaxEngine engine = new TaxEngine(List.of(preSplitBuy, effectiveDateBuy, sell), actions);
        engine.calculateTaxFull();
        preSplitBuy = workingLot(engine, preSplitBuy);
        effectiveDateBuy = workingLot(engine, effectiveDateBuy);
        assertEquals(20, preSplitBuy.getQuantity());
        assertEquals(5, effectiveDateBuy.getQuantity());
        assertTrue(effectiveDateBuy.getSplitAdjustments().isEmpty());
        List<SellReport> sales = engine.reports.get(2024).sales;
        assertEquals(2, sales.size());
        // The older lot doubles to 20 shares at 50_000. The effective-date lot stays at 5 shares at 30_000.
        // Losses are 20 * (20_000 - 50_000) and 5 * (20_000 - 30_000).
        assertEquals(-600_000, sales.get(0).getNetGains());
        assertEquals(-50_000, sales.get(1).getNetGains());
    }

    @Test void splitRunsBeforeTradesAtMidnightAndSequenceBreaksTheTie() throws Exception {
        Transaction originalBuy = buy(2023, 12, 1, "OLD", 4, 100_000, 2);
        CorporateActionRegistry actions = registry("2024-01-10", "OLD", "NEW", 2, 1);
        LocalDateTime midnight = LocalDateTime.of(2024, 1, 10, 0, 0);
        Stock newStock = new Stock("Example", "NEW");
        Transaction midnightBuy = new Transaction(true, midnight, newStock, 2, 30_000, 30_000, "", 1);
        Transaction midnightSale = new Transaction(false, midnight, newStock, 10, 60_000, 60_000, "", 0);
        // Pass the sale first at the shared timestamp to exercise the sequence-number tie-breaker.
        TaxEngine engine = new TaxEngine(List.of(originalBuy, midnightSale, midnightBuy), actions);

        engine.calculateTaxFull();

        List<SellReport> sales = engine.reports.get(2024).sales;
        assertEquals(2, sales.size());
        // Sequence puts the midnight buy before the sale. Its 2 shares gain 2 * (60_000 - 30_000).
        assertSalePortion(sales.get(0), 2, 60_000);
        assertEquals(midnightBuy.getSeqNum(), sales.get(0).getBuyTransaction().getSeqNum());
        // The other 8 shares come from the older lot, doubled by the split. Gain is 8 * (60_000 - 50_000).
        assertSalePortion(sales.get(1), 8, 80_000);
        assertEquals(originalBuy.getSeqNum(), sales.get(1).getBuyTransaction().getSeqNum());
        assertEquals(2, midnightBuy.getQuantity());
        assertTrue(midnightBuy.getSplitAdjustments().isEmpty());
    }

    @Test void exactTwentyEightDaySplitBoundaryIsIncluded() throws Exception {
        Transaction olderBuy = buy(2023, 12, 1, "OLD", 10, 120_000, 2);
        Transaction buy = new Transaction(true, LocalDateTime.of(2024, 1, 1, 0, 0),
                new Stock("Example", "OLD"), 10, 100_000, 100_000, "", 1);
        CorporateActionRegistry actions = registry("2024-01-10", "OLD", "NEW", 2, 1);
        Transaction sell = sell(2024, 1, 29, "NEW", 20, 80_000, 0);
        TaxEngine engine = new TaxEngine(List.of(olderBuy, buy, sell), actions);
        engine.calculateTaxFull();
        // The January 1 lot is still recent on January 29, including a purchase at midnight.
        Transaction matched = engine.reports.get(2024).sales.get(0).getBuyTransaction();
        assertEquals(buy.getDatetime(), matched.getDatetime());
    }

    @Test void buybackAcrossShareCountChangeIsRejectedOnDayTwentyEight() throws Exception {
        Transaction buy = buy(2023, 12, 1, "OLD", 10, 100_000, 2);
        Transaction loss = sell(2024, 1, 9, "OLD", 10, 50_000, 1);
        CorporateActionRegistry actions = registry("2024-01-10", "OLD", "NEW", 2, 1);
        Transaction buyback = buy(2024, 2, 6, "NEW", 20, 30_000, 0);
        TaxEngine engine = new TaxEngine(List.of(buy, loss, buyback), actions);

        assertCrossSplitBuybackRejected(engine, loss, buyback);
        assertTrue(engine.reports.isEmpty());
    }

    @Test void buybackAcrossShareCountChangeOutsideTheWindowDoesNotBlockTheSale() throws Exception {
        Transaction buy = buy(2023, 12, 1, "OLD", 10, 100_000, 2);
        Transaction loss = sell(2024, 1, 9, "OLD", 10, 50_000, 1);
        CorporateActionRegistry actions = registry("2024-01-10", "OLD", "NEW", 2, 1);
        Transaction laterBuy = buy(2024, 2, 7, "NEW", 20, 30_000, 0);
        TaxEngine engine = new TaxEngine(List.of(buy, loss, laterBuy), actions);

        engine.calculateTaxFull();

        // February 7 is day 29, so the full loss of 10 * (50_000 - 100_000) remains allowable.
        assertSalePortion(engine.reports.get(2024).sales.get(0), 10, -500_000);
        assertEquals(-500_000, engine.reports.get(2024).getTaxableNetGains());
    }

    @Test void profitableSaleDoesNotTriggerCrossSplitBuybackError() throws Exception {
        Transaction buy = buy(2023, 12, 1, "OLD", 2, 100_000, 2);
        Transaction profit = sell(2024, 1, 8, "OLD", 1, 150_000, 1);
        CorporateActionRegistry actions = registry("2024-01-10", "OLD", "NEW", 2, 1);
        Transaction buyback = buy(2024, 1, 15, "NEW", 2, 25_000, 0);
        TaxEngine engine = new TaxEngine(List.of(buy, profit, buyback), actions);

        engine.calculateTaxFull();

        // The sale predates the split and gains 1 * (150_000 - 100_000).
        assertSalePortion(engine.reports.get(2024).sales.get(0), 1, 50_000);
        assertEquals(50_000, engine.reports.get(2024).getTaxableNetGains());
    }

    @Test void netGainAcrossMultipleLotsLeavesTheBuybackForTheLaterLoss() throws Exception {
        Transaction firstBuy = buy(2023, 11, 1, "OLD", 1, 200_000, 4);
        Transaction secondBuy = buy(2023, 12, 1, "OLD", 2, 100_000, 3);
        Transaction profit = sell(2024, 1, 8, "OLD", 2, 160_000, 2);
        Transaction loss = sell(2024, 1, 9, "OLD", 1, 50_000, 1);
        CorporateActionRegistry actions = registry("2024-01-10", "OLD", "NEW", 1, 1);
        Transaction buyback = buy(2024, 1, 15, "NEW", 1, 25_000, 0);
        TaxEngine engine = new TaxEngine(List.of(firstBuy, secondBuy, profit, loss, buyback), actions);

        engine.calculateTaxFull();

        TaxReport report = engine.reports.get(2024);
        assertEquals(3, report.sales.size());
        // The first sale nets 20_000 from (160_000 - 200_000) + (160_000 - 100_000).
        assertSalePortion(report.sales.get(0), 1, -40_000);
        assertSalePortion(report.sales.get(1), 1, 60_000);
        // The one-share buyback covers the later loss of 50_000 - 100_000.
        assertSalePortion(report.sales.get(2), 1, -50_000);
        assertEquals(20_000, report.getTaxableNetGains());
    }

    @Test void aBuybackBeforeTheSplitCanCoverTheEntireLoss() throws Exception {
        Transaction buy = buy(2023, 12, 1, "OLD", 4, 100_000, 3);
        Transaction loss = sell(2024, 1, 8, "OLD", 2, 50_000, 2);
        Transaction beforeSplit = buy(2024, 1, 9, "OLD", 4, 30_000, 1);
        CorporateActionRegistry actions = registry("2024-01-10", "OLD", "NEW", 2, 1);
        Transaction afterSplit = buy(2024, 1, 15, "NEW", 2, 25_000, 0);
        TaxEngine engine = new TaxEngine(List.of(buy, loss, beforeSplit, afterSplit), actions);

        engine.calculateTaxFull();

        // Two shares from the January 9 buyback cover the entire loss of 2 * (50_000 - 100_000).
        assertSalePortion(engine.reports.get(2024).sales.get(0), 2, -100_000);
        assertEquals(0, engine.reports.get(2024).getTaxableNetGains());
        // The full buyback lot doubles from 4 to 8 shares and keeps its 4 * 30_000 basis.
        assertEquals(8, workingLot(engine, beforeSplit).getQuantity());
        assertEquals(120_000, workingLot(engine, beforeSplit).getTotalBasis());
    }

    @Test void partiallyCoveredLossRejectsTheRemainingBuybackAcrossTheSplit() throws Exception {
        Transaction buy = buy(2023, 12, 1, "OLD", 2, 100_000, 3);
        Transaction loss = sell(2024, 1, 8, "OLD", 2, 50_000, 2);
        Transaction beforeSplit = buy(2024, 1, 9, "OLD", 1, 30_000, 1);
        CorporateActionRegistry actions = registry("2024-01-10", "OLD", "NEW", 2, 1);
        Transaction afterSplit = buy(2024, 1, 15, "NEW", 2, 25_000, 0);
        TaxEngine engine = new TaxEngine(List.of(buy, loss, beforeSplit, afterSplit), actions);

        assertCrossSplitBuybackRejected(engine, loss, afterSplit);
        assertTrue(engine.reports.isEmpty());
    }

    @Test void saleOnTheEffectiveDateCanUseAPostSplitBuyback() throws Exception {
        Transaction buy = buy(2023, 12, 1, "OLD", 4, 100_000, 2);
        CorporateActionRegistry actions = registry("2024-01-10", "OLD", "NEW", 2, 1);
        Transaction loss = sell(2024, 1, 10, "NEW", 8, 25_000, 1);
        Transaction buyback = buy(2024, 1, 15, "NEW", 6, 30_000, 0);
        TaxEngine engine = new TaxEngine(List.of(buy, loss, buyback), actions);

        engine.calculateTaxFull();

        TaxReport report = engine.reports.get(2024);
        assertEquals(1, report.sales.size());
        // The split cuts basis to 50_000 per share. The buyback restricts 6/8 of the 200_000 loss.
        assertSalePortion(report.sales.get(0), 8, -200_000);
        assertEquals(-50_000, report.getTaxableNetGains());
    }

    @Test void twoLossSalesCanUseTheSameBuybackOnlyOnceAcrossAOneForOneMigration() throws Exception {
        Transaction buy = buy(2023, 12, 1, "OLD", 10, 100_000, 3);
        Transaction firstSale = sell(2024, 1, 7, "OLD", 5, 60_000, 2);
        Transaction secondSale = sell(2024, 1, 9, "OLD", 5, 50_000, 1);
        CorporateActionRegistry actions = registry("2024-01-10", "OLD", "NEW", 1, 1);
        Transaction buyback = buy(2024, 1, 15, "NEW", 5, 30_000, 0);
        TaxEngine engine = new TaxEngine(List.of(buy, firstSale, secondSale, buyback), actions);

        engine.calculateTaxFull();

        TaxReport report = engine.reports.get(2024);
        assertEquals(2, report.sales.size());
        // The first sale claims all 5 buyback shares. Its loss is 5 * (60_000 - 100_000).
        assertSalePortion(report.sales.get(0), 5, -200_000);
        // The second sale has no buyback shares left, so its loss of 5 * (50_000 - 100_000) counts.
        assertSalePortion(report.sales.get(1), 5, -250_000);
        assertEquals(-250_000, report.getTaxableNetGains());
    }

    private static void assertCrossSplitBuybackRejected(TaxEngine engine, Transaction sale, Transaction buyback) {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class, engine::calculateTaxFull);
        assertTrue(error.getMessage().contains("Four-week reacquisition across a share-count change is unsupported"));
        assertTrue(error.getMessage().contains("loss sale of " + sale.getStock().getIsin() + " on "
                + sale.getDatetime().toLocalDate()));
        assertTrue(error.getMessage().contains("buyback of " + buyback.getStock().getIsin() + " on "
                + buyback.getDatetime().toLocalDate()));
    }

    private static void assertSalePortion(SellReport sale, int quantity, long gain) {
        assertEquals(quantity, sale.sellTrasaction.getQuantity());
        assertEquals(gain, sale.getNetGains());
    }

    @Test void reverseSplitRejectsFractionalShareOutcome() throws Exception {
        Transaction buy = buy(2024, 1, 1, "OLD", 3, 30_000, 1);
        TaxEngine engine = new TaxEngine(List.of(buy), registry("2024-01-10", "OLD", "NEW", 1, 4));
        // 3 old shares would become 3/4 of a share.
        assertThrows(IllegalArgumentException.class, engine::calculateTaxFull);
    }

    @Test void registryRejectsLegacyRatioHeader() {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> registryWithHeader("effectiveDate,oldIsin,newIsin,ratio", "2024-01-10,OLD,NEW,4"));
        assertEquals("Corporate actions CSV header must be effectiveDate,oldIsin,newIsin,newShares,oldShares",
                error.getMessage());
    }

    @Test void saleAfterIntegralReverseSplitUsesAdjustedCostBasis() throws Exception {
        Transaction buy = buy(2024, 1, 1, "OLD", 4, 40_000, 1);
        CorporateActionRegistry actions = registry("2024-01-10", "OLD", "NEW", 1, 4);
        Transaction sale = sell(2024, 2, 15, "NEW", 1, 200_000, 0);
        TaxEngine engine = new TaxEngine(List.of(buy, sale), actions);
        engine.calculateTaxFull();

        buy = workingLot(engine, buy);
        // One new share takes the entire 4 * 40_000 basis. Selling at 200_000 gains 40_000.
        assertEquals(1, buy.getQuantity());
        assertEquals(160_000, buy.getEuroTotalPrice());
        assertEquals(1, buy.getSplitAdjustments().size());
        TaxReport report = engine.reports.get(2024);
        assertEquals(1, report.sales.size());
        assertSalePortion(report.sales.get(0), 1, 40_000);
        assertEquals(40_000, report.getTaxableNetGains());
    }

    @Test void failingSplitLeavesEveryLotUnchanged() throws Exception {
        Transaction validLot = buy(2024, 1, 1, "OLD", 4, 10_000, 1);
        Transaction invalidLot = buy(2024, 1, 2, "OLD", 3, 20_000, 0);
        TaxEngine engine = new TaxEngine(List.of(validLot, invalidLot), registry("2024-01-10", "OLD", "NEW", 1, 2));

        // The two lots would convert to 2 and 1.5 shares. The fractional lot blocks the entire split.
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class, engine::calculateTaxFull);
        assertTrue(error.getMessage().contains("fractional"));
        validLot = workingLot(engine, validLot);
        invalidLot = workingLot(engine, invalidLot);
        assertEquals(4, validLot.getQuantity());
        assertEquals(10_000, validLot.getEuroTotalPrice());
        assertTrue(validLot.getSplitAdjustments().isEmpty());
        assertEquals(3, invalidLot.getQuantity());
        assertEquals(20_000, invalidLot.getEuroTotalPrice());
        assertTrue(invalidLot.getSplitAdjustments().isEmpty());
    }

    @Test void splitRejectsQuantityOverflowWithoutAdjustingTheLot() throws Exception {
        Transaction buy = buy(2024, 1, 1, "OLD", Integer.MAX_VALUE / 2 + 1, 10_000, 0);
        TaxEngine engine = new TaxEngine(List.of(buy), registry("2024-01-10", "OLD", "NEW", 2, 1));

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class, engine::calculateTaxFull);
        assertTrue(error.getMessage().contains("oversized share quantity"));
        assertEquals(Integer.MAX_VALUE / 2 + 1, buy.getQuantity());
        assertTrue(buy.getSplitAdjustments().isEmpty());
    }

    @Test void splitRejectsAmountOverflowWithoutAdjustingAnyLot() throws Exception {
        Transaction validLot = buy(2024, 1, 1, "OLD", 2, 10_000, 1);
        Transaction invalidLot = new Transaction(true, LocalDateTime.of(2024, 1, 2, 12, 0),
                validLot.getStock(), 2, Long.MAX_VALUE / 2 + 1, Long.MAX_VALUE / 2, "", 0);
        TaxEngine engine = new TaxEngine(List.of(validLot, invalidLot), registry("2024-01-10", "OLD", "NEW", 2, 1));

        assertThrows(ArithmeticException.class, engine::calculateTaxFull);

        assertTrue(engine.reports.isEmpty());
        for (Transaction lot : engine.transactions) {
            assertEquals(2, lot.getQuantity());
            assertTrue(lot.getSplitAdjustments().isEmpty());
        }
    }

    @Test void registryRejectsMalformedRows() {
        for (String row : List.of("2024-01-10,OLD,NEW", "2024-02-30,OLD,NEW,2,1", "2024-01-10,OLD,NEW,no-ratio,1",
                "2024-01-10,OLD,NEW,0,1", "2024-01-10,OLD,NEW,NaN,1")) {
            IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> registryRows(row), row);
            assertTrue(error.getMessage().contains("Invalid corporate action row 2"), row);
        }
    }

    @Test void registryRejectsCompetingActionsForTheSameOldIsinAndDate() {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> registryRows("2024-01-10,A,B,2,1", "2024-01-10,A,C,3,1"));
        assertTrue(error.getMessage().contains("Duplicate action for 2024-01-10:A"));
    }

    @Test void registryRejectsRepeatedMigrationsFromTheSameOldIsinAcrossDates() {
        for (String target : List.of("B", "C")) {
            IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                    () -> registryRows("2024-01-10,A,B,2,1", "2024-01-15,A," + target + ",3,1"));
            assertTrue(error.getMessage().contains("Conflicting migrations for old ISIN A"));
            assertTrue(error.getMessage().contains("to " + target + " on 2024-01-15"));
            assertTrue(error.getMessage().contains("to B on 2024-01-10"));
        }
    }

    @Test void registryRejectsInPlaceSplitsOutsideTheIsinsActiveDates() {
        String migration = "2024-01-10,A,B,2,1";
        for (List<String> rows : List.of(
                List.of("2024-01-09,B,B,2,1", migration),
                List.of(migration, "2024-01-10,B,B,2,1"),
                List.of(migration, "2024-01-11,A,A,2,1"))) {
            IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                    () -> registryRows(rows.toArray(new String[0])), rows::toString);
            assertTrue(error.getMessage().contains("In-place split"), rows::toString);
            assertTrue(error.getMessage().contains("2024-01-10"), rows::toString);
        }
    }

    @Test void registryRejectsSameDayOrBackwardMigrationChainsInEitherRowOrder() {
        String incoming = "2024-01-10,A,B,2,1";
        for (String outgoing : List.of("2024-01-10,B,C,3,1", "2024-01-09,B,C,3,1")) {
            for (List<String> rows : List.of(List.of(incoming, outgoing), List.of(outgoing, incoming))) {
                IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                        () -> registryRows(rows.toArray(new String[0])));
                assertTrue(error.getMessage().contains("must follow the migration into that ISIN on 2024-01-10"));
            }
        }
    }

    @Test void independentCalculationsCanReuseOriginalTransactionsWithoutApplyingTheSplitTwice() throws Exception {
        Transaction buy = buy(2023, 12, 1, "OLD", 2, 60_000, 1);
        CorporateActionRegistry actions = registry("2024-01-10", "OLD", "NEW", 2, 1);
        Transaction sale = sell(2024, 3, 1, "NEW", 1, 50_000, 0);
        List<Transaction> transactions = List.of(buy, sale);

        for (boolean fifo : new boolean[] { false, true }) {
            TaxEngine engine = new TaxEngine(transactions, actions, fifo);
            engine.calculateTaxFull();

            SellReport report = engine.reports.get(2024).sales.get(0);
            // One split halves the 60_000 basis. One share sold at 50_000 gains 20_000 in either run.
            assertSalePortion(report, 1, 20_000);
            assertEquals(1, report.getBuyTransaction().getSplitAdjustments().size());
            assertEquals(2, buy.getQuantity());
            assertEquals(60_000, buy.getEuroTotalPrice());
            assertTrue(buy.getSplitAdjustments().isEmpty());
        }
    }

    @Test void registryRejectsACycleInAnIsinChain() {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> registryRows("2024-01-10,A,B,2,1", "2024-01-11,B,C,2,1", "2024-01-12,C,B,2,1"));
        assertTrue(error.getMessage().contains("cycle"));
    }

    @Test void engineRejectsAnAliasAlreadyAssignedToAnotherAsset() throws Exception {
        CorporateActionRegistry actions = registryRows("2024-01-10,A,B,2,1", "2024-01-11,C,D,2,1", "2024-01-12,B,D,2,1");
        TaxEngine engine = new TaxEngine(List.of(), actions);

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class, engine::calculateTaxFull);
        assertTrue(error.getMessage().contains("different existing asset"));
    }

    @Test void shareCountsExpressElevenForTenExactly() throws Exception {
        Transaction buy = buy(2024, 1, 1, "OLD", 10_000, 110_000, 1);
        CorporateActionRegistry actions = registryRows("2024-01-10,OLD,NEW,11,10");
        Transaction sale = sell(2024, 2, 12, "NEW", 11_000, 100_000, 0);
        TaxEngine engine = new TaxEngine(List.of(buy, sale), actions);

        engine.calculateTaxFull();

        buy = workingLot(engine, buy);
        // 10_000 * 11 / 10 = 11_000 shares. The new basis of 110_000 * 10 / 11 matches the sale price.
        assertEquals(11_000, buy.getQuantity());
        assertEquals(100_000, buy.getEuroTotalPrice());
        assertEquals(0, engine.reports.get(2024).getTaxableNetGains());
    }

    @Test void shareCountsExpressOneForThreeExactly() throws Exception {
        Transaction buy = buy(2024, 1, 1, "OLD", 3, 100_000, 1);
        CorporateActionRegistry actions = registryRows("2024-01-10,OLD,NEW,1,3");
        Transaction sale = sell(2024, 2, 15, "NEW", 1, 300_000, 0);
        TaxEngine engine = new TaxEngine(List.of(buy, sale), actions);

        engine.calculateTaxFull();

        buy = workingLot(engine, buy);
        // A single new share takes all 3 * 100_000 of the original basis and sells at that price.
        assertEquals(1, buy.getQuantity());
        assertEquals(300_000, buy.getTotalBasis());
        assertEquals(0, engine.reports.get(2024).getTaxableNetGains());
    }

    @Test void shareCountsMustBePositiveIntegers() {
        for (String counts : List.of("0,3", "2,0", "-2,3", "2,-3", "1.5,3", "2", "2,")) {
            IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                    () -> registryRows("2024-01-10,OLD,NEW," + counts), counts);
            assertTrue(error.getMessage().contains("Invalid corporate action row 2"), counts);
        }
    }

    @Test void partialSalesAllocateTheEntireSplitAdjustedBasis() throws Exception {
        Transaction buy = buy(2024, 1, 1, "OLD", 2, 10_000, 1);
        CorporateActionRegistry actions = registry("2024-01-10", "OLD", "NEW", 3, 2);
        Transaction firstSale = sell(2024, 2, 12, "NEW", 1, 10_000, 0);
        Transaction finalSale = sell(2024, 2, 13, "NEW", 2, 10_000, -1);
        TaxEngine engine = new TaxEngine(List.of(buy, firstSale, finalSale), actions);

        engine.calculateTaxFull();

        buy = workingLot(engine, buy);
        // The 3-for-2 split spreads 20_000 of basis over 3 shares. The displayed per-share basis truncates to 6_666.
        assertEquals(3, buy.getQuantity());
        assertEquals(6_666, buy.getEuroTotalPrice());
        assertEquals(20_000, buy.getTotalBasis());
        assertEquals(10_000, buy.getSplitAdjustments().get(0).unitBasisBefore);
        assertEquals(6_666, buy.getSplitAdjustments().get(0).unitBasisAfter);
        TaxReport report = engine.reports.get(2024);
        // First sale gains 10_000 - 6_666. The remaining basis is 20_000 - 6_666 = 13_334.
        assertSalePortion(report.sales.get(0), 1, 3_334);
        // Final sale gains 2 * 10_000 - 13_334. Together the sales use the full 20_000 basis.
        assertSalePortion(report.sales.get(1), 2, 6_666);
        assertEquals(10_000, report.getTaxableNetGains());
    }

    @Test void splitDoesNotCreateReportWithoutTrades() throws Exception {
        TaxEngine engine = new TaxEngine(List.of(), registry("2024-01-10", "OLD", "NEW", 4, 1));
        engine.calculateTaxFull();
        assertTrue(engine.reports.isEmpty());
    }

    @Test void sequentialSplitsResolveAliasChainAndAdjustLotOncePerAction() throws Exception {
        Transaction buy = buy(2024, 1, 1, "A", 10, 100_000, 1);
        CorporateActionRegistry actions = registryRows(
                "2024-01-10,A,B,2,1",
                "2024-01-20,B,C,3,1");
        Transaction sell = sell(2024, 2, 21, "C", 20, 30_000, 0);

        TaxEngine engine = new TaxEngine(List.of(buy, sell), actions);
        engine.calculateTaxFull();

        buy = workingLot(engine, buy);
        // 10 * 2 * 3 = 60 shares with the original 1_000_000 basis. Per-share basis truncates to 16_666.
        assertEquals(60, buy.getQuantity());
        assertEquals(16_666, buy.getEuroTotalPrice());
        assertEquals(2, buy.getSplitAdjustments().size());
        assertEquals("A", buy.getSplitAdjustments().get(0).oldIsin);
        assertEquals("B", buy.getSplitAdjustments().get(0).newIsin);
        assertEquals(10, buy.getSplitAdjustments().get(0).quantityBefore);
        assertEquals(20, buy.getSplitAdjustments().get(0).quantityAfter);
        assertEquals("B", buy.getSplitAdjustments().get(1).oldIsin);
        assertEquals("C", buy.getSplitAdjustments().get(1).newIsin);
        assertEquals(20, buy.getSplitAdjustments().get(1).quantityBefore);
        assertEquals(60, buy.getSplitAdjustments().get(1).quantityAfter);
        // The 20 shares sold use 333_333 of basis (1_000_000 * 20 / 60, truncated). Gain is 600_000 - 333_333.
        assertEquals(266_667, engine.reports.get(2024).sales.get(0).getNetGains());
    }

    @Test void independentSplitsDoNotAffectEachOtherOrOrdinaryTrades() throws Exception {
        Transaction buyA = buy(2024, 1, 1, "A", 10, 20_000, 5);
        Transaction buyB = buy(2024, 1, 2, "B", 6, 30_000, 4);
        Transaction buyC = buy(2024, 1, 3, "C", 5, 5_000, 3);
        CorporateActionRegistry actions = registryRows(
                "2024-01-10,A,A2,2,1",
                "2024-01-15,B,B2,3,1");
        Transaction sellC = sell(2024, 2, 5, "C", 5, 7_000, 0);
        Transaction sellA = sell(2024, 2, 12, "A2", 10, 15_000, 2);
        Transaction sellB = sell(2024, 2, 16, "B2", 6, 12_000, 1);

        TaxEngine engine = new TaxEngine(List.of(buyA, buyB, buyC, sellC, sellA, sellB), actions);
        engine.calculateTaxFull();

        buyA = workingLot(engine, buyA);
        buyB = workingLot(engine, buyB);
        buyC = workingLot(engine, buyC);
        assertEquals(20, buyA.getQuantity());
        assertEquals(10_000, buyA.getEuroTotalPrice());
        assertEquals(1, buyA.getSplitAdjustments().size());
        assertEquals(18, buyB.getQuantity());
        assertEquals(10_000, buyB.getEuroTotalPrice());
        assertEquals(1, buyB.getSplitAdjustments().size());
        assertEquals(5, buyC.getQuantity());
        assertTrue(buyC.getSplitAdjustments().isEmpty());
        // The sales are C, A2, then B2 by date. Their gains are 5 * (7_000 - 5_000),
        // 10 * (15_000 - 10_000), and 6 * (12_000 - 10_000), respectively.
        assertEquals(10_000, engine.reports.get(2024).sales.get(0).getNetGains());
        assertEquals(50_000, engine.reports.get(2024).sales.get(1).getNetGains());
        assertEquals(12_000, engine.reports.get(2024).sales.get(2).getNetGains());
    }
}
