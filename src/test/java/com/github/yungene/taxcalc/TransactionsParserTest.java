package com.github.yungene.taxcalc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertIterableEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.StringReader;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;


public class TransactionsParserTest {
	
	final static String csvHeader = "Date,Time,Product,ISIN,Reference exchange,Venue,Quantity,Price,,Local value,,Value EUR,Exchange rate,AutoFX Fee,Transaction and/or third party fees EUR,Total EUR,Order ID,";

	String newLineSep;

	@TempDir
	Path tempDir;
	
	@BeforeEach
	public void setUp() {
		this.newLineSep = System.getProperty("line.separator");
	}
	
	@Test
	public void testParseCsvSingleLineBuy() throws IOException {
		var tx1 = new Transaction(true, LocalDateTime.of(2022, 8, 8, 12, 0),
				new Stock("RYANAIR HOLDINGS PLC", "IE00BYTBXV33"), 20, 120600L, 121850L,
				"a28e99c3-4321-1234-88ec-b20fcbef968a", 0);
		var parser = new TransactionsParser();
		String singleLineInput = String.join(
				newLineSep,
				csvHeader,
				"08-08-2022,12:00,RYANAIR HOLDINGS PLC,IE00BYTBXV33,IRL,XMSM,20,12.0600,EUR,-241.20,EUR,-241.20,,0,-2.50,-243.70,a28e99c3-4321-1234-88ec-b20fcbef968a"
				);
		List<Transaction> txsOut = parser.parseCsv(new StringReader(singleLineInput));
		assertEquals(1, txsOut.size());
		assertEquals(tx1, txsOut.get(0));
	}
	
	@Test
	public void testParseCsvSingleLineBuyDollars() throws IOException {
		var tx1 = new Transaction(
				true,
				LocalDateTime.of(2023, 10, 8, 12, 12),
				new Stock("BERKSHIRE HATHAWAY INC", "US0846707026"),
				2,
				653_37_00L/2,
				655_37_00L/2,
				"500c21cf-4321-1234-88ec-b20fcbef968a",
				0
				);
		var parser = new TransactionsParser();
		String singleLineInput = String.join(
				newLineSep,
				csvHeader,
				"08-10-2023,12:12,BERKSHIRE HATHAWAY INC,US0846707026,NSY,SOHO,2,349.5500,USD,-699.10,USD,-653.37,1.0700,0,-2.00,-655.37,500c21cf-4321-1234-88ec-b20fcbef968a"
				);
		List<Transaction> txsOut = parser.parseCsv(new StringReader(singleLineInput));
		assertEquals(1, txsOut.size());
		assertEquals(tx1, txsOut.get(0));
	}

	@Test
	public void testParseCsvSingleLineSellGBX() throws IOException {
		var tx1 = new Transaction(
				false,
				LocalDateTime.of(2023, 4, 11, 14, 5),
				new Stock("F&C INVESTMENT TRUST PLC", "GB0003466074"),
				70,
				104_804, // EUR 10.4804 gross per share, truncated to four decimal places.
				104_104,
				728_73_00,
				"f0eda334-4321-1234-88ec-b20fcbef968a",
				0
				);
		var parser = new TransactionsParser();
		String singleLineInput = String.join(
				newLineSep,
				csvHeader,
				"11-04-2023,14:05,F&C INVESTMENT TRUST PLC,GB0003466074,LSE,MESI,-70,899.0000,GBX,62930.00,GBX,733.63,85.7795,0,-4.90,728.73,f0eda334-4321-1234-88ec-b20fcbef968a"
				);
		List<Transaction> txsOut = parser.parseCsv(new StringReader(singleLineInput));
		assertEquals(1, txsOut.size());
		assertEquals(tx1, txsOut.get(0));
	}
	
