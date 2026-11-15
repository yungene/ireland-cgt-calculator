package com.github.yungene.taxcalc;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class CorporateActionRegistry {
    private final List<CorporateAction> actions;

    private CorporateActionRegistry(List<CorporateAction> actions) {
        this.actions = actions;
    }

    static CorporateActionRegistry empty() { return new CorporateActionRegistry(new ArrayList<>()); }

    static CorporateActionRegistry load(File file) throws IOException {
        List<CorporateAction> actions = new ArrayList<>();
        Set<String> keys = new HashSet<>();
        try (BufferedReader reader = new BufferedReader(new FileReader(file))) {
            String line = reader.readLine();
            if (line == null || !line.trim().equals("effectiveDate,oldIsin,newIsin,ratio")) {
                throw new IllegalArgumentException("Corporate actions CSV header must be: effectiveDate,oldIsin,newIsin,ratio");
            }
            int lineNumber = 1;
            while ((line = reader.readLine()) != null) {
                lineNumber++;
                if (line.trim().isEmpty()) continue;
                String[] fields = line.split(",", -1);
                if (fields.length != 4) throw new IllegalArgumentException("Invalid corporate action row " + lineNumber);
                try {
                    CorporateAction action = new CorporateAction(LocalDate.parse(fields[0].trim()), fields[1], fields[2],
                            Double.parseDouble(fields[3].trim()));
                    String key = action.effectiveDate + ":" + action.oldIsin;
                    if (!keys.add(key)) throw new IllegalArgumentException("Duplicate action for " + key);
                    actions.add(action);
                } catch (RuntimeException e) {
                    throw new IllegalArgumentException("Invalid corporate action row " + lineNumber + ": " + e.getMessage(), e);
                }
            }
        }
        return new CorporateActionRegistry(actions);
    }

    List<CorporateAction> getActions() { return new ArrayList<>(actions); }
}
