package com.github.yungene.taxcalc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertIterableEquals;

import java.io.IOException;
import java.io.StringReader;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;


public class TransactionsParserTest {
	
	final static String csvHeader = "Date,Time,Product,ISIN,Reference exchange,Venue,Quantity,Price,,Local value,,Value EUR,Exchange rate,AutoFX Fee,Transaction and/or third party fees EUR,Total EUR,Order ID,";

	String newLineSep;
	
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
				(long)Math.ceil(733_63_00L/70),
				(long)Math.ceil(728_73_00L/70),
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
				(long)Math.ceil(733_63_00L/70),
				(long)Math.ceil(728_73_00L/70),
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
				(long) Math.ceil(1216_14_00L / 80),
				(long) Math.ceil(1216_14_00L / 80),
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
}