	@Test
	public void testParseCsvSingleLineBuyNoFees() throws IOException {
		var tx1 = new Transaction(true, LocalDateTime.of(2022, 8, 8, 12, 0),
				new Stock("RYANAIR HOLDINGS PLC", "IE00BYTBXV33"), 20, 120600L, 120600L,
				"a28e99c3-4321-1234-88ec-b20fcbef968a", 0);
		var parser = new TransactionsParser();
		String singleLineInput = String.join(
				newLineSep,
				csvHeader,
				"08-08-2022,12:00,RYANAIR HOLDINGS PLC,IE00BYTBXV33,IRL,XMSM,20,12.0600,EUR,-241.20,EUR,-241.20,,0,,-241.20,a28e99c3-4321-1234-88ec-b20fcbef968a"
				);
		List<Transaction> txsOut = parser.parseCsv(new StringReader(singleLineInput));
		assertEquals(1, txsOut.size());
		assertEquals(tx1, txsOut.get(0));
	}

	// TODO: split the test into parser test and engine test
	@Test
	void feesCanTurnSaleProceedsIntoAnOutflow() throws IOException {
		// Selling two shares brings in EUR 1.00 before EUR 1.10006 in fees, leaving a net payment of EUR 0.10006.
		String rows = String.join(newLineSep, csvHeader,
				"09-01-2024,12:00,Example,ISIN,IRL,XMSM,-2,0.50,EUR,1,EUR,1,,0,-1.10006,-0.10006,sale",
				"01-12-2023,12:00,Example,ISIN,IRL,XMSM,1,1,EUR,-1,EUR,-1,,0,0,-1,buy2",
				"01-11-2023,12:00,Example,ISIN,IRL,XMSM,1,1,EUR,-1,EUR,-1,,0,0,-1,buy1");
		List<Transaction> trades = new TransactionsParser().parseCsv(new StringReader(rows));
		Transaction sale = trades.get(0);
		// The share quantity still identifies a sale. The net total rounds to EUR -0.1001,
		// and the displayed per-share magnitude truncates to EUR 0.0500.
		assertTrue(sale.isSell());
		assertEquals(-1_001, sale.getNetAmountEur());
		assertEquals(500, sale.getEuroTotalPrice());

		TaxEngine engine = new TaxEngine(trades);
		engine.calculateTaxFull();

		TaxReport report = engine.reports.get(2024);
		// Each match consumes one EUR 1.00 purchase. The second match takes the extra EUR 0.0001 of outflow.
		assertEquals(-500, report.sales.get(0).getProceeds());
		assertEquals(-501, report.sales.get(1).getProceeds());
		assertEquals(-1_001, report.getTotalSales());
		// Subtract EUR 2.00 of purchase basis from the negative proceeds to get a EUR 2.1001 loss.
		assertEquals(-21_001, report.getTaxableNetGains());
		assertTrue(report.prettyPrint().contains("After fees EUR -0.0500/share"));
	}

	@Test
	void rejectsBrokerTotalOutsideLongRange() {
		String rows = String.join(newLineSep, csvHeader,
				"09-01-2024,12:00,Example,ISIN,IRL,XMSM,-1,1,EUR,1,EUR,1,,0,0,922337203685477.5808,sale");

		assertThrows(ArithmeticException.class, () -> new TransactionsParser().parseCsv(new StringReader(rows)));
	}

