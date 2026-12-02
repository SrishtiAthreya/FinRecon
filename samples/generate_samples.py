"""
Generates the FinRecon demo dataset for "Demo Co" (INR, January 2026).

Run:  python samples/generate_samples.py      (needs: pip install openpyxl reportlab)

Each file is designed to exercise a specific capability; see samples/README.md for the walkthrough.
"""
import csv
import json
import os

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(HERE, "data")
os.makedirs(OUT, exist_ok=True)


def inr(x):
    """Indian digit grouping: 118000 -> 1,18,000.00"""
    s = f"{x:.2f}"
    whole, frac = s.split(".")
    if len(whole) > 3:
        head, tail = whole[:-3], whole[-3:]
        groups = []
        while len(head) > 2:
            groups.insert(0, head[-2:])
            head = head[:-2]
        if head:
            groups.insert(0, head)
        whole = ",".join(groups + [tail])
    return f"{whole}.{frac}"


# ----------------------------------------------------------------------------------------------------------
# 1. HDFC-style bank statement CSV with a preamble, Withdrawal/Deposit columns and a closing-balance footer
# ----------------------------------------------------------------------------------------------------------
BANK_JAN = [
    # date, narration, ref, withdrawal, deposit
    ("02/01/26", "NEFT-HDFC0001234-ACME SUPPLIES PVT LTD-INV1043", "N002260012345", 118000.00, None),
    ("03/01/26", "UPI/600311223344/CAFE COFFEE DAY/okaxis", "600311223344", 250.00, None),
    ("03/01/26", "UPI/600311223399/CAFE COFFEE DAY/okaxis", "600311223399", 250.00, None),
    ("05/01/26", "ACH D- AMAZON WEB SERVICES INDIA-AWS JAN", "ACH0501AWS", 12450.75, None),
    ("07/01/26", "NEFT CR-GLOBEX CORP-PAYMENT INV-S-221", "N007260098765", None, 250000.00),
    ("08/01/26", "IMPS/600811112222/ZENITH TRAVELS/flight BLR-DEL", "600811112222", 36800.00, None),
    ("10/01/26", "SALARY BATCH JAN 2026 - 12 EMPLOYEES", "SAL202601", 485000.00, None),
    ("12/01/26", "UPI/601222334455/UBER INDIA/ride", "601222334455", 642.30, None),
    ("14/01/26", "NEFT CR-RAZORPAY SOFTWARE-RZP-SETL-0114", "N014260055501", None, 98230.40),
    ("15/01/26", "NEFT-HDFC0004455-PRESTIGE ESTATES-OFFICE RENT JAN", "N015260077788", 150000.00, None),
    ("18/01/26", "ACH D- BESCOM ELECTRICITY BILL", "ACH1801BESCOM", 8940.00, None),
    ("20/01/26", "GST PAYMENT CBDT GSTN CPIN 26012000123", "CPIN26012000123", 54000.00, None),
    ("22/01/26", "NEFT-HDFC0001234-ACME SUPPLIES PVT LTD-INV1061", "N022260012399", 23600.00, None),
    ("24/01/26", "UPI/602433445566/AMZN MKTP IN/okicici", "602433445566", 3499.00, None),
    ("26/01/26", "NEFT CR-INITECH LLC-INV-S-230", "N026260044412", None, 120000.00),
    ("28/01/26", "UPI/602877665544/GITHUB INC/card", "602877665544", 1764.00, None),
    ("30/01/26", "IMPS/603011119999/WAYNE LOGISTICS/freight", "603011119999", 15000.00, None),
    ("31/01/26", "SMS CHARGES FOR QTR + GST", "", 236.00, None),
    ("31/01/26", "INTEREST CREDIT SB A/C", "", None, 1245.00),
]


def write_bank(path, rows, opening, period_label):
    bal = opening
    with open(path, "w", newline="", encoding="utf-8") as f:
        w = csv.writer(f)
        w.writerow(["HDFC BANK LTD"])
        w.writerow([f"Statement of account for {period_label}"])
        w.writerow(["Account No: XXXXXXXX4521", "", "Customer: DEMO CO PRIVATE LIMITED"])
        w.writerow([])
        w.writerow(["Date", "Narration", "Chq./Ref.No.", "Value Dt", "Withdrawal Amt.", "Deposit Amt.", "Closing Balance"])
        for d, narr, ref, wd, dep in rows:
            bal = bal - (wd or 0) + (dep or 0)
            w.writerow([d, narr, ref, d, inr(wd) if wd else "", inr(dep) if dep else "", inr(bal)])
        w.writerow([])
        w.writerow(["", "Closing Balance", "", "", "", "", inr(bal)])
    return bal


closing_jan = write_bank(os.path.join(OUT, "01_bank_hdfc_jan2026.csv"), BANK_JAN, 1250000.00,
                         "01/01/2026 to 31/01/2026")

