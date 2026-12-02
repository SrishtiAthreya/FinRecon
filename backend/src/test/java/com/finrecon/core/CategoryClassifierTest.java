package com.finrecon.core;

import com.finrecon.core.learn.CategoryClassifier;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class CategoryClassifierTest {

    @Test
    void learnsFromLabelledExamples() {
        Map<String, Map<String, Integer>> tokens = new HashMap<>();
        Map<String, Integer> docs = new HashMap<>();
        train(tokens, docs, "Travel", "UBER", "UBER TRIP BANGALORE");
        train(tokens, docs, "Travel", "OLA", "OLA CABS RIDE");
        train(tokens, docs, "Travel", "UBER", "UBER TRIP MUMBAI");
        train(tokens, docs, "Software", "AMAZON WEB SERVICES", "AWS INVOICE CLOUD");
        train(tokens, docs, "Software", "GITHUB", "GITHUB SUBSCRIPTION");
        CategoryClassifier c = new CategoryClassifier(tokens, docs);
        CategoryClassifier.Prediction p = c.predict(CategoryClassifier.features("UBER", "UBER TRIP DELHI"));
        assertEquals("Travel", p.category());
        assertTrue(p.confidence() >= CategoryClassifier.MIN_CONFIDENCE);
        assertNull(c.predict(CategoryClassifier.features("ZZZ", "QQQ UNKNOWN")));
    }

    private static void train(Map<String, Map<String, Integer>> tokens, Map<String, Integer> docs, String cat,
                              String cp, String desc) {
        docs.merge(cat, 1, Integer::sum);
        Set<String> f = CategoryClassifier.features(cp, desc);
        for (String t : f) {
            tokens.computeIfAbsent(t, k -> new HashMap<>()).merge(cat, 1, Integer::sum);
        }
    }
}