	@Test
	void feeInclusiveAmountsReconcileAcrossLotsAndAPartialBuyback() throws IOException {
		// The January sale brings in EUR 19.50 gross and EUR 18.0001 after fees. One share is bought back six days later.
		String rows = String.join(newLineSep, csvHeader,
				"15-03-2024,12:00,Example,ISIN,IRL,XMSM,-1,9.0001,EUR,9.0001,EUR,9.0001,,0,0,9.0001,final-sale",
				"15-01-2024,12:00,Example,ISIN,IRL,XMSM,1,4,EUR,-4,EUR,-4,,0,0,-4,buyback",
				"09-01-2024,12:00,Example,ISIN,IRL,XMSM,-3,6.50,EUR,19.50,EUR,19.50,,0,-1.4999,18.0001,sale",
				"01-12-2023,12:00,Example,ISIN,IRL,XMSM,3,8.50,EUR,-25.50,EUR,-25.50,,0,-1.5002,-27.0002,buy2",
				"01-11-2023,12:00,Example,ISIN,IRL,XMSM,1,4.50,EUR,-4.50,EUR,-4.50,,0,-0.50,-5,buy1");
		List<Transaction> trades = new TransactionsParser().parseCsv(new StringReader(rows));
		// The December lot costs EUR 27.0002 after fees, including the EUR 0.0002 beyond whole cents.
		assertEquals(-270_002, trades.get(3).getNetAmountEur());
		TaxEngine engine = new TaxEngine(trades);

		engine.calculateTaxFull();

		TaxReport report = engine.reports.get(2024);
		assertEquals(3, report.sales.size());
		SellReport firstMatch = report.sales.get(0);
		SellReport secondMatch = report.sales.get(1);
		SellReport finalMatch = report.sales.get(2);

		// FIFO takes one share from the November lot first. One third of the sale proceeds truncates to EUR 6.0000.
		assertEquals(60_000, firstMatch.getProceeds());
		assertEquals(50_000, firstMatch.getBasis());
		// The next two shares receive the remaining EUR 12.0001 in proceeds. Two thirds of the December cost
		// truncates to EUR 18.0001 of basis.
		assertEquals(120_001, secondMatch.getProceeds());
		assertEquals(180_001, secondMatch.getBasis());

		// By March the December purchase and January buyback are both outside the recent-purchase window.
		// FIFO sells the December lot's last share first.
		// Its remaining EUR 9.0001 of basis exactly matches the March sale proceeds.
		assertEquals("buy2", finalMatch.getSourcePurchase().getOrderId());
		assertEquals(90_001, finalMatch.getBasis());
		assertEquals(0, finalMatch.getNetGains());
		// Annual proceeds are EUR 18.0001 in January plus EUR 9.0001 in March.
		assertEquals(270_002, report.getTotalSales());

		// The January matches gain EUR 1.0000 and lose EUR 6.0000. The buyback restricts one third of the EUR 5.0000 net
		// loss, rounded up to EUR 1.6667. One restriction leaves EUR 3.3333 of allowable loss.
		assertEquals(-33_333, report.getTaxableNetGains());
		String output = report.prettyPrint();
		String details = output.substring(output.indexOf("Sale details"));
		String januarySale = details.substring(0, details.indexOf("  Sale 2  "));
		assertTrue(januarySale.contains("Four-week buyback  1 of 3 shares"), output);
		assertTrue(januarySale.contains("Restricted loss EUR 1.6667"), output);
		assertEquals(1, output.split("Restricted loss", -1).length - 1);
	}
	
	@Test
	public void testParseCsvMultiLine() throws IOException {
		var tx1 = new Transaction(
				true,
				LocalDateTime.of(2023, 10, 8, 12, 12),
				new Stock("BERKSHIRE HATHAWAY INC", "US0846707026"),
				2,
				653_37_00L/2,
				655_37_00L/2,
				"500c21cf-4321-1234-88ec-b20fcbef968a",
				0
				);
		var tx2 = new Transaction(
				false,
				LocalDateTime.of(2023, 4, 11, 14, 5),
				new Stock("F&C INVESTMENT TRUST PLC", "GB0003466074"),
				70,
				104_804,
				104_104,
				728_73_00,
				"f0eda334-4321-1234-88ec-b20fcbef968a",
				1
				);
		var tx3 = new Transaction(
				true,
				LocalDateTime.of(2022, 8, 8, 12, 0),
				new Stock("RYANAIR HOLDINGS PLC", "IE00BYTBXV33"),
				20,
				120600L,
				121850L,
				"a28e99c3-4321-1234-88ec-b20fcbef968a",
				2
				);
		List<Transaction> expectedTxs = Arrays.asList(tx1, tx2, tx3);
		var parser = new TransactionsParser();
		String multiLineInput = String.join(
				newLineSep,
				csvHeader,
				"08-10-2023,12:12,BERKSHIRE HATHAWAY INC,US0846707026,NSY,SOHO,2,349.5500,USD,-699.10,USD,-653.37,1.0700,0,-2.00,-655.37,500c21cf-4321-1234-88ec-b20fcbef968a",
				"11-04-2023,14:05,F&C INVESTMENT TRUST PLC,GB0003466074,LSE,MESI,-70,899.0000,GBX,62930.00,GBX,733.63,85.7795,0,-4.90,728.73,f0eda334-4321-1234-88ec-b20fcbef968a",
				"08-08-2022,12:00,RYANAIR HOLDINGS PLC,IE00BYTBXV33,IRL,XMSM,20,12.0600,EUR,-241.20,EUR,-241.20,,0,-2.50,-243.70,a28e99c3-4321-1234-88ec-b20fcbef968a"
				);
		List<Transaction> txsOut = parser.parseCsv(new StringReader(multiLineInput));
		assertEquals(3, txsOut.size());
		assertIterableEquals(expectedTxs, txsOut);
	}

