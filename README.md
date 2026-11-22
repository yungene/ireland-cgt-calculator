

# Absolutely NO WARRANTY. No guarantee of correctness. Please proof-check any answers and contact accountant if needed. This is a personal project shared for educational purposes.

# Work in progress

To build a JAR:
```
mvn package
```


Then run the shaded JAR, passing the path to file via `--f` flag. E.g.:
```
java -jar target/ireland-cgt-calculator-0.0.1-SNAPSHOT-shaded.jar --f="Transactions.csv"
```

Registered stock splits and ISIN migrations can be supplied with `--corporate-actions`:

```csv
effectiveDate,oldIsin,newIsin,newShares,oldShares
2026-05-11,GB0003466074,GB00BS88V647,4,1
2026-06-01,EXAMPLE,EXAMPLE,10,1
```

Dates use `yyyy-MM-dd`. Both share counts must be positive whole numbers. Use `2,3` for two new shares per three old shares, or `11,10` for eleven new shares per ten old shares.

For a split that keeps the ISIN, enter the same value in both ISIN columns. When an ISIN migration also appears in the registry, use the ISIN active on the split date and place the split on a different date from that migration.
Each step of an ISIN migration chain must have a later effective date than the preceding step.

The registry is authoritative. Matching DeGiro book-out/book-in rows on that date must agree exactly with the registered share ratio to be removed from trade processing. The action is applied even if those rows are absent. Without the flag, transactions are processed as before.
For a split under the same ISIN, DeGiro bookkeeping legs must have a midnight timestamp and a blank order ID. The negative quantity identifies the book-out and the positive quantity identifies the book-in.

```sh
java -jar target/ireland-cgt-calculator-0.0.1-SNAPSHOT-shaded.jar \
  --f="Transactions.csv" --corporate-actions="CorporateActions.csv"
```

# Tax Calculator


The goal of the calculator is to calculate capital gains tax (CGT) due for a specific year. The calculator is currently made to work with Degiro exports. However, tax engine should be generic enough to be adapted to other inputs in the future. Calculation is done for CGT in Ireland. 

Degiro provides two main documents: transactions statement and account statement. Transactions statement is easier to work with and provides enough information to calculate CGT. 

Features:
- Standard FIFO CGT
- 4 weeks rule for 28 days before + 1 day of sale + 28 after.
    - My own interpretation of the rules. See [Sources.md](/Sources.md) for my sources. And see tests for examples.
    - Purchases in the four weeks before a sale take priority when matching cost basis. Use LIFO by default or pass `--fifo-four-week-rule` for FIFO.
    - A loss is allowable in full when there is no qualifying buyback in the four weeks after the sale, regardless of how long the shares were held.
    - Eligible buyback shares are allocated to loss sales in chronological order. The restricted fraction of each sale's loss is excluded from the annual total and discarded.
- Includes transaction fees in calculations. Add to buy price, subtract from sell price.

Limitations:
- Registered splits require each open purchase lot to convert to a whole number of shares.
- Calculation stops if matching a four-week buyback to a loss sale would cross a change in the share count. A 1-for-1 ISIN migration leaves the share count unchanged.
- Might lose a bit of precision for Degiro inputs. Stock price is calculated as value divided by quantity. Broker fees are evenly spread across all the stocks in a transaction. I try to round the values in such a way to benefit Revenue, not the user. This way, in the worst case we might overpay a few cents.
- Currency autofx fees not included, but I am not sure if they are to be included in fees for tax purposes.

TODO:
- Export results in CSV format for post processing.
- Export parsed transactions in a custom format as a CSV. Add support for inputting this custom CSV format. That way we can then import files from different brokers (IBKR, Revolut, TR).
- Allow to import multiple files with transactions.
- Add logger
    - Log details of every sale, what it was offset against
- Output current portfolio at the end of specified tax period.
- Snapshotting, incremental updates
- Detect stock splits automatically from broker exports.
- Handle ETFs - no loss offsetting, separate totals, deemed disposal.
    - DD might be hard as it requires the current price, so need to support that as well.
- Support exchange rate CSVs for computing euro values from US brokers.

