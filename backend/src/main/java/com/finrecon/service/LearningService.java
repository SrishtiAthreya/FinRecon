package com.finrecon.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.finrecon.core.ingest.FieldMapper;
import com.finrecon.core.learn.CategoryClassifier;
import com.finrecon.core.model.CanonicalField;
import com.finrecon.core.normalize.Similarity;
import com.finrecon.core.normalize.TextNormalizer;
import com.finrecon.domain.CategoryDocStat;
import com.finrecon.domain.CategoryRule;
import com.finrecon.domain.CategoryTokenStat;
import com.finrecon.domain.CounterpartyAlias;
import com.finrecon.domain.Enums;
import com.finrecon.domain.FinTransaction;
import com.finrecon.domain.LearnedSynonym;
import com.finrecon.domain.MappingTemplate;
import com.finrecon.repo.CategoryDocStatRepository;
import com.finrecon.repo.CategoryRuleRepository;
import com.finrecon.repo.CategoryTokenStatRepository;
import com.finrecon.repo.CounterpartyAliasRepository;
import com.finrecon.repo.LearnedSynonymRepository;
import com.finrecon.repo.MappingTemplateRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiPredicate;

/**
 * The three feedback loops that make FinRecon improve with use — all explainable and reversible:
 * <ol>
 *   <li><b>Column mapping</b>: confirmed mappings are saved as templates keyed by header layout, and every
 *       user-corrected header becomes an organisation synonym, so the next unfamiliar file maps better.</li>
 *   <li><b>Categorisation</b>: manual categories create counterparty rules and train a Naive Bayes model on
 *       description tokens; imported categories (from ERP exports) train it too.</li>
 *   <li><b>Counterparty aliases</b>: when a reviewer confirms a match between two differently-named parties,
 *       the pair is remembered and scores as the same party in future runs.</li>
 * </ol>
 */
@Service
public class LearningService {

    /** Starter keyword rules so a brand-new organisation isn't entirely uncategorised. */
    private static final Map<String, String> SEED_KEYWORDS = new LinkedHashMap<>();

    static {
        put("Payroll", "SALARY", "PAYROLL", "WAGES", "STIPEND");
        put("Taxes", "GST", "TDS", "INCOME TAX", "ADVANCE TAX", "CBDT", "GSTN");
        put("Software & Cloud", "AWS", "AMAZON WEB SERVICES", "AZURE", "GOOGLE CLOUD", "GITHUB", "ATLASSIAN", "SLACK",
                "ZOOM", "NOTION", "MICROSOFT", "DIGITALOCEAN");
        put("Travel", "UBER", "OLA", "MAKEMYTRIP", "INDIGO", "AIR INDIA", "IRCTC", "VISTARA", "AIRLINES", "HOTEL");
        put("Meals", "SWIGGY", "ZOMATO", "RESTAURANT", "CAFE", "STARBUCKS");
        put("Rent", "RENT", "LEASE");
        put("Utilities", "ELECTRICITY", "BESCOM", "MSEB", "WATER", "AIRTEL", "JIO", "VODAFONE", "BROADBAND", "INTERNET");
        put("Bank & Gateway Fees", "BANK CHARGES", "SMS CHARGES", "MDR", "PROCESSING FEE", "ANNUAL FEE", "GST ON CHARGES");
        put("Interest", "INTEREST", "INT PD", "INT CR");
        put("Insurance", "INSURANCE", "LIC", "PREMIUM");
        put("Office Supplies", "AMAZON", "FLIPKART", "STATIONERY");
        put("Refunds", "REFUND", "REVERSAL", "CHARGEBACK");
    }

    private static void put(String category, String... keywords) {
        for (String k : keywords) {
            SEED_KEYWORDS.put(k, category);
        }
    }

    private final MappingTemplateRepository templates;
    private final LearnedSynonymRepository synonyms;
    private final CategoryRuleRepository categoryRules;
    private final CategoryTokenStatRepository tokenStats;
    private final CategoryDocStatRepository docStats;
    private final CounterpartyAliasRepository aliases;
    private final Jsons json;