	@Test
	public void testParseCsvSplitTransaction() throws IOException {
		var outgoing = new Transaction(
				false,
				LocalDateTime.of(2026, 5, 11, 0, 0),
				new Stock("F&C INVESTMENT TRUST PLC", "GB0003466074"),
				80,
				1216_14_00L / 80,
				1216_14_00L / 80,
				1216_14_00,
				"",
				0
				);
		var incoming = new Transaction(
				true,
				LocalDateTime.of(2026, 5, 11, 0, 0),
				new Stock("F&C INVESTMENT TRUST PLC", "GB00BS88V647"),
				320,
				1216_14_00L / 320,
				1216_14_00L / 320,
				-1216_14_00,
				"",
				1
				);
		var parser = new TransactionsParser();
		String splitInput = String.join(
				newLineSep,
				csvHeader,
				"11-05-2026,00:00,F&C INVESTMENT TRUST PLC,GB0003466074,LSE,,-80,1318,GBX,105440,GBX,1216.14,86.7002,0,,1216.14,,",
				"11-05-2026,00:00,F&C INVESTMENT TRUST PLC,GB00BS88V647,LSE,,320,329.5,GBX,-105440,GBX,-1216.14,86.7002,0,,-1216.14,,"
				);
		List<Transaction> txsOut = parser.parseCsv(new StringReader(splitInput));
		assertEquals(2, txsOut.size());
		assertEquals(outgoing, txsOut.get(0));
		assertEquals(incoming, txsOut.get(1));
	}

	@Test
	public void testRegisteredSplitRowsAreRemovedAndRemainingTradesAreMatched() throws Exception {
		Path registryFile = Files.createTempFile("actions", ".csv");
		Files.write(registryFile, List.of("effectiveDate,oldIsin,newIsin,newShares,oldShares",
				"2026-05-11,GB0003466074,GB00BS88V647,4,1"));
		CorporateActionRegistry registry = CorporateActionRegistry.load(registryFile.toFile());
		String rows = String.join(newLineSep, csvHeader,
				"01-07-2026,12:00,F&C INVESTMENT TRUST PLC,GB00BS88V647,LSE,MESI,-100,3,EUR,300,EUR,300,,0,,300,sale,",
				"11-05-2026,00:00,F&C INVESTMENT TRUST PLC,GB00BS88V647,LSE,,320,329.5,GBX,-105440,GBX,-1216.14,86.7002,0,,-1216.14,,",
				"11-05-2026,00:00,F&C INVESTMENT TRUST PLC,GB0003466074,LSE,,-80,1318,GBX,105440,GBX,1216.14,86.7002,0,,1216.14,,",
				"01-04-2026,12:00,F&C INVESTMENT TRUST PLC,GB0003466074,LSE,MESI,80,10,EUR,-800,EUR,-800,,0,,-800,purchase,");
		List<Transaction> trades = new TransactionsParser().parseCsv(new StringReader(rows), registry);
		assertEquals(2, trades.size());
		assertEquals("sale", trades.get(0).getOrderId());
		assertEquals("purchase", trades.get(1).getOrderId());

		TaxEngine engine = new TaxEngine(trades, registry);
		engine.calculateTaxFull();
		TaxReport report = engine.reports.get(2026);
		assertEquals(1, report.sales.size());
		assertEquals(100, report.sales.get(0).getSoldQuantity());
		assertEquals(Transaction.euroToMil(50, 0), report.getTaxableNetGains());
	}

