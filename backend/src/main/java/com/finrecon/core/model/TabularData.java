package com.finrecon.core.model;

import java.util.List;
import java.util.Map;

/**
 * A parsed table: the detected header row and the data rows keyed by header.
 * Every input format (CSV, Excel, JSON, XML, PDF) is reduced to this shape first.
 *
 * @param headers        header labels as they appeared in the file (deduplicated)
 * @param rows           data rows; each map preserves header order
 * @param headerRowIndex 0-based index of the header row in the original grid (for error messages)
 * @param preamble       lines that appeared above the header (bank name, account no, period...)
 */
public record TabularData(List<String> headers, List<Map<String, String>> rows, int headerRowIndex,
                          List<String> preamble) {

    public int dataRowNumber(int rowIdx) {
        // 1-based, as a user sees it in a spreadsheet
        return headerRowIndex + rowIdx + 2;
    }
}
