package com.finrecon.core.model;

public enum SourceType {
    BANK, LEDGER, PAYMENT_GATEWAY, CARD, INVOICE_PAYABLE, INVOICE_RECEIVABLE, OTHER;

    /** Sources that represent real cash movement and are safe to use for spend analytics without double counting. */
    public boolean isCashSource() {
        return this == BANK || this == CARD;
    }
}