	@Test
	public void testRegisteredSplitRejectsInconsistentBookkeepingPair() throws Exception {
		Path registryFile = Files.createTempFile("actions", ".csv");
		Files.write(registryFile, List.of("effectiveDate,oldIsin,newIsin,newShares,oldShares",
				"2026-05-11,GB0003466074,GB00BS88V647,4,1"));
		CorporateActionRegistry registry = CorporateActionRegistry.load(registryFile.toFile());
		String rows = String.join(newLineSep, csvHeader,
				"11-05-2026,00:00,F&C INVESTMENT TRUST PLC,GB00BS88V647,LSE,,300,329.5,GBX,-105440,GBX,-1216.14,86.7002,0,,-1216.14,,",
				"11-05-2026,00:00,F&C INVESTMENT TRUST PLC,GB0003466074,LSE,,-80,1318,GBX,105440,GBX,1216.14,86.7002,0,,1216.14,,");
		assertThrows(IllegalArgumentException.class,
				() -> new TransactionsParser().parseCsv(new StringReader(rows), registry));
	}

	@Test
	void inPlaceSplitRemovesBothBookkeepingLegsAndKeepsAMidnightTrade() throws IOException {
		CorporateActionRegistry registry = inPlaceSplitRegistry();
		String rows = String.join(newLineSep, csvHeader,
				"01-07-2026,12:00,EXAMPLE,US1234567890,NSY,SOHO,-5,3,EUR,15,EUR,15,,0,,15,sale,",
				"11-05-2026,00:00,EXAMPLE,US1234567890,NSY,,4,2.5,EUR,-10,EUR,-10,,0,,-10,,",
				"11-05-2026,00:00,EXAMPLE,US1234567890,NSY,SOHO,1,3,EUR,-3,EUR,-3,,0,,-3,midnight-buy,",
				"11-05-2026,00:00,EXAMPLE,US1234567890,NSY,,-1,10,EUR,10,EUR,10,,0,,10,,",
				"01-04-2026,12:00,EXAMPLE,US1234567890,NSY,SOHO,1,10,EUR,-10,EUR,-10,,0,,-10,purchase,");
		List<Transaction> trades = new TransactionsParser().parseCsv(new StringReader(rows), registry);

		assertEquals(3, trades.size());
		assertEquals("midnight-buy", trades.get(1).getOrderId());
		TaxEngine engine = new TaxEngine(trades, registry);
		engine.calculateTaxFull();
		assertEquals(1, trades.get(1).getQuantity());
		assertEquals(Transaction.euroToMil(2, 0), engine.reports.get(2026).getTaxableNetGains());
	}

	@Test
	void inPlaceSplitRejectsUnpairedOrMismatchedBookkeepingRows() throws IOException {
		CorporateActionRegistry registry = inPlaceSplitRegistry();
		String outgoing = "11-05-2026,00:00,EXAMPLE,US1234567890,NSY,,-1,10,EUR,10,EUR,10,,0,,10,,";
		String wrongIncoming = "11-05-2026,00:00,EXAMPLE,US1234567890,NSY,,3,3.333,EUR,-10,EUR,-10,,0,,-10,,";
		String incomplete = String.join(newLineSep, csvHeader, outgoing);
		String mismatched = String.join(newLineSep, csvHeader, outgoing, wrongIncoming);

		IllegalArgumentException incompleteError = assertThrows(IllegalArgumentException.class,
				() -> new TransactionsParser().parseCsv(new StringReader(incomplete), registry));
		assertTrue(incompleteError.getMessage().contains("Incomplete or duplicate DeGiro rows"));
		IllegalArgumentException mismatchError = assertThrows(IllegalArgumentException.class,
				() -> new TransactionsParser().parseCsv(new StringReader(mismatched), registry));
		assertTrue(mismatchError.getMessage().contains("do not match registered corporate action"));
	}

