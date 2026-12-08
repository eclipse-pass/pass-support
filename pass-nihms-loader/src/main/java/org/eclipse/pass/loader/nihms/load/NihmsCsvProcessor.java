/*
 * Copyright 2023 Johns Hopkins University
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.eclipse.pass.loader.nihms.load;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.apache.commons.io.input.BOMInputStream;
import org.apache.commons.lang3.StringUtils;
import org.eclipse.pass.loader.nihms.model.NihmsPublication;
import org.eclipse.pass.loader.nihms.model.NihmsStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Reads the CSV downloaded from the NIHMS institutional monitor. The CSV has one row per manuscript, and a
 * manuscript may list several grants. Each manuscript and grant combination is converted to a
 * {@link NihmsPublication} and passed to a consumer.
 *
 * @author Karen Hanson
 */
public class NihmsCsvProcessor {

    private static final Logger LOG = LoggerFactory.getLogger(NihmsCsvProcessor.class);

    static final String NIHMSID_HEADER = "NIHMSID";
    static final String PMID_HEADER = "PMID";
    static final String PMCID_HEADER = "PMCID";
    static final String TITLE_HEADER = "manuscript-title";
    static final String STATUS_HEADER = "current-status";
    static final String DAYS_IN_STATUS_HEADER = "days-in-current-status";
    static final String SUBMISSION_DATE_HEADER = "submission-date";
    static final String INITIAL_APPROVAL_HEADER = "initial-approval-date";
    static final String TAGGING_COMPLETE_HEADER = "tagging-completion-date";
    static final String GRANTS_HEADER = "grant-project-employee-id";

    private static final List<String> REQUIRED_HEADERS = List.of(
        NIHMSID_HEADER, PMID_HEADER, PMCID_HEADER, TITLE_HEADER, STATUS_HEADER, DAYS_IN_STATUS_HEADER,
        SUBMISSION_DATE_HEADER, INITIAL_APPROVAL_HEADER, TAGGING_COMPLETE_HEADER, GRANTS_HEADER);

    private static final String GRANT_SEPARATOR = "|";

    private static final CSVFormat CSV_FORMAT = CSVFormat.DEFAULT.builder()
        .setHeader()
        .setSkipHeaderRecord(true)
        .setIgnoreHeaderCase(true)
        .setTrim(true)
        .get();

    private final Path filePath;

    private int recCount = 0;
    private int skipCount = 0;
    private int failCount = 0;

    /**
     * Set the file path of the NIHMS CSV to read in
     *
     * @param filePath path to NIHMS CSV
     */
    public NihmsCsvProcessor(Path filePath) {
        this.filePath = filePath;
    }

    /**
     * Cycles through the CSV, converting each manuscript and grant combination to a NihmsPublication, and then
     * using the consumer provided to process the record. A record that the consumer rejects with a
     * {@link NihmsRowSkippedException} is counted as skipped, any other exception is counted as a failure.
     * Neither stops the processing of the remaining records.
     *
     * @param pubConsumer the consumer
     * @throws RuntimeException if the file cannot be read or does not have the expected headers
     */
    public void processCsv(Consumer<NihmsPublication> pubConsumer) {
        LOG.info("Starting to process file: {}", filePath);
        try (BufferedReader br = new BufferedReader(new InputStreamReader(
                 BOMInputStream.builder().setInputStream(Files.newInputStream(filePath)).get(),
                 StandardCharsets.UTF_8));
             CSVParser parser = CSV_FORMAT.parse(br)) {

            validateHeaders(parser.getHeaderMap());
            for (CSVRecord row : parser) {
                consumeRow(row, pubConsumer);
            }
        } catch (Exception e) {
            String msg = String.format("A problem occurred while processing the csv with path %s", filePath);
            throw new RuntimeException(msg, e);
        }
        LOG.info("{} records were processed: {} loaded, {} skipped, {} failed.", recCount,
            recCount - skipCount - failCount, skipCount, failCount);
    }

    /**
     * @return the number of manuscript and grant combinations read
     */
    public int getRecordCount() {
        return recCount;
    }

    /**
     * @return the number of records that were skipped because they do not apply to PASS
     */
    public int getSkipCount() {
        return skipCount;
    }

    /**
     * @return the number of records that failed to load
     */
    public int getFailCount() {
        return failCount;
    }

    private void consumeRow(CSVRecord row, Consumer<NihmsPublication> pubConsumer) {
        if (!row.isConsistent()) {
            recCount = recCount + 1;
            failCount = failCount + 1;
            LOG.error("CSV row {} does not have the same number of columns as the header. The record was not "
                + "imported.", row.getRecordNumber());
            return;
        }
        String nihmsId = row.get(NIHMSID_HEADER);
        String pmid = row.get(PMID_HEADER);
        String currentStatus = row.get(STATUS_HEADER);
        String[] grantNumbers = StringUtils.split(row.get(GRANTS_HEADER), GRANT_SEPARATOR);

        if (grantNumbers == null || grantNumbers.length == 0) {
            recCount = recCount + 1;
            failCount = failCount + 1;
            LOG.error("CSV row {} with PMID {} and NIHMS ID {} has no grant. The record was not imported.",
                row.getRecordNumber(), pmid, nihmsId);
            return;
        }

        for (String grantNumber : grantNumbers) {
            recCount = recCount + 1;
            try {
                if (NihmsStatus.isNotLoaded(currentStatus)) {
                    throw new NihmsRowSkippedException(String.format(
                        "Manuscripts with the NIHMS current-status \"%s\" are not loaded", currentStatus));
                }
                NihmsPublication pub = new NihmsPublication(
                    NihmsStatus.fromCurrentStatus(currentStatus), pmid, grantNumber, nihmsId,
                    row.get(PMCID_HEADER), row.get(SUBMISSION_DATE_HEADER), row.get(INITIAL_APPROVAL_HEADER),
                    row.get(TAGGING_COMPLETE_HEADER), row.get(TITLE_HEADER),
                    Integer.parseInt(row.get(DAYS_IN_STATUS_HEADER)));
                LOG.debug("NIHMS record PMID={}, NIHMS ID={} and grant={} is being processed", pmid, nihmsId,
                    grantNumber);
                pubConsumer.accept(pub);
                LOG.info("NIHMS record PMID={}, NIHMS ID={} and grant={} was processed successfully", pmid,
                    nihmsId, grantNumber);
            } catch (NihmsRowSkippedException ex) {
                skipCount = skipCount + 1;
                LOG.info("Skipped NIHMS record PMID={}, NIHMS ID={} and grant={}: {}", pmid, nihmsId, grantNumber,
                    ex.getMessage());
            } catch (Exception ex) {
                failCount = failCount + 1;
                LOG.error("A problem occurred while processing csv row {} with PMID {}, NIHMS ID {} and grant {}. "
                    + "The record was not imported successfully.", row.getRecordNumber(), pmid, nihmsId,
                    grantNumber, ex);
            }
        }
    }

    /**
     * Validates that the CSV has the columns that are read. All missing columns are logged before failing.
     */
    private void validateHeaders(Map<String, Integer> headerMap) {
        List<String> missing = REQUIRED_HEADERS.stream()
            .filter(header -> headerMap.keySet().stream().noneMatch(header::equalsIgnoreCase))
            .toList();
        if (!missing.isEmpty()) {
            LOG.error("File at path \"{}\" is missing expected headers: {}", filePath, missing);
            throw new RuntimeException("The headers were not as expected, aborting import");
        }
    }

}
