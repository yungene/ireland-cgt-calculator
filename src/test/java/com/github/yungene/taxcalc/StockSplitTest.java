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

    private static int totalSoldQuantity(List<SellReport> sales) {
        return sales.stream().mapToInt(SellReport::getSoldQuantity).sum();
    }

    private static long totalBasis(List<SellReport> sales) {
        return sales.stream().mapToLong(SellReport::getBasis).sum();
    }

    @Test void fourForOnePreservesAcquisitionAndMatchesAcrossIsins() throws Exception {
        Transaction buy = buy(2024, 1, 1, "OLD", 80, 104_960, 1);
        CorporateActionRegistry actions = registry("2024-01-10", "OLD", "NEW", 4, 1);
        Transaction sell = sell(2024, 2, 11, "NEW", 100, 30_000, 0);
        Transaction sellRemainder = sell(2024, 2, 12, "NEW", 220, 30_000, -1);
        TaxEngine engine = new TaxEngine(List.of(buy, sell, sellRemainder), actions);
        engine.calculateTaxFull();
        List<SellReport> sales = engine.reports.get(2024).sales;
        assertEquals(2, sales.size());
        SellReport firstDisposal = sales.get(0);
        OpenLot.Match match = firstDisposal.getMatchedPurchase();
        assertSame(buy, match.source);
        // 80 * 4
        assertEquals(320, totalSoldQuantity(sales));
        // 104_960 / 4
        assertEquals(26_240, match.netUnitPrice);
        assertEquals(80L * 104_960, totalBasis(sales));
        // 100 * (30_000 - 26_240)
        assertEquals(376_000, firstDisposal.getNetGains());
        // 220 * (30_000 - 26_240) for the rest of the lot.
        assertEquals(827_200, sales.get(1).getNetGains());
        assertEquals(1, match.splitAdjustments.size());
        StockSplitAdjustment adjustment = match.splitAdjustments.get(0);
        assertEquals(LocalDate.of(2024, 1, 10), adjustment.effectiveDate);
        assertEquals("OLD", adjustment.oldIsin);
        assertEquals("NEW", adjustment.newIsin);
        assertEquals("4:1", adjustment.ratio.toString());
        assertEquals(80, adjustment.quantityBefore);
        assertEquals(320, adjustment.quantityAfter);
        assertEquals(104_960, adjustment.unitBasisBefore);
        assertEquals(26_240, adjustment.unitBasisAfter);
        assertTrue(match.toString().contains(adjustment.toString()));
        assertTrue(firstDisposal.toString().contains(adjustment.toString()));
    }

    @Test void sameDayTradesUsePostSplitUnitsAndPreviousDaySaleIsNotAdjusted() throws Exception {
        Transaction buy = buy(2024, 1, 1, "OLD", 8, 80_000, 1);
        Transaction priorSell = sell(2024, 1, 9, "OLD", 2, 200_000, 2);
        CorporateActionRegistry actions = registry("2024-01-10", "OLD", "NEW", 2, 1);
        Transaction sameDaySell = sell(2024, 1, 10, "NEW", 4, 100_000, 0);
        TaxEngine engine = new TaxEngine(List.of(buy, priorSell, sameDaySell), actions);
        engine.calculateTaxFull();
        TaxReport report = engine.reports.get(2024);
        List<SellReport> sales = report.sales;
        assertEquals(2, sales.size());
        SellReport beforeSplit = sales.get(0);
        SellReport afterSplit = sales.get(1);
        // January 9 uses pre-split prices. 2 * (200_000 - 80_000) = 240_000.
        assertEquals(24 * 10_000L, beforeSplit.getNetGains());
        // January 10 uses the halved basis. 4 * (100_000 - 40_000) = 240_000.
        assertEquals(24 * 10_000L, afterSplit.getNetGains());
        assertEquals(48 * 10_000L, report.getTaxableNetGains());
        assertTrue(beforeSplit.getMatchedPurchase().splitAdjustments.isEmpty());
        StockSplitAdjustment adjustment = afterSplit.getMatchedPurchase().splitAdjustments.get(0);
        assertEquals(6, adjustment.quantityBefore);
        assertEquals(12, adjustment.quantityAfter);
        assertEquals(8, buy.getQuantity());
        assertEquals(-640_000, buy.getNetAmountEur());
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

        TaxReport report = engine.reports.get(2024);
        SellReport disposal = report.sales.get(0);
        OpenLot.Match match = disposal.getMatchedPurchase();
        // The actions in date order multiply the count by 2, 3, 1, and 2.
        assertEquals(120, match.quantity);
        // The original 10 * 120_000 basis is spread over 120 shares, matching the 10_000 sale price.
        assertEquals(1_200_000, disposal.getBasis());
        assertEquals(LocalDateTime.of(2024, 1, 1, 12, 0), match.source.getDatetime());
        assertEquals(4, match.splitAdjustments.size());
        assertEquals(120, match.splitAdjustments.get(3).quantityAfter);
        assertEquals(0, report.getTaxableNetGains());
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
        TaxReport report = engine.reports.get(2024);
        // January 20 is 19 days after the January purchase. That lot takes priority over December's lot.
        Transaction sourcePurchase = report.sales.get(0).getSourcePurchase();
        assertEquals(buy.getDatetime(), sourcePurchase.getDatetime());
        // The split halves the basis per share. 20 * (80_000 - 50_000) = 600_000.
        assertEquals(600_000, report.getTaxableNetGains());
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
        TaxReport report = engine.reports.get(2024);
        // January 30 is 29 days after the January purchase. The split preserves that acquisition date.
        Transaction sourcePurchase = report.sales.get(0).getSourcePurchase();
        assertEquals(olderBuy.getDatetime(), sourcePurchase.getDatetime());
        // Both purchases are outside the window, so FIFO takes December's lot. 20 * (80_000 - 60_000) = 400_000.
        assertEquals(400_000, report.getTaxableNetGains());
    }

    @Test void buyOnSplitDateUsesPostSplitUnits() throws Exception {
        Transaction preSplitBuy = buy(2024, 1, 1, "OLD", 10, 100_000, 2);
        CorporateActionRegistry actions = registry("2024-01-10", "OLD", "NEW", 2, 1);
        Transaction effectiveDateBuy = buy(2024, 1, 10, "NEW", 5, 30_000, 1);
        Transaction sell = sell(2024, 2, 12, "NEW", 25, 20_000, 0);
        TaxEngine engine = new TaxEngine(List.of(preSplitBuy, effectiveDateBuy, sell), actions);
        engine.calculateTaxFull();
        List<SellReport> sales = engine.reports.get(2024).sales;
        assertEquals(2, sales.size());
        SellReport olderDisposal = sales.get(0);
        SellReport effectiveDateDisposal = sales.get(1);
        OpenLot.Match olderMatch = olderDisposal.getMatchedPurchase();
        OpenLot.Match effectiveDateMatch = effectiveDateDisposal.getMatchedPurchase();
        assertSame(preSplitBuy, olderMatch.source);
        assertSame(effectiveDateBuy, effectiveDateMatch.source);
        assertEquals(20, olderMatch.quantity);
        assertEquals(5, effectiveDateMatch.quantity);
        assertEquals(20, olderMatch.splitAdjustments.get(0).quantityAfter);
        assertTrue(effectiveDateMatch.splitAdjustments.isEmpty());
        // The older lot doubles to 20 shares at 50_000. The effective-date lot stays at 5 shares at 30_000.
        // Losses are 20 * (20_000 - 50_000) and 5 * (20_000 - 30_000).
        assertEquals(-600_000, olderDisposal.getNetGains());
        assertEquals(-50_000, effectiveDateDisposal.getNetGains());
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
        SellReport midnightMatch = sales.get(0);
        SellReport olderMatch = sales.get(1);
        // Sequence puts the midnight buy before the sale. Its 2 shares gain 2 * (60_000 - 30_000).
        assertSalePortion(midnightMatch, 2, 60_000);
        assertEquals(midnightBuy.getSeqNum(), midnightMatch.getSourcePurchase().getSeqNum());
        // The other 8 shares come from the older lot, doubled by the split. Gain is 8 * (60_000 - 50_000).
        assertSalePortion(olderMatch, 8, 80_000);
        assertEquals(originalBuy.getSeqNum(), olderMatch.getSourcePurchase().getSeqNum());
        assertEquals(2, midnightBuy.getQuantity());
        assertTrue(midnightMatch.getMatchedPurchase().splitAdjustments.isEmpty());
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
        Transaction sourcePurchase = engine.reports.get(2024).sales.get(0).getSourcePurchase();
        assertEquals(buy.getDatetime(), sourcePurchase.getDatetime());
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

        TaxReport report = engine.reports.get(2024);
        // February 7 is day 29, so the full loss of 10 * (50_000 - 100_000) remains allowable.
        assertSalePortion(report.sales.get(0), 10, -500_000);
        assertEquals(-500_000, report.getTaxableNetGains());
    }

    @Test void profitableSaleDoesNotTriggerCrossSplitBuybackError() throws Exception {
        Transaction buy = buy(2023, 12, 1, "OLD", 2, 100_000, 2);
        Transaction profit = sell(2024, 1, 8, "OLD", 1, 150_000, 1);
        CorporateActionRegistry actions = registry("2024-01-10", "OLD", "NEW", 2, 1);
        Transaction buyback = buy(2024, 1, 15, "NEW", 2, 25_000, 0);
        TaxEngine engine = new TaxEngine(List.of(buy, profit, buyback), actions);

        engine.calculateTaxFull();

        TaxReport report = engine.reports.get(2024);
        // The sale predates the split and gains 1 * (150_000 - 100_000).
        assertSalePortion(report.sales.get(0), 1, 50_000);
        assertEquals(50_000, report.getTaxableNetGains());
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
        List<SellReport> sales = report.sales;
        assertEquals(3, sales.size());
        // The first sale nets 20_000 from (160_000 - 200_000) + (160_000 - 100_000).
        assertSalePortion(sales.get(0), 1, -40_000);
        assertSalePortion(sales.get(1), 1, 60_000);
        // The one-share buyback covers the later loss of 50_000 - 100_000.
        assertSalePortion(sales.get(2), 1, -50_000);
        assertEquals(20_000, report.getTaxableNetGains());
    }

    @Test void aBuybackBeforeTheSplitCanCoverTheEntireLoss() throws Exception {
        Transaction buy = buy(2023, 12, 1, "OLD", 4, 100_000, 3);
        Transaction loss = sell(2024, 1, 8, "OLD", 2, 50_000, 2);
        Transaction beforeSplit = buy(2024, 1, 9, "OLD", 4, 30_000, 1);
        CorporateActionRegistry actions = registry("2024-01-10", "OLD", "NEW", 2, 1);
        Transaction afterSplit = buy(2024, 1, 15, "NEW", 2, 25_000, 0);
        // Sell the full adjusted buyback lot at cost to verify how many shares entered inventory.
        Transaction saleOfBuyback = sell(2024, 1, 10, "NEW", 8, 15_000, -1);
        TaxEngine engine = new TaxEngine(List.of(buy, loss, beforeSplit, afterSplit, saleOfBuyback), actions);

        engine.calculateTaxFull();

        TaxReport report = engine.reports.get(2024);
        List<SellReport> sales = report.sales;
        assertEquals(2, sales.size());
        // Two shares from the January 9 buyback cover the entire loss of 2 * (50_000 - 100_000).
        assertSalePortion(sales.get(0), 2, -100_000);
        assertEquals(0, report.getTaxableNetGains());
        // The full buyback lot doubles from 4 to 8 shares and keeps its 4 * 30_000 basis.
        SellReport buybackDisposal = sales.get(1);
        assertSalePortion(buybackDisposal, 8, 0);
        assertSame(beforeSplit, buybackDisposal.getSourcePurchase());
        assertEquals(120_000, buybackDisposal.getBasis());
        assertEquals(8, buybackDisposal.getMatchedPurchase().splitAdjustments.get(0).quantityAfter);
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
        List<SellReport> sales = report.sales;
        assertEquals(1, sales.size());
        // The split cuts basis to 50_000 per share. The buyback restricts 6/8 of the 200_000 loss.
        assertSalePortion(sales.get(0), 8, -200_000);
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
        List<SellReport> sales = report.sales;
        assertEquals(2, sales.size());
        // The first sale claims all 5 buyback shares. Its loss is 5 * (60_000 - 100_000).
        assertSalePortion(sales.get(0), 5, -200_000);
        // The second sale has no buyback shares left, so its loss of 5 * (50_000 - 100_000) counts.
        assertSalePortion(sales.get(1), 5, -250_000);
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
        assertEquals(quantity, sale.getSoldQuantity());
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

        TaxReport report = engine.reports.get(2024);
        List<SellReport> sales = report.sales;
        assertEquals(1, sales.size());
        SellReport disposal = sales.get(0);
        OpenLot.Match match = disposal.getMatchedPurchase();
        // One new share takes the entire 4 * 40_000 basis. Selling at 200_000 gains 40_000.
        assertEquals(1, match.quantity);
        assertEquals(160_000, match.netUnitPrice);
        assertEquals(1, match.splitAdjustments.size());
        assertEquals(1, match.splitAdjustments.get(0).quantityAfter);
        assertSalePortion(disposal, 1, 40_000);
        assertEquals(40_000, report.getTaxableNetGains());
    }

    @Test void failingSplitLeavesEveryLotUnchanged() throws Exception {
        Transaction validBuy = buy(2024, 1, 1, "OLD", 4, 10_000, 1);
        Transaction invalidBuy = buy(2024, 1, 2, "OLD", 3, 20_000, 0);
        StockState state = inventory(validBuy, invalidBuy);
        CorporateAction action = registry("2024-01-10", "OLD", "NEW", 1, 2).getActions().get(0);

        // The two lots would convert to 2 and 1.5 shares. The fractional lot blocks the entire split.
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> state.applySplit(action));
        assertTrue(error.getMessage().contains("fractional"));
        assertUnadjusted(state.fourWeeksBuys.getFirst(), validBuy);
        assertUnadjusted(state.fourWeeksBuys.getLast(), invalidBuy);
    }

    @Test void splitRejectsQuantityOverflowWithoutAdjustingTheLot() throws Exception {
        Transaction buy = buy(2024, 1, 1, "OLD", Integer.MAX_VALUE / 2 + 1, 10_000, 0);
        CorporateActionRegistry actions = registry("2024-01-10", "OLD", "NEW", 2, 1);
        TaxEngine engine = new TaxEngine(List.of(buy), actions);

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class, engine::calculateTaxFull);
        assertTrue(error.getMessage().contains("oversized share quantity"));
        assertEquals(Integer.MAX_VALUE / 2 + 1, buy.getQuantity());
        assertTrue(engine.reports.isEmpty());

        OpenLot lot = new OpenLot(buy);
        CorporateAction split = actions.getActions().get(0);
        assertThrows(IllegalArgumentException.class, () -> lot.applySplit(split));
        assertUnadjusted(lot, buy);
    }

    @Test void splitRejectsAmountOverflowWithoutAdjustingAnyLot() throws Exception {
        Transaction validBuy = buy(2024, 1, 1, "OLD", 2, 10_000, 1);
        Transaction invalidBuy = new Transaction(true, LocalDateTime.of(2024, 1, 2, 12, 0),
                validBuy.getStock(), 2, Long.MAX_VALUE / 2 + 1, Long.MAX_VALUE / 2, "", 0);
        CorporateActionRegistry actions = registry("2024-01-10", "OLD", "NEW", 2, 1);
        TaxEngine engine = new TaxEngine(List.of(validBuy, invalidBuy), actions);

        assertThrows(ArithmeticException.class, engine::calculateTaxFull);
        assertTrue(engine.reports.isEmpty());

        StockState state = inventory(validBuy, invalidBuy);
        CorporateAction action = actions.getActions().get(0);
        assertThrows(ArithmeticException.class, () -> state.applySplit(action));

        assertUnadjusted(state.fourWeeksBuys.getFirst(), validBuy);
        assertUnadjusted(state.fourWeeksBuys.getLast(), invalidBuy);
    }

    private static StockState inventory(Transaction first, Transaction second) {
        StockState state = new StockState(first.getStock().getIsin());
        state.addFutureBuy(first);
        state.addFutureBuy(second);
        state.syncQueues(second);
        return state;
    }

    private static void assertUnadjusted(OpenLot lot, Transaction purchase) {
        assertEquals(purchase.getQuantity(), lot.getQuantity());
        OpenLot.Match match = lot.take(lot.getQuantity());
        assertSame(purchase, match.source);
        assertEquals(purchase.getNetAmountEur(), match.netAmount);
        assertEquals(purchase.getEuroTotalPrice(), match.netUnitPrice);
        assertTrue(match.splitAdjustments.isEmpty());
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
            assertEquals(1, report.getMatchedPurchase().splitAdjustments.size());
            assertEquals(2, buy.getQuantity());
            assertEquals(60_000, buy.getEuroTotalPrice());
            assertEquals(-120_000, buy.getNetAmountEur());
            assertSame(buy, report.getSourcePurchase());
        }
    }

    @Test void tradesCanBeReusedAfterAFailedSplitFollowingAPartialSale() throws Exception {
        Transaction buy = buy(2024, 1, 1, "OLD", 10, 1_000_000, 2);
        Transaction partialSale = sell(2024, 2, 5, "OLD", 3, 1_000_000, 1);
        Transaction finalSale = sell(2024, 5, 15, "NEW", 14, 500_000, 0);
        List<Transaction> trades = List.of(finalSale, partialSale, buy);
        String firstSplit = "2024-02-15,OLD,NEW,2,1";
        TaxEngine failed = new TaxEngine(trades, registryRows(firstSplit, "2024-03-01,NEW,NEW,1,3"));

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class, failed::calculateTaxFull);
        assertTrue(error.getMessage().contains("fractional"));
        assertTrue(failed.reports.isEmpty());

        TaxEngine engine = new TaxEngine(trades, registryRows(firstSplit));
        engine.calculateTaxFull();

        TaxReport report = engine.reports.get(2024);
        List<SellReport> sales = report.sales;
        assertEquals(2, sales.size());
        SellReport partialDisposal = sales.get(0);
        SellReport finalDisposal = sales.get(1);
        assertEquals(3_000_000, partialDisposal.getBasis());
        assertEquals(7_000_000, finalDisposal.getBasis());
        assertEquals(0, report.getTaxableNetGains());
        assertTrue(partialDisposal.getMatchedPurchase().splitAdjustments.isEmpty());
        StockSplitAdjustment split = finalDisposal.getMatchedPurchase().splitAdjustments.get(0);
        assertEquals(7, split.quantityBefore);
        assertEquals(14, split.quantityAfter);
        assertSame(buy, finalDisposal.getSourcePurchase());
        assertEquals(10, buy.getQuantity());
        assertEquals(-10_000_000, buy.getNetAmountEur());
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

        TaxReport report = engine.reports.get(2024);
        OpenLot.Match match = report.sales.get(0).getMatchedPurchase();
        // 10_000 * 11 / 10 = 11_000 shares. The new basis of 110_000 * 10 / 11 matches the sale price.
        assertEquals(11_000, match.quantity);
        assertEquals(100_000, match.netUnitPrice);
        assertEquals(11_000, match.splitAdjustments.get(0).quantityAfter);
        assertEquals(0, report.getTaxableNetGains());
    }

    @Test void shareCountsExpressOneForThreeExactly() throws Exception {
        Transaction buy = buy(2024, 1, 1, "OLD", 3, 100_000, 1);
        CorporateActionRegistry actions = registryRows("2024-01-10,OLD,NEW,1,3");
        Transaction sale = sell(2024, 2, 15, "NEW", 1, 300_000, 0);
        TaxEngine engine = new TaxEngine(List.of(buy, sale), actions);

        engine.calculateTaxFull();

        TaxReport report = engine.reports.get(2024);
        SellReport disposal = report.sales.get(0);
        // A single new share takes all 3 * 100_000 of the original basis and sells at that price.
        assertEquals(1, disposal.getSoldQuantity());
        assertEquals(300_000, disposal.getBasis());
        assertEquals(1, disposal.getMatchedPurchase().splitAdjustments.get(0).quantityAfter);
        assertEquals(0, report.getTaxableNetGains());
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

        TaxReport report = engine.reports.get(2024);
        List<SellReport> sales = report.sales;
        SellReport firstDisposal = sales.get(0);
        OpenLot.Match match = firstDisposal.getMatchedPurchase();
        // The 3-for-2 split spreads 20_000 of basis over 3 shares. The displayed per-share basis truncates to 6_666.
        assertEquals(3, match.splitAdjustments.get(0).quantityAfter);
        assertEquals(6_666, match.netUnitPrice);
        assertEquals(20_000, totalBasis(sales));
        assertEquals(10_000, match.splitAdjustments.get(0).unitBasisBefore);
        assertEquals(6_666, match.splitAdjustments.get(0).unitBasisAfter);
        // First sale gains 10_000 - 6_666. The remaining basis is 20_000 - 6_666 = 13_334.
        assertSalePortion(firstDisposal, 1, 3_334);
        // Final sale gains 2 * 10_000 - 13_334. Together the sales use the full 20_000 basis.
        assertSalePortion(sales.get(1), 2, 6_666);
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

        SellReport disposal = engine.reports.get(2024).sales.get(0);
        OpenLot.Match match = disposal.getMatchedPurchase();
        // 10 * 2 * 3 = 60 shares with the original 1_000_000 basis. Per-share basis truncates to 16_666.
        assertEquals(2, match.splitAdjustments.size());
        assertEquals("A", match.splitAdjustments.get(0).oldIsin);
        assertEquals("B", match.splitAdjustments.get(0).newIsin);
        assertEquals(10, match.splitAdjustments.get(0).quantityBefore);
        assertEquals(20, match.splitAdjustments.get(0).quantityAfter);
        assertEquals("B", match.splitAdjustments.get(1).oldIsin);
        assertEquals("C", match.splitAdjustments.get(1).newIsin);
        assertEquals(20, match.splitAdjustments.get(1).quantityBefore);
        assertEquals(60, match.splitAdjustments.get(1).quantityAfter);
        assertEquals(16_666, match.splitAdjustments.get(1).unitBasisAfter);
        // The 20 shares sold use 333_333 of basis (1_000_000 * 20 / 60, truncated). Gain is 600_000 - 333_333.
        assertEquals(266_667, disposal.getNetGains());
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

        List<SellReport> sales = engine.reports.get(2024).sales;
        SellReport disposalC = sales.get(0);
        SellReport disposalA = sales.get(1);
        SellReport disposalB = sales.get(2);
        OpenLot.Match matchC = disposalC.getMatchedPurchase();
        OpenLot.Match matchA = disposalA.getMatchedPurchase();
        OpenLot.Match matchB = disposalB.getMatchedPurchase();
        assertEquals(10_000, matchA.netUnitPrice);
        assertEquals(1, matchA.splitAdjustments.size());
        assertEquals(20, matchA.splitAdjustments.get(0).quantityAfter);
        assertEquals(10_000, matchB.netUnitPrice);
        assertEquals(1, matchB.splitAdjustments.size());
        assertEquals(18, matchB.splitAdjustments.get(0).quantityAfter);
        assertEquals(5, matchC.quantity);
        assertTrue(matchC.splitAdjustments.isEmpty());
        // The sales are C, A2, then B2 by date. Their gains are 5 * (7_000 - 5_000),
        // 10 * (15_000 - 10_000), and 6 * (12_000 - 10_000), respectively.
        assertEquals(10_000, disposalC.getNetGains());
        assertEquals(50_000, disposalA.getNetGains());
        assertEquals(12_000, disposalB.getNetGains());
    }
}
