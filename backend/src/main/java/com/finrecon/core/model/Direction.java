package com.finrecon.core.model;

/** Cash direction from the organisation's point of view. Avoids debit/credit ambiguity between bank and books. */
public enum Direction {
    INFLOW, OUTFLOW;

    public Direction flip() {
        return this == INFLOW ? OUTFLOW : INFLOW;
    }
}