# ----------------------------------------------------------------------------------------------------------
# 2. Overlapping statement (25 Jan - 10 Feb): exact duplicates are skipped, one re-formatted row is flagged
# ----------------------------------------------------------------------------------------------------------
overlap = [r for r in BANK_JAN if r[0] >= "26/01/26" and r[0].endswith("01/26")]
# the bank re-exported one Jan row with a truncated narration and no reference -> fuzzy duplicate suspect
overlap = [("30/01/26", "IMPS/603011119999/WAYNE LOGIST", "", 15000.00, None) if r[1].startswith("IMPS/603011119999") else r
           for r in overlap]
BANK_FEB = [
    ("02/02/26", "NEFT CR-GLOBEX CORP-INV-S-235", "N002260211111", None, 75000.00),
    ("03/02/26", "CHQ PAID-000457-STARK INDUSTRIES", "000457", 40000.00, None),
    ("05/02/26", "ACH D- AMAZON WEB SERVICES INDIA-AWS FEB", "ACH0502AWS", 12980.10, None),
    ("07/02/26", "UPI/603722334411/SWIGGY/okaxis", "603722334411", 520.00, None),
]
write_bank(os.path.join(OUT, "02_bank_hdfc_26jan_10feb2026_overlap.csv"), overlap + BANK_FEB, 1100000.00,
           "26/01/2026 to 10/02/2026")

# ----------------------------------------------------------------------------------------------------------
# 3. Books (Tally-style cash/bank book). "Payment"/"Receipt" are not standard headers -> the first upload asks
#    for a mapping, saves it as a template, and the February file then imports with no questions.
# ----------------------------------------------------------------------------------------------------------
LEDGER_HEADERS = ["Voucher Date", "Voucher No", "Party Name", "Narration", "Payment", "Receipt", "Ref/Invoice No"]
LEDGER_JAN = [
    ("2026-01-01", "PV-0101", "Acme Supplies Pvt. Ltd.", "Office furniture - invoice INV-1043", 118000.00, None, "INV-1043"),
    ("2026-01-03", "PV-0102", "Cafe Coffee Day", "Client meeting coffee", 250.00, None, ""),
    ("2026-01-03", "PV-0103", "Cafe Coffee Day", "Client meeting coffee", 250.00, None, ""),
    ("2026-01-05", "PV-0104", "Amazon Web Services", "AWS cloud hosting Jan", 12450.75, None, "AWS-JAN-26"),
    ("2026-01-06", "RV-0101", "Globex Corporation", "Receipt against INV-S-221", None, 250000.00, "INV-S-221"),
    ("2026-01-06", "PV-0105", "Zenith Travels", "Flight BLR-DEL for sales team", 36800.00, None, "ZT-8841"),
    ("2026-01-10", "PV-0106", "Salary Payable", "Salary for January 2026", 485000.00, None, ""),
    ("2026-01-12", "PV-0107", "Uber India", "Local conveyance", 642.30, None, ""),
    ("2026-01-13", "RV-0102", "Razorpay", "Razorpay settlement RZP-SETL-0114 (Hooli order 7781)", None, 60000.00, "RZP-SETL-0114"),
    ("2026-01-13", "RV-0103", "Razorpay", "Razorpay settlement RZP-SETL-0114 (Pied Piper order 7790)", None, 38230.40, "RZP-SETL-0114"),
    ("2026-01-15", "PV-0108", "Prestige Estates", "Office rent January", 150000.00, None, ""),
    ("2026-01-17", "PV-0109", "BESCOM", "Electricity Dec-Jan", 8940.00, None, ""),
    ("2026-01-20", "PV-0110", "GST Department", "GST payment for December", 54000.00, None, "CPIN26012000123"),
    ("2026-01-21", "PV-0111", "Acme Supplies Pvt. Ltd.", "Printer cartridges - invoice INV-1061", 23000.00, None, "INV-1061"),
    ("2026-01-23", "PV-0112", "Amazon Seller Services", "Office supplies", 3499.00, None, ""),
    ("2026-01-26", "RV-0104", "Initech LLC", "Receipt against INV-S-230", None, 120000.00, "INV-S-230"),
    ("2026-01-28", "PV-0113", "GitHub", "GitHub Team plan", 1764.00, None, ""),
    ("2026-01-29", "PV-0114", "Stark Industries", "Cheque 000457 issued - equipment", 40000.00, None, "000457"),
    ("2026-01-31", "RV-0105", "Globex Corporation", "Receipt against INV-S-235", None, 75000.00, "INV-S-235"),
]
LEDGER_FEB = [
    ("2026-02-05", "PV-0201", "Amazon Web Services", "AWS cloud hosting Feb", 12980.10, None, "AWS-FEB-26"),
    ("2026-02-07", "PV-0202", "Swiggy", "Team lunch", 520.00, None, ""),
]


def write_ledger(path, rows):
    with open(path, "w", newline="", encoding="utf-8") as f:
        w = csv.writer(f)
        w.writerow(LEDGER_HEADERS)
        for r in rows:
            w.writerow([r[0], r[1], r[2], r[3], f"{r[4]:.2f}" if r[4] else "", f"{r[5]:.2f}" if r[5] else "", r[6]])


