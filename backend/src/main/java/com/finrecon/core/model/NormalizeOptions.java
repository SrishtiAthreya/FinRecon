package com.finrecon.core.model;

/**
 * Per-source options that change how raw values are interpreted.
 *
 * @param dayFirst         prefer dd/MM over MM/dd when a date column is ambiguous
 * @param defaultCurrency  ISO code used when a row has no currency
 * @param signConvention   meaning of a lone signed amount column
 * @param invertDirection  flip the final direction (e.g. a ledger exported from the books' perspective)
 */
public record NormalizeOptions(boolean dayFirst, String defaultCurrency, SignConvention signConvention,
                               boolean invertDirection) {

    public static NormalizeOptions defaults() {
        return new NormalizeOptions(true, "INR", SignConvention.POSITIVE_IS_INFLOW, false);
    }
}
