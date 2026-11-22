package com.github.yungene.taxcalc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.parallel.Resources.SYSTEM_OUT;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;

import picocli.CommandLine;

class IrelandTaxCalculatorTest {

	@Test
	@ResourceLock(SYSTEM_OUT)
	void printsAnnualReportsInChronologicalOrder() {
		var output = new ByteArrayOutputStream();
		PrintStream originalOut = System.out;
		try (var capturedOut = new PrintStream(output, true, StandardCharsets.UTF_8)) {
			System.setOut(capturedOut);
			int exitCode = new CommandLine(new IrelandTaxCalculator()).execute(
					"--f", "sample-data/sample-degiro-transactions.csv",
					"--corporate-actions", "sample-data/sample-stock-splits.csv");
			assertEquals(0, exitCode);
		} finally {
			System.setOut(originalOut);
		}

		var reportYears = Pattern.compile("^TaxReport for year (\\p{Nd}+)\\.", Pattern.MULTILINE)
				.matcher(output.toString(StandardCharsets.UTF_8)).results()
				.map(match -> Integer.valueOf(match.group(1)))
				.collect(Collectors.toList());
		assertEquals(List.of(2022, 2023, 2024, 2025, 2026), reportYears);
	}
}