    public LearningService(MappingTemplateRepository templates, LearnedSynonymRepository synonyms,
                           CategoryRuleRepository categoryRules, CategoryTokenStatRepository tokenStats,
                           CategoryDocStatRepository docStats, CounterpartyAliasRepository aliases, Jsons json) {
        this.templates = templates;
        this.synonyms = synonyms;
        this.categoryRules = categoryRules;
        this.tokenStats = tokenStats;
        this.docStats = docStats;
        this.aliases = aliases;
        this.json = json;
    }

    // ============================================================================================ mapping

    @Transactional(readOnly = true)
    public Map<String, CanonicalField> learnedSynonyms(Long orgId) {
        Map<String, LearnedSynonym> best = new HashMap<>();
        for (LearnedSynonym s : synonyms.findByOrgId(orgId)) {
            best.merge(s.getHeaderNorm(), s, (a, b) -> a.getHits() >= b.getHits() ? a : b);
        }
        Map<String, CanonicalField> out = new HashMap<>();
        best.forEach((h, s) -> out.put(h, CanonicalField.valueOf(s.getFieldName())));
        return out;
    }

    /** A saved template applies only if every header it references still exists in the new file. */
    @Transactional(readOnly = true)
    public Optional<Map<CanonicalField, String>> templateFor(Long orgId, String fingerprint, List<String> headers) {
        return templates.findByOrgIdAndHeaderFingerprint(orgId, fingerprint)
                .map(t -> toEnumMapping(json.read(t.getMappingJson(), new TypeReference<Map<String, String>>() {
                })))
                .filter(m -> headers.containsAll(m.values()));
    }

    @Transactional
    public void rememberMapping(Long orgId, Long sourceId, String fingerprint, List<String> headers,
                                Map<CanonicalField, String> mapping, boolean userConfirmed) {
        Instant now = Instant.now();
        MappingTemplate t = templates.findByOrgIdAndHeaderFingerprint(orgId, fingerprint).orElseGet(() -> {
            MappingTemplate n = new MappingTemplate();
            n.setOrgId(orgId);
            n.setHeaderFingerprint(fingerprint);
            n.setCreatedAt(now);
            return n;
        });
        t.setSourceId(sourceId);
        t.setHeadersJson(json.write(headers));
        t.setMappingJson(json.write(toStringMapping(mapping)));
        t.setUsageCount(t.getUsageCount() + 1);
        t.setUpdatedAt(now);
        templates.save(t);
        if (!userConfirmed) {
            return;
        }
        for (Map.Entry<CanonicalField, String> e : mapping.entrySet()) {
            String norm = FieldMapper.normalizeHeader(e.getValue());
            boolean builtIn = e.getKey().synonyms().stream().anyMatch(s -> FieldMapper.normalizeHeader(s).equals(norm));
            if (norm.isEmpty() || builtIn) {
                continue;
            }
            LearnedSynonym s = synonyms.findByOrgIdAndHeaderNormAndFieldName(orgId, norm, e.getKey().name()).orElseGet(() -> {
                LearnedSynonym n = new LearnedSynonym();
                n.setOrgId(orgId);
                n.setHeaderNorm(norm);
                n.setFieldName(e.getKey().name());
                return n;
            });
            s.setHits(s.getHits() + 1);
            synonyms.save(s);
        }
    }

    public static Map<CanonicalField, String> toEnumMapping(Map<String, String> raw) {
        Map<CanonicalField, String> m = new EnumMap<>(CanonicalField.class);
        if (raw != null) {
            raw.forEach((k, v) -> {
                if (v != null && !v.isBlank()) {
                    m.put(CanonicalField.valueOf(k.toUpperCase(Locale.ROOT)), v);
                }
            });
        }
        return m;
    }

    public static Map<String, String> toStringMapping(Map<CanonicalField, String> m) {
        Map<String, String> out = new LinkedHashMap<>();
        m.forEach((k, v) -> out.put(k.name(), v));
        return out;
    }

    // ============================================================================================ categories

