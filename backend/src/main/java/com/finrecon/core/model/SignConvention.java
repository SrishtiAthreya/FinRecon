package com.finrecon.core.model;

/** How to read a single signed amount column when no debit/credit indicator exists. */
public enum SignConvention {
    /** +100 means money came in, -100 means money went out (most bank exports). */
    POSITIVE_IS_INFLOW,
    /** +100 means money went out (expense reports, payable invoices, card statements). */
    POSITIVE_IS_OUTFLOW
}
