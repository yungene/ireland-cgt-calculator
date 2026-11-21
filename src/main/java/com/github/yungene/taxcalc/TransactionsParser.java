package com.github.yungene.taxcalc;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.io.Reader;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

class TransactionsParser {
	final static String COMMA_DELIMETER = ",";

	/** CSV column positions. */
	static class DegiroCSVMapping {
		final static int DATE = 0;
		final static int TIME = 1;
		final static int PRODUCT_NAME = 2;
		final static int ISIN = 3;
		final static int QUANTITY = 6;
		final static int VALUE_EUR = 11;
		final static int TOTAL_VALUE_EUR = 15;
		final static int ORDER_ID = 16;
	}

	/** A parsed source row, retaining signed broker values until classification is complete. */
	private static final class DegiroRow {
		final LocalDateTime datetime;
		final String productName;
		final String isin;
		final int signedQuantity;
		final BigDecimal valueEur;
		final BigDecimal totalValueEur;
		final String orderId;
		final int seqNum;

		DegiroRow(LocalDateTime datetime, String productName, String isin, int signedQuantity,
				BigDecimal valueEur, BigDecimal totalValueEur, String orderId, int seqNum) {
			this.datetime = datetime;
			this.productName = productName;
			this.isin = isin;
			this.signedQuantity = signedQuantity;
			this.valueEur = valueEur;
			this.totalValueEur = totalValueEur;
			this.orderId = orderId;
			this.seqNum = seqNum;
		}

		boolean isBookkeepingAt(LocalDate date) {
			return datetime.toLocalDate().equals(date) && datetime.toLocalTime().equals(LocalTime.MIDNIGHT);
		}
	}

	private int seqNum;

	TransactionsParser() {
		this.seqNum = 0;
	}

	public List<Transaction> parseFile(File file) throws IOException {
		return parseFile(file, CorporateActionRegistry.empty());
	}

	public List<Transaction> parseFile(File file, CorporateActionRegistry registry) throws IOException {
		try (FileReader reader = new FileReader(file)) {
			return parseCsv(reader, registry);
		}
	}

	List<Transaction> parseCsv(Reader in) throws IOException {
		return parseCsv(in, CorporateActionRegistry.empty());
	}

	List<Transaction> parseCsv(Reader in, CorporateActionRegistry registry) throws IOException {
		List<DegiroRow> rows = parseRows(in);
		Set<DegiroRow> bookkeepingRows = findCorporateActionRows(rows, registry.getActions());
		List<Transaction> transactions = new ArrayList<>();
		for (DegiroRow row : rows) {
			if (!bookkeepingRows.contains(row)) transactions.add(toTransaction(row));
		}
		return transactions;
	}

	private List<DegiroRow> parseRows(Reader in) throws IOException {
		List<DegiroRow> rows = new ArrayList<>();
		try (BufferedReader reader = new BufferedReader(in)) {
			String line;
			while ((line = reader.readLine()) != null) {
				String[] values = line.split(COMMA_DELIMETER, -1);
				if (values.length == 0 || values[0].equals("Date")) continue;
				if (values.length <= DegiroCSVMapping.TOTAL_VALUE_EUR) {
					// TODO: log warning
					continue;
				}
				try {
					LocalDate date = parseDate(values[DegiroCSVMapping.DATE]);
					LocalTime time = parseTime(values[DegiroCSVMapping.TIME]);
					String orderId = values.length > DegiroCSVMapping.ORDER_ID ? values[DegiroCSVMapping.ORDER_ID] : "";
					rows.add(new DegiroRow(LocalDateTime.of(date, time), values[DegiroCSVMapping.PRODUCT_NAME],
							values[DegiroCSVMapping.ISIN], Integer.parseInt(values[DegiroCSVMapping.QUANTITY]),
							new BigDecimal(values[DegiroCSVMapping.VALUE_EUR]),
							new BigDecimal(values[DegiroCSVMapping.TOTAL_VALUE_EUR]), orderId, seqNum++));
				} catch (RuntimeException e) {
					throw new IllegalArgumentException("Unable to parse DeGiro transaction row: " + line, e);
				}
			}
		}
		return rows;
	}

	private LocalDate parseDate(String value) {
		String[] parts = value.split("-", -1);
		if (parts.length != 3) throw new IllegalArgumentException("Expected date in dd-MM-yyyy format");
		return LocalDate.of(Integer.parseInt(parts[2]), Integer.parseInt(parts[1]), Integer.parseInt(parts[0]));
	}