    /**
     * Assigns categories to freshly imported transactions. Order of precedence: category present in the file
     * (also used as training data), exact counterparty rule, Naive Bayes prediction (if confident), seed keywords.
     */
    @Transactional
    public void categorize(Long orgId, List<FinTransaction> txns) {
        Set<String> allFeatures = new HashSet<>();
        for (FinTransaction t : txns) {
            allFeatures.addAll(CategoryClassifier.features(t.getNormCounterparty(), t.getNormDescription()));
        }
        CategoryClassifier classifier = loadClassifier(orgId, allFeatures);
        Map<String, Optional<CategoryRule>> ruleCache = new HashMap<>();
        for (FinTransaction t : txns) {
            if (t.getCategory() != null && !t.getCategory().isBlank()) {
                t.setCategorySource(Enums.CategorySource.IMPORTED);
                t.setCategoryConfidence(BigDecimal.ONE);
                train(orgId, t, t.getCategory(), false);
                continue;
            }
            String cp = t.getNormCounterparty();
            if (cp != null && !cp.isBlank()) {
                Optional<CategoryRule> rule = ruleCache.computeIfAbsent(cp, k -> categoryRules.findByOrgIdAndNormCounterparty(orgId, k));
                if (rule.isPresent()) {
                    t.setCategory(rule.get().getCategory());
                    t.setCategorySource(Enums.CategorySource.RULE);
                    t.setCategoryConfidence(BigDecimal.ONE);
                    continue;
                }
            }
            CategoryClassifier.Prediction p = classifier.predict(
                    CategoryClassifier.features(t.getNormCounterparty(), t.getNormDescription()));
            if (p != null && p.confidence() >= CategoryClassifier.MIN_CONFIDENCE) {
                t.setCategory(p.category());
                t.setCategorySource(Enums.CategorySource.LEARNED);
                t.setCategoryConfidence(BigDecimal.valueOf(p.confidence()));
                continue;
            }
            String seeded = seedCategory(t.getNormCounterparty() + " " + t.getNormDescription());
            if (seeded != null) {
                t.setCategory(seeded);
                t.setCategorySource(Enums.CategorySource.RULE);
                t.setCategoryConfidence(new BigDecimal("0.70"));
            }
        }
    }

    /** A user set the category by hand: remember it for this counterparty and train the model. */
    @Transactional
    public void learnCategory(Long orgId, FinTransaction t, String category) {
        String cp = t.getNormCounterparty();
        if (cp != null && !cp.isBlank()) {
            CategoryRule r = categoryRules.findByOrgIdAndNormCounterparty(orgId, cp).orElseGet(() -> {
                CategoryRule n = new CategoryRule();
                n.setOrgId(orgId);
                n.setNormCounterparty(cp);
                n.setRuleOrigin("LEARNED");
                return n;
            });
            if (!category.equals(r.getCategory())) {
                r.setCategory(category);
                r.setHits(0);
            }
            r.setHits(r.getHits() + 1);
            categoryRules.save(r);
        }
        train(orgId, t, category, true);
    }

    @Transactional
    public CategoryRule upsertRule(Long orgId, String counterparty, String category) {
        String cp = TextNormalizer.normalizeName(counterparty);
        if (cp.isBlank()) {
            cp = TextNormalizer.normalize(counterparty);
        }
        final String key = cp;
        CategoryRule r = categoryRules.findByOrgIdAndNormCounterparty(orgId, key).orElseGet(() -> {
            CategoryRule n = new CategoryRule();
            n.setOrgId(orgId);
            n.setNormCounterparty(key);
            return n;
        });
        r.setCategory(category.trim());
        r.setRuleOrigin("MANUAL");
        r.setHits(Math.max(1, r.getHits()));
        return categoryRules.save(r);
    }

    private void train(Long orgId, FinTransaction t, String category, boolean strong) {
        String cat = category.trim();
        int weight = strong ? 2 : 1; // a human decision counts more than an imported label
        CategoryDocStat d = docStats.findByOrgIdAndCategory(orgId, cat).orElseGet(() -> {
            CategoryDocStat n = new CategoryDocStat();
            n.setOrgId(orgId);
            n.setCategory(cat);
            return n;
        });
        d.setDocs(d.getDocs() + weight);
        docStats.save(d);
        for (String token : CategoryClassifier.features(t.getNormCounterparty(), t.getNormDescription())) {
            String tok = token.length() > 80 ? token.substring(0, 80) : token;
            CategoryTokenStat s = tokenStats.findByOrgIdAndTokenAndCategory(orgId, tok, cat).orElseGet(() -> {
                CategoryTokenStat n = new CategoryTokenStat();
                n.setOrgId(orgId);
                n.setToken(tok);
                n.setCategory(cat);
                return n;
            });
            s.setHits(s.getHits() + weight);
            tokenStats.save(s);
        }
    }

