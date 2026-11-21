package com.github.yungene.taxcalc;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.math.BigInteger;
import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class CorporateActionRegistry {
    private static final String SHARE_COUNTS_HEADER = "effectiveDate,oldIsin,newIsin,newShares,oldShares";
    private final List<CorporateAction> actions;

    private CorporateActionRegistry(List<CorporateAction> actions) {
        this.actions = actions;
    }

    static CorporateActionRegistry empty() { return new CorporateActionRegistry(new ArrayList<>()); }

    static CorporateActionRegistry load(File file) throws IOException {
        List<CorporateAction> actions = new ArrayList<>();
        Set<String> datedActions = new HashSet<>();
        Map<String, CorporateAction> migrationsByOldIsin = new HashMap<>();
        try (BufferedReader reader = new BufferedReader(new FileReader(file))) {
            String line = reader.readLine();
            if (line == null || !SHARE_COUNTS_HEADER.equals(line.trim())) {
                throw new IllegalArgumentException("Corporate actions CSV header must be " + SHARE_COUNTS_HEADER);
            }
            int lineNumber = 1;
            while ((line = reader.readLine()) != null) {
                lineNumber++;
                if (line.trim().isEmpty()) continue;
                String[] fields = line.split(",", -1);
                if (fields.length != 5) {
                    throw new IllegalArgumentException("Invalid corporate action row " + lineNumber);
                }
                try {
                    SplitRatio ratio = new SplitRatio(new BigInteger(fields[3].trim()), new BigInteger(fields[4].trim()));
                    CorporateAction action = new CorporateAction(LocalDate.parse(fields[0].trim()), fields[1], fields[2],
                            ratio);
                    String key = action.effectiveDate + ":" + action.oldIsin;
                    if (!datedActions.add(key)) throw new IllegalArgumentException("Duplicate action for " + key);
                    if (action.changesIsin()) {
                        CorporateAction previous = migrationsByOldIsin.putIfAbsent(action.oldIsin, action);
                        if (previous != null) {
                            throw new IllegalArgumentException("Conflicting migrations for old ISIN " + action.oldIsin
                                    + ": to " + previous.newIsin + " on " + previous.effectiveDate
                                    + " and to " + action.newIsin + " on " + action.effectiveDate);
                        }
                    }
                    actions.add(action);
                } catch (RuntimeException e) {
                    throw new IllegalArgumentException("Invalid corporate action row " + lineNumber + ": " + e.getMessage(), e);
                }
            }
        }
        rejectIsinCycles(actions);
        validateActionDates(actions, migrationsByOldIsin);
        return new CorporateActionRegistry(actions);
    }

    private static void validateActionDates(List<CorporateAction> actions,
            Map<String, CorporateAction> migrationsByOldIsin) {
        Map<String, LocalDate> migrationIntoIsin = new HashMap<>();
        for (CorporateAction migration : migrationsByOldIsin.values()) {
            migrationIntoIsin.merge(migration.newIsin, migration.effectiveDate,
                    (a, b) -> a.isBefore(b) ? a : b);
        }
        for (CorporateAction action : actions) {
            LocalDate introduced = migrationIntoIsin.get(action.oldIsin);
            if (introduced != null && !action.effectiveDate.isAfter(introduced)) {
                String type = action.changesIsin() ? "Migration" : "In-place split";
                throw new IllegalArgumentException(type + " for " + action.oldIsin + " on "
                        + action.effectiveDate + " must follow the migration into that ISIN on " + introduced);
            }
            if (action.changesIsin()) continue;
            CorporateAction retired = migrationsByOldIsin.get(action.oldIsin);
            if (retired != null && !action.effectiveDate.isBefore(retired.effectiveDate)) {
                throw new IllegalArgumentException("In-place split for " + action.oldIsin + " on "
                        + action.effectiveDate + " must precede its migration to " + retired.newIsin
                        + " on " + retired.effectiveDate);
            }
        }
    }

    private static void rejectIsinCycles(List<CorporateAction> actions) {
        Map<String, List<String>> replacements = new HashMap<>();
        Map<String, Integer> incoming = new HashMap<>();
        for (CorporateAction action : actions) {
            if (!action.changesIsin()) continue;
            replacements.computeIfAbsent(action.oldIsin, isin -> new ArrayList<>()).add(action.newIsin);
            incoming.putIfAbsent(action.oldIsin, 0);
            incoming.merge(action.newIsin, 1, Integer::sum);
        }

        // Removing ISINs with no predecessors leaves only cycles and their dependents.
        Deque<String> roots = new ArrayDeque<>();
        incoming.forEach((isin, count) -> {
            if (count == 0) roots.addLast(isin);
        });
        int removed = 0;
        while (!roots.isEmpty()) {
            String isin = roots.removeFirst();
            removed++;
            for (String replacement : replacements.getOrDefault(isin, List.of())) {
                if (incoming.merge(replacement, -1, Integer::sum) == 0) {
                    roots.addLast(replacement);
                }
            }
        }
        if (removed != incoming.size()) {
            throw new IllegalArgumentException("Corporate actions CSV contains an ISIN migration cycle");
        }
    }

    List<CorporateAction> getActions() { return new ArrayList<>(actions); }
}
