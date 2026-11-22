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

		var reportYears = Pattern.compile("^TaxReport for year (\\p{Nd}+)\\.", Pattern.MULTILINE)
				.matcher(output).results()
				.map(match -> Integer.valueOf(match.group(1)))
				.collect(Collectors.toList());
		assertEquals(List.of(2022, 2023, 2024, 2025, 2026), reportYears);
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

		assertTrue(output.contains("Total sales: 10000.00. Total taxable gains are 0.00."), output);
		assertTrue(output.contains("proceeds=100000000, basis=100000000, netGains=0"), output);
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
		assertTrue(output.contains("quantity=1 -> 1, unitBasis=1.01 -> 1.01"), output);
		assertTrue(output.contains("proceeds=10050, basis=10050, netGains=0"), output);
	}

	@Test
	void splitAuditPreservesNegativeBasisFromAPurchaseRebate(@TempDir Path tempDir) throws IOException {
		Path transactions = Files.write(tempDir.resolve("transactions.csv"), List.of(TransactionsParserTest.csvHeader,
				"15-03-2024,12:00,Example,NEW,IRL,XMSM,-1,1,EUR,1,EUR,1,,0,0,1,sale",
				"01-01-2024,12:00,Example,OLD,IRL,XMSM,2,0.01,EUR,-0.02,EUR,-0.02,,0,0.10,0.08,buy"));
		Path actions = Files.write(tempDir.resolve("actions.csv"), List.of("effectiveDate,oldIsin,newIsin,newShares,oldShares",
				"2024-02-01,OLD,NEW,2,1"));

		String output = runCli("--f", transactions.toString(), "--corporate-actions", actions.toString());

		assertTrue(output.contains("quantity=2 -> 4, unitBasis=-0.04 -> -0.02"), output);
		assertTrue(output.contains("proceeds=10000, basis=-200, netGains=10200"), output);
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