write_ledger(os.path.join(OUT, "03_books_ledger_jan2026.csv"), LEDGER_JAN)
write_ledger(os.path.join(OUT, "04_books_ledger_feb2026.csv"), LEDGER_FEB)

# ----------------------------------------------------------------------------------------------------------
# 5. Payment gateway settlements as nested JSON (records found automatically inside "data.items")
# ----------------------------------------------------------------------------------------------------------
gateway = {
    "entity": "collection",
    "data": {
        "count": 2,
        "items": [
            {"settlement_id": "setl_RZP_SETL_0114", "created_at": "2026-01-14T10:05:00+05:30", "amount": 98230.40,
             "currency": "INR", "type": "credit", "description": "Settlement RZP-SETL-0114", "utr": "N014260055501",
             "fees": {"total": 1769.60, "tax": 270.00}},
            {"settlement_id": "setl_RZP_SETL_0128", "created_at": "2026-01-28T10:02:00+05:30", "amount": 45210.00,
             "currency": "INR", "type": "credit", "description": "Settlement RZP-SETL-0128", "utr": "N029260066602",
             "fees": {"total": 790.00, "tax": 120.00}},
        ],
    },
}
with open(os.path.join(OUT, "05_gateway_razorpay_jan2026.json"), "w", encoding="utf-8") as f:
    json.dump(gateway, f, indent=2)

# ----------------------------------------------------------------------------------------------------------
# 6. Corporate card statement as Excel: positive amounts are spend (card source = POSITIVE_IS_OUTFLOW)
# ----------------------------------------------------------------------------------------------------------
try:
    from openpyxl import Workbook
    from datetime import date

    wb = Workbook()
    ws = wb.active
    ws.title = "Transactions"
    ws.append(["Corporate Card Statement - Billing cycle Jan 2026"])
    ws.append([])
    ws.append(["Transaction Date", "Merchant Name", "Card Number", "Amount", "Category"])
    for d, m, a, c in [
        (date(2026, 1, 4), "ZOMATO ORDER", 1240.00, "Meals"),
        (date(2026, 1, 9), "MAKEMYTRIP HOTEL DELHI", 18450.00, "Travel"),
        (date(2026, 1, 16), "ZOOM VIDEO COMMUNICATIONS", 1350.00, "Software & Cloud"),
        (date(2026, 1, 19), "OLA CABS", 410.50, ""),
        (date(2026, 1, 25), "NOTION LABS", 1600.00, ""),
        (date(2026, 1, 27), "ZOMATO ORDER", 980.00, ""),
    ]:
        ws.append([d, m, "XXXX-XXXX-XXXX-7788", a, c])
        ws.cell(row=ws.max_row, column=1).number_format = "DD/MM/YYYY"
        ws.cell(row=ws.max_row, column=4).number_format = "#,##0.00"
    wb.save(os.path.join(OUT, "06_card_statement_jan2026.xlsx"))
except ImportError:
    print("openpyxl not installed; skipping the Excel sample")

# ----------------------------------------------------------------------------------------------------------
# 7. A vendor invoice PDF (text-based) -> one payable transaction with invoice number INV-1043
# ----------------------------------------------------------------------------------------------------------
try:
    from reportlab.lib.pagesizes import A4
    from reportlab.pdfgen import canvas

    def invoice_pdf(path, number, date_str, lines, vendor="Acme Supplies Pvt Ltd"):
        c = canvas.Canvas(path, pagesize=A4)
        y = 800
        for text, size in [(vendor, 16), ("GSTIN: 29ABCDE1234F1Z5", 9), ("42 Industrial Area, Bengaluru 560058", 9),
                           ("", 9), ("TAX INVOICE", 14), (f"Invoice No: {number}", 10), (f"Invoice Date: {date_str}", 10),
                           ("Bill To: Demo Co Private Limited", 10), ("Due Date: 30 days from invoice date", 10), ("", 10)]:
            c.setFont("Helvetica-Bold" if size >= 14 else "Helvetica", size)
            c.drawString(50, y, text)
            y -= size + 8
        subtotal = 0
        c.setFont("Helvetica", 10)
        for desc, amt in lines:
            c.drawString(50, y, desc)
            c.drawRightString(540, y, inr(amt))
            subtotal += amt
            y -= 18
        gst = round(subtotal * 0.18, 2)
        for label, val in [("Subtotal", subtotal), ("GST 18%", gst), ("Grand Total", subtotal + gst)]:
            c.setFont("Helvetica-Bold" if label == "Grand Total" else "Helvetica", 11)
            c.drawString(350, y, label)
            c.drawRightString(540, y, ("Rs. " if label == "Grand Total" else "") + inr(val))
            y -= 18
        c.save()

    invoice_pdf(os.path.join(OUT, "07_invoice_acme_INV-1043.pdf"), "INV-1043", "28/12/2025",
                [("Ergonomic office chairs x 10", 60000.00), ("Standing desks x 4", 40000.00)])
except ImportError:
    print("reportlab not installed; skipping the PDF sample")

print("Samples written to", OUT)