	@Test
	public void testRegisteredSplitRejectsMissingBookkeepingRow() throws Exception {
		Path registryFile = Files.createTempFile("actions", ".csv");
		Files.write(registryFile, List.of("effectiveDate,oldIsin,newIsin,newShares,oldShares",
				"2026-05-11,GB0003466074,GB00BS88V647,4,1"));
		CorporateActionRegistry registry = CorporateActionRegistry.load(registryFile.toFile());
		String rows = String.join(newLineSep, csvHeader,
				"11-05-2026,00:00,F&C INVESTMENT TRUST PLC,GB0003466074,LSE,,-80,1318,GBX,105440,GBX,1216.14,86.7002,0,,1216.14,,");
		assertThrows(IllegalArgumentException.class,
				() -> new TransactionsParser().parseCsv(new StringReader(rows), registry));
	}

	@Test
	public void testRegisteredSplitRejectsDuplicateBookkeepingRows() throws Exception {
		Path registryFile = Files.createTempFile("actions", ".csv");
		Files.write(registryFile, List.of("effectiveDate,oldIsin,newIsin,newShares,oldShares",
				"2026-05-11,GB0003466074,GB00BS88V647,4,1"));
		CorporateActionRegistry registry = CorporateActionRegistry.load(registryFile.toFile());
		String rows = String.join(newLineSep, csvHeader,
				"11-05-2026,00:00,F&C INVESTMENT TRUST PLC,GB0003466074,LSE,,-80,1318,GBX,105440,GBX,1216.14,86.7002,0,,1216.14,,",
				"11-05-2026,00:00,F&C INVESTMENT TRUST PLC,GB0003466074,LSE,,-80,1318,GBX,105440,GBX,1216.14,86.7002,0,,1216.14,,",
				"11-05-2026,00:00,F&C INVESTMENT TRUST PLC,GB00BS88V647,LSE,,320,329.5,GBX,-105440,GBX,-1216.14,86.7002,0,,-1216.14,,");
		assertThrows(IllegalArgumentException.class,
				() -> new TransactionsParser().parseCsv(new StringReader(rows), registry));
	}