	private LocalTime parseTime(String value) {
		String[] parts = value.split(":", -1);
		if (parts.length != 2) throw new IllegalArgumentException("Expected time in HH:mm format");
		return LocalTime.of(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]));
	}

	private Set<DegiroRow> findCorporateActionRows(List<DegiroRow> rows, List<CorporateAction> actions) {
		Set<DegiroRow> matchedRows = new HashSet<>();
		for (CorporateAction action : actions) {
			List<DegiroRow> outgoingRows = new ArrayList<>();
			List<DegiroRow> incomingRows = new ArrayList<>();
			for (DegiroRow row : rows) {
				if (!row.isBookkeepingAt(action.effectiveDate)) continue;
				if (action.changesIsin()) {
					if (row.isin.equals(action.oldIsin)) outgoingRows.add(row);
					if (row.isin.equals(action.newIsin)) incomingRows.add(row);
				} else if (row.isin.equals(action.oldIsin) && row.orderId.trim().isEmpty()) {
					// Both legs share an ISIN. The sign identifies the leg.
					if (row.signedQuantity <= 0) outgoingRows.add(row);
					else incomingRows.add(row);
				}
			}
			if (outgoingRows.isEmpty() && incomingRows.isEmpty()) continue;
			if (outgoingRows.size() != 1 || incomingRows.size() != 1) {
				throw new IllegalArgumentException("Incomplete or duplicate DeGiro rows for corporate action "
						+ action.oldIsin + " -> " + action.newIsin + " on " + action.effectiveDate);
			}
			DegiroRow outgoing = outgoingRows.get(0);
			DegiroRow incoming = incomingRows.get(0);
			validateCorporateActionPair(action, outgoing, incoming);
			if (!matchedRows.add(outgoing) || !matchedRows.add(incoming)) {
				throw new IllegalArgumentException("A DeGiro row matched more than one corporate action on " + action.effectiveDate);
			}
		}
		return matchedRows;
	}

	private void validateCorporateActionPair(CorporateAction action, DegiroRow outgoing, DegiroRow incoming) {
		String mismatch = "DeGiro rows do not match registered corporate action "
				+ action.oldIsin + " -> " + action.newIsin + " on " + action.effectiveDate;
		if (outgoing.signedQuantity >= 0 || incoming.signedQuantity <= 0) {
			throw new IllegalArgumentException(mismatch + ". Expected a negative book-out and a positive book-in.");
		}
		BigInteger scaledOutgoing = BigInteger.valueOf(-(long) outgoing.signedQuantity).multiply(action.ratio.numerator);
		BigInteger scaledIncoming = BigInteger.valueOf(incoming.signedQuantity).multiply(action.ratio.denominator);
		if (!scaledOutgoing.equals(scaledIncoming)) {
			throw new IllegalArgumentException(mismatch + ". Share quantities " + outgoing.signedQuantity + " and "
					+ incoming.signedQuantity + " must match the ratio " + action.ratio + " exactly.");
		}
		if (outgoing.totalValueEur.add(incoming.totalValueEur).abs().compareTo(new BigDecimal("0.05")) >= 0
				|| !outgoing.productName.equals(incoming.productName)) {
			throw new IllegalArgumentException(mismatch + ". Expected matching product names and EUR totals that offset.");
		}
	}

	private Transaction toTransaction(DegiroRow row) {
		boolean isBuy = row.signedQuantity >= 0;
		int quantity = Math.abs(row.signedQuantity);
		long euroValue = decimalStringToLong(row.valueEur.toPlainString());
		long euroTotalValue = decimalStringToLong(row.totalValueEur.toPlainString());
		// DeGiro provides EUR value; retain the existing conservative rounding policy.
		long euroPrice = roundWorstCase(euroValue / row.signedQuantity, isBuy);
		long euroTotalPrice = roundWorstCase(euroTotalValue / row.signedQuantity, isBuy);
		return new Transaction(isBuy, row.datetime, new Stock(row.productName, row.isin), quantity,
				Math.abs(euroPrice), Math.abs(euroTotalPrice), row.orderId, row.seqNum);
	}

	static long decimalStringToLong(String val) {
		return new BigDecimal(val).setScale(4, RoundingMode.HALF_UP).unscaledValue().longValueExact();
	}

	static long roundWorstCase(double val, boolean isBuy) {
		return isBuy ? (long) Math.floor(val) : (long) Math.ceil(val);
	}
}
