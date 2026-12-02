package com.finrecon.core.model;

import java.util.List;

/**
 * The standard (canonical) transaction schema every input is normalized into.
 * Each field carries the header synonyms we recognise out of the box; organisations
 * extend these at runtime through learned synonyms and saved mapping templates.
 */
public enum CanonicalField {
    TXN_DATE(true, List.of("date", "txn date", "transaction date", "posting date", "post date", "tran date",
            "booking date", "trans date", "entry date", "voucher date", "invoice date", "bill date", "doc date",
            "document date", "created at", "created", "payment date", "settlement date", "timestamp")),
    VALUE_DATE(false, List.of("value date", "value dt", "val date", "effective date")),
    AMOUNT(false, List.of("amount", "amt", "txn amount", "transaction amount", "net amount", "total",
            "total amount", "grand total", "invoice amount", "invoice total", "amount due", "payment amount",
            "gross amount", "value", "sum", "amount inr", "amount usd", "settled amount", "billed amount")),
    DEBIT(false, List.of("debit", "debit amount", "withdrawal", "withdrawals", "withdrawal amt", "withdrawal amount",
            "dr", "dr amount", "debits", "paid out", "money out", "outflow", "spent")),
    CREDIT(false, List.of("credit", "credit amount", "deposit", "deposits", "deposit amt", "deposit amount",
            "cr", "cr amount", "credits", "paid in", "money in", "inflow", "received")),
    DR_CR_INDICATOR(false, List.of("dr cr", "drcr", "dr/cr", "cr dr", "debit credit", "type", "txn type",
            "transaction type", "d c", "indicator", "direction", "nature")),
    CURRENCY(false, List.of("currency", "ccy", "curr", "currency code", "cur")),
    DESCRIPTION(false, List.of("description", "narration", "particulars", "details", "remarks", "memo",
            "transaction details", "transaction description", "txn description", "notes", "narrative",
            "transaction remarks", "item description")),
    COUNTERPARTY(false, List.of("counterparty", "payee", "payer", "beneficiary", "vendor", "vendor name",
            "supplier", "supplier name", "customer", "customer name", "merchant", "merchant name", "party",
            "party name", "name", "ledger name", "account name", "bill from", "seller")),
    REFERENCE(false, List.of("reference", "ref", "ref no", "reference no", "reference number", "ref number",
            "utr", "utr no", "transaction id", "txn id", "chq no", "cheque no", "cheque number", "chq ref no",
            "chq/ref no", "voucher no", "voucher number", "payment id", "order id", "rrn", "trace number",
            "instrument no", "document no")),
    INVOICE_NUMBER(false, List.of("invoice no", "invoice number", "invoice", "invoice id", "inv no", "bill no",
            "bill number", "invoice ref", "po number")),
    ACCOUNT(false, List.of("account", "account no", "account number", "acct", "acct no", "gl account",
            "gl code", "ledger", "bank account")),
    CATEGORY(false, List.of("category", "expense category", "expense type", "head", "expense head", "class")),
    BALANCE(false, List.of("balance", "closing balance", "running balance", "available balance", "bal"));

    private final boolean required;
    private final List<String> synonyms;

    CanonicalField(boolean required, List<String> synonyms) {
        this.required = required;
        this.synonyms = synonyms;
    }

    public boolean isRequired() {
        return required;
    }

    public List<String> synonyms() {
        return synonyms;
    }
}
