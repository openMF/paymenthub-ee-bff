/**
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements. See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership. The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License. You may obtain a copy of the License at
 * <p>
 * http://www.apache.org/licenses/LICENSE-2.0
 * <p>
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied. See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */
package org.apache.fineract.api;

import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.List;
import org.apache.fineract.operations.Transfer;
import org.supercsv.io.CsvListWriter;
import org.supercsv.prefs.CsvPreference;

/**
 * The batch result file: one CSV row per transfer, with no header (as before).
 *
 * <p>
 * It was written by joining fields with commas, unquoted. errorInformation is JSON full of commas, so every failed row
 * spread across extra columns; a null amount threw, and the file was never written; and a value starting with =, +, -
 * or @ was a formula when the file was opened in a spreadsheet (PHEE-504).
 * </p>
 */
final class BatchResultFile {

    private BatchResultFile() {}

    static void write(List<Transfer> transfers, Writer out) throws IOException {
        // the writer's owner closes the stream; CsvListWriter only flushes it here
        CsvListWriter csv = new CsvListWriter(out, CsvPreference.STANDARD_PREFERENCE);
        for (Transfer transfer : transfers) {
            List<String> row = new ArrayList<>();
            row.add(text(transfer.getTransactionId()));
            row.add(transfer.getStatus() == null ? "" : transfer.getStatus().name());
            row.add(text(transfer.getPayeeDfspId()));
            row.add(text(transfer.getPayeePartyId()));
            row.add(text(transfer.getPayerDfspId()));
            row.add(text(transfer.getPayerPartyId()));
            row.add(transfer.getAmount() == null ? "" : transfer.getAmount().toPlainString());
            row.add(text(transfer.getCurrency()));
            row.add(text(transfer.getErrorInformation()));
            row.add(transfer.getStartedAt() == null ? "" : transfer.getStartedAt().toString());
            row.add(transfer.getCompletedAt() == null ? "" : transfer.getCompletedAt().toString());
            csv.write(row);
        }
        csv.flush();
    }

    /**
     * A text value, with a leading formula character neutralised; null is empty. A + or - followed only by a number
     * or a phone number (+254712345678) is left alone: a spreadsheet shows the added ' in a CSV.
     */
    static String text(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        char first = value.charAt(0);
        if ((first == '+' || first == '-') && value.substring(1).matches("[0-9][0-9 ().-]*")) {
            return value;
        }
        return first == '=' || first == '+' || first == '-' || first == '@' || first == '\t' || first == '\r' ? "'" + value : value;
    }
}