    private CategoryClassifier loadClassifier(Long orgId, Collection<String> features) {
        Map<String, Map<String, Integer>> tokens = new HashMap<>();
        if (!features.isEmpty()) {
            for (CategoryTokenStat s : tokenStats.findByOrgIdAndTokenIn(orgId, features)) {
                tokens.computeIfAbsent(s.getToken(), k -> new HashMap<>()).put(s.getCategory(), s.getHits());
            }
        }
        Map<String, Integer> docs = new HashMap<>();
        for (CategoryDocStat d : docStats.findByOrgId(orgId)) {
            docs.put(d.getCategory(), d.getDocs());
        }
        return new CategoryClassifier(tokens, docs);
    }

    static String seedCategory(String text) {
        String t = " " + TextNormalizer.normalize(text) + " ";
        for (Map.Entry<String, String> e : SEED_KEYWORDS.entrySet()) {
            if (t.contains(" " + e.getKey() + " ")) {
                return e.getValue();
            }
        }
        return null;
    }

    // ============================================================================================ aliases

    @Transactional(readOnly = true)
    public BiPredicate<String, String> aliasPredicate(Long orgId) {
        Set<String> pairs = new HashSet<>();
        for (CounterpartyAlias a : aliases.findByOrgId(orgId)) {
            pairs.add(a.getNameA() + "|" + a.getNameB());
            pairs.add(a.getNameB() + "|" + a.getNameA());
        }
        return (x, y) -> pairs.contains(x + "|" + y);
    }

    /** Records that two names are the same party, unless they are already near-identical. */
    @Transactional
    public void learnAlias(Long orgId, String a, String b) {
        if (a == null || b == null || a.isBlank() || b.isBlank() || Similarity.names(a, b) >= 0.9) {
            return;
        }
        String first = a.compareTo(b) <= 0 ? a : b;
        String second = a.compareTo(b) <= 0 ? b : a;
        String x = trim(first);
        String y = trim(second);
        CounterpartyAlias alias = aliases.findByOrgIdAndNameAAndNameB(orgId, x, y).orElseGet(() -> {
            CounterpartyAlias n = new CounterpartyAlias();
            n.setOrgId(orgId);
            n.setNameA(x);
            n.setNameB(y);
            return n;
        });
        alias.setConfirmations(alias.getConfirmations() + 1);
        aliases.save(alias);
    }

    private static String trim(String s) {
        return s.length() > 255 ? s.substring(0, 255) : s;
    }

    // ============================================================================================ admin view

    @Transactional(readOnly = true)
    public Map<String, Object> overview(Long orgId) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("templates", templates.findByOrgIdOrderByUpdatedAtDesc(orgId));
        out.put("synonyms", synonyms.findByOrgId(orgId));
        out.put("categoryRules", categoryRules.findByOrgIdOrderByHitsDesc(orgId));
        out.put("aliases", aliases.findByOrgId(orgId));
        out.put("categoryModel", docStats.findByOrgId(orgId));
        return out;
    }

    @Transactional
    public void deleteTemplate(Long orgId, Long id) {
        templates.findByIdAndOrgId(id, orgId).ifPresent(templates::delete);
    }

    @Transactional
    public void deleteSynonym(Long orgId, Long id) {
        synonyms.findByIdAndOrgId(id, orgId).ifPresent(synonyms::delete);
    }

    @Transactional
    public void deleteCategoryRule(Long orgId, Long id) {
        categoryRules.findByIdAndOrgId(id, orgId).ifPresent(categoryRules::delete);
    }

    @Transactional
    public void deleteAlias(Long orgId, Long id) {
        aliases.findByIdAndOrgId(id, orgId).ifPresent(aliases::delete);
    }
}
