package com.github.yungene.taxcalc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.parallel.Resources.SYSTEM_OUT;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;

import picocli.CommandLine;

@ResourceLock(SYSTEM_OUT)
class IrelandTaxCalculatorTest {

	@Test
	void printsAnnualReportsInChronologicalOrder() {
		String output = runCli("--f", "sample-data/sample-degiro-transactions.csv",
				"--corporate-actions", "sample-data/sample-stock-splits.csv");

		var reportYears = Pattern.compile("^Tax report for (\\d+)$", Pattern.MULTILINE)
				.matcher(output).results()
				.map(match -> Integer.valueOf(match.group(1)))
				.collect(Collectors.toList());
		assertEquals(List.of(2022, 2023, 2024, 2025, 2026), reportYears);
		assertTrue(output.contains("No sales for this year."), output);
	}

	@Test
	void groupsPurchaseLotsUnderEachSaleInTheOverviewAndDetails(@TempDir Path tempDir) throws IOException {
		// The two sale trades share a broker order and timestamp. Only the three-share sale spans both lots.
		Path transactions = Files.write(tempDir.resolve("transactions.csv"), List.of(TransactionsParserTest.csvHeader,
				"15-03-2024,12:00,Example,ISIN,IRL,XMSM,-1,10,EUR,10,EUR,10,,0,0,10,shared-order",
				"15-03-2024,12:00,Example,ISIN,IRL,XMSM,-3,10,EUR,30,EUR,30,,0,0,30,shared-order",
				"02-01-2024,12:00,Example,ISIN,IRL,XMSM,2,3,EUR,-6,EUR,-6,,0,0,-6,buy2",
				"01-01-2024,12:00,Example,ISIN,IRL,XMSM,2,2,EUR,-4,EUR,-4,,0,0,-4,buy1"));

		String output = runCli("--f", transactions.toString());

		String[] sections = output.split("(?m)^Sale details$", -1);
		assertEquals(2, sections.length, output);
		String[] overview = sections[0].split("(?m)^  Sale \\d+  ");
		assertEquals(3, overview.length, output);
		assertTrue(overview[1].contains("Shares sold 3 | Matched lots 2"), output);
		assertTrue(overview[1].contains("Sell price EUR 10.0000 per share before fees"), output);
		assertTrue(Pattern.compile("2024-01-01 12:00\\s+2\\s+2\\.0000").matcher(overview[1]).find(), output);
		assertTrue(Pattern.compile("2024-01-02 12:00\\s+1\\s+3\\.0000").matcher(overview[1]).find(), output);
		assertTrue(overview[2].contains("Shares sold 1 | Matched lots 1"), output);

		String[] details = sections[1].split("(?m)^  Sale \\d+  ");
		assertEquals(3, details.length, output);
		Pattern lotHeading = Pattern.compile("^    Lot \\d+  ", Pattern.MULTILINE);
		assertEquals(2, lotHeading.matcher(details[1]).results().count(), output);
		assertEquals(1, lotHeading.matcher(details[2]).results().count(), output);
		assertTrue(details[1].contains("Broker order shared-order | CSV sequence 1"), output);
		assertTrue(details[2].contains("Broker order shared-order | CSV sequence 0"), output);
	}

	@Test
	void reverseSplitPreservesTheFullPurchaseAmount(@TempDir Path tempDir) throws IOException {
		Path transactions = Files.write(tempDir.resolve("transactions.csv"), List.of(TransactionsParserTest.csvHeader,
				"15-03-2024,12:00,Example,NEW,IRL,XMSM,-10000,1,EUR,10000,EUR,10000,,0,0,10000,sale",
				"01-01-2024,12:00,Example,OLD,IRL,XMSM,30000,0.3333,EUR,-10000,EUR,-10000,,0,0,-10000,buy"));
		Path actions = Files.write(tempDir.resolve("actions.csv"), List.of("effectiveDate,oldIsin,newIsin,newShares,oldShares",
				"2024-02-01,OLD,NEW,1,3"));

		String output = runCli("--f", transactions.toString(), "--corporate-actions", actions.toString(),
				"--fifo-four-week-rule");

		assertTrue(output.contains("Total sales           EUR 10000.00"), output);
		assertTrue(output.contains("Total taxable gains   EUR 0.00"), output);
		assertTrue(output.contains("Net proceeds EUR 10000.0000 | Basis EUR 10000.0000 | Gain/loss EUR 0.0000"), output);
	}

	@Test
	void migrationAuditUsesRemainingBasisAfterAPartialSale(@TempDir Path tempDir) throws IOException {
		Path transactions = Files.write(tempDir.resolve("transactions.csv"), List.of(TransactionsParserTest.csvHeader,
				"15-04-2024,12:00,Example,NEW,IRL,XMSM,-1,1.0050,EUR,1.0050,EUR,1.0050,,0,0,1.0050,sale-after",
				"15-02-2024,12:00,Example,OLD,IRL,XMSM,-1,1.0049,EUR,1.0049,EUR,1.0049,,0,0,1.0049,sale-before",
				"01-01-2024,12:00,Example,OLD,IRL,XMSM,2,1,EUR,-2,EUR,-2,,0,-0.0099,-2.0099,buy"));
		Path actions = Files.write(tempDir.resolve("actions.csv"), List.of("effectiveDate,oldIsin,newIsin,newShares,oldShares",
				"2024-03-01,OLD,NEW,1,1"));

		String output = runCli("--f", transactions.toString(), "--corporate-actions", actions.toString());

		// The partial sale consumes EUR 1.0049, leaving EUR 1.0050 on both sides of the migration.
		assertTrue(output.contains("Shares 1 -> 1 | Basis/share EUR 1.0050 -> EUR 1.0050"), output);
		assertTrue(output.contains("Net proceeds EUR 1.0050 | Basis EUR 1.0050 | Gain/loss EUR 0.0000"), output);
	}

	@Test
	void splitAuditPreservesNegativeBasisFromAPurchaseRebate(@TempDir Path tempDir) throws IOException {
		Path transactions = Files.write(tempDir.resolve("transactions.csv"), List.of(TransactionsParserTest.csvHeader,
				"15-03-2024,12:00,Example,NEW,IRL,XMSM,-1,1,EUR,1,EUR,1,,0,0,1,sale",
				"01-01-2024,12:00,Example,OLD,IRL,XMSM,2,0.01,EUR,-0.02,EUR,-0.02,,0,0.10,0.08,buy"));
		Path actions = Files.write(tempDir.resolve("actions.csv"), List.of("effectiveDate,oldIsin,newIsin,newShares,oldShares",
				"2024-02-01,OLD,NEW,2,1"));

		String output = runCli("--f", transactions.toString(), "--corporate-actions", actions.toString());

		assertTrue(output.contains("Shares 2 -> 4 | Basis/share EUR -0.0400 -> EUR -0.0200"), output);
		assertTrue(output.contains("Net proceeds EUR 1.0000 | Basis EUR -0.0200 | Gain/loss EUR 1.0200"), output);
	}

	private static String runCli(String... args) {
		var output = new ByteArrayOutputStream();
		PrintStream originalOut = System.out;
		try (var capturedOut = new PrintStream(output, true, StandardCharsets.UTF_8)) {
			System.setOut(capturedOut);
			int exitCode = new CommandLine(new IrelandTaxCalculator()).execute(args);
			assertEquals(0, exitCode);
		} finally {
			System.setOut(originalOut);
		}

		return output.toString(StandardCharsets.UTF_8);
	}
}
