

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
effectiveDate,oldIsin,newIsin,ratio
2026-05-11,GB0003466074,GB00BS88V647,4
```

Dates use `yyyy-MM-dd`; `ratio` is the number of new shares for each old share. The registry is authoritative. Matching DeGiro book-out/book-in rows on that date are validated and removed from trade processing. The action is applied even if those rows are absent. Without the flag, transactions are processed as before.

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
    - Default matching within the 4-week window is LIFO. Pass `--fifo-four-week-rule` for FIFO.
- Includes transaction fees in calculations. Add to buy price, subtract from sell price.

Limitations:
- Does not handle stock splits yet. Need an example to add logic.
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
- Support stock splits, e.g. detect a split, then insert a dummy split transaction, when engine encounters split, it can go over all the transactions and update quantity+price.

