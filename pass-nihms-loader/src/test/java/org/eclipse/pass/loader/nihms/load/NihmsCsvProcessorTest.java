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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.net.URISyntaxException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

import org.eclipse.pass.loader.nihms.model.NihmsPublication;
import org.eclipse.pass.loader.nihms.model.NihmsStatus;
import org.junit.jupiter.api.Test;

/**
 * Tests that the CSVProcessor pulls records and consumes them as NihmsPublications
 * Also checks that badly formatted headings in the CSV are caught as exception
 *
 * @author Karen Hanson
 */
public class NihmsCsvProcessorTest {

    private static Path resource(String name) throws URISyntaxException {
        return Paths.get(NihmsCsvProcessorTest.class.getResource(name).toURI());
    }

    /**
     * Check the CSV is read, a manuscript with several grants becomes one record per grant, and rows that
     * cannot be read are counted as failures without stopping the rest of the file
     */
    @Test
    public void testReadCsv() throws URISyntaxException {
        NihmsCsvProcessor processor = new NihmsCsvProcessor(resource("/nihms_monitor_data.csv"));
        List<NihmsPublication> pubs = new ArrayList<>();

        processor.processCsv(pubs::add);

        assertEquals(4, pubs.size());

        NihmsPublication pub = pubs.get(0);
        assertEquals("12345678", pub.getPmid());
        assertEquals("PMC3453453", pub.getPmcId());
        assertEquals("NIHMS678678", pub.getNihmsId());
        assertEquals("678678", pub.getRawNihmsId());
        assertEquals("A12 BC000001", pub.getGrantNumber());
        assertEquals(NihmsStatus.COMPLETE, pub.getNihmsStatus());
        assertEquals(12, pub.getDaysInCurrentStatus());
        assertEquals("2016-04-04 10:11:12", pub.getSubmissionDate());
        assertEquals("2016-04-05 08:00:00", pub.getInitialApprovalDate());
        assertEquals("2016-04-12 09:30:00", pub.getTaggingCompleteDate());
        assertEquals("A title made up to test with", pub.getArticleTitle());
        assertTrue(pub.hasInitialApproval());
        assertTrue(pub.isTaggingComplete());

        pub = pubs.get(1);
        assertEquals("34567890", pub.getPmid());
        assertNull(pub.getPmcId());
        assertEquals("NIHMS789789", pub.getNihmsId());
        assertEquals("B23 DE000002", pub.getGrantNumber());
        assertEquals(NihmsStatus.AWAITING_USER, pub.getNihmsStatus());
        assertEquals(45, pub.getDaysInCurrentStatus());
        assertEquals("Another title, made up to test with", pub.getArticleTitle());
        assertTrue(pub.isStalled(30));
        assertFalse(pub.isStalled(46));

        pub = pubs.get(2);
        assertEquals("34567890", pub.getPmid());
        assertEquals("NIHMS789789", pub.getNihmsId());
        assertEquals("R15 LM239488", pub.getGrantNumber());

        pub = pubs.get(3);
        assertNull(pub.getPmid());
        assertFalse(pub.hasPmid());
        assertNull(pub.getPmcId());
        assertEquals("NIHMS890890", pub.getNihmsId());
        assertEquals("C34 FG000003", pub.getGrantNumber());
        assertEquals(NihmsStatus.REMOVED, pub.getNihmsStatus());
        assertNull(pub.getSubmissionDate());
        assertFalse(pub.hasInitialApproval());
        assertFalse(pub.isTaggingComplete());

        // the rows with an unknown status and without a grant
        assertEquals(6, processor.getRecordCount());
        assertEquals(2, processor.getFailCount());
        assertEquals(0, processor.getSkipCount());
    }

    /**
     * Check a file with all the columns of a download from the NIHMS institutional monitor: columns that are not
     * used, a quoted title that continues on a second line, the statuses that are less common, and the statuses
     * that are skipped
     */
    @Test
    public void testReadFullExport() throws URISyntaxException {
        NihmsCsvProcessor processor = new NihmsCsvProcessor(resource("/nihms_monitor_full_export.csv"));
        List<NihmsPublication> pubs = new ArrayList<>();

        processor.processCsv(pubs::add);

        assertEquals(8, pubs.size());
        // a manuscript withdrawn from PMC with two grants and a manuscript without a status are skipped
        assertEquals(11, processor.getRecordCount());
        assertEquals(0, processor.getFailCount());
        assertEquals(3, processor.getSkipCount());

        NihmsPublication pub = pubs.get(0);
        assertEquals("A title made up to test with, in a \"full\" export", pub.getArticleTitle());
        assertEquals("PMC9000001", pub.getPmcId());
        assertEquals("R01 AB000001", pub.getGrantNumber());
        assertEquals("U2C CD000002", pubs.get(1).getGrantNumber());
        assertEquals("P30 EF000003-07", pubs.get(2).getGrantNumber());

        pub = pubs.get(3);
        assertEquals("NIHMS3000002", pub.getNihmsId());
        assertEquals("A title that is split over two lines", pub.getArticleTitle());
        assertEquals(NihmsStatus.NOT_SUBMITTED, pub.getNihmsStatus());
        assertTrue(pub.isNotSubmitted());
        assertTrue(pub.isStalled(30));
        assertNull(pub.getSubmissionDate());

        assertEquals(NihmsStatus.AWAITING_USER, pubs.get(4).getNihmsStatus());
        assertFalse(pubs.get(4).isNotSubmitted());
        assertFalse(pubs.get(4).hasPmid());
        assertEquals(NihmsStatus.AWAITING_USER, pubs.get(5).getNihmsStatus());
        assertEquals(NihmsStatus.AWAITING_USER, pubs.get(6).getNihmsStatus());
        assertTrue(pubs.get(6).isStalled(30));

        pub = pubs.get(7);
        assertEquals(NihmsStatus.IN_PROCESS, pub.getNihmsStatus());
        assertTrue(pub.isTaggingComplete());
    }

    /**
     * Check that a record the consumer skips or fails on is counted and the remaining records are still processed
     */
    @Test
    public void testSkippedAndFailedRecords() throws URISyntaxException {
        NihmsCsvProcessor processor = new NihmsCsvProcessor(resource("/nihms_monitor_data.csv"));
        List<NihmsPublication> pubs = new ArrayList<>();

        processor.processCsv(pub -> {
            if (pub.getGrantNumber().equals("A12 BC000001")) {
                throw new NihmsRowSkippedException("skip");
            }
            if (pub.getGrantNumber().equals("B23 DE000002")) {
                throw new RuntimeException("fail");
            }
            pubs.add(pub);
        });

        assertEquals(2, pubs.size());
        assertEquals(6, processor.getRecordCount());
        assertEquals(1, processor.getSkipCount());
        assertEquals(3, processor.getFailCount());
    }

    /**
     * Check an exception is thrown when there is a bad heading in the spreadsheet. We
     * do not want to process badly formatted data
     */
    @Test
    public void testBadHeadingDetection() throws URISyntaxException {
        NihmsCsvProcessor processor = new NihmsCsvProcessor(resource("/nihms_monitor_bad_headings.csv"));
        assertThrows(RuntimeException.class, () -> processor.processCsv(pub -> fail()));
    }

    /**
     * Check a file path that doesn't exist is provided
     */
    @Test
    public void testBadPath() {
        NihmsCsvProcessor processor = new NihmsCsvProcessor(Paths.get("/nihms_monitor_DoesntExist.csv"));
        assertThrows(RuntimeException.class, () -> processor.processCsv(pub -> fail()));
    }

}