	@Test
	void registeredSplitRejectsAnIncomingLegWithWrongDateOrTime() throws IOException {
		CorporateActionRegistry registry = splitRegistry();
		for (String dateTime : List.of("12-05-2026,00:00", "11-05-2026,00:01")) {
			IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
					() -> parseSplitPair(registry, dateTime, "-1216.14", -80, 320), dateTime);
			assertTrue(error.getMessage().contains("Incomplete or duplicate DeGiro rows"), dateTime);
		}
	}

	@Test
	void registeredSplitKeepsBothRowsWhenNeitherTimestampMatches() throws IOException {
		CorporateActionRegistry registry = splitRegistry();
		for (String timestamp : List.of("12-05-2026,00:00", "11-05-2026,00:01")) {
			List<Transaction> trades = parseSplitPair(registry, timestamp, timestamp, "-1216.14", -80, 320);
			assertEquals(2, trades.size(), timestamp);
			assertTrue(trades.get(0).isSell(), timestamp);
			assertEquals(80, trades.get(0).getQuantity(), timestamp);
			assertTrue(trades.get(1).isBuy(), timestamp);
			assertEquals(320, trades.get(1).getQuantity(), timestamp);
		}
	}

	@Test
	void registeredSplitCashDifferenceMustBeBelowFiveCents() throws IOException {
		CorporateActionRegistry registry = splitRegistry();
		assertTrue(parseSplitPair(registry, "11-05-2026,00:00", "-1216.10", -80, 320).isEmpty());
		assertTrue(parseSplitPair(registry, "11-05-2026,00:00", "-1216.18", -80, 320).isEmpty());

		for (String total : List.of("-1216.09", "-1216.19", "-1216.08")) {
			IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
					() -> parseSplitPair(registry, "11-05-2026,00:00", total, -80, 320), total);
			assertTrue(error.getMessage().contains("do not match registered corporate action"), total);
		}
	}

	@Test
	void registeredSplitRejectsZeroQuantityOnEitherLeg() throws IOException {
		CorporateActionRegistry registry = splitRegistry();
		IllegalArgumentException outgoingError = assertThrows(IllegalArgumentException.class,
				() -> parseSplitPair(registry, "11-05-2026,00:00", "-1216.14", 0, 320));
		IllegalArgumentException incomingError = assertThrows(IllegalArgumentException.class,
				() -> parseSplitPair(registry, "11-05-2026,00:00", "-1216.14", -80, 0));
		assertTrue(outgoingError.getMessage().contains("do not match registered corporate action"));
		assertTrue(incomingError.getMessage().contains("do not match registered corporate action"));
	}

	@Test
	void exactShareCountsRejectAOneShareBookkeepingMismatch() throws IOException {
		CorporateActionRegistry registry = splitRegistry();
		assertTrue(parseSplitPair(registry, "11-05-2026,00:00", "-1216.14", -1_000_000, 4_000_000).isEmpty());

		IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
				() -> parseSplitPair(registry, "11-05-2026,00:00", "-1216.14", -1_000_000, 3_999_999));
		assertTrue(error.getMessage().contains("Share quantities -1000000 and 3999999 must match the ratio 4:1 exactly"));
	}

	@Test
	void exactShareCountsValidateAOneForThreeBookkeepingPair() throws IOException {
		CorporateActionRegistry registry = splitRegistry(1, 3);
		assertTrue(parseSplitPair(registry, "11-05-2026,00:00", "-1216.14", -3, 1).isEmpty());
	}

	private CorporateActionRegistry splitRegistry() throws IOException {
		return splitRegistry(4, 1);
	}

	private CorporateActionRegistry splitRegistry(int newShares, int oldShares) throws IOException {
		Path file = tempDir.resolve("actions.csv");
		Files.write(file, List.of("effectiveDate,oldIsin,newIsin,newShares,oldShares",
				"2026-05-11,GB0003466074,GB00BS88V647," + newShares + "," + oldShares));
		return CorporateActionRegistry.load(file.toFile());
	}

	private CorporateActionRegistry inPlaceSplitRegistry() throws IOException {
		Path file = tempDir.resolve("in-place-actions.csv");
		Files.write(file, List.of("effectiveDate,oldIsin,newIsin,newShares,oldShares",
				"2026-05-11,US1234567890,US1234567890,4,1"));
		return CorporateActionRegistry.load(file.toFile());
	}

	private List<Transaction> parseSplitPair(CorporateActionRegistry registry, String incomingDateTime,
			String incomingTotal, int outgoingQuantity, int incomingQuantity) throws IOException {
		return parseSplitPair(registry, "11-05-2026,00:00", incomingDateTime, incomingTotal,
				outgoingQuantity, incomingQuantity);
	}

	private List<Transaction> parseSplitPair(CorporateActionRegistry registry, String outgoingDateTime,
			String incomingDateTime, String incomingTotal, int outgoingQuantity, int incomingQuantity) throws IOException {
		String rows = String.join(newLineSep, csvHeader,
				outgoingDateTime + ",F&C INVESTMENT TRUST PLC,GB0003466074,LSE,," + outgoingQuantity
						+ ",1318,GBX,105440,GBX,1216.14,86.7002,0,,1216.14,,",
				incomingDateTime + ",F&C INVESTMENT TRUST PLC,GB00BS88V647,LSE,," + incomingQuantity
						+ ",329.5,GBX,-105440,GBX,-1216.14,86.7002,0,," + incomingTotal + ",,");
		return new TransactionsParser().parseCsv(new StringReader(rows), registry);
	}
}
